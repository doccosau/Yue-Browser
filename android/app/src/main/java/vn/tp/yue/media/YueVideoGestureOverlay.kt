package vn.tp.yue.media

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.media.AudioManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.ui.YueTheme
import kotlin.math.abs

/**
 * Translucent Fullscreen Video Swipe HUD container:
 * - Left vertical swipe: screen brightness
 * - Right vertical swipe: media volume
 * - Center horizontal swipe: seek +- seconds
 * Zero interference with taps or native player scrubbers.
 */
class YueVideoGestureOverlay(
    private val activity: Activity,
    private val onSeekBySeconds: (Int) -> Unit
) : FrameLayout(activity) {

    var gesturesEnabled = true

    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop.coerceAtLeast(YueTheme.dp(activity, 14f))
    private val hudTv: TextView = YueTheme.text(activity, "", 15f, Color.WHITE, medium = true).apply {
        gravity = Gravity.CENTER
        background = YueTheme.rounded(Color.parseColor("#B8121418"), 20f, activity)
        setPadding(YueTheme.dp(activity, 18f), YueTheme.dp(activity, 10f), YueTheme.dp(activity, 18f), YueTheme.dp(activity, 10f))
        visibility = GONE
    }

    private enum class Mode { NONE, BRIGHTNESS, VOLUME, SEEK }

    private var mode = Mode.NONE
    private var startX = 0f
    private var startY = 0f
    private var startBrightness = 0.5f
    private var startVolume = 0
    private var maxVolume = 15
    private var pendingSeekSec = 0
    private val audioMgr = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val hideHudRunnable = Runnable { hudTv.visibility = GONE }

    private fun ensureHudOnTop() {
        if (hudTv.parent !== this) {
            (hudTv.parent as? android.view.ViewGroup)?.removeView(hudTv)
            addView(hudTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        } else {
            hudTv.bringToFront()
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!gesturesEnabled) return false
        if (ev.pointerCount > 1) {
            mode = Mode.NONE
            return false
        }
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mode = Mode.NONE
                startX = ev.x
                startY = ev.y
                pendingSeekSec = 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (detectAndStartGesture(ev, w, h)) return true
            }
        }
        return false
    }

    private fun detectAndStartGesture(ev: MotionEvent, w: Int, h: Int): Boolean {
        val safeBand = startY in (h * 0.14f)..(h * 0.84f) && startX in (w * 0.07f)..(w * 0.93f)
        if (!safeBand) return false
        val dx = ev.x - startX
        val dy = ev.y - startY
        if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.5f) {
            mode = Mode.SEEK
            return true
        }
        if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.5f) {
            mode = if (startX < w * 0.5f) Mode.BRIGHTNESS else Mode.VOLUME
            if (mode == Mode.BRIGHTNESS) {
                val b = activity.window.attributes.screenBrightness
                startBrightness = if (b < 0f) 0.5f else b.coerceIn(0.05f, 1f)
            } else {
                maxVolume = audioMgr?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                startVolume = audioMgr?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 5
            }
            return true
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!gesturesEnabled || ev.pointerCount > 1) {
            mode = Mode.NONE
            return false
        }
        val h = height.coerceAtLeast(1).toFloat()
        val w = width.coerceAtLeast(1).toFloat()
        if (mode == Mode.NONE) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = ev.x
                    startY = ev.y
                    pendingSeekSec = 0
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!detectAndStartGesture(ev, width.coerceAtLeast(1), height.coerceAtLeast(1))) {
                        return true
                    }
                }
                else -> return super.onTouchEvent(ev)
            }
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                ensureHudOnTop()
                removeCallbacks(hideHudRunnable)
                when (mode) {
                    Mode.BRIGHTNESS -> {
                        val delta = (startY - ev.y) / (h * 0.65f)
                        val next = (startBrightness + delta).coerceIn(0.04f, 1f)
                        val lp = activity.window.attributes
                        lp.screenBrightness = next
                        activity.window.attributes = lp
                        showHud("${activity.getString(R.string.hud_brightness)} ${(next * 100).toInt()}%")
                    }
                    Mode.VOLUME -> {
                        val delta = (startY - ev.y) / (h * 0.6f)
                        val nextVol = (startVolume + delta * maxVolume).toInt().coerceIn(0, maxVolume)
                        audioMgr?.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                        val pct = ((nextVol * 100f) / maxVolume).toInt()
                        showHud("${activity.getString(R.string.hud_volume)} $pct%")
                    }
                    Mode.SEEK -> {
                        val dx = ev.x - startX
                        pendingSeekSec = ((dx / w) * 60f).toInt().coerceIn(-90, 90)
                        val sign = if (pendingSeekSec >= 0) "+" else ""
                        showHud("$sign${pendingSeekSec}s")
                    }
                    Mode.NONE -> {}
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.SEEK && pendingSeekSec != 0 && ev.actionMasked == MotionEvent.ACTION_UP) {
                    onSeekBySeconds(pendingSeekSec)
                }
                mode = Mode.NONE
                postDelayed(hideHudRunnable, 650L)
            }
        }
        return true
    }

    private fun showHud(text: String) {
        hudTv.text = text
        hudTv.visibility = VISIBLE
    }
}
