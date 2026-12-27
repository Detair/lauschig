package io.wolftown.lauschig.ui.connection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.auto.awaitOnline
import io.wolftown.lauschig.connection.AddressResolver
import io.wolftown.lauschig.connection.ConnectionLog
import io.wolftown.lauschig.connection.ConnectionLogState
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.connection.ConnectionStatusMapper
import io.wolftown.lauschig.connection.ConnectionStatusUi
import io.wolftown.lauschig.connection.LocalAddressRule
import io.wolftown.lauschig.connection.LocalAddressUse
import io.wolftown.lauschig.connection.NetworkDescription
import io.wolftown.lauschig.connection.NetworkInfo
import io.wolftown.lauschig.connection.ProbeRecord
import io.wolftown.lauschig.connection.ReconnectState
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.connection.SyncInfo
import io.wolftown.lauschig.db.dao.ProgressDao
import io.wolftown.lauschig.db.dao.SessionDao
import io.wolftown.lauschig.local.DeviceLibrary
import io.wolftown.lauschig.net.ApiProvider
import io.wolftown.lauschig.sync.ProgressSync
import io.wolftown.lauschig.sync.SyncStamps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlinx.coroutines.flow.update

/** Device facts read when the window opens, after a connection change and after "Neu verbinden". */
private data class Extras(val network: NetworkDescription?, val localUse: LocalAddressUse?, val sync: SyncInfo?, val blocked: Boolean)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ConnectionStatusViewModel(
    private val account: Flow<Account?>,
    connection: Flow<ConnectionState>,
    checking: Flow<Boolean>,
    log: Flow<ConnectionLogState>,
    private val network: () -> NetworkDescription?,
    private val localUse: suspend (ServerAddresses) -> LocalAddressUse,
    private val syncInfo: suspend (serverId: String) -> SyncInfo,
    /** Probes every address and restarts the shared probe loop ([AddressResolver.reconnect]); the probes' results. */
    private val reconnectAll: suspend (ServerAddresses) -> List<ProbeRecord>,
    /** True once the shared state is online within the given ms. */
    private val waitOnline: suspend (Long) -> Boolean,
    private val localNetworkBlocked: suspend (ServerAddresses) -> Boolean = { false },
) : ViewModel() {
    @Inject constructor(
        accounts: AccountStore,
        api: ApiProvider,
        log: ConnectionLog,
        resolver: AddressResolver,
        net: NetworkInfo,
        progress: ProgressDao,
        sessions: SessionDao,
        stamps: SyncStamps,
        rule: LocalAddressRule,
    ) : this(
        accounts.account, api.connection, api.checking, log.state, net::describe, rule::use,
        syncInfo = { sid ->
            SyncInfo(
                lastSyncAt = stamps.get(ProgressSync.stampKey(sid)),
                dirtyProgress = progress.dirty(sid).count { !DeviceLibrary.isLocalKey(it.itemId) },
                unsentSessions = sessions.unsynced(sid).count { !DeviceLibrary.isLocalKey(it.itemId) },
            )
        },
        reconnectAll = { resolver.reconnect(it) },
        waitOnline = { ms -> awaitOnline(api.connection, ms) },
        localNetworkBlocked = rule::needsPermission,
    )

    private val reconnect = MutableStateFlow<ReconnectState?>(null)
    private val refreshTick = MutableStateFlow(0)

    private val extras: Flow<Extras> = combine(account, connection.map { it is ConnectionState.Online }.distinctUntilChanged(), refreshTick) { a, _, _ -> a }
        .mapLatest { a ->
            Extras(
                network = safe { network() },
                localUse = a?.addresses?.let { safe { localUse(it) } },
                sync = a?.serverId?.let { sid -> safe { syncInfo(sid) } },
                blocked = a?.addresses?.let { safe { localNetworkBlocked(it) } } == true,
            )
        }
        .onStart { emit(Extras(null, null, null, false)) }

    val state: StateFlow<ConnectionStatusUi> = combine(account, connection, checking, log, extras, reconnect) { values ->
        @Suppress("UNCHECKED_CAST")
        ConnectionStatusMapper.map(
            account = values[0] as Account?,
            connection = values[1] as ConnectionState,
            checking = values[2] as Boolean,
            log = values[3] as ConnectionLogState,
            network = (values[4] as Extras).network,
            localUse = (values[4] as Extras).localUse,
            sync = (values[4] as Extras).sync,
            reconnect = values[5] as ReconnectState?,
            localNetworkBlocked = (values[4] as Extras).blocked,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ConnectionStatusUi())

    /** "Neu verbinden": probes all addresses now, then waits up to [RECONNECT_WAIT_MS] for the shared state. */
    fun reconnect() {
        if (reconnect.value == ReconnectState.Running) return
        viewModelScope.launch {
            val addresses = account.first()?.addresses ?: return@launch
            reconnect.value = ReconnectState.Running
            val online = try {
                // Connected only if an address answered just now: the shared state may still hold an old Online.
                reconnectAll(addresses).any { it.ok } && waitOnline(RECONNECT_WAIT_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            reconnect.value = ReconnectState.Done(online)
            refreshTick.value++
        }
    }

    /** What the device says about its network and the permissions now. */
    fun refresh() = refreshTick.update { it + 1 }

    /** Back from Android's question about the local network: what it says now, and a new check. */
    fun localNetworkAnswered() {
        refresh()
        reconnect()
    }

    private inline fun <T> safe(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        const val RECONNECT_WAIT_MS = 10_000L
    }
}
