package vn.tp.yue.ai

import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin geometry helpers for Yue Circle to Search (CTS):
 * - Computes fit-center / fit-inside image display rect inside any View size
 * - Converts freehand lasso strokes or taps into clamped bitmap-space crop bounds
 * - Keeps zero Android framework dependencies for fast JVM unit tests
 */
object YueCtsGeometry {

    data class FRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = (right - left).coerceAtLeast(0f)
        val height: Float get() = (bottom - top).coerceAtLeast(0f)
        fun isEmpty(): Boolean = width <= 0f || height <= 0f
    }

    data class IRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = (right - left).coerceAtLeast(0)
        val height: Int get() = (bottom - top).coerceAtLeast(0)
    }

    data class Point(val x: Float, val y: Float)

    /** Fit-inside rectangle preserving bitmap aspect ratio centered within [viewW] x [viewH]. */
    fun computeFitRect(viewW: Float, viewH: Float, bmpW: Int, bmpH: Int): FRect {
        if (viewW <= 0f || viewH <= 0f || bmpW <= 0 || bmpH <= 0) return FRect(0f, 0f, 0f, 0f)
        val scale = min(viewW / bmpW.toFloat(), viewH / bmpH.toFloat())
        val dw = bmpW * scale
        val dh = bmpH * scale
        val left = (viewW - dw) * 0.5f
        val top = (viewH - dh) * 0.5f
        return FRect(left, top, left + dw, top + dh)
    }

    /**
     * Converts a freehand stroke (in view coordinates) into a normalized padded bounding rect
     * clipped to [displayRect]. A tiny tap expands to a helpful square around the tap point.
     */
    fun strokeToViewBox(
        points: List<Point>,
        displayRect: FRect,
        padPx: Float = 12f,
        tapHalfSizePx: Float = 64f,
        minSidePx: Float = 44f
    ): FRect? {
        if (points.isEmpty() || displayRect.isEmpty()) return null
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (p in points) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        val rawW = maxX - minX
        val rawH = maxY - minY
        var l: Float
        var t: Float
        var r: Float
        var b: Float
        if (rawW < 18f && rawH < 18f) {
            val cx = ((minX + maxX) * 0.5f).coerceIn(displayRect.left, displayRect.right)
            val cy = ((minY + maxY) * 0.5f).coerceIn(displayRect.top, displayRect.bottom)
            l = cx - tapHalfSizePx
            t = cy - tapHalfSizePx
            r = cx + tapHalfSizePx
            b = cy + tapHalfSizePx
        } else {
            l = minX - padPx
            t = minY - padPx
            r = maxX + padPx
            b = maxY + padPx
            if (r - l < minSidePx) {
                val mid = (l + r) * 0.5f
                l = mid - minSidePx * 0.5f
                r = mid + minSidePx * 0.5f
            }
            if (b - t < minSidePx) {
                val mid = (t + b) * 0.5f
                t = mid - minSidePx * 0.5f
                b = mid + minSidePx * 0.5f
            }
        }
        l = l.coerceIn(displayRect.left, displayRect.right)
        t = t.coerceIn(displayRect.top, displayRect.bottom)
        r = r.coerceIn(displayRect.left, displayRect.right)
        b = b.coerceIn(displayRect.top, displayRect.bottom)
        return if (r - l >= 12f && b - t >= 12f) FRect(l, t, r, b) else null
    }

    /** Maps a view-space box inside [displayRect] to clamped bitmap pixel coordinates. */
    fun viewBoxToBitmapRect(viewBox: FRect, displayRect: FRect, bmpW: Int, bmpH: Int): IRect {
        if (viewBox.isEmpty() || displayRect.isEmpty() || bmpW <= 0 || bmpH <= 0) {
            return IRect(0, 0, max(1, bmpW), max(1, bmpH))
        }
        val sx = bmpW.toFloat() / displayRect.width
        val sy = bmpH.toFloat() / displayRect.height
        val l = ((viewBox.left - displayRect.left) * sx).toInt().coerceIn(0, max(0, bmpW - 1))
        val t = ((viewBox.top - displayRect.top) * sy).toInt().coerceIn(0, max(0, bmpH - 1))
        val r = ((viewBox.right - displayRect.left) * sx).toInt().coerceIn(l + 1, max(1, bmpW))
        val b = ((viewBox.bottom - displayRect.top) * sy).toInt().coerceIn(t + 1, max(1, bmpH))
        return IRect(l, t, r, b)
    }

    /** Computes median RGB from sampled perimeter ARGB colors (resistant to text/icon edge outliers). */
    fun medianColor(samples: IntArray, fallback: Int = 0xFF1A1F29.toInt()): Int {
        if (samples.isEmpty()) return fallback
        val sorted = samples.sortedWith { a, b ->
            val la = ((a shr 16) and 0xFF) * 77 + ((a shr 8) and 0xFF) * 150 + (a and 0xFF) * 29
            val lb = ((b shr 16) and 0xFF) * 77 + ((b shr 8) and 0xFF) * 150 + (b and 0xFF) * 29
            la.compareTo(lb)
        }
        return sorted[sorted.size / 2]
    }

    /** Picks dark or light ink maximizing contrast against an opaque ARGB background color. */
    fun highContrastTextColor(bgColor: Int): Int {
        val r = (bgColor shr 16) and 0xFF
        val g = (bgColor shr 8) and 0xFF
        val b = bgColor and 0xFF
        val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        return if (lum > 0.54f) 0xFF0F172A.toInt() else 0xFFF8FAFC.toInt()
    }
}
