package io.wolftown.lauschig.ui.logbook

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.diagnostics.Log
import io.wolftown.lauschig.history.LogbookItem
import io.wolftown.lauschig.history.LogbookRepository
import io.wolftown.lauschig.local.DeviceLibrary
import io.wolftown.lauschig.net.ApiProvider
import io.wolftown.lauschig.sync.ListeningSessionSync
import io.wolftown.lauschig.ui.nav.Logbook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/** The entries that started on one local day, newest first. */
@Immutable
data class LogbookDay(val date: LocalDate, val items: List<LogbookItem>)

@Immutable
data class LogbookUiState(
    val loading: Boolean = true,
    val days: List<LogbookDay> = emptyList(),
    /** The page was opened from a title: the filter "only this title" can be switched. */
    val canFilter: Boolean = false,
    /** Only the title the page was opened from is shown. */
    val filtered: Boolean = false,
    /** Entries older than the loaded days exist ("load older"). */
    val hasOlder: Boolean = false,
    val online: Boolean = true,
    /** The local date the day labels ("today", "yesterday") count from. */
    val today: LocalDate? = null,
    /** How many periods of [LogbookViewModel.DAYS_PER_PAGE] days this state shows. */
    val pages: Int = 1,
)

/**
 * The listening log page: the newest [DAYS_PER_PAGE] days first, [loadOlder] adds as many each time. Opened from a title
 * ([openedFor]) it starts filtered to it; the filter can be switched off. Everything comes from Room; on opening, the
 * server's sessions are asked for in the background (the title's, and the account's at most every 30 minutes).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LogbookViewModel(
    private val openedFor: String?,
    accounts: AccountStore,
    private val repo: LogbookRepository,
    private val jumps: LogbookJumps,
    connection: Flow<ConnectionState>,
    /** Asks the server for the account's newest sessions (throttled). */
    private val syncSessions: suspend (serverId: String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : ViewModel() {
    @Inject constructor(
        savedState: SavedStateHandle, accounts: AccountStore, repo: LogbookRepository, jumps: LogbookJumps, api: ApiProvider,
        sessions: ListeningSessionSync,
    ) : this(savedState.toRoute<Logbook>().itemKey, accounts, repo, jumps, api.connection, sessions::syncIfDue)

    private val account: StateFlow<String?> = accounts.account.map { it?.serverId }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val online: Flow<Boolean> = connection.map { it is ConnectionState.Online }.distinctUntilChanged()
    private val filterOn = MutableStateFlow(openedFor != null)
    private val pages = MutableStateFlow(1)

    private data class Query(val serverId: String?, val filtered: Boolean, val pages: Int)

    val state: StateFlow<LogbookUiState> = combine(account, filterOn, pages, ::Query).flatMapLatest { q ->
        val sid = q.serverId ?: return@flatMapLatest flowOf(LogbookUiState(loading = false, canFilter = openedFor != null, filtered = q.filtered))
        val key = openedFor.takeIf { q.filtered }
        val owner = key?.let { DeviceLibrary.serverFor(sid, it) } ?: sid
        val z = zone()
        val today = Instant.ofEpochMilli(clock()).atZone(z).toLocalDate()
        val since = today.minusDays(q.pages.toLong() * DAYS_PER_PAGE - 1).atStartOfDay(z).toInstant().toEpochMilli()
        combine(repo.observeItems(owner, key, since), repo.observeOldest(owner, key), online) { items, oldest, on ->
            LogbookUiState(
                loading = false, days = groupByDay(items, z), canFilter = openedFor != null, filtered = q.filtered,
                hasOlder = oldest != null && oldest < since, online = on, today = today, pages = q.pages,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LogbookUiState(canFilter = openedFor != null, filtered = openedFor != null))

    init {
        viewModelScope.launch {
            val sid = account.filterNotNull().first()
            withTimeoutOrNull(ONLINE_WAIT_MS) { online.first { it } } ?: return@launch
            try {
                openedFor?.takeUnless { DeviceLibrary.isLocalKey(it) }?.let { repo.refresh(sid, it) }
                syncSessions(sid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "listening log not refreshed", e) // the stored entries stay
            }
        }
    }

    fun setFiltered(on: Boolean) {
        if (openedFor != null) filterOn.value = on
    }

    private var olderJob: Job? = null

    /**
     * "Load older": the next [DAYS_PER_PAGE] days. The oldest start counts rows the log never shows (too short, the server
     * copy of this device's session), so a period may bring nothing: then it goes on to the next, until an entry comes
     * or nothing older is left (at most [MAX_OLDER_STEPS] periods per tap).
     */
    fun loadOlder() {
        if (olderJob?.isActive == true) return
        olderJob = viewModelScope.launch {
            val shown = state.value.days.sumOf { it.items.size }
            repeat(MAX_OLDER_STEPS) {
                val target = pages.value + 1
                pages.value = target
                val s = state.first { !it.loading && it.pages == target }
                if (s.days.sumOf { it.items.size } > shown || !s.hasOlder) return@launch
            }
        }
    }

    /** Plays the entry's title from its start ([fromStart]) or its end; a title the device does not know stays untouched. */
    fun jump(item: LogbookItem, fromStart: Boolean) {
        val e = item.entry
        if (!item.known || e.itemKey.isEmpty()) return
        jumps.jump(account.value, e.serverId, e.itemKey, if (fromStart) e.startSec else e.endSec)
    }

    companion object {
        private const val TAG = "LogbookViewModel"
        const val DAYS_PER_PAGE = 90
        private const val MAX_OLDER_STEPS = 40
        private const val ONLINE_WAIT_MS = 10_000L

        /** Entries by the local day they started on (an entry over midnight stays on its first day), newest first. */
        fun groupByDay(items: List<LogbookItem>, zone: ZoneId): List<LogbookDay> =
            items.groupBy { Instant.ofEpochMilli(it.entry.startedAt).atZone(zone).toLocalDate() }
                .map { (date, list) -> LogbookDay(date, list.sortedByDescending { it.entry.startedAt }) }
                .sortedByDescending { it.date }
    }
}
