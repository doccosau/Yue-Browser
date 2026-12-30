package vn.tp.yue.ai

import kotlin.math.abs

/**
 * Pure-Kotlin vertical overlap detector for scrolling screenshot stitching.
 * Compares row luma signatures from the bottom of page A against the top of page B,
 * ignoring fixed status/navigation bar margins so scrolling translations do not duplicate content.
 */
object YueScrollStitch {

    data class OverlapResult(
        /** Number of rows at the top of `next` (in `next` coordinates) that duplicate the end of `prev`. */
        val cropTopRowsInNext: Int,
        /** Mean absolute luma difference (0..255) over the matched band; lower is better. */
        val mad: Float,
        /** True when the match is strong enough to safely trim during stitching. */
        val confident: Boolean
    )

    /**
     * Downsampled row-matching: [prev] and [next] are flat grayscale arrays (`0..255` stored in Byte)
     * with identical [width] (e.g. 64 px). Returns the recommended top crop in `next` coordinates.
     */
    fun findOverlap(
        prev: ByteArray,
        prevH: Int,
        next: ByteArray,
        nextH: Int,
        width: Int,
        topIgnoreFrac: Float = 0.08f,
        bottomIgnoreFrac: Float = 0.08f,
        minOverlapFrac: Float = 0.10f,
        maxOverlapFrac: Float = 0.78f,
        maxMad: Float = 14.0f
    ): OverlapResult {
        if (width <= 0 || prevH < 24 || nextH < 24 || prev.size < width * prevH || next.size < width * nextH) {
            return OverlapResult(0, 255f, false)
        }
        val prevEnd = (prevH * (1f - bottomIgnoreFrac)).toInt().coerceIn(8, prevH)
        val nextStart = (nextH * topIgnoreFrac).toInt().coerceIn(0, nextH - 8)
        val availPrev = prevEnd - (prevH * topIgnoreFrac).toInt().coerceAtLeast(0)
        val availNext = (nextH * (1f - bottomIgnoreFrac)).toInt().coerceIn(nextStart + 8, nextH) - nextStart
        val maxBand = minOf(availPrev, availNext, (minOf(prevH, nextH) * maxOverlapFrac).toInt())
        val minBand = (minOf(prevH, nextH) * minOverlapFrac).toInt().coerceAtLeast(6)
        if (maxBand < minBand) return OverlapResult(0, 255f, false)

        // Require non-flat texture in the matched band so pure white/dark margins never false-match.
        var bestBand = 0
        var bestMad = Float.MAX_VALUE
        var bestSpread = 0f

        for (band in maxBand downTo minBand) {
            val prevY0 = prevEnd - band
            val nextY0 = nextStart
            var diffSum = 0L
            var minLuma = 255
            var maxLuma = 0
            val samples = band * width
            for (dy in 0 until band) {
                val pOff = (prevY0 + dy) * width
                val nOff = (nextY0 + dy) * width
                for (x in 0 until width) {
                    val pv = prev[pOff + x].toInt() and 0xFF
                    val nv = next[nOff + x].toInt() and 0xFF
                    diffSum += abs(pv - nv)
                    if (pv < minLuma) minLuma = pv
                    if (pv > maxLuma) maxLuma = pv
                }
            }
            val mad = diffSum.toFloat() / samples.coerceAtLeast(1)
            val spread = (maxLuma - minLuma).toFloat()
            if (spread < 28f) continue
            // Slight bias toward larger overlaps when MAD is virtually identical.
            val score = mad - (band.toFloat() / maxBand.coerceAtLeast(1)) * 0.6f
            val bestScore = if (bestBand == 0) Float.MAX_VALUE else bestMad - (bestBand.toFloat() / maxBand.coerceAtLeast(1)) * 0.6f
            if (score < bestScore) {
                bestMad = mad
                bestBand = band
                bestSpread = spread
            }
        }
        val confident = bestBand >= minBand && bestMad <= maxMad && bestSpread >= 28f
        return if (confident) {
            // Trim both the ignored header bar and the matched duplicate band on `next`.
            OverlapResult(nextStart + bestBand, bestMad, true)
        } else {
            OverlapResult(0, bestMad, false)
        }
    }
}
