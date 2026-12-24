package com.zj.linkrescue

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.sources.video.BitmapSource
import com.pedro.library.rtsp.RtspStream
import com.pedro.rtsp.rtsp.Protocol
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in only. Use two unlocked test phones, a fresh demo server and the same run ID. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class LanPairTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun localDispatchAndMedia() {
        val args = InstrumentationRegistry.getArguments()
        val host = args.getString("lanHost")
        assumeTrue(host != null)
        val octets = host!!.split('.').map { it.toInt() }
        require(octets.size == 4 && octets.all { it in 0..255 })
        require(octets[0] == 10 || (octets[0] == 172 && octets[1] in 16..31) ||
            (octets[0] == 192 && octets[1] == 168))
        val run = requireNotNull(args.getString("runId"))
        require(run.matches(Regex("[a-zA-Z0-9]{1,10}")))
        val app = instrumentation.targetContext.applicationContext as RescueApp
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
            "am start -W -n com.zj.linkrescue/.MainActivity")).use { it.readBytes() }
        runBlocking {
            val model = app.terminal
            val original = checkNotNull(withTimeout(10000) { model.ui.first { it.loaded } }.config)
            val expectedHost = args.getString("originalHost") ?: "127.0.0.1"
            check(original.host == expectedHost && model.ui.value.track == null && model.ui.value.count == 0)
            if (Build.VERSION.SDK_INT >= 37 && app.checkSelfPermission(LAN) != 0) {
                withContext(Dispatchers.Main) {
                    val activity = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().single()
                    activity.requestPermissions(arrayOf(LAN), 890)
                }
                withTimeout(90000) { while (app.checkSelfPermission(LAN) != 0) delay(200) }
            }
            val field = "FIELD$run"
            val config = Config(if (original.dispatch) "BASE$run" else field,
                original.dispatch, host, "18009", "18555")
            val sos = "sos$run"
            val command = "command$run"
            suspend fun await(predicate: (Terminal) -> Boolean) =
                withTimeout(60000) { model.ui.first(predicate) }
            suspend fun event(id: String, state: String) = await { ui ->
                ui.events.any { it.optString("id") == id && it.optString("state") == state }
            }
            try {
                model.save(config).join()
                await { it.config == config && it.link == "在线" }
                android.util.Log.i("LanPair", "registered ${config.role}")
                if (config.dispatch) {
                    event(sos, "RECEIVED")
                    model.enqueue("SOS_ACCEPT", event = sos)
                    event(sos, "ACCEPTED")
                    model.enqueue("COMMAND", field, command, "请确认现场情况",
                        expires = System.currentTimeMillis() + 120000)
                    event(command, "CONFIRMED")
                    await { ui -> ui.devices.any { it.optString("id") == field && it.optString("stream") == "LIVE" } }
                    play(config.rtsp(field))
                    model.enqueue("SOS_CLOSE", event = sos)
                } else {
                    model.enqueue("SOS", "COMMAND", sos)
                    event(sos, "ACCEPTED")
                    event(command, "PENDING")
                    model.enqueue("COMMAND_RESULT", event = command, result = "CONFIRMED")
                    event(command, "CONFIRMED")
                    publish(app, config.rtsp(field)) {
                        model.streamStatus("LIVE")
                        event(sos, "CLOSED")
                    }
                    model.streamStatus("STOPPED")
                }
                event(sos, "CLOSED")
                await { it.count == 0 }
            } finally {
                model.save(original).join()
                assertEquals(original, app.savedConfig().first())
            }
        }
    }

    private suspend fun publish(app: RescueApp, url: String, ready: suspend () -> Unit) {
        val connected = CompletableDeferred<Unit>()
        val checker = object : ConnectChecker {
            override fun onConnectionStarted(url: String) = Unit
            override fun onConnectionSuccess() { connected.complete(Unit) }
            override fun onConnectionFailed(reason: String) { connected.completeExceptionally(IllegalStateException(reason)) }
            override fun onDisconnect() = Unit
            override fun onAuthError() = onConnectionFailed("auth")
            override fun onAuthSuccess() = Unit
        }
        val image = Bitmap.createBitmap(854, 480, Bitmap.Config.ARGB_8888)
        image.eraseColor(android.graphics.Color.CYAN)
        val stream = RtspStream(app, checker, BitmapSource(image), PcmSource())
        try {
            stream.getStreamClient().setProtocol(Protocol.TCP)
            stream.getStreamClient().setLogs(false)
            assertTrue(stream.prepareVideo(854, 480, 700000, 20, 2, 90))
            assertTrue(stream.prepareAudio(44100, false, 48000))
            stream.startStream(url)
            withTimeout(15000) { connected.await() }
            ready()
        } finally {
            stream.release()
            image.recycle()
        }
    }

    private suspend fun play(url: String) {
        val reader = ImageReader.newInstance(480, 854, ImageFormat.PRIVATE, 3, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
        reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(Looper.getMainLooper()))
        val receiver = Receiver(instrumentation.targetContext)
        try {
            withContext(Dispatchers.Main) {
                receiver.play(url)
                receiver.player!!.setVideoSurface(reader.surface)
            }
            withTimeout(20000) { while (receiver.status != "已渲染首帧" || !receiver.audio) delay(200) }
            var video = 0
            var audio = 0
            repeat(3) {
                delay(4000)
                withContext(Dispatchers.Main) {
                    val player = checkNotNull(receiver.player)
                    val frames = player.videoDecoderCounters!!.renderedOutputBufferCount
                    val buffers = player.audioDecoderCounters!!.renderedOutputBufferCount
                    android.util.Log.i("LanPair", "frames=$frames audio=$buffers")
                    assertTrue(frames > video && buffers > audio)
                    video = frames
                    audio = buffers
                }
            }
        } finally {
            withContext(Dispatchers.Main) { receiver.stop() }
            reader.close()
        }
    }
}
