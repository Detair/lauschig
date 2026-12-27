package io.wolftown.lauschig.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.R
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.auto.awaitOnline
import io.wolftown.lauschig.connection.AddressResolver
import io.wolftown.lauschig.connection.CONNECTION_ANSWER_WAIT_MS
import io.wolftown.lauschig.connection.awaitConnectionAnswer
import io.wolftown.lauschig.db.dao.CatalogDao
import io.wolftown.lauschig.net.ApiProvider
import io.wolftown.lauschig.sync.SyncTrigger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** The library sync as the pages show it: whether one runs, whether the library has yet to arrive, and a refresh by hand. */
@HiltViewModel
class LibraryRefreshViewModel(
    /** Starts a library sync now. */
    private val requestSync: () -> Unit,
    /** Whether such a sync is waiting or running. */
    private val syncRunning: Flow<Boolean>,
    /** Whether the account's library holds no title yet. */
    libraryEmpty: Flow<Boolean>,
    /** Whether the server is reachable, after trying again if it was not. */
    private val connect: suspend () -> Boolean,
    private val messages: AppMessages,
) : ViewModel() {

    @OptIn(ExperimentalCoroutinesApi::class)
    @Inject constructor(
        sync: SyncTrigger, accounts: AccountStore, catalogDao: CatalogDao, api: ApiProvider, resolver: AddressResolver, messages: AppMessages,
    ) : this(
        sync::syncNow, sync.nowRunning(),
        libraryEmpty = accounts.account.map { it?.serverId }.distinctUntilChanged()
            .flatMapLatest { sid -> if (sid == null) flowOf(false) else catalogDao.observeVersion(sid).map { it.count == 0 } },
        connect = {
            awaitConnectionAnswer(api.connection, api.checking, CONNECTION_ANSWER_WAIT_MS) || run {
                resolver.recheck()
                awaitOnline(api.connection, RECONNECT_WAIT_MS)
            }
        },
        messages,
    )

    /**
     * A library sync is waiting or running, whoever started it: also the first one after a sign-in, when the library is still
     * empty only because nothing has arrived yet.
     */
    val syncing: StateFlow<Boolean> = syncRunning.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** [syncing] while the library holds nothing at all: it is on its way, not empty. (Offline such a sync only waits; the page knows.) */
    val firstLoad: StateFlow<Boolean> = combine(syncRunning, libraryEmpty) { running, empty -> running && empty }
        .distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _refreshing = MutableStateFlow(false)

    /** A refresh started here is under way: until the sync has run (or [REFRESH_TIMEOUT_MS]), or the server did not answer. */
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /**
     * Starts a library sync unless one is already waiting or running (it is not restarted), and shows it. Without a
     * connection it tries for one first, and says so if the server does not answer: a sync would only wait for the network.
     */
    fun refreshLibrary() {
        if (_refreshing.value) return
        _refreshing.value = true
        viewModelScope.launch {
            try {
                if (!connect()) {
                    messages.show(R.string.library_refresh_offline)
                    return@launch
                }
                if (!syncRunning.first()) requestSync()
                withTimeoutOrNull(REFRESH_TIMEOUT_MS) { syncRunning.dropWhile { !it }.first { !it } }
            } finally {
                _refreshing.value = false
            }
        }
    }

    companion object {
        const val REFRESH_TIMEOUT_MS = 60_000L
        private const val RECONNECT_WAIT_MS = 6_000L
    }
}

/** A page of the library: pulling its list down fetches the library again. Without [onRefresh] just the page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullToRefreshPage(refreshing: Boolean, onRefresh: (() -> Unit)?, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    if (onRefresh == null) Box(modifier, content = content)
    else PullToRefreshBox(refreshing, onRefresh, modifier.testTag("pullToRefresh"), content = content)
}
