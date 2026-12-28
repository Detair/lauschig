package io.wolftown.lauschig.playback

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.db.LauschigDatabase
import io.wolftown.lauschig.db.dao.ListenLogDao
import io.wolftown.lauschig.db.entities.ListenLogEntity
import io.wolftown.lauschig.db.entities.LocalSessionEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.Executor

/**
 * The listening log as the tracker drives it: virtual time, the position set by hand. Every test also checks that the
 * sessions are what the tracker alone writes (the log runs beside them).
 */
@RunWith(RobolectricTestRunner::class)
class ListenLogRecorderTest {
    private lateinit var db: LauschigDatabase
    private val s = "aaaaaaaaaaaaaaaa"
    private var pos = 0.0
    private var sessionIds = 0
    private var entryIds = 0

    @Before fun setUp() {
        val direct = Executor { it.run() }
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor(direct).setTransactionExecutor(direct).build()
    }

    @After fun tearDown() = db.close()

    private fun TestScope.tracker(dao: ListenLogDao = db.listenLogDao()) = ProgressTracker(
        db.progressDao(), db.sessionDao(), clock = { currentTime }, scope = backgroundScope, newId = { "sess${sessionIds++}" },
        recorder = ListenLogRecorder(dao, newId = { "e${entryIds++}" }),
    )

    private suspend fun ProgressTracker.play(item: String = "it", duration: Double = 10_000.0) = onPlaying(s, item, duration) { pos }

    /** Plays for [sec] seconds of real time at speed 1. */
    private fun TestScope.listen(sec: Int) {
        repeat(sec) { advanceTimeBy(1_000); pos += 1.0 }
        runCurrent()
    }

    private suspend fun entries(): List<ListenLogEntity> = db.listenLogDao().observeSince(listOf(s), 0).first().sortedBy { it.startedAt }
    private suspend fun sessions(): List<LocalSessionEntity> = db.sessionDao().observeAll(s).first().sortedBy { it.startedAt }

    @Test fun start_beginsAnEntryAtThePosition() = runTest {
        val t = tracker()
        pos = 120.0
        t.play()
        val e = entries().single()
        assertEquals(120.0, e.startSec, 0.0)
        assertEquals(120.0, e.endSec, 0.0)
        assertEquals(0.0, e.listenedSec, 0.0)
        assertEquals("sess0", e.sessionId)
        assertEquals("it", e.itemKey)
        assertEquals(s, e.serverId)
    }

    @Test fun entry_growsWithEverySave_andOnPause() = runTest {
        val t = tracker()
        pos = 100.0
        t.play()
        listen(10)
        assertEquals(110.0, entries().single().endSec, 0.0)
        assertEquals(10.0, entries().single().listenedSec, 0.001)
        listen(5)
        t.onPaused()
        val e = entries().single()
        assertEquals(115.0, e.endSec, 0.0)
        assertEquals(15.0, e.listenedSec, 0.001)
        assertEquals(15_000L, e.endedAt - e.startedAt)
        // The entry's time is the session's.
        assertEquals(sessions().single().timeListeningSec, e.listenedSec, 0.0)
    }

    @Test fun pauseOfFiveMinutes_continuesTheEntry() = runTest {
        val t = tracker()
        t.play(); listen(30); t.onPaused()
        advanceTimeBy(5 * 60_000)
        t.play(); listen(30); t.onPaused()
        val e = entries().single()
        assertEquals(0.0, e.startSec, 0.0)
        assertEquals(60.0, e.endSec, 0.0)
        assertEquals(60.0, e.listenedSec, 0.001)
        assertEquals(1, sessions().size)
    }

    @Test fun pauseOfElevenMinutes_beginsANewEntry() = runTest {
        val t = tracker()
        t.play(); listen(30); t.onPaused()
        advanceTimeBy(11 * 60_000)
        t.play(); listen(30); t.onPaused()
        val (a, b) = entries()
        assertEquals(30.0, a.endSec, 0.0)
        assertEquals(30.0, b.startSec, 0.0)
        assertEquals(60.0, b.endSec, 0.0)
        // Two sessions as before, one entry in each.
        assertEquals(listOf("sess0", "sess1"), listOf(a.sessionId, b.sessionId))
        assertEquals(2, sessions().size)
    }

    @Test fun jumpOf20Seconds_staysInTheEntry() = runTest {
        val t = tracker()
        pos = 100.0
        t.play(); listen(10)
        t.onSeekWhilePlaying(s, "it", 110.0, 130.0)
        pos = 130.0
        listen(10)
        t.onPaused()
        val e = entries().single()
        assertEquals(100.0, e.startSec, 0.0)
        assertEquals(140.0, e.endSec, 0.0)
        assertEquals(20.0, e.listenedSec, 0.001)
    }

    @Test fun jumpOfFiveMinutes_splits_theOldEntryEndsBeforeTheJump() = runTest {
        val t = tracker()
        pos = 100.0
        t.play(); listen(13) // a save at 10 s, three more seconds since
        t.onSeekWhilePlaying(s, "it", 113.0, 413.0)
        pos = 413.0
        listen(20)
        t.onPaused()
        val (a, b) = entries()
        assertEquals(100.0, a.startSec, 0.0)
        assertEquals(113.0, a.endSec, 0.0)
        assertEquals(13.0, a.listenedSec, 0.001)
        assertEquals(413.0, b.startSec, 0.0)
        assertEquals(433.0, b.endSec, 0.0)
        assertEquals(20.0, b.listenedSec, 0.001)
        // Both in the one session, which counts all 33 s like without the log.
        assertEquals(a.sessionId, b.sessionId)
        val session = sessions().single()
        assertEquals(33.0, session.timeListeningSec, 0.001)
        assertEquals(a.listenedSec + b.listenedSec, session.timeListeningSec, 0.001)
    }

    @Test fun resumingElsewhereAfterAPause_beginsANewEntry() = runTest {
        val t = tracker()
        t.play(); listen(30); t.onPaused()
        advanceTimeBy(60_000)
        pos = 600.0 // moved while paused (a chapter tapped in the pause, another device)
        t.play(); listen(10); t.onPaused()
        val (a, b) = entries()
        assertEquals(30.0, a.endSec, 0.0)
        assertEquals(600.0, b.startSec, 0.0)
        assertEquals(a.sessionId, b.sessionId)
    }

    @Test fun resumingAFewSecondsBack_continues() = runTest {
        val t = tracker()
        t.play(); listen(30); t.onPaused()
        advanceTimeBy(60_000)
        pos -= 10.0 // the rewind after a pause
        t.play(); listen(10); t.onPaused()
        val e = entries().single()
        assertEquals(30.0, e.endSec, 0.0)
        assertEquals(40.0, e.listenedSec, 0.001)
    }

    @Test fun anotherTitle_beginsANewEntry() = runTest {
        val t = tracker()
        t.play("a"); listen(20)
        t.play("b"); listen(20); t.onPaused() // the one position lambda: b goes on from 20 s
        val (a, b) = entries()
        assertEquals("a", a.itemKey)
        assertEquals(20.0, a.endSec, 0.0)
        assertEquals("b", b.itemKey)
        assertEquals(20.0, b.listenedSec, 0.001)
    }

    @Test fun sleepTimer_marksTheEntry_andTheNextStartBeginsANewOne() = runTest {
        val t = tracker()
        t.play(); listen(30)
        t.markSleepTimer()
        t.onPaused()
        assertEquals(ListenLogEntity.END_SLEEP_TIMER, entries().single().endReason)
        advanceTimeBy(60_000)
        t.play(); listen(10); t.onPaused()
        val (a, b) = entries()
        assertEquals(ListenLogEntity.END_SLEEP_TIMER, a.endReason)
        assertNull(b.endReason)
    }

    @Test fun sleepTimer_marksTheLastEntryWithinAMinute_notLater() = runTest {
        val t = tracker()
        t.play(); listen(30); t.onPaused()
        advanceTimeBy(59_000)
        t.markSleepTimer()
        assertEquals(ListenLogEntity.END_SLEEP_TIMER, entries().single().endReason)

        t.play(); listen(30); t.onPaused()
        advanceTimeBy(61_000)
        t.markSleepTimer()
        assertNull(entries().last().endReason)
    }

    @Test fun theEnd_marksTheEntryFinished() = runTest {
        val t = tracker()
        pos = 980.0
        t.play(duration = 1000.0); listen(20)
        t.onEnded()
        val e = entries().single()
        assertEquals(ListenLogEntity.END_FINISHED, e.endReason)
        assertEquals(1000.0, e.endSec, 0.0)
    }

    @Test fun aTinyEntry_isDeletedWhenTheNextBegins() = runTest {
        val t = tracker()
        pos = 100.0
        t.play(); listen(3)
        t.onSeekWhilePlaying(s, "it", 103.0, 900.0)
        pos = 900.0
        listen(20)
        t.onPaused()
        val e = entries().single()
        assertEquals(900.0, e.startSec, 0.0)
        // The session still counts the 3 s.
        assertEquals(23.0, sessions().single().timeListeningSec, 0.001)
    }

    @Test fun tinyEntriesOfAnEarlierProcess_goWithTheFirstStart() = runTest {
        db.listenLogDao().upsert(ListenLogEntity("old", s, "it", "x", 1, 2, 0.0, 3.0, 3.0))
        db.listenLogDao().upsert(ListenLogEntity("kept", s, "it", "x", 3, 4, 0.0, 30.0, 30.0))
        val t = tracker()
        t.play()
        assertEquals(setOf("kept", "e0"), entries().map { it.id }.toSet())
    }

    @Test fun seekWhilePaused_neverReachesTheLog() = runTest {
        val t = tracker()
        t.play(); listen(30); t.onPaused()
        t.onSeekWhilePlaying(s, "it", 30.0, 900.0)
        pos = 900.0
        t.checkpoint()
        assertEquals(30.0, entries().single().endSec, 0.0)
    }

    @Test fun aFailingLog_neverStopsTheProgressOrTheSession() = runTest {
        val broken = object : ListenLogDao by db.listenLogDao() {
            override suspend fun upsert(entry: ListenLogEntity) = throw IllegalStateException("disk full")
        }
        val t = tracker(broken)
        pos = 50.0
        t.play(); listen(20)
        t.onSeekWhilePlaying(s, "it", 70.0, 700.0)
        pos = 700.0
        t.markSleepTimer()
        listen(5)
        t.onPaused()
        assertEquals(705.0, db.progressDao().get(s, "it")!!.currentTimeSec, 0.0)
        val session = sessions().single()
        assertEquals(25.0, session.timeListeningSec, 0.001)
        assertEquals(705.0, session.currentTimeSec, 0.0)
        assertTrue(entries().isEmpty())
    }
    @Test fun theFirstEntry_notesWhenThisDeviceBeganToRecord_oncePerProcess() = runTest {
        val noted = mutableListOf<Long>()
        val t = ProgressTracker(
            db.progressDao(), db.sessionDao(), clock = { currentTime }, scope = backgroundScope, newId = { "sess${sessionIds++}" },
            recorder = ListenLogRecorder(db.listenLogDao(), newId = { "e${entryIds++}" }, noteStarted = { noted += it }),
        )
        advanceTimeBy(5_000)
        t.play(); listen(10); t.onPaused()
        advanceTimeBy(20 * 60_000)
        t.play(); listen(10); t.onPaused()
        assertEquals(listOf(5_000L), noted)
        // The session of that first entry began at the noted time, not before.
        assertEquals(5_000L, sessions().first().startedAt)
    }

    @Test fun theEnd_whileNotCounting_closesTheEntry_withoutAddingTime() = runTest {
        val t = tracker()
        pos = 970.0
        t.play(duration = 1000.0); listen(20)
        t.onPaused() // buffering just before the end
        val before = sessions().single()
        t.onEnded()
        val e = entries().single()
        assertEquals(ListenLogEntity.END_FINISHED, e.endReason)
        assertEquals(1000.0, e.endSec, 0.0)
        assertEquals(20.0, e.listenedSec, 0.001)
        assertEquals(before.timeListeningSec, sessions().single().timeListeningSec, 0.0)
    }
}
