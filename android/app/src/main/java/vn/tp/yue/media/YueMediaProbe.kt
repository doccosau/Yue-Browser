package vn.tp.yue.media

import android.webkit.CookieManager
import vn.tp.yue.downloads.DownloadCoordinator
import vn.tp.yue.downloads.DownloadHeaders
import vn.tp.yue.downloads.YueDash
import vn.tp.yue.downloads.YueNetRetry
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.core.YueNetBypass
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Parallel media stream probe (max 5s budget):
 * - Reads MP4 `mvhd` / `tkhd` / `stsd` from the first 4 KB to get real duration, resolution & codec
 * - Marks dead links (`404/403/410/...`) and hides child variants covered by a master playlist
 * - Sorts results so streams matching `window.__yueNowPlaying()` duration appear first
 */
object YueMediaProbe {

    private const val BUDGET_MS = 5_000L
    private const val HEAD_BYTES = 4096
    private val pool = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "YueMediaProbe").apply { isDaemon = true }
    }

    data class Info(
        val url: String,
        val isPlaylist: Boolean,
        var bytes: Long = -1L,
        var seconds: Double = 0.0,
        var height: Int = 0,
        var codec: String = "",
        var dead: Boolean = false,
        var resolvedUrl: String = "",
        val parts: MutableSet<String> = HashSet()
    )

    /** Only 404/410 prove a media link is gone; 403/401/400/405/416 often come from strict probe headers. */
    fun isDefinitelyDeadHttp(code: Int): Boolean = code == 404 || code == 410

    fun look(
        urls: List<String>,
        refererOf: (String) -> String,
        ua: String,
        incognito: Boolean
    ): List<Info> {
        if (urls.isEmpty()) return emptyList()
        val unique = urls.distinct().take(24)
        val out = ArrayList<Info>(unique.size)
        val latch = CountDownLatch(unique.size)
        val deadline = System.nanoTime() + BUDGET_MS * 1_000_000L
        for (u in unique) {
            val isPl = isPlaylistUrl(u)
            val info = Info(u, isPl)
            out += info
            pool.execute {
                try {
                    if (System.nanoTime() < deadline) {
                        fill(info, refererOf(u), ua, incognito)
                    }
                } catch (e: YueNetRetry.HttpError) {
                    info.dead = isDefinitelyDeadHttp(e.code)
                } catch (_: Throwable) {
                } finally {
                    latch.countDown()
                }
            }
        }
        try {
            latch.await(BUDGET_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return out
    }

    private fun isPlaylistUrl(url: String): Boolean {
        val p = url.substringBefore('#').substringBefore('?').lowercase(Locale.ROOT)
        return p.endsWith(".m3u8") || p.endsWith(".mpd")
    }

    private fun fill(info: Info, referer: String, ua: String, incognito: Boolean) {
        val candidates = XhsExtractor.originMirrorUrls(info.url)
        val profiles = DownloadHeaders.buildHeaderProfiles(info.url, referer, ua, ua, referer)
            .take(3)
            .ifEmpty { listOf(DownloadHeaders.HeaderProfile("default", referer, "", ua)) }
        if (!info.isPlaylist) {
            var lastErr: YueNetRetry.HttpError? = null
            var allMissing = candidates.isNotEmpty()
            for (cand in candidates) {
                var mirrorMissing = false
                for (prof in profiles) {
                    val cookie = if (incognito || !sameOrigin(cand, referer)) null else cookieFor(cand)
                    val head = ByteArray(HEAD_BYTES)
                    try {
                        info.bytes = sizeAndHead(cand, prof.referer, prof.userAgent, cookie, head)
                        readMp4Head(head, info)
                        if (cand != info.url) info.resolvedUrl = cand
                        info.dead = false
                        return
                    } catch (e: YueNetRetry.HttpError) {
                        lastErr = e
                        if (isDefinitelyDeadHttp(e.code)) {
                            mirrorMissing = true
                            break
                        }
                        if (!DownloadHeaders.shouldRetryWithNextProfile(e.code)) {
                            allMissing = false
                            break
                        }
                    } catch (_: IOException) {
                        allMissing = false
                        break
                    }
                }
                if (!mirrorMissing) allMissing = false
            }
            if (allMissing && lastErr != null) throw lastErr
            return
        }
        val cookie = if (incognito || !sameOrigin(info.url, referer)) null else cookieFor(info.url)
        val prof = profiles.first()
        val text = fetchSmallText(info.url, prof.referer, prof.userAgent, cookie) ?: return
        if (YueDash.looksLike(text)) {
            runCatching {
                val p = YueDash.parse(info.url, text)
                info.height = p.video.height
                info.seconds = p.video.durationSec
            }
            return
        }
        if (text.contains("#EXT-X-STREAM-INF")) {
            var bestH = 0
            for (line in text.lineSequence()) {
                val l = line.trim()
                if (l.startsWith("#EXT-X-STREAM-INF")) {
                    val m = RES_RX.find(l)
                    if (m != null) {
                        val w = m.groupValues[1].toIntOrNull() ?: 0
                        val h = m.groupValues[2].toIntOrNull() ?: 0
                        val s = minOf(w, h).takeIf { it > 0 } ?: h
                        if (s > bestH) bestH = s
                    }
                } else if (l.isNotEmpty() && !l.startsWith('#')) {
                    synchronized(info.parts) { info.parts.add(YueDash.resolveUri(info.url, l)) }
                }
            }
            if (bestH > 0) info.height = bestH
        } else if (text.contains("#EXTINF:")) {
            var total = 0.0
            for (line in text.lineSequence()) {
                if (line.startsWith("#EXTINF:")) {
                    total += line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                }
            }
            if (total > 0.0) info.seconds = total
        }
    }

    /** Parses MP4 `mvhd`, `tkhd`, and `stsd` boxes from the leading bytes. Pure JVM (unit-tested). */
    fun readMp4Head(b: ByteArray, out: Info) {
        val movie = findAscii(b, "mvhd", 0)
        if (movie >= 0 && movie + 36 <= b.size) {
            val wide = b[movie + 4].toInt() == 1
            val scale = int32(b, movie + if (wide) 24 else 16)
            val length = if (wide) (int32(b, movie + 28) shl 32) or int32(b, movie + 32) else int32(b, movie + 20)
            if (scale > 0L && length > 0L && length / scale < 360_000L) {
                out.seconds = length.toDouble() / scale.toDouble()
            }
        }
        var t = findAscii(b, "tkhd", 0)
        while (t >= 0) {
            val ver1 = t + 4 < b.size && b[t + 4].toInt() == 1
            val at = t + if (ver1) 92 else 80
            val side = if (at + 8 <= b.size) minOf(int32(b, at), int32(b, at + 4)) shr 16 else 0L
            if (side > 0L) {
                out.height = side.toInt()
                break
            }
            t = findAscii(b, "tkhd", t + 4)
        }
        val table = findAscii(b, "stsd", 0)
        if (table >= 0 && table + 20 <= b.size) {
            out.codec = String(b, table + 16, 4, StandardCharsets.ISO_8859_1)
        }
    }

    private fun findAscii(b: ByteArray, name: String, from: Int): Int {
        for (i in from..(b.size - 4)) {
            if (b[i] == name[0].code.toByte() && b[i + 1] == name[1].code.toByte() &&
                b[i + 2] == name[2].code.toByte() && b[i + 3] == name[3].code.toByte()
            ) return i
        }
        return -1
    }

    private fun int32(b: ByteArray, at: Int): Long =
        ((b[at].toLong() and 0xFF) shl 24) or
            ((b[at + 1].toLong() and 0xFF) shl 16) or
            ((b[at + 2].toLong() and 0xFF) shl 8) or
            (b[at + 3].toLong() and 0xFF)

    private fun sizeAndHead(url: String, referer: String, ua: String, cookie: String?, head: ByteArray): Long {
        val conn = (YueNetBypass.open(URL(url)) as HttpURLConnection)
        try {
            conn.connectTimeout = 4_000
            conn.readTimeout = 4_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Range", "bytes=0-${head.size - 1}")
            conn.setRequestProperty("Accept-Encoding", "identity")
            if (ua.isNotEmpty()) conn.setRequestProperty("User-Agent", ua)
            if (referer.startsWith("http")) conn.setRequestProperty("Referer", referer)
            if (!cookie.isNullOrEmpty()) conn.setRequestProperty("Cookie", cookie)
            val code = conn.responseCode
            if (code != 206 && code != 200) throw YueNetRetry.HttpError(code)
            val range = conn.getHeaderField("Content-Range")
            val slash = range?.lastIndexOf('/') ?: -1
            conn.inputStream.use { inp ->
                var n = 0
                while (n < head.size) {
                    val r = inp.read(head, n, head.size - n)
                    if (r <= 0) break
                    n += r
                }
                if (n == 0) return 0L
            }
            if (code == 200) return conn.contentLengthLong
            return if (slash < 0) -1L else range!!.substring(slash + 1).trim().toLongOrNull() ?: -1L
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchSmallText(url: String, referer: String, ua: String, cookie: String?): String? {
        val conn = (YueNetBypass.open(URL(url)) as HttpURLConnection)
        try {
            conn.connectTimeout = 4_000
            conn.readTimeout = 4_000
            conn.instanceFollowRedirects = true
            if (ua.isNotEmpty()) conn.setRequestProperty("User-Agent", ua)
            if (referer.startsWith("http")) conn.setRequestProperty("Referer", referer)
            if (!cookie.isNullOrEmpty()) conn.setRequestProperty("Cookie", cookie)
            val code = conn.responseCode
            if (code != 200) throw YueNetRetry.HttpError(code)
            conn.inputStream.use { inp ->
                val buf = ByteArray(16 * 1024)
                val out = java.io.ByteArrayOutputStream()
                while (out.size() < 512 * 1024) {
                    val r = inp.read(buf)
                    if (r <= 0) break
                    out.write(buf, 0, r)
                }
                return out.toString("UTF-8")
            }
        } catch (e: IOException) {
            if (e is YueNetRetry.HttpError) throw e
            return null
        } finally {
            conn.disconnect()
        }
    }

    fun cookieFor(url: String): String? = runCatching {
        CookieManager.getInstance().getCookie(url)
    }.getOrNull()

    private fun sameOrigin(a: String, b: String): Boolean {
        val oa = DownloadHeaders.originOf(a)
        return oa.isNotEmpty() && oa.equals(DownloadHeaders.originOf(b), ignoreCase = true)
    }

    /** Drops dead links & master-covered child variants; ranks duration-match with now-playing first. */
    fun sort(input: List<Info>, preferred: String = "", playingSeconds: Double = 0.0): List<Info> {
        val covered = HashSet<String>()
        for (i in input) synchronized(i.parts) { covered.addAll(i.parts) }
        val out = input.filter { !it.dead && it.url !in covered }.toMutableList()
        if (out.isEmpty()) out.addAll(input)
        fun estSize(i: Info): Double = if (i.bytes > 0L) i.bytes.toDouble() else i.seconds * 125_000.0
        fun rank(i: Info): Double = when {
            playingSeconds > 0.0 && i.seconds > 0.0 && kotlin.math.abs(i.seconds - playingSeconds) < 5.0 -> 3e18 + estSize(i)
            i.url == preferred -> 2e18
            else -> estSize(i)
        }
        return out.sortedByDescending { rank(it) }
    }

    fun formatLabel(i: Info, badge: String): String {
        val parts = mutableListOf(badge)
        if (i.height > 0) parts += "${i.height}p"
        if (i.seconds > 0.0) {
            val s = Math.round(i.seconds)
            parts += if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
            else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
        }
        if (i.bytes > 0L) parts += DownloadCoordinator.formatSize(i.bytes)
        parts += YueNative.nativeExtractHost(i.url)
        return parts.filter { it.isNotBlank() }.joinToString(" \u2022 ")
    }

    private val RES_RX = Regex("RESOLUTION=(\\d+)x(\\d+)")
}
