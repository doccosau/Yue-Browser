package vn.tp.yue.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Pure Android SDK 24x24 Lucide/Material-grade Vector Icon Engine with LRU Path Cache.
 * Always use `ScaleType.CENTER` (via `iconButton()` / `iconView()`) so icons render at
 * razor-sharp optical dimensions with crisp 1.65dp strokes — never stretched!
 */
object YueIcons {
    // Signature Tịch Phong Crescent Moon + Tapered Silk Wind + Guiding Star brand emblem (24x24)
    const val YUE_MOON = "M13.2 3.4A8.2 8.2 0 1 0 19.6 17.1A6.6 6.6 0 1 1 13.2 3.4Z"
    const val YUE_WIND = "M3.5 17.6C9.6 15.6 15.5 13.4 21.4 8.8C16.7 14.9 11.0 17.6 3.5 17.6Z"
    const val YUE_STAR = "M16.4 5.0Q16.6 7.3 18.8 7.5Q16.6 7.7 16.4 10.0Q16.2 7.7 14.0 7.5Q16.2 7.3 16.4 5.0Z"

    // Navigation & Chrome (Lucide 24x24 precision paths)
    const val BACK = "M15 18L9 12L15 6"
    const val FORWARD = "M9 18L15 12L9 6"
    const val HOME = "M3 10.5L12 3L21 10.5M5 9.5V19A2 2 0 0 0 7 21H17A2 2 0 0 0 19 19V9.5M9.5 21V14.5H14.5V21"
    const val MENU = "M4 7H20M4 12H20M4 17H20"
    const val MORE_VERT = "M12 5.5A1 1 0 1 1 12 7.5A1 1 0 1 1 12 5.5M12 11A1 1 0 1 1 12 13A1 1 0 1 1 12 11M12 16.5A1 1 0 1 1 12 18.5A1 1 0 1 1 12 16.5"
    const val SEARCH = "M11 4A7 7 0 1 0 11 18A7 7 0 1 0 11 4M20 20L16.1 16.1"
    const val RELOAD = "M20 12A8 8 0 1 1 17.6 6.3L20 8.5M20 4V8.5H15.5"
    const val CLOSE = "M18 6L6 18M6 6L18 18"
    const val PLUS = "M12 5V19M5 12H19"

    // Security & Privacy
    const val LOCK = "M7 11V7A5 5 0 0 1 17 7V11M6 11H18A2 2 0 0 1 20 13V19A2 2 0 0 1 18 21H6A2 2 0 0 1 4 19V13A2 2 0 0 1 6 11Z"
    const val WARN = "M10.3 3.9L2.2 18A2 2 0 0 0 3.9 21H20.1A2 2 0 0 0 21.8 18L13.7 3.9A2 2 0 0 0 10.3 3.9ZM12 9V13.5M12 17H12.01"
    const val SHIELD = "M12 2.8L4.5 6V11.8C4.5 16.6 7.7 20.5 12 21.8C16.3 20.5 19.5 16.6 19.5 11.8V6L12 2.8Z"
    const val DNS = "M4 5.5A1.5 1.5 0 0 1 5.5 4H18.5A1.5 1.5 0 0 1 20 5.5V8.5A1.5 1.5 0 0 1 18.5 10H5.5A1.5 1.5 0 0 1 4 8.5ZM4 15.5A1.5 1.5 0 0 1 5.5 14H18.5A1.5 1.5 0 0 1 20 15.5V18.5A1.5 1.5 0 0 1 18.5 20H5.5A1.5 1.5 0 0 1 4 18.5ZM7.5 7H7.51M7.5 17H7.51"
    const val INCOGNITO = "M3 12.5H21M6 12.5L8.2 5.5H15.8L18 12.5M6.3 17A2.2 2.2 0 1 0 10.7 17A2.2 2.2 0 1 0 6.3 17M13.3 17A2.2 2.2 0 1 0 17.7 17A2.2 2.2 0 1 0 13.3 17M10.7 17H13.3"
    const val CHEVRON_RIGHT = "M9.5 6.5L15 12L9.5 17.5"
    const val CHEVRON_DOWN = "M6.5 9.5L12 15L17.5 9.5"
    const val CHEVRON_UP = "M6.5 14.5L12 9L17.5 14.5"
    const val CHECK = "M5 12.5L9.5 17L19 7.5"
    const val INFO = "M3.5 12A8.5 8.5 0 1 0 20.5 12A8.5 8.5 0 1 0 3.5 12M12 11V16M12 8H12.01"
    const val BELL = "M6.5 15.5V10A5.5 5.5 0 0 1 17.5 10V15.5L19.5 17.5H4.5ZM10 19.5A2.2 2.2 0 0 0 14 19.5"
    const val STORAGE = "M4.5 7A7.5 3 0 1 0 19.5 7A7.5 3 0 1 0 4.5 7M4.5 7V17A7.5 3 0 0 0 19.5 17V7M4.5 12A7.5 3 0 0 0 19.5 12"

    // Browser Tools
    const val DOWNLOAD = "M12 3.5V15M7.5 10.5L12 15L16.5 10.5M4.5 19.5H19.5"
    const val BOOKMARK = "M6 4.5A1.5 1.5 0 0 1 7.5 3H16.5A1.5 1.5 0 0 1 18 4.5V20.5L12 16.5L6 20.5Z"
    const val HISTORY = "M3.5 12A8.5 8.5 0 1 0 6 5.9L3.5 8.2M3.5 4V8.2H7.7M12 7.5V12L15 13.8"
    const val QR = "M4 5A1 1 0 0 1 5 4H9A1 1 0 0 1 10 5V9A1 1 0 0 1 9 10H5A1 1 0 0 1 4 9ZM14 5A1 1 0 0 1 15 4H19A1 1 0 0 1 20 5V9A1 1 0 0 1 19 10H15A1 1 0 0 1 14 9ZM4 15A1 1 0 0 1 5 14H9A1 1 0 0 1 10 15V19A1 1 0 0 1 9 20H5A1 1 0 0 1 4 19ZM14 14H16.5V16.5H14ZM18 18H20V20H18ZM18 14H20M14 19.5H16"
    const val MIC = "M12 3A3 3 0 0 1 15 6V11A3 3 0 0 1 9 11V6A3 3 0 0 1 12 3M5.5 11A6.5 6.5 0 0 0 18.5 11M12 17.5V21M8.5 21H15.5"
    const val VIDEO = "M3.5 7A2 2 0 0 1 5.5 5H13.5A2 2 0 0 1 15.5 7V17A2 2 0 0 1 13.5 19H5.5A2 2 0 0 1 3.5 17ZM15.5 10L20.5 7V17L15.5 14Z"
    const val AUDIO = "M9.5 17.5V5.5L19 4V15.5M5.3 17.5A2.1 2.1 0 1 0 9.5 17.5A2.1 2.1 0 1 0 5.3 17.5M14.8 15.5A2.1 2.1 0 1 0 19 15.5A2.1 2.1 0 1 0 14.8 15.5"
    const val CODE = "M8.5 7.5L3.5 12L8.5 16.5M15.5 7.5L20.5 12L15.5 16.5M13.8 5L10.2 19"
    const val DESKTOP = "M3.5 5.5A1.5 1.5 0 0 1 5 4H19A1.5 1.5 0 0 1 20.5 5.5V14.5A1.5 1.5 0 0 1 19 16H5A1.5 1.5 0 0 1 3.5 14.5ZM8.5 20H15.5M12 16V20"
    const val SETTINGS = "M12 8.5A3.5 3.5 0 1 0 12 15.5A3.5 3.5 0 1 0 12 8.5M12 2.5V4.8M12 19.2V21.5M5.3 5.3L6.9 6.9M17.1 17.1L18.7 18.7M2.5 12H4.8M19.2 12H21.5M5.3 18.7L6.9 17.1M17.1 6.9L18.7 5.3"
    const val LAYOUT = "M4 5.5A1.5 1.5 0 0 1 5.5 4H18.5A1.5 1.5 0 0 1 20 5.5V18.5A1.5 1.5 0 0 1 18.5 20H5.5A1.5 1.5 0 0 1 4 18.5ZM4 14.5H20"
    const val PLAY = "M7 5.5L19 12L7 18.5Z"
    const val PAUSE = "M7 5H10V19H7ZM14 5H17V19H14Z"
    const val REWIND_10 = "M11.5 6.5L5.5 12L11.5 17.5M18.5 6.5L12.5 12L18.5 17.5"
    const val FORWARD_10 = "M5.5 6.5L11.5 12L5.5 17.5M12.5 6.5L18.5 12L12.5 17.5"
    const val FLASH = "M13 2.5L4.5 13.5H12L11 21.5L19.5 10.5H12Z"
    const val IMAGE = "M4 5.5A1.5 1.5 0 0 1 5.5 4H18.5A1.5 1.5 0 0 1 20 5.5V18.5A1.5 1.5 0 0 1 18.5 20H5.5A1.5 1.5 0 0 1 4 18.5ZM4.5 16L9 11.5L13.5 16L16.5 13L19.5 16M8 8.5A1 1 0 1 0 10 8.5A1 1 0 1 0 8 8.5"
    const val COPY = "M9 9.5A1.5 1.5 0 0 1 10.5 8H18.5A1.5 1.5 0 0 1 20 9.5V18.5A1.5 1.5 0 0 1 18.5 20H10.5A1.5 1.5 0 0 1 9 18.5ZM5.5 15H5A1.5 1.5 0 0 1 3.5 13.5V5.5A1.5 1.5 0 0 1 5 4H13A1.5 1.5 0 0 1 14.5 5.5V6"
    const val EXTERNAL = "M14 4.5H19.5V10M19.5 4.5L10.5 13.5M18 14V18.5A1.5 1.5 0 0 1 16.5 20H5.5A1.5 1.5 0 0 1 4 18.5V7.5A1.5 1.5 0 0 1 5.5 6H10"
    const val TRASH = "M4 6.5H20M9.5 6.5V4.5A1 1 0 0 1 10.5 3.5H13.5A1 1 0 0 1 14.5 4.5V6.5M6.5 6.5L7.3 19A1.5 1.5 0 0 0 8.8 20.5H15.2A1.5 1.5 0 0 0 16.7 19L17.5 6.5"
    const val PIP = "M3.5 6A1.5 1.5 0 0 1 5 4.5H19A1.5 1.5 0 0 1 20.5 6V18A1.5 1.5 0 0 1 19 19.5H5A1.5 1.5 0 0 1 3.5 18ZM12 12.5A1 1 0 0 1 13 11.5H17.5A1 1 0 0 1 18.5 12.5V16A1 1 0 0 1 17.5 17H13A1 1 0 0 1 12 16Z"
    const val LANGUAGE = "M3.5 12A8.5 8.5 0 1 0 20.5 12A8.5 8.5 0 1 0 3.5 12M3.5 12H20.5M12 3.5A13 13 0 0 1 12 20.5M12 3.5A13 13 0 0 0 12 20.5"
    const val FIND = "M10.5 4A6.5 6.5 0 1 0 10.5 17A6.5 6.5 0 1 0 10.5 4M20 20L15.1 15.1M8 10.5H13"
    const val TRANSLATE = "M4 6H12M8 4V6M10.5 6C10.1 10.2 7.8 13.6 4.5 15.5M6.2 9.8C7.2 12.1 9.2 14.1 11.5 15.4M13.5 20L17 11.5L20.5 20M14.7 17.5H19.3"
    const val HEADPHONES = "M4 13.5V12A8 8 0 0 1 20 12V13.5M4 13.5H6.8A1.2 1.2 0 0 1 8 14.7V18.3A1.2 1.2 0 0 1 6.8 19.5H5.5A1.5 1.5 0 0 1 4 18ZM17.2 13.5H20V18A1.5 1.5 0 0 1 18.5 19.5H17.2A1.2 1.2 0 0 1 16 18.3V14.7A1.2 1.2 0 0 1 17.2 13.5Z"
    const val SHARE = "M18 5.5A2.5 2.5 0 1 0 18 10.5A2.5 2.5 0 1 0 18 5.5M6 9.5A2.5 2.5 0 1 0 6 14.5A2.5 2.5 0 1 0 6 9.5M18 14.5A2.5 2.5 0 1 0 18 19.5A2.5 2.5 0 1 0 18 14.5M8.2 10.8L15.8 7.2M8.2 13.2L15.8 16.8"
    const val EXPORT = "M12 3.5V14.5M7.5 8L12 3.5L16.5 8M4.5 15V18.5A1.5 1.5 0 0 0 6 20H18A1.5 1.5 0 0 0 19.5 18.5V15"
    const val IMPORT = "M12 14.5V3.5M7.5 10L12 14.5L16.5 10M4.5 15V18.5A1.5 1.5 0 0 0 6 20H18A1.5 1.5 0 0 0 19.5 18.5V15"
    const val BOOK_OPEN = "M12 6.5V19.5M12 6.5C10.2 5 7.4 4.5 4.5 5V18C7.4 17.5 10.2 18 12 19.5M12 6.5C13.8 5 16.6 4.5 19.5 5V18C16.6 17.5 13.8 18 12 19.5"
    const val CODE_SCRIPT = "M14.5 3.5H6.5A1.5 1.5 0 0 0 5 5V19A1.5 1.5 0 0 0 6.5 20.5H17.5A1.5 1.5 0 0 0 19 19V8ZM14.5 3.5V8H19M10 12.5L8.2 14.5L10 16.5M14 12.5L15.8 14.5L14 16.5"
    const val KEY = "M15 9A3.5 3.5 0 1 1 8.4 10.7L3.5 15.6V19.5H7.4V17H9.8V14.6H12L13.3 13.3A3.5 3.5 0 0 1 15 9M16.5 8A0.8 0.8 0 1 0 16.5 9.6A0.8 0.8 0 1 0 16.5 8"
    const val BACKUP = "M5.5 15A4 4 0 0 1 6.5 7.2A5.5 5.5 0 0 1 17.3 8.2A3.8 3.8 0 0 1 18 15.5M12 11.5V19.5M9 16.5L12 19.5L15 16.5"
    const val SLIDERS = "M4 6.5H10M14 6.5H20M10 4.5V8.5M4 12H14M18 12H20M14 10V14M4 17.5H7M11 17.5H20M7 15.5V19.5"
    const val TEXT_SIZE = "M4 7.5H14M9 7.5V18.5M14 11.5H20M17 11.5V18.5"
    const val TERMINAL = "M4.5 6.5A1.5 1.5 0 0 1 6 5H18A1.5 1.5 0 0 1 19.5 6.5V17.5A1.5 1.5 0 0 1 18 19H6A1.5 1.5 0 0 1 4.5 17.5ZM7.5 10L10.5 12.5L7.5 15M12 15H16.5"
    const val COOKIE = "M12 3.5A8.5 8.5 0 1 0 20.5 12A3 3 0 0 1 17.5 9A2.5 2.5 0 0 1 15 6.5A3 3 0 0 1 12 3.5M9 10.5A0.8 0.8 0 1 0 9 12.1A0.8 0.8 0 1 0 9 10.5M13.5 14A0.8 0.8 0 1 0 13.5 15.6A0.8 0.8 0 1 0 13.5 14M9.5 15.5A0.8 0.8 0 1 0 9.5 17.1A0.8 0.8 0 1 0 9.5 15.5"
    const val HEART = "M12 20.2C12 20.2 4 14.8 4 9.2A4.4 4.4 0 0 1 12 6.8A4.4 4.4 0 0 1 20 9.2C20 14.8 12 20.2 12 20.2Z"
    const val MOSAIC = "M4 5.5A1.5 1.5 0 0 1 5.5 4H10.5V11H4ZM13.5 4H18.5A1.5 1.5 0 0 1 20 5.5V9.5H13.5ZM4 13.5H10.5V20H5.5A1.5 1.5 0 0 1 4 18.5ZM13.5 12H20V18.5A1.5 1.5 0 0 1 18.5 20H13.5Z"
    const val BANK = "M3.5 9.5L12 4L20.5 9.5ZM5.5 9.5V17.5M9.5 9.5V17.5M14.5 9.5V17.5M18.5 9.5V17.5M3.5 19.5H20.5"
    const val PERSON = "M12 4.5A3.5 3.5 0 1 0 12 11.5A3.5 3.5 0 1 0 12 4.5M5 19.5C5 16.5 8 14.5 12 14.5C16 14.5 19 16.5 19 19.5"
    const val CHECK_CIRCLE = "M3.5 12A8.5 8.5 0 1 0 20.5 12A8.5 8.5 0 1 0 3.5 12M8.5 12.2L10.8 14.5L15.8 9.5"
    const val GESTURE = "M10 9.5V4.5A2 2 0 0 0 6 4.5V14.2M10 10V9A2 2 0 0 1 14 9V10M14 10A2 2 0 0 1 18 10V11M18 11A2 2 0 0 1 21.5 11V14A7.8 7.8 0 0 1 13.7 21.5H12.3C9.6 21.5 7.9 20.7 6.5 19.3L3 15.8A1.9 1.9 0 0 1 5.7 13.1L7.2 14.6"
    const val CLOCK = "M3.5 12A8.5 8.5 0 1 0 20.5 12A8.5 8.5 0 1 0 3.5 12M12 7.5V12L15 13.8"

    private val pathCache = LruCache<String, Path>(160)
    private val bitmapCache = LruCache<String, Bitmap>(32)

    private fun cachedPath(pathData: String, sizePx: Int): Path {
        val key = "$sizePx:$pathData"
        synchronized(pathCache) {
            pathCache.get(key)?.let { return it }
            val built = SvgPathParser.parseToPath(pathData, sizePx / 24f)
            pathCache.put(key, built)
            return built
        }
    }

    fun stroke(ctx: Context, pathData: String, color: Int, sizeDp: Float = 20f, strokeDp: Float = 1.65f): Drawable {
        val px = YueTheme.dp(ctx, sizeDp).coerceAtLeast(14)
        val strokePx = YueTheme.dpF(ctx, strokeDp).coerceAtLeast(1.8f)
        return VectorDrawable(cachedPath(pathData, px), px, color, strokePx, fill = false)
    }

    fun fill(ctx: Context, pathData: String, color: Int, sizeDp: Float = 20f): Drawable {
        val px = YueTheme.dp(ctx, sizeDp).coerceAtLeast(14)
        return VectorDrawable(cachedPath(pathData, px), px, color, 0f, fill = true)
    }

    /** Create a crisp CENTER-scaled icon ImageView so vector strokes NEVER distort or bloat. */
    fun iconView(
        ctx: Context,
        pathData: String,
        color: Int,
        iconDp: Float = 20f,
        boxDp: Float = 44f,
        strokeDp: Float = 1.65f,
        fill: Boolean = false
    ): ImageView {
        val boxPx = YueTheme.dp(ctx, boxDp)
        return ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(if (fill) fill(ctx, pathData, color, iconDp) else stroke(ctx, pathData, color, iconDp, strokeDp))
            layoutParams = LinearLayout.LayoutParams(boxPx, boxPx)
        }
    }

    /** Signature Tịch Phong Crescent Moon + Tapered Silk Wind + Guiding Star brand emblem Drawable. */
    fun brandEmblem(ctx: Context, accentColor: Int, sizeDp: Float = 44f): Drawable {
        val px = YueTheme.dp(ctx, sizeDp).coerceAtLeast(32)
        val moonPath = cachedPath(YUE_MOON, px)
        val windPath = cachedPath(YUE_WIND, px)
        val starPath = cachedPath(YUE_STAR, px)
        return object : Drawable() {
            private val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                style = Paint.Style.FILL
            }
            private val windPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = YueTheme.withAlpha(accentColor, 225)
                style = Paint.Style.FILL
            }
            private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                style = Paint.Style.FILL
            }
            override fun draw(canvas: Canvas) {
                val b = bounds
                canvas.save()
                canvas.translate(b.left + (b.width() - px) * 0.5f, b.top + (b.height() - px) * 0.5f)
                canvas.drawPath(moonPath, moonPaint)
                canvas.drawPath(windPath, windPaint)
                canvas.drawPath(starPath, starPaint)
                canvas.restore()
            }
            override fun setAlpha(alpha: Int) { moonPaint.alpha = alpha; windPaint.alpha = alpha; starPaint.alpha = alpha }
            override fun setColorFilter(cf: ColorFilter?) { moonPaint.colorFilter = cf; windPaint.colorFilter = cf; starPaint.colorFilter = cf }
            override fun getIntrinsicWidth(): Int = px
            override fun getIntrinsicHeight(): Int = px
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun renderBitmap(ctx: Context, pathData: String, color: Int, sizeDp: Float = 24f): Bitmap {
        val px = YueTheme.dp(ctx, sizeDp).coerceAtLeast(24)
        val key = "bmp:$px:$color:$pathData"
        synchronized(bitmapCache) {
            bitmapCache.get(key)?.let { if (!it.isRecycled) return it }
            val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val d = stroke(ctx, pathData, color, sizeDp)
            d.setBounds(0, 0, px, px)
            d.draw(canvas)
            bitmapCache.put(key, bmp)
            return bmp
        }
    }

    private class VectorDrawable(
        private val path: Path,
        private val sizePx: Int,
        color: Int,
        strokePx: Float,
        fill: Boolean
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = if (fill) Paint.Style.FILL else Paint.Style.STROKE
            strokeWidth = strokePx
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val dx = b.left + (b.width() - sizePx) * 0.5f
            val dy = b.top + (b.height() - sizePx) * 0.5f
            canvas.save()
            canvas.translate(dx, dy)
            canvas.drawPath(path, paint)
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        override fun getIntrinsicWidth(): Int = sizePx
        override fun getIntrinsicHeight(): Int = sizePx

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
