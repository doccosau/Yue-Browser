package vn.tp.yue.core

import android.os.Build
import android.view.View
import android.view.WindowInsets

/**
 * Clean Edge-to-Edge WindowInsets handler (API 24-36):
 * - Handles status/nav bars + landscape display cutouts on API 28-29
 * - Avoids double IME padding when Activity uses adjustResize on API 24-34
 * - Zero phantom top padding in immersive fullscreen mode
 */
object WindowInsetsControllerCompat {
    fun applySystemInsets(
        target: View,
        applyTop: Boolean = true,
        applyBottom: Boolean = true,
        applyHorizontalCutouts: Boolean = true
    ) {
        val baseL = target.paddingLeft
        val baseT = target.paddingTop
        val baseR = target.paddingRight
        val baseB = target.paddingBottom

        target.setOnApplyWindowInsetsListener { v, insets ->
            val top: Int
            val bottom: Int
            val left: Int
            val right: Int

            if (Build.VERSION.SDK_INT >= 30) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                top = if (applyTop) sys.top else 0
                // On API 35+ edge-to-edge is enforced so IME bottom must be applied explicitly
                val effectiveBottom = if (Build.VERSION.SDK_INT >= 35) maxOf(sys.bottom, ime.bottom) else sys.bottom
                bottom = if (applyBottom) effectiveBottom else 0
                left = if (applyHorizontalCutouts) sys.left else 0
                right = if (applyHorizontalCutouts) sys.right else 0
            } else {
                @Suppress("DEPRECATION")
                var t = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                val b = insets.systemWindowInsetBottom
                @Suppress("DEPRECATION")
                var l = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                var r = insets.systemWindowInsetRight
                if (Build.VERSION.SDK_INT >= 28) {
                    insets.displayCutout?.let { dc ->
                        t = maxOf(t, dc.safeInsetTop)
                        l = maxOf(l, dc.safeInsetLeft)
                        r = maxOf(r, dc.safeInsetRight)
                    }
                }
                top = if (applyTop) t else 0
                bottom = if (applyBottom) b else 0
                left = if (applyHorizontalCutouts) l else 0
                right = if (applyHorizontalCutouts) r else 0
            }

            v.setPadding(baseL + left, baseT + top, baseR + right, baseB + bottom)
            insets
        }
        target.requestApplyInsets()
    }
}
