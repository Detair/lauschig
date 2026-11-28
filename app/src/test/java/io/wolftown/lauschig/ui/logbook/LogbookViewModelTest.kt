package io.wolftown.lauschig.ui.logbook

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.TestViewModels
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.db.entities.ListenLogEntity
import io.wolftown.lauschig.history.logbookRepository
import io.wolftown.lauschig.net.FakeAccountStore
import io.wolftown.lauschig.playback.PlayerController
import io.wolftown.lauschig.playback.PlayerUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

private class JumpPlayer : PlayerController {
    override val state = MutableStateFlow(PlayerUiState())
    val calls = mutableListOf<String>()
    /** A start or seek takes: the state then shows the title playing there. */
    var works = true
    override fun playAt(serverId: String, itemId: String, startSec: Double) {
        calls += "playAt $serverId $itemId $startSec"
        if (works) state.value = PlayerUiState(itemId = itemId, positionSec = startSec, isPlaying = true)
    }
    override fun play(serverId: String, itemId: String, startSec: Double?) { calls += "play $serverId $itemId $startSec" }
    override fun togglePlayPause() {}
    override fun pause() {}
    override fun seekBy(deltaSec: Int) {}
    override fun seekTo(globalSec: Double) { calls += "seek $globalSec" }
    override fun seekToAndPlay(globalSec: Double) { calls += "seekAndPlay $globalSec" }
    override fun seekToChapter(index: Int) {}
    override fun setSpeed(speed: Float) {}
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LogbookViewModelTest {
    private lateinit var db: LauschigDatabase
    private val s = "aaaaaaaaaaaaaaaa"
    private val player = JumpPlayer()
    private val jumps = LogbookJumps(player, kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined), confirmTimeoutMs = 300)
    private val viewModels = TestViewModels()
    private val today = LocalDate.of(2026, 11, 28)
    private val noon = today.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val day = 86_400_000L

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java)
            .allowMainThreadQueries().build()
        runBlocking {
            db.itemDao().upsertDetails(ItemEntity(s, "li_1", "lib", "Erstes Buch"))
            db.itemDao().upsertDetails(ItemEntity(s, "li_2", "lib", "Zweites Buch"))
        }
    }

    @After fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun vm(openedFor: String? = null): LogbookViewModel {
        val store = FakeAccountStore()
        store.acc.value = Account(s, "u", "n", false, ServerAddresses(null, null), emptySet())
        return viewModels.own(
            LogbookViewModel(
                openedFor, store, db.logbookRepository(), jumps, MutableStateFlow(ConnectionState.Offline), syncSessions = {},
                clock = { noon }, zone = { ZoneOffset.UTC },
            ),
        )
    }

    private fun entry(id: String, key: String, startedAt: Long, start: Double = 100.0, end: Double = 400.0) =
        ListenLogEntity(id, s, key, "sess-$id", startedAt, startedAt + 60_000, start, end, 60.0)

    private fun LogbookViewModel.awaitState(test: (LogbookUiState) -> Boolean): LogbookUiState =
        runBlocking { withTimeout(10_000) { state.first { !it.loading && test(it) } } }

    private fun LogbookUiState.ids() = days.flatMap { d -> d.items.map { it.entry.id } }

    @Test fun openedFromATitle_isFilteredToIt_andTheFilterCanBeSwitchedOff() = runBlocking {
        db.listenLogDao().upsert(entry("one", "li_1", noon - 1_000))
        db.listenLogDao().upsert(entry("two", "li_2", noon - 2_000))
        val vm = vm(openedFor = "li_1")
        val filtered = vm.awaitState { it.ids().isNotEmpty() }
        assertTrue(filtered.canFilter)
        assertTrue(filtered.filtered)
        assertEquals(listOf("one"), filtered.ids())
        assertFalse(filtered.online)
        vm.setFiltered(false)
        assertEquals(listOf("one", "two"), vm.awaitState { !it.filtered && it.ids().size == 2 }.ids())
    }

    @Test fun unfiltered_hasNoFilter_andGroupsByTheDayAnEntryStarted() = runBlocking {
        db.listenLogDao().upsert(entry("today", "li_1", noon - 1_000))
        // Started yesterday before midnight, ended today: yesterday's.
        db.listenLogDao().upsert(entry("overMidnight", "li_2", today.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() - 60_000))
        val state = vm().awaitState { it.ids().size == 2 }
        assertFalse(state.canFilter)
        assertEquals(listOf(today, today.minusDays(1)), state.days.map { it.date })
        assertEquals(today, state.today)
    }

    @Test fun ninetyDaysFirst_loadOlderAddsNinetyMore() = runBlocking {
        db.listenLogDao().upsert(entry("recent", "li_1", noon - 10 * day))
        db.listenLogDao().upsert(entry("old", "li_1", noon - 120 * day))
        db.listenLogDao().upsert(entry("ancient", "li_1", noon - 200 * day))
        val vm = vm()
        val first = vm.awaitState { it.ids().isNotEmpty() }
        assertEquals(listOf("recent"), first.ids())
        assertTrue(first.hasOlder)
        vm.loadOlder()
        val second = vm.awaitState { it.ids().size == 2 }
        assertEquals(listOf("recent", "old"), second.ids())
        assertTrue(second.hasOlder)
        vm.loadOlder()
        val third = vm.awaitState { it.ids().size == 3 }
        assertFalse(third.hasOlder)
    }

    /** A period that holds only rows the log never shows (too short) is passed over in the same tap. */
    @Test fun loadOlder_goesOnPastAnEmptyPeriod_untilAnEntryComes() = runBlocking {
        db.listenLogDao().upsert(entry("recent", "li_1", noon - 10 * day))
        db.listenLogDao().upsert(entry("tiny", "li_1", noon - 100 * day).copy(listenedSec = 2.0))
        db.listenLogDao().upsert(entry("old", "li_1", noon - 300 * day))
        val vm = vm()
        assertTrue(vm.awaitState { it.ids().isNotEmpty() }.hasOlder)
        vm.loadOlder()
        val state = vm.awaitState { it.ids().size == 2 }
        assertEquals(listOf("recent", "old"), state.ids())
        assertEquals(4, state.pages)
        assertFalse(state.hasOlder)
    }

    @Test fun jumpToTheStart_startsTheTitleThere_andUndoReturnsToTheTitleBefore() = runBlocking {
        db.listenLogDao().upsert(entry("one", "li_1", noon - 1_000, start = 11_525.0, end = 13_000.0))
        val vm = vm()
        val item = vm.awaitState { it.ids().isNotEmpty() }.days.single().items.single()
        player.state.value = PlayerUiState(itemId = "li_2", positionSec = 50.0)

        vm.jump(item, fromStart = true)

        assertEquals(listOf("playAt $s li_1 11525.0"), player.calls)
        val pending = jumps.pending.value!!
        assertEquals(11_525.0, pending.toSec, 0.0)
        assertEquals(LogbookUndo(s, "li_2", 50.0), pending.undo)

        jumps.undo(pending)
        assertEquals("playAt $s li_2 50.0", player.calls.last())
        jumps.consume(pending)
        assertNull(jumps.pending.value)
    }

    @Test fun jumpToTheEnd_ofTheShownTitle_goesThroughPlayAt_andUndoToo() = runBlocking {
        db.listenLogDao().upsert(entry("one", "li_1", noon - 1_000, start = 100.0, end = 400.0))
        val vm = vm()
        val item = vm.awaitState { it.ids().isNotEmpty() }.days.single().items.single()
        player.state.value = PlayerUiState(itemId = "li_1", positionSec = 21_600.0)

        vm.jump(item, fromStart = false)

        assertEquals(listOf("playAt $s li_1 400.0"), player.calls)
        jumps.undo(jumps.pending.value!!)
        assertEquals("playAt $s li_1 21600.0", player.calls.last())
    }

    /** The morning after: the title is only shown, the start fails or does nothing; no "jumped to". */
    @Test fun aJumpThatStartsNothing_offersNoUndo() = runBlocking {
        db.listenLogDao().upsert(entry("one", "li_1", noon - 1_000, start = 100.0, end = 400.0))
        val vm = vm()
        val item = vm.awaitState { it.ids().isNotEmpty() }.days.single().items.single()
        player.state.value = PlayerUiState(itemId = "li_1", positionSec = 21_600.0)
        player.works = false

        vm.jump(item, fromStart = true)
        kotlinx.coroutines.delay(600)

        assertEquals(listOf("playAt $s li_1 100.0"), player.calls)
        assertNull(jumps.pending.value)
    }

    @Test fun aJumpThatEndsInAnError_offersNoUndo() = runBlocking {
        db.listenLogDao().upsert(entry("one", "li_1", noon - 1_000))
        val vm = vm()
        val item = vm.awaitState { it.ids().isNotEmpty() }.days.single().items.single()
        player.works = false
        vm.jump(item, fromStart = true)
        player.state.value = PlayerUiState(itemId = "li_1", positionSec = 100.0, error = io.wolftown.lauschig.R.string.error_not_downloaded_offline)
        kotlinx.coroutines.delay(600)
        assertNull(jumps.pending.value)
    }

    @Test fun withNothingLoaded_thereIsNoUndo() = runBlocking {
        db.listenLogDao().upsert(entry("one", "li_1", noon - 1_000))
        val vm = vm()
        val item = vm.awaitState { it.ids().isNotEmpty() }.days.single().items.single()
        vm.jump(item, fromStart = true)
        assertNull(jumps.pending.value!!.undo)
        jumps.undo(jumps.pending.value!!)
        assertEquals(1, player.calls.size)
    }

    @Test fun aTitleTheDeviceDoesNotKnow_cannotBeJumpedTo() = runBlocking {
        db.listenLogDao().upsert(entry("gone", "li_gone", noon - 1_000))
        val vm = vm()
        val item = vm.awaitState { it.ids().isNotEmpty() }.days.single().items.single()
        assertFalse(item.known)
        vm.jump(item, fromStart = true)
        assertTrue(player.calls.isEmpty())
        assertNull(jumps.pending.value)
    }
}
