package io.wolftown.lauschig.ui.extras

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.TestViewModels
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.history.logbookRepository
import io.wolftown.lauschig.net.FakeAccountStore
import io.wolftown.lauschig.playback.PlayerController
import io.wolftown.lauschig.playback.PlayerUiState
import io.wolftown.lauschig.sync.SyncTrigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class Recorder : PlayerController {
    override val state = MutableStateFlow(PlayerUiState())
    val calls = mutableListOf<String>()
    override fun play(serverId: String, itemId: String, startSec: Double?) { calls += "play $itemId $startSec" }
    override fun togglePlayPause() { calls += "toggle" }
    override fun pause() {}
    override fun seekBy(deltaSec: Int) {}
    override fun seekTo(globalSec: Double) { calls += "seek $globalSec" }
    override fun seekToAndPlay(globalSec: Double) { calls += "seekAndPlay $globalSec" }
    override fun playAt(serverId: String, itemId: String, startSec: Double) { calls += "playAt $itemId $startSec" }
    override fun seekToChapter(index: Int) {}
    override fun setSpeed(speed: Float) {}
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class TitleExtrasViewModelTest {
    private lateinit var db: LauschigDatabase
    private val s = "aaaaaaaaaaaaaaaa"
    private val player = Recorder()
    private val triggers = mutableListOf<String>()
    private val sync = object : SyncTrigger {
        override fun syncNow() { triggers += "full" }
        override fun syncBookmarks() { triggers += "bookmarks" }
    }
    private val viewModels = TestViewModels()

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun vm(queue: io.wolftown.lauschig.db.dao.QueueDao = db.queueDao(), messages: io.wolftown.lauschig.ui.common.AppMessages = io.wolftown.lauschig.ui.common.AppMessages()): TitleExtrasViewModel {
        val store = FakeAccountStore()
        store.acc.value = Account(s, "u", "n", false, ServerAddresses(null, null), emptySet())
        return viewModels.own(
            TitleExtrasViewModel(
                store, db.bookmarkDao(), db.logbookRepository(), queue,
                db.itemDao(), db.episodeDao(), player, flowOf(ConnectionState.Offline), sync, messages = messages,
            ),
        )
    }

    private fun settle() = runBlocking { kotlinx.coroutines.delay(200) }

    /** The controller decides whether it holds the title (seek) or must start it ([PlayerController.playAt]). */
    @Test fun bookmarkJump_goesThroughPlayAt_alsoForTheShownTitle() {
        val vm = vm()
        player.state.value = PlayerUiState(itemId = "b1")
        vm.jumpTo("b1", 125.0)
        vm.jumpTo("b2", 30.0)
        settle()
        assertEquals(listOf("playAt b1 125.0", "playAt b2 30.0"), player.calls)
    }

    @Test fun bookmarkChanges_triggerTheBookmarkSyncOnly_andAddKeepsAnExistingNote() {
        val vm = vm()
        vm.addBookmark("b1", 60.7, "Alt")
        settle()
        vm.addBookmark("b1", 60.2, null)
        settle()
        val row = runBlocking { db.bookmarkDao().get(s, "b1", 60.0)!! }
        assertEquals("Alt", row.note)
        vm.editBookmark(row, null)
        settle()
        vm.deleteBookmark(row)
        settle()
        assertEquals(listOf("bookmarks", "bookmarks", "bookmarks", "bookmarks"), triggers)
    }

    /** "Play from the queue" picks the title for the automatic clean-up before it leaves the queue (no unprotected gap). */
    @Test fun playFromQueue_picksTheTitle_beforeItLeavesTheQueue() = runBlocking {
        io.wolftown.lauschig.cleanup.TitleHandover.reset()
        val real = db.queueDao()
        real.add(s, "c", 1)
        // The removal itself records whether the title was picked at that moment.
        val pickedAtRemoval = mutableListOf<Pair<String, Boolean>>()
        val recording = object : io.wolftown.lauschig.db.dao.QueueDao() {
            override fun observe(serverId: String) = real.observe(serverId)
            override suspend fun entries(serverId: String) = real.entries(serverId)
            override suspend fun insertAll(rows: List<io.wolftown.lauschig.db.entities.QueueEntity>) = error("not used")
            override suspend fun clear(serverId: String) = real.clear(serverId)
            override suspend fun add(serverId: String, itemKey: String, now: Long) = real.add(serverId, itemKey, now)
            override suspend fun move(serverId: String, itemKey: String, delta: Int) = real.move(serverId, itemKey, delta)
            override suspend fun replace(serverId: String, keys: List<String>, now: Long) = real.replace(serverId, keys, now)
            override suspend fun remove(serverId: String, itemKey: String) {
                pickedAtRemoval += itemKey to io.wolftown.lauschig.cleanup.TitleHandover.state.value.picked.containsKey(itemKey)
                real.remove(serverId, itemKey)
            }
        }
        assertEquals("not picked before the start", false, io.wolftown.lauschig.cleanup.TitleHandover.state.value.picked.containsKey("c"))
        vm(recording).playFromQueue("c")
        kotlinx.coroutines.withTimeout(5_000) { while (player.calls.isEmpty()) kotlinx.coroutines.delay(10) }
        assertEquals(listOf("c" to true), pickedAtRemoval)
        assertEquals(emptyList<Any>(), real.entries(s))
        assertEquals(listOf("play c null"), player.calls)
        io.wolftown.lauschig.cleanup.TitleHandover.reset()
    }

    @Test fun deletedBookmark_andClearedQueue_canBeTakenBack() = runBlocking {
        val messages = io.wolftown.lauschig.ui.common.AppMessages(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined))
        val vm = vm(messages = messages)
        vm.addBookmark("b1", 60.0, "Alt")
        settle()
        val row = db.bookmarkDao().get(s, "b1", 60.0)!!
        vm.deleteBookmark(row)
        settle()
        assertEquals(io.wolftown.lauschig.R.string.bookmark_deleted, messages.current.value?.text)
        messages.undo(messages.current.value!!)
        settle()
        assertEquals("Alt", db.bookmarkDao().get(s, "b1", 60.0)?.takeIf { it.pending != io.wolftown.lauschig.db.entities.BookmarkPending.DELETE }?.note)

        db.queueDao().add(s, "a", 1)
        db.queueDao().add(s, "b", 2)
        vm.clearQueue()
        settle()
        assertEquals(emptyList<Any>(), db.queueDao().entries(s))
        messages.undo(messages.current.value!!)
        settle()
        assertEquals(listOf("a", "b"), db.queueDao().entries(s).map { it.itemKey })
    }
}
