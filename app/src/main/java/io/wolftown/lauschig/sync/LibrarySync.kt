package io.wolftown.lauschig.sync

import io.wolftown.lauschig.local.DeviceLibrary
import io.wolftown.lauschig.absapi.library.LibraryApi
import io.wolftown.lauschig.absapi.library.EpisodeDto
import io.wolftown.lauschig.absapi.library.LibraryItemDto
import androidx.room.withTransaction
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.dao.AudioFileDao
import io.wolftown.lauschig.db.dao.ChapterDao
import io.wolftown.lauschig.db.dao.DownloadDao
import io.wolftown.lauschig.db.dao.EpisodeDao
import io.wolftown.lauschig.db.dao.ItemDao
import io.wolftown.lauschig.db.dao.LibraryDao
import io.wolftown.lauschig.db.dao.ProgressDao
import io.wolftown.lauschig.db.entities.AudioFileEntity
import io.wolftown.lauschig.db.entities.ChapterEntity
import io.wolftown.lauschig.db.entities.DownloadState
import io.wolftown.lauschig.db.entities.EpisodeEntity
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.db.entities.LibraryEntity
import io.wolftown.lauschig.db.parseMinifiedSeries
import io.wolftown.lauschig.db.seriesSortKey
import io.wolftown.lauschig.diagnostics.Log
import io.wolftown.lauschig.download.DownloadManager
import io.wolftown.lauschig.net.ApiProvider
import io.wolftown.lauschig.playback.PlayableKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/** Pulls libraries and items into Room. Local-only data (downloads, progress) is never touched. */
class LibrarySync(
    /** The API of that account: null while offline and whenever it is not the signed-in one ([ApiProvider.libraryApi]). */
    private val api: (serverId: String) -> Flow<LibraryApi?>,
    private val libraries: LibraryDao,
    private val items: ItemDao,
    private val chapters: ChapterDao,
    private val audioFiles: AudioFileDao,
    private val progress: ProgressDao,
    private val downloads: DownloadDao,
    private val episodes: EpisodeDao,
    /** Runs the block in one DB transaction (rolled back on exception). */
    private val transaction: suspend (suspend () -> Unit) -> Unit,
    /** Queues a title again whose complete download lost files to a change on the server (row already QUEUED). */
    private val downloadAgain: suspend (serverId: String, key: String) -> Unit = { _, _ -> },
    private val stamps: SyncStamps = InMemorySyncStamps(),
    private val clock: () -> Long = System::currentTimeMillis,
    /** [api] for the lists of [syncAll], with more patience ([ApiProvider.listApi]). */
    private val lists: (serverId: String) -> Flow<LibraryApi?> = api,
) {
    @Inject constructor(
        apiProvider: ApiProvider,
        libraries: LibraryDao,
        items: ItemDao,
        chapters: ChapterDao,
        audioFiles: AudioFileDao,
        progress: ProgressDao,
        downloads: DownloadDao,
        episodes: EpisodeDao,
        db: LauschigDatabase,
        manager: DownloadManager,
        stamps: SyncStamps,
    ) : this(
        apiProvider::libraryApi, libraries, items, chapters, audioFiles, progress, downloads, episodes, { block -> db.withTransaction { block() } },
        downloadAgain = { serverId, key -> manager.enqueue(serverId, key) }, stamps = stamps, lists = apiProvider::listApi,
    )

    /**
     * Syncs every library. Offline (no API) is a no-op. A failing library does not stop the others, but
     * the first failure is rethrown at the end so callers can retry. Server-missing items are only removed
     * from a library whose pages were all fetched and add up to the reported total.
     *
     * [background]: the periodic run. It reads the whole catalog (every page with its descriptions, also over mobile data)
     * at most once per [CATALOG_INTERVAL_MS]; the libraries and the newest episodes are read every time.
     */
    suspend fun syncAll(serverId: String, background: Boolean = false) {
        if (DeviceLibrary.isLocal(serverId)) return
        val api = lists(serverId).first() ?: return
        val remote = api.libraries().libraries
        libraries.upsertFromServer(
            remote.map { LibraryEntity(serverId, it.id, it.name, it.mediaType, it.displayOrder) },
        )
        removeVanishedLibraries(serverId, remote.map { it.id }.toSet())
        val last = stamps.get(catalogStamp(serverId))
        val catalogDue = !background || last == null || clock() - last !in 0 until CATALOG_INTERVAL_MS
        var failure: Exception? = null
        for (lib in remote) {
            if (catalogDue) try {
                syncLibrary(api, serverId, lib.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (failure == null) failure = e else failure.addSuppressed(e)
            }
            if (lib.mediaType.equals("podcast", ignoreCase = true)) syncRecentEpisodes(api, serverId, lib.id)
        }
        failure?.let { throw it }
        if (catalogDue) stamps.set(catalogStamp(serverId), clock())
    }

    /**
     * Libraries deleted on the server or taken from this account: their titles go like single vanished titles. The library
     * stays for as long as a title of it is kept. An empty answer removes nothing: a server that is just being set up again
     * looks the same as an account without any library.
     */
    private suspend fun removeVanishedLibraries(serverId: String, remote: Set<String>) {
        if (remote.isEmpty()) return
        for (gone in libraries.getAll(serverId).filter { it.id !in remote }) {
            transaction {
                removeVanished(serverId, items.idsInLibrary(serverId, gone.id))
                libraries.deleteIfEmpty(serverId, gone.id)
            }
        }
    }

    /** Titles the server no longer has: kept as orphaned with progress or a download, removed otherwise. */
    private suspend fun removeVanished(serverId: String, ids: Collection<String>) {
        val (keep, drop) = ids.partition { progress.hasAnyForItem(serverId, it) || downloads.hasAnyForItem(serverId, it) }
        if (keep.isNotEmpty()) items.setOrphaned(serverId, keep, true)
        if (drop.isNotEmpty()) items.deleteByIds(serverId, drop)
    }

    /** Marks the library's newest unheard episodes as `recent`. Best effort: a failure never fails the sync. */
    private suspend fun syncRecentEpisodes(api: LibraryApi, serverId: String, libraryId: String) {
        try {
            val fetched = api.recentEpisodes(libraryId, RECENT_LIMIT, 0).episodes.filter { it.libraryItemId != null }
            // Flags are reset only after a successful fetch, so a failure keeps the previous set.
            val incomplete = mutableListOf<String>()
            transaction {
                episodes.replaceRecent(serverId, libraryId, fetched.map { it.toEntity(serverId, it.libraryItemId!!, recent = true) })
                fetched.forEach { ep -> storeEpisodeFiles(serverId, ep.libraryItemId!!, ep)?.let { incomplete += it } }
            }
            restoreDownloads(serverId, incomplete)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // keep the previous recent set
        }
    }

    private suspend fun syncLibrary(api: LibraryApi, serverId: String, libraryId: String) {
        val before = items.getByLibrary(serverId, libraryId).associateBy { it.id }
        val seen = HashSet<String>()
        var page = 0
        var total: Int
        do {
            val result = api.items(libraryId, PAGE_SIZE, page, 1)
            total = result.total
            val mapped = result.results.map { dto -> dto.toListEntity(serverId).withKnownSeries(before[dto.id], dto.media.metadata.seriesName) }
            // Only what changed is written: every write makes all readers of the catalog read it again.
            items.upsertFromList(mapped.filter { m -> before[m.id]?.let { it.sameInList(m) } != true })
            val stale = mapped.filter { m -> before[m.id]?.let { it.detailsLoaded && isStale(it, m) } == true }.map { it.id }
            if (stale.isNotEmpty()) items.invalidateDetails(serverId, stale)
            val added = mapped.count { seen.add(it.id) }
            page++
            // A page without new ids (empty, or a server ignoring `page`) ends the loop; the count check below blocks deletion.
        } while (added > 0 && seen.size < total)

        if (seen.size != total) return
        removeVanished(serverId, before.keys - seen)
    }

    /**
     * Details are stale once the title changed on the server (`updatedAt`: chapters, files, episodes, description), or its
     * series or episode count did. What is stored stays until they are fetched again.
     */
    private fun isStale(old: ItemEntity, new: ItemEntity): Boolean =
        old.updatedAt != new.updatedAt || old.seriesName != new.seriesName || old.numEpisodes != new.numEpisodes

    /**
     * The list names a series only as text ("Name #3, Other #1"), which cuts a name with a comma short. While that text
     * still starts with the series the details named, those are the better source.
     */
    private fun ItemEntity.withKnownSeries(old: ItemEntity?, listed: String?): ItemEntity {
        val name = old?.takeIf { it.seriesId != null }?.seriesName ?: return this
        val full = name + old.seriesSequence?.takeIf { it.isNotBlank() }?.let { " #$it" }.orEmpty()
        if (listed == null || (listed != full && !listed.startsWith("$full, "))) return this
        return copy(seriesName = name, seriesSequence = old.seriesSequence, seriesSortKey = old.seriesSortKey)
    }

    /** True if the list brings nothing new for this row (the columns only the details fill are not compared). */
    private fun ItemEntity.sameInList(listed: ItemEntity) =
        this == listed.copy(seriesId = seriesId, description = description, detailsLoaded = detailsLoaded)

    /**
     * Complete downloads whose files on the server are others now (nothing on the device matches them): they are loaded
     * again, under the usual rules. Until then the title streams.
     */
    private suspend fun restoreDownloads(serverId: String, keys: List<String>) {
        for (key in keys) {
            if (downloads.setStateIf(serverId, key, DownloadState.COMPLETE, DownloadState.QUEUED, null) == 0) continue
            try {
                downloadAgain(serverId, key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Never "waiting" without work behind it: paused, the user can start it again.
                Log.w(TAG, "a changed title was not queued again", e)
                downloads.setStateIf(serverId, key, DownloadState.QUEUED, DownloadState.PAUSED, null)
            }
        }
    }

    /** Same as [loadDetails]; reads better where only the episodes of a podcast are wanted. */
    suspend fun loadEpisodes(serverId: String, itemId: String) = loadDetails(serverId, itemId)

    /** Details for whatever a playable key points at: an episode key loads its podcast (and with it all of its episodes). */
    suspend fun loadDetailsForPlayable(serverId: String, key: String) = loadDetails(serverId, PlayableKey.parse(key).libraryItemId)

    /** Fetches the expanded item and stores details, chapters and audio files. */
    suspend fun loadDetails(serverId: String, itemId: String) {
        // A device title has no server details (the scan wrote everything); never ask the server for its id.
        if (DeviceLibrary.isLocal(serverId, itemId)) return
        val api = api(serverId).first() ?: return
        val dto = api.item(itemId, 1)
        val meta = dto.media.metadata
        val ref = meta.series.firstOrNull()
        val fallback = if (ref == null) parseMinifiedSeries(meta.seriesName) else null
        val seq = ref?.sequence ?: fallback?.second
        val entity = dto.toListEntity(serverId).copy(
            description = meta.description,
            seriesId = ref?.id,
            seriesName = ref?.name ?: fallback?.first,
            seriesSequence = seq,
            seriesSortKey = seriesSortKey(seq),
        )
        val incomplete = mutableListOf<String>()
        // Atomic; the item row (detailsLoaded = true) goes last so a failure never leaves it marked loaded.
        transaction {
            if (dto.mediaType.equals("podcast", ignoreCase = true)) {
                episodes.replaceForItem(serverId, itemId, dto.media.episodes.map { it.toEntity(serverId, itemId) })
                dto.media.episodes.forEach { ep -> storeEpisodeFiles(serverId, itemId, ep)?.let { incomplete += it } }
            }
            chapters.replaceFromServer(
                serverId, itemId,
                dto.media.chapters.mapIndexed { i, c -> ChapterEntity(serverId, itemId, i, c.start, c.end, c.title) },
            )
            val lost = audioFiles.replaceFromServer(
                serverId, itemId,
                dto.media.audioFiles.filterNot { it.exclude }.sortedBy { it.index }.map {
                    AudioFileEntity(serverId, itemId, it.index, it.ino, it.duration, it.metadata.size, it.metadata.ext.removePrefix("."))
                },
            )
            if (lost) incomplete += itemId
            items.upsertDetails(entity)
        }
        restoreDownloads(serverId, incomplete)
    }

    /**
     * The episode's single audio file (index 1) and chapters, stored under its playable key. Returns that key if its
     * download lost its file (see [AudioFileDao.replaceFromServer]).
     */
    private suspend fun storeEpisodeFiles(serverId: String, itemId: String, ep: EpisodeDto): String? {
        val key = PlayableKey.episode(itemId, ep.id)
        // No audio file in the payload: keep what is stored (it may be downloaded).
        val file = ep.audioFile ?: return null
        val lost = audioFiles.replaceFromServer(
            serverId, key,
            listOf(AudioFileEntity(serverId, key, 1, file.ino, file.duration, file.metadata.size, file.metadata.ext.removePrefix("."))),
        )
        chapters.replaceFromServer(serverId, key, ep.chapters.mapIndexed { i, c -> ChapterEntity(serverId, key, i, c.start, c.end, c.title) })
        return key.takeIf { lost }
    }

    private fun LibraryItemDto.toListEntity(serverId: String): ItemEntity {
        val m = media.metadata
        val series = parseMinifiedSeries(m.seriesName)
        return ItemEntity(
            serverId = serverId,
            id = id,
            libraryId = libraryId,
            title = m.title,
            subtitle = m.subtitle,
            // Podcasts carry the author in `author`, books in `authorName`.
            author = m.authorName ?: m.author,
            narrator = m.narratorName,
            seriesName = series?.first,
            seriesSequence = series?.second,
            seriesSortKey = seriesSortKey(series?.second),
            durationSec = media.duration ?: 0.0,
            coverUpdatedAt = updatedAt,
            genres = m.genres,
            tags = media.tags,
            updatedAt = updatedAt,
            addedAt = addedAt,
            publishedYear = m.publishedYear?.takeIf { it.isNotBlank() },
            asin = m.asin?.takeIf { it.isNotBlank() },
            language = m.language?.takeIf { it.isNotBlank() },
            numEpisodes = media.numEpisodes ?: media.episodes.size,
        )
    }

    companion object {
        const val PAGE_SIZE = 200
        const val RECENT_LIMIT = 30

        /** How often the periodic sync reads the whole catalog, as the collections ([CollectionSync.MIN_INTERVAL_MS]). */
        const val CATALOG_INTERVAL_MS = 6 * 60 * 60 * 1000L
        private const val TAG = "LibrarySync"
        private fun catalogStamp(serverId: String) = "catalog:$serverId"
    }
}

/** Episode row from a server episode (expanded item, recent episodes, playlist entries). */
internal fun EpisodeDto.toEntity(serverId: String, itemId: String, recent: Boolean = false) = EpisodeEntity(
    serverId = serverId,
    itemId = itemId,
    id = id,
    title = title,
    subtitle = subtitle,
    description = description,
    publishedAt = publishedAt ?: 0,
    durationSec = duration ?: audioFile?.duration ?: 0.0,
    sizeBytes = size ?: audioFile?.metadata?.size ?: 0,
    recent = recent,
)
