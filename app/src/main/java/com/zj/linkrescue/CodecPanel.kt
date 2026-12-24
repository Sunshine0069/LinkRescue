package com.zj.linkrescue

import android.media.MediaCodecList
import android.media.MediaFormat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

fun JSONObject.streamLabel() = when (optString("stream")) {
    "CONNECTING" -> "正在连接"
    "LIVE" -> "现场报告已推流"
    "STOPPED" -> "未推流"
    else -> "状态未知"
}

fun codecs(): List<String> = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
    .filterNot { it.isAlias }.flatMap { info ->
        info.supportedTypes.filter { type ->
            type == MediaFormat.MIMETYPE_VIDEO_AVC || (info.isEncoder && type == MediaFormat.MIMETYPE_AUDIO_AAC)
        }.map { type ->
            val name = "${info.name} · $type · ${if (info.isEncoder) "编码" else "解码"}"
            runCatching {
                val caps = info.getCapabilitiesForType(type)
                buildString {
                    appendLine(name)
                    appendLine("硬件加速 ${info.isHardwareAccelerated} · 纯软件 ${info.isSoftwareOnly} · 厂商 ${info.isVendor}")
                    caps.videoCapabilities?.let { v ->
                        appendLine("宽 ${v.supportedWidths} 高 ${v.supportedHeights} · ${v.supportedFrameRates} fps")
                        appendLine("${v.bitrateRange} bps")
                        Quality.entries.forEach { q ->
                            val ok = v.areSizeAndRateSupported(q.width, q.height, q.fps.toDouble()) &&
                                v.bitrateRange.contains(q.kbps * 1000)
                            append("${q.title} ${if (ok) "✓" else "×"}  ")
                        }
                        appendLine()
                    }
                    caps.audioCapabilities?.let { appendLine("${it.bitrateRange} bps") }
                    append("Profile / Level  ")
                    append(caps.profileLevels.joinToString { "${it.profile}/${it.level}" })
                }
            }.getOrElse { "$name · 无法查询" }
        }
    }

@Composable
fun CodecPanel() {
    var visible by remember { mutableStateOf(false) }
    TextButton({ visible = !visible }) { Text(if (visible) "收起" else "查询 AVC / AAC") }
    if (visible) {
        val results by produceState<List<String>?>(null) {
            value = withContext(Dispatchers.Default) { runCatching { codecs() }.getOrDefault(emptyList()) }
        }
        Text("系统声明的能力 · 横屏尺寸参考，实际结果见图传页")
        if (results == null) LinearProgressIndicator()
        else if (results.isNullOrEmpty()) Text("未获取到编解码能力")
        results?.forEach { HorizontalDivider(); Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
