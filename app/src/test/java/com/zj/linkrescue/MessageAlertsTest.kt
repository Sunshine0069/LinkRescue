package com.zj.linkrescue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageAlertsTest {
    private val field = Config("A01")
    private val command = Config("B01", dispatch = true)
    private fun alert(c: Config, kind: String, state: String, previous: String? = null, expires: Long = 200) =
        incomingAlert(c, kind, state, previous, "A01", "B01", expires, 100)

    @Test fun emergencyAndResponsesAreDirectional() {
        assertEquals(AlertKind.SOS, alert(command, "SOS", "RECEIVED"))
        assertNull(alert(field, "SOS", "RECEIVED"))
        for (state in listOf("ACCEPTED", "CLOSED")) {
            assertEquals(AlertKind.SOS, alert(field, "SOS", state))
            assertNull(alert(command, "SOS", state))
            assertNull(alert(field.copy(id = "A02"), "SOS", state))
        }
    }

    @Test fun commandsAndRepliesOnlyNotifyTheirRecipient() {
        assertEquals(AlertKind.COMMAND, alert(field, "COMMAND", "PENDING"))
        assertNull(alert(field.copy(id = "A02"), "COMMAND", "PENDING"))
        assertNull(alert(command, "COMMAND", "PENDING"))
        for (state in listOf("CONFIRMED", "DECLINED")) {
            assertEquals(AlertKind.COMMAND, alert(command, "COMMAND", state, "PENDING"))
            assertNull(alert(command.copy(id = "B02"), "COMMAND", state))
            assertNull(alert(field, "COMMAND", state))
        }
    }

    @Test fun repeatsAndExpiredCommandsStaySilent() {
        assertNull(alert(command, "SOS", "RECEIVED", "RECEIVED"))
        assertNull(alert(command, "COMMAND", "CONFIRMED", "CONFIRMED"))
        assertNull(alert(field, "COMMAND", "PENDING", expires = 100))
    }
}
