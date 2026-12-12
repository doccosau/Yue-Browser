package vn.tp.yue.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ViewGroup
import android.webkit.WebView
import java.util.concurrent.atomic.AtomicInteger

/**
 * Multi-tab state manager with:
 * - Lazy WebView instantiation
 * - LRU background tab hibernation (MAX_LIVE_WEBVIEWS = 4, looping cleanly)
 * - Safe process-global `pauseTimers()` / `resumeTimers()` state tracking (never permanently frozen!)
 * - Safe RGB_565 thumbnail lifecycle (never recycles bitmaps while attached to TabSwitcher ImageViews)
 */
class TabManager(
    private val incognito: Boolean
) {
    data class BrowserTab(
        val id: Int,
        var url: String = "yue://newtab",
        var title: String = "",
        var webView: WebView? = null,
        var desktopMode: Boolean = false,
        var manualDesktopOverride: Boolean? = null,
        var progress: Int = 100,
        var isLoading: Boolean = false,
        var sslBypassedHost: String = "",
        var isMediaPlaying: Boolean = false,
        var lastMediaPlayingMs: Long = 0L,
        var isVideoPlaying: Boolean = false,
        var lastVideoPlayingMs: Long = 0L,
        var lastUsedSeq: Long = 0L,
        var thumbnail: Bitmap? = null,
        var themeColor: Int? = null,
        var savedStateBundle: android.os.Bundle? = null,
        var translateActive: Boolean = false,
        var translateShowOriginal: Boolean = false,
        var translateFailed: Boolean = false,
        var findActive: Boolean = false,
        var findQuery: String = "",
        var loadErrorDesc: String? = null,
        var pendingFoldBackParentId: Int = -1
    ) {
        val isNtp: Boolean get() = url.equals("yue://newtab", ignoreCase = true) || url.isBlank()
        // A Yue Voice read-aloud session counts as media: the page must keep running in the background
        // so it can queue the next paragraph while the screen is locked.
        fun isMediaProtected(): Boolean = isMediaPlaying || (System.currentTimeMillis() - lastMediaPlayingMs) < 5_000L ||
            vn.tp.yue.userscripts.YueReadingSession.isActiveFor(id)
        fun isVideoProtected(): Boolean = isVideoPlaying || (System.currentTimeMillis() - lastVideoPlayingMs) < 5_000L
    }

    private val idGen = AtomicInteger(1)
    private var seqCounter = 0L
    val tabs: MutableList<BrowserTab> = mutableListOf()
    var activeIndex: Int = 0
        private set

    @Volatile
    private var timersFrozen = false

    fun activeTab(): BrowserTab? = tabs.getOrNull(activeIndex)

    fun findTabById(id: Int): BrowserTab? = tabs.firstOrNull { it.id == id }

    fun createTab(url: String = "yue://newtab", title: String = "", makeActive: Boolean = true): BrowserTab {
        val tab = BrowserTab(
            id = idGen.getAndIncrement(),
            url = url,
            title = title,
            lastUsedSeq = ++seqCounter
        )
        tabs.add(tab)
        if (makeActive) {
            activeIndex = tabs.lastIndex
        }
        return tab
    }

    fun selectTab(index: Int): BrowserTab? {
        if (index !in tabs.indices) return null
        val prev = activeTab()
        if (prev != null && prev.id != tabs[index].id) {
            if (!prev.isMediaPlaying) {
                prev.webView?.onPause()
            }
        }
        activeIndex = index
        val next = tabs[index]
        next.lastUsedSeq = ++seqCounter
        next.webView?.onResume()
        ensureTimersResumed()
        return next
    }

    /**
     * Fixes Velo1's index-shift bug: properly decrements activeIndex when closing a tab before it.
     */
    fun closeTabAt(index: Int, onWebViewDestroy: (BrowserTab) -> Unit): BrowserTab? {
        if (index !in tabs.indices) return null
        val removed = tabs.removeAt(index)
        destroyTabWebView(removed, onWebViewDestroy)
        removed.thumbnail = null

        if (tabs.isEmpty()) {
            activeIndex = 0
            return null
        }
        activeIndex = when {
            index < activeIndex -> (activeIndex - 1).coerceAtLeast(0)
            activeIndex >= tabs.size -> tabs.lastIndex
            else -> activeIndex
        }
        val active = tabs[activeIndex]
        active.lastUsedSeq = ++seqCounter
        active.webView?.onResume()
        ensureTimersResumed()
        return active
    }

    fun closeAllTabs(onWebViewDestroy: (BrowserTab) -> Unit) {
        for (t in tabs) {
            destroyTabWebView(t, onWebViewDestroy)
            t.thumbnail = null
        }
        tabs.clear()
        activeIndex = 0
    }

    fun destroyTabWebView(tab: BrowserTab, onWebViewDestroy: (BrowserTab) -> Unit) =
        destroyTabWebView(tab, false, onWebViewDestroy)

    fun destroyTabWebView(
        tab: BrowserTab,
        saveState: Boolean,
        onWebViewDestroy: (BrowserTab) -> Unit
    ) {
        val wv = tab.webView ?: return
        if (saveState && !tab.isNtp) {
            try {
                val bundle = android.os.Bundle()
                wv.saveState(bundle)
                if (!bundle.isEmpty) {
                    tab.savedStateBundle = bundle
                }
            } catch (_: Exception) {
            }
        } else {
            tab.savedStateBundle = null
        }
        onWebViewDestroy(tab)
        tab.webView = null
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.stopLoading()
        wv.onPause()
        wv.destroy()
    }

    /**
     * Loops until live WebView count <= MAX_LIVE_WEBVIEWS (skipping active, loading, or media-playing tabs).
     */
    fun hibernateExcessBackgroundTabs(onWebViewDestroy: (BrowserTab) -> Unit) {
        while (true) {
            val liveTabs = tabs.filter { it.webView != null }
            if (liveTabs.size <= MAX_LIVE_WEBVIEWS) return
            val victim = liveTabs
                .filterIndexed { _, t ->
                    t.id != activeTab()?.id && !t.isLoading && !t.isMediaPlaying
                }
                .minByOrNull { it.lastUsedSeq }
                ?: return
            destroyTabWebView(victim, true, onWebViewDestroy)
        }
    }

    fun captureThumbnail(tab: BrowserTab) {
        val wv = tab.webView ?: return
        if (wv.width < 64 || wv.height < 64) return
        try {
            val thumbW = 240
            val thumbH = 300
            val bmp = Bitmap.createBitmap(thumbW, thumbH, Bitmap.Config.RGB_565)
            val canvas = Canvas(bmp)
            val scale = thumbW.toFloat() / wv.width.toFloat()
            canvas.scale(scale, scale)
            wv.draw(canvas)
            // Let GC release old bitmap safely — never call .recycle() while ImageViews may hold a ref!
            tab.thumbnail = bmp
        } catch (_: RuntimeException) {
            // Skip snapshot if surface not ready
        }
    }

    fun hasAnyMediaPlaying(): Boolean = tabs.any { it.isMediaProtected() }

    fun pauseAllNonMediaWebViews(freezeTimersIfIdle: Boolean) {
        var anyLive: WebView? = null
        for (t in tabs) {
            val wv = t.webView ?: continue
            anyLive = wv
            if (!t.isMediaProtected()) {
                wv.onPause()
            }
        }
        if (freezeTimersIfIdle && !hasAnyMediaPlaying() && anyLive != null) {
            anyLive.pauseTimers()
            timersFrozen = true
        }
    }

    /**
     * Fixes Velo1's permanently-frozen timer bug: only clears `timersFrozen` once an actual WebView
     * executes `resumeTimers()`, and also resumes immediately whenever a brand new WebView is attached.
     */
    fun ensureTimersResumed(newlyCreatedWv: WebView? = null) {
        if (!timersFrozen) return
        val target = newlyCreatedWv ?: tabs.firstOrNull { it.webView != null }?.webView ?: return
        target.resumeTimers()
        timersFrozen = false
    }

    companion object {
        const val MAX_LIVE_WEBVIEWS = 4
    }
}
