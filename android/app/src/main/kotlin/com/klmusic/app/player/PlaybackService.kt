package com.klmusic.app.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import com.klmusic.app.MainActivity
import com.klmusic.app.R
import com.klmusic.app.data.AuthStore
import com.klmusic.app.data.CoverLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/** 前台播放服务：通知栏 / 锁屏 / 耳机按键。 */
class PlaybackService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: MediaSession
    private lateinit var notificationManager: NotificationManager
    private var coverUrl: String? = null
    private var cover: Bitmap? = null
    private var coverLoading = false

    override fun onCreate() {
        super.onCreate()
        PlayerEngine.attach(this)
        notificationManager = getSystemService(NotificationManager::class.java)
        createChannel()

        session = MediaSession(this, "KLMusic").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = PlayerEngine.toggle()
                override fun onPause() = PlayerEngine.toggle()
                override fun onSkipToNext() = PlayerEngine.next()
                override fun onSkipToPrevious() = PlayerEngine.previous()
                override fun onSeekTo(pos: Long) = PlayerEngine.seekTo(pos)
                override fun onStop() {
                    PlayerEngine.stop()
                    stopSelf()
                }
            })
            isActive = true
        }

        scope.launch {
            PlayerEngine.state.collect { state ->
                updateSession(state)
                notificationManager.notify(NOTIFICATION_ID, buildNotification(state))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        // 未登录时通知栏 / 语音助手触发的播放动作一律拒绝，并撤掉服务本身
        if ((action == ACTION_TOGGLE || action == ACTION_NEXT || action == ACTION_PREV) &&
            !AuthStore.get(this).isLoggedIn
        ) {
            PlayerEngine.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_TOGGLE -> PlayerEngine.toggle()
            ACTION_NEXT -> PlayerEngine.next()
            ACTION_PREV -> PlayerEngine.previous()
            ACTION_STOP -> {
                PlayerEngine.stop()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        startForeground(NOTIFICATION_ID, buildNotification(PlayerEngine.state.value))
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching {
            session.isActive = false
            session.release()
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "音乐播放",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "显示当前播放的歌曲"
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun updateSession(state: PlayerState) {
        val song = state.current
        if (song != null) {
            ensureCover(song.coverUrl)
            val builder = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, song.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, song.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, song.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs)
            val art = cover
            if (art != null) {
                builder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
                builder.putBitmap(MediaMetadata.METADATA_KEY_ART, art)
                builder.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, art)
            }
            session.setMetadata(builder.build())
        }
        val playbackState = when {
            state.isBuffering -> PlaybackState.STATE_BUFFERING
            state.isPlaying -> PlaybackState.STATE_PLAYING
            state.current != null -> PlaybackState.STATE_PAUSED
            else -> PlaybackState.STATE_STOPPED
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_STOP
                )
                .setState(playbackState, state.positionMs, if (state.isPlaying) 1f else 0f)
                .build()
        )
    }

    /** 加载封面并写进 MediaSession，流体云 / 锁屏 / 通知都能显示歌曲图片。 */
    private fun ensureCover(url: String?) {
        if (url == coverUrl) return
        coverUrl = url
        cover = url?.let { CoverLoader.cached(it) }
        if (url == null || cover != null) return
        if (coverLoading) return
        coverLoading = true
        scope.launch(Dispatchers.IO) {
            val bitmap = runCatching { CoverLoader.load(url, 512) }.getOrNull()
            withContext(Dispatchers.Main) {
                coverLoading = false
                if (coverUrl == url) {
                    cover = bitmap
                    val snapshot = PlayerEngine.state.value
                    updateSession(snapshot)
                    notificationManager.notify(NOTIFICATION_ID, buildNotification(snapshot))
                }
            }
        }
    }

    private fun buildNotification(state: PlayerState): Notification {
        val song = state.current
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("open_player", true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(song?.title ?: "KL音乐")
            .setContentText(song?.artist ?: "未在播放")
            .setContentIntent(contentIntent)
            .setLargeIcon(cover)
            .setOngoing(state.isPlaying || state.isBuffering)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )

        builder.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_prev),
                "上一首",
                servicePendingIntent(ACTION_PREV, 11)
            ).build()
        )
        builder.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                if (state.isPlaying) "暂停" else "播放",
                servicePendingIntent(ACTION_TOGGLE, 12)
            ).build()
        )
        builder.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_next),
                "下一首",
                servicePendingIntent(ACTION_NEXT, 13)
            ).build()
        )
        return builder.build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            Intent(this, PlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    companion object {
        private const val CHANNEL_ID = "klmusic_playback"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_TOGGLE = "com.klmusic.app.action.TOGGLE"
        const val ACTION_NEXT = "com.klmusic.app.action.NEXT"
        const val ACTION_PREV = "com.klmusic.app.action.PREV"
        const val ACTION_STOP = "com.klmusic.app.action.STOP"

        fun start(context: Context) {
            val intent = Intent(context, PlaybackService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun send(context: Context, action: String) {
            start(context)
            context.startService(Intent(context, PlaybackService::class.java).setAction(action))
        }

        fun stopService(context: Context) {
            context.stopService(Intent(context, PlaybackService::class.java))
        }
    }
}
