package com.zj.linkrescue

import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class AlertSettingsTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun switchesPersistIndependently() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("checkAlerts") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        fun stored() = runBlocking { context.savedAlerts().first() }
        val original = stored()
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
            "am start -W -n com.zj.linkrescue/.MainActivity")).use { it.readBytes() }
        compose.waitUntil(5000) {
            compose.onAllNodesWithContentDescription("设置").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("设置").performClick()
        try {
            for ((kind, initial) in original) {
                val sound = compose.onNodeWithContentDescription("${kind.label}铃声")
                val vibration = compose.onNodeWithContentDescription("${kind.label}振动")
                sound.performScrollTo().performClick()
                compose.waitUntil(3000) {
                    stored() == original + (kind to initial.copy(sound = !initial.sound))
                }
                vibration.performScrollTo().performClick()
                compose.waitUntil(3000) {
                    stored() == original + (kind to AlertOptions(!initial.sound, !initial.vibration))
                }
                sound.performClick()
                vibration.performClick()
                compose.waitUntil(3000) { stored() == original }
            }
            if (args.getString("preview") == "true") {
                compose.onAllNodesWithText("试播")[0].performScrollTo().performClick()
                Thread.sleep(2800)
            }
        } finally {
            runBlocking { original.forEach { (kind, options) ->
                context.storeAlert(kind, options.sound, options.vibration)
            } }
        }
    }
}
