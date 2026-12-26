package com.zj.linkrescue

import android.content.pm.PackageManager
import android.Manifest.permission.*
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.amap.api.location.AMapLocationClient
import com.amap.api.location.AMapLocationClientOption
import org.json.JSONObject
import java.util.UUID

// The visible activity and the user-started service share one control connection.
class RescueApp : Application(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    val terminal by lazy {
        ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory(this))[TerminalModel::class.java]
    }
}

class LocationSource(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var client: AMapLocationClient? = null

    fun start(result: (JSONObject?, Int?) -> Unit) {
        close()
        AMapLocationClient.updatePrivacyShow(context, true, true)
        AMapLocationClient.updatePrivacyAgree(context, true)
        val active = AMapLocationClient(context)
        client = active
        active.setLocationOption(AMapLocationClientOption().setInterval(5000)
            .setLocationCacheEnable(false).setNeedAddress(true))
        active.setLocationListener { fix ->
            main.post {
                if (client !== active) return@post
                if (fix == null || fix.errorCode != 0 || !fix.accuracy.isFinite() ||
                    fix.latitude !in -90.0..90.0 || fix.longitude !in -180.0..180.0) {
                    result(null, fix?.errorCode)
                } else {
                    val address = fix.address?.takeIf { it.isNotBlank() }
                        ?: listOfNotNull(fix.province, fix.city, fix.district, fix.street, fix.streetNum)
                            .filter { it.isNotBlank() }.distinct().joinToString("")
                    val landmark = fix.aoiName?.takeIf { it.isNotBlank() } ?: fix.poiName.orEmpty()
                    val point = JSONObject().put("latitude", fix.latitude).put("longitude", fix.longitude)
                        .put("accuracyMeters", fix.accuracy).put("locationTime", fix.time)
                        .put("coordinateSystem", fix.coordType).put("source", "高德 ${fix.locationType}")
                    val place = placeLabel(address, landmark)
                    if (place.isNotEmpty()) point.put("placeName", place)
                    result(point, null)
                }
            }
        }
        active.startLocation()
    }

    fun close() {
        val old = client
        client = null
        runCatching { old?.stopLocation() }
        runCatching { old?.onDestroy() }
    }
}

class TrackingService : Service() {
    private val model get() = (application as RescueApp).terminal
    private val source by lazy { LocationSource(applicationContext) }
    private var session: String? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            stopSelf()
            return START_NOT_STICKY
        }
        if (session != null) return START_NOT_STICKY
        val config = model.ui.value.config
        if (config == null || config.dispatch || intent?.getStringExtra("owner") != config.owner ||
            (checkSelfPermission(ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED && checkSelfPermission(ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val channel = "tracking"
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(channel, "轨迹记录", NotificationManager.IMPORTANCE_LOW))
            val stop = PendingIntent.getService(this, 0, Intent(this, TrackingService::class.java)
                .setAction("STOP"), PendingIntent.FLAG_IMMUTABLE)
            val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, channel)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("LinkRescue · 持续定位中")
                .setContentText("正在本机记录轨迹，在线时上报位置")
                .setContentIntent(open).setOngoing(true)
                .addAction(Notification.Action.Builder(null, "停止记录", stop).build()).build()
            startForeground(51, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            val id = UUID.randomUUID().toString()
            session = id
            model.tracking(id)
            source.start { point, error ->
                if (model.ui.value.config?.owner != config.owner || model.ui.value.track != id) {
                    stopSelf()
                } else if (point == null) {
                    model.location("持续定位失败 · $error")
                } else {
                    model.trackPoint(config.owner, id, point)
                }
            }
        } catch (e: Exception) {
            model.notice("无法启动持续定位 · ${e.javaClass.simpleName}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        source.close()
        if (session != null && model.ui.value.track == session) model.tracking(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
