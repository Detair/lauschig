package io.wolftown.lauschig.history

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.StubMeApi
import io.wolftown.lauschig.absapi.auth.AbsUser
import io.wolftown.lauschig.absapi.me.DeviceInfoDto
import io.wolftown.lauschig.absapi.me.ListeningSessionDto
import io.wolftown.lauschig.absapi.me.ListeningSessionsPage
import io.wolftown.lauschig.absapi.me.LocalSessionsBody
import io.wolftown.lauschig.absapi.me.LocalSessionsResult
import io.wolftown.lauschig.absapi.me.ProgressUpdate
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.ChapterEntity
import io.wolftown.lauschig.db.entities.EpisodeEntity
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.db.entities.ListenLogEntity
import io.wolftown.lauschig.db.entities.ListeningSessionEntity
import io.wolftown.lauschig.db.entities.LocalSessionEntity
import io.wolftown.lauschig.local.DeviceLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class LogbookRepositoryTest {
    private lateinit var db: LauschigDatabase
    private val s = "aaaaaaaaaaaaaaaa"
    private val dev = DeviceLibrary.SERVER_ID
    private val calls = mutableListOf<String>()
    private var fail = false
    private val api = object : StubMeApi() {
        override suspend fun me() = AbsUser("u", "n", "user")
        override suspend fun updateEpisodeProgress(itemId: String, episodeId: String, u: ProgressUpdate) = error("unused")
        override suspend fun updateProgress(itemId: String, u: ProgressUpdate) = error("unused")
        override suspend fun syncLocalSessions(body: LocalSessionsBody): LocalSessionsResult = error("unused")
        override suspend fun itemListeningSessions(itemId: String, itemsPerPage: Int, page: Int): ListeningSessionsPage {
            calls += "item $itemId $itemsPerPage"
            if (fail) throw IOException("down")
            return ListeningSessionsPage(
                sessions = listOf(
                    ListeningSessionDto("srv1", itemId, timeListening = 60.0, startTime = 30.0, currentTime = 90.0, startedAt = 10, updatedAt = 20, deviceInfo = DeviceInfoDto(deviceName = "Web")),
                ),
            )
        }
        override suspend fun episodeListeningSessions(itemId: String, episodeId: String, itemsPerPage: Int, page: Int): ListeningSessionsPage {
            calls += "episode $itemId $episodeId"
            return ListeningSessionsPage()
        }
    }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    private fun repo(online: Boolean = true) = db.logbookRepository { flowOf(if (online) api else null) }

    @Test fun refresh_cachesTheTitlesServerSessions_withStartAndDevice_mergedWithThisDevicesEntries() = runTest {
        db.sessionDao().upsert(LocalSessionEntity("loc", s, "li_1", 0.0, 30.0, 30.0, 50, 60))
        repo().refresh(s, "li_1")
        val log = repo(online = false).observe(s, "li_1", since = 0).first()
        assertEquals(listOf("loc", "srv1"), log.map { it.id })
        assertEquals("Web", log[1].deviceName)
        assertEquals(30.0, log[1].startSec, 0.0)
        assertEquals(90.0, log[1].endSec, 0.0)
        assertFalse(log[1].thisDevice)
    }

    @Test fun refresh_episodeUsesEpisodeRoute_offlineIsNoop_failureKeepsCache_deviceTitlesNeverAsk() = runTest {
        repo().refresh(s, "pod~ep")
        assertEquals(listOf("episode pod ep"), calls)
        repo(online = false).refresh(s, "li_1")
        repo().refresh(dev, "local:abc")
        assertEquals(1, calls.size)
        repo().refresh(s, "li_1")
        fail = true
        assertTrue(runCatching { repo().refresh(s, "li_1") }.isFailure)
        assertEquals(1, repo().observe(s, "li_1", since = 0).first().size)
    }

    @Test fun observe_withoutATitle_coversTheAccountAndTheDeviceLibrary_fromSince() = runTest {
        db.listenLogDao().upsert(ListenLogEntity("mine", s, "li_1", "x", 1_000, 2_000, 0.0, 60.0, 60.0))
        db.listenLogDao().upsert(ListenLogEntity("device", dev, "local:abc", "y", 3_000, 4_000, 0.0, 60.0, 60.0))
        db.listenLogDao().upsert(ListenLogEntity("old", s, "li_1", "z", 10, 20, 0.0, 60.0, 60.0))
        db.listenLogDao().upsert(ListenLogEntity("otherAccount", "bbbbbbbbbbbbbbbb", "li_1", "w", 5_000, 6_000, 0.0, 60.0, 60.0))
        db.listeningSessionDao().upsertAll(listOf(ListeningSessionEntity(s, "web", "li_2", "Anderes", null, 2_000, 2_500, 30.0, 100.0, 40.0, deviceName = "Web")))
        val log = repo().observe(s, null, since = 500).first()
        assertEquals(listOf("device", "web", "mine"), log.map { it.id })
        assertEquals(dev, log[0].serverId)
        assertEquals(10L, repo().observeOldest(s, null).first())
    }

    @Test fun items_carryTitleCoverChapter_andWhetherTheTitleIsKnown() = runTest {
        db.itemDao().upsertDetails(ItemEntity(s, "li_1", "lib", "Das Buch", coverUpdatedAt = 7))
        db.chapterDao().replaceFromServer(s, "li_1", listOf(ChapterEntity(s, "li_1", 0, 0.0, 100.0, "Eins"), ChapterEntity(s, "li_1", 1, 100.0, 200.0, "Zwei")))
        db.itemDao().upsertDetails(ItemEntity(s, "pod", "lib", "Der Podcast"))
        db.episodeDao().replaceForItem(s, "pod", listOf(EpisodeEntity(s, "pod", "ep", "Folge 3")))
        db.listenLogDao().upsert(ListenLogEntity("a", s, "li_1", "x", 3, 4, 150.0, 190.0, 40.0))
        db.listenLogDao().upsert(ListenLogEntity("b", s, "pod~ep", "y", 2, 3, 0.0, 40.0, 40.0))
        db.listenLogDao().upsert(ListenLogEntity("noEpisodeRow", s, "pod~gone", "z", 0, 1, 0.0, 40.0, 40.0))
        db.listeningSessionDao().upsertAll(listOf(ListeningSessionEntity(s, "gone", "", "Gelöscht", null, 1, 2, 30.0, 100.0, 40.0)))
        val repo = LogbookRepository(
            { flowOf(null) }, db.historyDao(), db.sessionDao(), db.listeningSessionDao(), db.listenLogDao(), db.itemDao(), db.episodeDao(), db.chapterDao(),
            coverPath = { sid, id -> "/covers/$sid/$id.jpg" }, io = kotlinx.coroutines.Dispatchers.Unconfined,
        )
        val (a, b, gone, noEpisodeRow) = repo.observeItems(s, null, since = 0).first()
        // An episode without its own row cannot be played: the podcast alone is not enough.
        assertEquals("Der Podcast", noEpisodeRow.title)
        assertFalse(noEpisodeRow.known)
        assertEquals("Das Buch", a.title)
        assertEquals("Zwei", a.chapterTitle)
        assertEquals("/covers/$s/li_1.jpg", a.coverPath)
        assertEquals(7L, a.coverVersion)
        assertTrue(a.known)
        assertEquals("Folge 3", b.title)
        assertEquals("/covers/$s/pod.jpg", b.coverPath)
        assertNull(b.chapterTitle)
        assertTrue(b.known)
        assertEquals("Gelöscht", gone.title)
        assertFalse(gone.known)
        assertNull(gone.coverPath)
    }
}
