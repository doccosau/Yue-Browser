package vn.tp.yue.userscripts

import android.content.Context
import android.webkit.WebView
import org.json.JSONObject
import vn.tp.yue.R
import vn.tp.yue.media.MediaPlaybackService
import java.lang.ref.WeakReference

/**
 * A read-aloud session (Yue Voice and any userscript granted `GM_tts`) published as a regular
 * MediaSession. Every vendor island already renders MediaSession on any Android version:
 * Honor Magic Capsule, Xiaomi HyperIsland, Samsung Now Bar, OPPO / OnePlus Fluid Cloud,
 * vivo Origin Island, the Pixel media chip, the lock screen and Bluetooth / car controls.
 *
 * Controls pressed on the island (play, pause, next, previous, seek, stop) are routed back to the
 * script through `GM_tts.onControl`, so the script stays the single source of truth for its state.
 *
 * Progress is exposed as one "second" per chunk, which gives the island a real progress bar and lets
 * the user drag it to jump to a paragraph.
 */
object YueReadingSession {

    @Volatile
    var tabId: Int = -1
        private set

    private var webViewRef: WeakReference<WebView>? = null
    private var lastTitle: String = ""
    private var lastHost: String = ""
    private var lastCmdKey: String = ""
    private var lastCmdAt: Long = 0L

    fun isActive(): Boolean = tabId > 0 && webViewRef?.get() != null

    fun isActiveFor(id: Int): Boolean = id > 0 && id == tabId && isActive()

    fun update(
        ctx: Context,
        tabId: Int,
        wv: WebView,
        title: String,
        host: String,
        index: Int,
        total: Int,
        playing: Boolean
    ) {
        this.tabId = tabId
        webViewRef = WeakReference(wv)
        lastTitle = title.ifBlank { host }
        lastHost = host
        val safeTotal = total.coerceAtLeast(1)
        val safeIndex = index.coerceIn(0, safeTotal - 1)
        val subtitle = ctx.getString(R.string.reading_session_progress, safeIndex + 1, safeTotal)
        MediaPlaybackService.updateOrStart(
            ctx,
            lastTitle,
            subtitle,
            host,
            "",
            playing,
            safeTotal * 1000L,
            safeIndex * 1000L,
            isIncognito = false,
            forcePositionPush = true
        )
    }

    fun end(ctx: Context, id: Int) {
        if (id != tabId) return
        tabId = -1
        webViewRef = null
        MediaPlaybackService.stopCleanly(ctx)
    }

    /** The tab closed or navigated away: the script that owned the session is gone. */
    fun onTabGone(ctx: Context, id: Int) {
        if (id == tabId) end(ctx, id)
    }

    /**
     * Routes a media control to the reading script. Returns false when no reading session is active,
     * so the caller falls back to page media handling.
     */
    fun handleCommand(cmd: String, arg: Int): Boolean {
        val wv = webViewRef?.get() ?: return false
        if (tabId <= 0) return false
        // Media controls reach the browser twice (direct listener + broadcast); a doubled
        // "toggle" would cancel itself, so drop an identical command inside a short window.
        val now = android.os.SystemClock.uptimeMillis()
        val key = "$cmd:$arg"
        if (key == lastCmdKey && now - lastCmdAt < 400L) return true
        lastCmdKey = key
        lastCmdAt = now
        val (action, value) = when (cmd) {
            "TOGGLE" -> "toggle" to 0
            "PLAY" -> "play" to 0
            "PAUSE" -> "pause" to 0
            "NEXT" -> "next" to 0
            "PREV" -> "prev" to 0
            "SEEK_BY" -> (if (arg >= 0) "next" else "prev") to 0
            "SEEK_TO" -> "seek" to arg.coerceAtLeast(0)
            "STOP_SESSION", "STOP" -> "stop" to 0
            else -> return false
        }
        if (action == "stop") {
            tabId = -1
            webViewRef = null
            MediaPlaybackService.markLocalStopped()
        }
        val js = "if(window.__yueGmRuntime&&window.__yueGmRuntime.onTtsControl)" +
            "window.__yueGmRuntime.onTtsControl(${JSONObject.quote(action)},$value);"
        wv.post { wv.evaluateJavascript(js, null) }
        return true
    }
}
