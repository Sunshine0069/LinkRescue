package com.zj.linkrescue

import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import kotlinx.coroutines.*
import org.json.JSONObject

internal enum class AlertKind(val label: String) {
    SOS("SOS 告警"), COMMAND("调度指令")
}

internal data class AlertOptions(val sound: Boolean = true, val vibration: Boolean = true)

// Messages are snapshots. Only transitions addressed to this terminal warrant feedback.
internal fun incomingAlert(
    config: Config, kind: String, state: String, previous: String?,
    device: String, operator: String, expires: Long, now: Long
): AlertKind? {
    if (previous == state) return null
    return when (kind) {
        "SOS" -> when {
            config.dispatch && state == "RECEIVED" -> AlertKind.SOS
            !config.dispatch && device == config.id && state in listOf("ACCEPTED", "CLOSED") -> AlertKind.SOS
            else -> null
        }
        "COMMAND" -> when {
            !config.dispatch && device == config.id && state == "PENDING" && expires > now -> AlertKind.COMMAND
            config.dispatch && operator == config.id && state in listOf("CONFIRMED", "DECLINED") -> AlertKind.COMMAND
            else -> null
        }
        else -> null
    }
}

internal fun changedAlerts(
    config: Config, previous: List<JSONObject>, events: List<JSONObject>, now: Long
): Set<AlertKind> {
    val states = previous.associate { it.optString("id") to it.optString("state") }
    return events.mapNotNullTo(mutableSetOf()) { row ->
        incomingAlert(config, row.optString("kind"), row.optString("state"),
            states[row.optString("id")], row.optString("device"), row.optString("operator"),
            row.optLong("expires"), now)
    }
}

internal class AlertPlayer(private val context: Context, private val scope: CoroutineScope) {
    private var playback: Job? = null

    fun stop() {
        playback?.cancel()
    }

    fun play(options: AlertOptions) {
        if (!options.sound && !options.vibration) return
        val last = playback
        playback = scope.launch(Dispatchers.IO) {
            last?.cancelAndJoin()
            val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            val tone = if (options.sound) runCatching {
                if (RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_NOTIFICATION) == null) {
                    return@runCatching null
                }
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                RingtoneManager.getRingtone(context, uri)?.apply {
                    audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .setHapticChannelsMuted(true).build()
                    isLooping = false
                }
            }.getOrNull() else null
            ensureActive()
            try {
                if (options.vibration) runCatching {
                    vibrator?.vibrate(
                        VibrationEffect.createWaveform(longArrayOf(0, 180, 120, 220), -1),
                        VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION)
                    )
                }
                runCatching { tone?.play() }
                delay(2500)
            } finally {
                runCatching { tone?.stop() }
                if (options.vibration) runCatching { vibrator?.cancel() }
            }
        }
    }
}
