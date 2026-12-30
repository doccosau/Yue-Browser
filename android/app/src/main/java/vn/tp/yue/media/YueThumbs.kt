package vn.tp.yue.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.webkit.CookieManager
import vn.tp.yue.core.UserAgentManager
import vn.tp.yue.nativecore.YueNative
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Thumbnails and quick facts for media: the original cover from the page, a frame read from the
 * video itself (over the network or from the file), album art, APK icons and PDF first pages.
 * Everything is small (about 320 px) and cached in memory; downloads keep theirs as a JPEG/PNG.
 */
object YueThumbs {

    /** What a quick look at a link says: exact size, real type, and, for videos, length and frame size. */
    data class Info(
        val sizeBytes: Long = -1L,
        val contentType: String = "",
        val httpCode: Int = 0,
        val durationMs: Long = 0L,
        val width: Int = 0,
        val height: Int = 0
    ) {
        /** A page or an API answer that only looked like media. */
        val isNotMedia: Boolean
            get() = httpCode in 200..299 && (contentType.startsWith("text/") || contentType.contains("json") || contentType.contains("xml") && !contentType.contains("dash"))
    }

    private const val THUMB_PX = 320
    private const val MAX_IMAGE_BYTES = 4L * 1024L * 1024L

    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val infos = ConcurrentHashMap<String, Info>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val exec = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    fun cached(key: String): Bitmap? = cache.get(key)
    fun info(url: String): Info? = infos[url]

    /**
     * Loads a thumbnail for a link in the background and calls [done] on the main thread.
     * [coverUrl] is the original cover; without one, a frame is read from [mediaUrl] when it is a
     * video. [done] gets null when nothing could be found.
     */
    fun loadForLink(
        ctx: Context,
        key: String,
        coverUrl: String,
        mediaUrl: String,
        isVideo: Boolean,
        referer: String,
        incognito: Boolean,
        done: (Bitmap?) -> Unit
    ) {
        cache.get(key)?.let { done(it); return }
        if (key in failed || !inFlight.add(key)) return
        val app = ctx.applicationContext
        exec.execute {
            var bmp: Bitmap? = null
            if (coverUrl.startsWith("http")) bmp = fetchImage(app, coverUrl, referer, incognito)
            if (bmp == null && isVideo && mediaUrl.startsWith("http")) bmp = frameFromUrl(app, mediaUrl, referer, incognito)
            inFlight.remove(key)
            if (bmp != null) cache.put(key, bmp) else failed.add(key)
            main.post { done(bmp) }
        }
    }

    /** Size and type of a link from a one-byte range request; also frame size and length for videos. */
    fun probe(ctx: Context, url: String, referer: String, incognito: Boolean, isVideo: Boolean, done: (Info) -> Unit) {
        infos[url]?.let { done(it); return }
        if (!inFlight.add("i:$url")) return
        val app = ctx.applicationContext
        exec.execute {
            var info = probeHttp(app, url, referer, incognito)
            if (isVideo && !info.isNotMedia && info.httpCode in 200..299) {
                metaFromUrl(app, url, referer, incognito)?.let { m ->
                    info = info.copy(durationMs = m.durationMs, width = m.width, height = m.height)
                }
            }
            infos[url] = info
            inFlight.remove("i:$url")
            main.post { done(info) }
        }
    }

    /** Thumbnail of a downloaded file, saved next to its record; null when the type has none. */
    fun fromLocalFile(ctx: Context, file: File, mime: String, name: String): Bitmap? {
        val m = mime.lowercase()
        val n = name.lowercase()
        return runCatching {
            when {
                m.startsWith("video/") || n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".webm") || n.endsWith(".mov") ->
                    MediaMetadataRetriever().useRetriever { r ->
                        r.setDataSource(file.absolutePath)
                        r.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: r.frameAtTime
                    }?.let { scale(it) }
                m.startsWith("audio/") || n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".flac") ->
                    MediaMetadataRetriever().useRetriever { r ->
                        r.setDataSource(file.absolutePath)
                        r.embeddedPicture
                    }?.let { decodeSampled(it) }
                m.startsWith("image/") -> decodeFileSampled(file)
                m == "application/vnd.android.package-archive" || n.endsWith(".apk") -> apkIcon(ctx, file)
                m == "application/pdf" || n.endsWith(".pdf") -> pdfFirstPage(file)
                else -> null
            }
        }.getOrNull()
    }

    fun loadFile(path: String, done: (Bitmap?) -> Unit) {
        cache.get(path)?.let { done(it); return }
        if (path in failed || !inFlight.add(path)) return
        exec.execute {
            val bmp = runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
            inFlight.remove(path)
            if (bmp != null) cache.put(path, bmp) else failed.add(path)
            main.post { done(bmp) }
        }
    }

    fun loadFileNow(path: String): Bitmap? =
        cache.get(path) ?: runCatching { BitmapFactory.decodeFile(path) }.getOrNull()?.also { cache.put(path, it) }

    /** Fetches an image link and returns it scaled down; for saving a download's original cover. */
    fun fetchImageNow(ctx: Context, url: String, referer: String, incognito: Boolean): Bitmap? =
        fetchImage(ctx.applicationContext, url, referer, incognito)

    fun save(bmp: Bitmap, file: File): Boolean = runCatching {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out ->
            // Icons keep their transparency; photos and frames are fine as JPEG.
            if (bmp.hasAlpha()) bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            else bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        }
        true
    }.getOrDefault(false)

    fun thumbDir(ctx: Context): File = File(ctx.applicationContext.filesDir, "dl_thumbs")

    fun forget(path: String) {
        if (path.isEmpty()) return
        cache.remove(path)
        failed.remove(path)
        runCatching { File(path).delete() }
    }

    // ---------------------------------------------------------------------------------------

    private inline fun <T> MediaMetadataRetriever.useRetriever(block: (MediaMetadataRetriever) -> T): T =
        try { block(this) } finally { runCatching { release() } }

    private fun headers(ctx: Context, url: String, referer: String, incognito: Boolean): Map<String, String> {
        val h = HashMap<String, String>()
        h["User-Agent"] = UserAgentManager.cleanMobileUserAgent(ctx)
        val effRef = vn.tp.yue.downloads.DownloadHeaders.platformRefererFor(url).ifBlank { referer }
        if (effRef.isNotEmpty()) h["Referer"] = effRef
        // Cookies only go back to the site the page itself is on, never to third parties.
        if (!incognito && url.startsWith("https://") &&
            YueNative.nativeExtractOrigin(url) == YueNative.nativeExtractOrigin(referer)
        ) {
            CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotEmpty() }?.let { h["Cookie"] = it }
        }
        return h
    }

    private fun open(ctx: Context, url: String, referer: String, incognito: Boolean, range: String?): HttpURLConnection? {
        var current = url
        repeat(6) {
            val conn = (vn.tp.yue.core.YueNetBypass.open(URL(current)) as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 8_000
                readTimeout = 10_000
                for ((k, v) in headers(ctx, current, referer, incognito)) setRequestProperty(k, v)
                if (range != null) setRequestProperty("Range", range)
            }
            val code = try { conn.responseCode } catch (_: Exception) { conn.disconnect(); return null }
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location").orEmpty()
                conn.disconnect()
                if (loc.isEmpty()) return null
                current = URL(URL(current), loc).toString()
                if (!current.startsWith("http")) return null
                return@repeat
            }
            return conn
        }
        return null
    }

    private fun probeHttp(ctx: Context, url: String, referer: String, incognito: Boolean): Info {
        val conn = runCatching { open(ctx, url, referer, incognito, "bytes=0-0") }.getOrNull() ?: return Info()
        return try {
            val code = conn.responseCode
            val ct = conn.contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            val size = when (code) {
                206 -> conn.getHeaderField("Content-Range").orEmpty().substringAfterLast('/', "").toLongOrNull() ?: -1L
                200 -> if (Build.VERSION.SDK_INT >= 24) conn.contentLengthLong else conn.contentLength.toLong()
                else -> -1L
            }
            Info(sizeBytes = size, contentType = ct, httpCode = code)
        } catch (_: Exception) {
            Info()
        } finally {
            conn.disconnect()
        }
    }

    private class VideoMeta(val durationMs: Long, val width: Int, val height: Int)

    private fun metaFromUrl(ctx: Context, url: String, referer: String, incognito: Boolean): VideoMeta? = runCatching {
        MediaMetadataRetriever().useRetriever { r ->
            r.setDataSource(url, headers(ctx, url, referer, incognito))
            VideoMeta(
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            )
        }
    }.getOrNull()

    private fun frameFromUrl(ctx: Context, url: String, referer: String, incognito: Boolean): Bitmap? = runCatching {
        MediaMetadataRetriever().useRetriever { r ->
            r.setDataSource(url, headers(ctx, url, referer, incognito))
            r.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: r.frameAtTime
        }?.let { scale(it) }
    }.getOrNull()

    private fun fetchImage(ctx: Context, url: String, referer: String, incognito: Boolean): Bitmap? {
        val conn = runCatching { open(ctx, url, referer, incognito, null) }.getOrNull() ?: return null
        return try {
            if (conn.responseCode !in 200..299) return null
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_IMAGE_BYTES) return null
                    out.write(buf, 0, n)
                }
            }
            decodeSampled(out.toByteArray())
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun sampleSize(w: Int, h: Int): Int {
        var s = 1
        while (w / (s * 2) >= THUMB_PX && h / (s * 2) >= THUMB_PX) s *= 2
        return s
    }

    private fun decodeSampled(bytes: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(o.outWidth, o.outHeight) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.let { scale(it) }
    }

    private fun decodeFileSampled(file: File): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(o.outWidth, o.outHeight) }
        return BitmapFactory.decodeFile(file.absolutePath, opts)?.let { scale(it) }
    }

    private fun scale(src: Bitmap): Bitmap {
        val longest = maxOf(src.width, src.height)
        if (longest <= THUMB_PX) return src
        val f = THUMB_PX.toFloat() / longest
        val out = Bitmap.createScaledBitmap(src, (src.width * f).toInt().coerceAtLeast(1), (src.height * f).toInt().coerceAtLeast(1), true)
        if (out !== src) src.recycle()
        return out
    }

    private fun apkIcon(ctx: Context, file: File): Bitmap? {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val info = pm.getPackageArchiveInfo(file.absolutePath, 0) ?: return null
        val ai = info.applicationInfo ?: return null
        ai.sourceDir = file.absolutePath
        ai.publicSourceDir = file.absolutePath
        val d = ai.loadIcon(pm) ?: return null
        val px = 192
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, px, px)
        d.draw(c)
        return bmp
    }

    private fun pdfFirstPage(file: File): Bitmap? {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                if (r.pageCount <= 0) return null
                r.openPage(0).use { page ->
                    val f = THUMB_PX.toFloat() / maxOf(page.width, page.height)
                    val bmp = Bitmap.createBitmap((page.width * f).toInt().coerceAtLeast(1), (page.height * f).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bmp
                }
            }
        }
    }
}
