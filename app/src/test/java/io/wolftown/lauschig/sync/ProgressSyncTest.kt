package io.wolftown.lauschig.sync

import io.wolftown.lauschig.StubMeApi

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.absapi.auth.AbsUser
import io.wolftown.lauschig.absapi.me.DeviceInfoDto
import io.wolftown.lauschig.absapi.me.LocalSessionResult
import io.wolftown.lauschig.absapi.me.LocalSessionsBody
import io.wolftown.lauschig.absapi.me.LocalSessionsResult
import io.wolftown.lauschig.absapi.me.MediaProgressDto
import io.wolftown.lauschig.absapi.me.MeApi
import io.wolftown.lauschig.absapi.me.ProgressUpdate
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.EpisodeEntity
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.playback.PlayableKey
import io.wolftown.lauschig.db.entities.LocalSessionEntity
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException
import retrofit2.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

private class FakeMe : StubMeApi() {
    var server: List<MediaProgressDto> = emptyList()
    val patches = mutableListOf<Pair<String, ProgressUpdate>>()
    val uploads = mutableListOf<LocalSessionsBody>()
    var failOnPatch = false
    var failIds: Set<String> = emptyList<String>().toSet()
    var emptyResults = false
    var whileUploading: suspend () -> Unit = {}
    var events = mutableListOf<String>()

    override suspend fun me() = AbsUser("u", "n", "user", mediaProgress = server).also { events += "me" }
    val episodePatches = mutableListOf<Triple<String, String, ProgressUpdate>>()
    override suspend fun updateEpisodeProgress(itemId: String, episodeId: String, u: ProgressUpdate) {
        episodePatches += Triple(itemId, episodeId, u)
    }
    /** HTTP status the server answers a title's PATCH with. */
    var failCodes: Map<String, Int> = emptyMap()
    override suspend fun updateProgress(itemId: String, u: ProgressUpdate) {
        if (failOnPatch) throw IOException("boom")
        failCodes[itemId]?.let { throw HttpException(Response.error<Unit>(it, "".toResponseBody())) }
        patches += itemId to u
    }
    override suspend fun syncLocalSessions(body: LocalSessionsBody): LocalSessionsResult {
        uploads += body
        whileUploading()
        events += "sessions"
        return LocalSessionsResult(
            if (emptyResults) emptyList() else body.sessions.map { LocalSessionResult(it.id, it.id !in failIds) },
        )
    }
}

@RunWith(RobolectricTestRunner::class)
class ProgressSyncTest {
    private lateinit var db: LauschigDatabase
    private val s = "aaaaaaaaaaaaaaaa"
    private val me = FakeMe()
    private val device = DeviceInfoDto(deviceId = "dev")

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    private val stamps = InMemorySyncStamps()
    private var now = 50_000L
    private fun sync() = ProgressSync({ flowOf(me) }, db.progressDao(), db.sessionDao(), db.itemDao(), db.episodeDao(), { device }, stamps = stamps, clock = { now })

    private fun srv(id: String, t: Double, last: Long, fin: Boolean = false, ep: String? = null) =
        MediaProgressDto(id, ep, t, 100.0, t / 100.0, fin, last)

    private fun session(id: String) = LocalSessionEntity(id, s, "a", 0.0, 10.0, 10.0, 1_000, 2_000)

    @Test fun newerServerProgress_winsAndEmitsJump() = runTest {
        db.progressDao().saveLocal(s, "a", 10.0, 100.0, false, 1_000)
        db.progressDao().markSynced(s, "a", 1_000)
        db.progressDao().saveLocal(s, "b", 10.0, 100.0, false, 1_000)
        db.progressDao().markSynced(s, "b", 1_000)
        me.server = listOf(srv("a", 80.0, 5_000), srv("b", 40.0, 5_000), srv("c", 7.0, 5_000), srv("e", 9.0, 9_000, ep = "ep1"))

        val jumps = sync().sync(s)

        assertEquals(listOf(PositionJump("a", 10.0, 80.0)), jumps) // b moved only 30 s, c is new
        assertEquals(80.0, db.progressDao().get(s, "a")!!.currentTimeSec, 0.0)
        assertEquals(40.0, db.progressDao().get(s, "b")!!.currentTimeSec, 0.0)
        assertEquals(7.0, db.progressDao().get(s, "c")!!.currentTimeSec, 0.0)
        assertEquals(null, db.progressDao().get(s, "e")) // not stored under the plain item id
        assertTrue(me.patches.isEmpty())
    }

    @Test fun episodeProgress_pulledUnderEpisodeKey() = runTest {
        me.server = listOf(srv("pod", 33.0, 5_000, ep = "ep1"), srv("pod", 70.0, 5_000))
        sync().sync(s)
        assertEquals(33.0, db.progressDao().get(s, PlayableKey.episode("pod", "ep1"))!!.currentTimeSec, 0.0)
        assertEquals(70.0, db.progressDao().get(s, "pod")!!.currentTimeSec, 0.0)
    }

    @Test fun episodeProgress_pushedWithEpisodeId() = runTest {
        val key = PlayableKey.episode("pod", "ep1")
        db.progressDao().saveLocal(s, key, 50.0, 100.0, false, 9_000)
        me.server = listOf(srv("pod", 10.0, 5_000, ep = "ep1"))
        sync().sync(s)
        val (item, ep, u) = me.episodePatches.single()
        assertEquals("pod", item)
        assertEquals("ep1", ep)
        assertEquals(50.0, u.currentTime!!, 0.0)
        assertTrue(me.patches.isEmpty())
        assertFalse(db.progressDao().get(s, key)!!.dirty)
    }

    @Test fun episodeSession_uploadedWithEpisodeId() = runTest {
        db.itemDao().upsertFromList(listOf(ItemEntity(s, "pod", "l", "Podcast", author = "Host", durationSec = 0.0)))
        db.episodeDao().upsert(listOf(EpisodeEntity(s, "pod", "ep1", "Folge 1", durationSec = 1234.0)))
        db.sessionDao().upsert(LocalSessionEntity("s1", s, PlayableKey.episode("pod", "ep1"), 0.0, 10.0, 10.0, 1_000, 2_000))
        sync().sync(s)
        val d = me.uploads.single().sessions.single()
        assertEquals("pod", d.libraryItemId)
        assertEquals("ep1", d.episodeId)
        assertEquals("podcast", d.mediaType)
        assertEquals("Folge 1", d.displayTitle)
        assertEquals(1234.0, d.duration, 0.0)
    }

    @Test fun hideFromContinue_isPushed_andPulled() = runTest {
        db.progressDao().saveUserAction(io.wolftown.lauschig.db.entities.ProgressEntity(s, "a", 50.0, 100.0, false, 9_000, hideFromContinue = true))
        me.server = listOf(srv("a", 50.0, 5_000), MediaProgressDto("b", null, 30.0, 100.0, 0.3, false, 6_000, hideFromContinueListening = true))
        sync().sync(s)
        assertEquals(true, me.patches.single { it.first == "a" }.second.hideFromContinueListening)
        assertTrue(db.progressDao().get(s, "b")!!.hideFromContinue)
    }

    @Test fun finishedRow_withAKeptPosition_isPushedAsFullProgress() = runTest {
        db.progressDao().saveLocal(s, "a", 30.0, 100.0, true, 9_000)
        me.server = listOf(srv("a", 10.0, 5_000))
        sync().sync(s)
        // The position first, by itself: together the server would take the move for "heard again".
        val (moved, finished) = me.patches.map { it.second }
        assertEquals(30.0, moved.currentTime!!, 0.0)
        assertEquals(null, moved.isFinished)
        assertEquals(5_000L, moved.lastUpdate)
        assertEquals(1.0, finished.progress, 0.0)
        assertEquals(null, finished.currentTime)
        assertEquals(true, finished.isFinished)
    }

    @Test fun newerLocalProgress_isPushed_andNotOverwritten() = runTest {
        db.progressDao().saveLocal(s, "a", 50.0, 100.0, false, 9_000)
        db.progressDao().saveLocal(s, "b", 20.0, 100.0, false, 1_000) // server newer: not pushed
        me.server = listOf(srv("a", 10.0, 5_000), srv("b", 90.0, 5_000))

        val jumps = sync().sync(s)

        assertEquals(listOf("a"), me.patches.map { it.first })
        assertEquals(0.5, me.patches.single().second.progress, 1e-9)
        val a = db.progressDao().get(s, "a")!!
        assertEquals(50.0, a.currentTimeSec, 0.0)
        assertFalse(a.dirty)
        assertEquals(90.0, db.progressDao().get(s, "b")!!.currentTimeSec, 0.0)
        assertEquals(listOf(PositionJump("b", 20.0, 90.0)), jumps)
    }

    @Test fun offlineSessions_uploadedOnceAndMarkedSynced() = runTest {
        db.itemDao().upsertFromList(listOf(ItemEntity(s, "a", "l", "Titel", author = "Autor", durationSec = 99.0)))
        db.sessionDao().upsert(session("s1"))
        db.sessionDao().upsert(session("s2"))

        sync().sync(s)
        sync().sync(s)

        assertEquals(1, me.uploads.size)
        val body = me.uploads.single()
        assertEquals(listOf("s1", "s2"), body.sessions.map { it.id })
        assertEquals(device, body.deviceInfo)
        assertEquals(device, body.sessions.first().deviceInfo)
        assertEquals("Titel", body.sessions.first().displayTitle)
        assertTrue(db.sessionDao().unsynced(s).isEmpty())
        // Dirty progress first (so an uploaded session cannot overwrite it), then the sessions, then the newest server state.
        assertEquals(listOf("me", "sessions", "me"), me.events.take(3))
    }

    @Test fun session_failedOnServer_staysUnsynced() = runTest {
        db.sessionDao().upsert(session("s1"))
        db.sessionDao().upsert(session("s2"))
        me.failIds = setOf("s2")
        sync().sync(s)
        assertEquals(listOf("s2"), db.sessionDao().unsynced(s).map { it.id })
    }

    /** Paused while the session is on its way: what was heard since is sent with the next run. */
    @Test fun session_savedAgainWhileUploading_isSentAgain() = runTest {
        db.sessionDao().upsert(session("s1"))
        me.whileUploading = { db.sessionDao().upsert(session("s1").copy(currentTimeSec = 18.0, timeListeningSec = 18.0, updatedAt = 10_000)) }
        sync().sync(s)
        assertEquals(listOf("s1"), db.sessionDao().unsynced(s).map { it.id })
        me.whileUploading = {}
        sync().sync(s)
        assertEquals(18.0, me.uploads.last().sessions.single().timeListening, 0.0)
        assertTrue(db.sessionDao().unsynced(s).isEmpty())
    }

    /** The title is gone from the server: its session changed nothing there, so nothing is fetched a second time. */
    @Test fun sessionsTheServerRefuses_doNotFetchTheProgressAgain() = runTest {
        db.sessionDao().upsert(session("s1"))
        me.failIds = setOf("s1")
        sync().sync(s)
        assertEquals(listOf("me", "sessions"), me.events)
    }

    /** Refused for a week: not sent any more, but kept on the device for its statistics. */
    @Test fun sessionsTheServerKeepsRefusing_areGivenUpAfterAWeek() = runTest {
        val day = 24 * 3_600_000L
        db.sessionDao().upsert(session("s1"))
        me.failIds = setOf("s1")
        now = 100 * day // long offline: an old session gets its week like a new one
        sync().sync(s)
        now += 6 * day
        sync().sync(s)
        assertEquals(2, me.uploads.size)
        now += 2 * day
        sync().sync(s)
        assertEquals(2, me.uploads.size)
        assertEquals(listOf("s1"), db.sessionDao().unsynced(s).map { it.id }) // never claimed to be on the server
        // Others still go.
        db.sessionDao().upsert(session("s2"))
        sync().sync(s)
        assertEquals(listOf("s2"), me.uploads.last().sessions.map { it.id })
    }

    @Test fun session_resultWithoutIds_marksAllOnHttpSuccess() = runTest {
        db.sessionDao().upsert(session("s1"))
        me.emptyResults = true
        sync().sync(s)
        assertTrue(db.sessionDao().unsynced(s).isEmpty())
    }

    @Test fun syncFailure_midway_leavesDirtyFlagsIntact() = runTest {
        db.progressDao().saveLocal(s, "a", 50.0, 100.0, false, 9_000)
        db.sessionDao().upsert(session("s1"))
        me.failOnPatch = true

        try { sync().sync(s); fail("expected IOException") } catch (_: IOException) {}

        assertTrue(db.progressDao().get(s, "a")!!.dirty)
        assertEquals(50.0, db.progressDao().get(s, "a")!!.currentTimeSec, 0.0)
        // The sessions go after the progress push: they wait for the next run, nothing is lost.
        assertEquals(listOf("s1"), db.sessionDao().unsynced(s).map { it.id })
    }

    /** One title the server refuses (no access any more, a bad row) must not hold up everything behind it. */
    @Test fun refusedTitle_isSkipped_theRestSyncs() = runTest {
        db.progressDao().saveLocal(s, "a", 50.0, 100.0, false, 9_000)
        db.progressDao().saveLocal(s, "b", 60.0, 100.0, false, 9_000)
        db.sessionDao().upsert(session("s1"))
        me.server = listOf(srv("c", 7.0, 5_000))
        me.failCodes = mapOf("a" to 403)

        sync().sync(s)

        assertEquals(listOf("b"), me.patches.map { it.first })
        assertTrue(db.progressDao().get(s, "a")!!.dirty) // kept for a later try
        assertFalse(db.progressDao().get(s, "b")!!.dirty)
        assertTrue(db.sessionDao().unsynced(s).isEmpty())
        assertEquals(7.0, db.progressDao().get(s, "c")!!.currentTimeSec, 0.0)
        // The run went through as far as the server lets it: it counts as the last sync.
        assertTrue(stamps.get(ProgressSync.stampKey(s)) != null)
    }

    /**
     * A server error for one title while the server answers everything else (a dead server fails the first request of the
     * run already): the others, the sessions and the pull go through, the title is tried again with the next run.
     */
    @Test fun serverErrorForOneTitle_theRestSyncs() = runTest {
        db.progressDao().saveLocal(s, "a", 50.0, 100.0, false, 9_000)
        db.progressDao().saveLocal(s, "b", 60.0, 100.0, false, 9_000)
        db.sessionDao().upsert(session("s1"))
        me.server = listOf(srv("c", 7.0, 5_000))
        me.failCodes = mapOf("a" to 500)

        sync().sync(s)

        assertEquals(listOf("b"), me.patches.map { it.first })
        assertTrue(db.progressDao().get(s, "a")!!.dirty)
        assertFalse(db.progressDao().get(s, "b")!!.dirty)
        assertTrue(db.sessionDao().unsynced(s).isEmpty())
        assertEquals(7.0, db.progressDao().get(s, "c")!!.currentTimeSec, 0.0)
        // Something of ours did not reach a server in trouble: the connection window must not call this run a sync.
        assertEquals(null, stamps.get(ProgressSync.stampKey(s)))
    }

    /** Not signed in any more, or told to slow down: that is about every title, the run stops at once. */
    @Test fun unauthorizedOrThrottled_stopsTheRun() = runTest {
        for (code in listOf(401, 429)) {
            me.patches.clear()
            db.progressDao().saveLocal(s, "a", 50.0, 100.0, false, 9_000)
            db.progressDao().saveLocal(s, "b", 60.0, 100.0, false, 9_000)
            me.failCodes = mapOf("a" to code)
            try { sync().sync(s); fail("expected HttpException $code") } catch (e: HttpException) { assertEquals(code, e.code()) }
            assertTrue(me.patches.isEmpty())
            assertTrue(db.progressDao().get(s, "b")!!.dirty)
        }
    }

    @Test fun offline_isNoOp() = runTest {
        db.progressDao().saveLocal(s, "a", 50.0, 100.0, false, 9_000)
        val r = ProgressSync({ flowOf(null) }, db.progressDao(), db.sessionDao(), db.itemDao(), db.episodeDao(), { device }).sync(s)
        assertTrue(r.isEmpty())
        assertTrue(db.progressDao().get(s, "a")!!.dirty)
    }

    @Test fun onlineTransitions_emitOncePerOfflineToOnline() = runTest {
        val on = ConnectionState.Online("http://h/".toHttpUrl(), ConnectionState.Via.LOCAL)
        val off = ConnectionState.Offline
        val n = SyncScheduler.onlineTransitions(flowOf(off, on, on, off, off, on)).toList().size
        assertEquals(2, n)
    }
}
