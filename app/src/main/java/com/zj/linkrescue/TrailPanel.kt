package com.zj.linkrescue

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.roundToInt

private val stamp = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
internal fun localStamp(ms: Long) = stamp.format(Instant.ofEpochMilli(ms))

@Composable
fun TrailPanel(model: TerminalModel, owner: String, active: String?) {
    val dao = remember { model.trails }
    val history by remember(owner) { dao.history(owner) }.collectAsStateWithLifecycle(emptyList())
    var selected by remember(owner) { mutableStateOf<String?>(null) }
    var delete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    TextButton({ selected = if (selected == null) history.firstOrNull()?.session else null },
        enabled = history.isNotEmpty()) {
        Text(if (selected == null) "本机轨迹 · ${history.size} 段" else "收起轨迹")
    }
    val session = selected ?: return
    key(session) {
        var menu by remember { mutableStateOf(false) }
        Box {
            OutlinedButton({ menu = true }) { Text("选择记录  ▾") }
            DropdownMenu(menu, { menu = false }) {
                history.forEach { trail ->
                    DropdownMenuItem(text = { Text("${localStamp(trail.started)} · ${trail.count} 点") },
                        onClick = { selected = trail.session; menu = false })
                }
            }
        }
        val points by remember { dao.points(owner, session) }.collectAsStateWithLifecycle(emptyList())
        if (points.isNotEmpty()) TrailPlayer(points)
        if (active != session) TextButton({ delete = true }) { Text("删除此段轨迹") }
        if (delete) AlertDialog(onDismissRequest = { delete = false },
            text = { Text("永久删除所选轨迹？服务器上的求助记录不受影响。") },
            confirmButton = { TextButton({
                delete = false
                scope.launch {
                    try { dao.delete(owner, session); selected = null }
                    catch (_: Exception) { model.notice("删除轨迹失败") }
                }
            }) { Text("删除") } },
            dismissButton = { TextButton({ delete = false }) { Text("取消") } })
    }
}

@Composable
private fun TrailPlayer(points: List<TrailPoint>) {
    var index by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    val limit = points.lastIndex
    val cursor = index.coerceAtMost(limit)
    val point = points[cursor]
    val xy = remember(points) {
        val first = points.first()
        val scale = cos(Math.toRadians(first.latitude))
        points.map { Offset(((it.longitude - first.longitude) * scale).toFloat(),
            (first.latitude - it.latitude).toFloat()) }
    }
    LaunchedEffect(playing, cursor) {
        if (playing) {
            if (cursor == limit) playing = false
            else { delay(500); index++ }
        }
    }
    Text("路线示意 · 第 ${cursor + 1} / ${points.size} 个轨迹点")
    val routeColor = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(170.dp).padding(12.dp)) {
        val minX = xy.minOf { it.x }
        val maxX = xy.maxOf { it.x }
        val minY = xy.minOf { it.y }
        val maxY = xy.maxOf { it.y }
        val factor = minOf(size.width / (maxX - minX).coerceAtLeast(0.00001f),
            size.height / (maxY - minY).coerceAtLeast(0.00001f))
        val mid = Offset((minX + maxX) / 2, (minY + maxY) / 2)
        fun pos(i: Int) = center + (xy[i] - mid) * factor
        for (i in 1..limit) {
            if (points[i].system == points[i-1].system && points[i].at - points[i-1].at <= 30000)
                drawLine(if (i <= cursor) routeColor else Color.Gray, pos(i-1), pos(i), 3.dp.toPx())
        }
        drawCircle(Color.White, 6.dp.toPx(), pos(cursor))
    }
    LocationDetails(point.placeName, point.longitude, point.latitude, point.accuracy,
        point.system, point.source, point.at)
    if (limit > 0) {
        Slider(cursor.toFloat(), { playing = false; index = it.roundToInt() }, valueRange = 0f..limit.toFloat())
        OutlinedButton({
            if (cursor == limit) index = 0
            playing = !playing
        }) { Text(if (playing) "暂停" else "回放 · 每秒 2 点") }
    }
}
