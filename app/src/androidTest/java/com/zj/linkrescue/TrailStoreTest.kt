package com.zj.linkrescue

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TrailStoreTest {
    @Test fun migrationPreservesOldPointsAndStoresPlaceNames() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "migration-${UUID.randomUUID()}"
        try {
            context.openOrCreateDatabase(name, 0, null).use { old ->
                old.execSQL("""CREATE TABLE TrailPoint(owner TEXT NOT NULL, session TEXT NOT NULL,
                    at INTEGER NOT NULL, latitude REAL NOT NULL, longitude REAL NOT NULL,
                    accuracy REAL NOT NULL, system TEXT NOT NULL, PRIMARY KEY(owner,session,at))""")
                old.execSQL("INSERT INTO TrailPoint VALUES ('A','s',100,30,120,15,'GCJ02')")
                old.version = 1
            }
            val db = Room.databaseBuilder(context, TrailStore::class.java, name)
                .addMigrations(TrailStore.addLocationDetails).build()
            try {
                val dao = db.trails()
                val old = dao.points("A", "s").first().single()
                assertEquals(TrailPoint("A", "s", 100, 30.0, 120.0, 15.0, "GCJ02"), old)
                val fresh = old.copy(at = 200, placeName = "公园北门", source = "高德 5")
                dao.add(fresh)
                assertEquals(listOf(old, fresh), dao.points("A", "s").first())
            } finally { db.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun historyIsOrderedIsolatedAndSurvivesReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-${UUID.randomUUID()}"
        fun open() = Room.databaseBuilder(context, TrailStore::class.java, name).build()
        val db = open()
        try {
            val fix = TrailPoint("A", "s1", 100, 30.0, 120.0, 15.0, "GCJ02")
            val dao = db.trails()
            dao.add(fix.copy(at = 200))
            dao.add(fix)
            dao.add(fix)
            dao.add(fix.copy(owner = "B"))
            dao.add(fix.copy(session = "s2", at = 300))
            db.close()
            val reopened = open()
            try {
                val trails = reopened.trails()
                val history = trails.history("A").first()
                assertEquals(listOf("s2", "s1"), history.map { it.session })
                assertEquals(2, history.last().count)
                assertEquals(listOf(100L, 200L), trails.points("A", "s1").first().map { it.at })
                trails.delete("A", "s1")
                assertEquals(1, trails.history("A").first().size)
                assertEquals(1, trails.history("B").first().size)
            } finally { reopened.close() }
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
