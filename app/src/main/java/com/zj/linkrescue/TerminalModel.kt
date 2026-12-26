package com.zj.linkrescue

import android.content.pm.PackageManager
import android.app.Application
import android.net.*
import android.os.Build
import android.os.SystemClock.elapsedRealtime
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import org.json.JSONObject
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.random.Random

private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
    .pingInterval(15, TimeUnit.SECONDS).build()

data class Terminal(
    val loaded: Boolean = false,
    val config: Config? = null,
    val link: String = "未连接",
    val mediaSummary: String = "",
    val stream: String = "STOPPED",
    val network: String = "未知",
    val retries: Int = 0,
    val latency: Long? = null,
    val count: Int = 0,
    val devices: List<JSONObject> = emptyList(),
    val events: List<JSONObject> = emptyList(),
    val point: JSONObject? = null,
    val track: String? = null,
    val location: String = "未开启",
    val notice: String = "",
    val logs: List<String> = emptyList(),
    val now: Long = System.currentTimeMillis()
)

private fun JSONObject.rows(key: String) = getJSONArray(key).let { a ->
    List(a.length()) { a.getJSONObject(it) }
}

class TerminalModel(private val app: Application) : AndroidViewModel(app) {
    private val queue = RescueDb.get(app).outbox()
    val quality = app.savedQuality().catch { emit(Quality.STANDARD) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Quality.STANDARD)

    fun selectQuality(mode: Quality) = viewModelScope.launch {
        try {
            app.storeQuality(mode)
        } catch (_: java.io.IOException) {
            notice("图传档位保存失败")
        }
    }

    private val player = AlertPlayer(app, viewModelScope)
    private var hasSnapshot = false
    internal val alerts = app.savedAlerts().catch { notice("提醒设置读取失败") }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    internal fun setAlert(kind: AlertKind, sound: Boolean? = null, vibration: Boolean? = null) {
        player.stop()
        viewModelScope.launch {
            try {
                app.storeAlert(kind, sound, vibration)
            } catch (_: java.io.IOException) {
                notice("提醒设置保存失败")
            }
        }
    }

    internal fun previewAlert(kind: AlertKind) {
        alerts.value[kind]?.let(player::play)
    }

    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val state = MutableStateFlow(Terminal())
    val ui = state.asStateFlow()
    private var value: Terminal
        get() = state.value
        set(v) { state.value = v }
    private var socket: WebSocket? = null
    private var active = false
    private var paused = false
    private var retry: Job? = null
    private var timer: Job? = null
    private var currentNetwork: Network? = null
    private var opened = 0L
    private var probe = ""
    private var sent = 0L
    private val attempts = mutableMapOf<String, Long>()
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = changed()
        override fun onLost(network: Network) = changed()
        private fun changed() {
            viewModelScope.launch {
                if (!active) return@launch
                val next = cm.activeNetwork
                if (next != null && next != currentNetwork && currentNetwork != null) disconnect()
                currentNetwork = next
                networkName()
                if (socket == null) connect()
            }
        }
    }

    init {
        viewModelScope.launch {
            try {
                configure(app.savedConfig().first())
            } catch (e: Exception) {
                value = value.copy(loaded = true)
                notice("配置读取失败 · ${e.javaClass.simpleName}")
            }
        }
    }

    private fun log(message: String) {
        val entry = "${LocalTime.now().toString().take(8)}  $message"
        value = value.copy(logs = (listOf(entry) + value.logs).take(200))
    }

    fun clear() { value = value.copy(logs = emptyList()) }
    fun notice(message: String) {
        value = value.copy(notice = message)
        log(message)
    }

    fun save(c: Config) = viewModelScope.launch {
        try {
            c.save(app)
            configure(c)
        } catch (e: Exception) { notice("配置保存失败") }
    }

    private fun configure(c: Config?) {
        disconnect()
        paused = false
        hasSnapshot = false
        value = Terminal(loaded = true, config = c)
        networkName()
        connect()
    }

    suspend fun test(c: Config) = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url("http://${c.address}/health").build()
            val probe = http.newBuilder().followRedirects(false).callTimeout(4, TimeUnit.SECONDS).build()
            probe.newCall(request).execute().use {
                it.isSuccessful && JSONObject(it.peekBody(4096).string()).optBoolean("ok")
            }
        }.getOrDefault(false)
    }

    private fun networkName() {
        val n = cm.getNetworkCapabilities(cm.activeNetwork)
        value = value.copy(network = when {
            n == null -> "无默认网络"
            n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            n.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动网络"
            else -> "其他网络"
        })
    }

    val radio = Radio(app, viewModelScope, control = { kind ->
        val ws = socket
        if (ws == null || value.link != "在线") null else {
            val msg = frame(kind)
            if (ws.send(msg.toString())) msg.getString("messageId") else null
        }
    }, send = { bytes ->
        val ws = socket
        ws != null && ws.queueSize() < 6400 && ws.send(bytes)
    })

    val trails by lazy { TrailStore.open(app).trails() }
    private var visible = false

    fun tracking(session: String?) {
        value = value.copy(track = session, point = null)
        location(if (session == null) "已停止" else "持续定位中")
        updateConnection()
    }

    fun trackPoint(owner: String, id: String, point: JSONObject) {
        if (value.track != id || value.config?.owner != owner || !fresh(point)) return
        location("持续定位中", point)
        val item = TrailPoint(owner, id, point.getLong("locationTime"),
            point.getDouble("latitude"), point.getDouble("longitude"),
            point.getDouble("accuracyMeters"), point.optString("coordinateSystem"),
            point.optString("placeName").ifBlank { null }, point.optString("source").ifBlank { null })
        viewModelScope.launch {
            try { trails.add(item) }
            catch (_: Exception) { notice("轨迹保存失败，请检查本机空间") }
        }
    }

    fun start() {
        visible = true
        updateConnection()
    }

    fun stop() {
        visible = false
        updateConnection()
    }

    private fun updateConnection() {
        if (!visible && value.track == null) return stopConnection()
        if (active) return
        active = true
        currentNetwork = cm.activeNetwork
        cm.registerDefaultNetworkCallback(callback)
        networkName()
        connect()
        timer = viewModelScope.launch {
            while (isActive) {
                delay(1000)
                value = value.copy(now = System.currentTimeMillis())
                drain()
                val socket = socket ?: continue
                val age = elapsedRealtime() - opened
                if (value.link != "在线") {
                    if (age > 16000) failed(socket, "注册超时")
                    continue
                }
                if (age > 30000) value = value.copy(retries = 0)
                if (elapsedRealtime() - sent >= 10000) {
                    if (probe.isNotEmpty()) {
                        failed(socket, "探测超时")
                        continue
                    }
                    sent = elapsedRealtime()
                    val frame = frame("PROBE")
                    probe = frame.getString("messageId")
                    socket.send(frame.toString())
                }
            }
        }
    }

    private fun stopConnection() {
        if (!active) return
        active = false
        player.stop()
        cm.unregisterNetworkCallback(callback)
        timer?.cancel()
        disconnect()
        value = value.copy(location = "已停止")
    }

    override fun onCleared() = stopConnection()

    fun reconnect() = connect()
    fun forgetLocation() { value = value.copy(point = null) }

    fun toggle() {
        paused = !paused
        if (paused) disconnect() else connect()
    }

    private fun disconnect() {
        radio.disconnected()
        retry?.cancel()
        val old = socket
        socket = null
        old?.cancel()
        attempts.clear()
        probe = ""
        sent = 0
        value = value.copy(link = if (paused) "已断开" else "未连接", latency = null)
    }

    private fun failed(ws: WebSocket, reason: String, permanent: Boolean = false) {
        if (socket !== ws) return
        paused = permanent
        disconnect()
        log(reason)
        if (paused) return notice(reason)
        val seconds = (1 shl value.retries.coerceAtMost(5))
        val wait = (seconds * Random.nextLong(800, 1201)).coerceAtMost(30000)
        value = value.copy(link = if (cm.activeNetwork == null) "等待网络" else "等待重连",
            retries = value.retries + 1)
        retry = viewModelScope.launch { delay(wait); connect() }
    }

    private fun connect() {
        val c = value.config ?: return
        if (!active || paused || socket != null) return
        retry?.cancel()
        if (c.host != "127.0.0.1" && Build.VERSION.SDK_INT >= 37 && app.checkSelfPermission(
                LAN) != PackageManager.PERMISSION_GRANTED) {
            value = value.copy(link = "需局域网授权")
            return
        }
        val request = runCatching { Request.Builder().url("ws://${c.address}/ws").build() }
            .getOrNull() ?: return notice("服务器地址无效")
        opened = elapsedRealtime()
        value = value.copy(link = "连接中")
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                viewModelScope.launch {
                    if (socket !== ws) return@launch
                    value = value.copy(link = "注册中")
                    ws.send(frame("REGISTER", JSONObject().put("role", c.role)).toString())
                }
            }
            override fun onMessage(ws: WebSocket, bytes: okio.ByteString) {
                viewModelScope.launch { if (socket === ws) radio.receive(bytes) }
            }
            override fun onMessage(ws: WebSocket, text: String) {
                viewModelScope.launch {
                    if (socket !== ws) return@launch
                    try { receive(JSONObject(text)) }
                    catch (e: Exception) { failed(ws, "同步失败 · ${e.javaClass.simpleName}") }
                }
            }
            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                viewModelScope.launch { failed(ws, "连接失败 · ${t.javaClass.simpleName}") }
            }
            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                viewModelScope.launch {
                    failed(ws, when (code) {
                        4001 -> "设备编号已在其他终端登录"
                        4003 -> "注册失败，请更换设备编号"
                        else -> "连接关闭 $code"
                    }, code in 4001..4003)
                }
            }
        })
    }

    private fun frame(type: String, data: JSONObject = JSONObject(), to: String = "SERVER",
                      reliable: Boolean = false) = JSONObject()
        .put("version", 1).put("type", type).put("messageId", UUID.randomUUID().toString())
        .put("from", value.config!!.id).put("to", to).put("needAck", reliable)
        .put("timestamp", System.currentTimeMillis()).put("payload", data)

    private suspend fun receive(msg: JSONObject) {
        val type = msg.getString("type")
        val ref = msg.optString("refId")
        val data = msg.getJSONObject("payload")
        val owner = value.config!!.owner
        when (type) {
            "PTT_STATE" -> radio.update(data.getString("speaker"), data.getInt("members"), ref, value.config!!.id)
            "PROBE_REPLY" -> if (ref == probe) {
                value = value.copy(latency = elapsedRealtime() - sent)
                probe = ""
            }
            "ACK", "ERROR" -> {
                if (type == "ERROR") {
                    val item = queue.pending(owner).firstOrNull { it.mid == ref }
                    if (item != null && JSONObject(item.body).optString("type") == "SOS") {
                        attempts[ref] = elapsedRealtime() + 30000
                        return notice("求助未被接收，已保留，30 秒后重试")
                    }
                }
                queue.remove(ref, owner)
                if (value.config?.owner != owner) return
                attempts.remove(ref)
                notice(if (type == "ACK") "服务端已接收 · ${ref.take(6)}" else "服务端拒绝 · 请检查事件状态或有效期")
            }
            else -> {
                val events = data.rows("events")
                if (hasSnapshot) {
                    val kinds = changedAlerts(value.config!!, value.events, events, System.currentTimeMillis())
                    if (kinds.isNotEmpty()) {
                        val options = kinds.mapNotNull { alerts.value[it] }
                        player.play(AlertOptions(options.any { it.sound }, options.any { it.vibration }))
                    }
                }
                hasSnapshot = true
                value = value.copy(link = "在线", devices = data.rows("devices"), events = events)
                if (type != "DEVICE_STATUS") log("同步 · $type")
                if (msg.optBoolean("needAck")) socket?.send(frame("ACK")
                    .put("refId", msg.getString("messageId")).toString())
                if (type == "REGISTERED") {
                    radio.registered()
                    publishStatus()
                    value.point?.let { report(it) }
                    drain()
                }
            }
        }
    }

    fun enqueue(type: String, target: String = "SERVER", event: String = UUID.randomUUID().toString(),
                command: String = "", result: String = "", expires: Long = 0) {
        val c = value.config ?: return
        val point = value.point?.takeIf { fresh(it) }
        val data = if (type == "SOS" && point != null) JSONObject(point.toString()) else JSONObject()
        data.put("eventId", event).put("command", command).put("result", result).put("expires", expires)
        if (type == "SOS") data.put("locationAvailable", point != null).put("reason", "MANUAL_SOS")
        val msg = frame(type, data, target, true)
        val id = msg.getString("messageId")
        viewModelScope.launch {
            try {
                queue.add(Pending(id, c.owner, msg.toString(), expires))
                if (value.config != c) return@launch
                notice("$type · 已保存在本地，等待补发 · ${id.take(6)}")
                drain()
            } catch (e: Exception) { notice("$type 本地保存失败，请重试") }
        }
    }

    private suspend fun drain() {
        val owner = value.config?.owner ?: return
        try {
            val records = queue.pending(owner)
            if (!active || value.config?.owner != owner) return
            value = value.copy(count = records.size)
            for (item in records) {
                if (value.config?.owner != owner) return
                if (item.expires > 0 && item.expires <= System.currentTimeMillis()) {
                    queue.remove(item.mid, owner)
                    if (value.config?.owner != owner) return
                    attempts.remove(item.mid)
                    notice("指令过期，已停止补发")
                } else if (value.link == "在线" && elapsedRealtime() >= (attempts[item.mid] ?: 0)) {
                    if (socket?.send(item.body) == true) {
                        attempts[item.mid] = elapsedRealtime() + 5000
                        log("发送 · ${item.mid.take(6)}")
                    }
                }
            }
        } catch (e: Exception) { notice("待发队列读取失败") }
    }

    fun recordMedia(owner: String, summary: String) {
        if (value.config?.owner != owner) return
        value = value.copy(mediaSummary = summary)
        log("图传 · ${summary.lineSequence().first()}")
    }

    fun streamStatus(status: String) {
        value = value.copy(stream = status)
        log("图传 · $status")
        publishStatus()
    }

    private fun publishStatus() {
        if (value.link == "在线" && value.config?.dispatch == false) {
            socket?.send(frame("STREAM_STATUS", JSONObject().put("state", value.stream), "COMMAND").toString())
        }
    }

    private fun fresh(point: JSONObject) = System.currentTimeMillis() - point.optLong("locationTime") in 0..30000
    private fun report(point: JSONObject) {
        if (value.link == "在线" && fresh(point))
            socket?.send(frame("LOCATION_REPORT", point, "COMMAND").toString())
    }
    fun location(status: String, point: JSONObject? = null) {
        if (status != value.location) log("定位 · $status")
        value = value.copy(location = status, point = point ?: value.point)
        point?.let(::report)
    }
}
