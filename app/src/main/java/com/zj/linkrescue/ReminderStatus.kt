package com.zj.linkrescue

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.zj.linkrescue.ui.theme.Amber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun soundRestrictions(context: Context): String {
    val audio = context.getSystemService(AudioManager::class.java)
    val notifications = context.getSystemService(NotificationManager::class.java)
    val restrictions = buildList {
        if (notifications.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) {
            add("勿扰模式可能限制铃声和振动")
        }
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL ||
            audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION) == 0) {
            add("系统通知已静音")
        }
        if (RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_NOTIFICATION) == null) {
            add("未设置系统通知音")
        }
    }
    return restrictions.joinToString("。")
}

@Composable
internal fun ReminderStatus() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var warning by remember { mutableStateOf("") }
    LifecycleResumeEffect(context) {
        val job = scope.launch {
            warning = withContext(Dispatchers.IO) {
                runCatching { soundRestrictions(context) }.getOrDefault("请检查系统声音和勿扰设置")
            }
        }
        onPauseOrDispose { job.cancel() }
    }
    if (warning.isNotEmpty()) {
        Column {
            Text(warning, color = Amber, style = MaterialTheme.typography.bodyMedium)
            TextButton({
                runCatching { context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)) }
                    .onFailure { warning = "请在手机设置中打开声音与振动" }
            }) { Text("打开系统声音设置") }
        }
    }
}
