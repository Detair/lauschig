package io.wolftown.lauschig.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.absapi.AbsClientFactory
import io.wolftown.lauschig.absapi.me.DeviceInfoDto
import io.wolftown.lauschig.absapi.me.MeApi
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.db.entities.LocalSessionEntity
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A small model of the progress rules of ABS 2.37.1 and 3.0.1, which are the same (`server/managers/PlaybackSessionManager.js` syncLocalSession and
 * `models/MediaProgress.js` applyProgressUpdate): an update stamps the progress with its own `lastUpdate`, else with the
 * server clock (a new row always gets the server clock); `isFinished: false` on a finished title throws the position
 * away; a finished title whose position changes is not finished any more, even if the same update says `isFinished: true`;
 * within the last ten seconds the server marks a title finished by itself. An uploaded local session overwrites the
 * progress unless that is newer than the session. Titles the account may not open are refused since 3.0 ([forbidden]).
 */
private class AbsProgressServer(var clock: Long) : Dispatcher() {
    data class Row(var currentTime: Double, var duration: Double, var isFinished: Boolean, var hide: Boolean, var updatedAt: Long)

    val rows = HashMap<String, Row>()
    val log = mutableListOf<String>()

    /** Titles this account has no access to (its libraries or tags): 403 for the progress, a refusal for each session. */
    val forbidden = mutableSetOf<String>()

    /** The progress updates (counted from 0) that fail on the way. */
    private val failPatches = mutableSetOf<Int>()
    private var patches = 0

    /** The [n]th update from now on fails. */
    fun failNext(n: Int) { failPatches += patches + n }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        return when {
            request.method == "GET" && path == "/api/me" -> { log += "me"; json(me()) }
            request.method == "PATCH" && path.startsWith("/api/me/progress/") -> {
                val id = path.removePrefix("/api/me/progress/")
                log += "patch $id"
                val b = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                if (failPatches.remove(patches++)) return MockResponse().setResponseCode(502)
                if (id in forbidden) return MockResponse().setResponseCode(403)
                apply(id, b)
                MockResponse().setResponseCode(200)
            }
            request.method == "POST" && path == "/api/session/local-all" -> {
                val sessions = Json.parseToJsonElement(request.body.readUtf8()).jsonObject.getValue("sessions").jsonArray
                val results = sessions.map { e ->
                    val o = e.jsonObject
                    val id = o.getValue("libraryItemId").jsonPrimitive.content
                    log += "session $id"
                    val session = o.getValue("id").jsonPrimitive.content
                    if (id in forbidden) {
                        """{"id":"$session","success":false,"statusCode":403,"error":"User does not have access to this library item"}"""
                    } else {
                        applySession(id, o)
                        """{"id":"$session","success":true}"""
                    }
                }
                json("""{"results":[${results.joinToString(",")}]}""")
            }
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun applySession(id: String, o: JsonObject) {
        val updatedAt = o.getValue("updatedAt").jsonPrimitive.long
        val row = rows[id]
        if (row != null && row.updatedAt > updatedAt) return // "updated more recently"
        // `PlaybackSession.mediaProgressObject`: never says anything about "finished".
        apply(id, JsonObject(o.filterKeys { it == "currentTime" || it == "duration" } + ("lastUpdate" to o.getValue("updatedAt"))))
    }

    /** `User.createUpdateMediaProgressFromPayload` and `MediaProgress.applyProgressUpdate`. */
    private fun apply(id: String, b: JsonObject) {
        fun number(key: String) = b[key]?.jsonPrimitive?.doubleOrNull
        val finished = b["isFinished"]?.jsonPrimitive?.booleanOrNull
        val hide = b["hideFromContinueListening"]?.jsonPrimitive?.booleanOrNull
        val row = rows[id]
        if (row == null) {
            rows[id] = Row(number("currentTime") ?: 0.0, number("duration") ?: 0.0, finished == true, hide == true, clock++)
            return
        }
        val before = row.currentTime
        if (finished == false && row.isFinished) row.currentTime = 0.0 else number("currentTime")?.let { row.currentTime = it }
        number("duration")?.let { row.duration = it }
        finished?.let { row.isFinished = it }
        hide?.let { row.hide = it }
        val moved = row.currentTime != before
        if (moved && hide != true) row.hide = false
        val atTheEnd = row.duration > 0 && row.duration - row.currentTime < 10
        if (!row.isFinished && atTheEnd) row.isFinished = true
        else if (row.isFinished && moved && !atTheEnd) row.isFinished = false
        row.updatedAt = b["lastUpdate"]?.jsonPrimitive?.long ?: clock++
    }

    private fun me(): String {
        val list = rows.entries.joinToString(",") { (id, r) ->
            """{"libraryItemId":"$id","currentTime":${r.currentTime},"duration":${r.duration},"progress":${if (r.duration > 0) r.currentTime / r.duration else 0.0},""" +
                """"isFinished":${r.isFinished},"lastUpdate":${r.updatedAt},"hideFromContinueListening":${r.hide}}"""
        }
        return """{"id":"u","username":"n","type":"user","mediaProgress":[$list]}"""
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProgressSyncAbsTest {
    private val s = "aaaaaaaaaaaaaaaa"
    private lateinit var db: LauschigDatabase
    private lateinit var web: MockWebServer
    private lateinit var abs: AbsProgressServer
    private lateinit var api: MeApi

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java).allowMainThreadQueries().build()
        abs = AbsProgressServer(clock = 0)
        web = MockWebServer().apply { dispatcher = abs; start() }
        api = AbsClientFactory.retrofit(web.url("/"), OkHttpClient()).create(MeApi::class.java)
    }

    @After fun tearDown() {
        web.shutdown()
        db.close()
    }

    /** One device's sync; its clock runs like the server's unless a test says otherwise. */
    private fun sync(db: LauschigDatabase = this.db) = ProgressSync(
        { flowOf(api) }, db.progressDao(), db.sessionDao(), db.itemDao(), db.episodeDao(), { DeviceInfoDto(deviceId = "d") }, clock = { abs.clock },
    )

    /** The tracker's last save of a title played to its end: progress and session share one timestamp. */
    private suspend fun playedToTheEnd(at: Long) {
        db.itemDao().upsertDetails(ItemEntity(s, "li_1", "l", "Buch", durationSec = 1200.0))
        db.progressDao().saveLocal(s, "li_1", 1200.0, 1200.0, true, at)
        db.sessionDao().upsert(LocalSessionEntity("sess", s, "li_1", 600.0, 1200.0, 600.0, at - 600_000, at))
    }

    @Test fun titleFinishedAtTheEnd_staysFinishedOnTheServerAndLocally_serverClockAhead() = runTest {
        abs.rows["li_1"] = AbsProgressServer.Row(600.0, 1200.0, false, false, updatedAt = 5_000)
        abs.clock = 20_000
        playedToTheEnd(at = 10_000)
        sync().sync(s)
        assertTrue("server lost the finished flag: ${abs.rows}", abs.rows.getValue("li_1").isFinished)
        assertEquals(listOf("me", "patch li_1", "session li_1", "me"), abs.log)
        val local = db.progressDao().get(s, "li_1")!!
        assertTrue(local.isFinished)
        assertFalse(local.dirty)
        // A later sync changes nothing.
        sync().sync(s)
        assertTrue(abs.rows.getValue("li_1").isFinished)
        assertTrue(db.progressDao().get(s, "li_1")!!.isFinished)
    }

    @Test fun titleFinishedAtTheEnd_staysFinished_serverClockBehind() = runTest {
        abs.rows["li_1"] = AbsProgressServer.Row(600.0, 1200.0, false, false, updatedAt = 5_000)
        abs.clock = 7_000
        playedToTheEnd(at = 10_000)
        sync().sync(s)
        assertTrue(abs.rows.getValue("li_1").isFinished)
        sync().sync(s)
        assertTrue(abs.rows.getValue("li_1").isFinished)
        assertTrue(db.progressDao().get(s, "li_1")!!.isFinished)
    }

    /** Access to one title was taken away: nothing of it is lost here, the others sync, and it arrives once access is back. */
    @Test fun aTitleWithoutAccess_keepsItsStateHere_andSyncsWhenAccessIsBack() = runTest {
        abs.rows["li_1"] = AbsProgressServer.Row(600.0, 1200.0, false, false, updatedAt = 5_000)
        abs.clock = 20_000
        abs.forbidden += "li_1"
        playedToTheEnd(at = 10_000)
        db.progressDao().saveLocal(s, "li_2", 70.0, 1200.0, false, 10_000)
        db.sessionDao().upsert(LocalSessionEntity("other", s, "li_2", 0.0, 70.0, 70.0, 9_000, 10_000))
        sync().sync(s)
        assertEquals(70.0, abs.rows.getValue("li_2").currentTime, 0.0)
        assertEquals(600.0, abs.rows.getValue("li_1").currentTime, 0.0)
        assertEquals(listOf("sess"), db.sessionDao().unsynced(s).map { it.id })
        val local = db.progressDao().get(s, "li_1")!!
        assertTrue(local.isFinished && local.dirty)
        abs.forbidden.clear()
        sync().sync(s)
        assertTrue(abs.rows.getValue("li_1").isFinished)
        assertEquals(1200.0, abs.rows.getValue("li_1").currentTime, 0.0)
        assertTrue(db.sessionDao().unsynced(s).isEmpty())
        assertFalse(db.progressDao().get(s, "li_1")!!.dirty)
    }

    /**
     * The phone's clock runs behind the server's. After a push the row carries the server's stamp; what is heard right
     * after it gets a phone stamp that looks older. It must still reach the server and never be replaced by the pushed row.
     */
    @Test fun phoneClockBehind_aPauseRightAfterASync_isNotLost() = runTest {
        abs.clock = 100_000
        db.itemDao().upsertDetails(ItemEntity(s, "li_1", "l", "Buch", durationSec = 1200.0))
        db.progressDao().saveLocal(s, "li_1", 300.0, 1200.0, false, 10_000)
        sync().sync(s)
        assertEquals(300.0, abs.rows.getValue("li_1").currentTime, 0.0)

        // Thirty seconds later on the phone's clock: still "before" the server's stamp.
        db.progressDao().saveLocal(s, "li_1", 330.0, 1200.0, false, 40_000)
        db.sessionDao().upsert(LocalSessionEntity("sess", s, "li_1", 300.0, 330.0, 30.0, 10_000, 40_000))
        val jumps = sync().sync(s)

        assertEquals(330.0, abs.rows.getValue("li_1").currentTime, 0.0)
        val local = db.progressDao().get(s, "li_1")!!
        assertEquals(330.0, local.currentTimeSec, 0.0)
        assertFalse(local.dirty)
        assertEquals(emptyList<PositionJump>(), jumps)
    }

    @Test fun equalTimestamps_withADifferentFinishedState_arePushed() = runTest {
        // What an earlier version left behind: the session already moved the server row to the same timestamp, unfinished.
        abs.rows["li_1"] = AbsProgressServer.Row(1200.0, 1200.0, false, false, updatedAt = 10_000)
        abs.clock = 20_000
        db.itemDao().upsertDetails(ItemEntity(s, "li_1", "l", "Buch", durationSec = 1200.0))
        db.progressDao().saveLocal(s, "li_1", 1200.0, 1200.0, true, 10_000)
        sync().sync(s)
        assertTrue(abs.rows.getValue("li_1").isFinished)
        assertTrue(db.progressDao().get(s, "li_1")!!.isFinished)
        // Equal and identical: nothing is sent.
        abs.log.clear()
        db.progressDao().saveLocal(s, "li_2", 30.0, 100.0, false, 30_000)
        abs.rows["li_2"] = AbsProgressServer.Row(30.0, 100.0, false, false, updatedAt = 30_000)
        sync().sync(s)
        assertFalse(abs.log.any { it.startsWith("patch") })
        assertFalse(db.progressDao().get(s, "li_2")!!.dirty)
    }

    /** Finished on the server, heard again from the start for five minutes: the new place survives the sync. */
    @Test fun finishedTitle_heardAgain_keepsItsNewPosition() = runTest {
        abs.rows["li_1"] = AbsProgressServer.Row(1200.0, 1200.0, true, false, updatedAt = 5_000)
        abs.clock = 20_000
        db.itemDao().upsertDetails(ItemEntity(s, "li_1", "l", "Buch", durationSec = 1200.0))
        db.progressDao().saveLocal(s, "li_1", 300.0, 1200.0, false, 10_000)
        db.sessionDao().upsert(LocalSessionEntity("sess", s, "li_1", 0.0, 300.0, 300.0, 6_000, 10_000))

        val jumps = sync().sync(s)

        assertEquals(300.0, abs.rows.getValue("li_1").currentTime, 0.01)
        assertFalse(abs.rows.getValue("li_1").isFinished)
        val local = db.progressDao().get(s, "li_1")!!
        assertEquals(300.0, local.currentTimeSec, 0.01)
        assertFalse(local.isFinished)
        assertFalse(local.dirty)
        assertEquals(emptyList<PositionJump>(), jumps)
    }

    /** The server only takes a title out of "finished" when its position changes; here it is the same on both sides. */
    @Test fun markedNotFinished_atTheSamePosition_keepsIt_andIsNotFinishedOnTheServer() = runTest {
        abs.rows["li_1"] = AbsProgressServer.Row(600.0, 1200.0, true, false, updatedAt = 5_000)
        abs.clock = 20_000
        db.progressDao().saveLocal(s, "li_1", 600.0, 1200.0, false, 10_000)
        sync().sync(s)
        assertFalse(abs.rows.getValue("li_1").isFinished)
        assertEquals(600.0, abs.rows.getValue("li_1").currentTime, 0.01)
        assertEquals(600.0, db.progressDao().get(s, "li_1")!!.currentTimeSec, 0.01)
        assertFalse(db.progressDao().get(s, "li_1")!!.isFinished)
    }

    /** Marked finished in the web interface without hearing it: finished at 0:00. */
    @Test fun startedOver_whenTheServerStandsAtTheStartToo_isNotFinishedOnTheServer() = runTest {
        abs.rows["li_1"] = AbsProgressServer.Row(0.0, 1200.0, true, false, updatedAt = 5_000)
        abs.clock = 20_000
        db.progressDao().saveLocal(s, "li_1", 0.0, 1200.0, false, 10_000)
        sync().sync(s)
        assertFalse(abs.rows.getValue("li_1").isFinished)
        assertFalse(db.progressDao().get(s, "li_1")!!.isFinished)
        assertEquals(0.0, db.progressDao().get(s, "li_1")!!.currentTimeSec, 0.0)
    }

    /** Heard to its last half minute, or marked finished further on than the server knows: finished on both sides. */
    @Test fun markedFinished_awayFromTheServersPosition_staysFinished() = runTest {
        abs.rows["li_1"] = AbsProgressServer.Row(600.0, 36_000.0, false, false, updatedAt = 5_000)
        abs.clock = 20_000
        db.progressDao().saveLocal(s, "li_1", 35_970.0, 36_000.0, true, 10_000)
        sync().sync(s)
        assertTrue("server lost the finished flag: ${abs.rows}", abs.rows.getValue("li_1").isFinished)
        assertEquals(35_970.0, abs.rows.getValue("li_1").currentTime, 0.0)
        val local = db.progressDao().get(s, "li_1")!!
        assertTrue(local.isFinished)
        assertEquals(35_970.0, local.currentTimeSec, 0.0)
    }

    /** Whichever request to the server is lost, the next sync still brings "finished" and the position there. */
    @Test fun markedFinished_aRequestIsLost_theNextSyncCompletesIt() = runTest {
        for (lost in 0..1) {
            val id = "li_$lost"
            abs.rows[id] = AbsProgressServer.Row(600.0, 36_000.0, false, false, updatedAt = 5_000)
            abs.clock = 20_000
            db.progressDao().saveLocal(s, id, 7_200.0, 36_000.0, true, 10_000)
            abs.failNext(lost)
            sync().sync(s)
            sync().sync(s)
            assertTrue("lost $lost: ${abs.rows}", abs.rows.getValue(id).isFinished)
            assertEquals(7_200.0, abs.rows.getValue(id).currentTime, 0.0)
            val local = db.progressDao().get(s, id)!!
            assertTrue("lost $lost", local.isFinished)
            assertEquals(7_200.0, local.currentTimeSec, 0.0)
        }
    }

    /** The server marks a title finished by itself in its last ten seconds; the device hears of it. */
    @Test fun finishedByTheServerItself_reachesTheDevice() = runTest {
        abs.rows["li_1"] = AbsProgressServer.Row(600.0, 1200.0, false, false, updatedAt = 5_000)
        abs.clock = 20_000
        db.progressDao().saveLocal(s, "li_1", 1192.0, 1200.0, false, 10_000)
        sync().sync(s)
        assertTrue(abs.rows.getValue("li_1").isFinished)
        assertTrue(db.progressDao().get(s, "li_1")!!.isFinished)
    }

    /**
     * Heard offline on the phone first, further on the tablet later. The phone reaches the server first: what counts is
     * when it was heard, not when it was sent.
     */
    @Test fun twoOfflineDevices_theOneHeardLastWins_whicheverSyncsFirst() = runTest {
        val tablet = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java).allowMainThreadQueries().build()
        try {
            abs.rows["li_1"] = AbsProgressServer.Row(100.0, 1200.0, false, false, updatedAt = 500)
            db.progressDao().saveLocal(s, "li_1", 300.0, 1200.0, false, 1_000)
            tablet.progressDao().saveLocal(s, "li_1", 800.0, 1200.0, false, 2_000)

            abs.clock = 9_000
            sync(db).sync(s)
            abs.clock = 9_100
            sync(tablet).sync(s)
            sync(db).sync(s)

            assertEquals(800.0, abs.rows.getValue("li_1").currentTime, 0.0)
            assertEquals(800.0, tablet.progressDao().get(s, "li_1")!!.currentTimeSec, 0.0)
            assertEquals(800.0, db.progressDao().get(s, "li_1")!!.currentTimeSec, 0.0)
        } finally {
            tablet.close()
        }
    }

    /** A stamp from the future (the phone's clock was set back since) does not reach the server. */
    @Test fun aStampFromTheFuture_isNotSent() = runTest {
        abs.rows["li_1"] = AbsProgressServer.Row(100.0, 1200.0, false, false, updatedAt = 500)
        abs.clock = 9_000
        db.progressDao().saveLocal(s, "li_1", 300.0, 1200.0, false, 1_000_000)
        sync().sync(s)
        assertEquals(300.0, abs.rows.getValue("li_1").currentTime, 0.0)
        assertTrue("${abs.rows}", abs.rows.getValue("li_1").updatedAt <= 9_100)
    }
}
