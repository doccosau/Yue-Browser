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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import vn.tp.yue.R
import vn.tp.yue.core.YueBrowserActivity
import vn.tp.yue.core.YueIncognitoActivity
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

    private val artworkExecutor = Executors.newSingleThreadExecutor()

    private var currentTitle: String = ""
    private var currentArtist: String = ""
    private var currentSiteHost: String = ""
    private var currentArtworkUrl: String = ""
    private var cachedArtworkUrl: String = ""
    private var cachedArtworkBitmap: Bitmap? = null
    private var isPlaying: Boolean = false
    private var currentIsIncognito: Boolean = false
    private var durationMs: Long = 0L
    private var positionMs: Long = 0L
    private var stoppingNow: Boolean = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY == intent?.action) {
                dispatchMediaCommand("PAUSE", 0)
            }
        }
    }

    private fun dispatchMediaCommand(cmd: String, arg: Int) {
        if (!currentIsIncognito) {
            commandListener?.invoke(cmd, arg)
        }
        try {
            sendBroadcast(
                Intent(ACTION_REMOTE_MEDIA_CMD).apply {
                    setPackage(packageName)
                    putExtra(EXTRA_CMD, cmd)
                    putExtra(EXTRA_ARG, arg)
                    putExtra(EXTRA_TARGET_INCOGNITO, currentIsIncognito)
                }
            )
        } catch (_: RuntimeException) {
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
            override fun onPlay() { dispatchMediaCommand("PLAY", 0) }
            override fun onPause() { dispatchMediaCommand("PAUSE", 0) }
            override fun onSkipToNext() { dispatchMediaCommand("NEXT", 0) }
            override fun onSkipToPrevious() { dispatchMediaCommand("PREV", 0) }
            override fun onFastForward() { dispatchMediaCommand("SEEK_BY", 10) }
            override fun onRewind() { dispatchMediaCommand("SEEK_BY", -10) }
            override fun onSeekTo(pos: Long) { dispatchMediaCommand("SEEK_TO", (pos / 1000L).toInt()) }
            override fun onStop() {
                stoppingNow = true
                isPlaying = false
                unregisterNoisyReceiver()
                releaseWakeLock()
                dispatchMediaCommand("STOP_SESSION", 0)
                stopForegroundCompat()
                stopSelf()
            }
        })
        session.setSessionActivity(buildResumePendingIntent())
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
                val incomingPlaying = intent.getBooleanExtra(EXTRA_PLAYING, true)
                if (stoppingNow && !incomingPlaying) return START_NOT_STICKY
                stoppingNow = false
                val incog = intent.getBooleanExtra(EXTRA_IS_INCOGNITO, false)
                val targetClsChanged = (incog != currentIsIncognito)
                currentIsIncognito = incog
                if (incog) {
                    currentTitle = getString(R.string.media_incognito_title)
                    currentArtist = getString(R.string.media_incognito_sub)
                    currentSiteHost = ""
                    currentArtworkUrl = ""
                    cachedArtworkUrl = ""
                    cachedArtworkBitmap = null
                } else {
                    currentTitle = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name)
                    currentArtist = intent.getStringExtra(EXTRA_ARTIST) ?: ""
                    currentSiteHost = intent.getStringExtra(EXTRA_SITE_HOST) ?: ""
                    val newArtUrl = intent.getStringExtra(EXTRA_ARTWORK_URL) ?: ""
                    if (newArtUrl != currentArtworkUrl) {
                        currentArtworkUrl = newArtUrl
                        if (newArtUrl.isBlank()) {
                            cachedArtworkUrl = ""
                            cachedArtworkBitmap = null
                        } else if (newArtUrl != cachedArtworkUrl) {
                            fetchArtworkAsync(newArtUrl)
                        }
                    }
                }
                if (targetClsChanged) {
                    mediaSession?.setSessionActivity(buildResumePendingIntent())
                }
                isPlaying = incomingPlaying
                durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L)
                positionMs = intent.getLongExtra(EXTRA_POSITION_MS, 0L)

                if (isPlaying) {
                    cancelIdleStop()
                    registerNoisyReceiver()
                    acquireWakeLock()
                } else {
                    unregisterNoisyReceiver()
                    releaseWakeLock()
                    scheduleIdleStop()
                }
                mediaSession?.isActive = true
                updateMediaSessionState()
                val notif = buildNotification()
                if (isPlaying) {
                    promoteForeground(notif)
                } else {
                    stopForegroundCompat(removeNotification = false)
                    try {
                        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                        nm.notify(NOTIF_ID, notif)
                    } catch (_: RuntimeException) {
                    }
                }
            }
            ACTION_CMD_PLAY_PAUSE -> dispatchMediaCommand("TOGGLE", 0)
            ACTION_CMD_PREV -> dispatchMediaCommand("SEEK_BY", -10)
            ACTION_CMD_NEXT -> dispatchMediaCommand("SEEK_BY", 10)
            ACTION_CMD_STOP -> {
                stoppingNow = true
                isPlaying = false
                unregisterNoisyReceiver()
                releaseWakeLock()
                dispatchMediaCommand("STOP_SESSION", 0)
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
    private fun stopForegroundCompat(removeNotification: Boolean = true) {
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(if (removeNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
            } else {
                stopForeground(removeNotification)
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
            .putString(MediaMetadata.METADATA_KEY_ARTIST, currentArtist.ifBlank { currentSiteHost.ifBlank { getString(R.string.app_name) } })
        if (currentSiteHost.isNotBlank()) {
            metaBuilder.putString(MediaMetadata.METADATA_KEY_ALBUM, currentSiteHost)
        }
        if (durationMs > 0L) {
            metaBuilder.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
        }
        val bmp = if (currentArtworkUrl.isNotBlank() && currentArtworkUrl == cachedArtworkUrl) cachedArtworkBitmap else null
        if (bmp != null && !bmp.isRecycled) {
            metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ART, bmp)
            metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, bmp)
        }
        session.setMetadata(metaBuilder.build())
    }

    private fun fetchArtworkAsync(artUrl: String) {
        if (!artUrl.startsWith("https://") && !artUrl.startsWith("http://")) return
        artworkExecutor.execute {
            val bmp = downloadScaledBitmap(artUrl)
            handler.post {
                if (!isRunning || currentArtworkUrl != artUrl) return@post
                cachedArtworkUrl = artUrl
                cachedArtworkBitmap = bmp
                if (bmp != null) {
                    updateMediaSessionState()
                    try {
                        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                        nm.notify(NOTIF_ID, buildNotification())
                    } catch (_: RuntimeException) {
                    }
                }
            }
        }
    }

    private fun downloadScaledBitmap(urlStr: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            if (conn.responseCode !in 200..299) return null
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > 1_572_864) return null // 1.5 MB safety cap
                    out.write(buf, 0, n)
                }
            }
            val bytes = out.toByteArray()
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            var sample = 1
            while ((opts.outWidth / sample) > 360 || (opts.outHeight / sample) > 360) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun buildResumePendingIntent(): PendingIntent {
        val targetCls = if (currentIsIncognito) YueIncognitoActivity::class.java else YueBrowserActivity::class.java
        val openIntent = Intent(this, targetCls).apply {
            action = ACTION_RESUME_FROM_MEDIA
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        return PendingIntent.getActivity(
            this,
            if (currentIsIncognito) 101 else 100,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun buildNotification(): Notification {
        val contentPi = buildResumePendingIntent()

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

        val largeArt = if (currentArtworkUrl.isNotBlank() && currentArtworkUrl == cachedArtworkUrl) {
            cachedArtworkBitmap?.takeIf { !it.isRecycled }
        } else null

        val builderBuilt = builder
            .setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(currentTitle)
            .setContentText(currentArtist.ifBlank { currentSiteHost.ifBlank { getString(if (isPlaying) R.string.media_notif_playing else R.string.media_notif_paused) } })
            .setContentIntent(contentPi)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(if (currentIsIncognito) Notification.VISIBILITY_PRIVATE else Notification.VISIBILITY_PUBLIC)
            .setStyle(style)
            .addAction(Notification.Action.Builder(rewIcon, "-10s", svcPi(ACTION_CMD_PREV, 101)).build())
            .addAction(Notification.Action.Builder(toggleIcon, getString(if (isPlaying) R.string.media_action_pause else R.string.media_action_play), svcPi(ACTION_CMD_PLAY_PAUSE, 102)).build())
            .addAction(Notification.Action.Builder(fwdIcon, "+10s", svcPi(ACTION_CMD_NEXT, 103)).build())
            .addAction(Notification.Action.Builder(closeIcon, getString(R.string.media_action_stop), svcPi(ACTION_CMD_STOP, 104)).build())
        if (!currentIsIncognito && currentSiteHost.isNotBlank()) {
            builderBuilt.setSubText(currentSiteHost)
        }
        if (largeArt != null) {
            builderBuilt.setLargeIcon(largeArt)
        }
        return builderBuilt.build()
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
        localSessionActive = false
        lastPushKey = ""
        cancelIdleStop()
        artworkExecutor.shutdownNow()
        cachedArtworkBitmap = null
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
        const val ACTION_RESUME_FROM_MEDIA = "vn.tp.yue.media.RESUME_FROM_NOTIFICATION"
        const val ACTION_REMOTE_MEDIA_CMD = "vn.tp.yue.media.REMOTE_CMD"

        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_SITE_HOST = "site_host"
        const val EXTRA_ARTWORK_URL = "artwork_url"
        const val EXTRA_PLAYING = "playing"
        const val EXTRA_DURATION_MS = "duration_ms"
        const val EXTRA_POSITION_MS = "position_ms"
        const val EXTRA_IS_INCOGNITO = "is_incognito"
        const val EXTRA_CMD = "cmd"
        const val EXTRA_ARG = "arg"
        const val EXTRA_TARGET_INCOGNITO = "target_incognito"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var localSessionActive: Boolean = false
            private set

        fun isSessionActiveInProcess(): Boolean = isRunning || localSessionActive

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
            siteHost: String,
            artworkUrl: String,
            playing: Boolean,
            durationMs: Long,
            positionMs: Long,
            isIncognito: Boolean = false,
            forcePositionPush: Boolean = false
        ) {
            val activeNow = isSessionActiveInProcess()
            // Never launch a brand-new ForegroundService just to announce "paused"!
            if (!playing && !activeNow) return
            // Deduplicate rapid play+playing updates so Android NotificationService NEVER sheds notifications!
            val now = System.currentTimeMillis()
            val posBucket = if (durationMs > 0L) positionMs / 3_000L else 0L
            val key = "$title|$artist|$siteHost|$artworkUrl|$playing|$isIncognito|$posBucket"
            if (!forcePositionPush && activeNow && key == lastPushKey && (now - lastPushMs) < 2_500L) return
            lastPushKey = key
            lastPushMs = now
            localSessionActive = true
            val appCtx = ctx.applicationContext
            val i = Intent(appCtx, MediaPlaybackService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_ARTIST, artist)
                putExtra(EXTRA_SITE_HOST, siteHost)
                putExtra(EXTRA_ARTWORK_URL, artworkUrl)
                putExtra(EXTRA_PLAYING, playing)
                putExtra(EXTRA_DURATION_MS, durationMs)
                putExtra(EXTRA_POSITION_MS, positionMs)
                putExtra(EXTRA_IS_INCOGNITO, isIncognito)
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

        fun markLocalStopped() {
            localSessionActive = false
            lastPushKey = ""
        }

        fun stopCleanly(ctx: Context) {
            isRunning = false
            localSessionActive = false
            lastPushKey = ""
            try {
                ctx.applicationContext.stopService(Intent(ctx.applicationContext, MediaPlaybackService::class.java))
            } catch (_: RuntimeException) {
            }
        }
    }
}
