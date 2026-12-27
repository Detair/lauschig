package io.wolftown.lauschig.ui.collections

import io.wolftown.lauschig.playback.PlayerController
import io.wolftown.lauschig.playback.PlayerUiState
import io.wolftown.lauschig.ui.common.CoverPathCache
import io.wolftown.lauschig.net.FakeAccountStore
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.TestViewModels
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.R
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.CollectionEntity
import io.wolftown.lauschig.db.entities.CollectionKind
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.download.DownloadFiles
import io.wolftown.lauschig.ui.common.AppMessages
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Play all" replaces the queue: what was in it can come back. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CollectionViewModelTest {
    private class Player : PlayerController {
        override val state = MutableStateFlow(PlayerUiState())
        val played = CopyOnWriteArrayList<String>()
        override fun play(serverId: String, itemId: String, startSec: Double?) { played += itemId }
        override fun togglePlayPause() {}
        override fun pause() {}
        override fun seekBy(deltaSec: Int) {}
        override fun seekTo(globalSec: Double) {}
        override fun seekToChapter(index: Int) {}
        override fun setSpeed(speed: Float) {}
    }

    private val s = "aaaaaaaaaaaaaaaa"
    private lateinit var db: LauschigDatabase
    private val viewModels = TestViewModels()
    private val player = Player()
    private val messages = AppMessages(CoroutineScope(Dispatchers.Unconfined))

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun playAll() {
        db.itemDao().upsertFromList(listOf("b1", "b2", "b3").map { ItemEntity(s, it, "l", it) })
        db.collectionDao().replaceCollections(s, "l", listOf(CollectionEntity(s, "c", CollectionKind.COLLECTION, "l", "Abend")), mapOf("c" to listOf("b1", "b2", "b3")))
        val accounts = FakeAccountStore().apply { acc.value = Account(s, "u", "n", false, ServerAddresses(null, null), emptySet()) }
        val covers = CoverPathCache(DownloadFiles(File(System.getProperty("java.io.tmpdir"), "cv-${System.nanoTime()}"), db.audioFileDao())) { false }
        val vm = viewModels.own(
            CollectionViewModel(
                SavedStateHandle(mapOf("id" to "c")), accounts, db.collectionDao(), db.itemDao(), db.episodeDao(), db.progressDao(), db.downloadDao(),
                covers, player, db.queueDao(), messages,
            ),
        )
        withTimeout(10_000) { vm.state.first { it.entries.size == 3 } }
        vm.playAll { true }
        withTimeout(10_000) { while (player.played.isEmpty()) delay(10) }
    }

    private suspend fun queue() = db.queueDao().entries(s).map { it.itemKey }

    @Test fun playAll_replacesTheQueue_andUndoBringsItBack(): Unit = runBlocking {
        db.queueDao().add(s, "old1", 1)
        db.queueDao().add(s, "old2", 2)
        playAll()
        assertEquals(listOf("b1"), player.played.toList())
        assertEquals(listOf("b2", "b3"), queue())
        assertEquals(R.string.queue_replaced, messages.current.value?.text)
        messages.undo(messages.current.value!!)
        withTimeout(10_000) { while (queue() != listOf("old1", "old2")) delay(10) }
    }

    @Test fun playAll_withNothingQueued_saysNothing(): Unit = runBlocking {
        playAll()
        assertNull(messages.current.value)
    }
}
