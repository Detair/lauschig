package io.wolftown.lauschig.connection

import io.wolftown.lauschig.connection.ConnectionState.Via
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Checks whether the ABS server answers at [url] (see [OkHttpReachabilityProbe] for the timeouts; any failure means false). */
fun interface ReachabilityProbe {
    suspend fun isReachable(url: HttpUrl): Boolean

    /** Like [isReachable], with the reason of a failure for the Verbindungsstatus window (no headers, no tokens). */
    suspend fun check(url: HttpUrl): ProbeOutcome = ProbeOutcome(isReachable(url))
}

/** How the device is online right now (Verbindungsstatus window). */
data class NetworkDescription(val transports: Set<Transport>, val metered: Boolean, val validated: Boolean) {
    enum class Transport { WIFI, CELLULAR, ETHERNET, VPN, BLUETOOTH, OTHER }
}

interface NetworkInfo {
    /** Emits on every change of the default network; false means no usable network. */
    val isConnected: Flow<Boolean>

    /** SSID of the current Wi-Fi, or null if unknown, not on Wi-Fi or not permitted. */
    suspend fun currentSsid(): String?

    /** The default network now; null without a network (or where it cannot be read). */
    fun describe(): NetworkDescription? = null

    /** Identifies the default network as long as the device stays in it; another network has another one. Null: unknown. */
    fun networkId(): Long? = null

    /** The same for the connected Wi-Fi, also while a VPN is the default network. */
    fun wifiId(): Long? = null
}

/**
 * Decides whether the app talks to the local or the public server address, or is offline.
 * The re-check intervals while offline are virtual-time friendly (use [delay]).
 */
class AddressResolver(
    private val probe: ReachabilityProbe,
    private val networkInfo: NetworkInfo,
    /** First re-check while offline with a network; doubles up to [offlineRecheck]. */
    private val firstOfflineRecheck: Duration = 5.seconds,
    private val offlineRecheck: Duration = 60.seconds,
    /** Pause between the extra probes that confirm a drop from online to offline, or from the local address to the public one. */
    private val confirmDelay: Duration = 2.seconds,
    /** Re-check while online, for a server with two addresses only (see [states]). */
    private val onlineRecheck: Duration = 120.seconds,
    /** The same for a server with one address, while a screen is [watched]. */
    private val watchedRecheck: Duration = 30.seconds,
    /** [requestFailed] starts at most one re-check in this time. */
    private val failureRecheckPause: Duration = 60.seconds,
    /** Every probe and decision, for the Verbindungsstatus window. */
    private val log: ConnectionLog? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Where the local address is tried at all. */
    private val rule: LocalAddressRule = LocalAddressRule(networkInfo),
) {
    /** Bumped by [recheck]: the running [states] loops start over with a fresh probe. */
    private val rechecks = MutableStateFlow(0)

    /** How many screens want to know when the server goes, see [watched]. */
    private val watchers = MutableStateFlow(0)

    /** When [requestFailed] last started a re-check ([clock]); null before the first. */
    private val lastFailureRecheck = java.util.concurrent.atomic.AtomicReference<Long?>(null)

    suspend fun resolve(a: ServerAddresses): ConnectionState {
        if (!networkInfo.isConnected.first()) {
            log?.resolved(ConnectionState.Offline, clock(), noNetwork = true)
            return ConnectionState.Offline
        }
        val state = choose(a, ::probeLogged)
        log?.resolved(state, clock())
        return state
    }

    /**
     * Like [resolve] for addresses that are not the signed-in account's (the server of a saved profile): the same decision,
     * but nothing goes to the [log], which shows the signed-in account's connection.
     */
    suspend fun resolveElsewhere(a: ServerAddresses): ConnectionState =
        if (networkInfo.isConnected.first()) choose(a) { probe.check(it).ok } else ConnectionState.Offline

    private suspend fun choose(a: ServerAddresses, answers: suspend (HttpUrl) -> Boolean): ConnectionState {
        val tryLocal = a.local != null && rule.use(a) == LocalAddressUse.USED
        return when {
            tryLocal && answers(a.local!!) -> ConnectionState.Online(a.local, Via.LOCAL)
            a.public != null && answers(a.public) -> ConnectionState.Online(a.public, Via.PUBLIC)
            else -> ConnectionState.Offline
        }
    }

    /** Probes [url] and writes the result to the [log]. */
    private suspend fun probeLogged(url: HttpUrl): Boolean {
        val start = clock()
        val outcome = probe.check(url)
        val end = clock()
        log?.probed(ProbeRecord(url, outcome.ok, (end - start).coerceAtLeast(0), end, outcome.error))
        return outcome.ok
    }

    /** Running [states] loops probe again right away (instead of waiting for the next offline re-check). */
    fun recheck() = rechecks.update { it + 1 }

    /** The server at the local address [local] is not the account's: the public one takes over until the network changes. */
    fun localRefused(local: HttpUrl) {
        rule.refused(local)
        recheck()
    }

    /**
     * A request to the server failed on the network (a stream that broke off): probe again now instead of at the next
     * [onlineRecheck], so a dead local address gives way to the public one. At most once per [failureRecheckPause]: a
     * player that keeps failing must not restart the loop before its confirmations are through.
     */
    fun requestFailed() {
        val now = clock()
        val last = lastFailureRecheck.get()
        if (last != null && now - last in 0 until failureRecheckPause.inWholeMilliseconds) return
        if (lastFailureRecheck.compareAndSet(last, now)) recheck()
    }

    /**
     * A screen that shows whether the server is there came ([on]) or went. While one is up, a server with a single address is
     * re-checked too, and at once when the screen comes back: the TV has no page that asks the server by itself.
     */
    fun watched(on: Boolean) = watchers.update { (it + if (on) 1 else -1).coerceAtLeast(0) }

    /**
     * "Neu verbinden": probes every configured address at once (the local one also outside the home Wi-Fi, so the
     * window shows which one answers), then [recheck]s, so the shared connection state follows right away.
     */
    suspend fun reconnect(a: ServerAddresses): List<ProbeRecord> = coroutineScope {
        val urls = listOfNotNull(a.local, a.public).distinct()
        val results = urls.map { url ->
            async {
                val start = clock()
                val outcome = probe.check(url)
                val end = clock()
                ProbeRecord(url, outcome.ok, (end - start).coerceAtLeast(0), end, outcome.error).also { log?.probed(it) }
            }
        }.awaitAll()
        recheck()
        results
    }

    /**
     * Re-resolves on every network change, and while offline with a network after [firstOfflineRecheck], doubling up
     * to [offlineRecheck]. Going from online to offline while the network stays up needs [CONFIRM_ATTEMPTS] more
     * failed probes: a single failure is far more often a saturated link (a download running) than a vanished server.
     * [recheck] starts the loop over as if the network had changed.
     *
     * A server with a local and a public address is also re-checked every [onlineRecheck] while online: the network
     * can stay the same while the local address dies (the server moved, the Wi-Fi hands over to a guest network), or
     * comes back after the public one was chosen. Such a re-check leaves the local address for the public one only
     * after the same confirmations, so a busy link does not move a running stream back and forth. A network change,
     * [recheck] and [requestFailed] decide at once: there the local address is gone for a reason, and waiting would
     * keep the app on a dead address. A server with one address has nowhere else to go, so it is not polled; its
     * requests fail on their own and work again when the server does. Only while a screen is [watched] is it asked every
     * [watchedRecheck], with the same confirmations.
     */
    fun states(a: ServerAddresses): Flow<ConnectionState> = channelFlow {
        var last: ConnectionState? = null
        combine(networkInfo.isConnected, rechecks) { connected, _ -> connected }.collectLatest { connected ->
            var wait = firstOfflineRecheck
            // False for the first decision after a network change or a [recheck], true for the re-checks that follow.
            var periodic = false
            while (true) {
                var state = resolve(a)
                var attempts = 0
                while (needsConfirming(last, state, periodic) && connected && !leftOut(last, a) && attempts < CONFIRM_ATTEMPTS) {
                    delay(confirmDelay)
                    attempts++
                    state = resolve(a)
                }
                last = state
                send(state)
                periodic = true
                if (!connected) break
                if (state is ConnectionState.Online) {
                    wait = firstOfflineRecheck
                    when {
                        a.local != null && a.public != null -> delay(onlineRecheck)
                        watchers.value > 0 -> delay(watchedRecheck)
                        else -> watchers.first { it > 0 }
                    }
                } else {
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(offlineRecheck)
                }
            }
        }
    }.distinctUntilChanged()

    /** The address in use so far is one the [rule] does not allow any more: there is nothing to confirm. */
    private suspend fun leftOut(last: ConnectionState?, a: ServerAddresses): Boolean =
        (last as? ConnectionState.Online)?.via == Via.LOCAL && rule.use(a) != LocalAddressUse.USED

    /**
     * What one failed probe must not decide: from online to offline, and in a [periodic] re-check also from the local
     * address to the public one.
     */
    private fun needsConfirming(last: ConnectionState?, now: ConnectionState, periodic: Boolean): Boolean = when {
        last !is ConnectionState.Online -> false
        now is ConnectionState.Offline -> true
        else -> periodic && last.via == Via.LOCAL && (now as ConnectionState.Online).via == Via.PUBLIC
    }

    private companion object {
        const val CONFIRM_ATTEMPTS = 2
    }
}
