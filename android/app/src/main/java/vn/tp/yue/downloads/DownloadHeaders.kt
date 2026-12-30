package vn.tp.yue.downloads

import java.net.URI
import java.util.Locale

/**
 * Smart request header profile selection for universal HTTP downloads.
 *
 * Third-party video downloaders (e.g. dlpanda, snaptik, savefrom) and hotlink-protected CDNs
 * (e.g. XHS/xhscdn, Douyin, TikTok) frequently return HTTP 403 when given a mismatched Referer,
 * missing Origin/Accept, wrong User-Agent, or redundant HEAD/Range probes.
 */
object DownloadHeaders {

    data class HeaderProfile(
        val label: String,
        val referer: String,
        val origin: String,
        val userAgent: String
    )

    private val ONE_SHOT_PROXY_HOSTS = listOf(
        "dlpanda", "snaptik", "ssstik", "tikmate", "savefrom", "y2mate", "cobalt",
        "yt1s", "snapinsta", "fastdl", "tiktokio", "musicaldown", "savetik"
    )

    private val SENSITIVE_CDN_HOSTS = listOf(
        "xhscdn", "xhslink", "rednotecdn", "douyinvod", "tiktokcdn", "tiktokv", "fbcdn", "cdninstagram"
    )

    private val SIGNED_QUERY_KEYS = listOf(
        "token=", "sign=", "sig=", "signature=", "expires=", "expire=", "exp=",
        "auth=", "policy=", "key-pair-id=", "x-amz-", "x-oss-", "wssecret=", "hdnea=",
        "oh=", "oe="
    )

    private val NON_HTML_EXTS = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "avi", "flv", "ts", "m4s",
        "mp3", "m4a", "aac", "ogg", "flac", "wav", "opus",
        "jpg", "jpeg", "png", "webp", "gif", "avif", "bmp",
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "apk", "apkm", "xapk", "apks", "apkb", "apkx", "aab",
        "jar", "xpi", "crx", "epub", "cbz", "cbr", "yth", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx"
    )

    /** True only for one-shot third-party download intermediaries whose tokens may burn on multi-range probes. */
    fun isOneShotProxyUrl(url: String): Boolean {
        val host = hostOf(url)
        return ONE_SHOT_PROXY_HOSTS.any { host.contains(it) }
    }

    /** True when pre-probing with HEAD could consume a one-time token or trigger anti-bot 403s. */
    fun isSensitiveOrSignedUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        val host = hostOf(url)
        if (ONE_SHOT_PROXY_HOSTS.any { host.contains(it) }) return true
        if (SENSITIVE_CDN_HOSTS.any { host.contains(it) }) return true
        val qIdx = lower.indexOf('?')
        if (qIdx >= 0) {
            val query = lower.substring(qIdx + 1)
            if (SIGNED_QUERY_KEYS.any { query.contains(it) }) return true
        }
        val path = pathOf(url).lowercase(Locale.ROOT)
        return path.contains("/download") && qIdx >= 0
    }

    /** Extracts total byte length from an HTTP `Content-Range` header (e.g. `bytes 0-1023/4096` -> `4096`). */
    fun parseContentRangeTotal(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash + 1 >= header.length) return -1L
        val total = header.substring(slash + 1).trim()
        if (total == "*") return -1L
        return total.toLongOrNull()?.takeIf { it > 0L } ?: -1L
    }

    fun originOf(url: String): String {
        if (url.isBlank()) return ""
        return runCatching {
            val u = URI(url)
            val scheme = u.scheme?.lowercase(Locale.ROOT) ?: return ""
            if (scheme != "http" && scheme != "https") return ""
            val auth = u.rawAuthority?.takeIf { it.isNotBlank() } ?: return ""
            "$scheme://$auth"
        }.getOrDefault("")
    }

    private fun hostOf(url: String): String =
        runCatching { URI(url).host?.lowercase(Locale.ROOT).orEmpty() }.getOrDefault("")

    private fun pathOf(url: String): String =
        runCatching { URI(url).rawPath.orEmpty() }.getOrDefault("")

    /** Canonical platform Referer for well-known media CDNs that reject third-party referers. */
    fun platformRefererFor(url: String): String {
        val h = hostOf(url)
        return when {
            h.contains("xhscdn.com") || h.contains("xiaohongshu.com") || h.contains("xhslink.com") -> "https://www.xiaohongshu.com/"
            h.contains("rednotecdn.com") || h.contains("rednote.com") || h.contains("rednote.io") -> "https://www.rednote.com/"
            h.contains("douyinvod.com") || h.contains("douyinpic.com") || h.contains("bytecdn") ||
                h.contains("ibytedtos") || h.contains("snssdk.com") -> "https://www.douyin.com/"
            h.contains("tiktokcdn") || h.contains("tiktokv.com") -> "https://www.tiktok.com/"
            h.contains("fbcdn.net") -> "https://www.facebook.com/"
            h.contains("cdninstagram.com") -> "https://www.instagram.com/"
            h.contains("bilivideo") || h.contains("hdslb.com") -> "https://www.bilibili.com/"
            h.contains("twimg.com") -> "https://x.com/"
            h.contains("redd.it") || h.contains("redditmedia.com") -> "https://www.reddit.com/"
            h.contains("vimeocdn.com") -> "https://vimeo.com/"
            h.contains("dmcdn.net") -> "https://www.dailymotion.com/"
            h.contains("sinaimg.cn") || h.contains("weibocdn.com") -> "https://weibo.com/"
            h.contains("sndcdn.com") -> "https://soundcloud.com/"
            h.contains("bcbits.com") -> "https://bandcamp.com/"
            else -> ""
        }
    }

    /** Builds a deduplicated fallback ladder of header profiles to try on HTTP 400/401/403/405/416. */
    fun buildHeaderProfiles(
        url: String,
        pageUrl: String,
        tabUa: String,
        mobileUa: String,
        ruleReferer: String
    ): List<HeaderProfile> {
        val effUa = tabUa.ifBlank { mobileUa }
        val pageOrigin = originOf(pageUrl)
        val targetOrigin = originOf(url)
        val platformRef = platformRefererFor(url)
        val platformOrigin = originOf(platformRef)
        val crossOriginPlatformCdn = platformRef.isNotEmpty() && pageOrigin != platformOrigin

        val candidates = ArrayList<HeaderProfile>(6)
        if (crossOriginPlatformCdn) {
            candidates += HeaderProfile("platform_referer", platformRef, "", effUa)
            candidates += HeaderProfile("no_referer", "", "", effUa)
            if (ruleReferer.isNotEmpty()) candidates += HeaderProfile("page_referer", ruleReferer, "", effUa)
            if (pageOrigin.isNotEmpty()) candidates += HeaderProfile("page_origin", "$pageOrigin/", pageOrigin, effUa)
            if (targetOrigin.isNotEmpty()) candidates += HeaderProfile("target_origin", "$targetOrigin/", "", effUa)
        } else {
            if (ruleReferer.isNotEmpty()) candidates += HeaderProfile("page_referer", ruleReferer, "", effUa)
            candidates += HeaderProfile("no_referer", "", "", effUa)
            if (pageOrigin.isNotEmpty()) candidates += HeaderProfile("page_origin", "$pageOrigin/", pageOrigin, effUa)
            if (targetOrigin.isNotEmpty()) candidates += HeaderProfile("target_origin", "$targetOrigin/", "", effUa)
            if (platformRef.isNotEmpty()) candidates += HeaderProfile("platform_referer", platformRef, "", effUa)
        }
        if (mobileUa.isNotBlank() && mobileUa != effUa) {
            candidates += HeaderProfile("mobile_no_referer", "", "", mobileUa)
            if (platformRef.isNotEmpty()) candidates += HeaderProfile("mobile_platform_referer", platformRef, "", mobileUa)
        }

        val seen = HashSet<Triple<String, String, String>>()
        val out = ArrayList<HeaderProfile>(candidates.size)
        for (p in candidates) {
            val key = Triple(p.referer, p.origin, p.userAgent)
            if (seen.add(key)) out.add(p)
        }
        return out
    }

    /** True when the server returned an error/challenge HTML page instead of the requested binary/media file. */
    fun isUnexpectedHtml(expectedName: String, expectedMime: String, responseMime: String): Boolean {
        val resp = responseMime.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (resp != "text/html" && resp != "application/xhtml+xml") return false
        val expMime = expectedMime.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (expMime == "text/html" || expMime == "application/xhtml+xml") return false
        val ext = expectedName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in setOf("html", "htm", "xhtml", "mht", "mhtml", "xml", "txt")) return false
        return ext in NON_HTML_EXTS || expMime.startsWith("video/") || expMime.startsWith("audio/") ||
            expMime.startsWith("image/") || expMime == "application/pdf" || expMime == "application/zip" ||
            expMime == "application/vnd.android.package-archive"
    }

    fun shouldRetryWithNextProfile(httpCode: Int): Boolean =
        httpCode == 400 || httpCode == 401 || httpCode == 403 || httpCode == 405 || httpCode == 416
}
