package io.wolftown.lauschig.download

import io.wolftown.lauschig.absapi.library.coverUrl
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.db.dao.DownloadDao
import io.wolftown.lauschig.playback.PlayableKey
import io.wolftown.lauschig.sync.InMemorySyncStamps
import io.wolftown.lauschig.sync.SyncStamps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject

/**
 * Fetches the covers complete downloads are missing (the download itself does not fail for one). Runs with the sync, at
 * most once a day: a title without a cover on the server would be asked for again every time.
 */
class MissingCovers(
    private val env: DownloadEnvironment,
    private val downloads: DownloadDao,
    private val files: DownloadFiles,
    private val stamps: SyncStamps = InMemorySyncStamps(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject constructor(env: DownloadEnvironment, downloads: DownloadDao, files: DownloadFiles, stamps: SyncStamps) :
        this(env, downloads, files, stamps, System::currentTimeMillis)

    suspend fun loadIfDue(serverId: String) {
        val stamp = "covers:$serverId"
        val last = stamps.get(stamp)
        if (last != null && clock() - last in 0 until INTERVAL_MS) return
        val missing = downloads.observeCompleteIds(serverId).first().filter { key ->
            withContext(Dispatchers.IO) {
                try {
                    // Its directory is there: not one on a card that is out.
                    files.itemDir(serverId, key).isDirectory && !files.coverFile(serverId, key).isFile
                } catch (_: FatalDownloadException) {
                    false
                }
            }
        }
        if (missing.isNotEmpty()) {
            val online = withTimeoutOrNull(5_000) { env.connection.first { it is ConnectionState.Online } } as? ConnectionState.Online ?: return
            if (env.signedIn() != serverId) return
            val client = env.client(serverId, online.baseUrl)
            for (key in missing) {
                try {
                    files.downloadCover(client, online.baseUrl, serverId, key)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // This one stays without; the others still get theirs.
                }
            }
        }
        stamps.set(stamp, clock())
    }

    private companion object {
        const val INTERVAL_MS = 24 * 60 * 60 * 1000L
    }
}

/** Stores the cover of [itemId] next to its audio files, unless it is there or the server has none. */
internal suspend fun DownloadFiles.downloadCover(client: OkHttpClient, base: HttpUrl, serverId: String, itemId: String) = withContext(Dispatchers.IO) {
    val cover = coverFile(serverId, itemId)
    if (cover.isFile && cover.length() > 0) return@withContext
    cover.parentFile!!.mkdirs()
    val part = File(cover.path + ".part")
    client.newCall(Request.Builder().url(coverUrl(base, PlayableKey.parse(itemId).libraryItemId)).build()).execute().use { resp ->
        if (resp.code == 404) return@withContext // item without a cover
        if (!resp.isSuccessful) throw IOException("http_${resp.code}")
        FileOutputStream(part).use { out -> resp.body.byteStream().use { it.copyTo(out) } }
    }
    Files.move(part.toPath(), cover.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}
