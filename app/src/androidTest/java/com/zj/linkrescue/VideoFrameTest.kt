package com.zj.linkrescue

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.ParcelFileDescriptor
import android.view.TextureView
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.core.view.descendants
import androidx.media3.ui.PlayerView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.sources.audio.NoAudioSource
import com.pedro.encoder.input.sources.video.BitmapSource
import com.pedro.encoder.utils.gl.AspectRatioMode
import com.pedro.library.rtsp.RtspStream
import com.pedro.rtsp.rtsp.Protocol
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// Opt-in loop through the local or paired Termux server. No camera or microphone.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class VideoFrameTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun previewAndLiveEdges() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("videoFrames") == "true")
        val context = instrumentation.targetContext
        val config = Config(host = args.getString("mediaHost") ?: "127.0.0.1")
        val receiver = Receiver(context)
        val size = mutableStateOf(Quality.HD.displaySize(90))
        var preview: TextureView? = null
        lateinit var activity: MainActivity
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
            "am start -W -n com.zj.linkrescue/.MainActivity")).use { it.readBytes() }
        instrumentation.runOnMainSync {
            activity = ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().single()
            activity.setContent {
                Row {
                    Column(Modifier.weight(1f)) { PreviewVideo(size.value, true) { preview = it } }
                    Column(Modifier.weight(1f)) { LiveVideo(receiver) }
                }
            }
        }
        try {
            for (mode in Quality.entries) for (rotation in listOf(90, 0)) {
                val expected = mode.displaySize(rotation)
                instrumentation.runOnMainSync { size.value = expected }
                waitFor { preview?.let { it.isAvailable && matches(it, expected) } == true }
                val bitmap = Bitmap.createBitmap(mode.width, mode.height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.CYAN)
                Canvas(bitmap).drawRect(mode.width * .1f, mode.height * .1f,
                    mode.width * .9f, mode.height * .9f, Paint().apply { color = Color.RED })
                val ready = CountDownLatch(1)
                val checker = object : ConnectChecker {
                    override fun onConnectionStarted(url: String) = Unit
                    override fun onConnectionSuccess() = ready.countDown()
                    override fun onConnectionFailed(reason: String) = Unit
                    override fun onDisconnect() = Unit
                    override fun onAuthError() = Unit
                    override fun onAuthSuccess() = Unit
                }
                val stream = RtspStream(context, checker, BitmapSource(bitmap), NoAudioSource())
                val url = config.rtsp("FRAME_${mode.name}_$rotation")
                try {
                    instrumentation.runOnMainSync {
                        stream.getStreamClient().setLogs(false)
                        stream.getStreamClient().setProtocol(Protocol.TCP)
                        stream.getStreamClient().setOnlyVideo(true)
                        assertTrue(stream.prepareVideo(mode.width, mode.height, mode.kbps * 1000, mode.fps, 2, rotation))
                        assertTrue(stream.prepareAudio(44100, false, mode.audio * 1000))
                        stream.getGlInterface().setAspectRatioMode(AspectRatioMode.Adjust)
                        stream.startPreview(preview!!)
                        stream.startStream(url)
                    }
                    assertTrue("RTSP $url", ready.await(12, TimeUnit.SECONDS))
                    instrumentation.runOnMainSync { receiver.play(url) }
                    waitFor { receiver.status == "已渲染首帧" && receiver.videoRatio != null }
                    instrumentation.waitForIdleSync()
                    Thread.sleep(400)
                    instrumentation.runOnMainSync {
                        assertEquals("$mode $rotation", expected.ratio, receiver.videoRatio!!, .003f)
                        val player = (activity.window.decorView as android.view.ViewGroup).descendants.filterIsInstance<PlayerView>().single()
                        assertSame(receiver.player, player.player)
                        val output = player.videoSurfaceView as TextureView
                        for (view in listOf(preview!!, output)) {
                            assertTrue("$expected vs ${view.width}×${view.height}", matches(view, expected))
                            val frame = checkNotNull(view.getBitmap(100, 100))
                            try {
                                for ((x, y) in listOf(3 to 50, 96 to 50, 50 to 3, 50 to 96)) {
                                    assertTrue("$mode $rotation preview=${view === preview} edge $x,$y",
                                        Color.green(frame.getPixel(x, y)) > 130)
                                }
                                assertTrue(Color.red(frame.getPixel(50, 50)) > 130)
                            } finally { frame.recycle() }
                        }
                    }
                } finally {
                    instrumentation.runOnMainSync {
                        receiver.stop()
                        stream.release()
                    }
                    bitmap.recycle()
                }
                assertNull(receiver.videoRatio)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun matches(view: TextureView, expected: VideoDimensions) =
        view.width > 0 && kotlin.math.abs(view.height - view.width / expected.ratio) <= 2f

    private fun waitFor(condition: () -> Boolean) {
        repeat(120) {
            var done = false
            instrumentation.runOnMainSync { done = condition() }
            if (done) return
            Thread.sleep(100)
        }
        fail("Timed out waiting for video surface or decoded frame")
    }
}
