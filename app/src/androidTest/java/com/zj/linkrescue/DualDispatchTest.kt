package com.zj.linkrescue

import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Opt-in only. Use a dedicated demo server and device B01. */
class DualDispatchTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun present(label: String) = compose.onAllNodesWithText(label, substring = true)
        .fetchSemanticsNodes().isNotEmpty()

    private fun click(label: String) {
        compose.waitUntil(12000) { present(label) }
        compose.onAllNodesWithText(label, substring = true).onFirst()
            .performSemanticsAction(SemanticsActions.OnClick)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun commandStation() {
        val mode = InstrumentationRegistry.getArguments().getString("dualDispatch")
        assumeTrue(mode in listOf("control", "video", "videoOnly", "radio", "location", "mapList", "diagnostics",
            "closeAndDecline", "liveMap", "talkBoth", "busyLease", "radioReconnect"))
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
            "am start -W -n com.zj.linkrescue/.MainActivity")).use { it.readBytes() }
        compose.waitUntil(12000) { present("终端配置") || present("B01") }
        if (present("终端配置")) {
            click("指挥端")
            compose.waitUntil(3000) { present("B01") && present("127.0.0.1") }
            click("保存并进入终端")
        }
        compose.waitUntil(15000) { present("指挥端  B01") && present("在线人员") }
        when (mode) {
            "closeAndDecline" -> {
                compose.waitUntil(15000) { present("A01") && present("指挥端已接警") }
                compose.onNodeWithText("解除告警").performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(12000) { present("告警已解除") }
                click("在线人员")
                compose.onNodeWithText("下发指令").performSemanticsAction(SemanticsActions.OnClick)
                click("请返回集合点")
                click("指令")
                compose.waitUntil(90000) { present("现场已拒绝") }
            }
            "liveMap" -> {
                click("在线人员")
                compose.waitUntil(60000) { present("A01") && present("GCJ02") && present("±") }
                click("打开人员地图")
                // Only the person holding the phone can choose to load the SDK.
                compose.waitUntil(120000) { !present("高德地图隐私说明") }
                compose.waitUntil(20000) {
                    present("蓝圈表示定位精度") || present("地图不可用") || present("地图初始化失败")
                }
                assertTrue("Map did not load", present("蓝圈表示定位精度"))
                onView(isAssignableFrom(com.amap.api.maps.MapView::class.java)).check { view, error ->
                    if (error != null) throw error
                    val map = (view as com.amap.api.maps.MapView).map
                    assertTrue("A01 marker missing", map.mapScreenMarkers.any { it.title == "A01" })
                }
                Thread.sleep(10000)
            }
            "busyLease", "radioReconnect" -> {
                click("对讲")
                compose.waitUntil(15000) { present("2 人接入") && present("按住说话") }
                compose.waitUntil(60000) { present("A01 正在发言") && present("个语音包") }
                if (mode == "busyLease") {
                    val start = android.os.SystemClock.elapsedRealtime()
                    compose.onNodeWithText("频道占用").performTouchInput { longClick(durationMillis = 800) }
                    compose.onNodeWithText("A01 正在发言").assertExists()
                    compose.waitUntil(35000) { present("频道空闲") }
                    val elapsed = android.os.SystemClock.elapsedRealtime() - start
                    android.util.Log.i("Stage7", "busy lease ms=$elapsed")
                    assertTrue("Unexpected release after $elapsed ms", elapsed in 27000..34000)
                } else {
                    compose.waitUntil(30000) { present("等待控制服务连接") }
                    compose.waitUntil(60000) { present("2 人接入") && present("频道空闲") }
                    Thread.sleep(1500)
                    compose.onNodeWithText("频道空闲").assertExists()
                }
            }
            "talkBoth" -> {
                click("对讲")
                compose.waitUntil(15000) { present("2 人接入") }
                if (present("允许使用麦克风")) {
                    click("允许使用麦克风")
                    val context = InstrumentationRegistry.getInstrumentation().targetContext
                    compose.waitUntil(90000) {
                        context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == 0
                    }
                    compose.waitUntil(10000) { compose.onAllNodes(isRoot()).fetchSemanticsNodes(false).isNotEmpty() }
                }
                compose.waitUntil(120000) { present("按住说话") && present("2 人接入") }
                val point = compose.onNodeWithText("按住说话").fetchSemanticsNode().boundsInRoot.center
                compose.onRoot().performTouchInput { down(point) }
                try {
                    compose.waitUntil(5000) { present("正在发言 · 剩余") }
                    Thread.sleep(4000)
                } finally {
                    compose.onRoot().performTouchInput { up() }
                }
                compose.waitUntil(90000) { present("个语音包") }
                compose.waitUntil(40000) { present("频道空闲") }
            }
            "diagnostics" -> {
                click("诊断")
                compose.waitUntil(15000) { present("同步 · REGISTERED") && present("往返 ms") }
                click("查询 AVC / AAC")
                compose.waitUntil(12000) { present("video/avc") && present("audio/mp4a-latm") }
                click("收起")
                val filter = compose.onNode(hasSetTextAction())
                filter.performTextReplacement("stage7-no-match")
                compose.waitUntil(3000) { present("显示 0 条") && !present("同步 · REGISTERED") }
                filter.performTextReplacement("registered")
                compose.waitUntil(3000) { present("同步 · REGISTERED") }
                click("清空全部")
                click("取消")
                compose.waitUntil(3000) { present("同步 · REGISTERED") }
            }
            "mapList" -> {
                click("在线人员")
                click("打开人员地图")
                compose.waitUntil(3000) { present("高德地图隐私说明") }
                click("仅看列表")
                compose.waitUntil(12000) {
                    !present("高德地图隐私说明") && present("打开人员地图") &&
                        present("FIELD7") && present("GCJ02") && present("±")
                }
            }
            "control" -> {
                compose.waitUntil(15000) { present("A01") && present("人工接警") }
                compose.onNodeWithText("人工接警").performSemanticsAction(SemanticsActions.OnClick)
                click("在线人员")
                click("下发指令")
                click("请确认现场情况")
                click("指令")
                compose.waitUntil(90000) { present("现场已确认") }
            }
            "video", "videoOnly" -> {
                click("图传")
                compose.waitUntil(15000) { present("rtsp://127.0.0.1:8554/live/A01") }
                // Only the test window stays awake. Its activity closes with instrumentation.
                onView(isAssignableFrom(PlayerView::class.java)).check { view, error ->
                    if (error != null) throw error
                    view.keepScreenOn = true
                }
                click("播放直播")
                compose.waitUntil(25000) { present("已渲染首帧") }
                val samples = InstrumentationRegistry.getArguments().getString("samples")
                    ?.toIntOrNull()?.coerceIn(1, 60) ?: 3
                var video = 0
                var audio = 0
                repeat(samples) { index ->
                    Thread.sleep(5000)
                    compose.onNodeWithText("已渲染首帧").assertExists()
                    var v = 0
                    var a = 0
                    onView(isAssignableFrom(PlayerView::class.java)).check { view, error ->
                        if (error != null) throw error
                        val player = (view as PlayerView).player as ExoPlayer
                        v = player.videoDecoderCounters?.renderedOutputBufferCount ?: 0
                        a = player.audioDecoderCounters?.renderedOutputBufferCount ?: 0
                    }
                    android.util.Log.i("DualResult", "sample=${index + 1} video=$v audio=$a")
                    assertTrue("No video progress", v > video)
                    if (mode == "video") assertTrue("No audio progress", a > audio)
                    else assertTrue("Unexpected audio output", a == 0)
                    video = v
                    audio = a
                }
                click("停止播放")
            }
            "location" -> {
                click("在线人员")
                compose.waitUntil(15000) { present("A01") && present("GCJ02") && present("±") }
                compose.waitUntil(45000) { present("最后已知位置") }
            }
            "radio" -> {
                click("对讲")
                compose.waitUntil(90000) { present("个语音包") }
                Thread.sleep(3000)
            }
        }
    }
}
