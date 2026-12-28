package io.wolftown.lauschig.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.db.entities.HistorySessionEntity
import io.wolftown.lauschig.db.entities.ListenLogEntity
import io.wolftown.lauschig.db.entities.ListeningSessionEntity
import io.wolftown.lauschig.db.entities.LocalSessionEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** This device's listening log and the oldest start the logbook could show. */
@RunWith(RobolectricTestRunner::class)
class ListenLogDaoTest {
    private lateinit var db: LauschigDatabase
    private val s = "aaaaaaaaaaaaaaaa"
    private val dev = "device"

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LauschigDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    private fun entry(id: String, server: String = s, key: String = "a", startedAt: Long = 10, listened: Double = 30.0) =
        ListenLogEntity(id, server, key, "sess", startedAt, startedAt + 1, 0.0, listened, listened)

    @Test fun observe_byServersAndSince_andByTitle() = runTest {
        val dao = db.listenLogDao()
        dao.upsert(entry("1", startedAt = 5))
        dao.upsert(entry("2", startedAt = 20))
        dao.upsert(entry("3", server = dev, key = "local:x", startedAt = 30))
        dao.upsert(entry("4", server = "bbbbbbbbbbbbbbbb", startedAt = 40))
        assertEquals(setOf("2", "3"), dao.observeSince(listOf(s, dev), 10).first().map { it.id }.toSet())
        assertEquals(listOf("1", "2"), dao.observeForKey(s, "a", 0).first().map { it.id }.sorted())
        // A grown entry replaces its row.
        dao.upsert(entry("2", startedAt = 20, listened = 99.0))
        assertEquals(99.0, dao.get("2")!!.listenedSec, 0.0)
    }

    @Test fun deleteShorterThan_keepsTheOneBeingRecorded() = runTest {
        val dao = db.listenLogDao()
        dao.upsert(entry("short", listened = 4.0))
        dao.upsert(entry("open", listened = 0.0))
        dao.upsert(entry("long", listened = 5.0))
        dao.deleteShorterThan(5.0, keepId = "open")
        assertNull(dao.get("short"))
        assertEquals(0.0, dao.get("open")!!.listenedSec, 0.0)
        assertEquals(5.0, dao.get("long")!!.listenedSec, 0.0)
    }

    @Test fun oldest_looksAtEverySource() = runTest {
        val dao = db.listenLogDao()
        assertNull(dao.observeOldest(listOf(s, dev), s).first())
        dao.upsert(entry("1", startedAt = 500))
        assertEquals(500L, dao.observeOldest(listOf(s, dev), s).first())
        db.sessionDao().upsert(LocalSessionEntity("l", dev, "local:x", 0.0, 1.0, 1.0, 400, 401))
        assertEquals(400L, dao.observeOldest(listOf(s, dev), s).first())
        db.listeningSessionDao().upsertAll(listOf(ListeningSessionEntity(s, "x", "b", null, null, 300, 301, 1.0, 1.0, 1.0)))
        assertEquals(300L, dao.observeOldest(listOf(s, dev), s).first())
        db.historyDao().replaceForKey(s, "a", listOf(HistorySessionEntity(s, "h", "a", 200, 201, 0.0, 1.0, 1.0)))
        assertEquals(200L, dao.observeOldest(listOf(s, dev), s).first())
        // Per title: only that title's rows.
        assertEquals(200L, dao.observeOldestForKey(s, "a").first())
        assertEquals(300L, dao.observeOldestForKey(s, "b").first())
        assertNull(dao.observeOldestForKey(s, "c").first())
    }
}
