package vn.tp.yue.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient

/**
 * Unified Tịch Phong × MagicOS 11 × Modern Browser Design System for Yue (Nguyệt):
 * - Crisp figure-ground hierarchy (MagicOS 11 recessed atmospheric canvas + pure elevated cards)
 * - Authentic browser-standard Light, Dark, and AMOLED palettes paired with Nguyệt Bạch & Mặc Lam
 * - Refined Cổ Phong accent palettes (Thiên Thanh, Nguyệt Lam, Chu Sa, Phỉ Thúy, Tử Đằng)
 * - Zero external dependencies, zero bitmap bloat (100% hardware-accelerated vectors & gradients)
 */
object YueTheme {
    const val MODE_SYSTEM = 0
    const val MODE_LIGHT = 1
    const val MODE_DARK = 2
    const val MODE_AMOLED = 3
    const val MODE_TP_MIST = 4
    const val MODE_TP_INK = 5

    const val ACCENT_TP_TEAL = 0
    const val ACCENT_BLUE = 1
    const val ACCENT_CRIMSON = 2
    const val ACCENT_JADE = 3
    const val ACCENT_VIOLET = 4

    private val sansRegular = Typeface.create("sans-serif", Typeface.NORMAL)
    private val sansMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    data class Palette(
        val isDark: Boolean,
        val bg: Int,
        val toolbarBg: Int,
        val surface: Int,
        val pillBg: Int,
        val divider: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val accent: Int,
        val accentSoft: Int,
        val danger: Int
    )

    fun accentColor(ctx: Context, dark: Boolean): Int {
        val accentId = YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_ACCENT_PALETTE, ACCENT_TP_TEAL)
        return accentPair(accentId, dark).first
    }

    private fun accentPair(accentId: Int, dark: Boolean): Pair<Int, Int> = when (accentId) {
        ACCENT_BLUE -> // Nguyệt Lam (MagicOS 11 / Browser Blue)
            if (dark) 0xFF82B4FF.toInt() to 0xFF1B3459.toInt() else 0xFF1E6CE5.toInt() to 0xFFE5EFFD.toInt()
        ACCENT_CRIMSON -> // Chu Sa (Cinnabar Vermilion / Brave Warmth)
            if (dark) 0xFFF28B82.toInt() to 0xFF4A2022.toInt() else 0xFFC23B3B.toInt() to 0xFFFDEBEB.toInt()
        ACCENT_JADE -> // Phỉ Thúy (Jade Emerald)
            if (dark) 0xFF6FD0A5.toInt() to 0xFF143B2B.toInt() else 0xFF1C7C59.toInt() to 0xFFE3F5EE.toInt()
        ACCENT_VIOLET -> // Tử Đằng (Wisteria Dusk)
            if (dark) 0xFFC4B5F4.toInt() to 0xFF2D254A.toInt() else 0xFF63559B.toInt() to 0xFFEEEAF9.toInt()
        else -> // Thiên Thanh (Celadon Moon — signature Tịch Phong)
            if (dark) 0xFF7BD1D8.toInt() to 0xFF173A3F.toInt() else 0xFF1A6E7A.toInt() to 0xFFE2F2F4.toInt()
    }

    fun resolve(ctx: Context, incognito: Boolean, overrideUiMode: Int? = null): Palette {
        if (incognito) {
            // Standard Chrome/Brave Incognito surface tokens with subtle Moonlit Celadon accent
            return Palette(
                isDark = true,
                bg = 0xFF17191C.toInt(),
                toolbarBg = 0xFF202226.toInt(),
                surface = 0xFF23262B.toInt(),
                pillBg = 0xFF2B2E34.toInt(),
                divider = 0xFF343840.toInt(),
                textPrimary = 0xFFECEFF4.toInt(),
                textSecondary = 0xFF9AA3AE.toInt(),
                accent = 0xFF7BD1D8.toInt(),
                accentSoft = 0xFF1A3A40.toInt(),
                danger = 0xFFF28B82.toInt()
            )
        }
        val mode = YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_THEME_MODE, MODE_SYSTEM)
        val accentId = YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_ACCENT_PALETTE, ACCENT_TP_TEAL)
        val liveUiMode = overrideUiMode
            ?: ctx.applicationContext?.resources?.configuration?.uiMode
            ?: ctx.resources.configuration.uiMode
        val systemDark = (liveUiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val dark = when (mode) {
            MODE_LIGHT, MODE_TP_MIST -> false
            MODE_DARK, MODE_AMOLED, MODE_TP_INK -> true
            else -> systemDark
        }
        val (accent, accentSoft) = accentPair(accentId, dark)

        return when {
            mode == MODE_AMOLED -> Palette(
                isDark = true,
                bg = Color.BLACK,
                toolbarBg = 0xFF0A0B0D.toInt(),
                surface = 0xFF141619.toInt(),
                pillBg = 0xFF1C1F24.toInt(),
                divider = 0xFF282C33.toInt(),
                textPrimary = 0xFFEDF0F5.toInt(),
                textSecondary = 0xFF969FA9.toInt(),
                accent = accent,
                accentSoft = accentSoft,
                danger = 0xFFF28B82.toInt()
            )
            mode == MODE_TP_INK -> Palette(
                // Mặc Lam (Moonlit Ink Indigo — deep classical night sky, crisp luminance)
                isDark = true,
                bg = 0xFF0F1723.toInt(),
                toolbarBg = 0xFF141E2D.toInt(),
                surface = 0xFF1A2638.toInt(),
                pillBg = 0xFF213046.toInt(),
                divider = 0xFF2B3D57.toInt(),
                textPrimary = 0xFFEBF1F8.toInt(),
                textSecondary = 0xFF93A6BD.toInt(),
                accent = accent,
                accentSoft = accentSoft,
                danger = 0xFFF28B82.toInt()
            )
            mode == MODE_TP_MIST -> Palette(
                // Nguyệt Bạch (Porcelain Moon Mist — luminous silk-jade paper + pure white cards)
                isDark = false,
                bg = 0xFFF3F5F1.toInt(),
                toolbarBg = 0xFFF9FAF8.toInt(),
                surface = 0xFFFFFFFF.toInt(),
                pillBg = 0xFFEAEEE8.toInt(),
                divider = 0xFFDCE2DA.toInt(),
                textPrimary = 0xFF1B2428.toInt(),
                textSecondary = 0xFF5D6D70.toInt(),
                accent = accent,
                accentSoft = accentSoft,
                danger = 0xFFC53929.toInt()
            )
            dark -> Palette(
                // MagicOS 11 / Modern Browser Dark (deep charcoal canvas + elevated slate cards)
                isDark = true,
                bg = 0xFF141619.toInt(),
                toolbarBg = 0xFF1B1E22.toInt(),
                surface = 0xFF20242A.toInt(),
                pillBg = 0xFF292E36.toInt(),
                divider = 0xFF333942.toInt(),
                textPrimary = 0xFFEDF0F4.toInt(),
                textSecondary = 0xFF9AA3AE.toInt(),
                accent = accent,
                accentSoft = accentSoft,
                danger = 0xFFF28B82.toInt()
            )
            else -> Palette(
                // MagicOS 11 / Modern Browser Light (soft frosted canvas + pure white elevated cards)
                isDark = false,
                bg = 0xFFF4F6F8.toInt(),
                toolbarBg = 0xFFFFFFFF.toInt(),
                surface = 0xFFFFFFFF.toInt(),
                pillBg = 0xFFECEFF2.toInt(),
                divider = 0xFFE2E6EB.toInt(),
                textPrimary = 0xFF1A1D21.toInt(),
                textSecondary = 0xFF636B75.toInt(),
                accent = accent,
                accentSoft = accentSoft,
                danger = 0xFFD93025.toInt()
            )
        }
    }

    /** Adapts a resolved base palette to match an active webpage's header/theme color (Via style). */
    fun forTabColor(base: Palette, colorInt: Int?): Palette {
        if (colorInt == null) return base
        val alpha = (colorInt ushr 24) and 0xFF
        if (alpha < 200) return base
        val solid = colorInt or 0xFF000000.toInt()
        val luma = perceivedBrightness(solid)
        val isLightPage = luma >= 0.56f
        val toolbarBg = solid
        val bg = if (isLightPage) blendColors(solid, 0xFF000000.toInt(), 0.03f)
        else blendColors(solid, 0xFF000000.toInt(), 0.08f)
        val surface = if (isLightPage) solid else blendColors(solid, 0xFFFFFFFF.toInt(), 0.06f)
        val pillBg = if (isLightPage) blendColors(solid, 0xFF000000.toInt(), 0.08f)
        else blendColors(solid, 0xFFFFFFFF.toInt(), 0.14f)
        val divider = if (isLightPage) blendColors(solid, 0xFF000000.toInt(), 0.14f)
        else blendColors(solid, 0xFFFFFFFF.toInt(), 0.16f)
        val textPrimary = if (isLightPage) 0xFF14181F.toInt() else 0xFFF3F6FA.toInt()
        val textSecondary = if (isLightPage) 0xFF4B5563.toInt() else 0xFFB8C2CE.toInt()
        val accentContrast = kotlin.math.abs(perceivedBrightness(base.accent) - luma)
        val accent = when {
            accentContrast >= 0.22f -> base.accent
            isLightPage -> blendColors(base.accent, 0xFF0E1B2A.toInt(), 0.50f)
            else -> blendColors(base.accent, 0xFFFFFFFF.toInt(), 0.45f)
        }
        return Palette(
            isDark = !isLightPage,
            bg = bg,
            toolbarBg = toolbarBg,
            surface = surface,
            pillBg = pillBg,
            divider = divider,
            textPrimary = textPrimary,
            textSecondary = textSecondary,
            accent = accent,
            accentSoft = withAlpha(accent, if (isLightPage) 28 else 44),
            danger = if (isLightPage) 0xFFC62828.toInt() else 0xFFFF6B6B.toInt()
        )
    }

    /** Parses CSS #RGB, #RRGGBB, #RRGGBBAA, rgb(...), or rgba(...) into an opaque ARGB color if legible. */
    fun parseCssColor(raw: String): Int? {
        val s = raw.trim().lowercase()
        if (s.isEmpty() || s == "transparent" || s == "none" || s == "inherit") return null
        if (s.startsWith("#")) {
            val hex = s.substring(1)
            return when (hex.length) {
                3 -> {
                    val r = hex[0].digitToIntOrNull(16) ?: return null
                    val g = hex[1].digitToIntOrNull(16) ?: return null
                    val b = hex[2].digitToIntOrNull(16) ?: return null
                    Color.rgb((r shl 4) or r, (g shl 4) or g, (b shl 4) or b)
                }
                6 -> {
                    val rgb = hex.toIntOrNull(16) ?: return null
                    0xFF000000.toInt() or rgb
                }
                8 -> {
                    val rgba = hex.toLongOrNull(16) ?: return null
                    val a = (rgba and 0xFFL).toInt()
                    if (a < 200) return null
                    0xFF000000.toInt() or ((rgba ushr 8).toInt() and 0x00FFFFFF)
                }
                else -> null
            }
        }
        if (s.startsWith("rgb")) {
            val inner = s.substringAfter('(', "").substringBeforeLast(')', "")
            val parts = inner.split(',', '/').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size < 3) return null
            val r = parts[0].toFloatOrNull()?.toInt()?.coerceIn(0, 255) ?: return null
            val g = parts[1].toFloatOrNull()?.toInt()?.coerceIn(0, 255) ?: return null
            val b = parts[2].toFloatOrNull()?.toInt()?.coerceIn(0, 255) ?: return null
            if (parts.size >= 4) {
                val a = parts[3].toFloatOrNull() ?: return null
                if (a < 0.78f) return null
            }
            return Color.rgb(r, g, b)
        }
        return null
    }

    private fun perceivedBrightness(color: Int): Float {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    private fun blendColors(from: Int, to: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        val r = (Color.red(from) * inv + Color.red(to) * t).toInt().coerceIn(0, 255)
        val g = (Color.green(from) * inv + Color.green(to) * t).toInt().coerceIn(0, 255)
        val b = (Color.blue(from) * inv + Color.blue(to) * t).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    /** Recessed MagicOS 11 grouped-settings canvas color. */
    fun settingsCanvas(palette: Palette): Int = palette.bg

    /** Elevated MagicOS 11 rounded card surface color. */
    fun settingsCard(palette: Palette): Int = palette.surface

    /** Subtle soft alpha blend of any color (0..255). */
    fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    /**
     * Feather-soft Lunar Mist backdrop for Yue NTP (0 KB PNG, hardware-accelerated):
     * Paints the base canvas + gentle radial moonlight glow behind the brand crest + delicate lunar orbit arc.
     */
    fun lunarSkyBackground(ctx: Context, palette: Palette): Drawable {
        val accent = palette.accent
        val glowAlpha = if (palette.isDark) 34 else 24
        val ringAlpha = if (palette.isDark) 26 else 20
        val ringStroke = dpF(ctx, 0.85f)
        return object : Drawable() {
            private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.bg }
            private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(accent, ringAlpha)
                style = Paint.Style.STROKE
                strokeWidth = ringStroke
            }
            private var lastW = -1
            private var lastH = -1

            override fun draw(canvas: Canvas) {
                val b = bounds
                val w = b.width()
                val h = b.height()
                if (w <= 0 || h <= 0) return
                canvas.drawRect(b, bgPaint)

                val cx = b.left + w * 0.5f
                val cy = b.top + dpF(ctx, 98f)
                val radius = (w * 0.62f).coerceAtLeast(dpF(ctx, 180f))
                if (w != lastW || h != lastH) {
                    lastW = w
                    lastH = h
                    glowPaint.shader = RadialGradient(
                        cx, cy, radius,
                        intArrayOf(withAlpha(accent, glowAlpha), withAlpha(accent, glowAlpha / 3), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.45f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawCircle(cx, cy, radius, glowPaint)
                // Whisper-thin concentric lunar halo rings behind the crescent crest
                canvas.drawCircle(cx, cy, dpF(ctx, 56f), arcPaint)
                canvas.drawCircle(cx, cy, dpF(ctx, 92f), arcPaint)
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: ColorFilter?) {}
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.OPAQUE
        }
    }

    @Suppress("DEPRECATION")
    fun applySystemBars(activity: Activity, palette: Palette) {
        val window = activity.window ?: return
        // Ensure DecorView is created before touching insetsController (required on Android 14/15/MagicOS 11!)
        val decor = window.decorView
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = palette.bg
            window.navigationBarColor = palette.toolbarBg
        }
        if (Build.VERSION.SDK_INT >= 30) {
            decor.post {
                val ctrl = decor.windowInsetsController ?: window.insetsController ?: return@post
                val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                ctrl.setSystemBarsAppearance(if (palette.isDark) 0 else mask, mask)
            }
        } else {
            var flags = decor.systemUiVisibility
            flags = if (palette.isDark) flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            else flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= 26) {
                flags = if (palette.isDark) flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                else flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
            decor.systemUiVisibility = flags
        }
    }

    fun dp(ctx: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, ctx.resources.displayMetrics).toInt()

    fun dpF(ctx: Context, value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, ctx.resources.displayMetrics)

    fun rounded(fill: Int, radiusDp: Float, ctx: Context, strokeColor: Int = 0, strokeDp: Float = 0f): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = dpF(ctx, radiusDp)
            if (strokeColor != 0 && strokeDp > 0f) {
                setStroke(dp(ctx, strokeDp).coerceAtLeast(1), strokeColor)
            }
        }
    }

    fun topRounded(fill: Int, radiusDp: Float, ctx: Context): GradientDrawable {
        val r = dpF(ctx, radiusDp)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }

    fun ripple(ctx: Context, fill: Int, radiusDp: Float, dark: Boolean, strokeColor: Int = 0, strokeDp: Float = 0f): Drawable {
        val rippleCol = if (dark) 0x26FFFFFF else 0x16000000
        val content = if (fill != Color.TRANSPARENT || strokeColor != 0) rounded(fill, radiusDp, ctx, strokeColor, strokeDp) else null
        val mask = rounded(Color.WHITE, radiusDp, ctx)
        return RippleDrawable(ColorStateList.valueOf(rippleCol), content, mask)
    }

    fun text(ctx: Context, label: CharSequence, sp: Float, color: Int, medium: Boolean = false): TextView {
        return TextView(ctx).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color)
            typeface = if (medium) sansMedium else sansRegular
        }
    }

    fun typefaceRegular(): Typeface = sansRegular
    fun typefaceMedium(): Typeface = sansMedium

    /** Returns dark ink on bright backgrounds and crisp white on dark backgrounds. */
    fun contrastOn(bgColor: Int): Int =
        if (perceivedBrightness(bgColor) >= 0.54f) 0xFF11161C.toInt() else Color.WHITE

    fun onAccent(palette: Palette): Int = contrastOn(palette.accent)
    fun onDanger(palette: Palette): Int = contrastOn(palette.danger)

    @Suppress("DEPRECATION")
    fun tintSwitch(sw: Switch, palette: Palette) {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val thumbOff = if (palette.isDark) 0xFFD4DBE4.toInt() else Color.WHITE
        val trackOff = withAlpha(palette.textSecondary, if (palette.isDark) 82 else 68)
        sw.thumbTintList = ColorStateList(states, intArrayOf(palette.accent, thumbOff))
        sw.trackTintList = ColorStateList(states, intArrayOf(withAlpha(palette.accent, 118), trackOff))
    }

    fun tintCheckBox(cb: CheckBox, palette: Palette) {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        cb.buttonTintList = ColorStateList(states, intArrayOf(palette.accent, palette.textSecondary))
    }

    fun tintSeekBar(sb: SeekBar, palette: Palette) {
        sb.progressTintList = ColorStateList.valueOf(palette.accent)
        sb.thumbTintList = ColorStateList.valueOf(palette.accent)
        sb.progressBackgroundTintList = ColorStateList.valueOf(palette.pillBg)
    }

    fun tintProgress(pb: ProgressBar, palette: Palette) {
        pb.indeterminateTintList = ColorStateList.valueOf(palette.accent)
        pb.progressTintList = ColorStateList.valueOf(palette.accent)
        pb.progressBackgroundTintList = ColorStateList.valueOf(palette.pillBg)
    }

    fun screenWidthDp(ctx: Context): Int = ctx.resources.configuration.screenWidthDp

    fun isWideScreen(ctx: Context): Boolean = screenWidthDp(ctx) >= 600

    fun isExpandedScreen(ctx: Context): Boolean = screenWidthDp(ctx) >= 840

    fun responsiveWidthPx(ctx: Context, maxDp: Float): Int {
        val wPx = ctx.resources.displayMetrics.widthPixels
        val maxPx = dp(ctx, maxDp)
        return if (wPx > maxPx) maxPx else android.view.ViewGroup.LayoutParams.MATCH_PARENT
    }

    fun responsiveDialogWidthPx(ctx: Context, maxDp: Float): Int {
        return minOf(ctx.resources.displayMetrics.widthPixels, dp(ctx, maxDp))
    }

    fun createScrollView(ctx: Context, content: View? = null, maxWidthDp: Float = 0f): ScrollView {
        return ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            if (content != null) {
                val w = if (maxWidthDp > 0f) responsiveWidthPx(ctx, maxWidthDp) else android.view.ViewGroup.LayoutParams.MATCH_PARENT
                addView(
                    content,
                    android.widget.FrameLayout.LayoutParams(
                        w,
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER_HORIZONTAL
                    )
                )
            }
        }
    }

    fun buildPageHeader(
        ctx: Context,
        palette: Palette,
        title: String,
        onBack: () -> Unit,
        rightActions: List<View> = emptyList()
    ): LinearLayout {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(settingsCanvas(palette))
            setPadding(dp(ctx, 8f), dp(ctx, 10f), dp(ctx, 12f), dp(ctx, 10f))
        }
        val backBtn = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = ctx.getString(R.string.back)
            setImageDrawable(YueIcons.stroke(ctx, YueIcons.BACK, palette.textPrimary, 21f))
            background = ripple(ctx, Color.TRANSPARENT, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 44f), dp(ctx, 44f))
            setOnClickListener { onBack() }
        }
        bar.addView(backBtn)
        bar.addView(
            text(ctx, title, 20f, palette.textPrimary, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(ctx, 6f), 0, dp(ctx, 8f), 0)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        rightActions.forEach { actView ->
            if (actView.layoutParams == null) {
                actView.layoutParams = LinearLayout.LayoutParams(dp(ctx, 44f), dp(ctx, 44f)).apply {
                    marginStart = dp(ctx, 4f)
                }
            }
            bar.addView(actView)
        }
        return bar
    }

    fun buildSearchBar(
        ctx: Context,
        palette: Palette,
        hint: String,
        initialText: String = "",
        onQueryChanged: (String) -> Unit
    ): Pair<LinearLayout, EditText> {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(palette.pillBg, 22f, ctx)
            setPadding(dp(ctx, 14f), 0, dp(ctx, 6f), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 44f)).apply {
                leftMargin = dp(ctx, 16f)
                rightMargin = dp(ctx, 16f)
                topMargin = dp(ctx, 2f)
                bottomMargin = dp(ctx, 10f)
            }
        }
        box.addView(YueIcons.iconView(ctx, YueIcons.SEARCH, palette.textSecondary, 17f, 20f))
        lateinit var clearBtn: ImageView
        val input = EditText(ctx).apply {
            this.hint = hint
            if (initialText.isNotEmpty()) setText(initialText)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            typeface = sansRegular
            textSize = 14f
            background = null
            isSingleLine = true
            setPadding(dp(ctx, 10f), 0, dp(ctx, 4f), 0)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString() ?: ""
                    clearBtn.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                    onQueryChanged(q)
                }
            })
        }
        clearBtn = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = ctx.getString(R.string.close)
            setImageDrawable(YueIcons.stroke(ctx, YueIcons.CLOSE, palette.textSecondary, 15f))
            background = ripple(ctx, Color.TRANSPARENT, 18f, palette.isDark)
            visibility = if (initialText.isEmpty()) View.GONE else View.VISIBLE
            setOnClickListener { input.setText("") }
        }
        box.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        box.addView(clearBtn, LinearLayout.LayoutParams(dp(ctx, 36f), dp(ctx, 36f)))
        return box to input
    }
}
