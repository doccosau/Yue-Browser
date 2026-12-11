package vn.tp.yue.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Pure Android SDK Pull-to-Refresh layout:
 * - Properly handles ACTION_DOWN & mid-drag cancellation (never freezes spinner!)
 * - Respects nested scroll state via `canStartRefresh` lambda
 */
class YueSwipeRefreshLayout(context: Context) : FrameLayout(context) {

    var canStartRefresh: () -> Boolean = { true }
    var onRefreshListener: (() -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val maxDragPx = YueTheme.dpF(context, 108f)
    private val triggerPx = YueTheme.dpF(context, 78f)
    private val discRadius = YueTheme.dpF(context, 18f)

    private var downX = 0f
    private var downY = 0f
    private var dragging = false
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

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (refreshing || ev.pointerCount > 1) {
            if (dragging) cancelDrag()
            return false
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (dy > touchSlop && dy > abs(dx) * 1.8f && canStartRefresh()) {
                    dragging = true
                    downY = ev.y
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) cancelDrag()
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.pointerCount > 1) {
            cancelDrag()
            return false
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!canStartRefresh()) {
                    cancelDrag()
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

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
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
