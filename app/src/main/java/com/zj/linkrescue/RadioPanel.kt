package com.zj.linkrescue

import android.content.pm.PackageManager
import android.Manifest.permission.RECORD_AUDIO
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun RadioPanel(radio: Radio, online: Boolean, id: String) {
    val activity = LocalContext.current as Activity
    val state by radio.ui.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var rationale by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        settings = !it && !activity.shouldShowRequestPermissionRationale(RECORD_AUDIO)
    }
    LifecycleResumeEffect(radio) {
        allowed = activity.checkSelfPermission(RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        radio.join()
        onPauseOrDispose { radio.leave() }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("公共频道", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        Text("${state.members} 人接入", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text("频道内所有人可收听，单次发言最多 30 秒。明文传输，仅限可信网络。",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val ready = online && state.members > 0
    val label = when {
        !online -> "等待控制服务连接"
        !ready -> "正在加入频道"
        state.talking -> "正在发言 · 剩余 ${state.remaining} 秒"
        state.requesting -> "正在申请话权"
        state.speaker == id -> "正在释放话权"
        state.speaker.isNotEmpty() -> "${state.speaker} 正在发言"
        else -> "频道空闲"
    }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background, RoundedCornerShape(12.dp))
        .padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val color = if (ready) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_mic), null, tint = color)
        Text(label, color = color, style = MaterialTheme.typography.titleMedium)
    }
    if (state.talking) LinearProgressIndicator(progress = { state.remaining / 30f }, modifier = Modifier.fillMaxWidth())
    if (state.played > 0) Text("最近收听 · 已写入 ${state.played} 个语音包")
    if (state.message.isNotEmpty()) Text(state.message, color = MaterialTheme.colorScheme.error)
    if (!allowed) {
        Text("当前仅收听。授权麦克风后，按住按钮才会发言。")
        Button({
            when {
                settings -> activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${activity.packageName}")))
                activity.shouldShowRequestPermissionRationale(RECORD_AUDIO) -> rationale = true
                else -> permission.launch(RECORD_AUDIO)
            }
        }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (settings) "打开应用设置" else "允许使用麦克风") }
    } else if (ready) {
        val colors = MaterialTheme.colorScheme
        val busy = state.speaker.isNotEmpty() && !state.talking
        Box(Modifier.fillMaxWidth().height(116.dp)
            .background(when {
                busy -> colors.surfaceVariant
                state.talking -> colors.secondary
                else -> colors.primary
            }, RoundedCornerShape(20.dp))
            .pointerInput(radio) {
                detectTapGestures(onPress = {
                    radio.press()
                    try { tryAwaitRelease() } finally { radio.release() }
                })
            }, contentAlignment = Alignment.Center) {
            Text(when {
                state.talking -> "松开结束"
                busy -> "频道占用"
                else -> "按住说话"
            }, color = if (busy) colors.onSurfaceVariant else colors.onPrimary,
                style = MaterialTheme.typography.titleLarge)
        }
    }
    if (rationale) AlertDialog(onDismissRequest = { rationale = false },
        text = { Text("对讲发言需要录音权限，拒绝后仍可收听。") },
        confirmButton = { TextButton({ rationale = false; permission.launch(RECORD_AUDIO) }) { Text("继续") } },
        dismissButton = { TextButton({ rationale = false }) { Text("取消") } })
}
