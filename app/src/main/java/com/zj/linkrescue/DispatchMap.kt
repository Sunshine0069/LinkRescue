package com.zj.linkrescue

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.amap.api.maps.*
import com.amap.api.maps.model.*
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable
fun DispatchMap(people: List<JSONObject>) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(false) }
    var consent by remember { mutableStateOf(false) }
    TextButton({ if (enabled) enabled = false else consent = true }) {
        Text(if (enabled) "收起人员地图" else "打开人员地图")
    }
    if (consent) AlertDialog(onDismissRequest = { consent = false },
        title = { Text("高德地图隐私说明") },
        text = {
            Column {
                Text("地图 SDK 会处理设备、网络及地图区域信息并访问高德服务。仅标注已上报的人员位置，不采集指挥端位置。拒绝后仍可查看列表。")
                TextButton({ context.startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://lbs.amap.com/pages/privacy/"))) }) { Text("高德隐私政策") }
            }
        },
        confirmButton = { TextButton({ consent = false; enabled = true }) { Text("同意并加载") } },
        dismissButton = { TextButton({ consent = false }) { Text("仅看列表") } })
    if (!enabled) return
    val view = remember {
        runCatching {
            MapsInitializer.updatePrivacyShow(context, true, true)
            MapsInitializer.updatePrivacyAgree(context, true)
            MapView(context).apply { onCreate(null) }
        }.getOrNull()
    }
    if (view == null) return Text("地图初始化失败，请使用人员列表")
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val markers = remember { mutableMapOf<String, Marker>() }
    val circles = remember { mutableMapOf<String, Circle>() }
    DisposableEffect(view) {
        runCatching { view.map.setOnMapLoadedListener { loaded = true } }.onFailure { error = true }
        onDispose { view.onDestroy() }
    }
    LifecycleResumeEffect(view) {
        view.onResume()
        onPauseOrDispose { view.onPause() }
    }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().height(256.dp))
    LaunchedEffect(view) {
        delay(12000)
        if (!loaded) error = true
    }
    LaunchedEffect(loaded, people) {
        if (!loaded) return@LaunchedEffect
        runCatching {
            val map = view.map
            val accuracy = mutableMapOf<String, Double>()
            val places = mutableMapOf<String, String>()
            val points = people.mapNotNull { person ->
                val p = person.optJSONObject("location") ?: return@mapNotNull null
                if (!p.optString("coordinateSystem").replace("-", "").equals("GCJ02", true)) return@mapNotNull null
                val id = person.getString("id")
                places[id] = p.optString("placeName").ifBlank { "暂未获取地名" }
                val radius = p.optDouble("accuracyMeters")
                if (radius.isFinite() && radius > 0) accuracy[id] = radius
                id to LatLng(p.getDouble("latitude"), p.getDouble("longitude"))
            }.toMap()
            val changed = markers.keys != points.keys
            (markers.keys - points.keys).forEach { markers.remove(it)?.remove() }
            (circles.keys - accuracy.keys).forEach { circles.remove(it)?.remove() }
            points.forEach { (id, point) ->
                val marker = markers.getOrPut(id) { map.addMarker(MarkerOptions().position(point).title(id)) }
                marker.position = point
                marker.snippet = places[id]
                accuracy[id]?.let { meters ->
                    val circle = circles.getOrPut(id) {
                        map.addCircle(CircleOptions().center(point).radius(meters)
                            .strokeWidth(2f).strokeColor(0xFF0284C7.toInt()).fillColor(0x2438BDF8))
                    }
                    circle.center = point
                    circle.radius = meters
                }
            }
            if (changed && points.isNotEmpty()) {
                val update = if (points.values.distinct().size == 1)
                    CameraUpdateFactory.newLatLngZoom(points.values.first(), 15f)
                else CameraUpdateFactory.newLatLngBounds(LatLngBounds.builder().apply {
                    points.values.forEach { include(it) }
                }.build(), 80)
                map.moveCamera(update)
            }
            error = false
        }.onFailure { error = true }
    }
    Text(when {
        error -> "地图不可用，请检查网络与 Key，或使用下方列表"
        !loaded -> "地图加载中…"
        else -> "GCJ-02 · 蓝圈表示定位精度，采集时间见列表"
    })
}
