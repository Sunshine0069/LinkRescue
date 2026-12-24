package com.zj.linkrescue

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.res.painterResource
import com.zj.linkrescue.ui.theme.LinkRescueTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import java.io.IOException
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val amber = Color(0xFFFBBF24)
private val green = Color(0xFF34D399)
private val presets = listOf("上报当前位置", "请确认现场情况", "请返回集合点", "请求现场视频")
private val clock = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
private fun time(ms: Long) = clock.format(Instant.ofEpochMilli(ms))
private typealias NetworkAccess = (String, () -> Unit) -> Unit
private typealias Locate = (() -> Unit) -> Unit

@Composable
private fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
fun Console(model: TerminalModel, ui: Terminal, network: NetworkAccess, locate: Locate, stop: () -> Unit, track: () -> Unit) {
    if (!ui.loaded) return
    val config = ui.config
    val alertSettings by model.alerts.collectAsStateWithLifecycle()
    var settings by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var section by rememberSaveable(config?.owner) { mutableIntStateOf(0) }
    val unhandled = ui.events.count { it.optString("state") == "RECEIVED" }
    val setup = settings || config == null
    BackHandler(settings || page != 0) {
        if (settings) settings = false else page = 0
    }
    val draft = remember(config, setup) { mutableStateOf(config ?: Config()) }
    LinkRescueTheme(dispatch = draft.value.dispatch) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing, bottomBar = {
            if (!setup) TerminalNav(page, if (config?.dispatch == true) unhandled else 0) { page = it }
        }) { padding ->
            key(page, setup, config, if (page == 1) section else 0) {
                Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                    .padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TerminalHeader(config, setup) { settings = !settings }
                    if (setup || config == null) {
                        Setup(draft, model::test, network, reminders = {
                            AlertSettings(alertSettings, model)
                        }) {
                            stop()
                            model.save(it)
                            settings = false
                            page = 0
                        }
                        if (ui.notice.isNotBlank()) Text(ui.notice, color = amber)
                        return@Column
                    }
                    LinkStrip(ui) { page = 3 }
                    if (ui.notice.isNotBlank()) Text(ui.notice, color = amber, fontSize = 14.sp)
                    if (ui.link == "需局域网授权") Button({ network(config.host) { model.reconnect() } }) {
                        Text("允许局域网访问")
                    }
                    if (config.dispatch && unhandled > 0 && !(page == 1 && section == 1)) {
                        FilledTonalButton(onClick = { section = 1; page = 1 },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = Color(0xFF652331), contentColor = Color.White
                            )) { Text("$unhandled 条求助待接警   ·   查看告警") }
                    }
                    when (page) {
                        4 -> Panel("半双工对讲") { RadioPanel(model.radio, ui.link == "在线", config.id) }
                        2 -> Panel("实时图传") { VideoPanel(config, ui, model) }
                        3 -> {
                            Panel("控制链路  /  ${config.address}") {
                                Metrics(listOf("重连次数" to "${ui.retries}", "往返 ms" to (ui.latency?.toString() ?: "—"),
                                    "待发消息" to "${ui.count}"), listOf(Color.White, green, amber))
                                Text("高德定位  /  ${ui.location}")
                                OutlinedButton(model::toggle) { Text(if (ui.link == "已断开") "重新连接" else "断开连接") }
                            }
                            Panel("最近一次图传") {
                                Text(ui.mediaSummary.ifEmpty { "本次会话尚无图传记录" })
                            }
                            Panel("编解码能力") { CodecPanel() }
                            Panel("运行日志  /  ${ui.logs.size}") {
                                LogList(ui.logs, model::clear)
                            }
                        }
                        else -> {
                            if (!config.dispatch && page == 0) {
                                Sos(config.owner, alertSettings[AlertKind.SOS]?.vibration == true) { model.enqueue("SOS", "COMMAND") }
                                LocationPanel(ui, { locate {} }, stop, track) {
                                    TrailPanel(model, config.owner, ui.track)
                                }
                            }
                            val people = ui.devices.filter { it.optString("role") == "FIELD" }
                            val alerts = ui.events.count { it.optString("kind") == "SOS" && it.optString("state") != "CLOSED" }
                            val tasks = ui.events.count { it.optString("state") == "PENDING" && it.optLong("expires") > ui.now }
                            if (config.dispatch) {
                                Panel("调度概览") {
                                    val online = if (ui.link == "在线") people.count { it.optBoolean("online") }.toString() else "—"
                                    Metrics(listOf("在线人员" to online, "活动告警" to "$alerts", "待确认" to "$tasks"),
                                        listOf(green, if (alerts > 0) MaterialTheme.colorScheme.error else Color.White, amber)) {
                                        section = it
                                        page = 1
                                    }
                                    if (ui.link != "在线") Text("离线 · 仅显示最近同步结果", color = amber)
                                }
                            }
                            if (page == 1) {
                                val tabs = if (config.dispatch) listOf("人员", "告警", "指令") else listOf("告警", "指令")
                                Options(tabs, section) { section = it }
                            }
                            val showPeople = page == 1 && config.dispatch && section == 0
                            if (showPeople) {
                                DispatchMap(people)
                                if (people.isEmpty()) Text("暂无现场端注册")
                            }
                            if (showPeople) people.forEach { device ->
                                val id = device.getString("id")
                                key(id) {
                                    Person(device, model, ui)
                                }
                            }
                            if (!showPeople) {
                                val showAlerts = section == (if (config.dispatch) 1 else 0)
                                val rows = dispatchRows(ui.events, ui.now, page == 0, showAlerts)
                                Text(when {
                                    page == 0 -> "当前告警与最近调度"
                                    showAlerts -> "求助与接警记录"
                                    else -> "调度指令与回执"
                                }, style = MaterialTheme.typography.titleLarge)
                                if (rows.isEmpty()) EmptyEvents(ui.link == "在线", ui.count)
                                rows.forEach { row ->
                                    key(row.getString("id")) {
                                        Event(row, config.dispatch, ui.now, model, locate) { page = 2 }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun dispatchRows(events: List<JSONObject>, now: Long, home: Boolean, alerts: Boolean): List<JSONObject> {
    fun priority(row: JSONObject) = when (row.optString("state")) {
        "RECEIVED" -> 0
        "ACCEPTED" -> 1
        "PENDING" -> if (row.optLong("expires") > now) 2 else 3
        else -> 3
    }
    val visible = if (home) {
        (events.filter { priority(it) < 3 } + events.take(3)).distinctBy { it.getString("id") }
    } else events.filter { (it.optString("kind") == "SOS") == alerts }
    return visible.sortedBy(::priority)
}

@Composable
private fun Person(device: JSONObject, model: TerminalModel, ui: Terminal) {
    val id = device.getString("id")
    val state = when {
        ui.link != "在线" -> "状态未知"
        device.optBoolean("online") -> "在线"
        else -> "离线"
    }
    Panel("$id   ·   $state") {
        val count = ui.events.count {
            it.optString("device") == id && it.optString("state") in listOf("RECEIVED", "ACCEPTED")
        }
        if (count > 0) Text("活动告警 $count 条", color = amber)
        Text("图传 · ${if (ui.link == "在线") device.streamLabel() else "状态未知"}")
        Coordinates(device.optJSONObject("location"), ui.now)
        var menu by remember { mutableStateOf(false) }
        Box {
            OutlinedButton({ menu = true }) { Text("下发指令") }
            DropdownMenu(menu, { menu = false }) {
                presets.forEach { item ->
                    DropdownMenuItem(text = { Text(item) }, onClick = {
                        menu = false
                        model.enqueue("COMMAND", id, command = item,
                            expires = System.currentTimeMillis() + 300000)
                    })
                }
            }
        }
    }
}

@Composable
private fun AlertSettings(settings: Map<AlertKind, AlertOptions>, model: TerminalModel) {
    Panel("消息提醒") {
        Text("仅在收到消息时提醒，开关自动保存。铃声和振动受系统设置影响。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ReminderStatus()
        AlertKind.entries.forEach { kind ->
            val options = settings[kind] ?: return@forEach
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(kind.label, fontWeight = FontWeight.Bold)
                    Text(if (kind == AlertKind.SOS) "求助、接警、解除" else "下发、确认、拒绝",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton({ model.previewAlert(kind) }, enabled = options.sound || options.vibration) {
                    Text("试播")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                AlertSwitch(kind, "铃声", options.sound) { model.setAlert(kind, sound = it) }
                AlertSwitch(kind, "振动", options.vibration) { model.setAlert(kind, vibration = it) }
            }
            if (kind == AlertKind.SOS) HorizontalDivider()
        }
    }
}

@Composable
private fun RowScope.AlertSwitch(kind: AlertKind, label: String, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Switch(enabled, change, Modifier.semantics { contentDescription = "${kind.label}$label" })
    }
}

@Composable
private fun Setup(
    draft: MutableState<Config>, test: suspend (Config) -> Boolean, network: NetworkAccess,
    reminders: @Composable () -> Unit = {}, save: (Config) -> Unit
) {
    var c by draft
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var choices by remember(c) { mutableStateOf(emptyList<Config>()) }
    fun edit(next: Config) {
        c = next
        status = ""
    }
    val scope = rememberCoroutineScope()
    Text("选择身份", style = MaterialTheme.typography.titleLarge)
    Options(listOf("现场端", "指挥端"), if (c.dispatch) 1 else 0) { role ->
        if (c.dispatch != (role == 1)) edit(c.copy(dispatch = role == 1, id = if (role == 1) "B01" else "A01"))
    }
    Text(if (c.dispatch) "查看人员位置、接警和下发指令" else "上报位置、发起求助和回传现场视频",
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(c.id, { edit(c.copy(id = it.trim())) }, Modifier.fillMaxWidth(),
        label = { Text("设备编号") }, singleLine = true)
    FilledTonalButton({
        val original = c
        network("255.255.255.255") {
            scope.launch {
                busy = true
                choices = emptyList()
                status = "正在查找局域网服务…"
                try {
                    val candidates = ServerDiscovery.find(original)
                    val reachable = candidates.map { async { if (test(it)) it else null } }
                        .awaitAll().filterNotNull()
                    if (c != original) return@launch
                    when (reachable.size) {
                        0 -> status = "未找到可用服务，请确认已连接同一热点并启动新版 Termux 服务，或手动填写地址"
                        1 -> {
                            c = reachable.single()
                            status = "已找到 ${c.address}，请核对后保存"
                        }
                        else -> {
                            choices = reachable
                            status = "发现多个服务，请选择"
                        }
                    }
                } catch (_: IOException) {
                    status = "发现失败，请检查热点连接"
                } catch (_: SecurityException) {
                    status = "请允许访问局域网后重试"
                } finally {
                    busy = false
                }
            }
        }
    }, Modifier.fillMaxWidth(), enabled = !busy) { Text("自动发现服务器") }
    if (status.isNotEmpty()) Text(status)
    choices.forEach { candidate ->
        OutlinedButton({
            c = candidate
            choices = emptyList()
            status = "已选择 ${candidate.address}，请核对后保存"
        }, Modifier.fillMaxWidth()) { Text("${candidate.address} · RTSP ${candidate.media}") }
    }
    OutlinedTextField(c.host, { edit(c.copy(host = it.trim())) }, Modifier.fillMaxWidth(),
        label = { Text("服务器 IP 或域名") }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(c.port, { edit(c.copy(port = it)) }, Modifier.weight(1f),
            label = { Text("控制端口") }, singleLine = true)
        OutlinedTextField(c.media, { edit(c.copy(media = it)) }, Modifier.weight(1f),
            label = { Text("流媒体端口") }, singleLine = true)
    }
    Text("通信未加密，仅限可信局域网演示。各身份请使用不同编号。", color = amber,
        style = MaterialTheme.typography.bodyMedium)
    if (!c.valid) Text("请检查编号、主机和端口（1–65535）", color = amber)
    OutlinedButton({
        val target = c
        network(c.host) {
            scope.launch {
                busy = true
                try {
                    status = "测试中…"
                    val ok = test(target)
                    if (target == c) status = if (ok) "服务可达" else "服务不可达，请检查地址、网络和权限"
                } finally {
                    busy = false
                }
            }
        }
    }, Modifier.fillMaxWidth(), enabled = c.valid && !busy) { Text("测试连接") }
    reminders()
    Button({ network(c.host) { save(c) } }, Modifier.fillMaxWidth().height(52.dp), enabled = c.valid && !busy) {
        Text("保存并进入终端")
    }
}

@Composable
private fun Coordinates(point: JSONObject?, now: Long) {
    if (point == null) return Text("暂无位置")
    val at = point.optLong("locationTime")
    if (at > 0 && now - at > 30000) Text("最后已知位置", color = amber)
    LocationDetails(point.optString("placeName"), point.optDouble("longitude"), point.optDouble("latitude"),
        point.optDouble("accuracyMeters"), point.optString("coordinateSystem"), point.optString("source"), at)
}

@Composable
private fun Event(row: JSONObject, dispatch: Boolean, now: Long, model: TerminalModel, locate: Locate, video: () -> Unit) {
    val id = row.getString("id")
    val sos = row.getString("kind") == "SOS"
    val command = row.optString("command")
    val state = row.getString("state")
    val expires = row.optLong("expires")
    val status = when (state) {
        "RECEIVED" -> "服务端已接收"
        "ACCEPTED" -> "指挥端已接警"
        "CLOSED" -> "告警已解除"
        "CONFIRMED" -> "现场已确认"
        "DECLINED" -> "现场已拒绝"
        else -> if (now < expires) "等待确认" else "已过期"
    }
    Panel("${row.getString("device")}   /   ${if (sos) "SOS 求助" else command}") {
        Text(status, color = when {
            state == "RECEIVED" -> MaterialTheme.colorScheme.error
            state == "PENDING" || state == "DECLINED" -> amber
            else -> green
        })
        Text("创建时间  ${time(row.getLong("created"))}   ·   ${id.take(8)}", fontSize = 13.sp)
        if (sos) Coordinates(row.optJSONObject("location"), now)
        if (dispatch && sos && state != "CLOSED") {
            val accept = state == "RECEIVED"
            Button({ model.enqueue(if (accept) "SOS_ACCEPT" else "SOS_CLOSE", event = id) }) {
                Text(if (accept) "人工接警" else "解除告警")
            }
        }
        if (!dispatch && state == "PENDING" && now < expires) {
            val confirm = { model.enqueue("COMMAND_RESULT", event = id, result = "CONFIRMED", expires = expires) }
            if (command == presets.last()) Text("同意后进入图传页，由你手动开启摄像头和推流。")
            Row {
                Button({ when (command) {
                    presets.first() -> locate(confirm)
                    presets.last() -> { confirm(); video() }
                    else -> confirm()
                } }) {
                    Text(when (command) {
                        presets.first() -> "定位并回传"
                        presets.last() -> "同意并前往图传"
                        else -> "确认收到"
                    })
                }
                TextButton({ model.enqueue("COMMAND_RESULT", event = id, result = "DECLINED", expires = expires) }) {
                    Text("拒绝")
                }
            }
        }
    }
}

@Composable
private fun Sos(owner: String, vibrate: Boolean = true, send: () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    Box(Modifier.fillMaxWidth().height(84.dp).background(Color(0xFFCA2539), RoundedCornerShape(16.dp))
        .pointerInput(owner, vibrate) {
            detectTapGestures(onPress = {
                val start = android.os.SystemClock.elapsedRealtime()
                try {
                    while (progress < 1f) {
                        if (withTimeoutOrNull(32) { tryAwaitRelease() } != null) break
                        progress = ((android.os.SystemClock.elapsedRealtime() - start) / 2000f).coerceAtMost(1f)
                    }
                    if (progress >= 1f) {
                        send()
                        if (vibrate) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                } finally { progress = 0f }
            })
        }, contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("SOS", fontWeight = FontWeight.Black, color = Color.White, fontSize = 28.sp)
            Column {
                Text(if (progress > 0) "正在确认求助" else "长按 2 秒求助", color = Color.White, fontWeight = FontWeight.Bold)
                Text(if (progress > 0) "松开可取消" else "离线时自动保存", color = Color.White, fontSize = 12.sp)
            }
        }
        if (progress > 0) LinearProgressIndicator({ progress }, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
    }
}

@Composable
private fun LocationPanel(ui: Terminal, locate: () -> Unit, stop: () -> Unit,
                          track: () -> Unit, history: @Composable () -> Unit) {
    Panel("当前位置") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_pin), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(ui.location, style = MaterialTheme.typography.bodyMedium)
        }
        if (ui.point != null) Coordinates(ui.point, ui.now)
        else Text("暂无坐标，仍可发起求助", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (ui.track == null) {
            val running = ui.location != "未开启" && ui.location != "已停止"
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(locate, Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(if (running) "刷新位置" else "开启定位")
                }
                if (running) OutlinedButton(stop, Modifier.heightIn(min = 48.dp)) { Text("停止") }
            }
            OutlinedButton(track, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("持续定位并记录轨迹") }
        } else {
            Text("退到后台后继续记录，在线时上报位置", color = amber)
            Button(stop, Modifier.fillMaxWidth()) { Text("停止记录和定位") }
        }
        history()
    }
}

@Composable
private fun EmptyEvents(online: Boolean, pending: Int = 0) {
    Surface(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_dispatch), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(when {
                pending > 0 -> "本机有 $pending 条待发消息，服务端确认后更新记录"
                online -> "暂无记录，新消息将在这里显示"
                else -> "尚无已同步记录，连接后自动更新"
            },
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun LogList(logs: List<String>, clear: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val visible = remember(logs, query) { logs.filter { it.contains(query.trim(), ignoreCase = true) } }
    OutlinedTextField(query, { query = it }, label = { Text("筛选日志") },
        singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("显示 ${visible.size} 条", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton({ confirm = true }, enabled = logs.isNotEmpty()) { Text("清空全部") }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        text = { Text("清空全部运行日志？求助记录和轨迹将保留。") },
        confirmButton = { TextButton({ clear(); confirm = false }) { Text("清空") } },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
    visible.forEach {
        HorizontalDivider()
        Text(it, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
    }
}

@Preview(widthDp = 360, heightDp = 800, locale = "zh-rCN")
@Composable
private fun TerminalPreview() {
    LinkRescueTheme {
        val ui = Terminal(link = "在线", network = "Wi-Fi")
        Scaffold(bottomBar = { TerminalNav(0, 0) {} }) { inset ->
            Column(Modifier.padding(inset).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TerminalHeader(Config(), false) {}
                LinkStrip(ui) {}
                Sos("preview") {}
                LocationPanel(ui, {}, {}, {}) { TextButton({}, enabled = false) { Text("本机轨迹 · 0 段") } }
                Text("当前告警与最近调度", style = MaterialTheme.typography.titleLarge)
                EmptyEvents(true)
            }
        }
    }
}

@Preview(widthDp = 320, heightDp = 720, locale = "zh-rCN")
@Composable
private fun SetupPreview() {
    LinkRescueTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TerminalHeader(null, true) {}
                Setup(remember { mutableStateOf(Config()) }, { true }, { _, action -> action() }) {}
            }
        }
    }
}

@Preview(widthDp = 320, heightDp = 640, locale = "zh-rCN")
@Composable
private fun DispatchPreview() {
    LinkRescueTheme(dispatch = true) {
        Scaffold(bottomBar = { TerminalNav(1, 12) {} }) { inset ->
            Column(Modifier.padding(inset).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TerminalHeader(Config(id = "CONTROL-EAST-2026-01", dispatch = true), false) {}
                LinkStrip(Terminal(link = "等待重连", network = "移动网络", count = 2)) {}
                Panel("调度概览") {
                    Metrics(listOf("在线人员" to "—", "活动告警" to "12", "待确认" to "3"),
                        listOf(green, MaterialTheme.colorScheme.error, amber)) {}
                    Text("离线 · 仅显示最近同步结果", color = amber)
                }
                Options(listOf("人员", "告警", "指令"), 1) {}
            }
        }
    }
}


