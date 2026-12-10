package vn.tp.yue.media

import android.content.Context
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import vn.tp.yue.core.TabManager
import vn.tp.yue.data.YuePrefsClient

/**
 * Coordinates Brave-grade Background Playback + Via Media Sniffer over androidx.webkit
 * `addDocumentStartJavaScript` + `addWebMessageListener` (modern origin-verified WebMessage channel).
 */
class BackgroundMediaController(
    private val context: Context,
    private val snifferRegistry: MediaSnifferRegistry,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onMediaStateUpdated(tab: TabManager.BrowserTab, playing: Boolean, isVideo: Boolean, videoW: Int, videoH: Int)
        fun onSniffedMediaAdded(tab: TabManager.BrowserTab)
        fun onElementBlockedSelector(host: String, selector: String)
        fun onTranslateMessage(tab: TabManager.BrowserTab, type: String, payload: JSONObject)
    }

    data class ActiveMediaMeta(
        val tabId: Int,
        val title: String,
        val artist: String,
        val playing: Boolean,
        val durationMs: Long,
        val positionMs: Long,
        val videoW: Int,
        val videoH: Int
    )

    @Volatile
    var latestMedia: ActiveMediaMeta? = null
        private set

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
        if (tab.isMediaProtected() || (meta != null && meta.tabId == tab.id && meta.playing)) {
            sendControl(tab.webView, "ENTER_BG_WINDOW")
            MediaPlaybackService.updateOrStart(
                context,
                title = meta?.title?.ifBlank { tab.title } ?: tab.title,
                artist = meta?.artist ?: "",
                playing = true,
                durationMs = meta?.durationMs ?: 0L,
                positionMs = meta?.positionMs ?: 0L
            )
        }
    }

    private fun handleMessage(tab: TabManager.BrowserTab, origin: String, rawJson: String, isMainFrame: Boolean) {
        val obj = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            return
        }
        when (obj.optString("type")) {
            "MEDIA_STATE" -> {
                val playing = obj.optBoolean("playing", false)
                val isVideo = obj.optBoolean("isVideo", false)
                val rawTitle = obj.optString("title", "").trim()
                val title = if (isMainFrame && rawTitle.isNotEmpty()) rawTitle else tab.title.ifBlank { rawTitle }
                val artist = obj.optString("artist", "")
                val dur = obj.optLong("durationMs", 0L)
                val pos = obj.optLong("positionMs", 0L)
                val vw = obj.optInt("videoW", 16)
                val vh = obj.optInt("videoH", 9)

                tab.isMediaPlaying = playing
                val realVideo = isVideo && vw >= 120 && vh >= 80
                tab.isVideoPlaying = playing && realVideo
                if (playing) {
                    tab.lastMediaPlayingMs = System.currentTimeMillis()
                    if (realVideo) {
                        tab.lastVideoPlayingMs = System.currentTimeMillis()
                    }
                }
                latestMedia = ActiveMediaMeta(tab.id, title, artist, playing, dur, pos, vw, vh)
                callbacks.onMediaStateUpdated(tab, playing, realVideo, vw, vh)

                val bgOn = YuePrefsClient.getBool(context, YuePrefsClient.KEY_BG_PLAY, true)
                if (bgOn && playing) {
                    MediaPlaybackService.updateOrStart(context, title, artist, true, dur, pos)
                } else if (!playing && latestMedia?.tabId == tab.id && MediaPlaybackService.isRunning) {
                    MediaPlaybackService.updateOrStart(context, title, artist, false, dur, pos)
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
        }
    }
}
