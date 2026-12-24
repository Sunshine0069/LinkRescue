package com.zj.linkrescue

import android.graphics.Color
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.test.platform.app.InstrumentationRegistry
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.sources.audio.NoAudioSource
import com.pedro.encoder.input.sources.video.VideoSource
import com.pedro.library.rtsp.RtspStream
import com.pedro.rtsp.rtsp.Protocol
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Moving synthetic input. No camera, microphone or recording. */
private class PatternSource : VideoSource() {
    @Volatile private var running = false
    private var worker: Thread? = null

    override fun create(width: Int, height: Int, fps: Int, rotation: Int) = true
    override fun isRunning() = running
    override fun stop() {
        running = false
        worker?.join(1500)
    }
    override fun release() = stop()
    override fun start(surfaceTexture: SurfaceTexture) {
        surfaceTexture.setDefaultBufferSize(width, height)
        running = true
        worker = thread(isDaemon = true) {
            val surface = Surface(surfaceTexture)
            val paint = Paint()
            val random = Random(7)
            try {
                while (running) {
                    val canvas = surface.lockCanvas(null)
                    try {
                        canvas.drawColor(Color.BLACK)
                        repeat(600) {
                            paint.color = random.nextInt() or Color.BLACK
                            canvas.drawCircle(random.nextInt(width).toFloat(),
                                random.nextInt(height).toFloat(), 22f, paint)
                        }
                    } finally {
                        surface.unlockCanvasAndPost(canvas)
                    }
                    Thread.sleep(1000L / fps)
                }
            } finally {
                surface.release()
            }
        }
    }
}

/** Limit only the test publisher's TCP uplink, leaving device network settings untouched. */
private class TestUplink : AutoCloseable {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val listener = ServerSocket(0, 1, loopback).apply { receiveBufferSize = 8192 }
    val port = listener.localPort
    @Volatile var limited = false
    val bytes = AtomicLong()
    @Volatile private var client: Socket? = null
    @Volatile private var upstream: Socket? = null

    fun start() = thread(isDaemon = true) {
        try {
            listener.accept().use { source ->
                client = source
                Socket(loopback, 8554).use { target ->
                    upstream = target
                    thread(isDaemon = true) {
                        runCatching { target.getInputStream().copyTo(source.getOutputStream()) }
                    }
                    val buffer = ByteArray(2048)
                    while (true) {
                        val count = source.getInputStream().read(buffer)
                        if (count < 0) break
                        if (limited) Thread.sleep((count * 1000L + 31999) / 32000)
                        target.getOutputStream().write(buffer, 0, count)
                        bytes.addAndGet(count.toLong())
                    }
                }
            }
        } catch (e: java.io.IOException) {
            if (!listener.isClosed) Log.w("Stage9", "Uplink closed", e)
        }
    }

    override fun close() {
        listener.close()
        client?.close()
        upstream?.close()
    }
}

class WeakNetworkTest {
    @Test fun throttledUplink() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("throttle") == "true")
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
            "am start -W -n com.zj.linkrescue/.MainActivity")).use { it.readBytes() }
        val connected = CountDownLatch(1)
        val failure = AtomicReference<String>()
        val checker = object : ConnectChecker {
            override fun onConnectionStarted(url: String) = Unit
            override fun onConnectionSuccess() = connected.countDown()
            override fun onConnectionFailed(reason: String) { failure.set(reason); connected.countDown() }
            override fun onDisconnect() = Unit
            override fun onAuthError() = onConnectionFailed("auth")
            override fun onAuthSuccess() = Unit
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val mode = Quality.HD
        val stream = RtspStream(context, checker, PatternSource(), NoAudioSource())
        val client = stream.getStreamClient()
        TestUplink().use { relay ->
            try {
                relay.start()
                client.setLogs(false)
                client.setProtocol(Protocol.TCP)
                client.setOnlyVideo(true)
                assertTrue(stream.prepareVideo(mode.width, mode.height, mode.kbps * 1000, mode.fps, 2, 90))
                assertTrue(stream.prepareAudio(44100, false, mode.audio * 1000))
                stream.startStream("rtsp://127.0.0.1:${relay.port}/live/STAGE9")
                assertTrue("Publisher timeout", connected.await(15, TimeUnit.SECONDS))
                assertNull(failure.get())
                val policy = BitratePolicy(mode.kbps)
                var rate = mode.kbps
                var low = rate
                var bytes = relay.bytes.get()
                var time = SystemClock.elapsedRealtime()
                var firstCut = 0
                for (second in 1..95) {
                    relay.limited = second > 4 && firstCut == 0 && second <= 42
                    Thread.sleep(1000)
                    val now = SystemClock.elapsedRealtime()
                    val sent = relay.bytes.get()
                    assertTrue("Sampling suspended", now - time < 4000)
                    val kbps = (sent - bytes) * 8 / (now - time)
                    bytes = sent
                    time = now
                    val used = client.getItemsInCache() * 100 / client.getCacheSize().coerceAtLeast(1)
                    val drops = client.getDroppedVideoFrames() + client.getDroppedAudioFrames()
                    val next = policy.sample(rate, used, drops)
                    if (next != rate) {
                        stream.setVideoBitrateOnFly(next * 1000)
                        if (relay.limited && next < rate) firstCut = second
                        rate = next
                        low = minOf(low, rate)
                    }
                    Log.i("Stage9", "t=$second limited=${relay.limited} kbps=$kbps cache=$used drops=$drops target=$rate")
                    assertNull(failure.get())
                    assertTrue(stream.isStreaming)
                    if (firstCut > 0 && rate == mode.kbps && used <= 5 && kbps > 0) break
                    if (second >= 42 && firstCut == 0) break
                }
                assertTrue("No reduction under load", firstCut > 0 && low < mode.kbps)
                assertEquals("No full recovery", mode.kbps, rate)
            } finally {
                relay.limited = false
                stream.release()
            }
        }
    }
}
