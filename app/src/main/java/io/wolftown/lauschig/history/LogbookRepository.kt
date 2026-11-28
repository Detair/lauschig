package io.wolftown.lauschig.history

import androidx.compose.runtime.Immutable
import io.wolftown.lauschig.absapi.me.MeApi
import io.wolftown.lauschig.db.dao.ChapterDao
import io.wolftown.lauschig.db.dao.EpisodeDao
import io.wolftown.lauschig.db.dao.HistoryDao
import io.wolftown.lauschig.db.dao.ItemDao
import io.wolftown.lauschig.db.dao.ListenLogDao
import io.wolftown.lauschig.db.dao.ListeningSessionDao
import io.wolftown.lauschig.db.dao.SessionDao
import io.wolftown.lauschig.db.entities.ChapterEntity
import io.wolftown.lauschig.db.entities.HistorySessionEntity
import io.wolftown.lauschig.local.DeviceLibrary
import io.wolftown.lauschig.net.ApiProvider
import io.wolftown.lauschig.playback.PlayableKey
import io.wolftown.lauschig.ui.common.CoverPathCache
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** An entry with what the list shows of its title, read from the local database. */
@Immutable
data class LogbookItem(
    val entry: LogbookEntry,
    /** The episode's or the book's title; the server session's for a title the device does not know; null for none. */
    val title: String?,
    val coverPath: String?,
    val coverVersion: Long,
    /** The chapter the entry starts in, if the title has chapters. */
    val chapterTitle: String?,
    /** The device knows the title: it can be played from the entry. */
    val known: Boolean,
)

/**
 * The listening log (works offline): this device's entries and sessions, and the account's server sessions as cached by
 * the statistics (`listening_sessions`) and per title (`history_sessions`). See [LogbookAggregation].
 */
class LogbookRepository(
    /** The API of that account: null while offline and whenever it is not the signed-in one ([ApiProvider.meApi]). */
    private val api: (serverId: String) -> Flow<MeApi?>,
    private val history: HistoryDao,
    private val sessions: SessionDao,
    private val listening: ListeningSessionDao,
    private val log: ListenLogDao,
    private val items: ItemDao,
    private val episodes: EpisodeDao,
    private val chapters: ChapterDao,
    /** The downloaded cover of a library item, if there is one (touches the file system). */
    private val coverPath: (serverId: String, itemId: String) -> String? = { _, _ -> null },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    @Inject constructor(
        apiProvider: ApiProvider, history: HistoryDao, sessions: SessionDao, listening: ListeningSessionDao, log: ListenLogDao,
        items: ItemDao, episodes: EpisodeDao, chapters: ChapterDao, covers: CoverPathCache,
    ) : this(apiProvider::meApi, history, sessions, listening, log, items, episodes, chapters, covers::pathFor)

    /**
     * Entries started at or after [since] (epoch ms), newest first. With [itemKey] those of that title on [serverId] (the
     * device library's id for a device title); without, every title of the account [serverId] and of the device library.
     */
    fun observe(serverId: String, itemKey: String?, since: Long): Flow<List<LogbookEntry>> {
        if (itemKey != null) {
            val server = if (DeviceLibrary.isLocal(serverId, itemKey)) flowOf(emptyList())
            else combine(listening.observeForKeySince(serverId, itemKey, since), history.observeForKeySince(serverId, itemKey, since), LogbookAggregation::mergeServer)
            return combine(log.observeForKey(serverId, itemKey, since), sessions.observeForKeySince(serverId, itemKey, since), server, LogbookAggregation::build)
        }
        val owners = owners(serverId)
        val server = if (DeviceLibrary.isLocal(serverId)) flowOf(emptyList())
        else combine(listening.observeSince(serverId, since), history.observeSince(serverId, since), LogbookAggregation::mergeServer)
        return combine(log.observeSince(owners, since), sessions.observeSinceIn(owners, since), server, LogbookAggregation::build)
    }

    /** [observe] with the titles, covers and chapters; the lookups run off the main thread. */
    fun observeItems(serverId: String, itemKey: String?, since: Long): Flow<List<LogbookItem>> =
        observe(serverId, itemKey, since).map { describe(it) }.flowOn(io)

    /** The oldest start the log of [observe] could show, null for none: whether older entries are left to load. */
    fun observeOldest(serverId: String, itemKey: String?): Flow<Long?> =
        if (itemKey != null) log.observeOldestForKey(serverId, itemKey) else log.observeOldest(owners(serverId), serverId)

    private fun owners(serverId: String) = listOf(serverId, DeviceLibrary.SERVER_ID).distinct()

    private class Title(val title: String?, val coverPath: String?, val coverVersion: Long, val known: Boolean)

    private suspend fun describe(entries: List<LogbookEntry>): List<LogbookItem> {
        val titles = HashMap<Pair<String, String>, Title>()
        val chapterLists = HashMap<Pair<String, String>, List<ChapterEntity>>()
        return entries.map { e ->
            val key = e.serverId to e.itemKey
            val t = titles.getOrPut(key) { title(e.serverId, e.itemKey) }
            val chapterList = if (e.itemKey.isEmpty()) emptyList() else chapterLists.getOrPut(key) { chapters.forItem(e.serverId, e.itemKey) }
            val chapter = chapterList.lastOrNull { it.startSec <= e.startSec + CHAPTER_SLACK_SEC }
            LogbookItem(e, t.title ?: e.serverTitle, t.coverPath, t.coverVersion, chapter?.title, t.known)
        }
    }

    private suspend fun title(serverId: String, key: String): Title {
        if (key.isEmpty()) return Title(null, null, 0, known = false)
        val parsed = PlayableKey.parse(key)
        val item = items.get(serverId, parsed.libraryItemId) ?: return Title(null, null, 0, known = false)
        val episodeId = parsed.episodeId
        val episode = if (episodeId != null) episodes.get(serverId, parsed.libraryItemId, episodeId) else null
        val name = episode?.title?.takeIf { it.isNotBlank() } ?: item.title.takeIf { it.isNotBlank() }
        return Title(name, coverPath(serverId, parsed.libraryItemId), item.coverUpdatedAt, known = true)
    }

    /** Replaces the per-title cache with the server's newest [LIMIT] sessions; offline is a no-op, a failure throws and keeps the cache. */
    suspend fun refresh(serverId: String, key: String) {
        if (DeviceLibrary.isLocal(serverId, key)) return // no server knows a device title; its log is this device's
        val api = api(serverId).first() ?: return
        val parsed = PlayableKey.parse(key)
        val episodeId = parsed.episodeId
        val page = if (episodeId != null) api.episodeListeningSessions(parsed.libraryItemId, episodeId, LIMIT)
        else api.itemListeningSessions(parsed.libraryItemId, LIMIT)
        history.replaceForKey(
            serverId, key,
            page.sessions.map {
                HistorySessionEntity(serverId, it.id, key, it.startedAt, it.updatedAt, it.startTime, it.currentTime, it.timeListening, it.deviceInfo?.displayName())
            },
        )
    }

    companion object {
        const val LIMIT = 100

        /** A start a hair before a chapter's (float noise, a seek that landed just short) still counts as in it. */
        private const val CHAPTER_SLACK_SEC = 0.5
    }
}
