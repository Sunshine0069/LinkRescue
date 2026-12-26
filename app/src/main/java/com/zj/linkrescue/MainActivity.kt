package com.zj.linkrescue

import android.content.pm.PackageManager
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle

const val LAN = "android.permission.ACCESS_LOCAL_NETWORK"

class MainActivity : ComponentActivity() {
    private val model get() = (application as RescueApp).terminal
    private val source by lazy { LocationSource(applicationContext) }
    private var continuous = false
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!it) model.notice("通知未授权，请在终端页停止持续定位")
        beginTracking()
    }
    private var afterLan: (() -> Unit)? = null
    private var afterLocation: (() -> Unit)? = null

    private val networkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.reconnect()
        if (!it) denied(LAN, "局域网权限未授权，可离线保存求助")
        afterLan?.invoke()
        afterLan = null
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasLocation()) startSelected() else {
            afterLocation = null
            model.location("未授权定位")
            denied(ACCESS_COARSE_LOCATION, "未授权定位，仍可求助")
        }
    }

    private fun denied(permission: String, message: String) {
        model.notice(message)
        if (!shouldShowRequestPermissionRationale(permission)) {
            AlertDialog.Builder(this).setMessage(message).setNegativeButton("取消", null)
                .setPositiveButton("应用设置") { _, _ ->
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }.show()
        }
    }

    private fun network(host: String, action: () -> Unit) {
        if (Build.VERSION.SDK_INT < 37 || checkSelfPermission(LAN) == PackageManager.PERMISSION_GRANTED || host == "127.0.0.1") {
            action()
            return
        }
        val request = {
            afterLan = action
            networkPermission.launch(LAN)
        }
        if (shouldShowRequestPermissionRationale(LAN)) {
            AlertDialog.Builder(this).setMessage("连接局域网调度服务需要访问本地网络。")
                .setPositiveButton("继续") { _, _ -> request() }.setNegativeButton("取消", null).show()
        } else request()
    }

    private fun hasLocation() = checkSelfPermission(ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun consent(done: () -> Unit, background: Boolean = false) {
        if (model.ui.value.track != null) {
            val point = model.ui.value.point
            if (point != null && System.currentTimeMillis() - point.optLong("locationTime") in 0..30000) {
                model.location("持续定位中", point)
                done()
            } else model.notice("等待新位置后再确认")
            return
        }
        val rationale = shouldShowRequestPermissionRationale(ACCESS_COARSE_LOCATION) ||
            shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION)
        AlertDialog.Builder(this).setTitle(if (background) "开启持续定位及轨迹记录" else "开启前台定位与上报")
            .setMessage((if (rationale) "需要位置权限，可选择近似位置。\n" else "") +
                (if (background) "离开应用或锁屏后仍将定位和上报，轨迹保存在本机直至删除。可通过通知或终端页停止。允许通知可显示停止按钮。\n" else "仅前台定位。") +
                "高德 SDK 将处理位置、设备、网络、Wi-Fi 和基站信息。高德将根据坐标查询地名。每 5 秒向调度服务器明文上报坐标和可用地名，求助记录可保存这些信息。仅限可信网络演示。")
            .setNeutralButton("隐私政策") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://lbs.amap.com/pages/privacy/")))
            }
            .setNegativeButton("取消", null)
            .setPositiveButton("同意并开启") { _, _ ->
                continuous = background
                afterLocation = done
                if (hasLocation()) startSelected()
                else permissions.launch(arrayOf(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION))
            }.show()
    }

    private fun startSelected() {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
            model.ui.value.config?.dispatch != false || !hasLocation()) return
        if (continuous) {
            val permission = android.Manifest.permission.POST_NOTIFICATIONS
            if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) beginTracking()
            else if (shouldShowRequestPermissionRationale(permission)) {
                AlertDialog.Builder(this).setMessage("允许通知可从通知栏停止记录。")
                    .setPositiveButton("允许通知") { _, _ -> notifications.launch(permission) }
                    .setNegativeButton("仅在终端页停止") { _, _ -> beginTracking() }.show()
            } else notifications.launch(permission)
            return
        }
        try {
            model.location("正在定位")
            source.start { point, error ->
                if (point == null) model.location("定位失败 · $error，请检查网络和系统定位")
                else {
                    model.location("前台定位中", point)
                    if (System.currentTimeMillis() - point.optLong("locationTime") in 0..30000) {
                        afterLocation?.invoke()
                        afterLocation = null
                    }
                }
            }
        } catch (e: Exception) {
            source.close()
            model.location("启动失败 · ${e.javaClass.simpleName}")
        }
    }

    private fun beginTracking() {
        val config = model.ui.value.config ?: return
        if (!continuous || config.dispatch || !hasLocation() ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        continuous = false
        source.close()
        afterLocation = null
        try {
            startForegroundService(Intent(this, TrackingService::class.java).putExtra("owner", config.owner))
        } catch (e: Exception) { model.notice("启动持续定位失败 · ${e.javaClass.simpleName}") }
    }

    private fun endLocation() {
        continuous = false
        afterLocation = null
        source.close()
        stopService(Intent(this, TrackingService::class.java))
        model.tracking(null)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent {
            Console(model, model.ui.collectAsStateWithLifecycle().value, ::network,
                { consent(it) }, ::endLocation, { consent({}, true) })
        }
    }

    override fun onStart() {
        super.onStart()
        model.start()
    }

    override fun onStop() {
        source.close()
        afterLocation = null
        if (model.ui.value.track == null) model.forgetLocation()
        model.stop()
        super.onStop()
    }
}
