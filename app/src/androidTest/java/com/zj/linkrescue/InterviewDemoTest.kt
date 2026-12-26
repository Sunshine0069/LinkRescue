package com.zj.linkrescue

import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Opt-in two-phone demo on an isolated, empty loopback service. Never requests hardware access. */
class InterviewDemoTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun runDemo() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("interview") == "true")
        val inst = InstrumentationRegistry.getInstrumentation()
        val app = inst.targetContext.applicationContext as RescueApp
        val original = runBlocking { checkNotNull(app.savedConfig().first()) }
        val demo = original.copy(host = "127.0.0.1", port = "18015")
        val gate = File(app.cacheDir, "interview-start")
        check(!gate.exists())
        runBlocking {
            val queue = RescueDb.get(app).outbox()
            check(queue.pending(original.owner).isEmpty() && queue.pending(demo.owner).isEmpty())
        }
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(
            "am start -W -n com.zj.linkrescue/.MainActivity")).use { it.readBytes() }
        val model = app.terminal
        fun awaitState(predicate: (Terminal) -> Boolean) = runBlocking {
            withTimeout(30000) { model.ui.first(predicate) }
        }
        fun click(label: String) {
            compose.waitUntil(8000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText(label).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        }
        fun show(label: String) {
            compose.waitUntil(8000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText(label).onFirst().performScrollTo()
        }
        fun event(state: String) = awaitState { ui -> ui.events.any { it.optString("state") == state } }
        awaitState { it.loaded && it.config == original && it.track == null }
        try {
            runBlocking { model.save(demo).join() }
            check(awaitState { it.config == demo && it.link == "在线" }.events.isEmpty())
            compose.waitForIdle()
            android.util.Log.i("InterviewDemo", "ready")
            compose.waitUntil(120000) { gate.exists() }
            if (demo.dispatch) {
                event("RECEIVED")
                show("人工接警")
                Thread.sleep(4200)
                click("人工接警")
                event("ACCEPTED")
                Thread.sleep(4000)
                click("在线人员")
                show("下发指令")
                Thread.sleep(2200)
                click("下发指令")
                Thread.sleep(2300)
                click("请确认现场情况")
                event("PENDING")
                click("指令")
                event("CONFIRMED")
                Thread.sleep(3500)
                click("告警")
                show("解除告警")
                Thread.sleep(2300)
                click("解除告警")
            } else {
                Thread.sleep(3000)
                inst.runOnMainSync { model.toggle() }
                awaitState { it.link == "已断开" }
                Thread.sleep(1800)
                // SOS counts real elapsed time, not the synthetic duration of a batched gesture.
                val sos = compose.onNodeWithText("SOS")
                sos.performTouchInput { down(center) }
                Thread.sleep(2400)
                sos.performTouchInput { up() }
                awaitState { it.count == 1 }
                Thread.sleep(4000)
                inst.runOnMainSync { model.toggle() }
                event("RECEIVED")
                show("服务端已接收")
                event("ACCEPTED")
                event("PENDING")
                show("确认收到")
                Thread.sleep(4000)
                click("确认收到")
                event("CONFIRMED")
            }
            event("CLOSED")
            awaitState { it.count == 0 }
            show("告警已解除")
            android.util.Log.i("InterviewDemo", "closed")
            Thread.sleep(14000)
        } finally {
            gate.delete()
            runBlocking { model.save(original).join() }
            check(runBlocking { app.savedConfig().first() } == original)
        }
    }
}
