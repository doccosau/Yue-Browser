package vn.tp.yue.media

import android.content.Context
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject
import vn.tp.yue.core.TabManager
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.downloads.DownloadCoordinator
import vn.tp.yue.nativecore.YueNative

/**
 * Coordinates Brave-grade Background Playback + Via Media Sniffer over androidx.webkit
 * `addDocumentStartJavaScript` + `addWebMessageListener` (modern origin-verified WebMessage channel).
 */
class BackgroundMediaController(
    private val context: Context,
    private val snifferRegistry: MediaSnifferRegistry,
    private val callbacks: Callbacks,
    private val isIncognito: Boolean = false
) {
    interface Callbacks {
        fun onMediaStateUpdated(tab: TabManager.BrowserTab, playing: Boolean, isVideo: Boolean, videoW: Int, videoH: Int)
        fun onSniffedMediaAdded(tab: TabManager.BrowserTab)
        fun onElementBlockedSelector(host: String, selector: String)
        fun onTranslateMessage(tab: TabManager.BrowserTab, type: String, payload: JSONObject)
        fun onCredentialSubmitted(tab: TabManager.BrowserTab, host: String, username: String, password: String)
        fun onAutofillFocus(tab: TabManager.BrowserTab, host: String, hasPwd: Boolean)
    }

    data class TopPageMediaMeta(
        val title: String,
        val artist: String,
        val artworkUrl: String
    )

    data class ActiveMediaMeta(
        val tabId: Int,
        val title: String,
        val artist: String,
        val siteHost: String,
        val artworkUrl: String,
        val playing: Boolean,
        val durationMs: Long,
        val positionMs: Long,
        val videoW: Int,
        val videoH: Int
    )

    private val topMetaMap = ConcurrentHashMap<Int, TopPageMediaMeta>()

    @Volatile
    var latestMedia: ActiveMediaMeta? = null
        private set

    fun clearTabMeta(tabId: Int) {
        topMetaMap.remove(tabId)
    }

    private val docStartJs: String by lazy {
        context.assets.open("js/bg_play_bridge.js").bufferedReader().use { it.readText() }
    }

    fun attachToWebView(wv: WebView, tab: TabManager.BrowserTab) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(
                wv,
                "__yueChannel",
                setOf("*")
            ) { _, message, sourceOrigin, isMainFrame, _ ->
                val payload = message.data ?: return@addWebMessageListener
                handleMessage(tab, sourceOrigin.toString(), payload, isMainFrame)
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(wv, docStartJs, setOf("*"))
        }
    }

    fun injectFallbackIfNeeded(wv: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            wv.evaluateJavascript(docStartJs, null)
        }
        val bgOn = YuePrefsClient.getBool(context, YuePrefsClient.KEY_BG_PLAY, true)
        sendControl(wv, "SET_BG", if (bgOn) "true" else "false")
    }

    fun sendControl(wv: WebView?, cmd: String, jsArgExpr: String = "null") {
        wv ?: return
        wv.post {
            wv.evaluateJavascript(
                "if(window.__yueControl){window.__yueControl('$cmd',$jsArgExpr);}",
                null
            )
        }
    }

    fun onAppEnteringBackground(activeTab: TabManager.BrowserTab?) {
        val bgOn = YuePrefsClient.getBool(context, YuePrefsClient.KEY_BG_PLAY, true)
        if (!bgOn) return
        val tab = activeTab ?: return
        val meta = latestMedia
        if (vn.tp.yue.userscripts.YueReadingSession.isActiveFor(tab.id)) {
            // Keep the page alive for the read-aloud script; its session already owns the notification.
            sendControl(tab.webView, "ENTER_BG_WINDOW")
            return
        }
        if (tab.isMediaProtected() || (meta != null && meta.tabId == tab.id && meta.playing)) {
            sendControl(tab.webView, "ENTER_BG_WINDOW")
            MediaPlaybackService.updateOrStart(
                context,
                title = meta?.title?.ifBlank { tab.title } ?: tab.title,
                artist = meta?.artist ?: YueNative.nativeExtractHost(tab.url),
                siteHost = meta?.siteHost ?: YueNative.nativeExtractHost(tab.url),
                artworkUrl = if (isIncognito) "" else meta?.artworkUrl ?: "",
                playing = true,
                durationMs = meta?.durationMs ?: 0L,
                positionMs = meta?.positionMs ?: 0L,
                isIncognito = isIncognito
            )
        }
    }

    private fun isNhacQuanHost(host: String): Boolean =
        host == "nhacquan.io.vn" || host.endsWith(".nhacquan.io.vn")

    private fun looksLikeYoutubeString(value: String): Boolean {
        val v = value.trim().lowercase()
        return v == "youtube" || v == "youtu.be" || v == "youtube.com" || v.endsWith(".youtube.com")
    }

    private fun handleMessage(tab: TabManager.BrowserTab, origin: String, rawJson: String, isMainFrame: Boolean) {
        val obj = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            return
        }
        when (obj.optString("type")) {
            "TOP_MEDIA_META" -> {
                if (!isMainFrame) return
                val t = obj.optString("title", "").trim()
                val a = obj.optString("artist", "").trim()
                val art = obj.optString("artwork", "").trim()
                val prev = topMetaMap[tab.id]
                val updated = TopPageMediaMeta(
                    title = t.ifBlank { prev?.title ?: "" },
                    artist = a.ifBlank { prev?.artist ?: "" },
                    artworkUrl = art.ifBlank { prev?.artworkUrl ?: "" }
                )
                topMetaMap[tab.id] = updated
                val cur = latestMedia
                if (cur != null && cur.tabId == tab.id && MediaPlaybackService.isSessionActiveInProcess() &&
                    YuePrefsClient.getBool(context, YuePrefsClient.KEY_BG_PLAY, true)
                ) {
                    val pageHost = YueNative.nativeExtractHost(tab.url).lowercase()
                    val nhacQuan = isNhacQuanHost(pageHost)
                    val title = if (nhacQuan) updated.title.ifBlank { cur.title } else cur.title
                    val cleanArtist = if (nhacQuan && looksLikeYoutubeString(updated.artist)) "" else updated.artist
                    val artist = if (nhacQuan) {
                        if (cleanArtist.isNotBlank() && !cleanArtist.equals(pageHost, true)) "$cleanArtist \u2022 $pageHost" else pageHost
                    } else {
                        cleanArtist.ifBlank { cur.artist }
                    }
                    val artwork = if (isIncognito) "" else updated.artworkUrl.ifBlank { cur.artworkUrl }
                    latestMedia = cur.copy(title = title, artist = artist, siteHost = pageHost, artworkUrl = artwork)
                    MediaPlaybackService.updateOrStart(context, title, artist, pageHost, artwork, cur.playing, cur.durationMs, cur.positionMs, isIncognito = isIncognito)
                }
            }
            "MEDIA_STATE" -> {
                val playing = obj.optBoolean("playing", false)
                val isVideo = obj.optBoolean("isVideo", false)
                val rawTitle = obj.optString("title", "").trim()
                val rawArtist = obj.optString("artist", "").trim()
                val rawArtwork = obj.optString("artwork", "").trim()
                val dur = obj.optLong("durationMs", 0L)
                val pos = obj.optLong("positionMs", 0L)
                val vw = obj.optInt("videoW", 16)
                val vh = obj.optInt("videoH", 9)

                val pageHost = YueNative.nativeExtractHost(tab.url).lowercase()
                val nhacQuan = isNhacQuanHost(pageHost)
                val topMeta = if (isMainFrame) {
                    val merged = TopPageMediaMeta(
                        title = rawTitle.ifBlank { topMetaMap[tab.id]?.title ?: "" },
                        artist = if (nhacQuan && looksLikeYoutubeString(rawArtist)) "" else rawArtist.ifBlank { topMetaMap[tab.id]?.artist ?: "" },
                        artworkUrl = rawArtwork.ifBlank { topMetaMap[tab.id]?.artworkUrl ?: "" }
                    )
                    topMetaMap[tab.id] = merged
                    merged
                } else {
                    topMetaMap[tab.id]
                }

                val title = when {
                    nhacQuan -> topMeta?.title?.takeIf { it.isNotBlank() }
                        ?: tab.title.takeIf { it.isNotBlank() && !looksLikeYoutubeString(it) }
                        ?: rawTitle.takeIf { it.isNotBlank() && !looksLikeYoutubeString(it) }
                        ?: pageHost
                    isMainFrame && rawTitle.isNotEmpty() -> rawTitle
                    else -> tab.title.ifBlank { rawTitle }
                }

                val cleanArtist = if (nhacQuan) {
                    val candidate = topMeta?.artist?.takeIf { it.isNotBlank() } ?: if (isMainFrame) rawArtist else ""
                    if (looksLikeYoutubeString(candidate)) "" else candidate
                } else {
                    if (!isMainFrame && !pageHost.endsWith("youtube.com") && looksLikeYoutubeString(rawArtist)) "" else rawArtist
                }

                val artist = if (nhacQuan) {
                    if (cleanArtist.isNotEmpty() && !cleanArtist.equals(pageHost, true) && !cleanArtist.contains(pageHost, true)) {
                        "$cleanArtist \u2022 $pageHost"
                    } else {
                        pageHost
                    }
                } else {
                    cleanArtist.ifBlank { pageHost }
                }

                val artworkUrl = if (isIncognito) {
                    ""
                } else if (nhacQuan) {
                    topMeta?.artworkUrl?.takeIf { it.isNotBlank() } ?: rawArtwork
                } else {
                    rawArtwork.ifBlank { topMeta?.artworkUrl ?: "" }
                }

                tab.isMediaPlaying = playing
                val realVideo = isVideo && vw >= 120 && vh >= 80
                tab.isVideoPlaying = playing && realVideo
                if (playing) {
                    tab.lastMediaPlayingMs = System.currentTimeMillis()
                    if (realVideo) {
                        tab.lastVideoPlayingMs = System.currentTimeMillis()
                    }
                }
                val prevLatest = latestMedia
                val isCurrentPlayingOwner = prevLatest == null || !prevLatest.playing || prevLatest.tabId == tab.id || playing
                if (isCurrentPlayingOwner) {
                    latestMedia = ActiveMediaMeta(tab.id, title, artist, pageHost, artworkUrl, playing, dur, pos, vw, vh)
                }
                callbacks.onMediaStateUpdated(tab, playing, realVideo, vw, vh)

                val bgOn = YuePrefsClient.getBool(context, YuePrefsClient.KEY_BG_PLAY, true)
                val forceSeek = obj.optBoolean("seeked", false)
                if (vn.tp.yue.userscripts.YueReadingSession.isActiveFor(tab.id)) {
                    // Read-aloud audio (e.g. Azure voice) plays through a page <audio>; the reading
                    // session already owns the media notification, so do not overwrite it.
                } else if (bgOn && playing) {
                    MediaPlaybackService.updateOrStart(context, title, artist, pageHost, artworkUrl, true, dur, pos, isIncognito = isIncognito, forcePositionPush = forceSeek)
                } else if (!playing && latestMedia?.tabId == tab.id && MediaPlaybackService.isSessionActiveInProcess()) {
                    MediaPlaybackService.updateOrStart(context, title, artist, pageHost, artworkUrl, false, dur, pos, isIncognito = isIncognito, forcePositionPush = forceSeek)
                }
            }
            "SNIFF_MEDIA" -> {
                val url = obj.optString("url", "")
                val hint = obj.optString("hintType", "")
                val hls = obj.optBoolean("confirmedHls", false)
                if (url.isNotEmpty()) {
                    val added = snifferRegistry.record(
                        tabId = tab.id,
                        pageUrl = tab.url,
                        url = url,
                        secFetchDest = hint,
                        confirmedHls = hls
                    )
                    if (added) callbacks.onSniffedMediaAdded(tab)
                }
            }
            "ELEMENT_PICKED" -> {
                if (!isMainFrame) return
                val host = obj.optString("host", "")
                val sel = obj.optString("selector", "")
                if (host.isNotEmpty() && sel.isNotEmpty()) {
                    callbacks.onElementBlockedSelector(host, sel)
                }
            }
            "TRANSLATE_BATCH", "TRANSLATE_PROGRESS", "TRANSLATE_DONE" -> {
                if (!isMainFrame) return
                callbacks.onTranslateMessage(tab, obj.optString("type"), obj)
            }
            "CREDENTIAL_SUBMIT" -> {
                if (!isMainFrame) return
                val originUri = try { android.net.Uri.parse(origin) } catch (_: Exception) { null } ?: return
                if (!originUri.scheme.equals("https", ignoreCase = true)) return
                val verifiedHost = originUri.host?.lowercase() ?: return
                val user = obj.optString("username", "")
                val pwd = obj.optString("password", "")
                if (verifiedHost.isNotEmpty() && user.isNotEmpty() && pwd.isNotEmpty()) {
                    callbacks.onCredentialSubmitted(tab, verifiedHost, user, pwd)
                }
            }
            "AUTOFILL_FOCUS" -> {
                if (!isMainFrame) return
                val originUri = try { android.net.Uri.parse(origin) } catch (_: Exception) { null } ?: return
                if (!originUri.scheme.equals("https", ignoreCase = true)) return
                val verifiedHost = originUri.host?.lowercase() ?: return
                val hasPwd = obj.optBoolean("hasPwd", false)
                if (verifiedHost.isNotEmpty()) {
                    callbacks.onAutofillFocus(tab, verifiedHost, hasPwd)
                }
            }
            "BLOB_CHUNK" -> {
                val transferId = obj.optString("transferId", "")
                if (transferId.isNotEmpty()) {
                    DownloadCoordinator.handleBlobChunk(
                        ctx = context,
                        transferId = transferId,
                        filename = obj.optString("filename", "download"),
                        mimeType = obj.optString("mimeType", ""),
                        pageUrl = tab.url,
                        base64Chunk = obj.optString("chunk", ""),
                        isDone = obj.optBoolean("done", false),
                        isError = obj.optBoolean("error", false),
                        incognito = isIncognito
                    )
                }
            }
            else -> {
                if (vn.tp.yue.userscripts.YueUserscriptEngine.handleChannelMessage(
                        context, tab, tab.webView, obj.optString("type"), obj, isIncognito, isMainFrame,
                        sourceOrigin = origin
                    )
                ) {
                    return
                }
            }
        }
    }
}
