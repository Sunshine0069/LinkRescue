package com.zj.linkrescue

import android.content.pm.PackageManager
import android.Manifest.permission.*
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.compose.runtime.*
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import com.pedro.encoder.input.sources.audio.NoAudioSource
import com.pedro.encoder.input.sources.video.Camera2Source
import com.pedro.encoder.input.video.CameraCallbacks
import com.pedro.encoder.input.video.CameraHelper
import com.pedro.encoder.utils.gl.AspectRatioMode
import com.pedro.library.rtsp.RtspStream
import com.pedro.rtsp.rtsp.Protocol

enum class Quality(val title: String, val width: Int, val height: Int, val fps: Int,
                   val kbps: Int, val audio: Int) {
    HD("高清", 1280, 720, 25, 1800, 64),
    STANDARD("标准", 854, 480, 20, 700, 48),
    LOW("窄带", 320, 240, 10, 180, 24)
}

fun Config.rtsp(device: String) = "rtsp://$host:$media/live/$device"

class Publisher(
    private val report: (String) -> Unit,
    notify: (String) -> Unit,
    private val summary: (String) -> Unit
) {
    internal val recovery = MediaRecovery()
    val recorder = ClipRecorder(notify)

    fun streamRecordStop() {
        stream?.let { recorder.stop(it) }
    }

    fun record(folder: java.io.File) {
        val current = stream ?: return
        try {
            recorder.start(current, folder) { if (stream === current) stop("录像失败") }
        } catch (e: Exception) { stop("录像失败 · ${e.javaClass.simpleName}") }
    }

    private var request = ""
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private var stream: RtspStream? = null
    private var mic: MicrophoneSource? = null
    var muted by mutableStateOf(false)
        private set
    var status by mutableStateOf("未开启")
        private set
    internal var previewSize by mutableStateOf<VideoDimensions?>(null)
        private set
    var active by mutableStateOf(false)
        private set
    var sending by mutableStateOf(false)
        private set
    var target by mutableIntStateOf(0)
        private set
    var measured by mutableLongStateOf(0)
        private set

    private var policy: BitratePolicy? = null
    var adjustment by mutableStateOf("")
        private set

    fun automatic(enabled: Boolean, mode: Quality) {
        policy = if (enabled) BitratePolicy(mode.kbps) else null
        adjustment = if (enabled) "自动调节已开启" else "已切换为手动，保留当前目标"
    }

    fun sampleNetwork() {
        val client = stream?.getStreamClient() ?: return
        val controller = policy ?: return
        if (!sending) return
        val used = client.getItemsInCache() * 100 / client.getCacheSize().coerceAtLeast(1)
        val drops = client.getDroppedVideoFrames() + client.getDroppedAudioFrames()
        val next = controller.sample(target, used, drops)
        if (next == target) return
        val old = target
        bitrate(next)
        adjustment = when {
            target != next -> "调节失败，请手动重配"
            next < old -> "缓存积压或丢帧 · $old → $next kbps"
            else -> "缓存持续平稳 · $old → $next kbps"
        }
    }

    private fun checker(token: Int) = object : ConnectChecker {
        private fun update(block: () -> Unit) {
            main.post { if (token == generation) block() }
        }
        override fun onConnectionStarted(url: String) = Unit
        override fun onAuthSuccess() = Unit
        override fun onConnectionSuccess() = update {
            status = "RTSP 已连接"
            recovery.connected()
            sending = true
            report("LIVE")
        }
        override fun onNewBitrate(bitrate: Long) = update { measured = bitrate / 1000 }
        override fun onAuthError() = update { stop("认证失败") }
        override fun onConnectionFailed(reason: String) = update {
            if (reason.contains("401") || reason.contains("403") || reason.contains("auth", true))
                stop("认证失败")
            else interrupted("推流失败，请检查地址、端口和网络")
        }
        override fun onDisconnect() = update { interrupted("推流连接已断开") }
    }

    private fun cameraSource(
        context: Context, session: Int, autoRecover: Boolean, attempt: Int = 0
    ): Camera2Source {
        val source = Camera2Source(context)
        source.setCameraCallback(object : CameraCallbacks {
            private var failed = false
            private var opened = false

            private fun current() = session == generation && stream?.videoSource === source

            override fun onCameraOpened() {
                main.post {
                    if (!current() || failed) return@post
                    opened = true
                    if (attempt > 0) {
                        stream?.requestKeyframe()
                        status = "相机已重新打开 · 第 $attempt 次恢复"
                    }
                }
            }

            override fun onCameraChanged(facing: CameraHelper.Facing) = Unit
            override fun onCameraError(error: String) = failure("相机异常")
            override fun onCameraDisconnected() = failure("相机已断开")

            private fun failure(reason: String) {
                main.post {
                    if (!current() || failed) return@post
                    failed = true
                    if (!autoRecover || !sending || recorder.active || attempt >= 3) {
                        return@post stop("$reason，请检查相机后重试")
                    }
                    status = "$reason，正在恢复 ${attempt + 1}/3"
                    main.postDelayed({
                        if (current()) recover()
                    }, 2000)
                }
            }

            private fun recover() {
                val camera = stream ?: return
                if (!sending || recorder.active || context.checkSelfPermission(CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    return stop("相机恢复已取消")
                }
                try {
                    val replacement = cameraSource(context, session, autoRecover, attempt + 1)
                    camera.changeVideoSource(replacement)
                    // RootEncoder starts the replacement only when the old source is still running.
                    if (!replacement.isRunning()) replacement.start(camera.getGlInterface().getSurfaceTexture())
                } catch (_: Exception) {
                    stop("相机恢复失败，请检查相机后重试")
                }
            }

            init {
                if (attempt > 0) main.postDelayed({
                    if (current() && !opened && !failed) stop("相机恢复超时，请手动重试")
                }, 5000)
            }
        })
        return source
    }

    fun start(view: TextureView, mode: Quality, url: String?, audio: Boolean, folder: java.io.File? = null,
              autoRecover: Boolean = false) {
        stop()
        if (url != null) {
            if (!canReachLan(view.context, url)) return stop("需局域网授权")
            recovery.begin(url, {
                view.isAvailable && canReachLan(view.context, url) &&
                    view.context.checkSelfPermission(CAMERA) == PackageManager.PERMISSION_GRANTED &&
                    (!audio || view.context.checkSelfPermission(RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            }) { open(view, mode, url, audio, null, autoRecover) }
        }
        open(view, mode, url, audio, folder, autoRecover)
    }

    private fun open(view: TextureView, mode: Quality, url: String?, audio: Boolean,
                     folder: java.io.File?, autoRecover: Boolean) {
        request = when {
            folder != null -> "本地录像"
            url == null -> "本地预览"
            else -> "RTSP 推流"
        }
        request += " · ${mode.title} · ${mode.width}×${mode.height} · ${mode.fps} fps"
        if (url != null || folder != null) request += if (audio) " · AAC ${mode.audio} kbps" else " · 纯视频"
        val context = view.context
        if (!view.isAvailable || context.checkSelfPermission(CAMERA) != PackageManager.PERMISSION_GRANTED ||
            (audio && context.checkSelfPermission(RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)) {
            return stop("请检查画面和采集权限")
        }
        try {
            val sound = if (audio) MicrophoneSource() else NoAudioSource()
            mic = sound as? MicrophoneSource
            val session = generation
            val camera = RtspStream(context, checker(session), cameraSource(context, session, autoRecover), sound)
            stream = camera
            camera.getStreamClient().apply {
                setLogs(false)
                setProtocol(Protocol.TCP)
                setOnlyVideo(!audio)
            }
            target = mode.kbps
            val rotation = captureRotation(view.resources.configuration.orientation)
            if (!camera.prepareVideo(mode.width, mode.height, target * 1000, mode.fps, 2, rotation)) {
                return stop("视频配置失败，请更换档位")
            }
            if ((url != null || folder != null) && !camera.prepareAudio(44100, false, mode.audio * 1000)) {
                return stop("音频初始化失败，请尝试纯视频")
            }
            if (muted) mic?.mute()
            camera.forceFpsLimit(true)
            camera.getGlInterface().setAspectRatioMode(AspectRatioMode.Adjust)
            camera.startPreview(view)
            previewSize = mode.displaySize(rotation)
            active = true
            status = "本地预览已启动"
            if (folder != null) record(folder)
            if (url != null) {
                status = "正在连接媒体服务"
                report("CONNECTING")
                camera.startStream(url)
                val token = generation
                main.postDelayed({
                    if (generation == token && !sending) interrupted("推流连接超时")
                }, 15000)
            }
        } catch (e: Exception) {
            stop("采集失败 · ${e.javaClass.simpleName}，请检查占用和权限")
        }
    }

    fun bitrate(kbps: Int) {
        val current = stream ?: return
        try {
            current.setVideoBitrateOnFly(kbps * 1000)
            target = kbps
        } catch (_: Exception) { status = "调码失败，请停止后重配" }
    }

    fun mute() {
        val source = mic ?: return
        if (muted) source.unMute() else source.mute()
        muted = !muted
    }

    fun stats(): String {
        val c = stream?.getStreamClient() ?: return ""
        return "缓存 ${c.getItemsInCache()}/${c.getCacheSize()} · 视频 ${c.getSentVideoFrames()} 包 · 音频 ${c.getSentAudioFrames()} 包 · 丢帧 ${c.getDroppedVideoFrames() + c.getDroppedAudioFrames()}"
    }

    private fun interrupted(reason: String) {
        if (!recovery.enabled || recovery.url == null) return stop(reason)
        release(reason)
        recovery.schedule(reason) { stop("重连已取消，请检查画面和权限") }
    }

    fun stop(reason: String = "已停止") {
        recovery.cancel()
        muted = false
        release(reason)
    }

    private fun release(reason: String) {
        generation++
        policy = null
        adjustment = ""
        val previous = stream
        previous?.let { recorder.stop(it) }
        if (previous != null || reason != "已停止") {
            val data = if (sending) "\n目标 $target kbps · 最近发送 $measured kbps\n${stats()}" else ""
            summary("$request\n$status → $reason$data")
        }
        stream = null
        mic = null
        if (active || previous != null) report("STOPPED")
        sending = false
        active = false
        previewSize = null
        measured = 0
        status = reason
        runCatching { previous?.release() }.onFailure { status = "释放异常 · ${it.javaClass.simpleName}" }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class Receiver(
    private val context: Context,
    private val summary: (String) -> Unit = {}
) {
    internal val recovery = MediaRecovery()
    private val main = Handler(Looper.getMainLooper())
    private val timeout = Runnable { interrupted("等待画面超时") }
    private var started = 0L
    private var firstFrameMs: Long? = null
    private var device = ""
    var videoRatio by mutableStateOf<Float?>(null)
        private set
    var player by mutableStateOf<ExoPlayer?>(null)
        private set
    var status by mutableStateOf("等待播放")
        private set
    var audio by mutableStateOf(false)
        private set

    fun play(url: String) {
        stop()
        if (!canReachLan(context, url)) return stop("需局域网授权")
        recovery.begin(url, { canReachLan(context, url) }) { open(url) }
        open(url)
    }

    private fun open(url: String) {
        try {
            device = url.substringAfterLast('/')
            started = android.os.SystemClock.elapsedRealtime()
            firstFrameMs = null
            val current = ExoPlayer.Builder(context).build()
            player = current
            status = "连接中，等待首帧"
            current.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (player !== current) return
                    playbackRatio(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)
                        ?.let { videoRatio = it }
                }
                override fun onRenderedFirstFrame() {
                    if (player === current) {
                        main.removeCallbacks(timeout)
                        if (firstFrameMs == null) {
                            firstFrameMs = android.os.SystemClock.elapsedRealtime() - started
                            recovery.connected()
                        }
                        status = "已渲染首帧"
                    }
                }
                override fun onTracksChanged(tracks: Tracks) {
                    if (player === current) audio = tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (player !== current) return
                    when (state) {
                        Player.STATE_ENDED -> interrupted("直播结束")
                        Player.STATE_BUFFERING -> if (firstFrameMs != null) main.postDelayed(timeout, 15000)
                        Player.STATE_READY -> if (firstFrameMs != null) main.removeCallbacks(timeout)
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (player !== current) return
                    val reason = "播放失败 · ${error.errorCodeName}"
                    val auth = generateSequence<Throwable>(error) { it.cause }.any {
                        it.message?.contains(Regex("""\b(401|403)\b|unauthorized|forbidden""", RegexOption.IGNORE_CASE)) == true
                    }
                    when {
                        auth -> stop("播放认证失败")
                        error.errorCodeName.contains("DECOD") -> stop(reason)
                        else -> interrupted(reason)
                    }
                }
            })
            val source = RtspMediaSource.Factory().setSocketFactory(LiveSocketFactory)
                .setForceUseRtpTcp(true).setTimeoutMs(8000)
                .createMediaSource(MediaItem.fromUri(url))
            current.setMediaSource(source)
            main.postDelayed(timeout, 15000)
            current.prepare()
            current.play()
        } catch (e: Exception) { stop("播放失败 · ${e.javaClass.simpleName}") }
    }

    fun stats(): String {
        val current = player ?: return ""
        val first = firstFrameMs?.let { "首帧 $it ms" } ?: "尚无首帧"
        val format = current.videoFormat
        val size = if (format != null && format.width > 0) "${format.width}×${format.height}" else "分辨率未知"
        val video = current.videoDecoderCounters?.renderedOutputBufferCount ?: 0
        val sound = current.audioDecoderCounters?.renderedOutputBufferCount ?: 0
        return "$first · $size\n视频渲染 $video 帧 · 音频输出 $sound 个缓冲区"
    }

    private fun interrupted(reason: String) {
        if (!recovery.enabled || recovery.url == null) return stop(reason)
        release(reason)
        recovery.schedule(reason) { stop("重连已取消，请检查局域网权限") }
    }

    fun stop(message: String = "已释放") {
        recovery.cancel()
        release(message)
    }

    private fun release(message: String) {
        main.removeCallbacks(timeout)
        val old = player
        if (old != null || message != "已释放") {
            summary("RTSP 播放 · $device · $message\n${stats()}")
        }
        player = null
        videoRatio = null
        old?.release()
        audio = false
        status = message
    }
}
