package com.zj.linkrescue

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class DispatchRowsTest {
    private fun row(id: String, state: String, expires: Long = 0) = JSONObject()
        .put("id", id).put("state", state).put("expires", expires)
        .put("kind", if (expires == 0L) "SOS" else "COMMAND")

    private val events = listOf(
        row("closed", "CLOSED"), row("expired", "PENDING", 10),
        row("accepted", "ACCEPTED"), row("waiting", "PENDING", 11),
        row("new", "RECEIVED"), row("older", "RECEIVED"), row("history", "CLOSED")
    )

    private fun ids(home: Boolean, alerts: Boolean) =
        dispatchRows(events, 10, home, alerts).map { it.getString("id") }

    @Test
    fun homePrioritizesOpenAlertsAndAvoidsDuplicates() {
        assertEquals(listOf("new", "older", "accepted", "waiting", "closed", "expired"), ids(true, false))
    }

    @Test
    fun tabsSeparateAlertsAndSortExpiredCommandsAfterActiveOnes() {
        assertEquals(listOf("new", "older", "accepted", "closed", "history"), ids(false, true))
        assertEquals(listOf("waiting", "expired"), ids(false, false))
    }
}
