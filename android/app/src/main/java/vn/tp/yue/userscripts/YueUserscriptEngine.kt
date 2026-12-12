package vn.tp.yue.userscripts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.core.TabManager
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.downloads.DownloadCoordinator
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueTheme
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Full Tampermonkey/Violentmonkey-compatible Userscript runtime for Yue Browser.
 * - Executes all 4 `@run-at` phases natively via `addDocumentStartJavaScript` (0 `eval()`, bypasses CSP & Trusted Types).
 * - Uses an unexposed per-process secret channel token so arbitrary webpages/iframes cannot spoof `US_*` IPC calls.
 * - Separates script-list generation (reload hint) from GM storage writes (no false reload toasts).
 * - Multi-tab live sync + full `GM_*` & `GM.*` APIs + `GM_xmlhttpRequest` with DNS-rebinding SSRF checks.
 */
object YueUserscriptEngine {

    data class ScriptRunStatus(
        val scriptId: Long,
        val scriptName: String,
        val ok: Boolean,
        val errorMessage: String,
        val url: String,
        val updatedMs: Long
    )

    data class RegisteredMenuCommand(
        val tabId: Int,
        val scriptId: Long,
        val scriptName: String,
        val cmdId: String,
        val caption: String
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val storeWriteExecutor = Executors.newSingleThreadExecutor()
    private val xhrExecutor = Executors.newFixedThreadPool(4)
    private val scriptListGen = AtomicLong(1L)
    private val handlerRevisionGen = AtomicLong(1L)
    private val channelSecretToken: String = UUID.randomUUID().toString()
    /** Per-process secret per installed script; only ever embedded in document-start code the page cannot read. */
    private val scriptKeys = ConcurrentHashMap<Long, String>()

    private fun scriptKey(sid: Long): String = scriptKeys.computeIfAbsent(sid) { UUID.randomUUID().toString() }

    @Volatile
    private var cachedScripts: List<YuePrefsClient.UserscriptEntry> = emptyList()

    @Volatile
    private var cacheLoadedAtMs: Long = 0L

    @Volatile
    var openTabCallback: ((String, Boolean) -> Unit)? = null

    private val liveGmStores = ConcurrentHashMap<Long, ConcurrentHashMap<String, String>>()
    private val tabStatuses = ConcurrentHashMap<Int, ConcurrentHashMap<Long, ScriptRunStatus>>()
    private val tabMenuCommands = ConcurrentHashMap<Int, ConcurrentHashMap<String, RegisteredMenuCommand>>()
    private val webViewHandlers = ConcurrentHashMap<Int, Pair<Long, MutableList<ScriptHandler>>>()
    private val oversizedScriptIds = ConcurrentHashMap.newKeySet<Long>()

    private val HOST_ONLY_ORIGIN_RE = Regex("""^(\*|http|https)://(\*\.)?[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+(:[1-9]\d{0,4})?$""")

    fun currentGeneration(): Long = scriptListGen.get()

    fun invalidate() {
        cacheLoadedAtMs = 0L
        scriptListGen.incrementAndGet()
        handlerRevisionGen.incrementAndGet()
    }

    fun clearTabTelemetry(tabId: Int) {
        tabStatuses.remove(tabId)
        tabMenuCommands.remove(tabId)
        YueTtsController.stop(tabId)
    }

    /**
     * Preserves `document-start` telemetry/menu items just posted for `activeUrl` right before `onPageStarted` fires.
     */
    fun clearTabTelemetryExceptUrl(tabId: Int, activeUrl: String) {
        val now = System.currentTimeMillis()
        tabStatuses[tabId]?.let { map ->
            val it = map.entries.iterator()
            while (it.hasNext()) {
                val e = it.next().value
                val sameUrl = e.url == activeUrl && (now - e.updatedMs) < 1_500L
                if (!sameUrl) it.remove()
            }
        }
        tabMenuCommands.remove(tabId)
    }

    fun releaseWebViewHandlers(tabId: Int) {
        webViewHandlers.remove(tabId)?.second?.forEach { handler ->
            runCatching { handler.remove() }
        }
    }

    fun getTabStatuses(tabId: Int): Map<Long, ScriptRunStatus> =
        tabStatuses[tabId]?.toMap() ?: emptyMap()

    fun getTabMenuCommands(tabId: Int): List<RegisteredMenuCommand> =
        tabMenuCommands[tabId]?.values?.toList()?.sortedBy { it.scriptName.lowercase(Locale.ROOT) } ?: emptyList()

    fun invokeMenuCommand(wv: WebView?, cmdId: String) {
        wv ?: return
        val qId = JSONObject.quote(cmdId)
        wv.post {
            wv.evaluateJavascript("(function(){try{if(!window.__yueGmRuntime)return 'no_rt';return window.__yueGmRuntime.invokeMenu($qId);}catch(e){return 'js_err:'+e;}})();", null)
        }
    }

    fun dispatchSpaUrlChange(wv: WebView?, newUrl: String) {
        wv ?: return
        val qUrl = JSONObject.quote(newUrl)
        wv.post {
            wv.evaluateJavascript("if(window.__yueGmRuntime)window.__yueGmRuntime.onSpaUrlChange($qUrl);", null)
        }
    }

    fun syncWebViewDocumentStartScripts(ctx: Context, wv: WebView, tab: TabManager.BrowserTab, isIncognito: Boolean) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        if (isIncognito) {
            releaseWebViewHandlers(tab.id)
            return
        }
        val rev = handlerRevisionGen.get()
        val existing = webViewHandlers[tab.id]
        if (existing != null && existing.first == rev) return

        existing?.second?.forEach { h -> runCatching { h.remove() } }
        oversizedScriptIds.clear()
        val newHandlers = mutableListOf<ScriptHandler>()
        val enabled = ensureLoaded(ctx).filter { it.enabled }
        if (enabled.isNotEmpty()) {
            runCatching {
                newHandlers += WebViewCompat.addDocumentStartJavaScript(wv, buildRuntimePreambleJs(ctx), setOf("*"))
            }
            for (script in enabled) {
                val js = buildScriptRegistrationJs(ctx, script)
                // Guard against Android Binder ~1MB TransactionTooLargeException on huge @require/@resource scripts
                if (js.length > 360_000) {
                    oversizedScriptIds += script.id
                    continue
                }
                val origins = extractSafeOriginRules(script)
                val added = runCatching {
                    WebViewCompat.addDocumentStartJavaScript(wv, js, origins)
                }.getOrElse {
                    runCatching { WebViewCompat.addDocumentStartJavaScript(wv, js, setOf("*")) }.getOrNull()
                }
                if (added != null) newHandlers += added
                else oversizedScriptIds += script.id
            }
        }
        webViewHandlers[tab.id] = rev to newHandlers
    }

    fun buildOversizedOrLegacyFallbackJsList(ctx: Context, url: String, legacyNoDocStart: Boolean): List<String> {
        val list = matchingScripts(ctx, url, null).filter { legacyNoDocStart || it.id in oversizedScriptIds }
        if (list.isEmpty()) return emptyList()
        val out = ArrayList<String>(list.size + 1)
        out += buildRuntimePreambleJs(ctx)
        for (s in list) {
            out += buildScriptRegistrationJs(ctx, s)
        }
        return out
    }

    private fun ensureLoaded(ctx: Context): List<YuePrefsClient.UserscriptEntry> {
        val now = System.currentTimeMillis()
        if (cacheLoadedAtMs == 0L || now - cacheLoadedAtMs > 5_000L) {
            cachedScripts = YuePrefsClient.loadUserscripts(ctx)
            cacheLoadedAtMs = now
        }
        return cachedScripts
    }

    fun matchingScripts(ctx: Context, url: String, runAt: String? = null): List<YuePrefsClient.UserscriptEntry> {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return emptyList()
        val all = ensureLoaded(ctx)
        if (all.isEmpty()) return emptyList()
        return all.filter { s ->
            s.enabled &&
                (runAt == null || s.runAt.equals(runAt, ignoreCase = true)) &&
                YueNative.nativeUserscriptMatchUrl(url, s.matchRules, s.includeRules, s.excludeRules)
        }
    }

    private fun getOrLoadGmMap(ctx: Context, scriptId: Long): ConcurrentHashMap<String, String> {
        liveGmStores[scriptId]?.let { return it }
        val raw = YuePrefsClient.getString(ctx, "us_store_$scriptId", "{}")
        val map = ConcurrentHashMap<String, String>()
        runCatching {
            if (raw.startsWith("{") && raw.endsWith("}")) {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    map[k] = obj.optString(k, "null")
                }
            }
        }
        val prev = liveGmStores.putIfAbsent(scriptId, map)
        return prev ?: map
    }

    fun isGmStoreEmpty(ctx: Context, scriptId: Long): Boolean =
        getOrLoadGmMap(ctx, scriptId).isEmpty()

    fun getGmStoreSnapshot(ctx: Context, scriptId: Long): Map<String, String> =
        getOrLoadGmMap(ctx, scriptId).toSortedMap(String.CASE_INSENSITIVE_ORDER)

    private fun loadGmStoreJson(ctx: Context, scriptId: Long): String {
        val map = getOrLoadGmMap(ctx, scriptId)
        if (map.isEmpty()) return "{}"
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        return obj.toString()
    }

    fun saveGmValue(ctx: Context, scriptId: Long, key: String, encodedJsonVal: String?) {
        val map = getOrLoadGmMap(ctx, scriptId)
        if (encodedJsonVal == null) {
            map.remove(key)
        } else {
            map[key] = encodedJsonVal
        }
        handlerRevisionGen.incrementAndGet()
        val appCtx = ctx.applicationContext
        val snapshot = HashMap(map)
        storeWriteExecutor.execute {
            val obj = JSONObject()
            for ((k, v) in snapshot) obj.put(k, v)
            YuePrefsClient.putString(appCtx, "us_store_$scriptId", obj.toString())
        }
    }

    fun clearGmStore(ctx: Context, scriptId: Long) {
        // Keep an empty map in memory so rapid reloads never re-hydrate stale DB rows before async write lands
        liveGmStores[scriptId] = ConcurrentHashMap()
        handlerRevisionGen.incrementAndGet()
        val appCtx = ctx.applicationContext
        storeWriteExecutor.execute {
            YuePrefsClient.putString(appCtx, "us_store_$scriptId", "{}")
        }
    }

    fun handleChannelMessage(
        ctx: Context,
        tab: TabManager.BrowserTab,
        wv: WebView?,
        type: String,
        obj: JSONObject,
        isIncognito: Boolean,
        isMainFrame: Boolean = true,
        sourceOrigin: String? = null
    ): Boolean {
        if (!type.startsWith("US_")) return false
        if (isIncognito) return true
        // Authenticate message origin via per-process closure secret token
        if (obj.optString("tok", "") != channelSecretToken) return true
        // Defence in depth: the sender must be an enabled script that may run on the frame's real
        // origin (as reported by WebView, not the page) and that declared the API it is using.
        val gateSid = obj.optLong("sid", 0L)
        val gateScript = ensureLoaded(ctx).firstOrNull { it.id == gateSid && it.enabled } ?: return true
        if (sourceOrigin != null && !scriptMayRunOnOrigin(gateScript, sourceOrigin)) return true
        if (!hasGrantFor(gateScript, type)) return true

        when (type) {
            "US_GM_SET" -> {
                val sid = obj.optLong("sid", 0L)
                val k = obj.optString("k", "")
                val v = obj.optString("v", "null").ifBlank { "null" }
                if (sid > 0L && k.isNotEmpty()) saveGmValue(ctx, sid, k, v)
                return true
            }
            "US_GM_DEL" -> {
                val sid = obj.optLong("sid", 0L)
                val k = obj.optString("k", "")
                if (sid > 0L && k.isNotEmpty()) saveGmValue(ctx, sid, k, null)
                return true
            }
            "US_STATUS" -> {
                if (!isMainFrame) return true
                val sid = obj.optLong("sid", 0L)
                if (sid > 0L) {
                    val statusMap = tabStatuses.computeIfAbsent(tab.id) { ConcurrentHashMap() }
                    statusMap[sid] = ScriptRunStatus(
                        scriptId = sid,
                        scriptName = obj.optString("name", "Script"),
                        ok = obj.optBoolean("ok", true),
                        errorMessage = obj.optString("err", ""),
                        url = obj.optString("url", tab.url),
                        updatedMs = System.currentTimeMillis()
                    )
                }
                return true
            }
            "US_MENU_REG" -> {
                val sid = obj.optLong("sid", 0L)
                val cmdId = obj.optString("cmdId", "")
                val caption = obj.optString("caption", "")
                if (sid > 0L && cmdId.isNotEmpty() && caption.isNotEmpty()) {
                    val map = tabMenuCommands.computeIfAbsent(tab.id) { ConcurrentHashMap() }
                    map[cmdId] = RegisteredMenuCommand(
                        tabId = tab.id,
                        scriptId = sid,
                        scriptName = obj.optString("scriptName", "Script"),
                        cmdId = cmdId,
                        caption = caption
                    )
                }
                return true
            }
            "US_MENU_UNREG" -> {
                val cmdId = obj.optString("cmdId", "")
                val sid = obj.optLong("sid", 0L)
                if (cmdId.isNotEmpty()) {
                    tabMenuCommands[tab.id]?.let { map ->
                        if (map.remove(cmdId) == null && sid > 0L) {
                            val matchKey = map.entries.firstOrNull {
                                it.value.scriptId == sid && it.value.caption == cmdId
                            }?.key
                            if (matchKey != null) map.remove(matchKey)
                        }
                    }
                }
                return true
            }
            "US_GM_OPEN_TAB" -> {
                val targetUrl = obj.optString("url", "").trim()
                val active = obj.optBoolean("active", true)
                if (targetUrl.startsWith("https://") || targetUrl.startsWith("http://")) {
                    mainHandler.post { openTabCallback?.invoke(targetUrl, active) }
                }
                return true
            }
            "US_GM_CLIP" -> {
                val text = obj.optString("text", "")
                mainHandler.post {
                    runCatching {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("userscript", text))
                    }
                }
                return true
            }
            "US_GM_NOTIFY" -> {
                val title = obj.optString("title", "").trim()
                val text = obj.optString("text", "").trim()
                val msg = if (title.isNotEmpty() && text.isNotEmpty()) "$title: $text" else (text.ifEmpty { title })
                if (msg.isNotEmpty()) {
                    mainHandler.post {
                        Toast.makeText(ctx.applicationContext, msg.take(180), Toast.LENGTH_SHORT).show()
                    }
                }
                return true
            }
            "US_GM_DL" -> {
                val dlUrl = obj.optString("url", "").trim()
                val dlName = obj.optString("name", "").trim()
                val dlId = obj.optString("dlId", "")
                if (dlUrl.startsWith("data:", ignoreCase = true)) {
                    DownloadCoordinator.saveDataUriDownload(
                        ctx = ctx.applicationContext,
                        dataUri = dlUrl,
                        suggestedName = dlName.ifBlank { "download" },
                        refererUrl = tab.url,
                        incognito = false
                    )
                    sendDlDone(wv, dlId, true, "")
                } else if ((dlUrl.startsWith("https://") || dlUrl.startsWith("http://")) &&
                    UserscriptAssetStore.isPublicHttpsResolvedSafe(dlUrl)
                ) {
                    val smartName = dlName.ifBlank {
                        DownloadCoordinator.resolveSmartFileName(dlUrl, "", "", tab.url)
                    }
                    DownloadCoordinator.startDirectDownload(
                        ctx = ctx.applicationContext,
                        url = dlUrl,
                        filename = smartName,
                        refererUrl = tab.url,
                        mimeType = DownloadCoordinator.guessMimeFromName(smartName),
                        incognito = false
                    )
                    sendDlDone(wv, dlId, true, "")
                } else {
                    sendDlDone(wv, dlId, false, "Unsupported URL")
                }
                return true
            }
            "US_GM_XHR" -> {
                handleXhrRequest(ctx, sourceOrigin?.let { "$it/" } ?: tab.url, wv, obj)
                return true
            }
            "US_TTS_SPEAK" -> {
                val uid = obj.optString("uid", "")
                val text = obj.optString("text", "")
                val rate = obj.optDouble("rate", 1.0).toFloat()
                val pitch = obj.optDouble("pitch", 1.0).toFloat()
                val lang = obj.optString("lang", "vi-VN")
                val voice = obj.optString("voice", "")
                if (uid.isNotEmpty()) {
                    YueTtsController.speak(ctx, tab.id, wv, text, rate, pitch, lang, voice, uid)
                }
                return true
            }
            "US_TTS_VOICES" -> {
                val reqId = obj.optString("reqId", "")
                if (reqId.isNotEmpty()) {
                    YueTtsController.fetchVoicesAsync(ctx, wv, reqId)
                }
                return true
            }
            "US_TTS_STOP" -> {
                YueTtsController.stop(tab.id)
                return true
            }
            "US_TTS_SESSION" -> {
                val sessionWv = wv ?: return true
                YueReadingSession.update(
                    ctx,
                    tab.id,
                    sessionWv,
                    obj.optString("title", "").take(200).ifBlank { tab.title },
                    YueNative.nativeExtractHost(tab.url),
                    obj.optInt("index", 0),
                    obj.optInt("total", 1).coerceIn(1, 100_000),
                    obj.optBoolean("playing", true)
                )
                return true
            }
            "US_TTS_SESSION_END" -> {
                YueReadingSession.end(ctx, tab.id)
                return true
            }
            "US_TTS_INSTALL_VOICE" -> {
                YueTtsController.openInstallVoiceData(ctx)
                return true
            }
            "US_TTS_ENGINE_SETTINGS" -> {
                YueTtsController.openEngineSettings(ctx)
                return true
            }
            "US_TTS_ENGINES" -> {
                val reqId = obj.optString("reqId", "")
                if (reqId.isNotEmpty()) {
                    YueTtsController.fetchEngineInfoAsync(ctx, wv, reqId)
                }
                return true
            }
        }
        return false
    }

    /** Host-level check of @match rules against the frame's verified origin; @include rules are trusted as-is. */
    private fun scriptMayRunOnOrigin(script: YuePrefsClient.UserscriptEntry, origin: String): Boolean {
        val u = runCatching { java.net.URI(origin) }.getOrNull() ?: return false
        val scheme = u.scheme?.lowercase(Locale.ROOT) ?: return false
        val host = u.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return false
        if (scheme != "http" && scheme != "https") return false
        if (script.includeRules.isNotBlank()) return true
        for (raw in script.matchRules.lines()) {
            val p = raw.trim()
            if (p.isEmpty()) continue
            if (p == "<all_urls>" || p == "*") return true
            val idx = p.indexOf("://")
            if (idx <= 0) continue
            val sch = p.substring(0, idx).lowercase(Locale.ROOT)
            if (sch != "*" && sch != "http*" && sch != scheme) continue
            val hostPat = p.substring(idx + 3).substringBefore('/').substringBefore(':').lowercase(Locale.ROOT)
            when {
                hostPat == "*" || hostPat.contains(".tld") -> return true
                hostPat.startsWith("*.") -> {
                    val base = hostPat.removePrefix("*.")
                    if (host == base || host.endsWith(".$base")) return true
                }
                host == hostPat -> return true
            }
        }
        return false
    }

    /**
     * Grants are enforced like Tampermonkey once a script declares any; scripts with no @grant
     * lines keep the legacy "everything available" behaviour so older scripts do not break.
     */
    private fun hasGrantFor(script: YuePrefsClient.UserscriptEntry, type: String): Boolean {
        val needed = GRANTS_BY_MESSAGE[type] ?: return true
        val grants = UserscriptAssetStore.parseMetaJson(script.metaJson).grants
            .map { it.trim() }.filter { it.isNotEmpty() }
        if (grants.isEmpty()) return true
        return grants.any { g -> needed.any { it.equals(g, ignoreCase = true) } }
    }

    private val GRANTS_BY_MESSAGE: Map<String, List<String>> = mapOf(
        "US_GM_SET" to listOf("GM_setValue", "GM.setValue"),
        "US_GM_DEL" to listOf("GM_deleteValue", "GM.deleteValue"),
        "US_MENU_REG" to listOf("GM_registerMenuCommand", "GM.registerMenuCommand"),
        "US_MENU_UNREG" to listOf("GM_registerMenuCommand", "GM.registerMenuCommand", "GM_unregisterMenuCommand", "GM.unregisterMenuCommand"),
        "US_GM_OPEN_TAB" to listOf("GM_openInTab", "GM.openInTab"),
        "US_GM_CLIP" to listOf("GM_setClipboard", "GM.setClipboard"),
        "US_GM_NOTIFY" to listOf("GM_notification", "GM.notification"),
        "US_GM_DL" to listOf("GM_download", "GM.download"),
        "US_GM_XHR" to listOf("GM_xmlhttpRequest", "GM.xmlHttpRequest", "GM.xmlhttpRequest"),
        "US_TTS_SPEAK" to listOf("GM_tts", "GM.tts"),
        "US_TTS_VOICES" to listOf("GM_tts", "GM.tts"),
        "US_TTS_STOP" to listOf("GM_tts", "GM.tts"),
        "US_TTS_SESSION" to listOf("GM_tts", "GM.tts"),
        "US_TTS_SESSION_END" to listOf("GM_tts", "GM.tts"),
        "US_TTS_INSTALL_VOICE" to listOf("GM_tts", "GM.tts"),
        "US_TTS_ENGINE_SETTINGS" to listOf("GM_tts", "GM.tts"),
        "US_TTS_ENGINES" to listOf("GM_tts", "GM.tts")
    )

    private fun sendDlDone(wv: WebView?, dlId: String, ok: Boolean, err: String) {
        if (dlId.isEmpty() || wv == null) return
        val js = "if(window.__yueGmRuntime)window.__yueGmRuntime.onDl(${JSONObject.quote(dlId)},$ok,${JSONObject.quote(err)});"
        wv.post { wv.evaluateJavascript(js, null) }
    }

    private fun handleXhrRequest(ctx: Context, pageUrl: String, wv: WebView?, obj: JSONObject) {
        val reqId = obj.optString("reqId", "")
        val sid = obj.optLong("sid", 0L)
        val rawUrl = obj.optString("url", "").trim()
        val method = obj.optString("method", "GET").uppercase(Locale.ROOT)
        val headersObj = obj.optJSONObject("headers")
        val bodyData = if (obj.isNull("data")) null else obj.optString("data", "")
        val timeoutMs = obj.optInt("timeout", 15000).coerceIn(2000, 45000)
        val wantBinary = obj.optBoolean("binary", false)
        val anonymous = obj.optBoolean("anonymous", false)

        fun sendXhrCallback(
            phase: String,
            status: Int,
            statusText: String,
            finalUrl: String,
            respHeaders: String,
            respText: String,
            respB64: String,
            err: String
        ) {
            val payload = JSONObject().apply {
                put("phase", phase)
                put("status", status)
                put("statusText", statusText)
                put("finalUrl", finalUrl)
                put("responseHeaders", respHeaders)
                put("responseText", respText)
                put("responseB64", respB64)
                put("error", err)
            }
            val js = "if(window.__yueGmRuntime)window.__yueGmRuntime.onXhr(${JSONObject.quote(reqId)},$payload);"
            wv?.post { wv.evaluateJavascript(js, null) }
        }

        if (reqId.isEmpty() || wv == null) return
        val script = ensureLoaded(ctx).firstOrNull { it.id == sid }
        if (script == null) {
            sendXhrCallback("error", 0, "Unknown Script", rawUrl, "", "", "", "Invalid script ID")
            return
        }
        val meta = UserscriptAssetStore.parseMetaJson(script.metaJson)
        if (meta.connects.isNotEmpty() && !isConnectAllowed(rawUrl, pageUrl, meta.connects)) {
            sendXhrCallback("error", 0, "Connect Denied", rawUrl, "", "", "", "Host not in @connect list")
            return
        }

        xhrExecutor.execute {
            if (!UserscriptAssetStore.isPublicHttpsResolvedSafe(rawUrl)) {
                sendXhrCallback("error", 0, "Blocked URL", rawUrl, "", "", "", "Blocked non-public or unsupported scheme")
                return@execute
            }
            var curUrl = rawUrl
            var conn: HttpURLConnection? = null
            try {
                for (hop in 0..4) {
                    if (!UserscriptAssetStore.isPublicHttpsResolvedSafe(curUrl)) {
                        sendXhrCallback("error", 0, "Blocked Redirect", curUrl, "", "", "", "Redirected to private/unsupported host")
                        return@execute
                    }
                    conn = (URL(curUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = if (method in setOf("GET", "POST", "PUT", "DELETE", "HEAD", "PATCH")) method else "GET"
                        connectTimeout = timeoutMs
                        readTimeout = timeoutMs
                        instanceFollowRedirects = false
                        var hasCustomUa = false
                        var hasCookie = false
                        if (headersObj != null) {
                            val keys = headersObj.keys()
                            while (keys.hasNext()) {
                                val hk = keys.next()
                                if (hk.equals("User-Agent", true)) hasCustomUa = true
                                if (hk.equals("Cookie", true)) hasCookie = true
                                if (!hk.equals("Host", true) && !hk.equals("Content-Length", true)) {
                                    setRequestProperty(hk, headersObj.optString(hk, ""))
                                }
                            }
                        }
                        if (!hasCustomUa) setRequestProperty("User-Agent", "YueBrowser-GMXHR/1.0")
                        if (!anonymous && !hasCookie) {
                            runCatching { CookieManager.getInstance().getCookie(curUrl) }
                                .getOrNull()?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Cookie", it) }
                        }
                        if (bodyData != null && (requestMethod == "POST" || requestMethod == "PUT" || requestMethod == "PATCH")) {
                            doOutput = true
                            val bytes = bodyData.toByteArray(Charsets.UTF_8)
                            setFixedLengthStreamingMode(bytes.size)
                            outputStream.use { it.write(bytes) }
                        }
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location").orEmpty()
                        conn.disconnect()
                        conn = null
                        if (loc.isBlank()) break
                        curUrl = URL(URL(curUrl), loc).toString()
                        continue
                    }
                    val statusMsg = conn.responseMessage.orEmpty()
                    val hdrBuilder = StringBuilder()
                    conn.headerFields?.forEach { (k, vals) ->
                        if (k != null && vals != null) {
                            for (v in vals) hdrBuilder.append(k).append(": ").append(v).append("\r\n")
                        }
                    }
                    val stream = if (code < 400) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                    val bodyBytes = stream?.use { inp ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        val cap = 3 * 1024 * 1024
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            if (total + n > cap) break
                            out.write(buf, 0, n)
                            total += n
                        }
                        out.toByteArray()
                    } ?: ByteArray(0)
                    val finalUrl = conn.url?.toString() ?: curUrl
                    conn.disconnect()
                    conn = null
                    val bodyText = if (wantBinary) "" else bodyBytes.toString(Charsets.UTF_8)
                    val bodyB64 = if (wantBinary) Base64.encodeToString(bodyBytes, Base64.NO_WRAP) else ""
                    sendXhrCallback("load", code, statusMsg, finalUrl, hdrBuilder.toString(), bodyText, bodyB64, "")
                    return@execute
                }
                sendXhrCallback("error", 0, "Too many redirects", curUrl, "", "", "", "Too many redirects")
            } catch (e: java.net.SocketTimeoutException) {
                sendXhrCallback("timeout", 0, "Timeout", curUrl, "", "", "", e.message ?: "Timeout")
            } catch (e: Exception) {
                sendXhrCallback("error", 0, "Network error", curUrl, "", "", "", e.message ?: "Request failed")
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun isConnectAllowed(targetUrl: String, pageUrl: String, connects: List<String>): Boolean {
        val targetHost = YueNative.nativeExtractHost(targetUrl).lowercase(Locale.ROOT)
        if (targetHost.isEmpty()) return false
        val pageHost = YueNative.nativeExtractHost(pageUrl).lowercase(Locale.ROOT)
        for (rawRule in connects) {
            val r = rawRule.trim().lowercase(Locale.ROOT)
            if (r == "*" || r == targetHost) return true
            if (r == "self" && pageHost.isNotEmpty() && targetHost == pageHost) return true
            if (r.contains('.') && (targetHost == r || targetHost.endsWith(".$r"))) return true
        }
        return false
    }

    private fun extractSafeOriginRules(script: YuePrefsClient.UserscriptEntry): Set<String> {
        if (script.includeRules.isNotBlank()) return setOf("*")
        val matches = script.matchRules.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (matches.isEmpty()) return setOf("*")
        val origins = LinkedHashSet<String>()
        for (pat in matches) {
            if (pat == "<all_urls>" || pat == "*" || pat.contains(".tld")) return setOf("*")
            val idx = pat.indexOf("://")
            if (idx <= 0) return setOf("*")
            val scheme = pat.substring(0, idx).lowercase(Locale.ROOT)
            val after = pat.substring(idx + 3)
            val hostPart = after.substringBefore('/')
            if (hostPart == "*" || hostPart.isEmpty()) return setOf("*")
            if (hostPart.indexOf('*', 2) >= 0) return setOf("*")
            val hostOnlyNoPort = hostPart.substringBefore(':')
            val cleanForSubCheck = hostOnlyNoPort.removePrefix("*.")
            if (!cleanForSubCheck.contains('.')) return setOf("*")
            val portStr = hostPart.substringAfter(':', "")
            if (portStr.isNotEmpty()) {
                val port = portStr.toIntOrNull()
                if (port == null || port !in 1..65535) return setOf("*")
            }
            val schemes = when (scheme) {
                "*" -> listOf("https", "http")
                "http", "https" -> listOf(scheme)
                else -> return setOf("*")
            }
            for (sc in schemes) {
                val candidate = "$sc://$hostPart"
                if (!HOST_ONLY_ORIGIN_RE.matches(candidate)) return setOf("*")
                origins += candidate
                // Chromium OriginMatcher *.domain.tld does NOT match apex domain.tld automatically
                if (hostPart.startsWith("*.")) {
                    val apex = "$sc://${hostPart.removePrefix("*.")}"
                    if (HOST_ONLY_ORIGIN_RE.matches(apex)) origins += apex
                }
            }
        }
        return if (origins.isEmpty() || origins.size > 16) setOf("*") else origins
    }

    /**
     * Exposes Yue's live UI palette to userscripts as `GM_info.yueTheme` so extension UIs
     * (e.g. Yue EQ) render with the user's chosen theme mode and accent.
     * In "follow system" mode both palettes are sent and the page picks via `prefers-color-scheme`.
     * Baked into the registration JS: callers must [invalidate] after theme/accent changes.
     */
    private fun buildYueThemeJson(ctx: Context): JSONObject {
        fun hex(c: Int) = String.format(Locale.ROOT, "#%06X", c and 0xFFFFFF)
        fun paletteJson(p: YueTheme.Palette) = JSONObject().apply {
            put("isDark", p.isDark)
            put("bg", hex(p.bg))
            put("surface", hex(p.surface))
            put("pillBg", hex(p.pillBg))
            put("divider", hex(p.divider))
            put("textPrimary", hex(p.textPrimary))
            put("textSecondary", hex(p.textSecondary))
            put("accent", hex(p.accent))
            put("accentSoft", hex(p.accentSoft))
            put("danger", hex(p.danger))
        }
        val mode = YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_THEME_MODE, YueTheme.MODE_SYSTEM)
        val baseUiMode = ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()
        return JSONObject().apply {
            if (mode == YueTheme.MODE_SYSTEM) {
                put("followSystem", true)
                put("light", paletteJson(YueTheme.resolve(ctx, false, baseUiMode or Configuration.UI_MODE_NIGHT_NO)))
                put("dark", paletteJson(YueTheme.resolve(ctx, false, baseUiMode or Configuration.UI_MODE_NIGHT_YES)))
            } else {
                val active = YueTheme.resolve(ctx, false)
                val json = paletteJson(active)
                put("followSystem", false)
                put("active", if (active.isDark) "dark" else "light")
                put("light", json)
                put("dark", json)
            }
        }
    }

    private fun extractMetaStr(code: String): String {
        val s = code.indexOf("==UserScript==")
        val e = code.indexOf("==/UserScript==")
        if (s < 0 || e <= s) return ""
        return code.substring(s, minOf(code.length, e + "==/UserScript==".length))
    }

    private fun buildScriptRegistrationJs(ctx: Context, script: YuePrefsClient.UserscriptEntry): String {
        val meta = UserscriptAssetStore.parseMetaJson(script.metaJson)
        val requiresCode = UserscriptAssetStore.loadRequiredBundleJs(ctx, meta.requires)
        val loadedResources = UserscriptAssetStore.loadResourceEntries(ctx, meta.resources)

        val matchArrJson = JSONArray(script.matchRules.lines().map { it.trim() }.filter { it.isNotEmpty() }).toString()
        val incArrJson = JSONArray(script.includeRules.lines().map { it.trim() }.filter { it.isNotEmpty() }).toString()
        val excArrJson = JSONArray(script.excludeRules.lines().map { it.trim() }.filter { it.isNotEmpty() }).toString()
        val initialStoreJson = loadGmStoreJson(ctx, script.id)

        val resTextObj = JSONObject()
        val resUrlObj = JSONObject()
        val resInfoArr = JSONArray()
        for (r in loadedResources) {
            resTextObj.put(r.name, r.text)
            resUrlObj.put(r.name, r.dataUri)
        }
        for (spec in meta.resources) {
            resInfoArr.put(JSONObject().apply {
                put("name", spec.name)
                put("url", spec.url)
                put("mimetype", spec.mime)
            })
        }

        val infoObj = JSONObject().apply {
            put("script", JSONObject().apply {
                put("name", script.name)
                put("namespace", script.namespace)
                put("version", script.version)
                put("description", script.description)
                put("runAt", script.runAt)
                put("matches", JSONArray(script.matchRules.lines().filter { it.isNotBlank() }))
                put("includes", JSONArray(script.includeRules.lines().filter { it.isNotBlank() }))
                put("excludes", JSONArray(script.excludeRules.lines().filter { it.isNotBlank() }))
                put("grants", JSONArray(meta.grants))
                put("resources", resInfoArr)
            })
            put("scriptMetaStr", extractMetaStr(script.code))
            put("scriptHandler", "Yue")
            put("version", runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "1.0.1")
            runCatching { buildYueThemeJson(ctx) }.getOrNull()?.let { put("yueTheme", it) }
        }

        val sid = script.id
        val keyJson = JSONObject.quote(scriptKey(sid))
        val nameJson = JSONObject.quote(script.name)
        val runAtJson = JSONObject.quote(script.runAt)
        val noFrames = meta.noframes || Regex("(?m)^\\s*//\\s*@noframes\\b").containsMatchIn(script.code)
        val unwrap = meta.unwrap

        val bodyExecution = if (unwrap) {
            """
            try {
              var unsafeWindow = window;
              var GM_info = gm.info;
              var GM = gm.GM;
              var GM_addStyle = gm.addStyle;
              var GM_addElement = gm.addElement;
              var GM_getValue = gm.getValue;
              var GM_setValue = gm.setValue;
              var GM_deleteValue = gm.deleteValue;
              var GM_listValues = gm.listValues;
              var GM_openInTab = gm.openInTab;
              var GM_xmlhttpRequest = gm.xmlhttpRequest;
              var GM_registerMenuCommand = gm.registerMenuCommand;
              var GM_unregisterMenuCommand = gm.unregisterMenuCommand;
              var GM_setClipboard = gm.setClipboard;
              var GM_download = gm.download;
              var GM_notification = gm.notification;
              var GM_log = gm.log;
              var GM_getResourceText = gm.getResourceText;
              var GM_getResourceURL = gm.getResourceURL;
              var GM_tts = gm.tts;
              $requiresCode
              ${script.code}
              gm.__status(true, '');
            } catch (e) {
              gm.__status(false, e && e.message ? e.message : String(e));
              try { console.error('[Userscript] ' + $nameJson + ': ' + (e && e.message ? e.message : String(e))); } catch (_) {}
            }
            """.trimIndent()
        } else {
            """
            (function(unsafeWindow, GM_info, GM, GM_addStyle, GM_addElement, GM_getValue, GM_setValue, GM_deleteValue, GM_listValues, GM_addValueChangeListener, GM_removeValueChangeListener, GM_openInTab, GM_xmlhttpRequest, GM_registerMenuCommand, GM_unregisterMenuCommand, GM_setClipboard, GM_download, GM_notification, GM_log, GM_getResourceText, GM_getResourceURL, GM_tts) {
              try {
                $requiresCode
                ${script.code}
                gm.__status(true, '');
              } catch (e) {
                gm.__status(false, e && e.message ? e.message : String(e));
                try { console.error('[Userscript] ' + $nameJson + ': ' + (e && e.message ? e.message : String(e))); } catch (_) {}
              }
            })(window, gm.info, gm.GM, gm.addStyle, gm.addElement, gm.getValue, gm.setValue, gm.deleteValue, gm.listValues, gm.addValueChangeListener, gm.removeValueChangeListener, gm.openInTab, gm.xmlhttpRequest, gm.registerMenuCommand, gm.unregisterMenuCommand, gm.setClipboard, gm.download, gm.notification, gm.log, gm.getResourceText, gm.getResourceURL, gm.tts);
            """.trimIndent()
        }

        return """
            (function() {
              if (${if (noFrames) "window !== window.top" else "false"}) return;
              var rt = window.__yueGmRuntime;
              if (!rt) return;
              rt.registerScript({
                sid: $sid,
                key: $keyJson,
                runAt: $runAtJson,
                m: $matchArrJson,
                i: $incArrJson,
                e: $excArrJson,
                name: $nameJson,
                info: $infoObj,
                store: $initialStoreJson,
                resT: $resTextObj,
                resU: $resUrlObj
              }, function(gm) {
                $bodyExecution
              });
            })();
        """.trimIndent()
    }

    private fun buildRuntimePreambleJs(ctx: Context): String {
        val tokJson = JSONObject.quote(channelSecretToken)
        val keysJson = JSONObject().apply {
            for (sc in ensureLoaded(ctx)) if (sc.enabled) put(sc.id.toString(), scriptKey(sc.id))
        }.toString()
        return """
        (function() {
          if (window.__yueGmRuntime) return;
          if (location.protocol !== 'http:' && location.protocol !== 'https:') return;

          // Primordials captured before any page script runs, so later page monkey-patching
          // (JSON, Object.prototype setters, Function.prototype.call...) cannot observe GM traffic.
          var __apply = Reflect.apply;
          var __jsonStringify = JSON.stringify;
          var __jsonParse = JSON.parse;
          var __objKeys = Object.keys;
          var __hasOwnFn = Object.prototype.hasOwnProperty;
          var __isArray = Array.isArray;
          var __freeze = Object.freeze;
          var __defProp = Object.defineProperty;
          var __strSlice = String.prototype.slice;
          var __U32 = Uint32Array;
          var __cryptoObj = window.crypto || null;
          var __grv = __cryptoObj ? __cryptoObj.getRandomValues : null;
          var __chan = window.__yueChannel || null;
          var __chanPost = __chan ? __chan.postMessage : null;
          var __tok = $tokJson;
          var __keys = $keysJson;
          var __regSids = Object.create(null);

          function __has(o, k) {
            return o !== null && o !== undefined && __apply(__hasOwnFn, o, [k]);
          }
          function __own(o, k) {
            return __has(o, k) ? o[k] : undefined;
          }
          function __rid(prefix) {
            var a = new __U32(2);
            try { if (__grv) __apply(__grv, __cryptoObj, [a]); } catch (_) {}
            if (!a[0] && !a[1]) { a[0] = (Math.random() * 4294967295) >>> 0; a[1] = (Math.random() * 4294967295) >>> 0; }
            return prefix + a[0] + '_' + a[1];
          }
          function __ser(v, d) {
            if (v === null) return 'null';
            var t = typeof v;
            if (t === 'string') return __jsonStringify(v);
            if (t === 'number') return (v === v && v !== Infinity && v !== -Infinity) ? __jsonStringify(v) : 'null';
            if (t === 'boolean') return v ? 'true' : 'false';
            if (t !== 'object' || d > 10) return undefined;
            var out, i, s;
            if (__isArray(v)) {
              out = '[';
              for (i = 0; i < v.length; i++) {
                s = __ser(v[i], d + 1);
                out += (i ? ',' : '') + (s === undefined ? 'null' : s);
              }
              return out + ']';
            }
            var ks = __objKeys(v), first = true;
            out = '{';
            for (i = 0; i < ks.length; i++) {
              s = __ser(v[ks[i]], d + 1);
              if (s === undefined) continue;
              out += (first ? '' : ',') + __jsonStringify(ks[i]) + ':' + s;
              first = false;
            }
            return out + '}';
          }
          var __xhrMap = Object.create(null);
          var __dlMap = Object.create(null);
          var __ttsMap = Object.create(null);
          var __ttsVoiceMap = Object.create(null);
          var __ttsControlMap = Object.create(null);
          var __ttsSessionSid = '';
          var __menuMap = Object.create(null);
          var __valListeners = Object.create(null);
          var __pendingNodes = [];
          var __mountScheduled = false;
          var __registered = [];
          var __ran = Object.create(null);

          function post(obj) {
            try {
              if (!__chanPost) return;
              var body = __ser(obj, 0);
              var head = '{"tok":' + __jsonStringify(__tok);
              var msg = body.length > 2 ? head + ',' + __apply(__strSlice, body, [1]) : head + '}';
              __apply(__chanPost, __chan, [msg]);
            } catch (_) {}
          }

          function flushPendingNodes() {
            var target = document.head || document.documentElement;
            if (!target) return;
            for (var i = 0; i < __pendingNodes.length; i++) {
              var item = __pendingNodes[i];
              try {
                var dest = item.parent || document.head || document.documentElement;
                if (dest && !item.el.parentNode) dest.appendChild(item.el);
              } catch (_) {}
            }
            __pendingNodes.length = 0;
          }

          function queueAttach(parent, el) {
            var target = parent || document.head || document.documentElement;
            if (target) {
              try { target.appendChild(el); } catch (_) {}
              return;
            }
            __pendingNodes.push({ parent: parent, el: el });
            if (__mountScheduled) return;
            __mountScheduled = true;
            try {
              var mo = new MutationObserver(function() {
                if (document.head || document.documentElement) {
                  mo.disconnect();
                  flushPendingNodes();
                }
              });
              mo.observe(document, { childList: true, subtree: true });
            } catch (_) {}
            document.addEventListener('DOMContentLoaded', flushPendingNodes, { once: true });
          }

          function globMatch(pat, txt) {
            if (pat === '*' || pat === '<all_urls>') return true;
            var esc = pat.replace(/[.+?^{}()|[\]\\]/g, function(ch) { return '\\' + ch; }).replace(/\*/g, '.*');
            try { return new RegExp('^' + esc + '$').test(txt); } catch (_) { return false; }
          }

          function tldMatch(base, host, allowSub) {
            var h = String(host || '').toLowerCase().split(':')[0];
            var b = String(base || '').toLowerCase();
            var suf = null;
            if (h.indexOf(b + '.') === 0) suf = h.slice(b.length + 1);
            else if (allowSub) {
              var idx = h.indexOf('.' + b + '.');
              if (idx >= 0) suf = h.slice(idx + b.length + 2);
            }
            if (!suf || suf.charAt(0) === '.' || suf.charAt(suf.length - 1) === '.') return false;
            var parts = suf.split('.');
            if (parts.length < 1 || parts.length > 2) return false;
            if (parts.length === 2 && (parts[0].length > 3 || parts[1].length > 3)) return false;
            for (var i = 0; i < parts.length; i++) {
              if (!/^[a-z0-9-]{1,12}$/.test(parts[i])) return false;
            }
            return true;
          }

          function matchChrome(pat, u) {
            pat = String(pat || '').trim();
            if (!pat) return false;
            if (pat === '<all_urls>' || pat === '*') return u.protocol === 'http:' || u.protocol === 'https:';
            var sp = pat.indexOf('://');
            if (sp <= 0) return false;
            var sch = pat.slice(0, sp).toLowerCase();
            var curSch = u.protocol.replace(':', '').toLowerCase();
            if (sch === '*' || sch === 'http*') {
              if (curSch !== 'http' && curSch !== 'https') return false;
            } else if (curSch !== sch) return false;
            var rest = pat.slice(sp + 3);
            var sl = rest.indexOf('/');
            var hostPat = sl >= 0 ? rest.slice(0, sl) : rest;
            var pathPat = sl >= 0 ? rest.slice(sl + 1) : '*';
            var targetHost = hostPat.indexOf(':') >= 0 ? u.host : u.hostname;
            var hOk = false;
            if (hostPat === '*') hOk = true;
            else if (hostPat.indexOf('*.') === 0) {
              var sub = hostPat.slice(2);
              if (sub.slice(-4) === '.tld') hOk = tldMatch(sub.slice(0, -4), targetHost, true);
              else hOk = targetHost.toLowerCase() === sub.toLowerCase() || targetHost.toLowerCase().endsWith('.' + sub.toLowerCase());
            } else if (hostPat.slice(-4) === '.tld') {
              hOk = tldMatch(hostPat.slice(0, -4), targetHost, false);
            } else {
              hOk = targetHost.toLowerCase() === hostPat.toLowerCase();
            }
            if (!hOk) return false;
            var fullPath = (u.pathname || '/').replace(/^\/+/, '') + (u.search || '');
            return globMatch(pathPat, fullPath);
          }

          function matchInc(rule, href, u) {
            rule = String(rule || '').trim();
            if (!rule) return false;
            if (rule.charAt(0) === '/') {
              var ci = rule.slice(-2) === '/i';
              var body = ci ? rule.slice(1, -2) : (rule.charAt(rule.length - 1) === '/' ? rule.slice(1, -1) : '');
              if (body) {
                try { return new RegExp(body, ci ? 'i' : '').test(href); } catch (_) { return false; }
              }
            }
            if (rule.toLowerCase().indexOf('.tld') >= 0) {
              if (matchChrome(rule.replace(/\*+$/, ''), u)) return true;
              var sp = rule.indexOf('://');
              if (sp > 0) {
                var after = rule.slice(sp + 3);
                var hp = after.split('/')[0];
                var tPos = hp.toLowerCase().indexOf('.tld');
                if (tPos > 0) {
                  var pfx = hp.slice(0, tPos);
                  var allowSub = pfx.indexOf('*.') === 0;
                  var base = (allowSub ? pfx.slice(2) : pfx).toLowerCase();
                  var hLow = (u.hostname || '').toLowerCase();
                  if (tldMatch(base, hLow, allowSub)) {
                    var bIdx = hLow.indexOf(base);
                    if (bIdx >= 0) {
                      var tldVal = hLow.slice(bIdx + base.length);
                      var rep = rule.toLowerCase().replace('.tld', tldVal);
                      if (globMatch(rep, u.href)) return true;
                    }
                  }
                }
              }
            }
            if (rule.indexOf('://') < 0 && rule !== '*' && rule !== '<all_urls>') return globMatch('*://' + rule, u.href);
            return globMatch(rule, u.href);
          }

          function matchUrl(href, matches, includes, excludes) {
            var u;
            try { u = new URL(href); } catch (_) { return false; }
            if (u.protocol !== 'http:' && u.protocol !== 'https:') return false;
            for (var i = 0; i < excludes.length; i++) {
              if (matchChrome(excludes[i], u) || matchInc(excludes[i], href, u)) return false;
            }
            for (var j = 0; j < matches.length; j++) {
              if (matchChrome(matches[j], u)) return true;
            }
            for (var k = 0; k < includes.length; k++) {
              if (matchInc(includes[k], href, u)) return true;
            }
            return false;
          }

          function scheduleByPhase(runAt, fn) {
            if (runAt === 'document-start') {
              fn();
              return;
            }
            if (runAt === 'document-body') {
              if (document.body) { fn(); return; }
              try {
                var mo = new MutationObserver(function() {
                  if (document.body) { mo.disconnect(); fn(); }
                });
                mo.observe(document, { childList: true, subtree: true });
                document.addEventListener('DOMContentLoaded', function() { mo.disconnect(); fn(); }, { once: true });
              } catch (_) {
                document.addEventListener('DOMContentLoaded', fn, { once: true });
              }
              return;
            }
            if (runAt === 'document-idle') {
              if (document.readyState === 'complete') { setTimeout(fn, 0); return; }
              window.addEventListener('load', function() { setTimeout(fn, 0); }, { once: true });
              return;
            }
            if (document.readyState !== 'loading') {
              fn();
            } else {
              document.addEventListener('DOMContentLoaded', fn, { once: true });
            }
          }

          function addStyleCompat(css) {
            try {
              var st = document.createElement('style');
              st.textContent = String(css || '');
              queueAttach(null, st);
              return st;
            } catch (_) { return null; }
          }

          function addElementCompat(a, b, c) {
            var parent = null, tag = '', attrs = {};
            if (typeof a === 'string') { tag = a; attrs = b || {}; }
            else { parent = a || null; tag = String(b || ''); attrs = c || {}; }
            try {
              var el = document.createElement(tag);
              for (var k in attrs) {
                if (!__has(attrs, k)) continue;
                if (k === 'textContent') el.textContent = attrs[k];
                else el.setAttribute(k, String(attrs[k]));
              }
              queueAttach(parent, el);
              return el;
            } catch (_) { return null; }
          }

          function b64ToBytes(b64) {
            var bin = atob(b64);
            var len = bin.length;
            var arr = new Uint8Array(len);
            for (var i = 0; i < len; i++) arr[i] = bin.charCodeAt(i);
            return arr;
          }

          function createScope(sid, scriptName, infoObj, initStore, resTexts, resUrls) {
            var store = Object.create(null);
            if (initStore) {
              var iks = __objKeys(initStore);
              for (var ii = 0; ii < iks.length; ii++) store[iks[ii]] = initStore[iks[ii]];
            }
            function getVal(k, def) {
              var key = String(k);
              try { return __has(store, key) ? __jsonParse(store[key]) : def; }
              catch (_) { return def; }
            }
            function notifyWatchers(k, oldVal, newVal) {
              for (var id in __valListeners) {
                var item = __valListeners[id];
                if (item && item.sid === sid && item.k === k) {
                  try { item.cb(k, oldVal, newVal, false); } catch (_) {}
                }
              }
            }
            function setVal(k, v) {
              try {
                var key = String(k);
                var oldVal = getVal(key, undefined);
                var enc = __jsonStringify(v === undefined ? null : v);
                store[key] = enc;
                post({ type: 'US_GM_SET', sid: sid, k: key, v: enc });
                notifyWatchers(key, oldVal, v);
              } catch (_) {}
            }
            function delVal(k) {
              try {
                var key = String(k);
                var oldVal = getVal(key, undefined);
                delete store[key];
                post({ type: 'US_GM_DEL', sid: sid, k: key });
                notifyWatchers(key, oldVal, undefined);
              } catch (_) {}
            }
            function listVals() { return __objKeys(store); }
            function addValListener(k, cb) {
              var lid = __rid('vl_');
              __valListeners[lid] = { sid: sid, k: String(k), cb: cb };
              return lid;
            }
            function remValListener(lid) { delete __valListeners[lid]; }
            function openInTab(u, opts) {
              try {
                var resolved = new URL(String(u), location.href).href;
                var active = opts === undefined ? true : (typeof opts === 'boolean' ? !opts : (opts && opts.active !== false));
                post({ type: 'US_GM_OPEN_TAB', sid: sid, url: resolved, active: !!active });
                return { close: function(){}, closed: false };
              } catch (_) { return null; }
            }
            function setClipboard(txt, infoOrCb, maybeCb) {
              var s = String(txt === undefined || txt === null ? '' : txt);
              post({ type: 'US_GM_CLIP', sid: sid, text: s });
              try { if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(s).catch(function(){}); } catch (_) {}
              var cb = typeof infoOrCb === 'function' ? infoOrCb : (typeof maybeCb === 'function' ? maybeCb : null);
              if (cb) { try { setTimeout(cb, 0); } catch (_) {} }
            }
            function dl(urlOrOpts, fname) {
              var u = typeof urlOrOpts === 'string' ? urlOrOpts : (urlOrOpts && urlOrOpts.url ? urlOrOpts.url : '');
              var n = typeof urlOrOpts === 'string' ? (fname || '') : (urlOrOpts && urlOrOpts.name ? urlOrOpts.name : '');
              if (!u) return;
              try {
                var resolved = (u.indexOf('data:') === 0 || u.indexOf('blob:') === 0) ? u : new URL(String(u), location.href).href;
                if (resolved.indexOf('blob:') === 0) {
                  fetch(resolved).then(function(r){ return r.blob(); }).then(function(bl){
                    var fr = new FileReader();
                    fr.onload = function() {
                      var dlId = __rid('dl_');
                      if (typeof urlOrOpts === 'object' && urlOrOpts) __dlMap[dlId] = urlOrOpts;
                      post({ type: 'US_GM_DL', sid: sid, url: String(fr.result || ''), name: String(n), dlId: dlId });
                    };
                    fr.readAsDataURL(bl);
                  }).catch(function(){});
                  return;
                }
                var dlId = __rid('dl_');
                if (typeof urlOrOpts === 'object' && urlOrOpts) __dlMap[dlId] = urlOrOpts;
                post({ type: 'US_GM_DL', sid: sid, url: String(resolved), name: String(n), dlId: dlId });
              } catch (_) {}
            }
            function dlAsync(urlOrOpts, fname) {
              return new Promise(function(resolve, reject) {
                var opts = typeof urlOrOpts === 'string' ? { url: urlOrOpts, name: fname || '' } : Object.assign({}, urlOrOpts || {});
                var oLoad = opts.onload, oErr = opts.onerror;
                opts.onload = function(r) { if (oLoad) try { oLoad(r); } catch (_) {} resolve(r); };
                opts.onerror = function(r) { if (oErr) try { oErr(r); } catch (_) {} reject(r); };
                dl(opts);
              });
            }
            function notify(textOrOpts, title, image, onClick) {
              var text = typeof textOrOpts === 'string' ? textOrOpts : (textOrOpts && textOrOpts.text ? textOrOpts.text : '');
              var ttl = typeof textOrOpts === 'string' ? (title || scriptName) : (textOrOpts && textOrOpts.title ? textOrOpts.title : scriptName);
              post({ type: 'US_GM_NOTIFY', sid: sid, title: String(ttl), text: String(text) });
              var doneCb = (typeof textOrOpts === 'object' && textOrOpts && typeof textOrOpts.ondone === 'function') ? textOrOpts.ondone : null;
              if (doneCb) try { setTimeout(doneCb, 0); } catch (_) {}
            }
            function log() {
              try { console.log.apply(console, ['[' + scriptName + ']'].concat([].slice.call(arguments))); } catch (_) {}
            }
            function regMenu(caption, cb) {
              var cid = __rid('cmd_' + sid + '_');
              __menuMap[cid] = cb;
              post({ type: 'US_MENU_REG', sid: sid, scriptName: scriptName, cmdId: cid, caption: String(caption || 'Action') });
              return cid;
            }
            function unregMenu(cid) {
              delete __menuMap[cid];
              post({ type: 'US_MENU_UNREG', sid: sid, cmdId: String(cid) });
            }
            function xhr(details) {
              // Only own properties are read, so Object.prototype getters cannot inject handlers or headers.
              var opts = details || {};
              var reqId = __rid('xhr_');
              var rType = String(__own(opts, 'responseType') || 'text').toLowerCase();
              var rawUrl = String(__own(opts, 'url') || '');
              var resolvedUrl = '';
              try { resolvedUrl = new URL(rawUrl, location.href).href; }
              catch (_) { resolvedUrl = rawUrl; }
              var data = __own(opts, 'data');
              __xhrMap[reqId] = {
                responseType: rType,
                onload: __own(opts, 'onload'),
                onerror: __own(opts, 'onerror'),
                ontimeout: __own(opts, 'ontimeout'),
                onreadystatechange: __own(opts, 'onreadystatechange')
              };
              post({
                type: 'US_GM_XHR',
                reqId: reqId,
                sid: sid,
                method: String(__own(opts, 'method') || 'GET'),
                url: resolvedUrl,
                headers: __own(opts, 'headers') || {},
                data: (data === undefined || data === null) ? null : String(data),
                timeout: Number(__own(opts, 'timeout') || 15000),
                binary: (rType === 'arraybuffer' || rType === 'blob'),
                anonymous: !!__own(opts, 'anonymous')
              });
              return { abort: function() { delete __xhrMap[reqId]; } };
            }
            function xhrAsync(details) {
              return new Promise(function(resolve, reject) {
                var o = {};
                for (var k in (details || {})) o[k] = details[k];
                var origLoad = o.onload, origErr = o.onerror, origTo = o.ontimeout;
                o.onload = function(r) { if (origLoad) try { origLoad(r); } catch (_) {} resolve(r); };
                o.onerror = function(r) { if (origErr) try { origErr(r); } catch (_) {} reject(r); };
                o.ontimeout = function(r) { if (origTo) try { origTo(r); } catch (_) {} reject(r); };
                xhr(o);
              });
            }
            function getResText(name) { return __has(resTexts, name) ? resTexts[name] : ''; }
            function getResUrl(name) { return __has(resUrls, name) ? resUrls[name] : ''; }
            var ttsApi = {
              speak: function(text, opts) {
                var o = opts || {};
                var uid = __rid('tts_' + sid + '_');
                __ttsMap[uid] = {
                  onStart: __own(o, 'onStart'),
                  onDone: __own(o, 'onDone'),
                  onError: __own(o, 'onError'),
                  onMissingVoice: __own(o, 'onMissingVoice')
                };
                post({
                  type: 'US_TTS_SPEAK',
                  sid: sid,
                  uid: uid,
                  text: String(text || ''),
                  rate: Number(__own(o, 'rate') || 1.0),
                  pitch: Number(__own(o, 'pitch') || 1.0),
                  lang: String(__own(o, 'lang') || 'vi-VN'),
                  voice: String(__own(o, 'voice') || '')
                });
                return uid;
              },
              getVoices: function(cb) {
                var rid = __rid('tv_' + sid + '_');
                __ttsVoiceMap[rid] = cb;
                post({ type: 'US_TTS_VOICES', sid: sid, reqId: rid });
              },
              stop: function() {
                __ttsMap = Object.create(null);
                post({ type: 'US_TTS_STOP', sid: sid });
              },
              openVoiceSettings: function() {
                post({ type: 'US_TTS_INSTALL_VOICE', sid: sid });
              },
              openEngineSettings: function() {
                post({ type: 'US_TTS_ENGINE_SETTINGS', sid: sid });
              },
              getEngineInfo: function(cb) {
                var rid = __rid('te_' + sid + '_');
                __ttsVoiceMap[rid] = cb;
                post({ type: 'US_TTS_ENGINES', sid: sid, reqId: rid });
              },
              // Publishes the reading session to the system media controls / status bar island.
              setSession: function(info) {
                var o = info || {};
                __ttsSessionSid = sid;
                post({
                  type: 'US_TTS_SESSION',
                  sid: sid,
                  title: String(__own(o, 'title') || ''),
                  index: Number(__own(o, 'index') || 0),
                  total: Number(__own(o, 'total') || 1),
                  playing: __own(o, 'playing') !== false
                });
              },
              endSession: function() {
                if (__ttsSessionSid === sid) __ttsSessionSid = '';
                post({ type: 'US_TTS_SESSION_END', sid: sid });
              },
              // cb(action, value): action is play | pause | toggle | next | prev | seek | stop.
              onControl: function(cb) {
                if (typeof cb === 'function') __ttsControlMap[sid] = cb;
                else delete __ttsControlMap[sid];
              }
            };

            var gm4 = {
              info: infoObj,
              getValue: function(k, d) { return Promise.resolve(getVal(k, d)); },
              setValue: function(k, v) { setVal(k, v); return Promise.resolve(); },
              deleteValue: function(k) { delVal(k); return Promise.resolve(); },
              listValues: function() { return Promise.resolve(listVals()); },
              addValueChangeListener: function(k, cb) { return Promise.resolve(addValListener(k, cb)); },
              removeValueChangeListener: function(id) { remValListener(id); return Promise.resolve(); },
              addStyle: function(c) { return Promise.resolve(addStyleCompat(c)); },
              addElement: function(a, b, c) { return Promise.resolve(addElementCompat(a, b, c)); },
              openInTab: function(u, o) { return Promise.resolve(openInTab(u, o)); },
              xmlHttpRequest: xhrAsync,
              setClipboard: function(t, i) { setClipboard(t, i); return Promise.resolve(); },
              download: dlAsync,
              notification: function(a, b, c, d) { notify(a, b, c, d); return Promise.resolve(); },
              log: function() { log.apply(null, arguments); return Promise.resolve(); },
              getResourceText: function(n) { return Promise.resolve(getResText(n)); },
              getResourceUrl: function(n) { return Promise.resolve(getResUrl(n)); },
              registerMenuCommand: function(c, fn) { return Promise.resolve(regMenu(c, fn)); },
              unregisterMenuCommand: function(id) { unregMenu(id); return Promise.resolve(); },
              tts: ttsApi
            };
            return {
              info: infoObj,
              GM: gm4,
              addStyle: addStyleCompat,
              addElement: addElementCompat,
              getValue: getVal,
              setValue: setVal,
              deleteValue: delVal,
              listValues: listVals,
              addValueChangeListener: addValListener,
              removeValueChangeListener: remValListener,
              openInTab: openInTab,
              xmlhttpRequest: xhr,
              registerMenuCommand: regMenu,
              unregisterMenuCommand: unregMenu,
              setClipboard: setClipboard,
              download: dl,
              notification: notify,
              log: log,
              getResourceText: getResText,
              getResourceURL: getResUrl,
              tts: ttsApi,
              __status: function(ok, err) {
                post({ type: 'US_STATUS', sid: sid, name: String(scriptName), ok: !!ok, err: String(err || ''), url: String(location.href || '') });
              }
            };
          }

          var __rtObj = {
            // Each script proves its identity with the per-script key baked into its own
            // document-start code; a page cannot register as (or pre-empt) an installed script.
            registerScript: function(spec, bodyFn) {
              if (!spec || typeof bodyFn !== 'function') return;
              var sid = __own(spec, 'sid');
              var sidKey = String(sid);
              if (!__has(__keys, sidKey) || __keys[sidKey] !== __own(spec, 'key')) return;
              if (__regSids[sidKey]) return;
              __regSids[sidKey] = true;
              var execFn = function() {
                if (__ran[sidKey]) return;
                __ran[sidKey] = true;
                var gm = createScope(sid, __own(spec, 'name'), __own(spec, 'info'), __own(spec, 'store'), __own(spec, 'resT') || {}, __own(spec, 'resU') || {});
                bodyFn(gm);
              };
              var entry = { sid: sidKey, runAt: __own(spec, 'runAt'), m: __own(spec, 'm') || [], i: __own(spec, 'i') || [], e: __own(spec, 'e') || [], fn: execFn };
              __registered[__registered.length] = entry;
              if (matchUrl(String(location.href || ''), entry.m, entry.i, entry.e)) {
                scheduleByPhase(entry.runAt, execFn);
              }
            },
            onSpaUrlChange: function(newUrl) {
              var href = String(newUrl || location.href || '');
              try { window.dispatchEvent(new CustomEvent('urlchange', { detail: { url: href } })); } catch (_) {}
              try { if (typeof window.onurlchange === 'function') window.onurlchange({ url: href }); } catch (_) {}
              for (var i = 0; i < __registered.length; i++) {
                var r = __registered[i];
                if (!__ran[r.sid] && matchUrl(href, r.m, r.i, r.e)) {
                  scheduleByPhase(r.runAt, r.fn);
                }
              }
            },
            invokeMenu: function(cmdId) {
              var fn = __menuMap[cmdId];
              if (typeof fn === 'function') {
                try { fn(); return 'called'; } catch (e) { return 'err:' + (e && e.message ? e.message : e); }
              }
              return 'not_found:' + Object.keys(__menuMap).length;
            },
            onDl: function(dlId, ok, err) {
              var opts = __dlMap[dlId];
              if (!opts) return;
              delete __dlMap[dlId];
              if (ok && typeof opts.onload === 'function') { try { opts.onload({ ok: true }); } catch (_) {} }
              else if (!ok && typeof opts.onerror === 'function') { try { opts.onerror({ error: err || 'Download failed' }); } catch (_) {} }
            },
            onTtsVoices: function(reqId, list) {
              var cb = __ttsVoiceMap[reqId];
              delete __ttsVoiceMap[reqId];
              if (typeof cb === 'function') { try { cb(Array.isArray(list) ? list : []); } catch (_) {} }
            },
            onTtsEngines: function(reqId, info) {
              var cb = __ttsVoiceMap[reqId];
              delete __ttsVoiceMap[reqId];
              if (typeof cb === 'function') { try { cb(info && typeof info === 'object' ? info : {}); } catch (_) {} }
            },
            onTtsControl: function(action, value) {
              var cb = __ttsSessionSid ? __ttsControlMap[__ttsSessionSid] : null;
              if (typeof cb === 'function') { try { cb(String(action), Number(value) || 0); } catch (_) {} }
            },
            onTtsEvent: function(uid, state, err) {
              var opts = __ttsMap[uid];
              if (!opts) return;
              if (state === 'start' && typeof opts.onStart === 'function') { try { opts.onStart(); } catch (_) {} }
              else if (state === 'done') {
                delete __ttsMap[uid];
                if (typeof opts.onDone === 'function') { try { opts.onDone(); } catch (_) {} }
              } else if (state === 'missing_voice') {
                if (typeof opts.onMissingVoice === 'function') { try { opts.onMissingVoice(err); } catch (_) {} }
              } else if (state === 'error') {
                delete __ttsMap[uid];
                if (typeof opts.onError === 'function') { try { opts.onError(err); } catch (_) {} }
              }
            },
            onXhr: function(reqId, payload) {
              var h = __xhrMap[reqId];
              if (!h) return;
              delete __xhrMap[reqId];
              var respObj = {
                status: payload.status || 0,
                statusText: payload.statusText || '',
                finalUrl: payload.finalUrl || '',
                responseHeaders: payload.responseHeaders || '',
                responseText: payload.responseText || '',
                response: payload.responseText || '',
                readyState: 4
              };
              if (h.responseType === 'json' && respObj.responseText) {
                try { respObj.response = __jsonParse(respObj.responseText); } catch (_) { respObj.response = null; }
              } else if ((h.responseType === 'arraybuffer' || h.responseType === 'blob') && payload.responseB64) {
                try {
                  var bytes = b64ToBytes(payload.responseB64);
                  respObj.response = h.responseType === 'blob' ? new Blob([bytes]) : bytes.buffer;
                } catch (_) { respObj.response = null; }
              }
              try { if (typeof h.onreadystatechange === 'function') h.onreadystatechange(respObj); } catch (_) {}
              if (payload.phase === 'timeout') {
                if (typeof h.ontimeout === 'function') h.ontimeout(respObj);
                else if (typeof h.onerror === 'function') h.onerror(respObj);
              } else if (payload.phase === 'error') {
                if (typeof h.onerror === 'function') h.onerror(respObj);
              } else {
                if (typeof h.onload === 'function') h.onload(respObj);
              }
            }
          };
          try {
            __defProp(window, '__yueGmRuntime', { value: __freeze(__rtObj), writable: false, configurable: false, enumerable: false });
          } catch (_) {}
        })();
        """.trimIndent()
    }
}
