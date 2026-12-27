package com.trackferry.tv

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaSessionService

/** 仅在界面可见时启动。绑定现有播放服务，后台没有播放时也保留同一份线路探测和存歌调度。 */
class CarKeepService : Service() {
    companion object {
        private const val CHANNEL = "car_keep"
        private const val NOTICE = 741
        private var instance: CarKeepService? = null
        private var requested = false
        private var working = false
        @Volatile internal var timedOut = false
            private set

        internal fun opened() {
            timedOut = false
            CarKeeper.wake()
        }

        /** 主线程，由车机调度器在状态变化时调用。 */
        internal fun update(context: Context, pending: Boolean, active: Boolean) {
            working = active
            if (!pending || !CarMode.on.value || timedOut) {
                requested = false
                instance?.finish()
                return
            }
            instance?.let { it.locks(active); return }
            if (requested || !NasPlayback.visible) return
            requested = true
            try {
                ContextCompat.startForegroundService(context, Intent(context, CarKeepService::class.java))
            } catch (_: IllegalStateException) {
                // 界面刚退到后台，等下一次打开。
                requested = false
            }
        }
    }

    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var bound = false
    private val playback = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {}
        override fun onServiceDisconnected(name: ComponentName?) { finish() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "车机存歌", NotificationManager.IMPORTANCE_LOW))
        }
        val notice = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(applicationInfo.loadLabel(packageManager))
            .setContentText("正在存歌到车机")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true).setOnlyAlertOnce(true).build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        try {
            ServiceCompat.startForeground(this, NOTICE, notice, type)
        } catch (_: IllegalStateException) {
            requested = false
            timedOut = true
            stopSelf()
            return START_NOT_STICKY
        }
        // 即使启动请求送达前用户已经暂停，也必须先兑现前台服务启动约定。
        if (!requested || !CarMode.on.value || timedOut) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        instance = this
        if (!bound) bound = bindService(Intent(this, PlaybackService::class.java)
            .setAction(MediaSessionService.SERVICE_INTERFACE), playback, BIND_AUTO_CREATE)
        locks(working)
        CarKeeper.grant(true)
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun locks(active: Boolean) {
        if (!active) {
            wifi?.let { if (it.isHeld) it.release() }
            cpu?.let { if (it.isHeld) it.release() }
            wifi = null
            cpu = null
            return
        }
        if (cpu?.isHeld != true) cpu = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TrackFerry:CarKeep").apply { acquire(6 * 60 * 60_000L) }
        if (wifi == null) wifi = applicationContext.getSystemService(WifiManager::class.java)
            ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "TrackFerry:CarKeep")?.apply { acquire() }
    }

    private fun finish() {
        if (instance === this) {
            instance = null
            requested = false
            CarKeeper.grant(false)
        }
        locks(false)
        if (bound) { unbindService(playback); bound = false }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // 每首完成时已落库，在写的任务仍是待存。撤许可会关闭写入并提交最后一片。
        timedOut = true
        finish()
    }

    override fun onDestroy() {
        if (instance === this) finish()
        super.onDestroy()
    }
}
