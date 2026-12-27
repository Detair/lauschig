package io.wolftown.lauschig.playback

import io.wolftown.lauschig.StubMeApi

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.absapi.auth.AbsUser
import io.wolftown.lauschig.absapi.me.LocalSessionsBody
import io.wolftown.lauschig.absapi.me.LocalSessionsResult
import io.wolftown.lauschig.absapi.me.MeApi
import io.wolftown.lauschig.absapi.me.MediaProgressDto
import io.wolftown.lauschig.absapi.me.ProgressUpdate
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.EpisodeEntity
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.db.entities.LocalSessionEntity
import io.wolftown.lauschig.db.entities.ProgressEntity
import io.wolftown.lauschig.sync.SyncTrigger
import io.wolftown.lauschig.ui.common.ProgressEntry
import io.wolftown.lauschig.ui.common.progressEntries
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private class RecordingPlayer : PlayerController {
    override val state = MutableStateFlow(PlayerUiState())
    val seeks = mutableListOf<Double>()
    val plays = mutableListOf<Pair<String, Double?>>()
    var pauses = 0

    /** ExoPlayer's intent to play: also true while it buffers, during a call, and after the end of a title. */
    var playWhenReady = false

    /** What the service's tracker does once the player was moved while paused. */
    var onSeek: (Double) -> Unit = {}
    override fun play(serverId: String, itemId: String, startSec: Double?) { plays += itemId to startSec; playWhenReady = true }
    override fun togglePlayPause() { if (state.value.isPlaying) pause() else playWhenReady = true }
    override fun pause() { pauses++; playWhenReady = false; state.value = state.value.copy(isPlaying = false, isLoading = false) }
    override fun seekBy(deltaSec: Int) {}
    override fun seekTo(globalSec: Double) { seeks += globalSec; onSeek(globalSec) }
    override fun seekToChapter(index: Int) {}
    override fun setSpeed(speed: Float) {}

    fun load(itemId: String, isPlaying: Boolean = false, isLoading: Boolean = false, playWhenReady: Boolean = isPlaying || isLoading) {
        state.value = PlayerUiState(itemId = itemId, isPlaying = isPlaying, isLoading = isLoading)
        this.playWhenReady = playWhenReady
    }
}

private class ServerMe(var rows: List<MediaProgressDto>) : StubMeApi() {
    override suspend fun me() = AbsUser("u", "n", "user", mediaProgress = rows)
    override suspend fun updateEpisodeProgress(itemId: String, episodeId: String, u: ProgressUpdate) = error("unused")
    override suspend fun updateProgress(itemId: String, u: ProgressUpdate) {}
    override suspend fun syncLocalSessions(body: LocalSessionsBody) = LocalSessionsResult(emptyList())
}

@RunWith(RobolectricTestRunner::class)
class ProgressActionsTest {
    private lateinit var db: LauschigDatabase
    private val s = "aaaaaaaaaaaaaaaa"
    private val player = RecordingPlayer()
    private var syncs = 0
    private val sync = object : SyncTrigger { override fun syncNow() { syncs++ } }
    private var now = 10_000L
    private val me = ServerMe(emptyList())

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    private fun actions(api: MeApi? = me) = ProgressActions(db.progressDao(), db.itemDao(), db.episodeDao(), player, { flowOf(api) }, sync, clock = { now }, settleMs = 0, newestUnsyncedSession = db.sessionDao()::newestUnsynced)

    private suspend fun seed(progress: ProgressEntity? = null) {
        db.itemDao().upsertDetails(ItemEntity(s, "b1", "l", "Book", durationSec = 3600.0))
        progress?.let { db.progressDao().saveLocal(it.serverId, it.itemId, it.currentTimeSec, it.durationSec, it.isFinished, it.lastUpdate) }
    }

    @Test fun markFinished_withoutProgress_writesFinishedDirtyAndSyncs() = runTest {
        seed()
        actions().markFinished(s, "b1")
        val p = db.progressDao().get(s, "b1")!!
        assertTrue(p.isFinished)
        assertEquals(3600.0, p.currentTimeSec, 0.0)
        assertTrue(p.dirty)
        assertEquals(now, p.lastUpdate)
        assertEquals(1, syncs)
    }

    @Test fun markFinished_whilePlaying_pausesFirst() = runTest {
        seed(ProgressEntity(s, "b1", 100.0, 3600.0, false, 1))
        player.state.value = PlayerUiState(itemId = "b1", isPlaying = true)
        actions().markFinished(s, "b1")
        assertEquals(1, player.pauses)
        assertTrue(db.progressDao().get(s, "b1")!!.isFinished)
    }

    /** Buffering, or silenced by a call: nothing is heard, but the title would play on and undo the mark. */
    @Test fun markFinished_whileBuffering_stopsTheTitle() = runTest {
        seed(ProgressEntity(s, "b1", 100.0, 3600.0, false, 1))
        player.load("b1", isLoading = true)
        actions().markFinished(s, "b1")
        assertFalse(player.playWhenReady)
        assertTrue(db.progressDao().get(s, "b1")!!.isFinished)
    }

    /** At its end the player still means to play: moved away from there, it would start by itself. */
    @Test fun startOver_andKeepPosition_afterTheEnd_doNotStartPlaying() = runTest {
        seed(ProgressEntity(s, "b1", 1200.0, 3600.0, true, 1))
        player.load("b1", playWhenReady = true)
        actions().markNotFinishedKeepPosition(s, "b1")
        assertFalse(player.playWhenReady)
        player.load("b1", playWhenReady = true)
        actions().startOver(s, "b1")
        assertFalse(player.playWhenReady)
        assertEquals(listOf(1200.0, 0.0), player.seeks)
    }

    @Test fun startOver_resetsToZero_andSeeksLoadedPlayer() = runTest {
        seed(ProgressEntity(s, "b1", 3600.0, 3600.0, true, 1))
        player.state.value = PlayerUiState(itemId = "b1", isPlaying = false)
        actions().startOver(s, "b1")
        val p = db.progressDao().get(s, "b1")!!
        assertFalse(p.isFinished)
        assertEquals(0.0, p.currentTimeSec, 0.0)
        assertEquals(listOf(0.0), player.seeks)
    }

    @Test fun hideFromContinue_keepsPosition_andListeningAgainUnhides() = runTest {
        seed(ProgressEntity(s, "b1", 500.0, 3600.0, false, 1))
        actions().hideFromContinue(s, "b1")
        val p = db.progressDao().get(s, "b1")!!
        assertTrue(p.hideFromContinue)
        assertEquals(500.0, p.currentTimeSec, 0.0)
        db.progressDao().saveLocal(s, "b1", 510.0, 3600.0, false, now + 1)
        assertFalse(db.progressDao().get(s, "b1")!!.hideFromContinue)
    }

    @Test fun pullFromServer_overridesNewerLocal_andSeeksPausedPlayer() = runTest {
        seed(ProgressEntity(s, "b1", 900.0, 3600.0, false, 50_000))
        me.rows = listOf(MediaProgressDto("b1", null, 300.0, 3600.0, 300.0 / 3600, false, 20_000))
        player.state.value = PlayerUiState(itemId = "b1", isPlaying = false)
        assertTrue(actions().pullFromServer(s, "b1"))
        val p = db.progressDao().get(s, "b1")!!
        assertEquals(300.0, p.currentTimeSec, 0.0)
        assertFalse(p.dirty)
        assertEquals(listOf(300.0), player.seeks)
    }

    /** The other device is at 50:00, this one plays at 15:00: it goes there and plays on, and keeps the other's place. */
    @Test fun pullFromServer_whilePlaying_jumpsThere_andPlaysOn() = runTest {
        seed(ProgressEntity(s, "b1", 900.0, 3600.0, false, 5_000))
        me.rows = listOf(MediaProgressDto("b1", null, 3000.0, 3600.0, 3000.0 / 3600, false, 9_000))
        player.load("b1", isPlaying = true)
        assertTrue(actions().pullFromServer(s, "b1"))
        assertEquals(1, player.pauses)
        assertEquals(listOf(3000.0), player.seeks)
        assertEquals(listOf<Pair<String, Double?>>("b1" to null), player.plays)
        assertEquals(3000.0, db.progressDao().get(s, "b1")!!.currentTimeSec, 0.0)
    }

    /**
     * What was heard here waits to be uploaded and is newer than the other device's place: uploaded, it would move the
     * server back. The fetched place goes ahead of it as the newest state.
     */
    @Test fun pullFromServer_withASessionStillToUpload_sendsTheFetchedPlaceAsTheNewest() = runTest {
        seed(ProgressEntity(s, "b1", 900.0, 3600.0, false, 9_500))
        db.sessionDao().upsert(LocalSessionEntity("sess", s, "b1", 600.0, 900.0, 300.0, 9_000, 9_500))
        me.rows = listOf(MediaProgressDto("b1", null, 3000.0, 3600.0, 3000.0 / 3600, false, 9_200))
        assertTrue(actions().pullFromServer(s, "b1"))
        val p = db.progressDao().get(s, "b1")!!
        assertEquals(3000.0, p.currentTimeSec, 0.0)
        assertTrue(p.dirty)
        assertTrue(p.lastUpdate > 9_500)
        assertEquals(1, syncs)
    }

    /** Finished on the other device: playing on would undo that within seconds. */
    @Test fun pullFromServer_whilePlaying_aFinishedTitle_stopsAndStaysFinished() = runTest {
        seed(ProgressEntity(s, "b1", 900.0, 3600.0, false, 5_000))
        me.rows = listOf(MediaProgressDto("b1", null, 1200.0, 3600.0, 1.0, true, 9_000))
        player.load("b1", isPlaying = true)
        // The tracker saves a title moved while paused, as "not finished".
        player.onSeek = { sec -> runBlocking { db.progressDao().saveLocal(s, "b1", sec, 3600.0, false, now) } }
        assertTrue(actions().pullFromServer(s, "b1"))
        assertFalse(player.playWhenReady)
        val p = db.progressDao().get(s, "b1")!!
        assertTrue(p.isFinished)
        assertEquals(1200.0, p.currentTimeSec, 0.0)
    }

    @Test fun pullFromServer_offlineOrMissing_returnsFalse() = runTest {
        seed(ProgressEntity(s, "b1", 900.0, 3600.0, false, 50_000))
        assertFalse(actions(api = null).pullFromServer(s, "b1"))
        assertFalse(actions().pullFromServer(s, "b1"))
        assertEquals(900.0, db.progressDao().get(s, "b1")!!.currentTimeSec, 0.0)
    }

    private val key = PlayableKey.episode("pod", "ep1")
    private suspend fun seedEpisode() {
        db.itemDao().upsertDetails(ItemEntity(s, "pod", "l", "Podcast"))
        db.episodeDao().upsert(listOf(EpisodeEntity(s, "pod", "ep1", "Folge 1", durationSec = 900.0)))
    }

    @Test fun markFinished_episodeWithoutProgress_usesEpisodeDuration() = runTest {
        seedEpisode()
        actions().markFinished(s, key)
        val p = db.progressDao().get(s, key)!!
        assertTrue(p.isFinished)
        assertEquals(900.0, p.currentTimeSec, 0.0)
        assertEquals(900.0, p.durationSec, 0.0)
        assertTrue(p.dirty)
    }

    @Test fun pullFromServer_episodeKey_matchesEpisodeRowOnly() = runTest {
        seedEpisode()
        me.rows = listOf(
            MediaProgressDto("pod", null, 1.0, 900.0, 0.0, false, 20_000),
            MediaProgressDto("pod", "other", 2.0, 900.0, 0.0, false, 20_000),
            MediaProgressDto("pod", "ep1", 300.0, 900.0, 300.0 / 900, false, 20_000),
        )
        assertTrue(actions().pullFromServer(s, key))
        assertEquals(300.0, db.progressDao().get(s, key)!!.currentTimeSec, 0.0)
        assertNull(db.progressDao().get(s, "pod"))
    }

    @Test fun markFinished_stopsOnlyTheLoadedKey() = runTest {
        seedEpisode()
        // The player carries the playable key: an episode of the same podcast is not "the loaded title" for the podcast id.
        player.state.value = PlayerUiState(itemId = key, isPlaying = true)
        actions().markFinished(s, "pod")
        assertEquals(0, player.pauses)
        actions().markFinished(s, key)
        assertEquals(1, player.pauses)
    }

    @Test fun nextVolume_findsFollowingSequence_caseInsensitive() = runTest {
        val dao = db.itemDao()
        fun vol(id: String, key: Double?, name: String? = "Die Serie") =
            ItemEntity(s, id, "l", "T$id", durationSec = 1.0, seriesName = name, seriesSequence = key?.toString(), seriesSortKey = key)
        dao.upsertFromList(listOf(vol("v1", 1.0), vol("v3", 3.0, "die serie "), vol("v2", 2.0), vol("x", 5.0, "Andere"), vol("solo", null, null)))
        assertEquals("v2", nextVolume(dao, s, "v1")?.id)
        assertEquals("v3", nextVolume(dao, s, "v2")?.id)
        assertNull(nextVolume(dao, s, "v3"))
        assertNull(nextVolume(dao, s, "solo"))
        // Volumes already heard are skipped.
        db.progressDao().saveLocal(s, "v2", 1.0, 1.0, true, 1)
        assertEquals("v3", nextVolume(dao, s, "v1")?.id)
    }

    @Test fun startOverLabel_isMarkNotFinished_onlyWithoutTheKeepEntry() {
        val finished = ProgressEntity(s, "b1", 10.0, 100.0, true, 1)
        assertEquals(io.wolftown.lauschig.R.string.progress_start_over, ProgressEntry.StartOver.label(finished))
        assertEquals(io.wolftown.lauschig.R.string.progress_mark_unfinished, ProgressEntry.StartOver.label(finished.copy(currentTimeSec = 100.0)))
    }

    @Test fun markNotFinishedKeep_clearsFinished_keepsPosition_andSeeksLoadedPlayer() = runTest {
        seed(ProgressEntity(s, "b1", 1200.0, 3600.0, true, 1))
        player.state.value = PlayerUiState(itemId = "b1", isPlaying = false)
        actions().markNotFinishedKeepPosition(s, "b1")
        val p = db.progressDao().get(s, "b1")!!
        assertFalse(p.isFinished)
        assertEquals(1200.0, p.currentTimeSec, 0.0)
        assertTrue(p.dirty)
        assertEquals(now, p.lastUpdate)
        assertEquals(1, syncs)
        assertEquals(listOf(1200.0), player.seeks)
    }

    @Test fun markFinished_keepsAnExistingPosition() = runTest {
        seed(ProgressEntity(s, "b1", 1200.0, 3600.0, false, 1))
        actions().markFinished(s, "b1")
        val p = db.progressDao().get(s, "b1")!!
        assertTrue(p.isFinished)
        assertEquals(1200.0, p.currentTimeSec, 0.0)
    }

    @Test fun progressEntries_dependOnState() {
        assertEquals(listOf(ProgressEntry.MarkFinished, ProgressEntry.PullFromServer), progressEntries(null, offline = false))
        val started = ProgressEntity(s, "b1", 10.0, 100.0, false, 1)
        assertEquals(listOf(ProgressEntry.MarkFinished, ProgressEntry.StartOver, ProgressEntry.HideFromContinue), progressEntries(started, offline = true))
        val finished = started.copy(isFinished = true)
        assertEquals(listOf(ProgressEntry.MarkNotFinishedKeep, ProgressEntry.StartOver, ProgressEntry.PullFromServer), progressEntries(finished, offline = false))
        // Finished at the very end (or never started): keeping the position means nothing, only "start over" is offered.
        assertEquals(listOf(ProgressEntry.StartOver), progressEntries(finished.copy(currentTimeSec = 96.0), offline = true))
        assertEquals(listOf(ProgressEntry.StartOver), progressEntries(finished.copy(currentTimeSec = 0.0), offline = true))
        assertEquals(listOf(ProgressEntry.MarkFinished, ProgressEntry.StartOver), progressEntries(started.copy(hideFromContinue = true), offline = true))
    }

    /** "Back" after another device went on with a title that is not loaded: the old place again, newest for the sync, and silence. */
    @Test fun returnTo_putsThePositionBack_andPlaysNothing() = runTest {
        seed()
        db.progressDao().mergeFromServer(listOf(ProgressEntity(s, "b1", 3600.0, 3600.0, true, now + 5)))
        actions().returnTo(s, "b1", 60.0)
        val p = db.progressDao().get(s, "b1")!!
        assertEquals(60.0, p.currentTimeSec, 0.0)
        assertFalse(p.isFinished)
        assertTrue(p.dirty)
        assertTrue("newer than what it replaces", p.lastUpdate > now + 5)
        assertEquals(1, syncs)
        assertFalse(player.playWhenReady)
    }
}
