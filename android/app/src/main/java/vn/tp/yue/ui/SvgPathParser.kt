package vn.tp.yue.ui

import android.graphics.Path
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * W3C SVG 1.1 path parser (M/m, L/l, H/h, V/v, C/c, S/s, Q/q, T/t, A/a, Z/z).
 * Fixes malformed exponent crash (`hasExp` guard) and supports compact arc flags (`01`/`10`).
 */
object SvgPathParser {
    fun parseToPath(d: String, scale: Float = 1f): Path {
        val path = Path()
        val n = d.length
        var i = 0
        var cmd = '\u0000'
        var cx = 0f
        var cy = 0f
        var sx = 0f
        var sy = 0f
        var lastCtrlX = 0f
        var lastCtrlY = 0f
        var prevCmd = '\u0000'

        fun skipSep() {
            while (i < n && (d[i] <= ' ' || d[i] == ',')) i++
        }

        fun hasNumber(): Boolean {
            skipSep()
            if (i >= n) return false
            val c = d[i]
            return c in '0'..'9' || c == '-' || c == '+' || c == '.'
        }

        fun readFloat(): Float {
            skipSep()
            val start = i
            if (i < n && (d[i] == '+' || d[i] == '-')) i++
            var hasDot = false
            var hasExp = false
            while (i < n) {
                val c = d[i]
                when {
                    c in '0'..'9' -> i++
                    c == '.' && !hasDot && !hasExp -> {
                        hasDot = true
                        i++
                    }
                    (c == 'e' || c == 'E') && !hasExp && i > start -> {
                        hasExp = true
                        i++
                        if (i < n && (d[i] == '+' || d[i] == '-')) i++
                    }
                    else -> break
                }
            }
            if (i == start) return 0f
            return d.substring(start, i).toFloatOrNull() ?: 0f
        }

        fun readFlag(): Boolean {
            skipSep()
            if (i >= n) return false
            val c = d[i]
            if (c == '0' || c == '1') {
                i++
                return c == '1'
            }
            return readFloat() != 0f
        }

        while (i < n) {
            skipSep()
            if (i >= n) break
            val ch = d[i]
            if (ch in 'A'..'Z' || ch in 'a'..'z') {
                cmd = ch
                i++
            } else if (cmd == '\u0000') {
                i++
                continue
            }

            when (cmd) {
                'M', 'm' -> {
                    val x = readFloat()
                    val y = readFloat()
                    if (cmd == 'm') {
                        cx += x
                        cy += y
                    } else {
                        cx = x
                        cy = y
                    }
                    sx = cx
                    sy = cy
                    path.moveTo(cx * scale, cy * scale)
                    prevCmd = cmd
                    cmd = if (cmd == 'm') 'l' else 'L'
                }
                'L', 'l' -> {
                    val x = readFloat()
                    val y = readFloat()
                    if (cmd == 'l') {
                        cx += x
                        cy += y
                    } else {
                        cx = x
                        cy = y
                    }
                    path.lineTo(cx * scale, cy * scale)
                    prevCmd = cmd
                }
                'H', 'h' -> {
                    val x = readFloat()
                    cx = if (cmd == 'h') cx + x else x
                    path.lineTo(cx * scale, cy * scale)
                    prevCmd = cmd
                }
                'V', 'v' -> {
                    val y = readFloat()
                    cy = if (cmd == 'v') cy + y else y
                    path.lineTo(cx * scale, cy * scale)
                    prevCmd = cmd
                }
                'C', 'c' -> {
                    var x1 = readFloat()
                    var y1 = readFloat()
                    var x2 = readFloat()
                    var y2 = readFloat()
                    var x = readFloat()
                    var y = readFloat()
                    if (cmd == 'c') {
                        x1 += cx; y1 += cy; x2 += cx; y2 += cy; x += cx; y += cy
                    }
                    path.cubicTo(x1 * scale, y1 * scale, x2 * scale, y2 * scale, x * scale, y * scale)
                    lastCtrlX = x2
                    lastCtrlY = y2
                    cx = x
                    cy = y
                    prevCmd = cmd
                }
                'S', 's' -> {
                    val x1 = if (prevCmd == 'C' || prevCmd == 'c' || prevCmd == 'S' || prevCmd == 's') 2f * cx - lastCtrlX else cx
                    val y1 = if (prevCmd == 'C' || prevCmd == 'c' || prevCmd == 'S' || prevCmd == 's') 2f * cy - lastCtrlY else cy
                    var x2 = readFloat()
                    var y2 = readFloat()
                    var x = readFloat()
                    var y = readFloat()
                    if (cmd == 's') {
                        x2 += cx; y2 += cy; x += cx; y += cy
                    }
                    path.cubicTo(x1 * scale, y1 * scale, x2 * scale, y2 * scale, x * scale, y * scale)
                    lastCtrlX = x2
                    lastCtrlY = y2
                    cx = x
                    cy = y
                    prevCmd = cmd
                }
                'Q', 'q' -> {
                    var x1 = readFloat()
                    var y1 = readFloat()
                    var x = readFloat()
                    var y = readFloat()
                    if (cmd == 'q') {
                        x1 += cx; y1 += cy; x += cx; y += cy
                    }
                    path.quadTo(x1 * scale, y1 * scale, x * scale, y * scale)
                    lastCtrlX = x1
                    lastCtrlY = y1
                    cx = x
                    cy = y
                    prevCmd = cmd
                }
                'T', 't' -> {
                    val x1 = if (prevCmd == 'Q' || prevCmd == 'q' || prevCmd == 'T' || prevCmd == 't') 2f * cx - lastCtrlX else cx
                    val y1 = if (prevCmd == 'Q' || prevCmd == 'q' || prevCmd == 'T' || prevCmd == 't') 2f * cy - lastCtrlY else cy
                    var x = readFloat()
                    var y = readFloat()
                    if (cmd == 't') {
                        x += cx; y += cy
                    }
                    path.quadTo(x1 * scale, y1 * scale, x * scale, y * scale)
                    lastCtrlX = x1
                    lastCtrlY = y1
                    cx = x
                    cy = y
                    prevCmd = cmd
                }
                'A', 'a' -> {
                    val rx = readFloat()
                    val ry = readFloat()
                    val rot = readFloat()
                    val largeArc = readFlag()
                    val sweep = readFlag()
                    var x = readFloat()
                    var y = readFloat()
                    if (cmd == 'a') {
                        x += cx; y += cy
                    }
                    arcToCubic(path, cx, cy, x, y, rx, ry, rot, largeArc, sweep, scale)
                    cx = x
                    cy = y
                    prevCmd = cmd
                }
                'Z', 'z' -> {
                    path.close()
                    cx = sx
                    cy = sy
                    prevCmd = cmd
                    cmd = '\u0000'
                }
                else -> {
                    cmd = '\u0000'
                }
            }
            if (cmd != '\u0000' && !hasNumber()) {
                cmd = '\u0000'
            }
        }
        return path
    }

    private fun arcToCubic(
        path: Path, x0: Float, y0: Float, x: Float, y: Float,
        rxIn: Float, ryIn: Float, angleDeg: Float, largeArc: Boolean, sweep: Boolean, scale: Float
    ) {
        if (x0 == x && y0 == y) return
        var rx = abs(rxIn).toDouble()
        var ry = abs(ryIn).toDouble()
        if (rx < 1e-6 || ry < 1e-6) {
            path.lineTo(x * scale, y * scale)
            return
        }
        val phi = Math.toRadians(angleDeg.toDouble())
        val cosP = cos(phi)
        val sinP = sin(phi)
        val dx2 = (x0 - x) * 0.5
        val dy2 = (y0 - y) * 0.5
        val x1p = cosP * dx2 + sinP * dy2
        val y1p = -sinP * dx2 + cosP * dy2
        val lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
        if (lambda > 1.0) {
            val s = sqrt(lambda)
            rx *= s
            ry *= s
        }
        val num = (rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p).coerceAtLeast(0.0)
        val den = rx * rx * y1p * y1p + ry * ry * x1p * x1p
        val coef = (if (largeArc == sweep) -1.0 else 1.0) * if (den > 1e-12) sqrt(num / den) else 0.0
        val cxp = coef * (rx * y1p / ry)
        val cyp = coef * (-ry * x1p / rx)
        val cx = cosP * cxp - sinP * cyp + (x0 + x) * 0.5
        val cy = sinP * cxp + cosP * cyp + (y0 + y) * 0.5

        fun vecAngle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
            val dot = ux * vx + uy * vy
            val cross = ux * vy - uy * vx
            return atan2(cross, dot)
        }

        val ux = (x1p - cxp) / rx
        val uy = (y1p - cyp) / ry
        val vx = (-x1p - cxp) / rx
        val vy = (-y1p - cyp) / ry
        val theta1 = vecAngle(1.0, 0.0, ux, uy)
        var dTheta = vecAngle(ux, uy, vx, vy)
        if (!sweep && dTheta > 0) dTheta -= 2.0 * Math.PI
        if (sweep && dTheta < 0) dTheta += 2.0 * Math.PI

        val segs = ceil(abs(dTheta) / (Math.PI / 2.0)).toInt().coerceAtLeast(1)
        val delta = dTheta / segs
        val alpha = sin(delta) * (sqrt(4.0 + 3.0 * Math.tan(delta / 2.0) * Math.tan(delta / 2.0)) - 1.0) / 3.0
        var t1 = theta1
        for (k in 0 until segs) {
            val t2 = t1 + delta
            val cos1 = cos(t1); val sin1 = sin(t1)
            val cos2 = cos(t2); val sin2 = sin(t2)
            val p1x = cos1 - alpha * sin1; val p1y = sin1 + alpha * cos1
            val p2x = cos2 + alpha * sin2; val p2y = sin2 - alpha * cos2
            fun mapX(px: Double, py: Double) = (cx + cosP * rx * px - sinP * ry * py).toFloat() * scale
            fun mapY(px: Double, py: Double) = (cy + sinP * rx * px + cosP * ry * py).toFloat() * scale
            path.cubicTo(mapX(p1x, p1y), mapY(p1x, p1y), mapX(p2x, p2y), mapY(p2x, p2y), mapX(cos2, sin2), mapY(cos2, sin2))
            t1 = t2
        }
    }
}
