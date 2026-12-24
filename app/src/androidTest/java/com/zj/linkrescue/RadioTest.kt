package com.zj.linkrescue

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Test

class RadioTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun lateGrantDoesNotOpenMicAndBusyPressIsIgnored() {
        val scope = MainScope()
        val commands = mutableListOf<String>()
        val radio = Radio(instrumentation.targetContext, scope, {
            commands.add(it)
            "ticket"
        }, { false })
        try {
            instrumentation.runOnMainSync {
                radio.join()
                radio.update("", 2, "", "A")
                radio.press()
                radio.release()
                radio.update("A", 2, "ticket", "A")
                assertFalse(radio.ui.value.talking)
                radio.update("B", 2, "", "A")
                radio.press()
                radio.leave()
                assertEquals(listOf("PTT_JOIN", "PTT_REQUEST", "PTT_RELEASE", "PTT_LEAVE"), commands)
                assertEquals(RadioState(), radio.ui.value)
            }
        } finally { scope.cancel() }
    }

    @Test fun onlyPlaysValidPcmWhileListening() {
        val scope = MainScope()
        val radio = Radio(instrumentation.targetContext, scope, { "ok" }, { false })
        val silence = ByteArray(640).toByteString()
        try {
            instrumentation.runOnMainSync {
                radio.join()
                radio.update("", 2, "", "A")
                radio.receive(silence)
                radio.update("B", 2, "", "A")
                radio.receive(ByteArray(20).toByteString())
                repeat(5) { radio.receive(silence) }
            }
            val deadline = android.os.SystemClock.elapsedRealtime() + 4000
            while (radio.ui.value.played < 5 && android.os.SystemClock.elapsedRealtime() < deadline)
                Thread.sleep(50)
            assertEquals(5, radio.ui.value.played)
            assertEquals("", radio.ui.value.message)
            instrumentation.runOnMainSync {
                radio.disconnected()
                radio.receive(silence)
                assertEquals(RadioState(), radio.ui.value)
                radio.leave()
            }
        } finally { scope.cancel() }
    }
}
