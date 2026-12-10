package vn.tp.yue.shields

import android.content.Context
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Brave `adblock-rust` manager with:
 * - < 15 ms cold start from FlatBuffers `assets/shields.dat` (or user-updated `shields_live.dat`)
 * - Full Velo + Via + Brave filter lists + Custom URL Subscriptions + Manual Custom Rules + Element Blocker
 * - Atomic lock-free reload via Rust `ArcSwap` + atomic `.tmp` + `fsync` + `rename` disk writes
 * - Proper `$redirect=` surrogate responses (noopjs, 1x1.gif, noopcss) with CORS headers
 */
object ShieldsManager {
    private val initialized = AtomicBoolean(false)
    private val perTabBlocked = ConcurrentHashMap<Int, AtomicInteger>()
    private val siteDisabledCache = ConcurrentHashMap<String, Boolean>()
    @Volatile
    private var shieldsEnabledCache: Boolean = true
    @Volatile
    private var shieldsAggressiveCache: Boolean = false
    @Volatile
    private var pendingBlockedDelta = AtomicInteger(0)
    @Volatile
    private var lastFlushMs: Long = 0L

    private val EMPTY_GIF = Base64.decode("R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw==", Base64.DEFAULT)

    private const val SNAPSHOT_SCHEMA_VER = "v3-ubo-scriptlets"
    private const val AUTO_UPDATE_INTERVAL_MS = 12L * 60L * 60L * 1000L

    fun initAsync(ctx: Context) {
        if (!initialized.compareAndSet(false, true)) return
        val appCtx = ctx.applicationContext
        Thread({
            shieldsEnabledCache = YuePrefsClient.getBool(appCtx, YuePrefsClient.KEY_SHIELDS_ENABLED, true)
            shieldsAggressiveCache = YuePrefsClient.getBool(appCtx, YuePrefsClient.KEY_SHIELDS_AGGRESSIVE, false)
            val savedVer = YuePrefsClient.getString(appCtx, YuePrefsClient.KEY_SHIELDS_SNAPSHOT_VER, "")
            if (savedVer != SNAPSHOT_SCHEMA_VER) {
                File(appCtx.filesDir, "shields/shields_live.dat").delete()
                YuePrefsClient.putString(appCtx, YuePrefsClient.KEY_SHIELDS_SNAPSHOT_VER, SNAPSHOT_SCHEMA_VER)
            }
            loadBestSnapshotSync(appCtx)
            loadCustomRulesSync(appCtx)
            scheduleAutoUpdateIfStale(appCtx)
        }, "YueShieldsInit").apply {
            isDaemon = true
            start()
        }
    }

    private fun scheduleAutoUpdateIfStale(appCtx: Context) {
        val lastMs = YuePrefsClient.getLong(appCtx, YuePrefsClient.KEY_SHIELDS_LAST_UPDATE_MS, 0L)
        val now = System.currentTimeMillis()
        if (now - lastMs < AUTO_UPDATE_INTERVAL_MS) return
        Thread({
            try {
                Thread.sleep(7_000L)
                if (!shieldsEnabledCache) return@Thread
                val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                val net = cm?.activeNetwork ?: return@Thread
                val caps = cm.getNetworkCapabilities(net) ?: return@Thread
                if (!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) return@Thread
                kotlinx.coroutines.runBlocking {
                    val (sources, _) = updateAllSubscriptionsAndRebuild(appCtx)
                    if (sources > 0) {
                        YuePrefsClient.putLong(appCtx, YuePrefsClient.KEY_SHIELDS_LAST_UPDATE_MS, System.currentTimeMillis())
                    }
                }
            } catch (_: Throwable) {
            }
        }, "YueShieldsAutoUpd").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Fast local in-memory JSON response served to `shields_bootstrap.js` at `document-start`
     * on `https://<origin>/__yue_shields_init__?u=...`.
     * Combines Cosmetic CSS + uBO `+js(...)` Scriptlets + Procedural Filters + Desktop flag.
     */
    fun buildCosmeticBundleResponse(
        ctx: Context,
        pageUrl: String,
        desktopMode: Boolean,
        incognito: Boolean = false
    ): WebResourceResponse {
        val shieldsActive = isShieldsActiveFor(ctx, pageUrl)
        val raw = if (shieldsActive) {
            try { YueNative.nativeAdblockGetCosmeticBundle(pageUrl) } catch (_: Throwable) { "" }
        } else ""
        val baseJson = when {
            raw.startsWith("{") && raw.endsWith("}") -> {
                if (desktopMode) "${raw.dropLast(1)},\"desktop\":true}" else raw
            }
            desktopMode -> "{\"css\":\"\",\"js\":\"\",\"proc\":[],\"desktop\":true}"
            else -> "{}"
        }
        val docStartScripts = if (incognito) {
            org.json.JSONArray()
        } else {
            vn.tp.yue.userscripts.YueUserscriptEngine.buildDocumentStartPayload(ctx, pageUrl)
        }
        val json = if (docStartScripts.length() > 0) {
            val arrJson = docStartScripts.toString()
            if (baseJson == "{}") {
                "{\"userscripts\":$arrJson}"
            } else {
                "${baseJson.dropLast(1)},\"userscripts\":$arrJson}"
            }
        } else baseJson
        return WebResourceResponse(
            "application/json",
            "utf-8",
            200,
            "OK",
            mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store"),
            ByteArrayInputStream(json.toByteArray(Charsets.UTF_8))
        )
    }

    fun invalidateCaches(ctx: Context? = null) {
        siteDisabledCache.clear()
        if (ctx != null) {
            shieldsEnabledCache = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_SHIELDS_ENABLED, true)
            shieldsAggressiveCache = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_SHIELDS_AGGRESSIVE, false)
        }
    }

    /** Custom manual rules + Element Blocker rules live in a SEPARATE Rust engine (never wipe main lists). */
    private fun loadCustomRulesSync(ctx: Context): Int {
        return try {
            YueNative.nativeAdblockCompileCustomRules(readCustomRules(ctx))
        } catch (_: Throwable) {
            0
        }
    }

    fun isShieldsActiveFor(ctx: Context, pageUrl: String): Boolean {
        if (!shieldsEnabledCache) return false
        val host = YueNative.nativeExtractHost(pageUrl)
        if (host.isEmpty()) return true
        return !siteDisabledCache.getOrPut(host) { YuePrefsClient.getSiteSetting(ctx, host).shieldsDisabled }
    }

    private fun loadBestSnapshotSync(ctx: Context) {
        val liveSnap = File(ctx.filesDir, "shields/shields_live.dat")
        if (liveSnap.isFile && liveSnap.length() > 64L) {
            try {
                if (YueNative.nativeAdblockLoadSnapshot(liveSnap.readBytes())) {
                    return
                }
            } catch (_: Exception) {
            }
        }
        try {
            val bundled = ctx.assets.open("shields.dat").use { it.readBytes() }
            YueNative.nativeAdblockLoadSnapshot(bundled)
        } catch (_: Exception) {
        }
    }

    fun resetTabCount(tabId: Int) {
        perTabBlocked[tabId] = AtomicInteger(0)
    }

    fun getTabBlockedCount(tabId: Int): Int = perTabBlocked[tabId]?.get() ?: 0

    fun clearTabCount(tabId: Int) {
        perTabBlocked.remove(tabId)
    }

    private val statsExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "YueShieldStats").apply { isDaemon = true }
    }

    fun shouldIntercept(
        ctx: Context,
        tabId: Int,
        pageUrl: String,
        request: WebResourceRequest,
        incognito: Boolean
    ): WebResourceResponse? {
        if (request.isForMainFrame) return null
        if (!shieldsEnabledCache) return null
        val reqUrl = request.url?.toString() ?: return null
        if (!reqUrl.startsWith("http://") && !reqUrl.startsWith("https://")) return null
        // Never interfere with direct YouTube / GoogleVideo media stream chunks on Chromium's IO thread!
        if (reqUrl.contains(".googlevideo.com/videoplayback")) return null

        val pageHost = YueNative.nativeExtractHost(pageUrl)
        if (pageHost.isNotEmpty()) {
            val disabled = siteDisabledCache.getOrPut(pageHost) {
                YuePrefsClient.getSiteSetting(ctx, pageHost).shieldsDisabled
            }
            if (disabled) return null
        }

        val reqType = inferRequestType(reqUrl, request.requestHeaders)
        var verdict = YueNative.nativeAdblockCheckRequest(reqUrl, pageUrl, reqType)
        if (verdict.isEmpty() && shieldsAggressiveCache) {
            val reqHost = YueNative.nativeExtractHost(reqUrl)
            val isThirdParty = pageHost.isNotEmpty() && reqHost.isNotEmpty() &&
                !reqHost.equals(pageHost, ignoreCase = true) && !reqHost.endsWith(".$pageHost", ignoreCase = true)
            if (isThirdParty && (reqType == "xmlhttprequest" || reqType == "script" || reqType == "other")) {
                val lp = (request.url?.path ?: "").lowercase()
                if (lp.contains("/collect") || lp.contains("/beacon") || lp.contains("/telemetry") ||
                    lp.contains("/analytics") || lp.contains("/pixel") || lp.contains("/log_event")
                ) {
                    verdict = "BLOCK"
                }
            }
        }
        if (verdict.isEmpty()) return null

        perTabBlocked.computeIfAbsent(tabId) { AtomicInteger(0) }.incrementAndGet()
        if (!incognito) {
            val delta = pendingBlockedDelta.incrementAndGet()
            val now = System.currentTimeMillis()
            if (delta >= 8 || (now - lastFlushMs) > 3_000L) {
                val toFlush = pendingBlockedDelta.getAndSet(0)
                if (toFlush > 0) {
                    lastFlushMs = now
                    val appCtx = ctx.applicationContext
                    statsExecutor.execute {
                        val total = YuePrefsClient.getLong(appCtx, YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED, 0L)
                        YuePrefsClient.putLong(appCtx, YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED, total + toFlush)
                    }
                }
            }
        }

        if (verdict.startsWith("REDIRECT\t")) {
            val dataUri = verdict.substring("REDIRECT\t".length)
            return buildSurrogateResponse(dataUri)
        }
        return buildEmptyBlockResponse(reqType)
    }

    fun buildCosmeticInjectionJs(ctx: Context, pageUrl: String): String {
        if (!YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_SHIELDS_ENABLED, true)) return ""
        val host = YueNative.nativeExtractHost(pageUrl)
        if (host.isEmpty() || YuePrefsClient.getSiteSetting(ctx, host).shieldsDisabled) return ""

        val css = YueNative.nativeAdblockGetCosmeticCss(pageUrl)
        val scriptlets = YueNative.nativeAdblockGetScriptlets(pageUrl)
        val sb = StringBuilder()
        if (css.isNotEmpty()) {
            val b64 = Base64.encodeToString(css.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            sb.append(
                "(function(){try{var c=atob('$b64');" +
                    "if(typeof CSSStyleSheet!=='undefined'&&document.adoptedStyleSheets){" +
                    "var s=new CSSStyleSheet();s.replaceSync(c);document.adoptedStyleSheets=document.adoptedStyleSheets.concat([s]);}" +
                    "else{var el=document.createElement('style');el.textContent=c;(document.head||document.documentElement).appendChild(el);}" +
                    "}catch(_){}})();"
            )
        }
        if (scriptlets.isNotEmpty()) {
            sb.append(scriptlets)
        }
        return sb.toString()
    }

    fun customRulesFile(ctx: Context): File = File(ctx.filesDir, "shields/custom_rules.txt").apply {
        parentFile?.mkdirs()
    }

    fun readCustomRules(ctx: Context): String {
        val f = customRulesFile(ctx)
        return if (f.isFile) f.readText(Charsets.UTF_8) else ""
    }

    suspend fun saveCustomRulesAndRebuild(ctx: Context, rulesText: String): Int = withContext(Dispatchers.IO) {
        val f = customRulesFile(ctx)
        writeAtomic(f, rulesText.toByteArray(Charsets.UTF_8))
        loadCustomRulesSync(ctx)
    }

    suspend fun appendCustomRuleAndRebuild(ctx: Context, ruleLine: String): Int = withContext(Dispatchers.IO) {
        val cur = readCustomRules(ctx)
        val next = if (cur.isBlank()) ruleLine else "$cur\n$ruleLine"
        saveCustomRulesAndRebuild(ctx, next)
    }

    /**
     * Downloads all enabled filter list subscriptions (strict HTTPS + SSRF guard + 5 MB cap/source),
     * merges with custom rules, compiles via Rust `adblock-rust`, atomically swaps Engine,
     * and persists `shields_live.dat` for instant next cold start.
     */
    suspend fun updateAllSubscriptionsAndRebuild(ctx: Context): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val listsDir = File(ctx.filesDir, "shields/lists").apply { mkdirs() }
        val subs = YuePrefsClient.loadSubscriptions(ctx).filter { it.enabled }
        var updatedSources = 0
        for (sub in subs) {
            if (!sub.url.startsWith("https://") || YueNative.nativeIsLoopbackOrPrivate(sub.url)) {
                continue
            }
            val text = downloadTextSafe(sub.url, maxBytes = 5 * 1024 * 1024) ?: continue
            val outFile = File(listsDir, "sub_${sub.id}.txt")
            writeAtomic(outFile, text.toByteArray(Charsets.UTF_8))
            val ruleCount = YueNative.nativeAdblockCountValidRules(text)
            YuePrefsClient.updateSubscriptionStats(ctx, sub.id, ruleCount)
            updatedSources++
        }
        val totalRules = rebuildFromAllSourcesSync(ctx)
        if (updatedSources > 0) {
            YuePrefsClient.putLong(ctx, YuePrefsClient.KEY_SHIELDS_LAST_UPDATE_MS, System.currentTimeMillis())
        }
        updatedSources to totalRules
    }

    fun rebuildFromAllSourcesSync(ctx: Context): Int {
        val listsDir = File(ctx.filesDir, "shields/lists")
        val subs = YuePrefsClient.loadSubscriptions(ctx).filter { it.enabled }
        val trusted = StringBuilder(256 * 1024)
        val untrusted = StringBuilder(64 * 1024)

        var anySubFile = false
        for (sub in subs) {
            val f = File(listsDir, "sub_${sub.id}.txt")
            if (f.isFile) {
                if (sub.builtin) trusted.append(f.readText(Charsets.UTF_8)).append('\n')
                else untrusted.append(f.readText(Charsets.UTF_8)).append('\n')
                anySubFile = true
            }
        }
        loadCustomRulesSync(ctx)
        if (!anySubFile) {
            loadBestSnapshotSync(ctx)
            return 0
        }
        // Always merge bundled curated baseline (YouTube / VN ad networks) under trusted permission
        try {
            ctx.assets.open("shields_curated.txt").use { trusted.append(it.readBytes().toString(Charsets.UTF_8)).append('\n') }
        } catch (_: Exception) {
        }
        val total = YueNative.nativeAdblockCompileFilterSets(trusted.toString(), untrusted.toString())
        val snap = YueNative.nativeAdblockSerializeSnapshot()
        if (snap.isNotEmpty()) {
            val liveFile = File(ctx.filesDir, "shields/shields_live.dat").apply { parentFile?.mkdirs() }
            writeAtomic(liveFile, snap)
            YuePrefsClient.putString(ctx, YuePrefsClient.KEY_SHIELDS_SNAPSHOT_VER, SNAPSHOT_SCHEMA_VER)
        }
        return total
    }

    private fun downloadTextSafe(urlStr: String, maxBytes: Int): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 25_000
                // HttpURLConnection never follows HTTPS->HTTP downgrades, so same-protocol redirects are safe
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "YueBrowser/1.0")
            }
            if (conn.responseCode != 200) return null
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16_384)
            conn.inputStream.use { inp ->
                while (out.size() < maxBytes) {
                    val n = inp.read(buf, 0, minOf(buf.size, maxBytes - out.size()))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
            // Drop potentially truncated trailing partial line
            val raw = out.toString("UTF-8")
            val lastNl = raw.lastIndexOf('\n')
            if (out.size() >= maxBytes && lastNl > 0) raw.substring(0, lastNl) else raw
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun writeAtomic(target: File, data: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.${android.os.Process.myPid()}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(data)
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    private fun inferRequestType(url: String, headers: Map<String, String>?): String {
        var dest = ""
        var accept = ""
        if (headers != null) {
            for ((k, v) in headers) {
                when {
                    k.equals("Sec-Fetch-Dest", ignoreCase = true) -> dest = v.lowercase()
                    k.equals("Accept", ignoreCase = true) -> accept = v.lowercase()
                }
            }
        }
        return when {
            dest == "document" -> "document"
            dest == "script" || url.contains(".js") -> "script"
            dest == "image" || accept.startsWith("image/") -> "image"
            dest == "style" || url.contains(".css") -> "stylesheet"
            dest == "iframe" || dest == "frame" -> "subdocument"
            dest == "font" -> "font"
            dest == "video" || dest == "audio" -> "media"
            dest == "empty" -> "xmlhttprequest"
            else -> "other"
        }
    }

    private fun buildSurrogateResponse(dataUri: String): WebResourceResponse {
        val comma = dataUri.indexOf(',')
        if (comma < 0) return buildEmptyBlockResponse("other")
        val meta = dataUri.substring(5, comma)
        val mime = meta.substringBefore(';').ifBlank { "text/plain" }
        val payload = dataUri.substring(comma + 1)
        val bytes = if (meta.contains(";base64")) {
            try { Base64.decode(payload, Base64.DEFAULT) } catch (_: Exception) { ByteArray(0) }
        } else {
            payload.toByteArray(Charsets.UTF_8)
        }
        return WebResourceResponse(
            mime,
            "utf-8",
            200,
            "OK",
            mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store"),
            ByteArrayInputStream(bytes)
        )
    }

    private fun buildEmptyBlockResponse(reqType: String): WebResourceResponse {
        val (mime, data) = when (reqType) {
            "image" -> "image/gif" to EMPTY_GIF
            "script" -> "application/javascript" to ByteArray(0)
            "stylesheet" -> "text/css" to ByteArray(0)
            else -> "text/plain" to ByteArray(0)
        }
        return WebResourceResponse(
            mime,
            "utf-8",
            200,
            "OK",
            mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store"),
            ByteArrayInputStream(data)
        )
    }
}
