package vn.tp.yue.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import vn.tp.yue.R
import vn.tp.yue.core.YueBrowserActivity
import vn.tp.yue.ui.YueIcons

/**
 * Brave-grade Background Media Playback ForegroundService (`foregroundServiceType="mediaPlayback"`):
 * - Publishes native Android MediaSession + Notification.MediaStyle for Lock Screen, Magic Capsule & Bluetooth controls
 * - Does NOT compete with Chromium WebView's internal AudioFocus (prevents the self-inflicted AUDIOFOCUS_LOSS pause bug!)
 * - Listens to ACTION_AUDIO_BECOMING_NOISY (pauses cleanly when headphones/Bluetooth disconnect)
 * - Releases WakeLock immediately on pause and auto-stops after 3 minutes of idle pause
 */
class MediaPlaybackService : Service() {

    private var mediaSession: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var noisyRegistered = false
    private val handler = Handler(Looper.getMainLooper())
    private var idleStopRunnable: Runnable? = null

    private var currentTitle: String = ""
    private var currentArtist: String = ""
    private var isPlaying: Boolean = false
    private var durationMs: Long = 0L
    private var positionMs: Long = 0L

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY == intent?.action) {
                commandListener?.invoke("PAUSE", 0)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureNotificationChannel()

        val session = MediaSession(this, "YueBackgroundMedia")
        @Suppress("DEPRECATION")
        session.setFlags(
            MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
        )
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { commandListener?.invoke("PLAY", 0) }
            override fun onPause() { commandListener?.invoke("PAUSE", 0) }
            override fun onSkipToNext() { commandListener?.invoke("NEXT", 0) }
            override fun onSkipToPrevious() { commandListener?.invoke("PREV", 0) }
            override fun onFastForward() { commandListener?.invoke("SEEK_BY", 10) }
            override fun onRewind() { commandListener?.invoke("SEEK_BY", -10) }
            override fun onSeekTo(pos: Long) { commandListener?.invoke("SEEK_TO", (pos / 1000L).toInt()) }
            override fun onStop() {
                commandListener?.invoke("PAUSE", 0)
                stopForegroundCompat()
                stopSelf()
            }
        })
        session.isActive = true
        mediaSession = session

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Yue:BgMediaPlayback").apply {
            setReferenceCounted(false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_UPDATE -> {
                currentTitle = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name)
                currentArtist = intent.getStringExtra(EXTRA_ARTIST) ?: ""
                isPlaying = intent.getBooleanExtra(EXTRA_PLAYING, true)
                durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L)
                positionMs = intent.getLongExtra(EXTRA_POSITION_MS, 0L)

                if (isPlaying) {
                    cancelIdleStop()
                    registerNoisyReceiver()
                    acquireWakeLock()
                } else {
                    releaseWakeLock()
                    scheduleIdleStop()
                }
                mediaSession?.isActive = true
                updateMediaSessionState()
                promoteForeground(buildNotification())
            }
            ACTION_CMD_PLAY_PAUSE -> commandListener?.invoke("TOGGLE", 0)
            ACTION_CMD_PREV -> commandListener?.invoke("SEEK_BY", -10)
            ACTION_CMD_NEXT -> commandListener?.invoke("SEEK_BY", 10)
            ACTION_CMD_STOP -> {
                commandListener?.invoke("PAUSE", 0)
                stopForegroundCompat()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun promoteForeground(notif: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: RuntimeException) {
            try {
                val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIF_ID, notif)
            } catch (_: RuntimeException) {
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                stopForeground(true)
            }
        } catch (_: RuntimeException) {
        }
    }

    private fun updateMediaSessionState() {
        val session = mediaSession ?: return
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_REWIND or
            PlaybackState.ACTION_FAST_FORWARD or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP

        val state = PlaybackState.Builder()
            .setActions(actions)
            .setState(
                if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                positionMs.coerceAtLeast(0L),
                if (isPlaying) 1.0f else 0.0f,
                SystemClock.elapsedRealtime()
            )
            .build()
        session.setPlaybackState(state)

        val metaBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, currentTitle)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, currentArtist.ifBlank { getString(R.string.app_name) })
        if (durationMs > 0L) {
            metaBuilder.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
        }
        session.setMetadata(metaBuilder.build())
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, YueBrowserActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(this, 100, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun svcPi(action: String, reqCode: Int): PendingIntent {
            val i = Intent(this, MediaPlaybackService::class.java).setAction(action)
            return PendingIntent.getService(this, reqCode, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        val rewIcon = android.graphics.drawable.Icon.createWithBitmap(YueIcons.renderBitmap(this, YueIcons.REWIND_10, 0xFFFFFFFF.toInt(), 24f))
        val toggleIcon = android.graphics.drawable.Icon.createWithBitmap(
            YueIcons.renderBitmap(this, if (isPlaying) YueIcons.PAUSE else YueIcons.PLAY, 0xFFFFFFFF.toInt(), 24f)
        )
        val fwdIcon = android.graphics.drawable.Icon.createWithBitmap(YueIcons.renderBitmap(this, YueIcons.FORWARD_10, 0xFFFFFFFF.toInt(), 24f))
        val closeIcon = android.graphics.drawable.Icon.createWithBitmap(YueIcons.renderBitmap(this, YueIcons.CLOSE, 0xFFFFFFFF.toInt(), 24f))

        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val style = Notification.MediaStyle()
            .setMediaSession(mediaSession?.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)

        return builder
            .setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(currentTitle)
            .setContentText(currentArtist.ifBlank { getString(if (isPlaying) R.string.media_notif_playing else R.string.media_notif_paused) })
            .setContentIntent(contentPi)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(style)
            .addAction(Notification.Action.Builder(rewIcon, "-10s", svcPi(ACTION_CMD_PREV, 101)).build())
            .addAction(Notification.Action.Builder(toggleIcon, if (isPlaying) "Pause" else "Play", svcPi(ACTION_CMD_PLAY_PAUSE, 102)).build())
            .addAction(Notification.Action.Builder(fwdIcon, "+10s", svcPi(ACTION_CMD_NEXT, 103)).build())
            .addAction(Notification.Action.Builder(closeIcon, "Stop", svcPi(ACTION_CMD_STOP, 104)).build())
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.media_notif_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun registerNoisyReceiver() {
        if (noisyRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(noisyReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(noisyReceiver, filter)
        }
        noisyRegistered = true
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyRegistered) return
        try { unregisterReceiver(noisyReceiver) } catch (_: RuntimeException) {}
        noisyRegistered = false
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(4 * 60 * 60 * 1000L) // Max 4h safety cap
            }
        } catch (_: RuntimeException) {}
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: RuntimeException) {}
    }

    private fun cancelIdleStop() {
        idleStopRunnable?.let { handler.removeCallbacks(it) }
        idleStopRunnable = null
    }

    private fun scheduleIdleStop() {
        cancelIdleStop()
        val r = Runnable {
            if (!isPlaying) {
                stopForegroundCompat()
                stopSelf()
            }
        }
        idleStopRunnable = r
        handler.postDelayed(r, 180_000L) // 3 min idle grace while paused
    }

    override fun onDestroy() {
        isRunning = false
        cancelIdleStop()
        releaseWakeLock()
        unregisterNoisyReceiver()
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "yue_bg_media"
        private const val NOTIF_ID = 9001

        const val ACTION_UPDATE = "vn.tp.yue.media.UPDATE"
        const val ACTION_CMD_PLAY_PAUSE = "vn.tp.yue.media.PLAY_PAUSE"
        const val ACTION_CMD_PREV = "vn.tp.yue.media.PREV"
        const val ACTION_CMD_NEXT = "vn.tp.yue.media.NEXT"
        const val ACTION_CMD_STOP = "vn.tp.yue.media.STOP"

        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_PLAYING = "playing"
        const val EXTRA_DURATION_MS = "duration_ms"
        const val EXTRA_POSITION_MS = "position_ms"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var lastPushKey: String = ""
        @Volatile
        private var lastPushMs: Long = 0L

        @Volatile
        var commandListener: ((String, Int) -> Unit)? = null

        fun updateOrStart(
            ctx: Context,
            title: String,
            artist: String,
            playing: Boolean,
            durationMs: Long,
            positionMs: Long
        ) {
            // Never launch a brand-new ForegroundService just to announce "paused"!
            if (!playing && !isRunning) return
            // Deduplicate rapid play+playing updates so Android NotificationService NEVER sheds notifications!
            val now = System.currentTimeMillis()
            val key = "$title|$artist|$playing"
            if (isRunning && key == lastPushKey && (now - lastPushMs) < 2_500L) return
            lastPushKey = key
            lastPushMs = now
            val appCtx = ctx.applicationContext
            val i = Intent(appCtx, MediaPlaybackService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_ARTIST, artist)
                putExtra(EXTRA_PLAYING, playing)
                putExtra(EXTRA_DURATION_MS, durationMs)
                putExtra(EXTRA_POSITION_MS, positionMs)
            }
            try {
                if (isRunning) {
                    appCtx.startService(i)
                } else if (Build.VERSION.SDK_INT >= 26) {
                    appCtx.startForegroundService(i)
                } else {
                    appCtx.startService(i)
                }
            } catch (_: RuntimeException) {
            }
        }

        fun stopCleanly(ctx: Context) {
            isRunning = false
            try {
                ctx.applicationContext.stopService(Intent(ctx.applicationContext, MediaPlaybackService::class.java))
            } catch (_: RuntimeException) {
            }
        }
    }
}
