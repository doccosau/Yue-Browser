package vn.tp.yue.data

import android.content.Context
import android.os.Bundle

/**
 * Process-safe typed client over YueDataProvider (works identically from `main` and `:incognito`).
 */
object YuePrefsClient {
    const val KEY_THEME_MODE = "theme_mode"              // 0=system, 1=light, 2=dark, 3=amoled
    const val KEY_ACCENT_PALETTE = "accent_palette"      // 0=blue, 1=emerald, 2=amber, 3=mono
    const val KEY_LAYOUT_PRESET = "layout_preset"        // 0=via, 1=chrome, 2=brave, 3=focus
    const val KEY_LANGUAGE = "language"                  // "system", "vi", "en"
    const val KEY_SEARCH_ENGINE = "search_engine"        // "google", "duckduckgo", "bing", "coccoc"
    const val KEY_REMOTE_SUGGEST = "remote_suggest"      // "1" or "0"
    const val KEY_UA_PRESET = "ua_preset"                // "default", "desktop", "iphone", "android", "custom"
    const val KEY_UA_CUSTOM = "ua_custom"
    const val KEY_EXTERNAL_APP_POLICY = "ext_app_policy" // 0=ask, 1=always, 2=never
    const val KEY_SHIELDS_ENABLED = "shields_enabled"
    const val KEY_SHIELDS_AGGRESSIVE = "shields_aggressive"
    const val KEY_SHIELDS_COOKIE_BLOCK = "shields_cookie_block"
    const val KEY_SHIELDS_CLEAN_URLS = "shields_clean_urls"
    const val KEY_SHIELDS_TOTAL_BLOCKED = "shields_total_blocked"
    const val KEY_BG_PLAY = "bg_play"
    const val KEY_AUTO_PIP = "auto_pip"
    const val KEY_DNS_ENABLED = "dns_enabled"
    const val KEY_DNS_PROVIDER = "dns_provider"          // "auto", "cloudflare", "google", "adguard", "quad9", "opendns", "cleanbrowsing", "custom"
    const val KEY_DNS_CUSTOM_URL = "dns_custom_url"
    const val KEY_NTP_WALLPAPER = "ntp_wallpaper"
    const val KEY_NTP_SHOW_LOGO = "ntp_show_logo"
    const val KEY_NTP_SHOW_SEARCH = "ntp_show_search"
    const val KEY_NTP_SHOW_SHORTCUTS = "ntp_show_shortcuts"
    const val KEY_NTP_SHOW_TELEMETRY = "ntp_show_telemetry"
    const val KEY_NTP_SHOW_HALO = "ntp_show_halo"
    const val KEY_MENU_STYLE = "menu_style"              // 0=via_pager, 1=collapsible, 2=full_grid
    const val KEY_SHIELDS_SNAPSHOT_VER = "shields_snap_ver"
    const val KEY_SHIELDS_LAST_UPDATE_MS = "shields_last_upd_ms"
    const val KEY_TRANSLATE_LANG = "translate_target_lang"
    const val KEY_OTA_AUTO_CHECK = "ota_auto_check"
    const val KEY_OTA_LAST_CHECK_MS = "ota_last_check_ms"
    const val KEY_OTA_IGNORED_TAG = "ota_ignored_tag"

    data class SiteSetting(
        val shieldsDisabled: Boolean = false,
        val customUa: String = "",
        val allowExternalApp: Int = 0 // 0=default, 1=always allow, 2=never allow
    )

    data class HistoryEntry(val url: String, val title: String, val visitedMs: Long)
    data class BookmarkEntry(val url: String, val title: String)
    data class ShortcutEntry(val id: Long, val title: String, val url: String)
    data class SavedTabsState(val urls: List<String>, val titles: List<String>, val activeIndex: Int)
    data class SubscriptionEntry(
        val id: Long,
        val name: String,
        val url: String,
        val enabled: Boolean,
        val builtin: Boolean,
        val ruleCount: Int,
        val lastUpdatedMs: Long
    )

    data class DownloadRecord(
        val externalId: Long,
        val filename: String,
        val url: String,
        val localUri: String,
        val mimeType: String,
        val totalBytes: Long,
        val downloadedBytes: Long,
        val status: Int, // 0=running, 1=completed, 2=failed, 3=cancelled
        val isHls: Boolean
    )

    private fun call(ctx: Context, method: String, arg: String? = null, extras: Bundle? = null): Bundle? {
        return try {
            ctx.contentResolver.call(YueDataProvider.CONTENT_URI, method, arg, extras)
        } catch (_: RuntimeException) {
            null
        }
    }

    fun getString(ctx: Context, key: String, defaultVal: String): String {
        val extras = Bundle().apply { putString("default", defaultVal) }
        return call(ctx, YueDataProvider.METHOD_GET_SETTING, key, extras)?.getString("value") ?: defaultVal
    }

    fun putString(ctx: Context, key: String, value: String) {
        val extras = Bundle().apply { putString("value", value) }
        call(ctx, YueDataProvider.METHOD_SET_SETTING, key, extras)
    }

    fun getInt(ctx: Context, key: String, defaultVal: Int): Int =
        getString(ctx, key, defaultVal.toString()).toIntOrNull() ?: defaultVal

    fun putInt(ctx: Context, key: String, value: Int) = putString(ctx, key, value.toString())

    fun getBool(ctx: Context, key: String, defaultVal: Boolean): Boolean =
        getString(ctx, key, if (defaultVal) "1" else "0") == "1"

    fun putBool(ctx: Context, key: String, value: Boolean) = putString(ctx, key, if (value) "1" else "0")

    fun getLong(ctx: Context, key: String, defaultVal: Long): Long =
        getString(ctx, key, defaultVal.toString()).toLongOrNull() ?: defaultVal

    fun putLong(ctx: Context, key: String, value: Long) = putString(ctx, key, value.toString())

    fun getSearchTemplate(ctx: Context): String = when (getString(ctx, KEY_SEARCH_ENGINE, "google")) {
        "duckduckgo" -> "https://duckduckgo.com/?q=%s"
        "bing" -> "https://www.bing.com/search?q=%s"
        "coccoc" -> "https://coccoc.com/search?query=%s"
        else -> "https://www.google.com/search?q=%s"
    }

    fun getSiteSetting(ctx: Context, host: String): SiteSetting {
        if (host.isEmpty()) return SiteSetting()
        val b = call(ctx, YueDataProvider.METHOD_GET_SITE_SETTING, host) ?: return SiteSetting()
        return SiteSetting(
            shieldsDisabled = b.getBoolean("shields_disabled", false),
            customUa = b.getString("custom_ua") ?: "",
            allowExternalApp = b.getInt("allow_external_app", 0)
        )
    }

    fun setSiteShieldsDisabled(ctx: Context, host: String, disabled: Boolean) {
        if (host.isEmpty()) return
        val b = Bundle().apply { putBoolean("shields_disabled", disabled) }
        call(ctx, YueDataProvider.METHOD_SET_SITE_SETTING, host, b)
    }

    fun setSiteCustomUa(ctx: Context, host: String, ua: String) {
        if (host.isEmpty()) return
        val b = Bundle().apply { putString("custom_ua", ua) }
        call(ctx, YueDataProvider.METHOD_SET_SITE_SETTING, host, b)
    }

    fun setSiteExternalAppPolicy(ctx: Context, host: String, policy: Int) {
        if (host.isEmpty()) return
        val b = Bundle().apply { putInt("allow_external_app", policy) }
        call(ctx, YueDataProvider.METHOD_SET_SITE_SETTING, host, b)
    }

    fun recordHistory(ctx: Context, url: String, title: String) {
        val b = Bundle().apply {
            putString("url", url)
            putString("title", title)
        }
        call(ctx, YueDataProvider.METHOD_RECORD_HISTORY, null, b)
    }

    fun loadHistory(ctx: Context, limit: Int = 100): List<HistoryEntry> {
        val b = call(ctx, YueDataProvider.METHOD_LOAD_HISTORY, null, Bundle().apply { putInt("limit", limit) })
            ?: return emptyList()
        val urls = b.getStringArrayList("urls") ?: return emptyList()
        val titles = b.getStringArrayList("titles") ?: return emptyList()
        val times = b.getStringArrayList("times") ?: return emptyList()
        return urls.indices.map { i ->
            HistoryEntry(urls[i], titles.getOrElse(i) { urls[i] }, times.getOrNull(i)?.toLongOrNull() ?: 0L)
        }
    }

    fun clearHistory(ctx: Context) {
        call(ctx, YueDataProvider.METHOD_CLEAR_HISTORY)
    }

    fun deleteHistoryItem(ctx: Context, url: String, visitedMs: Long) {
        val b = Bundle().apply {
            putString("url", url)
            putLong("visited_ms", visitedMs)
        }
        call(ctx, YueDataProvider.METHOD_DELETE_HISTORY_ITEM, null, b)
    }

    fun saveBookmark(ctx: Context, oldUrl: String, url: String, title: String) {
        val b = Bundle().apply {
            putString("old_url", oldUrl)
            putString("url", url)
            putString("title", title)
        }
        call(ctx, YueDataProvider.METHOD_SAVE_BOOKMARK, null, b)
    }

    fun deleteBookmark(ctx: Context, url: String) {
        call(ctx, YueDataProvider.METHOD_DELETE_BOOKMARK, null, Bundle().apply { putString("url", url) })
    }

    fun toggleBookmark(ctx: Context, url: String, title: String): Boolean {
        val b = Bundle().apply {
            putString("url", url)
            putString("title", title)
        }
        return call(ctx, YueDataProvider.METHOD_TOGGLE_BOOKMARK, null, b)?.getBoolean("bookmarked", false) ?: false
    }

    fun isBookmarked(ctx: Context, url: String): Boolean =
        call(ctx, YueDataProvider.METHOD_IS_BOOKMARKED, url)?.getBoolean("bookmarked", false) ?: false

    fun loadBookmarks(ctx: Context): List<BookmarkEntry> {
        val b = call(ctx, YueDataProvider.METHOD_LOAD_BOOKMARKS) ?: return emptyList()
        val urls = b.getStringArrayList("urls") ?: return emptyList()
        val titles = b.getStringArrayList("titles") ?: return emptyList()
        return urls.indices.map { i -> BookmarkEntry(urls[i], titles.getOrElse(i) { urls[i] }) }
    }

    fun loadShortcuts(ctx: Context): List<ShortcutEntry> {
        val b = call(ctx, YueDataProvider.METHOD_LOAD_SHORTCUTS) ?: return emptyList()
        val ids = b.getStringArrayList("ids") ?: return emptyList()
        val titles = b.getStringArrayList("titles") ?: return emptyList()
        val urls = b.getStringArrayList("urls") ?: return emptyList()
        return ids.indices.map { i ->
            ShortcutEntry(ids[i].toLongOrNull() ?: 0L, titles.getOrElse(i) { "" }, urls.getOrElse(i) { "" })
        }
    }

    fun saveShortcut(ctx: Context, id: Long, title: String, url: String) {
        val b = Bundle().apply {
            putLong("id", id)
            putString("title", title)
            putString("url", url)
        }
        call(ctx, YueDataProvider.METHOD_SAVE_SHORTCUT, null, b)
    }

    fun deleteShortcut(ctx: Context, id: Long) {
        call(ctx, YueDataProvider.METHOD_DELETE_SHORTCUT, null, Bundle().apply { putLong("id", id) })
    }

    fun saveTabs(ctx: Context, urls: List<String>, titles: List<String>, activeIndex: Int) {
        val b = Bundle().apply {
            putStringArrayList("urls", ArrayList(urls))
            putStringArrayList("titles", ArrayList(titles))
            putInt("active_index", activeIndex)
        }
        call(ctx, YueDataProvider.METHOD_SAVE_TABS, null, b)
    }

    fun loadTabs(ctx: Context): SavedTabsState {
        val b = call(ctx, YueDataProvider.METHOD_LOAD_TABS) ?: return SavedTabsState(emptyList(), emptyList(), 0)
        val urls = b.getStringArrayList("urls") ?: arrayListOf()
        val titles = b.getStringArrayList("titles") ?: arrayListOf()
        return SavedTabsState(urls, titles, b.getInt("active_index", 0))
    }

    fun notifyIncognitoForeground(ctx: Context, foreground: Boolean) {
        call(ctx, YueDataProvider.METHOD_INCOGNITO_FOREGROUND, null, Bundle().apply { putBoolean("foreground", foreground) })
    }

    fun loadSubscriptions(ctx: Context): List<SubscriptionEntry> {
        val b = call(ctx, YueDataProvider.METHOD_LOAD_SUBSCRIPTIONS) ?: return emptyList()
        val ids = b.getStringArrayList("ids") ?: return emptyList()
        val names = b.getStringArrayList("names") ?: return emptyList()
        val urls = b.getStringArrayList("urls") ?: return emptyList()
        val enabled = b.getStringArrayList("enabled") ?: return emptyList()
        val builtin = b.getStringArrayList("builtin") ?: return emptyList()
        val counts = b.getStringArrayList("counts") ?: return emptyList()
        val updated = b.getStringArrayList("updated") ?: return emptyList()
        return ids.indices.map { i ->
            SubscriptionEntry(
                id = ids[i].toLongOrNull() ?: 0L,
                name = names.getOrElse(i) { "" },
                url = urls.getOrElse(i) { "" },
                enabled = enabled.getOrNull(i) == "1",
                builtin = builtin.getOrNull(i) == "1",
                ruleCount = counts.getOrNull(i)?.toIntOrNull() ?: 0,
                lastUpdatedMs = updated.getOrNull(i)?.toLongOrNull() ?: 0L
            )
        }
    }

    fun upsertSubscription(ctx: Context, name: String, url: String, enabled: Boolean = true) {
        val b = Bundle().apply {
            putString("name", name)
            putString("url", url)
            putBoolean("enabled", enabled)
        }
        call(ctx, YueDataProvider.METHOD_UPSERT_SUBSCRIPTION, null, b)
    }

    fun toggleSubscription(ctx: Context, id: Long, enabled: Boolean) {
        val b = Bundle().apply {
            putLong("id", id)
            putBoolean("enabled", enabled)
        }
        call(ctx, YueDataProvider.METHOD_TOGGLE_SUBSCRIPTION, null, b)
    }

    fun updateSubscriptionStats(ctx: Context, id: Long, ruleCount: Int) {
        val b = Bundle().apply {
            putLong("id", id)
            putInt("rule_count", ruleCount)
        }
        call(ctx, YueDataProvider.METHOD_UPDATE_SUBSCRIPTION_STATS, null, b)
    }

    fun deleteSubscription(ctx: Context, id: Long) {
        call(ctx, YueDataProvider.METHOD_DELETE_SUBSCRIPTION, null, Bundle().apply { putLong("id", id) })
    }

    fun upsertDownload(ctx: Context, rec: DownloadRecord) {
        val b = Bundle().apply {
            putLong("external_id", rec.externalId)
            putString("filename", rec.filename)
            putString("url", rec.url)
            putString("local_uri", rec.localUri)
            putString("mime_type", rec.mimeType)
            putLong("total_bytes", rec.totalBytes)
            putLong("downloaded_bytes", rec.downloadedBytes)
            putInt("status", rec.status)
            putBoolean("is_hls", rec.isHls)
        }
        call(ctx, YueDataProvider.METHOD_UPSERT_DOWNLOAD, null, b)
    }

    fun loadDownloads(ctx: Context): List<DownloadRecord> {
        val b = call(ctx, YueDataProvider.METHOD_LOAD_DOWNLOADS) ?: return emptyList()
        val ids = b.getStringArrayList("external_ids") ?: return emptyList()
        val names = b.getStringArrayList("filenames") ?: return emptyList()
        val urls = b.getStringArrayList("urls") ?: return emptyList()
        val uris = b.getStringArrayList("local_uris") ?: return emptyList()
        val mimes = b.getStringArrayList("mime_types") ?: return emptyList()
        val totals = b.getStringArrayList("total_bytes") ?: return emptyList()
        val done = b.getStringArrayList("downloaded_bytes") ?: return emptyList()
        val statuses = b.getStringArrayList("statuses") ?: return emptyList()
        val hlsFlags = b.getStringArrayList("is_hls") ?: return emptyList()
        return ids.indices.map { i ->
            DownloadRecord(
                externalId = ids[i].toLongOrNull() ?: 0L,
                filename = names.getOrElse(i) { "download" },
                url = urls.getOrElse(i) { "" },
                localUri = uris.getOrElse(i) { "" },
                mimeType = mimes.getOrElse(i) { "" },
                totalBytes = totals.getOrNull(i)?.toLongOrNull() ?: 0L,
                downloadedBytes = done.getOrNull(i)?.toLongOrNull() ?: 0L,
                status = statuses.getOrNull(i)?.toIntOrNull() ?: 0,
                isHls = hlsFlags.getOrNull(i) == "1"
            )
        }
    }

    fun deleteDownload(ctx: Context, externalId: Long) {
        call(ctx, YueDataProvider.METHOD_DELETE_DOWNLOAD, null, Bundle().apply { putLong("external_id", externalId) })
    }
}
