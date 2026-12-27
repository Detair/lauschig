package io.wolftown.lauschig.connection

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How long a start (car, voice, playback resumption, a tap in the app) waits for the first connection check of a cold
 * start. The probe tries an unreachable home address for up to 3 s before the public one, so a fixed short wait
 * would call a reachable server "offline" on the first drive.
 */
const val CONNECTION_ANSWER_WAIT_MS = 10_000L

/**
 * True if the server is online; while the first check since the start is still running ([checking], see
 * `ApiProvider.checking`) it waits for its answer, at most [maxMs]. Unlike a fixed short wait this never calls a
 * slow first probe (an unreachable local address, then the public one) "offline".
 */
suspend fun awaitConnectionAnswer(connection: Flow<ConnectionState>, checking: Flow<Boolean>, maxMs: Long): Boolean =
    awaitOnlineAnswer(connection, checking, maxMs) != null

/**
 * The online state (the server to stream from) once the first check answered, or null: offline (no waiting when the
 * check already answered "offline"), or no answer within [maxMs].
 */
suspend fun awaitOnlineAnswer(connection: Flow<ConnectionState>, checking: Flow<Boolean>, maxMs: Long): ConnectionState.Online? =
    withTimeoutOrNull(maxMs) {
        combine(connection, checking) { state, pending -> state to pending }
            .first { (state, pending) -> state is ConnectionState.Online || !pending }
        // combine collects the two flows separately, so "no longer checking" can overtake the state published before it
        // (`ApiProvider` publishes the answer first): the answer is what the state says now, not what combine last saw.
        connection.first() as? ConnectionState.Online
    }

/** The pause before [reachServerNow] asks a second time: one failed probe is often just a busy link. */
private const val SECOND_TRY_MS = 1_000L

/**
 * Whether the server answers right now, for something the user is waiting for. The shared [connection] can still say
 * "online" for a server that has just gone (with one address it is not polled), so this asks the server ([resolve]) and
 * lets the shared state follow through [recheck] if it says something else. Takes at most [maxMs] for the answer.
 */
suspend fun reachServerNow(resolve: suspend () -> ConnectionState, connection: Flow<ConnectionState>, recheck: () -> Unit, maxMs: Long): Boolean {
    val found = withTimeoutOrNull(maxMs) {
        resolve() as? ConnectionState.Online ?: run {
            delay(SECOND_TRY_MS)
            resolve() as? ConnectionState.Online
        }
    }
    if (found == null) {
        recheck()
        return false
    }
    // Requests go where the shared state points: it has to be there before anything starts.
    if (withTimeoutOrNull(SECOND_TRY_MS) { connection.first() } != found) {
        recheck()
        withTimeoutOrNull(maxMs) { connection.first { it == found } }
    }
    return true
}
