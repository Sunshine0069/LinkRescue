package com.zj.linkrescue

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amap.api.location.AMapLocation
import java.util.Locale

internal fun placeLabel(address: String, landmark: String): String {
    val name = landmark.trim()
    val street = address.trim()
    return when {
        name.isEmpty() || street.contains(name) -> street
        street.isEmpty() -> "附近地标 · $name"
        else -> "$street（附近地标：$name）"
    }
}

internal fun sourceLabel(source: String?): String {
    if (source.isNullOrBlank()) return "未知"
    if (!source.startsWith("高德 ")) return source
    val type = when (source.substringAfter(' ').toIntOrNull()) {
        AMapLocation.LOCATION_TYPE_GPS -> "卫星定位"
        AMapLocation.LOCATION_TYPE_WIFI -> "Wi-Fi"
        AMapLocation.LOCATION_TYPE_CELL -> "基站"
        AMapLocation.LOCATION_TYPE_NETWORK -> "网络定位"
        AMapLocation.LOCATION_TYPE_OFFLINE -> "离线定位"
        AMapLocation.LOCATION_TYPE_COARSE_LOCATION -> "粗略定位"
        AMapLocation.LOCATION_TYPE_SAME_REQ -> "复用定位"
        AMapLocation.LOCATION_TYPE_FAST -> "快速定位"
        AMapLocation.LOCATION_TYPE_FIX_CACHE, AMapLocation.LOCATION_TYPE_LAST_LOCATION_CACHE -> "缓存定位"
        AMapLocation.LOCATION_TYPE_AMAP -> "高德定位"
        else -> return source
    }
    return "高德 · $type"
}

internal fun degrees(value: Double, limit: Double): String =
    if (value in -limit..limit) String.format(Locale.ROOT, "%.6f°", value) else "未知"

@Composable
internal fun LocationDetails(
    place: String?, longitude: Double, latitude: Double, accuracy: Double,
    system: String, source: String?, at: Long
) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.background, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("地点", color = colors.primary, style = MaterialTheme.typography.labelLarge)
            Text(place?.takeIf { it.isNotBlank() } ?: "暂未获取地名",
                fontWeight = FontWeight.SemiBold, color = if (place.isNullOrBlank()) colors.onSurfaceVariant else colors.onSurface)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CoordinateValue("经度", degrees(longitude, 180.0))
                CoordinateValue("纬度", degrees(latitude, 90.0))
            }
            val precision = if (accuracy.isFinite() && accuracy >= 0)
                String.format(Locale.ROOT, "±%.1f 米", accuracy) else "未知"
            val reference = when (system.uppercase().replace("-", "")) {
                "GCJ02" -> "GCJ-02"
                "WGS84" -> "WGS-84"
                else -> system.ifBlank { "未知" }
            }
            Text("定位精度  $precision    坐标系  $reference", style = MaterialTheme.typography.bodyMedium)
            Text("定位来源  ${sourceLabel(source)}", style = MaterialTheme.typography.bodyMedium)
            Text("采集时间  ${if (at > 0) localStamp(at) else "未知"}",
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun RowScope.CoordinateValue(label: String, value: String) {
    Column(Modifier.weight(1f)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
    }
}
