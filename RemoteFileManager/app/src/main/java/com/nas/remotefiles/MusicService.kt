package com.nas.remotefiles

import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * v1.48 内置音乐播放服务。
 *
 * 音乐是后台场景：切后台 / 锁屏要继续播，通知栏要能播控，所以播放器放在
 * MediaSessionService 里（正规 mediaPlayback 前台服务 + MediaSession），
 * UI 通过 MediaController 连接。数据源仍走 LocalProxyServer 本机代理，
 * WebDAV / SMB 都经代理 Range 取数，与视频播放同一条链路。
 *
 * 注意与「去保活」不冲突：视频内置播放同进程前台，不需要保活；
 * 音乐后台播放是刚需，用系统认可的媒体服务，不是冻结对抗黑科技。
 */
class MusicService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 从最近任务划掉时：正在播就继续（通知栏可停），没播就停服务
        val player = mediaSession?.player
        if (player == null || !player.isPlaying) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
