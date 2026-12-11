package vn.tp.yue.media

import vn.tp.yue.nativecore.YueNative
import java.util.concurrent.ConcurrentHashMap

/**
 * Strictly per-tab Multi-Media Sniffer Registry (Via-style):
 * - Stores up to 150 deduplicated items per tab (Video/HLS/DASH, Audio, Images, Subtitles/Docs)
 * - Resets cleanly on navigation or SPA URL change
 * - Zero cross-tab or Incognito global leakage (no `latestGlobal`!)
 */
class MediaSnifferRegistry {

    data class MediaItem(
        val url: String,
        val category: Int, // 1=VIDEO, 2=AUDIO, 3=IMAGE, 4=OTHER
        val badge: String,
        val priority: Int,
        val filename: String,
        val pageUrl: String,
        val isHls: Boolean,
        val capturedAtMs: Long = System.currentTimeMillis()
    )

    private val byTab = ConcurrentHashMap<Int, LinkedHashMap<String, MediaItem>>()

    @Volatile
    var onChangedListener: ((Int) -> Unit)? = null

    fun record(
        tabId: Int,
        pageUrl: String,
        url: String,
        secFetchDest: String = "",
        acceptHeader: String = "",
        contentType: String = "",
        confirmedHls: Boolean = false
    ): Boolean {
        val meta = YueNative.classifyMedia(url, secFetchDest, acceptHeader, contentType, confirmedHls) ?: return false
        val map = byTab.computeIfAbsent(tabId) { LinkedHashMap() }
        synchronized(map) {
            val existing = map[url]
            if (existing != null && existing.priority >= meta.priority) return false
            map[url] = MediaItem(
                url = url,
                category = meta.category,
                badge = meta.badge,
                priority = meta.priority,
                filename = meta.filename,
                pageUrl = pageUrl,
                isHls = meta.badge == "HLS" || confirmedHls
            )
            while (map.size > MAX_PER_TAB) {
                val oldestKey = map.entries.firstOrNull()?.key ?: break
                map.remove(oldestKey)
            }
        }
        onChangedListener?.invoke(tabId)
        return true
    }

    fun listForTab(tabId: Int, categoryFilter: Int = 0): List<MediaItem> {
        val map = byTab[tabId] ?: return emptyList()
        synchronized(map) {
            return map.values
                .filter { categoryFilter == 0 || it.category == categoryFilter }
                .sortedWith(compareByDescending<MediaItem> { it.priority }.thenByDescending { it.capturedAtMs })
        }
    }

    fun countForTab(tabId: Int): Int {
        val map = byTab[tabId] ?: return 0
        synchronized(map) { return map.size }
    }

    fun clearTab(tabId: Int) {
        byTab.remove(tabId)
        onChangedListener?.invoke(tabId)
    }

    companion object {
        private const val MAX_PER_TAB = 150
    }
}
