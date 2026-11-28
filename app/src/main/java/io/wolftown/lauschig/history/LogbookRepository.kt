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
import io.wolftown.lauschig.db.entities.ListenLogEntity
import io.wolftown.lauschig.db.entities.LocalSessionEntity
import io.wolftown.lauschig.playback.ListenLogRecorder
import io.wolftown.lauschig.sync.SyncStamps
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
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
    /**
     * Since when this device records its log (epoch ms; [ListenLogRecorder.STARTED_STAMP]); null if it never did. Only
     * sessions that began before are shown as coarse entries of their own (rule 2 of [LogbookAggregation]).
     */
    private val logSince: suspend () -> Long? = { null },
    /** Quiet time before a burst of writes (a save writes the session and the entry) is shown once. */
    private val settleMs: Long = SETTLE_MS,
) {
    @Inject constructor(
        apiProvider: ApiProvider, history: HistoryDao, sessions: SessionDao, listening: ListeningSessionDao, log: ListenLogDao,
        items: ItemDao, episodes: EpisodeDao, chapters: ChapterDao, covers: CoverPathCache, stamps: SyncStamps,
    ) : this(
        apiProvider::meApi, history, sessions, listening, log, items, episodes, chapters, covers::pathFor,
        logSince = { stamps.get(ListenLogRecorder.STARTED_STAMP) },
    )

    /**
     * Entries started at or after [since] (epoch ms), newest first. With [itemKey] those of that title on [serverId] (the
     * device library's id for a device title); without, every title of the account [serverId] and of the device library.
     */
    fun observe(serverId: String, itemKey: String?, since: Long): Flow<List<LogbookEntry>> = flow {
        val recordingSince = logSince()
        val build = { segments: List<ListenLogEntity>, local: List<LocalSessionEntity>, server: List<ServerSession> ->
            LogbookAggregation.build(segments, local, server, recordingSince)
        }
        if (itemKey != null) {
            val server = if (DeviceLibrary.isLocal(serverId, itemKey)) flowOf(emptyList())
            else combine(listening.observeForKeySince(serverId, itemKey, since), history.observeForKeySince(serverId, itemKey, since), LogbookAggregation::mergeServer)
            emitAll(combine(log.observeForKey(serverId, itemKey, since), sessions.observeForKeySince(serverId, itemKey, since), server, build))
        } else {
            val owners = owners(serverId)
            val server = if (DeviceLibrary.isLocal(serverId)) flowOf(emptyList())
            else combine(listening.observeSince(serverId, since), history.observeSince(serverId, since), LogbookAggregation::mergeServer)
            emitAll(combine(log.observeSince(owners, since), sessions.observeSinceIn(owners, since), server, build))
        }
    }

    /**
     * [observe] with the titles, covers and chapters, off the main thread. While a title plays, every save writes the
     * session and the entry: the burst is shown once ([settleMs]), an unchanged list not again, and a title's name,
     * cover and chapters are looked up once per collection (a title or chapters not known yet are asked again).
     */
    @OptIn(FlowPreview::class)
    fun observeItems(serverId: String, itemKey: String?, since: Long): Flow<List<LogbookItem>> = flow {
        val titles = HashMap<Pair<String, String>, Title>()
        val chapterLists = HashMap<Pair<String, String>, List<ChapterEntity>>()
        emitAll(
            observe(serverId, itemKey, since).debounce(settleMs).distinctUntilChanged()
                .map { describe(it, titles, chapterLists) }.distinctUntilChanged(),
        )
    }.flowOn(io)

    /** The oldest start the log of [observe] could show, null for none: whether older entries are left to load. */
    fun observeOldest(serverId: String, itemKey: String?): Flow<Long?> =
        (if (itemKey != null) log.observeOldestForKey(serverId, itemKey) else log.observeOldest(owners(serverId), serverId)).distinctUntilChanged()

    private fun owners(serverId: String) = listOf(serverId, DeviceLibrary.SERVER_ID).distinct()

    private class Title(val title: String?, val coverPath: String?, val coverVersion: Long, val known: Boolean)

    /** [titles] and [chapterLists] keep what was found across emissions; what was not found is asked again next time. */
    private suspend fun describe(
        entries: List<LogbookEntry>,
        titles: MutableMap<Pair<String, String>, Title>,
        chapterLists: MutableMap<Pair<String, String>, List<ChapterEntity>>,
    ): List<LogbookItem> {
        val missingTitles = HashMap<Pair<String, String>, Title>()
        val missingChapters = HashSet<Pair<String, String>>()
        return entries.map { e ->
            val key = e.serverId to e.itemKey
            val t = titles[key] ?: missingTitles[key] ?: title(e.serverId, e.itemKey).also { if (it.known) titles[key] = it else missingTitles[key] = it }
            val chapterList = when {
                e.itemKey.isEmpty() || key in missingChapters -> emptyList()
                else -> chapterLists[key] ?: chapters.forItem(e.serverId, e.itemKey).also { if (it.isEmpty()) missingChapters += key else chapterLists[key] = it }
            }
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
        // An episode plays only with its own row (`loadPlayable`); the podcast alone is not enough.
        val known = episodeId == null || episode != null
        return Title(name, coverPath(serverId, parsed.libraryItemId), item.coverUpdatedAt, known)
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

        /** Long enough to join the writes of one save, short enough not to be seen. */
        const val SETTLE_MS = 200L

        /** A start a hair before a chapter's (float noise, a seek that landed just short) still counts as in it. */
        private const val CHAPTER_SLACK_SEC = 0.5
    }
}
