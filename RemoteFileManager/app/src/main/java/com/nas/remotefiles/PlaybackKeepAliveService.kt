package com.nas.remotefiles

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.session.MediaSession
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

import java.util.concurrent.atomic.AtomicInteger

/**
 * 播放保活：前台服务把本进程的 importance 钉在 foreground，ColorOS / MIUI 的 HANS / Freezer
 * 才不会在播放器前台、本 App 退到后台时把供数进程整个冻结。
 *
 * 通知本身刻意压到最低存在感：静默、不显示角标、状态栏不占位（IMPORTANCE_MIN 会折叠进
 * “静默通知”分组）、没有按钮；播放结束（fd 关闭 + 60 秒无读取）后服务立即收掉。
 */
class PlaybackKeepAliveService : Service() {

    companion object {
        private const val TAG = "RfsKeepAlive"
        private const val CHANNEL_ID = "rfs_playback_keepalive"
        private const val NOTIFICATION_ID = 20261110

        /** 无 fd 且这么久没读取就收服务（60 秒，播放停了下滑一次基本就该走） */
        private const val IDLE_TIMEOUT_MS = 60 * 1000L
        /** 即使还有 fd，最多保活这么久 */
        private const val HARD_CAP_IDLE_MS = 6 * 60 * 60 * 1000L
        private const val CHECK_INTERVAL_MS = 10 * 1000L
    }

    private var handler: Handler? = null
    private var checkRunnable: Runnable? = null
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundCompat()
        // MediaSession 只是给 mediaPlayback 类型一个合规的载体，不参与播控
        runCatching {
            mediaSession = MediaSession(this, "RfsPlaybackKeepAlive").apply { isActive = true }
        }
        scheduleCheck()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        PlaybackKeepAlive.touch()
        scheduleCheck()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        cancelCheck()
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private fun scheduleCheck() {
        cancelCheck()
        val h = handler ?: Handler(Looper.getMainLooper()).also { handler = it }
        val r = object : Runnable {
            override fun run() {
                val idle = System.currentTimeMillis() - PlaybackKeepAlive.lastTouchMs()
                val hasFd = PlaybackKeepAlive.hasActiveFd()
                if (idle >= HARD_CAP_IDLE_MS || (!hasFd && idle >= IDLE_TIMEOUT_MS)) {
                    stopKeepAlive()
                } else {
                    h.postDelayed(this, CHECK_INTERVAL_MS)
                }
            }
        }
        checkRunnable = r
        h.postDelayed(r, CHECK_INTERVAL_MS)
    }

    private fun startForegroundCompat() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun stopKeepAlive() {
        cancelCheck()
        runCatching { mediaSession?.isActive = false }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cancelCheck() {
        checkRunnable?.let { handler?.removeCallbacks(it) }
        checkRunnable = null
    }

    private fun buildNotification(): Notification {
        ensureChannel()
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_play)
            .setContentTitle("后台供数")
            .setContentText("远程播放中")
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_MIN)
        if (Build.VERSION.SDK_INT >= 21) builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
        return builder.build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        val ch = existing ?: NotificationChannel(
            CHANNEL_ID,
            "播放保活",
            // IMPORTANCE_MIN：不在状态栏占图标，只在通知中心折叠显示
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "远程播放时保持应用在后台供数"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        nm.createNotificationChannel(ch)
        if (existing != null && existing.importance != NotificationManager.IMPORTANCE_MIN) {
            // 老用户升级：把已存在的通道降到 MIN
            runCatching {
                existing.importance = NotificationManager.IMPORTANCE_MIN
                nm.createNotificationChannel(existing)
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // 主要任务被划掉时不要留服务
        stopKeepAlive()
    }
}

object PlaybackKeepAlive {
    @Volatile private var lastTouchMs = 0L
    private val activeFdCount = AtomicInteger(0)

    fun touch() { lastTouchMs = System.currentTimeMillis() }
    fun lastTouchMs(): Long = lastTouchMs
    fun beginFd() { activeFdCount.incrementAndGet(); touch() }
    fun endFd() { activeFdCount.decrementAndGet(); touch() }
    fun hasActiveFd(): Boolean = activeFdCount.get() > 0

    fun start(context: Context) {
        touch()
        val intent = Intent(context, PlaybackKeepAliveService::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }

    fun stop(context: Context) {
        runCatching { context.stopService(Intent(context, PlaybackKeepAliveService::class.java)) }
    }
}
