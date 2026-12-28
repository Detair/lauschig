package io.wolftown.lauschig.playback

import android.app.Application
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.annotation.OptIn
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.settings.PlaybackSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration

/**
 * Pause, the server goes, play: the title plays on from what is loaded, though the rewind after the pause goes back into
 * what was already heard. With the real ExoPlayer and the service's load control; only the sound output is a stand-in.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ResumeWithoutServerTest {
    @get:Rule val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val db = Room.inMemoryDatabaseBuilder(context, LauschigDatabase::class.java).allowMainThreadQueries().build()
    private val server = Server()
    private lateinit var exo: ExoPlayer

    @Before fun setUp() {
        exo = ExoPlayer.Builder(context, { _, _, _, _, _ -> arrayOf(SilentOutput()) }, DefaultMediaSourceFactory(context).setDataSourceFactory { server.source() })
            .setLoadControl(streamLoadControl())
            .build()
        val settings = PlaybackSettings(PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("s.preferences_pb").also { it.delete() } })
        PlaybackComfort(exo, exo, db.titleAudioDao(), settings, scope, scope).start()
    }

    @After fun tearDown() {
        exo.release()
        scope.cancel()
        db.close()
    }

    @Test fun afterAPause_withTheServerGone_itPlaysOnFromWhatIsLoaded() {
        start(files = 1, atMs = 0)
        pass(20_000)
        pauseAndLoseTheServer()
        val paused = exo.currentPosition
        exo.play()
        settle()
        assertTrue("rewound from $paused to ${exo.currentPosition}", exo.currentPosition in paused - 5_100..paused - 4_000)
        assertPlaysOn()
    }

    /** Only heard for two seconds: five back would be before the place it was loaded from. */
    @Test fun pausedRightAfterTheStart_itGoesBackOnlyAsFarAsItIsLoaded() {
        start(files = 1, atMs = 30_000)
        pass(2_000)
        pauseAndLoseTheServer()
        exo.play()
        settle()
        assertTrue("at ${exo.currentPosition}", exo.currentPosition in 30_000L..30_500L)
        assertPlaysOn()
    }

    /** The same just after a file of the book began: the one before is not loaded any more. */
    @Test fun pausedRightAfterAFileBegan_itStaysInThatFile() {
        start(files = 2, atMs = FILE_MS - 10_000)
        pass(12_000)
        assertEquals(1, exo.currentMediaItemIndex)
        pauseAndLoseTheServer()
        exo.play()
        settle()
        assertEquals(1, exo.currentMediaItemIndex)
        assertPlaysOn()
    }

    private fun start(files: Int, atMs: Long) {
        exo.setMediaItems(
            (0 until files).map { i ->
                val extras = Bundle().apply {
                    putString(MediaItemFactory.EXTRA_SERVER_ID, "s")
                    putString(MediaItemFactory.EXTRA_ITEM_ID, "b1")
                    putLong(MediaItemFactory.EXTRA_FILE_DURATION_MS, FILE_MS)
                }
                MediaItem.Builder().setUri("http://server.test/$i.wav").setMediaMetadata(MediaMetadata.Builder().setExtras(extras).build()).build()
            },
            0, atMs,
        )
        exo.prepare()
        exo.play()
        settle()
        assertTrue("does not play", exo.isPlaying)
    }

    private fun pauseAndLoseTheServer() {
        exo.pause()
        settle()
        server.gone = true
        pass(60_000)
    }

    private fun assertPlaysOn() {
        val from = exo.currentPosition
        pass(10_000)
        assertNull(exo.playerError)
        assertTrue("does not play", exo.isPlaying)
        assertTrue("from $from to ${exo.currentPosition}", exo.currentPosition >= from + 9_000)
    }

    /** Lets the loader's own thread catch up; next to no time passes for the player. */
    private fun settle() = repeat(30) {
        Thread.sleep(3)
        step(10)
    }

    private fun pass(ms: Long) = repeat((ms / 100).toInt()) {
        step(100)
        if (it % 10 == 0) Thread.sleep(2)
    }

    /** Moves the clock and waits until the player's own thread has dealt with it. */
    private fun step(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        shadowOf(exo.playbackLooper).idle()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Serves each file as [FILE_MS] of silence, until it is [gone]. */
    private class Server {
        @Volatile var gone = false
        private val wav = ByteBuffer.allocate(44 + BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + BYTES).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(BYTES)
        }.array()

        fun source() = object : BaseDataSource(/* isNetwork = */ true) {
            private var at = 0
            private var uri: Uri? = null
            override fun open(dataSpec: DataSpec): Long {
                if (gone) throw IOException("the server is gone")
                uri = dataSpec.uri
                at = dataSpec.position.toInt()
                return (wav.size - at).toLong()
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (gone) throw IOException("the server is gone")
                if (length == 0) return 0
                if (at >= wav.size) return C.RESULT_END_OF_INPUT
                val n = minOf(length, wav.size - at)
                wav.copyInto(buffer, offset, at, at + n)
                at += n
                return n
            }
            override fun getUri() = uri
            override fun close() = Unit
        }
    }

    /** Takes the sound as it is due and drops it; the player's own clock runs. */
    private class SilentOutput : BaseRenderer(C.TRACK_TYPE_AUDIO) {
        private val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
        private var readToUs = Long.MIN_VALUE
        private var ended = false

        override fun getName() = "SilentOutput"
        override fun supportsFormat(format: Format) =
            RendererCapabilities.create(if (MimeTypes.isAudio(format.sampleMimeType)) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE)

        override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsResetToKeyFrame: Boolean) {
            readToUs = Long.MIN_VALUE
            ended = false
        }

        override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
            while (!ended && readToUs < positionUs + 200_000) {
                buffer.clear()
                when (readSource(formatHolder, buffer, /* readFlags = */ 0)) {
                    C.RESULT_BUFFER_READ -> if (buffer.isEndOfStream) ended = true else readToUs = buffer.timeUs
                    C.RESULT_NOTHING_READ -> return
                }
            }
        }

        override fun isReady() = ended || readToUs != Long.MIN_VALUE && isSourceReady
        override fun isEnded() = ended
    }

    private companion object {
        const val RATE = 8_000
        const val FILE_MS = 120_000L
        const val BYTES = (RATE * 2 * FILE_MS / 1000).toInt()
    }
}
