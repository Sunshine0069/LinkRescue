package com.zj.linkrescue

import android.app.Application
import android.util.Log
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class Stage7Test {
    @Test fun codecInventory() {
        val rows = codecs().filterNot { it.contains("无法查询") }
        for (label in listOf("video/avc · 编码", "video/avc · 解码", "audio/mp4a-latm · 编码")) {
            val matching = rows.filter { label in it }
            assertTrue(label, matching.isNotEmpty())
            Log.i("Stage7", "$label count=${matching.size} hw=${matching.count { "硬件加速 true" in it }}")
        }
    }

    /** Dedicated loopback server only. The companion field client uses synthetic locations. */
    @Test fun dispatchAndReconnect() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("stage7") == "dispatch")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        runBlocking {
            val profile = checkNotNull(app.savedConfig().first())
            check(profile.dispatch && profile.id == "B01" && profile.address == "127.0.0.1:8000")
            check(RescueDb.get(app).outbox().pending(profile.owner).isEmpty())
            val model = withContext(Dispatchers.Main) { TerminalModel(app) }
            suspend fun awaitState(predicate: (Terminal) -> Boolean) =
                withTimeout(60000) { model.ui.first(predicate) }
            suspend fun event(id: String, status: String) = awaitState { state ->
                state.events.any { it.optString("id") == id && it.optString("state") == status }
            }
            try {
                withContext(Dispatchers.Main) { model.start() }
                try {
                    withTimeout(15000) { model.ui.first { it.link == "在线" } }
                } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                    val snapshot = model.ui.value
                    error("Connection: ${snapshot.link} ${snapshot.logs.firstOrNull()}")
                }
                val online = awaitState { it.link == "在线" }
                check(online.devices.all { it.optString("id") in setOf("B01", "FIELD7") })
                event("stage7-sos", "RECEIVED")
                withContext(Dispatchers.Main) { model.enqueue("SOS_ACCEPT", event = "stage7-sos") }
                event("stage7-sos", "ACCEPTED")
                for ((index, command) in listOf("请确认现场情况", "请求现场视频").withIndex()) {
                    val id = "stage7-$index"
                    withContext(Dispatchers.Main) {
                        model.enqueue("COMMAND", "FIELD7", id, command, expires = System.currentTimeMillis() + 60000)
                    }
                    event(id, if (index == 0) "CONFIRMED" else "DECLINED")
                }
                for (n in 1..2) {
                    awaitState { state -> state.devices.any {
                        it.optString("id") == "FIELD7" &&
                            it.optJSONObject("location")?.optInt("accuracyMeters") == n * 10
                    } }
                    Log.i("Stage7", "position=$n")
                }
                withContext(Dispatchers.Main) { model.radio.join() }
                withTimeout(30000) { model.radio.ui.first { it.members == 2 && it.speaker == "FIELD7" } }
                withTimeout(30000) { model.radio.ui.first { it.members == 1 && it.speaker.isEmpty() } }
                val state = awaitState { it.latency != null && it.count == 0 }
                Log.i("Stage7", "restart-ready latency=${state.latency} logs=${state.logs.size}")
                awaitState { it.link != "在线" }
                val restored = awaitState { state ->
                    state.link == "在线" && state.logs.count { "同步 · REGISTERED" in it } >= 2
                }
                assertEquals(2, restored.logs.count { "同步 · REGISTERED" in it })
                assertEquals("ACCEPTED", restored.events.single { it.getString("id") == "stage7-sos" }.getString("state"))
                withTimeout(15000) { model.radio.ui.first { it.members == 1 && it.speaker.isEmpty() } }
                withContext(Dispatchers.Main) { model.enqueue("SOS_CLOSE", event = "stage7-sos") }
                event("stage7-sos", "CLOSED")
                awaitState { it.count == 0 && it.latency != null }
                Log.i("Stage7", "reconnected, rejoined, closed")
            } finally {
                withContext(Dispatchers.Main) {
                    model.radio.leave()
                    model.stop()
                    model.viewModelScope.cancel()
                }
            }
        }
    }
}
