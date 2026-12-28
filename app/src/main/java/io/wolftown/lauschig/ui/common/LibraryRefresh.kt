package io.wolftown.lauschig.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.R
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.connection.AddressResolver
import io.wolftown.lauschig.connection.reachServerNow
import io.wolftown.lauschig.db.dao.CatalogDao
import io.wolftown.lauschig.net.ApiProvider
import io.wolftown.lauschig.sync.NowSync
import io.wolftown.lauschig.sync.SyncTrigger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
    /** Starts a library sync now, unless one is under way already. */
    private val requestSync: suspend () -> Unit,
    /** How such a sync is doing. */
    private val sync: Flow<NowSync>,
    /** Whether the account's library holds no title yet. */
    private val libraryEmpty: Flow<Boolean>,
    /** Whether the server answers right now. */
    private val connect: suspend () -> Boolean,
    private val messages: AppMessages,
) : ViewModel() {

    @OptIn(ExperimentalCoroutinesApi::class)
    @Inject constructor(
        sync: SyncTrigger, accounts: AccountStore, catalogDao: CatalogDao, api: ApiProvider, resolver: AddressResolver, messages: AppMessages,
    ) : this(
        sync::ensureNow, sync.nowSync(),
        libraryEmpty = accounts.account.map { it?.serverId }.distinctUntilChanged()
            .flatMapLatest { sid -> if (sid == null) flowOf(false) else catalogDao.observeVersion(sid).map { it.count == 0 } },
        connect = {
            val addresses = accounts.account.first()?.addresses
            addresses != null && reachServerNow({ resolver.resolve(addresses) }, api.connection, resolver::recheck, REACH_WAIT_MS)
        },
        messages,
    )

    /**
     * A library sync is waiting or running, whoever started it: also the first one after a sign-in, when the library is still
     * empty only because nothing has arrived yet.
     */
    val syncing: StateFlow<Boolean> = sync.map { it.pending }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _refreshing = MutableStateFlow(false)

    /**
     * [syncing] while the library holds nothing at all: it is on its way, not empty. Once a try has failed it is
     * [firstLoadFailed] instead, unless somebody asked for another one. (Offline such a sync only waits; the page knows.)
     */
    val firstLoad: StateFlow<Boolean> = combine(sync, libraryEmpty, _refreshing) { s, empty, asked -> empty && s.pending && (asked || !s.failedBefore) }
        .distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /**
     * The library holds nothing, and fetching it has failed. The sync does try again by itself, but ever later, and with a
     * server that is too slow it fails each time: the page says so and offers [refreshLibrary].
     */
    val firstLoadFailed: StateFlow<Boolean> = combine(sync, libraryEmpty, _refreshing) { s, empty, asked -> empty && s.pending && s.failedBefore && !asked }
        .distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** A refresh started here is under way: until the sync has run (or [REFRESH_TIMEOUT_MS]), or the server did not answer. */
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /**
     * Asks the server whether it answers, says so if it does not (a sync would only wait for it), and else starts a library
     * sync and shows it. One that is running already is shown and not restarted. One that is not done in time is no longer
     * shown, which is said too: it goes on in the background.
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
                requestSync()
                val result = withTimeoutOrNull(REFRESH_TIMEOUT_MS) { sync.first { it.tried } }
                // A long sync, or a failed one: did the server go away during it, or is it only too slow?
                if (result?.pending != false) {
                    if (!connect()) messages.show(R.string.library_refresh_offline)
                    else if (!libraryEmpty.first()) messages.show(R.string.library_refresh_slow) // an empty page says it itself
                }
            } finally {
                _refreshing.value = false
            }
        }
    }

    companion object {
        const val REFRESH_TIMEOUT_MS = 60_000L
        private const val REACH_WAIT_MS = 8_000L
    }
}

/** Instead of the first library: it could not be fetched, "try again". For a [StatePage]. */
@Composable
fun LibraryLoadFailed(onRetry: (() -> Unit)?, verticalPadding: Dp) = EmptyState(
    Icons.Rounded.CloudOff, stringResource(R.string.library_load_failed), Modifier.testTag("libraryLoadFailed"),
    supporting = stringResource(R.string.library_load_failed_hint),
    action = onRetry?.let { retry -> { Button(onClick = retry, modifier = Modifier.testTag("retryLoad")) { Text(stringResource(R.string.state_retry)) } } },
    verticalPadding = verticalPadding,
)

/**
 * A page of the library: pulling its list down fetches the library again. Without [onRefresh] just the page. While the page
 * itself says that it is [loading], the pull's own indicator stays away: one is enough.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullToRefreshPage(
    refreshing: Boolean, onRefresh: (() -> Unit)?, modifier: Modifier = Modifier, loading: Boolean = false, content: @Composable BoxScope.() -> Unit,
) {
    if (onRefresh == null) Box(modifier, content = content)
    else PullToRefreshBox(refreshing && !loading, onRefresh, modifier.testTag("pullToRefresh"), content = content)
}
