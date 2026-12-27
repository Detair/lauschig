package io.wolftown.lauschig.ui.downloads

import android.content.Context
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.TestViewModels
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.account.FakeKeptAccounts
import io.wolftown.lauschig.account.KeptAccount
import io.wolftown.lauschig.account.keptDownloads
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.AudioFileEntity
import io.wolftown.lauschig.db.entities.DownloadEntity
import io.wolftown.lauschig.db.entities.DownloadState
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.download.DownloadManager
import io.wolftown.lauschig.download.DownloadProgress
import io.wolftown.lauschig.net.FakeAccountStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class DownloadsViewModelTest {
    private val s = "aaaaaaaaaaaaaaaa"
    private lateinit var db: LauschigDatabase
    private val viewModels = TestViewModels()

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() {
        viewModels.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private object NoOp : DownloadManager {
        override suspend fun enqueue(serverId: String, itemId: String, network: androidx.work.NetworkType?) {}
        override suspend fun cancel(serverId: String, itemId: String, deleteFiles: Boolean) {}
        override fun observe(serverId: String, itemId: String): Flow<DownloadProgress?> = flowOf(null)
    }

    private suspend fun DownloadsViewModel.await(p: (DownloadsUiState) -> Boolean) =
        withContext(Dispatchers.Default.limitedParallelism(1)) { withTimeout(10_000) { state.first(p) } }

    @Test fun freeSpace_isNotReadOnEveryProgressTick_onlyWhenTheDownloadsChange() = runTest {
        db.itemDao().upsertDetails(ItemEntity(s, "a", "l", "A"))
        db.audioFileDao().replaceFromServer(s, "a", listOf(AudioFileEntity(s, "a", 1, "i", 10.0, 1_000, "mp3")))
        db.downloadDao().upsert(DownloadEntity(s, "a", DownloadState.RUNNING, 1))
        val reads = AtomicInteger()
        val accounts = FakeAccountStore().apply { acc.value = Account(s, "u", "n", false, ServerAddresses(null, null), emptySet()) }
        val vm = viewModels.get(
            viewModelFactory { initializer { DownloadsViewModel(accounts, db.downloadDao(), NoOp, { reads.incrementAndGet(); 5_000L }, flowOf(emptyList()), Dispatchers.Default) } },
            DownloadsViewModel::class,
        )
        // One subscriber for the whole test, as on screen (WhileSubscribed would restart the upstream between awaits).
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        // A real dispatcher: the 30 s refresh must not be skipped through by the test's virtual time.
        assertEquals(5_000L, vm.await { it.loaded && it.total == 1 }.freeBytes)
        val before = reads.get()
        for (b in listOf(100L, 200L, 300L)) {
            db.audioFileDao().setProgress(s, "a", 1, b)
            vm.await { it.entries.singleOrNull()?.bytesOnDisk == b }
        }
        assertEquals("progress ticks must not query the file system", before, reads.get())
        db.downloadDao().setState(s, "a", DownloadState.COMPLETE, null)
        vm.await { it.entries.singleOrNull()?.status == EntryStatus.Complete }
        withContext(Dispatchers.Default.limitedParallelism(1)) { withTimeout(10_000) { while (reads.get() == before) kotlinx.coroutines.delay(10) } }
        assertEquals(before + 1, reads.get())
    }

    @Test fun aMissingCard_isReadWithTheFreeSpace_andShown() = runTest {
        val accounts = FakeAccountStore().apply { acc.value = Account(s, "u", "n", false, ServerAddresses(null, null), emptySet()) }
        val vm = viewModels.get(
            viewModelFactory { initializer { DownloadsViewModel(accounts, db.downloadDao(), NoOp, { 1L }, flowOf(emptyList()), Dispatchers.Default, cardMissing = { true }) } },
            DownloadsViewModel::class,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        assertEquals(true, vm.await { it.loaded && it.freeBytes != null }.cardMissing)
    }

    private val signedIn = Account(s, "u", "n", false, ServerAddresses(null, null), emptySet())
    private val earlier = KeptAccount("cccccccccccccccc", "lukas", "nas")
    private val other = KeptAccount("dddddddddddddddd", "fabian", "abs")
    private val third = KeptAccount("eeeeeeeeeeeeeeee", "gast", "abs")

    private fun vmWithOthers(others: Flow<Long>, scope: kotlinx.coroutines.CoroutineScope): DownloadsViewModel {
        val accounts = FakeAccountStore().apply { acc.value = signedIn }
        val vm = viewModels.get(
            viewModelFactory { initializer { DownloadsViewModel(accounts, db.downloadDao(), NoOp, { 1L }, flowOf(emptyList()), Dispatchers.Default, others = others) } },
            DownloadsViewModel::class,
        )
        scope.launch(UnconfinedTestDispatcher()) { vm.state.collect {} }
        return vm
    }

    @Test fun theOtherProfiles_haveTheirOwnFigure_outsideTheAccountsOwn() = runTest {
        val vm = vmWithOthers(flowOf(2_100_000_000L), backgroundScope)
        val st = vm.await { it.loaded && it.otherProfilesBytes > 0 }
        assertEquals(2_100_000_000L, st.otherProfilesBytes)
        assertEquals(0L, st.usedBytes)
    }

    @Test fun theOtherProfiles_unreadable_doNotTakeThePageDown() = runTest {
        val vm = vmWithOthers(kotlinx.coroutines.flow.flow { throw java.io.IOException("gone") }, backgroundScope)
        assertEquals(0L, vm.await { it.loaded }.otherProfilesBytes)
    }

    @Test fun otherProfilesOf_addsUpTheSavedAccounts_withoutTheActive() = runTest {
        val a = Account("a", "u", "n", false, ServerAddresses(null, null), emptySet())
        val store = FakeAccountStore().apply {
            acc.value = a
            aside.value = listOf(FakeAccountStore.Aside(a.copy(serverId = "b"), null, null, false), FakeAccountStore.Aside(a.copy(serverId = "c"), null, null, false))
        }
        val sizes = mapOf("a" to 1L, "b" to 20L, "c" to 300L)
        assertEquals(320L, otherProfilesBytes(store) { sizes.getValue(it) }.first())
    }

    /** Review M8: any write to the account store comes through `saved`, also the active account's token refresh. */
    @Test fun otherProfilesOf_walksOncePerChangeOfTheList_notPerWriteToTheStore() = runTest {
        val a = Account("a", "u", "n", false, ServerAddresses(null, null), emptySet())
        val store = FakeAccountStore().apply {
            acc.value = a
            aside.value = listOf(FakeAccountStore.Aside(a.copy(serverId = "b"), "t1", null, false))
        }
        val walks = AtomicInteger()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { otherProfilesBytes(store) { walks.incrementAndGet(); 1L }.collect {} }
        assertEquals(1, walks.get())
        store.updateTokens("b", "t2", "r2")
        testScheduler.advanceUntilIdle()
        assertEquals(1, walks.get())
        store.aside.value += FakeAccountStore.Aside(a.copy(serverId = "c"), "t3", null, false)
        testScheduler.advanceUntilIdle()
        assertEquals(3, walks.get()) // both of the new list
    }

    @Test fun otherProfilesOf_aDirectoryThatCannotBeRead_countsAsNothing() = runTest {
        val a = Account("a", "u", "n", false, ServerAddresses(null, null), emptySet())
        val store = FakeAccountStore().apply {
            acc.value = a
            aside.value = listOf(FakeAccountStore.Aside(a.copy(serverId = "b"), null, null, false), FakeAccountStore.Aside(a.copy(serverId = "c"), null, null, false))
        }
        assertEquals(300L, otherProfilesBytes(store) { if (it == "b") throw java.io.IOException("gone") else 300L }.first())
    }

    private fun vmWithKept(kept: FakeKeptAccounts, bytes: suspend (String) -> Long, scope: kotlinx.coroutines.CoroutineScope): DownloadsViewModel {
        val accounts = FakeAccountStore().apply { acc.value = signedIn }
        val vm = viewModels.get(
            viewModelFactory { initializer { DownloadsViewModel(accounts, db.downloadDao(), NoOp, { 9_000_000_000L }, keptDownloads(accounts, kept, bytes), Dispatchers.Default) } },
            DownloadsViewModel::class,
        )
        scope.launch(UnconfinedTestDispatcher()) { vm.state.collect {} }
        return vm
    }

    private suspend fun oneDownloadOf100Bytes() {
        db.itemDao().upsertDetails(ItemEntity(s, "a", "l", "A"))
        db.audioFileDao().replaceFromServer(s, "a", listOf(AudioFileEntity(s, "a", 1, "i", 10.0, 1_000, "mp3")))
        db.downloadDao().upsert(DownloadEntity(s, "a", DownloadState.COMPLETE, 1))
        db.audioFileDao().setProgress(s, "a", 1, 100)
    }

    @Test fun usedStorage_includesTheDownloadsOfEarlierAccounts_andNamesThatPart() = runTest {
        oneDownloadOf100Bytes()
        // A stale entry of the signed-in account itself must not be counted twice.
        val vm = vmWithKept(FakeKeptAccounts(listOf(earlier, KeptAccount(s, "u", "n"))), { sid -> if (sid == s) 7_000L else 950_000_000L }, backgroundScope)
        val st = vm.await { it.loaded && it.total == 1 && it.keptBytes > 0 }
        assertEquals(950_000_000L, st.keptBytes)
        assertEquals(950_000_100L, st.usedBytes)
    }

    @Test fun usedStorage_withoutKeptData_isTheAccountsOwnAsBefore() = runTest {
        oneDownloadOf100Bytes()
        val vm = vmWithKept(FakeKeptAccounts(), { error("no kept account, no walk") }, backgroundScope)
        val st = vm.await { it.loaded && it.total == 1 }
        assertEquals(0L, st.keptBytes)
        assertEquals(100L, st.usedBytes)
    }

    @Test fun usedStorage_aKeptAccountWithoutDownloads_addsNothing() = runTest {
        oneDownloadOf100Bytes()
        val vm = vmWithKept(FakeKeptAccounts(listOf(earlier)), { 0L }, backgroundScope)
        val st = vm.await { it.loaded && it.total == 1 }
        assertEquals(0L, st.keptBytes)
        assertEquals(100L, st.usedBytes)
    }

    @Test fun thePageDoesNotWaitForTheDirectoryWalkOfEarlierAccounts() = runTest {
        oneDownloadOf100Bytes()
        val walk = CompletableDeferred<Long>()
        val vm = vmWithKept(FakeKeptAccounts(listOf(earlier)), { walk.await() }, backgroundScope)
        // The walk is still running: the page is loaded with this account's own figures ...
        val first = vm.await { it.loaded && it.total == 1 }
        assertEquals(100L, first.usedBytes)
        assertEquals(0L, first.keptBytes)
        // ... and the kept part joins when it is known.
        walk.complete(2_000_000L)
        assertEquals(2_000_100L, vm.await { it.keptBytes > 0 }.usedBytes)
    }

    @Test fun aFailingWalk_countsZeroForThatAccount_andNeverEndsTheFigure() = runTest {
        oneDownloadOf100Bytes()
        val kept = FakeKeptAccounts(listOf(earlier, other))
        // Read on the walk's thread, set on the test's.
        val failing = AtomicBoolean(true)
        val vm = vmWithKept(kept, { sid -> if (sid == earlier.serverId && failing.get()) throw java.io.IOException("unreadable") else 2_000_000L }, backgroundScope)
        // The other account's size is there although the first walk failed ...
        assertEquals(2_000_000L, vm.await { it.loaded && it.keptBytes > 0 }.keptBytes)
        // ... and the figure still follows: the failing directory reads fine now and a change makes it count. The change
        // is a real one: a remove and put back of the same account can merge into "no change" in the state flow.
        failing.set(false)
        kept.put(third)
        assertEquals(6_000_000L, vm.await { it.keptBytes == 6_000_000L }.keptBytes)
    }

    @Test fun waitingForWifi_reachesTheEntry_andMobileDataIsAskedFor() = runTest {
        db.itemDao().upsertDetails(ItemEntity(s, "a", "l", "A"))
        db.audioFileDao().replaceFromServer(s, "a", listOf(AudioFileEntity(s, "a", 1, "i", 10.0, 1_000, "mp3")))
        db.downloadDao().upsert(DownloadEntity(s, "a", DownloadState.QUEUED, 1))
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val manager = object : DownloadManager by NoOp {
            override fun waitsForWifi(serverId: String, itemId: String): Flow<Boolean> = flowOf(true)
            override suspend fun enqueue(serverId: String, itemId: String, network: androidx.work.NetworkType?) { asked += "$itemId $network" }
        }
        val accounts = FakeAccountStore().apply { acc.value = signedIn }
        val vm = viewModels.get(
            viewModelFactory { initializer { DownloadsViewModel(accounts, db.downloadDao(), manager, { 1L }, flowOf(emptyList()), Dispatchers.Default) } },
            DownloadsViewModel::class,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val status = vm.await { (it.entries.singleOrNull()?.status as? EntryStatus.Queued)?.waitsForWifi == true }.entries.single().status
        assertEquals(EntryStatus.Queued(waitingForNetwork = false, retrying = false, waitsForWifi = true), status)
        vm.downloadOverMobile("a")
        withContext(Dispatchers.Default.limitedParallelism(1)) { withTimeout(10_000) { while (asked.isEmpty()) kotlinx.coroutines.delay(10) } }
        assertEquals(listOf("a CONNECTED"), asked.toList())
    }

    /** The field shows what was typed at once, not after the list was searched. */
    @Test fun theSearchField_doesNotWaitForTheList() = runTest {
        val vm = vmWithOthers(flowOf(0L), backgroundScope)
        vm.setQuery("ab")
        assertEquals("ab", vm.query.value)
    }
}
