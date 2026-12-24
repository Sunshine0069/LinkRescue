package com.zj.linkrescue

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.pedro.encoder.input.sources.audio.NoAudioSource
import java.util.UUID
import android.media.ImageReader
import android.graphics.ImageFormat
import android.hardware.HardwareBuffer
import androidx.test.platform.app.InstrumentationRegistry
import com.pedro.common.ConnectChecker
import com.pedro.encoder.Frame
import com.pedro.encoder.input.audio.GetMicrophoneData
import com.pedro.encoder.input.sources.audio.AudioSource
import kotlinx.coroutines.*
import com.pedro.encoder.input.sources.video.BitmapSource
import com.pedro.library.rtsp.RtspStream
import com.pedro.rtsp.rtsp.Protocol
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

// 1024 mono samples per AAC frame at 44.1 kHz. No microphone access.
internal class PcmSource : AudioSource() {
    private var task: Job? = null
    override fun create(sampleRate: Int, isStereo: Boolean, echoCanceler: Boolean, noiseSuppressor: Boolean) =
        sampleRate == 44100 && !isStereo
    override fun start(getMicrophoneData: GetMicrophoneData) {
        task = CoroutineScope(Dispatchers.Default).launch {
            val pcm = ByteArray(2048)
            val base = com.pedro.common.TimeUtils.getCurrentTimeMicro()
            var frame = 0L
            while (isActive) {
                val timestamp = base + frame++ * 1024_000_000L / 44100
                delay(((timestamp - com.pedro.common.TimeUtils.getCurrentTimeMicro()) / 1000).coerceAtLeast(0))
                getMicrophoneData.inputPCMData(Frame(pcm, 0, pcm.size, timestamp))
            }
        }
    }
    override fun stop() { task?.cancel() }
    override fun isRunning() = task?.isActive == true
    override fun release() = stop()
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MediaLoopTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun syntheticRtspLoop() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("rtspLoop") == "true")
        assertTrue(codecs().isNotEmpty())
        for (mode in Quality.entries) loop(mode)
    }

    @Test fun syntheticLocalVideo() {
        loop(Quality.LOW, localOnly = true)
    }

    // Isolate the player and transport from camera faults without creating a recording.
    @Test fun syntheticLiveOnly() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveOnly") == "true")
        loop(Quality.STANDARD, liveOnly = true)
    }

    private fun loop(mode: Quality, localOnly: Boolean = false, liveOnly: Boolean = false) {
        val context = instrumentation.targetContext
        val url = Config().rtsp("LOOP_${mode.name}")
        val connected = CountDownLatch(1)
        val failure = AtomicReference<String>()
        val checker = object : ConnectChecker {
            override fun onConnectionStarted(url: String) = Unit
            override fun onConnectionSuccess() = connected.countDown()
            override fun onConnectionFailed(reason: String) {
                failure.set(reason)
                connected.countDown()
            }
            override fun onDisconnect() = Unit
            override fun onAuthError() = onConnectionFailed("auth")
            override fun onAuthSuccess() = Unit
        }
        val image = Bitmap.createBitmap(mode.width, mode.height, Bitmap.Config.ARGB_8888)
        image.eraseColor(android.graphics.Color.CYAN)
        var summary = ""
        val receiver = Receiver(context) { summary = it }
        val reader = ImageReader.newInstance(mode.height, mode.width, ImageFormat.PRIVATE, 3,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
        reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() },
            android.os.Handler(android.os.Looper.getMainLooper()))
        val stream = RtspStream(context, checker, BitmapSource(image), if (localOnly) NoAudioSource() else PcmSource())
        val folder = Clips.directory(context, "synthetic-${UUID.randomUUID()}")
        val saved = CountDownLatch(1)
        val recorder = ClipRecorder { saved.countDown() }
        fun startClip() {
            instrumentation.runOnMainSync {
                recorder.start(stream, folder) { failure.set("Recording error") }
            }
        }
        fun checkClip() {
            instrumentation.runOnMainSync { recorder.stop(stream) }
            assertTrue(saved.await(8, TimeUnit.SECONDS))
            val clip = folder.listFiles()!!.single()
            assertEquals("mp4", clip.extension)
            MediaMetadataRetriever().use {
                it.setDataSource(clip.absolutePath)
                assertEquals("yes", it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
                assertEquals(!localOnly, it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
                assertTrue(it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() > 500)
                val frame = it.getFrameAtTime(0)
                assertNotNull(frame)
                frame?.recycle()
            }
        }
        try {
            stream.getStreamClient().setLogs(false)
            stream.getStreamClient().setProtocol(Protocol.TCP)
            assertTrue(stream.prepareVideo(mode.width, mode.height, mode.kbps * 1000, mode.fps, 2, 90))
            assertTrue(stream.prepareAudio(44100, false, mode.audio * 1000))
            if (localOnly) {
                stream.getStreamClient().setOnlyVideo(true)
                startClip()
                Thread.sleep(3000)
                checkClip()
                return
            }
            stream.startStream(url)
            assertTrue("RTSP timeout $mode", connected.await(16, TimeUnit.SECONDS))
            assertNull(failure.get())
            instrumentation.runOnMainSync {
                receiver.play(url)
                receiver.player!!.setVideoSurface(reader.surface)
            }
            val deadline = android.os.SystemClock.elapsedRealtime() + 18000
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                if (receiver.status == "已渲染首帧" && receiver.audio) break
                Thread.sleep(100)
            }
            assertEquals("$mode", "已渲染首帧", receiver.status)
            assertTrue("AAC $mode", receiver.audio)
            if (!liveOnly) startClip()
            val before = stream.getStreamClient().getSentVideoFrames()
            stream.setVideoBitrateOnFly(mode.kbps * 500)
            val soak = liveOnly || mode == Quality.STANDARD &&
                InstrumentationRegistry.getArguments().getString("soak") == "true"
            var previousAudio = 0
            var previousVideo = 0
            repeat(if (soak) 75 else 1) { index ->
                Thread.sleep(4000)
                var audio = 0
                var video = 0
                instrumentation.runOnMainSync {
                    video = receiver.player?.videoDecoderCounters?.renderedOutputBufferCount ?: 0
                    audio = receiver.player?.audioDecoderCounters?.renderedOutputBufferCount ?: 0
                }
                android.util.Log.i("LoopResult", "$mode sample=${index + 1} video=$video audio=$audio")
                assertTrue("Video output $mode · $video", video - previousVideo >= mode.fps)
                assertTrue("Audio output $mode · $audio", audio - previousAudio >= 40)
                assertNull(failure.get())
                previousAudio = audio
                previousVideo = video
            }
            if (!liveOnly) checkClip()
            assertTrue(stream.isStreaming)
            assertTrue(stream.getStreamClient().getSentVideoFrames() > before)
            assertTrue("Audio packets $mode", stream.getStreamClient().getSentAudioFrames() > 0)
        } finally {
            instrumentation.runOnMainSync { receiver.stop() }
            if (recorder.active) instrumentation.runOnMainSync { recorder.stop(stream) }
            reader.setOnImageAvailableListener(null, null)
            reader.close()
            stream.release()
            folder.deleteRecursively()
            image.recycle()
        }
        assertTrue(summary, summary.contains("LOOP_${mode.name}"))
        assertTrue(summary, summary.contains("首帧 ") && summary.contains("视频渲染"))
    }
}
