package com.nas.remotefiles

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * 传输保活：下载/上传进行中时把进程钉在 foreground。
 *
 * 为什么要它：下载任务原来只在 `CoroutineScope(IO)` 里跑，App 一切到后台，
 * ColorOS / MIUI 的 HANS 会在几十秒内冻结整个进程（实测约 48 秒后冻结 33 秒），
 * 传输直接断在半路，只能回前台点「继续」。前台服务把 importance 钉在 foreground，
 * 冻结状态机就卡在 R 进不了 F。
 *
 * 只在「有活动传输」期间存在：DownloadManager 在任务数 0→1 时拉起、1→0 时收掉，
 * 空闲时不留任何通知和常驻进程。
 */
class TransferKeepAliveService : Service() {

    companion object {
        private const val TAG = "RfsTransfer"
        private const val CHANNEL_ID = "rfs_transfer_keepalive"
        private const val NOTIFICATION_ID = 20261111
        const val ACTION_STOP = "com.nas.remotefiles.TRANSFER_KEEPALIVE_STOP"

        fun start(context: Context) {
            val intent = Intent(context, TransferKeepAliveService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, TransferKeepAliveService::class.java)) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundCompat()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // 用户点「停止全部」：把所有进行中的任务取消，然后收服务
            runCatching {
                DownloadManager.tasks.value
                    .filter { it.state == DownloadState.RUNNING }
                    .forEach { DownloadManager.cancel(this, it.id) }
            }
            stopSelf()
            return START_NOT_STICKY
        }
        // 被系统重建但已经没有活动传输：立即退出，避免空转常驻
        if (DownloadManager.activeCount() <= 0) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun buildNotification(): Notification {
        ensureChannel()
        val stopPi = PendingIntent.getService(
            this,
            1,
            Intent(this, TransferKeepAliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_play)
            .setContentTitle("正在传输文件")
            .setContentText("切到后台会继续传输")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "停止全部", stopPi)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(CHANNEL_ID, "文件传输", NotificationManager.IMPORTANCE_LOW).apply {
            description = "下载 / 上传进行中时保持应用在后台传输"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(ch)
    }
}
