package io.wolftown.lauschig.absapi.me

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** `MediaProgress.getOldMediaProgress()`; `lastUpdate` is epoch millis. Shared by `AbsUser` and `GET /api/me`. */
@Serializable
data class MediaProgressDto(
    /** Null for rows the server could not attribute to an item. */
    val libraryItemId: String? = null,
    val episodeId: String? = null,
    val currentTime: Double,
    val duration: Double,
    val progress: Double,
    val isFinished: Boolean,
    val lastUpdate: Long,
    /** Removed from "continue listening" by the user; the server resets it when the position changes. */
    val hideFromContinueListening: Boolean = false,
    /** When the server first saw it finished (epoch ms); null while it is not. */
    val finishedAt: Long? = null,
)

/**
 * Body of `PATCH /api/me/progress/:libraryItemId`; null fields are not sent and stay as they are on the server.
 *
 * Two rules of the server (`MediaProgress.applyProgressUpdate`) decide what may be sent together:
 * - [isFinished] = false on a finished title sets its position to 0 and ignores [currentTime].
 * - A finished title whose position changes is not finished any more, unless less than ten seconds are left – also
 *   when the same update says [isFinished] = true.
 */
@Serializable
data class ProgressUpdate(
    val currentTime: Double?,
    val duration: Double,
    val progress: Double,
    val isFinished: Boolean? = null,
    val hideFromContinueListening: Boolean? = null,
    /** When it was heard (epoch ms); the server takes its own clock without it, and always for a row it has to create. */
    val lastUpdate: Long? = null,
)

/**
 * A listening session recorded on the device, uploaded via `POST /api/session/local-all`.
 * Times are seconds, `startedAt`/`updatedAt` epoch millis. The server creates the row from this JSON
 * (`PlaybackSession.getFromOld`) and fills library/book ids itself.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LocalSessionDto(
    val id: String,
    val libraryItemId: String,
    val episodeId: String? = null,
    val mediaType: String,
    val displayTitle: String,
    val duration: Double,
    val startTime: Double,
    val currentTime: Double,
    val timeListening: Double,
    val startedAt: Long,
    val updatedAt: Long,
    val deviceInfo: DeviceInfoDto,
    val displayAuthor: String? = null,
    /** "YYYY-MM-DD" of the session; the server uses it for listening statistics. */
    val date: String? = null,
    val dayOfWeek: String? = null,
    /** 3 = PlayMethod.LOCAL. */
    @EncodeDefault val playMethod: Int = PLAY_METHOD_LOCAL,
    @EncodeDefault val mediaPlayer: String = "lauschig",
) {
    companion object {
        const val PLAY_METHOD_LOCAL = 3
    }
}

/** Body of `POST /api/session/local-all`; the server reads the device from the top-level `deviceInfo`. */
@Serializable
data class LocalSessionsBody(
    val sessions: List<LocalSessionDto>,
    val deviceInfo: DeviceInfoDto? = null,
)

/** Client-supplied fields of the server's `DeviceInfo`. */
@Serializable
data class DeviceInfoDto(
    val deviceId: String? = null,
    val clientName: String? = null,
    val clientVersion: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val sdkVersion: String? = null,
    val deviceName: String? = null,
) {
    /** What a list of sessions calls the device: its name, else its model, else the client's name; null for none. */
    fun displayName(): String? =
        deviceName?.takeIf { it.isNotBlank() } ?: model?.takeIf { it.isNotBlank() } ?: clientName?.takeIf { it.isNotBlank() }
}

@Serializable
data class LocalSessionsResult(val results: List<LocalSessionResult>)

@Serializable
data class LocalSessionResult(
    val id: String,
    val success: Boolean,
    val progressSynced: Boolean? = null,
    val error: String? = null,
)
