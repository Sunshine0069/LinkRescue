package com.zj.linkrescue

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zj.linkrescue.ui.theme.*

private val destinations = listOf(
    "终端" to R.drawable.ic_terminal, "调度" to R.drawable.ic_dispatch,
    "图传" to R.drawable.ic_camera, "诊断" to R.drawable.ic_pulse, "对讲" to R.drawable.ic_mic
)

@Composable
internal fun TerminalNav(page: Int, alerts: Int, go: (Int) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
        destinations.forEachIndexed { index, (label, icon) ->
            NavigationBarItem(page == index, { go(index) },
                icon = {
                    BadgedBox(badge = {
                        if (index == 1 && alerts > 0) Badge { Text(if (alerts > 99) "99+" else "$alerts") }
                    }) { Icon(painterResource(icon), null, Modifier.size(23.dp)) }
                }, label = { Text(label, maxLines = 1) },
                colors = NavigationBarItemDefaults.colors(selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary, indicatorColor = MaterialTheme.colorScheme.primaryContainer))
        }
    }
}

@Composable
internal fun TerminalHeader(config: Config?, setup: Boolean, settings: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(R.drawable.ic_signal), null,
            Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(15.dp)).padding(5.dp),
            tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text("LINKRESCUE   ·   演示", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp,
                letterSpacing = 1.6.sp, fontWeight = FontWeight.Bold)
            Text(if (setup || config == null) "终端配置" else
                "${if (config.dispatch) "指挥端" else "现场端"}  ${config.id}",
                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (config != null) {
            if (setup) TextButton(settings) { Text("返回") }
            else FilledTonalIconButton(settings, Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_tune), "设置")
            }
        }
    }
}

@Composable
internal fun LinkStrip(ui: Terminal, inspect: () -> Unit) {
    val tint = if (ui.link == "在线") Mint else Amber
    Surface(onClick = inspect, shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.size(8.dp).background(tint, CircleShape))
            Text(ui.link, color = tint, style = MaterialTheme.typography.labelLarge)
            Text(ui.network, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("待发 ${ui.count}", color = if (ui.count > 0) Amber else Color.White,
                style = MaterialTheme.typography.labelLarge)
            Icon(painterResource(R.drawable.ic_pulse), "查看诊断", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun Metrics(items: List<Pair<String, String>>, colors: List<Color>, select: ((Int) -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, (label, value) ->
            Column(Modifier.weight(1f).background(MaterialTheme.colorScheme.background, RoundedCornerShape(12.dp))
                .then(if (select == null) Modifier else Modifier.clickable { select(i) })
                .padding(vertical = 12.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(value, color = colors[i], fontSize = 23.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace)
                Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
        }
    }
}

@Composable
internal fun Options(labels: List<String>, selected: Int, enabled: Boolean = true, choose: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background, RoundedCornerShape(14.dp)).padding(4.dp)) {
        labels.forEachIndexed { index, label ->
            val active = selected == index
            Surface(selected = active, onClick = { choose(index) }, enabled = enabled,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(11.dp),
                color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background,
                contentColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) {
                Box(contentAlignment = Alignment.Center) { Text(label, style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}
