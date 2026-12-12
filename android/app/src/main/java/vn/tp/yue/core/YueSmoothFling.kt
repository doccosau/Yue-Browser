package vn.tp.yue.core

import android.view.Choreographer
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.webkit.WebView
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/**
 * Momentum scrolling for a page's root scroller with an "ease up, then glide" feel.
 *
 * After a vertical flick the speed rises gently (about +12% in the first ~45 ms) and then decays
 * smoothly to a soft stop, instead of WebView's peak-at-release curve. The velocity at release is
 * kept as-is, so there is no jump where the finger lets go.
 *
 * Only takes over when the root document was the thing following the finger; flings that started
 * on an inner scroller (chat panes, code blocks, carousels, maps...) keep WebView's native fling.
 */
class YueSmoothFling(private val wv: WebView) {

    var enabled: Boolean = true

    private val density = wv.resources.displayMetrics.density
    private val config = ViewConfiguration.get(wv.context)
    private val touchSlop = config.scaledTouchSlop
    private val minFlingVelocity = config.scaledMinimumFlingVelocity * 3f
    private val maxFlingVelocity = config.scaledMaximumFlingVelocity.toFloat()
    private val stopVelocity = 18f * density

    private var tracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var downScrollY = 0
    private var multiTouch = false

    private var running = false
    private var v0 = 0f
    private var startNanos = 0L
    private var lastT = 0f
    private var carry = 0f
    private val choreographer = Choreographer.getInstance()
    private val frameCallback = Choreographer.FrameCallback { nanos -> step(nanos) }

    /** Feed every touch event of the WebView; cheap when nothing is flinging. */
    fun track(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stop()
                tracker?.recycle()
                tracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                downX = ev.x
                downY = ev.y
                downScrollY = wv.scrollY
                multiTouch = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> multiTouch = true
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> tracker?.addMovement(ev)
            MotionEvent.ACTION_CANCEL -> recycleTracker()
        }
    }

    /**
     * Call on ACTION_UP (after [track]). Returns true when the release was turned into a custom
     * fling; the caller must then consume the event. WebView receives a cancel instead of the up,
     * so its own fling never starts.
     */
    fun onRelease(ev: MotionEvent): Boolean {
        val t = tracker ?: return false
        t.computeCurrentVelocity(1000, maxFlingVelocity)
        val vy = t.getYVelocity(ev.getPointerId(ev.actionIndex))
        val vx = t.getXVelocity(ev.getPointerId(ev.actionIndex))
        recycleTracker()
        if (!enabled || multiTouch) return false
        if (abs(vy) < minFlingVelocity || abs(vy) < abs(vx) * 1.2f) return false

        // The root document must have followed the finger (content moves opposite to the finger).
        val fingerTravel = ev.y - downY
        val rootTravel = (wv.scrollY - downScrollY).toFloat()
        if (abs(fingerTravel) < touchSlop || rootTravel == 0f) return false
        if (sign(rootTravel) != -sign(fingerTravel)) return false
        if (abs(rootTravel) < abs(fingerTravel) * 0.5f) return false
        if (abs(ev.x - downX) > abs(fingerTravel)) return false

        val scrollVelocity = -vy
        if (!wv.canScrollVertically(if (scrollVelocity > 0f) 1 else -1)) return false

        val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
        wv.onTouchEvent(cancel)
        cancel.recycle()
        start(scrollVelocity)
        return true
    }

    fun stop() {
        if (!running) return
        running = false
        choreographer.removeFrameCallback(frameCallback)
    }

    private fun start(velocity: Float) {
        stop()
        v0 = velocity
        startNanos = System.nanoTime()
        lastT = 0f
        carry = 0f
        running = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun step(frameNanos: Long) {
        if (!running) return
        if (!wv.isAttachedToWindow) {
            running = false
            return
        }
        val t = ((frameNanos - startNanos).coerceAtLeast(0L)) / 1_000_000_000f
        if (t <= lastT) {
            choreographer.postFrameCallback(frameCallback)
            return
        }
        val delta = position(t) - position(lastT) + carry
        lastT = t
        val px = delta.toInt()
        carry = delta - px
        if (px != 0) {
            val before = wv.scrollY
            wv.scrollBy(0, px)
            if (wv.scrollY == before) {
                // Reached the top or bottom of the page.
                running = false
                return
            }
        }
        if (abs(velocity(t)) < stopVelocity) {
            running = false
            return
        }
        choreographer.postFrameCallback(frameCallback)
    }

    private fun recycleTracker() {
        tracker?.recycle()
        tracker = null
    }

    // v(t) = v0 * (1 + B * (1 - e^(-t/R))) * e^(-t/D) = v0 * ((1 + B) e^(-t/D) - B e^(-t/K)), K = 1 / (1/R + 1/D)
    private fun velocity(t: Float): Float =
        v0 * ((1f + BOOST) * exp(-t / DECAY_S) - BOOST * exp(-t / K_S))

    private fun position(t: Float): Float =
        v0 * ((1f + BOOST) * DECAY_S * (1f - exp(-t / DECAY_S)) - BOOST * K_S * (1f - exp(-t / K_S)))

    private companion object {
        const val BOOST = 0.8f
        const val RISE_S = 0.07f
        const val DECAY_S = 0.285f
        const val K_S = 1f / (1f / RISE_S + 1f / DECAY_S)
    }
}
