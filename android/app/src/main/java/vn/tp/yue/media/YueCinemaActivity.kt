package vn.tp.yue.media

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import vn.tp.yue.R
import vn.tp.yue.core.UserAgentManager
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme
import kotlin.math.abs

/**
 * Dedicated fullscreen Cinema Video Player:
 * - Same-origin cookie policy (never leaks referer's session cookies to third-party CDNs or HTTP!)
 * - Gesture controls: vertical swipe left=brightness, right=volume; horizontal swipe=seek; tap=toggle HUD
 * - Dedicated PiP BroadcastReceiver (`ACTION_CINEMA_*`) isolated from browser WebView PiP
 * - Clean lifecycle pause/resume position preservation
 */
class YueCinemaActivity : Activity() {

    private lateinit var videoView: VideoView
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var playPauseBtn: ImageView
    private lateinit var seekBar: SeekBar
    private lateinit var timeTv: TextView
    private lateinit var hudTv: TextView

    private var mediaPlayer: MediaPlayer? = null
    private var videoUrl: String = ""
    private var refererUrl: String = ""
    private var videoTitle: String = ""
    private var incognito: Boolean = false
    private var knownW = 16
    private var knownH = 9
    private var savedPosMs = 0
    private var controlsVisible = true
    private var playbackSpeed = 1.0f

    private var downX = 0f
    private var downY = 0f
    private var gestureMode = 0 // 0=none, 1=bright, 2=vol, 3=seek
    private var startVol = 0
    private var startBright = 0.5f
    private var startSeekMs = 0
    private var userDraggingSeekBar = false

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                PipController.ACTION_CINEMA_REW -> seekBy(-10_000)
                PipController.ACTION_CINEMA_FWD -> seekBy(10_000)
                PipController.ACTION_CINEMA_TOGGLE -> togglePlayPause()
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                window.colorMode = android.content.pm.ActivityInfo.COLOR_MODE_HDR
            } catch (_: RuntimeException) {
            }
        }
        videoUrl = intent.getStringExtra(EXTRA_VIDEO_URL) ?: ""
        refererUrl = intent.getStringExtra(EXTRA_REFERER) ?: ""
        videoTitle = intent.getStringExtra(EXTRA_TITLE) ?: getString(R.string.cinema_player)
        incognito = intent.getBooleanExtra(EXTRA_INCOGNITO, false)
        savedPosMs = intent.getIntExtra(EXTRA_POSITION_MS, 0)

        if (videoUrl.isEmpty()) {
            finish()
            return
        }

        val filter = IntentFilter().apply {
            addAction(PipController.ACTION_CINEMA_REW)
            addAction(PipController.ACTION_CINEMA_TOGGLE)
            addAction(PipController.ACTION_CINEMA_FWD)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(pipReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(pipReceiver, filter)
        }

        buildUi()
        startPlayback()
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        videoView = VideoView(this)
        root.addView(videoView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER
        ))

        // Gesture touch surface
        val touchLayer = View(this).apply {
            setOnTouchListener { _, ev -> handleGestureTouch(ev) }
        }
        root.addView(touchLayer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))

        hudTv = YueTheme.text(this, "", 16f, Color.WHITE, medium = true).apply {
            background = YueTheme.rounded(0xAA000000.toInt(), 12f, this@YueCinemaActivity)
            setPadding(YueTheme.dp(this@YueCinemaActivity, 16f), YueTheme.dp(this@YueCinemaActivity, 10f),
                YueTheme.dp(this@YueCinemaActivity, 16f), YueTheme.dp(this@YueCinemaActivity, 10f))
            visibility = View.GONE
        }
        root.addView(hudTv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))

        // Top HUD bar
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0x88000000.toInt())
            setPadding(YueTheme.dp(this@YueCinemaActivity, 12f), YueTheme.dp(this@YueCinemaActivity, 10f),
                YueTheme.dp(this@YueCinemaActivity, 12f), YueTheme.dp(this@YueCinemaActivity, 10f))
        }
        vn.tp.yue.core.WindowInsetsControllerCompat.applySystemInsets(topBar, applyTop = true, applyBottom = false)
        topBar.addView(hudIcon(YueIcons.BACK) { finish() })
        topBar.addView(YueTheme.text(this, videoTitle, 14.5f, Color.WHITE, medium = true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(YueTheme.dp(this@YueCinemaActivity, 10f), 0, YueTheme.dp(this@YueCinemaActivity, 10f), 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(hudIcon(YueIcons.PIP) { enterCinemaPip() })
        root.addView(topBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP
        ))

        // Bottom HUD bar
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0x88000000.toInt())
            setPadding(YueTheme.dp(this@YueCinemaActivity, 14f), YueTheme.dp(this@YueCinemaActivity, 8f),
                YueTheme.dp(this@YueCinemaActivity, 14f), YueTheme.dp(this@YueCinemaActivity, 14f))
        }
        vn.tp.yue.core.WindowInsetsControllerCompat.applySystemInsets(bottomBar, applyTop = false, applyBottom = true)
        val cinemaPal = YueTheme.resolve(this, intent?.getBooleanExtra(EXTRA_INCOGNITO, false) == true)
        seekBar = SeekBar(this).apply {
            YueTheme.tintSeekBar(this, cinemaPal)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val dur = videoView.duration.coerceAtLeast(1)
                        timeTv.text = "${formatMs(progress)} / ${formatMs(dur)}"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    userDraggingSeekBar = true
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    userDraggingSeekBar = false
                    val target = sb?.progress ?: return
                    videoView.seekTo(target)
                }
            })
        }
        val ctrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        ctrlRow.addView(hudIcon(YueIcons.REWIND_10) { seekBy(-10_000) })
        playPauseBtn = hudIcon(YueIcons.PAUSE) { togglePlayPause() }
        ctrlRow.addView(playPauseBtn)
        ctrlRow.addView(hudIcon(YueIcons.FORWARD_10) { seekBy(10_000) })
        timeTv = YueTheme.text(this, "00:00 / 00:00", 12f, Color.WHITE).apply {
            setPadding(YueTheme.dp(this@YueCinemaActivity, 12f), 0, 0, 0)
        }
        ctrlRow.addView(timeTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val speedBtn = YueTheme.text(this, "1.0x", 12.5f, Color.WHITE, medium = true).apply {
            background = YueTheme.ripple(this@YueCinemaActivity, 0x33FFFFFF, 14f, true)
            setPadding(YueTheme.dp(this@YueCinemaActivity, 10f), YueTheme.dp(this@YueCinemaActivity, 6f),
                YueTheme.dp(this@YueCinemaActivity, 10f), YueTheme.dp(this@YueCinemaActivity, 6f))
            setOnClickListener { v ->
                playbackSpeed = when (playbackSpeed) {
                    1.0f -> 1.25f
                    1.25f -> 1.5f
                    1.5f -> 2.0f
                    else -> 1.0f
                }
                (v as TextView).text = "${playbackSpeed}x"
                applySpeed(playbackSpeed)
            }
        }
        ctrlRow.addView(speedBtn)
        bottomBar.addView(seekBar)
        bottomBar.addView(ctrlRow)
        root.addView(bottomBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ))
        setContentView(root)
    }

    private fun hudIcon(path: String, click: () -> Unit): ImageView {
        return ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueCinemaActivity, path, Color.WHITE, 21f))
            background = YueTheme.ripple(this@YueCinemaActivity, Color.TRANSPARENT, 21f, true)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueCinemaActivity, 42f), YueTheme.dp(this@YueCinemaActivity, 42f))
            setOnClickListener { click() }
        }
    }

    private fun startPlayback() {
        val headers = HashMap<String, String>()
        headers["User-Agent"] = UserAgentManager.cleanMobileUserAgent(this)
        if (refererUrl.isNotEmpty()) headers["Referer"] = refererUrl
        // Same-origin HTTPS-only cookie policy (fixes Velo1 cross-origin cookie exfiltration!)
        if (!incognito && videoUrl.startsWith("https://")) {
            val vidOrigin = YueNative.nativeExtractOrigin(videoUrl)
            val refOrigin = YueNative.nativeExtractOrigin(refererUrl)
            if (vidOrigin.isNotEmpty() && vidOrigin == refOrigin) {
                CookieManager.getInstance().getCookie(videoUrl)?.takeIf { it.isNotEmpty() }?.let {
                    headers["Cookie"] = it
                }
            }
        }
        videoView.setVideoURI(Uri.parse(videoUrl), headers)
        videoView.setOnPreparedListener { mp ->
            mediaPlayer = mp
            knownW = mp.videoWidth.coerceAtLeast(16)
            knownH = mp.videoHeight.coerceAtLeast(9)
            if (knownH > knownW) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
            if (savedPosMs > 0) videoView.seekTo(savedPosMs)
            videoView.start()
            applySpeed(playbackSpeed)
            playPauseBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.PAUSE, Color.WHITE, 21f))
            seekBar.max = videoView.duration.coerceAtLeast(1)
            updatePipParams(true)
            scheduleProgressTick()
        }
        videoView.setOnCompletionListener {
            playPauseBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.PLAY, Color.WHITE, 21f))
            updatePipParams(false)
        }
        videoView.setOnErrorListener { _, _, _ ->
            if (!isFinishing && !isDestroyed) {
                Toast.makeText(this, getString(R.string.media_playback_error), Toast.LENGTH_SHORT).show()
            }
            true
        }
    }

    private fun applySpeed(speed: Float) {
        try {
            mediaPlayer?.let { mp ->
                if (Build.VERSION.SDK_INT >= 23) {
                    val wasPlaying = videoView.isPlaying
                    mp.playbackParams = mp.playbackParams.setSpeed(speed)
                    if (!wasPlaying) videoView.pause()
                }
            }
        } catch (_: RuntimeException) {
        }
    }

    private fun togglePlayPause() {
        if (videoView.isPlaying) {
            videoView.pause()
            playPauseBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.PLAY, Color.WHITE, 21f))
            updatePipParams(false)
        } else {
            videoView.start()
            playPauseBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.PAUSE, Color.WHITE, 21f))
            updatePipParams(true)
        }
    }

    private fun seekBy(deltaMs: Int) {
        val target = (videoView.currentPosition + deltaMs).coerceIn(0, videoView.duration.coerceAtLeast(0))
        videoView.seekTo(target)
        seekBar.progress = target
    }

    private fun enterCinemaPip() {
        if (Build.VERSION.SDK_INT < 26) return
        val params = PipController.buildParams(this, knownW, knownH, videoView.isPlaying, autoEnter = true, forCinema = true)
            ?: return
        enterPictureInPictureMode(params)
    }

    private fun updatePipParams(playing: Boolean) {
        if (Build.VERSION.SDK_INT < 26) return
        val params = PipController.buildParams(this, knownW, knownH, playing, autoEnter = playing, forCinema = true) ?: return
        setPictureInPictureParams(params)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val vis = if (isInPictureInPictureMode) View.GONE else if (controlsVisible) View.VISIBLE else View.GONE
        topBar.visibility = vis
        bottomBar.visibility = vis
        hudTv.visibility = View.GONE
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (videoView.isPlaying && Build.VERSION.SDK_INT >= 26 && !isInPictureInPictureMode) {
            enterCinemaPip()
        }
    }

    private val cinemaAudioMgr by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
    private var pendingSwipeSeekMs: Int = -1

    private fun handleGestureTouch(ev: MotionEvent): Boolean {
        if (ev.pointerCount > 1) {
            gestureMode = 0
            pendingSwipeSeekMs = -1
            hudTv.visibility = View.GONE
            return false
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                gestureMode = 0
                pendingSwipeSeekMs = -1
                startVol = cinemaAudioMgr.getStreamVolume(AudioManager.STREAM_MUSIC)
                startBright = window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
                startSeekMs = videoView.currentPosition
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                val slop = YueTheme.dp(this, 18f)
                if (gestureMode == 0 && (abs(dx) > slop || abs(dy) > slop)) {
                    gestureMode = when {
                        abs(dx) > abs(dy) -> 3
                        downX < window.decorView.width * 0.5f -> 1
                        else -> 2
                    }
                }
                when (gestureMode) {
                    1 -> {
                        val delta = (-dy / (window.decorView.height * 0.6f))
                        val nb = (startBright + delta).coerceIn(0.05f, 1.0f)
                        window.attributes = window.attributes.apply { screenBrightness = nb }
                        showHud("${(nb * 100).toInt()}%")
                    }
                    2 -> {
                        val maxV = cinemaAudioMgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                        val delta = (-dy / (window.decorView.height * 0.6f)) * maxV
                        val nv = (startVol + delta.toInt()).coerceIn(0, maxV)
                        cinemaAudioMgr.setStreamVolume(AudioManager.STREAM_MUSIC, nv, 0)
                        showHud("${getString(R.string.hud_volume)} ${(nv * 100) / maxV}%")
                    }
                    3 -> {
                        val deltaMs = ((dx / window.decorView.width) * 90_000f).toInt()
                        val dur = videoView.duration.coerceAtLeast(1)
                        val target = (startSeekMs + deltaMs).coerceIn(0, dur)
                        pendingSwipeSeekMs = target
                        seekBar.max = dur
                        seekBar.progress = target
                        timeTv.text = "${formatMs(target)} / ${formatMs(dur)}"
                        showHud(formatMs(target))
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                hudTv.visibility = View.GONE
                if (gestureMode == 3 && pendingSwipeSeekMs >= 0 && ev.actionMasked == MotionEvent.ACTION_UP) {
                    videoView.seekTo(pendingSwipeSeekMs)
                }
                pendingSwipeSeekMs = -1
                if (gestureMode == 0) {
                    controlsVisible = !controlsVisible
                    val vis = if (controlsVisible) View.VISIBLE else View.GONE
                    topBar.visibility = vis
                    bottomBar.visibility = vis
                }
                gestureMode = 0
                return true
            }
        }
        return false
    }

    private fun showHud(msg: String) {
        hudTv.text = msg
        hudTv.visibility = View.VISIBLE
    }

    private fun scheduleProgressTick() {
        videoView.postDelayed(object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                if (controlsVisible && !isInPictureInPictureMode && videoView.isPlaying && !userDraggingSeekBar && pendingSwipeSeekMs < 0) {
                    val pos = videoView.currentPosition
                    val dur = videoView.duration.coerceAtLeast(1)
                    seekBar.max = dur
                    seekBar.progress = pos
                    timeTv.text = "${formatMs(pos)} / ${formatMs(dur)}"
                }
                videoView.postDelayed(this, 1000L)
            }
        }, 1000L)
    }

    private fun formatMs(ms: Int): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val m = totalSec / 60
        val s = totalSec % 60
        return String.format("%02d:%02d", m, s)
    }

    override fun onPause() {
        savedPosMs = videoView.currentPosition
        if (!isInPictureInPictureMode && videoView.isPlaying) {
            videoView.pause()
            playPauseBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.PLAY, Color.WHITE, 21f))
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!isInPictureInPictureMode) {
            if (savedPosMs > 0) videoView.seekTo(savedPosMs)
            playPauseBtn.setImageDrawable(
                YueIcons.stroke(this, if (videoView.isPlaying) YueIcons.PAUSE else YueIcons.PLAY, Color.WHITE, 21f)
            )
            applySpeed(playbackSpeed)
        }
    }

    override fun onDestroy() {
        try { unregisterReceiver(pipReceiver) } catch (_: RuntimeException) {}
        videoView.stopPlayback()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_VIDEO_URL = "video_url"
        const val EXTRA_REFERER = "referer"
        const val EXTRA_TITLE = "title"
        const val EXTRA_INCOGNITO = "incognito"
        const val EXTRA_POSITION_MS = "pos_ms"
    }
}
