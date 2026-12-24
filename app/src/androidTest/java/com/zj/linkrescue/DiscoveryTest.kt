package com.zj.linkrescue

import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test

class DiscoveryTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun discoverWithoutSaving() {
        val host = InstrumentationRegistry.getArguments().getString("expectedHost")
        assumeNotNull(host)
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
            "am start -W -n com.zj.linkrescue/.MainActivity")).use { it.readBytes() }
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("自动发现服务器").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithContentDescription("设置").fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodesWithText("自动发现服务器").fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithContentDescription("设置").performClick()
        }
        compose.onNodeWithText("服务器 IP 或域名").performTextReplacement("192.168.0.254")
        compose.onNodeWithText("控制端口").performTextReplacement("12000")
        compose.onNodeWithText("流媒体端口").performTextReplacement("12001")
        compose.onNodeWithText("自动发现服务器").performScrollTo().performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("已找到 $host:8000", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        for (value in listOf(host!!, "8000", "8554")) compose.onNodeWithText(value).assertExists()
    }
}
