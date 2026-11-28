package io.wolftown.lauschig.history

import io.wolftown.lauschig.db.entities.HistorySessionEntity
import io.wolftown.lauschig.db.entities.ListenLogEntity
import io.wolftown.lauschig.db.entities.ListeningSessionEntity
import io.wolftown.lauschig.db.entities.LocalSessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogbookAggregationTest {
    private val s = "srv"

    private fun segment(id: String, session: String, startedAt: Long, listened: Double = 60.0, start: Double = 100.0, reason: String? = null) =
        ListenLogEntity(id, s, "li_1", session, startedAt, startedAt + 1_000, start, start + listened, listened, reason)

    private fun local(id: String, startedAt: Long, listened: Double = 60.0) =
        LocalSessionEntity(id, s, "li_1", 10.0, 10.0 + listened, listened, startedAt, startedAt + 1_000)

    private fun server(id: String, startedAt: Long, listened: Double = 60.0, start: Double? = 20.0, device: String? = "Web") =
        ServerSession(s, id, "li_1", startedAt, startedAt + 1_000, start, 500.0, listened, device, "Buch")

    @Test fun rule1_everyEntryOfThisDevice_isExact() {
        val log = LogbookAggregation.build(
            listOf(segment("a", "sess", 1, start = 100.0), segment("b", "sess", 2, start = 900.0, reason = ListenLogEntity.END_SLEEP_TIMER)),
            listOf(local("sess", 1, listened = 120.0)),
            emptyList(),
        )
        assertEquals(listOf("b", "a"), log.map { it.id })
        assertTrue(log.all { it.thisDevice && it.deviceName == null && !it.startApproximate })
        assertEquals(900.0, log[0].startSec, 0.0)
        assertEquals(960.0, log[0].endSec, 0.0)
        assertEquals(ListenLogEntity.END_SLEEP_TIMER, log[0].endReason)
    }

    @Test fun rule2_aSessionWithoutEntries_isOneCoarseEntry() {
        val log = LogbookAggregation.build(emptyList(), listOf(local("old", 5, listened = 30.0)), emptyList())
        val e = log.single()
        assertEquals("old", e.id)
        assertTrue(e.thisDevice)
        assertEquals(10.0, e.startSec, 0.0)
        assertEquals(40.0, e.endSec, 0.0)
        assertEquals(1_005L, e.endedAt)
        assertNull(e.endReason)
    }

    /** Since the log records, a session without entries had only too short ones (deleted): it shows nothing. */
    @Test fun rule2_onlyForSessionsFromBeforeTheLog() {
        val log = LogbookAggregation.build(
            emptyList(),
            listOf(local("before", startedAt = 999, listened = 30.0), local("tinyEntriesOnly", startedAt = 1_000, listened = 8.0)),
            emptyList(),
            recordingSince = 1_000,
        )
        assertEquals(listOf("before"), log.map { it.id })
    }

    @Test fun rule3_theServerCopyOfALocalSession_isDropped() {
        val log = LogbookAggregation.build(
            listOf(segment("a", "sess", 1)),
            listOf(local("sess", 1), local("old", 0)),
            listOf(server("sess", 1, listened = 999.0), server("old", 0, listened = 999.0)),
        )
        assertEquals(listOf("a", "old"), log.map { it.id })
        assertTrue(log.all { it.thisDevice })
    }

    @Test fun rule4_otherServerSessions_areTheOtherDevicesEntries() {
        val log = LogbookAggregation.build(emptyList(), emptyList(), listOf(server("web", 3, start = 20.0, device = "Abs Web")))
        val e = log.single()
        assertFalse(e.thisDevice)
        assertEquals("Abs Web", e.deviceName)
        assertEquals(20.0, e.startSec, 0.0)
        assertEquals(500.0, e.endSec, 0.0)
        assertFalse(e.startApproximate)
        assertEquals("Buch", e.serverTitle)
    }

    @Test fun rule4_withoutAKnownStart_theStartIsEstimated_neverBelowZero() {
        val log = LogbookAggregation.build(
            emptyList(), emptyList(),
            listOf(server("a", 2, listened = 120.0, start = null), server("b", 1, listened = 900.0, start = null)),
        )
        assertEquals(380.0, log[0].startSec, 0.0)
        assertTrue(log[0].startApproximate)
        assertEquals(0.0, log[1].startSec, 0.0)
        assertTrue(log[1].startApproximate)
    }

    @Test fun rule5_underFiveSeconds_isLeftOut_newestFirst() {
        val log = LogbookAggregation.build(
            listOf(segment("tiny", "sess", 9, listened = 4.9), segment("ok", "sess", 8, listened = 5.0)),
            listOf(local("sess", 8), local("short", 7, listened = 3.0)),
            listOf(server("srvShort", 6, listened = 2.0), server("srvOk", 10, listened = 50.0)),
        )
        assertEquals(listOf("srvOk", "ok"), log.map { it.id })
    }

    @Test fun mergeServer_unitesByIdAndPrefersAKnownStart_takingTheOtherName() {
        val listening = listOf(
            ListeningSessionEntity(s, "both", "li_1", "Buch", "Autor", 1, 50, 60.0, 3600.0, 500.0, startTimeSec = null, deviceName = "Pixel"),
            ListeningSessionEntity(s, "newer", "li_1", "Buch", null, 1, 90, 70.0, 3600.0, 600.0, startTimeSec = 10.0, deviceName = null),
            ListeningSessionEntity(s, "onlyStats", "li_2", "Anderes", null, 1, 2, 30.0, 100.0, 40.0),
        )
        val history = listOf(
            HistorySessionEntity(s, "both", "li_1", 1, 40, 25.0, 500.0, 60.0, deviceName = null),
            HistorySessionEntity(s, "newer", "li_1", 1, 80, 5.0, 590.0, 65.0, deviceName = "Web"),
            HistorySessionEntity(s, "onlyTitle", "li_1", 1, 2, 0.0, 9.0, 9.0, "Web"),
        )
        val byId = LogbookAggregation.mergeServer(listening, history).associateBy { it.id }
        assertEquals(setOf("both", "newer", "onlyStats", "onlyTitle"), byId.keys)
        // A known start beats a newer update; the name comes from the other copy.
        assertEquals(25.0, byId.getValue("both").startTimeSec!!, 0.0)
        assertEquals("Pixel", byId.getValue("both").deviceName)
        assertEquals("Buch", byId.getValue("both").title)
        // Both known: the later update wins, the name again from the other.
        assertEquals(10.0, byId.getValue("newer").startTimeSec!!, 0.0)
        assertEquals(600.0, byId.getValue("newer").currentTimeSec, 0.0)
        assertEquals("Web", byId.getValue("newer").deviceName)
        assertNull(byId.getValue("onlyStats").startTimeSec)
        assertNull(byId.getValue("onlyTitle").title)
    }
}
