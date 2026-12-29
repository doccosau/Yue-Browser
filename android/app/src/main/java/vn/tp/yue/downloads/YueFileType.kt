package vn.tp.yue.downloads

import java.io.File
import java.io.FileInputStream
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Magic-byte & Content-Type file type detector so downloaded files keep the right extension
 * even when served with generic names or `application/octet-stream`.
 * Pure Kotlin (no Android deps) for fast JVM unit tests.
 */
object YueFileType {

    private val extByMime = HashMap<String, String>()
    private val mimeByExt = HashMap<String, String>()

    private fun put(mime: String, ext: String, vararg more: String) {
        extByMime[mime] = ext
        if (!mimeByExt.containsKey(ext)) mimeByExt[ext] = mime
        for (e in more) {
            if (e.startsWith(".")) {
                if (!mimeByExt.containsKey(e)) mimeByExt[e] = mime
            } else if (!extByMime.containsKey(e)) {
                extByMime[e] = ext
            }
        }
    }

    init {
        put("image/jpeg", ".jpg", ".jpeg", ".jpe", ".jfif", "image/jpg", "image/pjpeg")
        put("image/png", ".png", "image/apng", "image/x-png")
        put("image/gif", ".gif")
        put("image/webp", ".webp")
        put("image/avif", ".avif")
        put("image/heic", ".heic", "image/heif", ".heif")
        put("image/bmp", ".bmp", "image/x-ms-bmp")
        put("image/svg+xml", ".svg")
        put("image/x-icon", ".ico", "image/vnd.microsoft.icon")
        put("image/tiff", ".tiff", ".tif")
        put("video/mp4", ".mp4", ".m4v")
        put("video/webm", ".webm")
        put("video/x-matroska", ".mkv")
        put("video/quicktime", ".mov")
        put("video/3gpp", ".3gp")
        put("video/mp2t", ".ts")
        put("video/x-msvideo", ".avi")
        put("video/x-flv", ".flv")
        put("audio/mpeg", ".mp3", "audio/mp3")
        put("audio/mp4", ".m4a", "audio/x-m4a", "audio/aac-mp4")
        put("audio/aac", ".aac")
        put("audio/ogg", ".ogg", ".oga")
        put("audio/opus", ".opus")
        put("audio/flac", ".flac", "audio/x-flac")
        put("audio/wav", ".wav", "audio/x-wav", "audio/wave", "audio/vnd.wave")
        put("audio/webm", ".weba")
        put("application/pdf", ".pdf")
        put("application/zip", ".zip", "application/x-zip-compressed")
        put("application/vnd.android.package-archive", ".apk", "application/x-apk", "application/vnd.apk")
        put("application/vnd.apkm", ".apkm", "application/vnd.android.apkm", "application/x-apkm")
        put("application/vnd.xapk", ".xapk", "application/vnd.android.xapk", "application/x-xapk", "application/xapk-package-archive")
        put("application/vnd.apks", ".apks", "application/vnd.android.apks", "application/x-apks")
        put("application/vnd.apkb", ".apkb")
        put("application/vnd.apkx", ".apkx")
        put("application/vnd.android.app-bundle", ".aab")
        put("application/java-archive", ".jar")
        put("application/x-xpinstall", ".xpi")
        put("application/x-chrome-extension", ".crx")
        put("application/vnd.comicbook+zip", ".cbz")
        put("application/vnd.comicbook-rar", ".cbr")
        put("application/x-rar-compressed", ".rar", "application/vnd.rar")
        put("application/x-7z-compressed", ".7z")
        put("application/gzip", ".gz", "application/x-gzip")
        put("application/x-tar", ".tar")
        put("application/x-bzip2", ".bz2")
        put("application/x-xz", ".xz")
        put("application/epub+zip", ".epub")
        put("application/vnd.oasis.opendocument.text", ".odt")
        put("application/vnd.oasis.opendocument.spreadsheet", ".ods")
        put("application/vnd.oasis.opendocument.presentation", ".odp")
        put("application/vnd.google-earth.kmz", ".kmz")
        put("application/vnd.tp.yue-theme", ".yth")
        put("application/vnd.tp.yue-backup", ".yuebak")
        put("application/json", ".json")
        put("application/msword", ".doc")
        put("application/vnd.openxmlformats-officedocument.wordprocessingml.document", ".docx")
        put("application/vnd.ms-excel", ".xls")
        put("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ".xlsx")
        put("application/vnd.ms-powerpoint", ".ppt")
        put("application/vnd.openxmlformats-officedocument.presentationml.presentation", ".pptx")
        put("text/plain", ".txt")
        put("text/csv", ".csv")
        put("text/html", ".html", ".htm")
        put("application/vnd.apple.mpegurl", ".m3u8", "application/x-mpegurl", "audio/mpegurl")
    }

    private val ZIP_SUBTYPE_MIMES = setOf(
        "application/vnd.android.package-archive",
        "application/vnd.apkm",
        "application/vnd.xapk",
        "application/vnd.apks",
        "application/vnd.apkb",
        "application/vnd.apkx",
        "application/vnd.android.app-bundle",
        "application/java-archive",
        "application/x-xpinstall",
        "application/x-chrome-extension",
        "application/vnd.comicbook+zip",
        "application/epub+zip",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.text",
        "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
        "application/vnd.google-earth.kmz",
        "application/vnd.tp.yue-theme"
    )

    fun cleanMime(header: String?): String? {
        if (header == null) return null
        val m = header.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (m.isEmpty() || m.indexOf('/') <= 0 || m == "application/octet-stream" ||
            m == "binary/octet-stream" || m == "application/download" ||
            m == "application/force-download" || m == "application/x-download" ||
            m == "application/unknown" || m == "application/x-unknown" ||
            m == "unknown/unknown" || m.endsWith("/*")
        ) return null
        return m
    }

    fun extForMime(mime: String?): String? = cleanMime(mime)?.let { extByMime[it] }

    fun mimeForName(name: String?): String? = extOf(name)?.let { mimeByExt[it] }

    fun extOf(name: String?): String? {
        if (name == null) return null
        val slash = maxOf(name.lastIndexOf('/'), name.lastIndexOf('\\'))
        val dot = name.lastIndexOf('.')
        if (dot <= slash + 1 || dot == name.length - 1 || name.length - dot > 8) return null
        val e = name.substring(dot).lowercase(Locale.ROOT)
        for (i in 1 until e.length) {
            val c = e[i]
            if (c !in 'a'..'z' && c !in '0'..'9') return null
        }
        return e
    }

    fun sniff(b: ByteArray?, rawLen: Int = b?.size ?: 0): String? {
        if (b == null) return null
        val len = minOf(rawLen, b.size)
        if (len < 4) return null
        if (u(b, 0) == 0xFF && u(b, 1) == 0xD8 && u(b, 2) == 0xFF) return "image/jpeg"
        if (u(b, 0) == 0x89 && isAscii(b, len, 1, "PNG")) return "image/png"
        if (isAscii(b, len, 0, "GIF8")) return "image/gif"
        if (isAscii(b, len, 0, "RIFF") && isAscii(b, len, 8, "WEBP")) return "image/webp"
        if (isAscii(b, len, 0, "RIFF") && isAscii(b, len, 8, "WAVE")) return "audio/wav"
        if (isAscii(b, len, 0, "RIFF") && isAscii(b, len, 8, "AVI ")) return "video/x-msvideo"
        if (isAscii(b, len, 0, "BM") && len >= 14 && u(b, 6) == 0 && u(b, 7) == 0 && u(b, 8) == 0 && u(b, 9) == 0) {
            return "image/bmp"
        }
        if (u(b, 0) == 0 && u(b, 1) == 0 && u(b, 2) == 1 && u(b, 3) == 0) return "image/x-icon"
        if ((isAscii(b, len, 0, "II") && u(b, 2) == 42 && u(b, 3) == 0) ||
            (isAscii(b, len, 0, "MM") && u(b, 2) == 0 && u(b, 3) == 42)
        ) return "image/tiff"
        if (isAscii(b, len, 0, "%PDF")) return "application/pdf"
        if (isAscii(b, len, 4, "ftyp") && len >= 12) return ftyp(String(b, 8, 4, StandardCharsets.ISO_8859_1))
        if (u(b, 0) == 0x1A && u(b, 1) == 0x45 && u(b, 2) == 0xDF && u(b, 3) == 0xA3) {
            return if (indexOfAscii(b, len, "webm") >= 0) "video/webm" else "video/x-matroska"
        }
        if (isAscii(b, len, 0, "ID3")) return "audio/mpeg"
        if (u(b, 0) == 0xFF && (u(b, 1) and 0xF6) == 0xF0) return "audio/aac"
        if (u(b, 0) == 0xFF && (u(b, 1) and 0xE0) == 0xE0 && (u(b, 1) and 0x06) != 0 &&
            (u(b, 1) and 0x18) != 0x08 && (u(b, 2) shr 4) != 0 && (u(b, 2) shr 4) != 0x0F &&
            ((u(b, 2) shr 2) and 3) != 3
        ) return "audio/mpeg"
        if (isAscii(b, len, 0, "OggS")) return if (indexOfAscii(b, len, "OpusHead") >= 0) "audio/opus" else "audio/ogg"
        if (isAscii(b, len, 0, "fLaC")) return "audio/flac"
        if (isAscii(b, len, 0, "FLV")) return "video/x-flv"
        if (u(b, 0) == 0x47 && len >= 189 && u(b, 188) == 0x47) return "video/mp2t"
        if (isAscii(b, len, 0, "PK") && u(b, 2) == 3 && u(b, 3) == 4) return "application/zip"
        if (isAscii(b, len, 0, "Rar!")) return "application/x-rar-compressed"
        if (u(b, 0) == '7'.code && u(b, 1) == 'z'.code && u(b, 2) == 0xBC && u(b, 3) == 0xAF) return "application/x-7z-compressed"
        if (u(b, 0) == 0x1F && u(b, 1) == 0x8B) return "application/gzip"
        if (isAscii(b, len, 0, "#EXTM3U")) return "application/vnd.apple.mpegurl"
        val head = String(b, 0, minOf(len, 512), StandardCharsets.ISO_8859_1).trim().lowercase(Locale.ROOT)
        if (head.startsWith("<svg") || (head.startsWith("<?xml") && head.contains("<svg"))) return "image/svg+xml"
        if (head.startsWith("<!doctype html") || head.startsWith("<html")) return "text/html"
        return null
    }

    private fun ftyp(brand: String): String {
        val br = brand.lowercase(Locale.ROOT).trim()
        return when {
            br.startsWith("avif") || br.startsWith("avis") -> "image/avif"
            br in HEIC_BRANDS -> "image/heic"
            br.startsWith("m4a") || br.startsWith("m4b") || br.startsWith("f4a") -> "audio/mp4"
            br.startsWith("qt") -> "video/quicktime"
            br.startsWith("3gp") || br.startsWith("3g2") -> "video/3gpp"
            else -> "video/mp4"
        }
    }

    private val HEIC_BRANDS = setOf(
        "heic", "heix", "heim", "heis", "hevc", "hevx", "hevm", "hevs", "mif1", "msf1"
    )

    fun sameFormat(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        val ea = extByMime[a]
        val eb = extByMime[b]
        return a == b || (ea != null && ea == eb)
    }

    fun isPlaceholderExt(ext: String?): Boolean = ext == null || ext in PLACEHOLDER_EXTS

    private val PLACEHOLDER_EXTS = setOf(
        ".bin", ".tmp", ".dat", ".php", ".asp", ".aspx", ".jsp", ".cgi", ".do", ".action",
        ".htm", ".html", ".download", ".file", ".image", ".img", ".media", ".m3u8", ".mpd"
    )

    fun isMedia(mime: String?): Boolean =
        mime != null && (mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/") || mime == "application/pdf")

    fun fixName(rawName: String?, headerMime: String?, sniffed: String?): String {
        val name = if (rawName.isNullOrBlank()) "yue_download" else rawName
        val cur = extOf(name)
        val curMime = cur?.let { mimeByExt[it] }
        val proven = sniffed != null && sniffed != "text/html"
        val want = (if (proven) sniffed else cleanMime(headerMime)) ?: sniffed
        if (want == null || extByMime[want] == null) return name
        if (curMime != null && sameFormat(curMime, want)) return name
        val curKnown = curMime != null && !isPlaceholderExt(cur)
        val curExplicitNonPlaceholder = cur != null && !isPlaceholderExt(cur)
        if (proven) {
            if (curExplicitNonPlaceholder && want == "application/zip" && !isMedia(curMime)) return name
            if (cur == ".zip" && want in ZIP_SUBTYPE_MIMES && cleanMime(headerMime) !in ZIP_SUBTYPE_MIMES) return name
        } else if (curKnown && !(isMedia(want) && isMedia(curMime))) {
            return name
        } else if (curExplicitNonPlaceholder && curMime == null && !isMedia(want)) {
            return name
        }
        val base = if (cur != null && (curMime != null || isPlaceholderExt(cur))) {
            name.substring(0, name.length - cur.length)
        } else name
        return (if (base.isBlank()) "yue_download" else base) + extByMime[want]!!
    }

    /**
     * Resolves the safest MIME type to store with [name] (especially for MediaStore.Downloads).
     * Prevents generic `application/octet-stream` or overly broad `application/zip` from replacing
     * specific package/container MIMEs such as `.apk`, `.apkm`, `.xapk`, `.apks`, `.docx`, `.epub`.
     */
    fun resolveMime(name: String?, headerMime: String?): String {
        val ext = extOf(name)
        val extMime = ext?.let { mimeByExt[it] }
        val hdr = cleanMime(headerMime)
        if (extMime != null && !isPlaceholderExt(ext)) {
            if (hdr == null) return extMime
            if (hdr == "application/zip" && !isMedia(extMime)) return extMime
            if (sameFormat(extMime, hdr)) return extMime
            if (!isMedia(extMime)) return extMime
            if (isMedia(hdr)) return hdr
            return extMime
        }
        return hdr ?: extMime ?: "application/octet-stream"
    }

    /**
     * True when [candidateName] is strictly better than [currentName] (for example replacing
     * `download.bin` with `revanced-manager.apk` or `app.zip` with `app.apkm`), and false when
     * the candidate would downgrade a real extension to `.bin` or `.zip`.
     */
    fun shouldReplaceName(currentName: String?, candidateName: String?): Boolean {
        val cand = candidateName?.trim().orEmpty()
        if (cand.isEmpty() || cand == "yue_download") return false
        val cur = currentName?.trim().orEmpty()
        if (cur.isEmpty() || cur == "yue_download") return true
        val curExt = extOf(cur)
        val candExt = extOf(cand)
        val curPlaceholder = isPlaceholderExt(curExt)
        val candPlaceholder = isPlaceholderExt(candExt)
        if (curPlaceholder && !candPlaceholder) return true
        if (!curPlaceholder && candPlaceholder) return false
        if (!curPlaceholder && !candPlaceholder) {
            if (curExt != candExt) {
                if (candExt == ".zip" && curExt != null && mimeByExt[curExt] != null && !isMedia(mimeByExt[curExt])) {
                    return false
                }
                if (curExt == ".zip" && candExt != null && mimeByExt[candExt] in ZIP_SUBTYPE_MIMES) {
                    return true
                }
                return false
            }
            return cur.substringBeforeLast('.').equals("download", ignoreCase = true) &&
                !cand.substringBeforeLast('.').equals("download", ignoreCase = true)
        }
        return false
    }

    /** Parses RFC 6266 / RFC 5987 `Content-Disposition` filename cleanly, stripping any directory part. */
    fun parseContentDispositionFileName(cd: String?): String {
        if (cd.isNullOrBlank()) return ""
        val star = Regex("filename\\*\\s*=\\s*\"?([A-Za-z0-9._-]+)'[^']*'([^\";]+)\"?", RegexOption.IGNORE_CASE).find(cd)
        if (star != null) {
            val charset = star.groupValues[1].uppercase(Locale.ROOT).let {
                if (it == "UTF8") "UTF-8" else it
            }
            val decoded = runCatching {
                URLDecoder.decode(star.groupValues[2].trim().replace("+", "%2B"), charset)
            }.getOrDefault("")
            val leaf = leafName(decoded)
            if (leaf.isNotEmpty()) return leaf
        }
        val quoted = Regex("filename\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(cd)
        if (quoted != null) {
            val leaf = leafName(quoted.groupValues[1].trim())
            if (leaf.isNotEmpty()) return leaf
        }
        val unquoted = Regex("filename\\s*=\\s*([^\\s;]+)", RegexOption.IGNORE_CASE).find(cd)
        return leafName(unquoted?.groupValues?.getOrNull(1)?.trim().orEmpty())
    }

    /** Extracts filename from signed S3/R2/GCS/GitHub `response-content-disposition` query param. */
    fun parseResponseContentDispositionFromUrl(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val qIdx = url.indexOf('?')
        if (qIdx < 0 || qIdx + 1 >= url.length) return ""
        val query = url.substring(qIdx + 1).substringBefore('#')
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val key = pair.substring(0, eq).lowercase(Locale.ROOT)
            if (key != "response-content-disposition") continue
            val decoded = runCatching {
                URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
            }.getOrDefault("")
            val parsed = parseContentDispositionFileName(decoded)
            if (parsed.isNotEmpty()) return parsed
        }
        return ""
    }

    /** Extracts a clean non-placeholder filename from URL path without letting Android URLUtil mangle its extension. */
    fun fileNameFromUrlPath(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val path = runCatching { URI(url).rawPath }.getOrNull()
            ?: url.substringBefore('#').substringBefore('?').let { u ->
                val schemeEnd = u.indexOf("://")
                if (schemeEnd >= 0) u.substringAfter('/', missingDelimiterValue = "").substringAfter('/', missingDelimiterValue = "")
                else u
            }
        val rawLeaf = path.substringAfterLast('/').trim()
        if (rawLeaf.isEmpty()) return ""
        val decoded = runCatching {
            URLDecoder.decode(rawLeaf.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(rawLeaf)
        val leaf = leafName(decoded)
        val ext = extOf(leaf) ?: return ""
        if (isPlaceholderExt(ext)) return ""
        val hasLetter = ext.drop(1).any { it in 'a'..'z' }
        if (!hasLetter && mimeByExt[ext] == null) return ""
        return leaf
    }

    /**
     * Pure-Kotlin filename picker that preserves real extensions (`.apkm`, `.xapk`, `.apks`, `.apk`, etc.)
     * even when the server returns `application/octet-stream`, `binary/octet-stream`, or `application/zip`.
     * Returns empty string when the caller should fall back to platform guessing.
     */
    fun resolvePreferredFileName(url: String?, contentDisposition: String?, mimeType: String?, preferred: String?): String {
        val raw = when {
            !preferred.isNullOrBlank() -> leafName(preferred)
            else -> parseContentDispositionFileName(contentDisposition)
                .ifBlank { parseResponseContentDispositionFromUrl(url) }
                .ifBlank { fileNameFromUrlPath(url) }
        }
        if (raw.isBlank()) return ""
        return fixName(raw, mimeType, null)
    }

    private fun leafName(raw: String): String =
        raw.substringAfterLast('/').substringAfterLast('\\').trim()

    /**
     * Inspects only the ZIP central directory (zero decompression, bounded entry count)
     * to distinguish APK, APKM, XAPK, APKS, Office OOXML, EPUB, and JAR containers.
     */
    fun sniffZipSubtype(f: File): String? {
        if (!f.isFile || f.length() < 22L) return null
        return runCatching {
            ZipFile(f).use { zf ->
                var hasInfoJson = false
                var hasManifestJson = false
                var hasTocPb = false
                var hasAndroidManifest = false
                var hasDexOrRes = false
                var hasAnyApk = false
                var hasBaseApk = false
                var hasSplitApk = false
                var hasWordDoc = false
                var hasExcelWb = false
                var hasPptPres = false
                var hasEpubMimetype = false
                var hasContainerXml = false
                var hasJavaManifest = false
                var scanned = 0
                val entries = zf.entries()
                while (entries.hasMoreElements() && scanned < 2000) {
                    val e = entries.nextElement()
                    scanned++
                    val n = e.name
                    when (n) {
                        "info.json" -> hasInfoJson = true
                        "manifest.json" -> hasManifestJson = true
                        "toc.pb" -> hasTocPb = true
                        "AndroidManifest.xml" -> hasAndroidManifest = true
                        "classes.dex", "resources.arsc" -> hasDexOrRes = true
                        "base.apk" -> {
                            hasBaseApk = true
                            hasAnyApk = true
                        }
                        "word/document.xml" -> hasWordDoc = true
                        "xl/workbook.xml" -> hasExcelWb = true
                        "ppt/presentation.xml" -> hasPptPres = true
                        "mimetype" -> hasEpubMimetype = true
                        "META-INF/container.xml" -> hasContainerXml = true
                        "META-INF/MANIFEST.MF" -> hasJavaManifest = true
                        else -> {
                            if (n.endsWith(".apk", ignoreCase = true)) {
                                hasAnyApk = true
                                if (n.startsWith("splits/", ignoreCase = true) || n.contains("base-master", ignoreCase = true)) {
                                    hasSplitApk = true
                                }
                            }
                        }
                    }
                }
                when {
                    hasInfoJson && (hasBaseApk || hasAnyApk) -> "application/vnd.apkm"
                    hasManifestJson && hasAnyApk -> "application/vnd.xapk"
                    hasTocPb || (hasSplitApk && hasAnyApk) -> "application/vnd.apks"
                    hasAndroidManifest && hasDexOrRes -> "application/vnd.android.package-archive"
                    hasWordDoc -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                    hasExcelWb -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                    hasPptPres -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                    hasEpubMimetype && hasContainerXml -> "application/epub+zip"
                    hasJavaManifest && !hasAndroidManifest -> "application/java-archive"
                    else -> null
                }
            }
        }.getOrNull()
    }

    fun head(f: File, n: Int = 1024): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        try {
            FileInputStream(f).use { inp ->
                while (got < n) {
                    val r = inp.read(buf, got, n - got)
                    if (r < 0) break
                    got += r
                }
            }
        } catch (_: Exception) {
            got = 0
        }
        return buf.copyOf(got)
    }

    fun fixNameForFile(name: String, f: File, headerMime: String? = null): String {
        val h = head(f, 1024)
        var sniffed = sniff(h, h.size)
        if (sniffed == "application/zip") {
            val cur = extOf(name)
            val hdr = cleanMime(headerMime)
            if (isPlaceholderExt(cur) || (cur == ".zip" && hdr in ZIP_SUBTYPE_MIMES)) {
                sniffed = sniffZipSubtype(f) ?: (if (hdr in ZIP_SUBTYPE_MIMES) hdr else "application/zip")
            }
        }
        return fixName(name, headerMime, sniffed)
    }

    fun mimeOr(name: String?, fallback: String): String = mimeForName(name) ?: fallback

    private fun u(b: ByteArray, i: Int): Int = if (i < b.size) b[i].toInt() and 0xFF else -1

    private fun isAscii(b: ByteArray, len: Int, off: Int, s: String): Boolean {
        if (off + s.length > len) return false
        for (i in s.indices) if ((b[off + i].toInt() and 0xFF) != s[i].code) return false
        return true
    }

    private fun indexOfAscii(b: ByteArray, len: Int, s: String): Int {
        val max = minOf(len, 4096) - s.length
        outer@ for (i in 0..max) {
            for (j in s.indices) if ((b[i + j].toInt() and 0xFF) != s[j].code) continue@outer
            return i
        }
        return -1
    }
}
