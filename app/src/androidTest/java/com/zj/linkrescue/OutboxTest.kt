package com.zj.linkrescue

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OutboxTest {
    @Test
    fun survivesReopenAndScopesAcknowledgements() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "outbox-test-${UUID.randomUUID()}"
        fun open() = Room.databaseBuilder(context, RescueDb::class.java, name).build()
        val a = Config()
        val b = a.copy(dispatch = true, id = "B01")
        val record = Pending("sos", a.owner, "{}", 0)
        try {
            val first = open()
            try { first.outbox().add(record) } finally { first.close() }
            val second = open()
            try {
                val dao = second.outbox()
                assertTrue(dao.pending(b.owner).isEmpty())
                assertTrue(dao.pending(a.copy(port = "8001").owner).isEmpty())
                dao.remove(record.mid, b.owner)
                assertEquals(listOf(record), dao.pending(a.owner))
                dao.remove(record.mid, a.owner)
                assertTrue(dao.pending(a.owner).isEmpty())
            } finally { second.close() }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
