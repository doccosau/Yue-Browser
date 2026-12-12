package vn.tp.yue.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Pure Hardware-Accelerated SVG Vector Illustration & Layout Wireframe Engine (0 KB PNG bloat!):
 * - Renders live theme-aware Mini Smartphone Wireframes for all 6 Browser UI Layout presets
 * - Renders cohesive Tịch Phong × Lunar × MagicOS 11 SVG Hero Illustrations for every Settings
 *   sub-page and empty state sheet.
 */
object YueIllustrations {

    enum class HeroType {
        APPEARANCE,
        NEW_TAB,
        GESTURES,
        BROWSING,
        LANGUAGE,
        PRIVACY,
        MEDIA,
        STORAGE,
        SHIELDS,
        DNS,
        EXTENSIONS,
        PASSWORDS,
        BOOKMARKS,
        HISTORY,
        DOWNLOADS,
        SOURCE,
        READER
    }

    /**
     * Draws a crisp live-colored Mini Smartphone SVG Wireframe illustrating the exact bar/tab
     * anatomy of each of the 6 BrowserLayoutPresets.
     */
    fun layoutWireframe(
        ctx: Context,
        preset: BrowserLayoutPreset,
        palette: YueTheme.Palette,
        selected: Boolean
    ): Drawable {
        val wPx = YueTheme.dp(ctx, 64f)
        val hPx = YueTheme.dp(ctx, 92f)
        val rPhone = YueTheme.dpF(ctx, 11f)
        val rPill = YueTheme.dpF(ctx, 4f)
        val strokeW = YueTheme.dpF(ctx, if (selected) 1.8f else 1.1f)
        val pad = YueTheme.dpF(ctx, 4.5f)

        val shellBg = palette.bg
        val frameStroke = if (selected) palette.accent else palette.divider
        val barFill = if (selected) palette.accent else palette.textSecondary
        val barSoft = if (selected) palette.accentSoft else palette.pillBg
        val contentLine = YueTheme.withAlpha(palette.textSecondary, if (palette.isDark) 55 else 42)
        val accentTint = YueTheme.withAlpha(palette.accent, if (selected) 235 else 155)

        return object : Drawable() {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
            }
            private val rect = RectF()

            override fun draw(canvas: Canvas) {
                val b = bounds
                val ox = b.left + (b.width() - wPx) * 0.5f
                val oy = b.top + (b.height() - hPx) * 0.5f
                val w = wPx.toFloat()
                val h = hPx.toFloat()

                canvas.save()
                canvas.translate(ox, oy)

                // 1. Phone body shell
                rect.set(strokeW, strokeW, w - strokeW, h - strokeW)
                fillPaint.color = shellBg
                canvas.drawRoundRect(rect, rPhone, rPhone, fillPaint)
                strokePaint.color = frameStroke
                canvas.drawRoundRect(rect, rPhone, rPhone, strokePaint)

                // Subtle status notch dot
                fillPaint.color = contentLine
                canvas.drawCircle(w * 0.5f, pad + YueTheme.dpF(ctx, 2.5f), YueTheme.dpF(ctx, 1.5f), fillPaint)

                // Helper to draw subtle mock page content lines
                fun drawContentLines(topY: Float) {
                    fillPaint.color = contentLine
                    rect.set(pad * 2.2f, topY, w * 0.68f, topY + YueTheme.dpF(ctx, 3.5f))
                    canvas.drawRoundRect(rect, 3f, 3f, fillPaint)
                    rect.set(pad * 2.2f, topY + YueTheme.dpF(ctx, 7f), w - pad * 2.2f, topY + YueTheme.dpF(ctx, 10f))
                    canvas.drawRoundRect(rect, 3f, 3f, fillPaint)
                    rect.set(pad * 2.2f, topY + YueTheme.dpF(ctx, 13.5f), w * 0.80f, topY + YueTheme.dpF(ctx, 16.5f))
                    canvas.drawRoundRect(rect, 3f, 3f, fillPaint)
                }

                // Helper to draw omnibox pill bar
                fun drawBar(y: Float, barH: Float, floating: Boolean, showShield: Boolean = false, fullWidthPill: Boolean = false) {
                    val inset = if (floating) pad * 2.0f else pad * 1.15f
                    rect.set(inset, y, w - inset, y + barH)
                    fillPaint.color = if (floating) barFill else barSoft
                    canvas.drawRoundRect(rect, if (floating) barH * 0.5f else rPill, if (floating) barH * 0.5f else rPill, fillPaint)
                    if (!floating) {
                        // Inner address pill
                        fillPaint.color = accentTint
                        val pillInset = inset + YueTheme.dpF(ctx, if (fullWidthPill) 3f else 7f)
                        rect.set(pillInset, y + YueTheme.dpF(ctx, 2.5f), w - pillInset, y + barH - YueTheme.dpF(ctx, 2.5f))
                        canvas.drawRoundRect(rect, barH * 0.4f, barH * 0.4f, fillPaint)
                    }
                    if (showShield) {
                        fillPaint.color = if (selected) YueTheme.contrastOn(palette.accent) else palette.accent
                        canvas.drawCircle(inset + YueTheme.dpF(ctx, if (fullWidthPill) 7f else 11f), y + barH * 0.5f, YueTheme.dpF(ctx, 1.8f), fillPaint)
                    }
                }

                val barH = YueTheme.dpF(ctx, 11f)
                val topY = pad + YueTheme.dpF(ctx, 7f)
                val botY = h - pad - barH - YueTheme.dpF(ctx, 2.5f)

                when (preset) {
                    BrowserLayoutPreset.VIA_CLASSIC -> {
                        drawContentLines(topY + YueTheme.dpF(ctx, 12f))
                        drawBar(botY, barH, floating = false)
                    }
                    BrowserLayoutPreset.CHROME_MODERN -> {
                        drawBar(topY, barH, floating = false)
                        drawContentLines(topY + barH + YueTheme.dpF(ctx, 12f))
                    }
                    BrowserLayoutPreset.BRAVE_COMPACT -> {
                        drawBar(topY, barH, floating = false, showShield = true, fullWidthPill = true)
                        drawContentLines(topY + barH + YueTheme.dpF(ctx, 10f))
                        // 5-icon bottom nav strip
                        fillPaint.color = barSoft
                        rect.set(pad * 1.15f, botY + YueTheme.dpF(ctx, 2f), w - pad * 1.15f, botY + barH)
                        canvas.drawRoundRect(rect, rPill, rPill, fillPaint)
                        fillPaint.color = accentTint
                        val dotY = botY + YueTheme.dpF(ctx, 6.5f)
                        for (k in 0..4) {
                            val dotX = pad * 2.3f + k * ((w - pad * 4.6f) / 4f)
                            canvas.drawCircle(dotX, dotY, YueTheme.dpF(ctx, 1.4f), fillPaint)
                        }
                    }
                    BrowserLayoutPreset.FIREFOX_CLEAN -> {
                        // Two-row bottom cluster: Omnibox above + 5-button nav below, clean top!
                        drawContentLines(topY + YueTheme.dpF(ctx, 10f))
                        val navH = YueTheme.dpF(ctx, 8.5f)
                        val navY = h - pad - navH - YueTheme.dpF(ctx, 2f)
                        val addrY = navY - barH - YueTheme.dpF(ctx, 2.5f)
                        drawBar(addrY, barH, floating = false, fullWidthPill = true)
                        fillPaint.color = barSoft
                        rect.set(pad * 1.15f, navY, w - pad * 1.15f, navY + navH)
                        canvas.drawRoundRect(rect, rPill, rPill, fillPaint)
                        fillPaint.color = accentTint
                        val dotY = navY + navH * 0.5f
                        for (k in 0..4) {
                            val dotX = pad * 2.3f + k * ((w - pad * 4.6f) / 4f)
                            canvas.drawCircle(dotX, dotY, YueTheme.dpF(ctx, 1.35f), fillPaint)
                        }
                    }
                    BrowserLayoutPreset.VIVALDI_TABS -> {
                        // Top horizontal tab chips strip
                        val chipY = topY
                        val chipH = YueTheme.dpF(ctx, 6.5f)
                        fillPaint.color = accentTint
                        rect.set(pad * 1.3f, chipY, w * 0.48f, chipY + chipH)
                        canvas.drawRoundRect(rect, 4f, 4f, fillPaint)
                        fillPaint.color = barSoft
                        rect.set(w * 0.52f, chipY, w - pad * 1.3f, chipY + chipH)
                        canvas.drawRoundRect(rect, 4f, 4f, fillPaint)
                        drawBar(chipY + chipH + YueTheme.dpF(ctx, 2.5f), barH, floating = false)
                        drawContentLines(chipY + chipH + barH + YueTheme.dpF(ctx, 10f))
                    }
                    BrowserLayoutPreset.TICH_PHONG_ZEN -> {
                        drawContentLines(topY + YueTheme.dpF(ctx, 14f))
                        // Floating rounded dock capsule
                        drawBar(botY - YueTheme.dpF(ctx, 2f), barH - YueTheme.dpF(ctx, 1f), floating = true)
                    }
                }

                canvas.restore()
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: ColorFilter?) {}
            override fun getIntrinsicWidth(): Int = wPx
            override fun getIntrinsicHeight(): Int = hPx
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    /**
     * Draws a crisp live-colored Mini Smartphone SVG Wireframe illustrating the 4 Tab Switcher modes:
     * 0 = 2-column grid, 1 = vertical cards, 2 = horizontal deck, 3 = compact list.
     */
    fun tabViewWireframe(
        ctx: Context,
        mode: Int,
        palette: YueTheme.Palette,
        selected: Boolean
    ): Drawable {
        val wPx = YueTheme.dp(ctx, 64f)
        val hPx = YueTheme.dp(ctx, 92f)
        val rPhone = YueTheme.dpF(ctx, 11f)
        val strokeW = YueTheme.dpF(ctx, if (selected) 1.8f else 1.1f)
        val pad = YueTheme.dpF(ctx, 4.5f)

        val shellBg = palette.bg
        val frameStroke = if (selected) palette.accent else palette.divider
        val cardFill = palette.surface
        val headerAccent = YueTheme.withAlpha(palette.accent, if (selected) 235 else 155)
        val softFill = if (selected) palette.accentSoft else palette.pillBg
        val lineCol = YueTheme.withAlpha(palette.textSecondary, if (palette.isDark) 70 else 55)

        return object : Drawable() {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
            }
            private val rect = RectF()

            override fun draw(canvas: Canvas) {
                val b = bounds
                val ox = b.left + (b.width() - wPx) * 0.5f
                val oy = b.top + (b.height() - hPx) * 0.5f
                val w = wPx.toFloat()
                val h = hPx.toFloat()
                canvas.save()
                canvas.translate(ox, oy)

                rect.set(strokeW, strokeW, w - strokeW, h - strokeW)
                fillPaint.color = shellBg
                canvas.drawRoundRect(rect, rPhone, rPhone, fillPaint)
                strokePaint.color = frameStroke
                canvas.drawRoundRect(rect, rPhone, rPhone, strokePaint)

                // Segmented Normal/Incognito pill at top
                val topY = pad + YueTheme.dpF(ctx, 4f)
                val segH = YueTheme.dpF(ctx, 6.5f)
                fillPaint.color = softFill
                rect.set(pad * 1.6f, topY, w - pad * 1.6f, topY + segH)
                canvas.drawRoundRect(rect, segH * 0.5f, segH * 0.5f, fillPaint)

                val bodyTop = topY + segH + YueTheme.dpF(ctx, 4f)
                val dockH = YueTheme.dpF(ctx, 7.5f)
                val dockY = h - pad - dockH - YueTheme.dpF(ctx, 2.5f)
                val bodyBot = dockY - YueTheme.dpF(ctx, 4f)
                val innerL = pad * 1.5f
                val innerR = w - pad * 1.5f
                val rCard = YueTheme.dpF(ctx, 4f)

                when (mode) {
                    1 -> { // Vertical stack cards
                        val cardH = (bodyBot - bodyTop - YueTheme.dpF(ctx, 4f)) * 0.52f
                        for (idx in 0..1) {
                            val cy = bodyTop + idx * (cardH + YueTheme.dpF(ctx, 4f))
                            rect.set(innerL, cy, innerR, cy + cardH)
                            fillPaint.color = cardFill
                            canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                            fillPaint.color = if (idx == 0) headerAccent else softFill
                            rect.set(innerL, cy, innerR, cy + YueTheme.dpF(ctx, 5.5f))
                            canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                        }
                    }
                    2 -> { // Horizontal deck
                        val midW = (innerR - innerL) * 0.64f
                        val cx = (innerL + innerR) * 0.5f
                        val sideW = YueTheme.dpF(ctx, 6f)
                        val sidePadY = YueTheme.dpF(ctx, 5f)
                        fillPaint.color = softFill
                        rect.set(innerL, bodyTop + sidePadY, innerL + sideW, bodyBot - sidePadY)
                        canvas.drawRoundRect(rect, rCard * 0.8f, rCard * 0.8f, fillPaint)
                        rect.set(innerR - sideW, bodyTop + sidePadY, innerR, bodyBot - sidePadY)
                        canvas.drawRoundRect(rect, rCard * 0.8f, rCard * 0.8f, fillPaint)

                        rect.set(cx - midW * 0.5f, bodyTop + YueTheme.dpF(ctx, 1f), cx + midW * 0.5f, bodyBot - YueTheme.dpF(ctx, 1f))
                        fillPaint.color = cardFill
                        canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                        fillPaint.color = headerAccent
                        rect.set(cx - midW * 0.5f, bodyTop + YueTheme.dpF(ctx, 1f), cx + midW * 0.5f, bodyTop + YueTheme.dpF(ctx, 7f))
                        canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                    }
                    3 -> { // Compact list
                        val rowH = YueTheme.dpF(ctx, 10f)
                        val gap = YueTheme.dpF(ctx, 3f)
                        for (idx in 0..3) {
                            val ry = bodyTop + idx * (rowH + gap)
                            if (ry + rowH > bodyBot) break
                            rect.set(innerL, ry, innerR, ry + rowH)
                            fillPaint.color = if (idx == 0) softFill else cardFill
                            canvas.drawRoundRect(rect, rCard * 0.8f, rCard * 0.8f, fillPaint)
                            fillPaint.color = if (idx == 0) headerAccent else lineCol
                            rect.set(innerL + YueTheme.dpF(ctx, 3f), ry + YueTheme.dpF(ctx, 2.5f), innerL + YueTheme.dpF(ctx, 8f), ry + rowH - YueTheme.dpF(ctx, 2.5f))
                            canvas.drawRoundRect(rect, 2f, 2f, fillPaint)
                            rect.set(innerL + YueTheme.dpF(ctx, 11f), ry + YueTheme.dpF(ctx, 3.8f), innerR - YueTheme.dpF(ctx, 5f), ry + rowH - YueTheme.dpF(ctx, 3.8f))
                            canvas.drawRoundRect(rect, 2f, 2f, fillPaint)
                        }
                    }
                    else -> { // 0: 2-column grid
                        val gap = YueTheme.dpF(ctx, 3.5f)
                        val colW = (innerR - innerL - gap) * 0.5f
                        val rowH = (bodyBot - bodyTop - gap) * 0.5f
                        for (r in 0..1) {
                            for (c in 0..1) {
                                val lx = innerL + c * (colW + gap)
                                val ty = bodyTop + r * (rowH + gap)
                                rect.set(lx, ty, lx + colW, ty + rowH)
                                fillPaint.color = cardFill
                                canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                                fillPaint.color = if (r == 0 && c == 0) headerAccent else softFill
                                rect.set(lx, ty, lx + colW, ty + YueTheme.dpF(ctx, 5f))
                                canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                            }
                        }
                    }
                }

                // Bottom floating dock
                fillPaint.color = headerAccent
                rect.set(pad * 2.2f, dockY, w - pad * 2.2f, dockY + dockH)
                canvas.drawRoundRect(rect, dockH * 0.5f, dockH * 0.5f, fillPaint)

                canvas.restore()
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: ColorFilter?) {}
            override fun getIntrinsicWidth(): Int = wPx
            override fun getIntrinsicHeight(): Int = hPx
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    /**
     * Draws a crisp MagicOS 11 × Tịch Phong Lunar SVG Hero Illustration banner for Settings sub-pages
     * and empty states (0 KB raster assets, adapts instantly to all 6 themes & 5 Cổ Phong accents).
     */
    fun heroIllustration(ctx: Context, type: HeroType, palette: YueTheme.Palette): Drawable {
        val hPx = YueTheme.dp(ctx, 96f)
        val iconSize = YueTheme.dp(ctx, 30f)
        val accent = palette.accent
        val softFill = palette.accentSoft
        val subtleRing = YueTheme.withAlpha(accent, if (palette.isDark) 52 else 36)
        val glowCenter = YueTheme.withAlpha(accent, if (palette.isDark) 44 else 30)
        val cardSurface = YueTheme.settingsCard(palette)

        val mainIconPath = when (type) {
            HeroType.APPEARANCE -> YueIcons.LAYOUT
            HeroType.GESTURES -> YueIcons.GESTURE
            HeroType.NEW_TAB -> YueIcons.HOME
            HeroType.BROWSING -> YueIcons.SEARCH
            HeroType.LANGUAGE -> YueIcons.LANGUAGE
            HeroType.PRIVACY -> YueIcons.SHIELD
            HeroType.MEDIA -> YueIcons.HEADPHONES
            HeroType.STORAGE -> YueIcons.STORAGE
            HeroType.SHIELDS -> YueIcons.SHIELD
            HeroType.DNS -> YueIcons.DNS
            HeroType.EXTENSIONS -> YueIcons.CODE_SCRIPT
            HeroType.PASSWORDS -> YueIcons.KEY
            HeroType.BOOKMARKS -> YueIcons.BOOKMARK
            HeroType.HISTORY -> YueIcons.HISTORY
            HeroType.DOWNLOADS -> YueIcons.DOWNLOAD
            HeroType.SOURCE -> YueIcons.CODE
            HeroType.READER -> YueIcons.BOOK_OPEN
        }
        val sideLeftPath = when (type) {
            HeroType.APPEARANCE -> YueIcons.IMAGE
            HeroType.GESTURES -> YueIcons.YUE_WIND
            HeroType.NEW_TAB -> YueIcons.IMAGE
            HeroType.BROWSING -> YueIcons.DESKTOP
            HeroType.LANGUAGE -> YueIcons.CODE
            HeroType.PRIVACY -> YueIcons.LOCK
            HeroType.MEDIA -> YueIcons.PIP
            HeroType.STORAGE -> YueIcons.DOWNLOAD
            HeroType.SHIELDS -> YueIcons.CODE
            HeroType.DNS -> YueIcons.SHIELD
            HeroType.EXTENSIONS -> YueIcons.TERMINAL
            HeroType.PASSWORDS -> YueIcons.LOCK
            HeroType.BOOKMARKS -> YueIcons.BOOK_OPEN
            HeroType.HISTORY -> YueIcons.CLOCK
            HeroType.DOWNLOADS -> YueIcons.STORAGE
            HeroType.SOURCE -> YueIcons.TERMINAL
            HeroType.READER -> YueIcons.TEXT_SIZE
        }
        val sideRightPath = when (type) {
            HeroType.APPEARANCE -> YueIcons.SETTINGS
            HeroType.GESTURES -> YueIcons.FORWARD
            HeroType.NEW_TAB -> YueIcons.BOOKMARK
            HeroType.BROWSING -> YueIcons.EXTERNAL
            HeroType.LANGUAGE -> YueIcons.CHECK
            HeroType.PRIVACY -> YueIcons.DNS
            HeroType.MEDIA -> YueIcons.VIDEO
            HeroType.STORAGE -> YueIcons.TRASH
            HeroType.SHIELDS -> YueIcons.LOCK
            HeroType.DNS -> YueIcons.LOCK
            HeroType.EXTENSIONS -> YueIcons.SLIDERS
            HeroType.PASSWORDS -> YueIcons.SHIELD
            HeroType.BOOKMARKS -> YueIcons.EXPORT
            HeroType.HISTORY -> YueIcons.SEARCH
            HeroType.DOWNLOADS -> YueIcons.VIDEO
            HeroType.SOURCE -> YueIcons.SEARCH
            HeroType.READER -> YueIcons.LANGUAGE
        }

        val mainDrawable = YueIcons.stroke(ctx, mainIconPath, accent, 28f, 1.85f)
        val leftDrawable = YueIcons.stroke(ctx, sideLeftPath, palette.textSecondary, 16f, 1.55f)
        val rightDrawable = YueIcons.stroke(ctx, sideRightPath, palette.textSecondary, 16f, 1.55f)
        val moonPath = SvgPathParser.parseToPath(YueIcons.YUE_MOON, YueTheme.dpF(ctx, 18f) / 24f)

        return object : Drawable() {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = YueTheme.dpF(ctx, 1f)
            }
            private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val rect = RectF()
            private var cachedW = -1

            override fun draw(canvas: Canvas) {
                val b = bounds
                val w = b.width().toFloat()
                val h = b.height().toFloat()
                if (w <= 0f || h <= 0f) return
                val cx = b.left + w * 0.5f
                val cy = b.top + h * 0.5f

                // Soft radial lunar mist
                if (cachedW != b.width()) {
                    cachedW = b.width()
                    glowPaint.shader = RadialGradient(
                        cx, cy, h * 0.95f,
                        intArrayOf(glowCenter, Color.TRANSPARENT),
                        floatArrayOf(0f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawCircle(cx, cy, h * 0.95f, glowPaint)

                // Concentric lunar orbital rings
                strokePaint.color = subtleRing
                canvas.drawCircle(cx, cy, YueTheme.dpF(ctx, 34f), strokePaint)
                canvas.drawCircle(cx, cy, YueTheme.dpF(ctx, 54f), strokePaint)

                // Tiny floating lunar accent dots along orbit
                fillPaint.color = YueTheme.withAlpha(accent, 140)
                canvas.drawCircle(cx - YueTheme.dpF(ctx, 46f), cy - YueTheme.dpF(ctx, 20f), YueTheme.dpF(ctx, 2.5f), fillPaint)
                canvas.drawCircle(cx + YueTheme.dpF(ctx, 49f), cy + YueTheme.dpF(ctx, 16f), YueTheme.dpF(ctx, 2f), fillPaint)

                // Delicate crescent moon watermark at upper-right orbit
                canvas.save()
                canvas.translate(cx + YueTheme.dpF(ctx, 40f), cy - YueTheme.dpF(ctx, 34f))
                fillPaint.color = YueTheme.withAlpha(accent, if (palette.isDark) 70 else 55)
                canvas.drawPath(moonPath, fillPaint)
                canvas.restore()

                // Left & right satellite squircle badges
                val satHalf = YueTheme.dpF(ctx, 17f)
                val satOffset = YueTheme.dpF(ctx, 72f)
                val satRadius = YueTheme.dpF(ctx, 11f)
                for (dir in intArrayOf(-1, 1)) {
                    val sx = cx + dir * satOffset
                    val sy = cy + dir * YueTheme.dpF(ctx, 5f)
                    rect.set(sx - satHalf, sy - satHalf, sx + satHalf, sy + satHalf)
                    fillPaint.color = cardSurface
                    canvas.drawRoundRect(rect, satRadius, satRadius, fillPaint)
                    strokePaint.color = palette.divider
                    canvas.drawRoundRect(rect, satRadius, satRadius, strokePaint)
                    val d = if (dir < 0) leftDrawable else rightDrawable
                    val half = d.intrinsicWidth / 2
                    d.setBounds((sx - half).toInt(), (sy - half).toInt(), (sx + half).toInt(), (sy + half).toInt())
                    d.draw(canvas)
                }

                // Center hero squircle medallion
                val medHalf = YueTheme.dpF(ctx, 28f)
                val medRadius = YueTheme.dpF(ctx, 18f)
                rect.set(cx - medHalf, cy - medHalf, cx + medHalf, cy + medHalf)
                fillPaint.color = softFill
                canvas.drawRoundRect(rect, medRadius, medRadius, fillPaint)
                strokePaint.color = YueTheme.withAlpha(accent, if (palette.isDark) 110 else 75)
                canvas.drawRoundRect(rect, medRadius, medRadius, strokePaint)

                val mHalf = iconSize / 2
                mainDrawable.setBounds((cx - mHalf).toInt(), (cy - mHalf).toInt(), (cx + mHalf).toInt(), (cy + mHalf).toInt())
                mainDrawable.draw(canvas)
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: ColorFilter?) {}
            override fun getIntrinsicHeight(): Int = hPx
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }
}
