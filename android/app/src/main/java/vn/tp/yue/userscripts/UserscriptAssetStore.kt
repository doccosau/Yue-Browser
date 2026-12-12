package vn.tp.yue.userscripts

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * Shared fetcher, normalizer, deduplicator, and SHA-256 disk cache for `.user.js` scripts,
 * `@require` libraries, and `@resource` assets. Keeps heavy dependency files out of SQLite/Binder IPC.
 */
object UserscriptAssetStore {

    private const val DIR_NAME = "userscript_assets"
    private const val MAX_SCRIPT_BYTES = 2 * 1024 * 1024
    private const val MAX_ASSET_BYTES = 1536 * 1024

    private val GH_BLOB_RE = Regex("""^https://github\.com/([^/]+)/([^/]+)/blob/([^/]+)/(.+)$""")

    data class ResourceSpec(
        val name: String,
        val url: String,
        val mime: String = "text/plain"
    )

    data class ScriptRuntimeMeta(
        val grants: List<String> = emptyList(),
        val requires: List<String> = emptyList(),
        val resources: List<ResourceSpec> = emptyList(),
        val connects: List<String> = emptyList(),
        val noframes: Boolean = false,
        val unwrap: Boolean = false,
        val homepageUrl: String = ""
    )

    data class LoadedResource(
        val name: String,
        val text: String,
        val dataUri: String
    )

    data class DependencyFetchResult(
        val metaJson: String,
        val failedRequires: List<String>,
        val failedResources: List<String> = emptyList()
    )

    fun normalizeScriptUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        GH_BLOB_RE.matchEntire(trimmed)?.let { m ->
            val owner = m.groupValues[1]
            val repo = m.groupValues[2]
            val branch = m.groupValues[3]
            val path = m.groupValues[4]
            return "https://raw.githubusercontent.com/$owner/$repo/$branch/$path"
        }
        return trimmed
    }

    fun isUserscriptUrlCandidate(url: String, fileName: String = "", mimeType: String = ""): Boolean {
        val lowerUrl = url.lowercase(Locale.ROOT)
        if (!lowerUrl.startsWith("https://")) return false
        val path = runCatching { android.net.Uri.parse(url).path.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")
        val cleanName = fileName.trim().lowercase(Locale.ROOT)
        val cleanMime = mimeType.lowercase(Locale.ROOT)
        if (path.endsWith(".user.js") || cleanName.endsWith(".user.js")) return true
        if (lowerUrl.contains(".user.js?")) return true
        return cleanMime.contains("userscript")
    }

    fun fetchScriptText(rawUrl: String): String? {
        val normalized = normalizeScriptUrl(rawUrl)
        val fetched = fetchBytes(normalized, MAX_SCRIPT_BYTES, rejectHtml = true) ?: return null
        val text = fetched.first.toString(Charsets.UTF_8).trimStart('\uFEFF')
        return text.takeIf { it.isNotBlank() }
    }

    fun prepareAndCacheDependencies(ctx: Context, meta: YueNative.UserscriptMeta): DependencyFetchResult {
        val dir = assetDir(ctx)
        val failedRequires = mutableListOf<String>()
        for (reqUrl in meta.requires) {
            val normalized = normalizeScriptUrl(reqUrl)
            val fetched = fetchBytes(normalized, MAX_ASSET_BYTES, rejectHtml = true)
            if (fetched == null) {
                failedRequires += reqUrl
            } else {
                val target = File(dir, reqFileName(reqUrl))
                runCatching { target.writeBytes(fetched.first) }
            }
        }
        val resSpecs = mutableListOf<ResourceSpec>()
        val failedResources = mutableListOf<String>()
        for ((resName, resUrl) in meta.resources) {
            val normalized = normalizeScriptUrl(resUrl)
            val fetched = fetchBytes(normalized, MAX_ASSET_BYTES, rejectHtml = false)
            val mime = fetched?.second?.substringBefore(';')?.trim()?.ifBlank { guessMimeFromUrl(normalized) }
                ?: guessMimeFromUrl(normalized)
            if (fetched == null) {
                failedResources += resUrl
            } else {
                val target = File(dir, resFileName(resUrl))
                runCatching { target.writeBytes(fetched.first) }
            }
            resSpecs += ResourceSpec(resName, resUrl, mime)
        }
        val json = encodeMetaJson(
            ScriptRuntimeMeta(
                grants = meta.grants,
                requires = meta.requires,
                resources = resSpecs,
                connects = meta.connects,
                noframes = meta.noframes,
                unwrap = meta.unwrap,
                homepageUrl = meta.homepageUrl
            )
        )
        return DependencyFetchResult(json, failedRequires, failedResources)
    }

    fun encodeMetaJson(meta: ScriptRuntimeMeta): String {
        val resArr = JSONArray()
        for (r in meta.resources) {
            resArr.put(JSONObject().apply {
                put("n", r.name)
                put("u", r.url)
                put("m", r.mime)
            })
        }
        return JSONObject().apply {
            put("grants", JSONArray(meta.grants))
            put("requires", JSONArray(meta.requires))
            put("resources", resArr)
            put("connects", JSONArray(meta.connects))
            put("noframes", meta.noframes)
            put("unwrap", meta.unwrap)
            put("home", meta.homepageUrl)
        }.toString()
    }

    fun parseMetaJson(metaJson: String): ScriptRuntimeMeta {
        if (metaJson.isBlank() || metaJson == "{}") return ScriptRuntimeMeta()
        return runCatching {
            val obj = JSONObject(metaJson)
            fun strList(key: String): List<String> {
                val arr = obj.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }
            val resArr = obj.optJSONArray("resources")
            val res = mutableListOf<ResourceSpec>()
            if (resArr != null) {
                for (i in 0 until resArr.length()) {
                    val r = resArr.optJSONObject(i) ?: continue
                    val n = r.optString("n", "")
                    val u = r.optString("u", "")
                    val m = r.optString("m", "text/plain")
                    if (n.isNotEmpty() && u.isNotEmpty()) res += ResourceSpec(n, u, m)
                }
            }
            ScriptRuntimeMeta(
                grants = strList("grants"),
                requires = strList("requires"),
                resources = res,
                connects = strList("connects"),
                noframes = obj.optBoolean("noframes", false),
                unwrap = obj.optBoolean("unwrap", false),
                homepageUrl = obj.optString("home", "")
            )
        }.getOrDefault(ScriptRuntimeMeta())
    }

    fun loadRequiredBundleJs(ctx: Context, requires: List<String>): String {
        if (requires.isEmpty()) return ""
        val dir = assetDir(ctx)
        val sb = StringBuilder()
        for (reqUrl in requires) {
            val f = File(dir, reqFileName(reqUrl))
            if (!f.isFile) continue
            val content = runCatching { f.readText(Charsets.UTF_8).trimStart('\uFEFF') }.getOrNull() ?: continue
            if (content.isNotBlank()) {
                sb.append('\n').append(content).append("\n;\n")
            }
        }
        return sb.toString()
    }

    fun loadResourceEntries(ctx: Context, resources: List<ResourceSpec>): List<LoadedResource> {
        if (resources.isEmpty()) return emptyList()
        val dir = assetDir(ctx)
        val out = mutableListOf<LoadedResource>()
        for (r in resources) {
            val f = File(dir, resFileName(r.url))
            if (!f.isFile) continue
            val bytes = runCatching { f.readBytes() }.getOrNull() ?: continue
            val isTextMime = r.mime.startsWith("text/") ||
                r.mime.contains("json") ||
                r.mime.contains("javascript") ||
                r.mime.contains("xml") ||
                r.mime.contains("svg") ||
                r.mime == "application/octet-stream"
            val text = if (isTextMime && bytes.none { it == 0.toByte() }) {
                bytes.toString(Charsets.UTF_8)
            } else ""
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val dataUri = "data:${r.mime};base64,$b64"
            out += LoadedResource(r.name, text, dataUri)
        }
        return out
    }

    fun buildEntryFromParsed(
        existingId: Long,
        meta: YueNative.UserscriptMeta,
        rawCode: String,
        sourceUrl: String,
        metaJson: String,
        enabled: Boolean = true
    ): YuePrefsClient.UserscriptEntry {
        val matches = meta.matches.ifBlank { if (meta.includes.isBlank()) "*://*/*" else "" }
        val updUrl = meta.updateUrl.ifBlank { sourceUrl }
        return YuePrefsClient.UserscriptEntry(
            id = existingId,
            name = meta.name.ifBlank { "Script" },
            version = meta.version.ifBlank { "1.0" },
            description = meta.description,
            matchRules = matches,
            includeRules = meta.includes,
            excludeRules = meta.excludes,
            runAt = meta.runAt.ifBlank { if (meta.runAtStart) "document-start" else "document-end" },
            code = rawCode,
            sourceUrl = sourceUrl,
            enabled = enabled,
            namespace = meta.namespace,
            author = meta.author,
            updateUrl = updUrl,
            metaJson = metaJson
        )
    }

    fun findMatchingInstalledScript(
        installed: List<YuePrefsClient.UserscriptEntry>,
        meta: YueNative.UserscriptMeta,
        sourceUrl: String
    ): YuePrefsClient.UserscriptEntry? {
        if (meta.namespace.isNotBlank() && meta.name.isNotBlank()) {
            installed.firstOrNull {
                it.namespace.equals(meta.namespace, ignoreCase = true) &&
                    it.name.equals(meta.name, ignoreCase = true)
            }?.let { return it }
        }
        if (sourceUrl.isNotBlank()) {
            val norm = normalizeScriptUrl(sourceUrl)
            installed.firstOrNull {
                it.sourceUrl == sourceUrl || normalizeScriptUrl(it.sourceUrl) == norm
            }?.let { return it }
        }
        if (meta.namespace.isBlank() && meta.name.isNotBlank()) {
            installed.firstOrNull {
                it.namespace.isBlank() && it.name.equals(meta.name, ignoreCase = true)
            }?.let { return it }
        }
        return null
    }

    fun isPublicHttpsResolvedSafe(urlStr: String): Boolean {
        if (!urlStr.startsWith("https://") && !urlStr.startsWith("http://")) return false
        if (YueNative.nativeIsLoopbackOrPrivate(urlStr)) return false
        val host = YueNative.nativeExtractHost(urlStr).ifBlank { return false }
        return runCatching {
            val addrs = java.net.InetAddress.getAllByName(host)
            addrs.isNotEmpty() && addrs.all { a ->
                !a.isAnyLocalAddress &&
                    !a.isLoopbackAddress &&
                    !a.isLinkLocalAddress &&
                    !a.isSiteLocalAddress &&
                    !a.isMulticastAddress &&
                    !YueNative.nativeIsLoopbackOrPrivate("https://${a.hostAddress}/")
            }
        }.getOrDefault(false)
    }

    /**
     * Resolves `.meta.js` stub updates to the actual `.user.js` code URL via `@downloadURL` / `@updateURL` / `sourceUrl`,
     * preventing header-only `.meta.js` payloads from overwriting installed code.
     */
    fun resolveUpdateScriptPayload(
        existing: YuePrefsClient.UserscriptEntry
    ): Pair<String, YueNative.UserscriptMeta>? {
        val checkUrl = existing.updateUrl.ifBlank { existing.sourceUrl }
        if (!checkUrl.startsWith("https://")) return null
        val firstRaw = fetchScriptText(checkUrl) ?: return null
        val firstMeta = YueNative.parseUserscriptMeta(firstRaw) ?: return null
        if (!firstMeta.hasHeader && !firstRaw.contains("==UserScript==")) return null

        val isMetaStub = checkUrl.substringBefore('?').lowercase(Locale.ROOT).endsWith(".meta.js") ||
            isHeaderOnlyStub(firstRaw)
        if (!isMetaStub) return firstRaw to firstMeta

        val downloadTarget = firstMeta.updateUrl
            .takeIf { it.startsWith("https://") && !it.substringBefore('?').lowercase(Locale.ROOT).endsWith(".meta.js") }
            ?: existing.sourceUrl.takeIf { it.startsWith("https://") && !it.substringBefore('?').lowercase(Locale.ROOT).endsWith(".meta.js") }
            ?: return null
        val fullRaw = fetchScriptText(downloadTarget) ?: return null
        val fullMeta = YueNative.parseUserscriptMeta(fullRaw) ?: return null
        if (!fullMeta.hasHeader && !fullRaw.contains("==UserScript==")) return null
        return fullRaw to fullMeta
    }

    private fun isHeaderOnlyStub(raw: String): Boolean {
        val endIdx = raw.indexOf("==/UserScript==")
        if (endIdx < 0) return false
        val after = raw.substring(endIdx + "==/UserScript==".length)
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("//") }
        return after.isEmpty()
    }

    fun pruneUnusedAssets(ctx: Context, scripts: List<YuePrefsClient.UserscriptEntry>) {
        val dir = assetDir(ctx)
        val keepNames = HashSet<String>()
        for (s in scripts) {
            val meta = parseMetaJson(s.metaJson)
            meta.requires.forEach { keepNames += reqFileName(it) }
            meta.resources.forEach { keepNames += resFileName(it.url) }
        }
        dir.listFiles()?.forEach { f ->
            if (f.name !in keepNames) {
                runCatching { f.delete() }
            }
        }
    }

    private fun assetDir(ctx: Context): File = File(ctx.filesDir, DIR_NAME).apply {
        if (!exists()) mkdirs()
    }

    private fun reqFileName(url: String): String = "req_${sha256Hex(url)}.js"
    private fun resFileName(url: String): String = "res_${sha256Hex(url)}.bin"

    private fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun guessMimeFromUrl(url: String): String {
        val clean = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return when {
            clean.endsWith(".css") -> "text/css"
            clean.endsWith(".json") -> "application/json"
            clean.endsWith(".svg") -> "image/svg+xml"
            clean.endsWith(".png") -> "image/png"
            clean.endsWith(".jpg") || clean.endsWith(".jpeg") -> "image/jpeg"
            clean.endsWith(".webp") -> "image/webp"
            clean.endsWith(".woff2") -> "font/woff2"
            clean.endsWith(".js") -> "application/javascript"
            else -> "text/plain"
        }
    }

    private fun fetchBytes(rawUrl: String, maxBytes: Int, rejectHtml: Boolean): Pair<ByteArray, String>? {
        var curUrl = rawUrl
        for (hop in 0..4) {
            if (!curUrl.startsWith("https://") || !isPublicHttpsResolvedSafe(curUrl)) return null
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(curUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 9000
                    readTimeout = 10000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "YueBrowser-Userscript/1.0")
                    setRequestProperty("Accept", "*/*")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location").orEmpty()
                    conn.disconnect()
                    if (loc.isBlank()) return null
                    curUrl = URL(URL(curUrl), loc).toString()
                    continue
                }
                if (code !in 200..299) {
                    conn.disconnect()
                    return null
                }
                val contentType = conn.contentType.orEmpty()
                val raw = conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        if (total + n > maxBytes) {
                            conn.disconnect()
                            return null
                        }
                        out.write(buf, 0, n)
                        total += n
                    }
                    out.toByteArray()
                }
                conn.disconnect()
                if (raw.isEmpty()) return null
                if (rejectHtml) {
                    if (contentType.contains("text/html", ignoreCase = true)) return null
                    val headStr = raw.copyOfRange(0, minOf(raw.size, 256))
                        .toString(Charsets.UTF_8)
                        .trimStart()
                        .lowercase(Locale.ROOT)
                    if (headStr.startsWith("<!doctype html") || headStr.startsWith("<html")) return null
                }
                return raw to contentType
            } catch (_: Exception) {
                conn?.disconnect()
                return null
            }
        }
        return null
    }

    private val iconMemCache = android.util.LruCache<String, android.graphics.Bitmap>(48)
    private val iconFetchExecutor = java.util.concurrent.Executors.newFixedThreadPool(2)
    private val ICON_META_RE = Regex("""//\s*@icon(?:64|URL)?\s+(\S+)""")

    fun extractIconRef(code: String): String? {
        val header = code.take(4096)
        val raw = ICON_META_RE.find(header)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return if (raw.startsWith("data:image/", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true) ||
            raw.startsWith("http://", ignoreCase = true)
        ) raw else null
    }

    fun loadCachedIconBitmap(ctx: Context, code: String): android.graphics.Bitmap? {
        val ref = extractIconRef(code) ?: return null
        iconMemCache.get(ref)?.let { return it }
        if (ref.startsWith("data:image/", ignoreCase = true)) {
            val b64 = ref.substringAfter("base64,", "")
            if (b64.isEmpty() || b64.length > 65536) return null
            val bmp = runCatching {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                decodeScaledIcon(bytes)
            }.getOrNull() ?: return null
            iconMemCache.put(ref, bmp)
            return bmp
        }
        val cacheFile = File(assetDir(ctx), "icon_${sha256Hex(ref)}.bin")
        if (!cacheFile.exists() || cacheFile.length() <= 0L) return null
        val bmp = runCatching { decodeScaledIcon(cacheFile.readBytes()) }.getOrNull() ?: return null
        iconMemCache.put(ref, bmp)
        return bmp
    }

    fun prefetchIconAsync(ctx: Context, code: String, onReady: (android.graphics.Bitmap) -> Unit) {
        val ref = extractIconRef(code) ?: return
        if (ref.startsWith("data:image/", ignoreCase = true)) return
        iconMemCache.get(ref)?.let {
            onReady(it)
            return
        }
        val appCtx = ctx.applicationContext
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        iconFetchExecutor.execute {
            val cacheFile = File(assetDir(appCtx), "icon_${sha256Hex(ref)}.bin")
            val bytes = if (cacheFile.exists() && cacheFile.length() > 0L) {
                runCatching { cacheFile.readBytes() }.getOrNull()
            } else {
                val fetched = fetchBytes(normalizeScriptUrl(ref), 256 * 1024, rejectHtml = true)?.first
                if (fetched != null) runCatching { cacheFile.writeBytes(fetched) }
                fetched
            }
            val bmp = bytes?.let { decodeScaledIcon(it) } ?: return@execute
            iconMemCache.put(ref, bmp)
            mainHandler.post { onReady(bmp) }
        }
    }

    private fun decodeScaledIcon(bytes: ByteArray): android.graphics.Bitmap? {
        val raw = runCatching { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
            ?: return null
        val maxSide = 96
        if (raw.width <= maxSide && raw.height <= maxSide) return raw
        val scale = maxSide.toFloat() / maxOf(raw.width, raw.height).toFloat()
        val w = (raw.width * scale).toInt().coerceAtLeast(1)
        val h = (raw.height * scale).toInt().coerceAtLeast(1)
        val scaled = android.graphics.Bitmap.createScaledBitmap(raw, w, h, true)
        if (scaled !== raw) raw.recycle()
        return scaled
    }
}
