package com.zj.linkrescue

import android.content.pm.PackageManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.Locale

internal fun retrySeconds(failures: Int) = (1 shl failures.coerceIn(0, 4)).coerceAtMost(15)

internal fun durationLabel(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

internal fun canReachLan(context: Context, url: String) =
    Build.VERSION.SDK_INT < 37 || url.startsWith("rtsp://127.0.0.1:") || context.checkSelfPermission(LAN) == PackageManager.PERMISSION_GRANTED

// Main-thread owner. The only background operation is a bounded TCP probe of the selected server.
internal class MediaRecovery {
    var enabled by mutableStateOf(true)
        private set
    var waiting by mutableStateOf("")
        private set
    var retries by mutableIntStateOf(0)
        private set
    private var failures = 0
    private var job: Job? = null
    var url by mutableStateOf<String?>(null)
        private set
    private var permitted: () -> Boolean = { false }
    private var reopen: () -> Unit = {}
    private var started by mutableLongStateOf(0L)
    private var healthySince = 0L
    val elapsed get() = durationLabel(SystemClock.elapsedRealtime() - started)

    fun begin(address: String, allowed: () -> Boolean, open: () -> Unit) {
        cancel()
        url = address
        permitted = allowed
        reopen = open
        retries = 0
        failures = 0
        healthySince = 0
        started = SystemClock.elapsedRealtime()
    }

    fun connected() {
        healthySince = SystemClock.elapsedRealtime()
    }

    fun enable(value: Boolean) {
        enabled = value
    }

    fun cancel() {
        url = null
        permitted = { false }
        reopen = {}
        job?.cancel()
        job = null
        waiting = ""
    }

    fun schedule(reason: String, denied: () -> Unit) {
        val address = url ?: return
        if (job != null) return
        if (healthySince != 0L && SystemClock.elapsedRealtime() - healthySince >= 15000) failures = 0
        healthySince = 0
        val seconds = retrySeconds(failures++)

        job = CoroutineScope(Dispatchers.Main.immediate).launch {
            for (remaining in seconds downTo 1) {
                waiting = "$reason · ${remaining} 秒后重试"
                delay(1000)
            }
            // A hotspot without internet may have no Android default network.
            // Do not restart the encoder or player until the local RTSP port is reachable.
            while (enabled && permitted() && !reachable(address)) {
                waiting = "$reason · 等待媒体服务恢复"
                delay(1000)
            }
            ensureActive()
            job = null
            waiting = ""
            if (!enabled || !permitted()) {
                denied()
                return@launch
            }
            retries++
            reopen()
        }
    }

    private suspend fun reachable(url: String) = withContext(Dispatchers.IO) {
        runCatching {
            val uri = URI(url)
            Socket().use { it.connect(InetSocketAddress(uri.host, uri.port), 1200) }
        }.isSuccess
    }
}
