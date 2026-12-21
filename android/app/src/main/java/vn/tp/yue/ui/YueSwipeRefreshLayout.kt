package vn.tp.yue.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.Build
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Pure Android SDK Pull-to-Refresh layout:
 * - Properly handles ACTION_DOWN & mid-drag cancellation (never freezes spinner!)
 * - Respects nested scroll state via `canStartRefresh` lambda
 */
class YueSwipeRefreshLayout(context: Context) : FrameLayout(context), GlassBackdropSource {

    var canStartRefresh: () -> Boolean = { true }
    var onRefreshListener: (() -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val maxDragPx = YueTheme.dpF(context, 108f)
    private val triggerPx = YueTheme.dpF(context, 78f)
    private val discRadius = YueTheme.dpF(context, 18f)

    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var downAllowed = false
    private var disallowByChild = false
    private var offsetPx = 0f
    private var refreshing = false
    private var spinAngle = 0f
    private var settleAnim: ValueAnimator? = null

    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val discStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = YueTheme.dpF(context, 1f)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = YueTheme.dpF(context, 2.4f)
        strokeCap = Paint.Cap.ROUND
    }
    private val arcRect = RectF()
    private val sourceNode: RenderNode? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) RenderNode("yue-glass-source") else null

    override fun getGlassSourceNode(): RenderNode? =
        if (sourceNode != null && sourceNode.hasDisplayList()) sourceNode else null

    init {
        setWillNotDraw(false)
    }

    fun applyPalette(palette: YueTheme.Palette) {
        discPaint.color = palette.surface
        discStrokePaint.color = palette.divider
        ringPaint.color = palette.accent
        invalidate()
    }

    fun setRefreshing(active: Boolean) {
        if (refreshing == active) return
        refreshing = active
        if (!active) animateTo(0f)
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        disallowByChild = disallowIntercept
        if (disallowIntercept && dragging) {
            cancelDrag()
        }
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (refreshing || ev.pointerCount > 1) {
            if (dragging) cancelDrag()
            downAllowed = false
            return false
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
                disallowByChild = false
                downAllowed = canStartRefresh()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!downAllowed || disallowByChild) return false
                val dx = ev.x - downX
                val dy = ev.y - downY
                // Once the user scrolls down into content during this gesture, never hijack the
                // reverse swipe back up into a page reload.
                if (dy < -touchSlop) {
                    downAllowed = false
                    return false
                }
                if (dy > touchSlop && dy > abs(dx) * 1.8f) {
                    if (!canStartRefresh()) {
                        downAllowed = false
                        return false
                    }
                    dragging = true
                    downY = ev.y
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                downAllowed = false
                disallowByChild = false
                if (dragging) cancelDrag()
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.pointerCount > 1) {
            cancelDrag()
            downAllowed = false
            return false
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                downAllowed = canStartRefresh()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!downAllowed || !canStartRefresh()) {
                    cancelDrag()
                    downAllowed = false
                    return false
                }
                val dy = (ev.y - downY).coerceAtLeast(0f)
                if (!dragging && dy > touchSlop) {
                    dragging = true
                }
                if (dragging) {
                    offsetPx = (dy * 0.48f).coerceIn(0f, maxDragPx)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                downAllowed = false
                disallowByChild = false
                if (dragging && offsetPx >= triggerPx) {
                    dragging = false
                    refreshing = true
                    animateTo(triggerPx * 0.65f)
                    onRefreshListener?.invoke()
                } else {
                    cancelDrag()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                downAllowed = false
                disallowByChild = false
                cancelDrag()
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun cancelDrag() {
        dragging = false
        animateTo(0f)
    }

    private fun animateTo(target: Float) {
        settleAnim?.cancel()
        settleAnim = ValueAnimator.ofFloat(offsetPx, target).apply {
            duration = 160L
            addUpdateListener {
                offsetPx = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun hasVisibleWebView(v: android.view.View, depth: Int = 0): Boolean {
        if (v.visibility != android.view.View.VISIBLE) return false
        if (v is android.webkit.WebView) return true
        if (depth >= 4 || v !is android.view.ViewGroup) return false
        for (i in 0 until v.childCount) {
            if (hasVisibleWebView(v.getChildAt(i), depth + 1)) return true
        }
        return false
    }

    override fun dispatchDraw(canvas: Canvas) {
        val useGlassSource = sourceNode != null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            canvas.isHardwareAccelerated &&
            YueThemeEngine.activeSkin(context)?.honorLiquidGlass == true &&
            HonorLiquidGlassCompat.shouldUseLiveBackdrop(context) &&
            width > 0 && height > 0 &&
            !hasVisibleWebView(this)
        if (useGlassSource && sourceNode != null) {
            sourceNode.setPosition(0, 0, width, height)
            val rec = sourceNode.beginRecording(width, height)
            try {
                super.dispatchDraw(rec)
            } finally {
                sourceNode.endRecording()
            }
            canvas.drawRenderNode(sourceNode)
        } else {
            super.dispatchDraw(canvas)
        }
        if (offsetPx <= 1f && !refreshing) return
        val cx = width * 0.5f
        val cy = offsetPx - discRadius + YueTheme.dpF(context, 12f)
        canvas.drawCircle(cx, cy, discRadius, discPaint)
        canvas.drawCircle(cx, cy, discRadius, discStrokePaint)
        val r = discRadius * 0.5f
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        val sweep = ((offsetPx / triggerPx).coerceIn(0f, 1f)) * 280f
        if (refreshing) {
            spinAngle = (spinAngle + 12f) % 360f
            canvas.drawArc(arcRect, -90f + spinAngle, 260f, false, ringPaint)
            postInvalidateOnAnimation()
        } else {
            canvas.drawArc(arcRect, -90f, sweep.coerceAtLeast(45f), false, ringPaint)
        }
    }
}
