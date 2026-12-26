package com.zj.linkrescue

import android.content.pm.PackageManager
import android.Manifest.permission.CAMERA
import android.Manifest.permission.RECORD_AUDIO
import android.app.Activity
import kotlinx.coroutines.delay
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.LayoutInflater
import android.view.TextureView
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.PlayerView

@Composable
fun VideoPanel(c: Config, ui: Terminal, model: TerminalModel) {
    val context = LocalContext.current
    val publisher = remember(c) { Publisher(model::streamStatus, model::notice) { model.recordMedia(c.owner, it) } }
    val receiver = remember(c) { Receiver(context) { model.recordMedia(c.owner, it) } }
    LifecycleStartEffect(c) {
        onStopOrDispose {
            publisher.stop()
            receiver.stop()
        }
    }
    val recovery = if (c.dispatch) receiver.recovery else publisher.recovery
    val waiting = recovery.waiting.isNotEmpty()
    RecoveryControls(recovery) {
        if (c.dispatch) receiver.stop("已取消重连") else publisher.stop("已取消重连")
    }
    if (c.dispatch) {
        val devices = ui.devices.filter { it.optString("role") == "FIELD" }
        var device by remember { mutableStateOf("") }
        var expanded by remember { mutableStateOf(false) }
        val selected = recovery.url?.substringAfterLast('/') ?: device.ifEmpty { devices.firstOrNull()?.optString("id") ?: "" }
        Box {
            OutlinedButton({ expanded = true }, enabled = recovery.url == null && devices.isNotEmpty()) {
                Text(if (selected.isEmpty()) "请先连接调度服务并注册现场端" else "选择现场端 · $selected  ▾")
            }
            DropdownMenu(expanded, { expanded = false }) {
                devices.forEach {
                    val id = it.getString("id")
                    DropdownMenuItem(text = { Text("$id · ${it.streamLabel()}") },
                        onClick = { device = id; expanded = false })
                }
            }
        }
        if (recovery.url == null) {
            Button({ device = selected; receiver.play(c.rtsp(selected)) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = selected.isNotEmpty()) {
                Text("播放直播")
            }
        } else if (!waiting) {
            StopMedia("停止播放") { receiver.stop() }
        }
        LiveVideo(receiver)
        receiver.player?.let { player ->
            val stats by produceState("", player) {
                while (receiver.player === player) {
                    value = receiver.stats()
                    delay(1000)
                }
            }
            Text(stats)
        }
        Text(if (receiver.audio) "已选择音轨" else "尚未选择音轨")
        if (selected.isNotEmpty()) Text(c.rtsp(selected), style = MaterialTheme.typography.bodySmall)
        return
    }

    var view by remember { mutableStateOf<TextureView?>(null) }
    val mode by model.quality.collectAsStateWithLifecycle()
    var autoRecover by remember { mutableStateOf(false) }
    var audio by remember { mutableStateOf(false) }
    var permission by remember { mutableStateOf("") }
    var denied by remember { mutableStateOf("") }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (permission == RECORD_AUDIO) audio = granted
        denied = if (granted) "" else permission
    }
    var rationale by remember { mutableStateOf(false) }
    fun request(name: String) {
        permission = name
        if ((context as Activity).shouldShowRequestPermissionRationale(name)) rationale = true
        else launcher.launch(name)
    }
    if (rationale) AlertDialog(onDismissRequest = { rationale = false },
        text = { Text(if (permission == CAMERA) "预览和推流需要相机权限。" else "发送现场声音需要录音权限，也可以只发视频。") },
        confirmButton = { TextButton({ rationale = false; launcher.launch(permission) }) { Text("继续") } },
        dismissButton = { TextButton({ rationale = false }) { Text("取消") } })
    if (denied.isNotEmpty()) {
        Text(if (denied == CAMERA) "未授权相机，无法采集" else "未授权麦克风，可推送纯视频")
        if (!(context as Activity).shouldShowRequestPermissionRationale(denied)) {
            TextButton({
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")))
                denied = ""
            }) { Text("打开应用设置") }
        }
    }
    val folder = remember(c.owner) { Clips.directory(context, c.owner) }
    fun start(send: Boolean, record: Boolean = false) {
        if (context.checkSelfPermission(CAMERA) != PackageManager.PERMISSION_GRANTED) {
            request(CAMERA)
            return
        }
        view?.let { publisher.start(it, mode, if (send) c.rtsp(c.id) else null, (send || record) && audio, if (record) folder else null, autoRecover) }
    }
    val size = publisher.previewSize ?: mode.displaySize(captureRotation(LocalConfiguration.current.orientation))
    Options(Quality.entries.map { it.title }, mode.ordinal, !publisher.active && !waiting) {
        model.selectQuality(Quality.entries[it])
    }
    if (!waiting) Text(publisher.status, color = MaterialTheme.colorScheme.secondary)
    if (publisher.active) StopMedia(when {
        publisher.sending && publisher.recorder.active -> "停止推流与录像"
        publisher.recorder.active -> "结束并保存录像"
        publisher.sending -> "停止推流"
        publisher.status == "正在连接媒体服务" -> "取消连接"
        else -> "停止预览"
    }) { publisher.stop() }
    if (!waiting && !publisher.recorder.active && !publisher.sending && publisher.status != "正在连接媒体服务") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!publisher.active) OutlinedButton({ start(false) }, Modifier.heightIn(min = 48.dp)) { Text("预览") }
            Button({ start(true) }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("开始推流") }
        }
    }
    PreviewVideo(size, publisher.active) { view = it }
    Text("H.264  ${size.width}×${size.height} · ${mode.fps} fps · 目标 ${if (publisher.active) publisher.target else mode.kbps} kbps")
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Switch(audio, {
            if (it && context.checkSelfPermission(RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) request(RECORD_AUDIO)
            else audio = it
        }, enabled = !publisher.active && !waiting)
        Text("  " + if (audio) "麦克风 · AAC ${mode.audio} kbps" else "纯视频")
    }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Switch(autoRecover, { autoRecover = it }, enabled = !publisher.active && !waiting)
        Text("  推流中自动恢复相机（最多 3 次）")
    }
    if (autoRecover && audio) Text("恢复期间麦克风继续传输。")
    Text("仅限可信网络。离开图传页会停止采集。", color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium)
    if (publisher.recorder.active) Text(publisher.recorder.status, color = MaterialTheme.colorScheme.error)
    when {
        publisher.sending && publisher.recorder.active ->
            OutlinedButton({ publisher.streamRecordStop() }) { Text("结束录像，继续推流") }
        publisher.sending -> OutlinedButton({ publisher.record(folder) }) { Text("同步录制至本机") }
        !waiting && !publisher.recorder.active && publisher.status != "正在连接媒体服务" ->
            OutlinedButton({ start(false, true) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("仅录制至本机") }
    }
    Text(c.rtsp(c.id), style = MaterialTheme.typography.bodySmall)
    if (!publisher.active && !waiting) ClipLibrary(c.owner, model::notice)
    var automatic by remember { mutableStateOf(false) }
    LaunchedEffect(publisher.sending, automatic, mode) {
        if (publisher.sending) {
            publisher.automatic(automatic, mode)
            while (automatic && publisher.sending) {
                delay(1000)
                publisher.sampleNetwork()
            }
        }
    }
    if (publisher.sending) {
        Text("SDK 发送 ${publisher.measured} kbps · 普通 IP 网络")
        Text(publisher.stats())
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(automatic, { automatic = it })
            Text("  自动调节 · ${mode.kbps / 2}–${mode.kbps} kbps")
        }
        if (automatic) Text(publisher.adjustment)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (!automatic) TextButton({ publisher.bitrate(if (publisher.target == mode.kbps) mode.kbps / 2 else mode.kbps) }) {
                Text(if (publisher.target == mode.kbps) "码率减半" else "恢复码率")
            }
            if (audio) TextButton(publisher::mute) { Text(if (publisher.muted) "取消静音" else "静音") }
        }
        Text("切换分辨率请先停止 · 当前编码器实例名未知")
    }
}

@Composable
private fun RecoveryControls(recovery: MediaRecovery, cancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(recovery.enabled, { enabled ->
            recovery.enable(enabled)
            if (!enabled && recovery.waiting.isNotEmpty()) cancel()
        })
        Text("  断流自动重连")
    }
    if (recovery.url != null) {
        val elapsed by produceState(recovery.elapsed, recovery) {
            while (true) {
                value = recovery.elapsed
                delay(1000)
            }
        }
        Text("本次会话 $elapsed · 自动重连 ${recovery.retries} 次")
    }
    if (recovery.waiting.isNotEmpty()) {
        Text(recovery.waiting, color = MaterialTheme.colorScheme.secondary)
        StopMedia("取消重连", cancel)
    }
}

@Composable
private fun StopMedia(label: String, stop: () -> Unit) {
    Button(stop, Modifier.fillMaxWidth().heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF80283B), contentColor = Color.White)) {
        Text(label)
    }
}

@Composable
private fun VideoFrame(ratio: Float, placeholder: String?, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(12.dp))
        .background(Color.Black), contentAlignment = Alignment.Center) {
        content()
        if (placeholder != null) {
            Box(Modifier.matchParentSize().background(colors.surfaceContainerHighest).padding(12.dp),
                contentAlignment = Alignment.Center) {
                Text(placeholder, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun PreviewVideo(size: VideoDimensions, active: Boolean, attach: (TextureView?) -> Unit) {
    VideoFrame(size.ratio, if (active) null else "点击「预览」查看现场画面") {
        AndroidView(
            factory = { context -> TextureView(context).also(attach) },
            modifier = Modifier.fillMaxSize(),
            onRelease = { attach(null) }
        )
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun LiveVideo(receiver: Receiver) {
    val ratio = receiver.videoRatio
    val player = receiver.player
    VideoFrame(ratio ?: (16f / 9f), if (ratio == null) receiver.status else null) {
        if (player != null) {
            AndroidView(
                factory = { LayoutInflater.from(it).inflate(R.layout.live_player, null) as PlayerView },
                modifier = Modifier.fillMaxSize(),
                update = { it.player = player },
                onRelease = { it.player = null }
            )
        }
    }
    if (ratio != null) Text(receiver.status, color = MaterialTheme.colorScheme.secondary)
}
