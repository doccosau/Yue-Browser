package vn.tp.yue.data

import android.content.Context
import android.os.Bundle
import vn.tp.yue.YueApp
import java.util.concurrent.ConcurrentHashMap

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
    const val KEY_TAB_VIEW_MODE = "tab_view_mode"        // 0=grid, 1=vertical_cards, 2=horizontal, 3=list
    const val KEY_SHIELDS_SNAPSHOT_VER = "shields_snap_ver"
    const val KEY_SHIELDS_LAST_UPDATE_MS = "shields_last_upd_ms"
    const val KEY_TRANSLATE_LANG = "translate_target_lang"
    const val KEY_TRANSLATE_SOURCE_LANG = "translate_source_lang"
    const val KEY_AUTO_TRANSLATE = "auto_translate"
    const val KEY_TRANSLATE_NEVER_HOSTS = "translate_never_hosts"
    const val KEY_OTA_AUTO_CHECK = "ota_auto_check"
    const val KEY_OTA_LAST_CHECK_MS = "ota_last_check_ms"
    const val KEY_OTA_IGNORED_TAG = "ota_ignored_tag"
    const val KEY_AUTO_HIDE_TOOLBAR = "auto_hide_toolbar"
    const val KEY_OPEN_NEW_TAB_ON_BLANK = "open_new_tab_on_blank"
    const val KEY_DYNAMIC_TAB_COLOR = "dynamic_tab_color"
    const val KEY_EDGE_GESTURES = "edge_gestures"
    const val KEY_SMOOTH_FLING = "smooth_fling"
    const val KEY_HOME_LONG_PRESS = "home_long_press"    // 0=search, 1=tabs, 2=bookmarks, 3=copy_link, 4=qr_scan
    const val KEY_MENU_LONG_PRESS = "menu_long_press"    // 0=settings, 1=new_tab, 2=share, 3=reader, 4=copy_link
    const val KEY_TEXT_ZOOM = "text_zoom"                // 50..200 (%)
    const val KEY_CLEAN_COPY_LINK = "clean_copy_link"    // "1" or "0"
    const val KEY_SAVE_PASSWORDS = "save_passwords"      // "1" or "0"
    const val KEY_AUTOFILL_MODE = "autofill_mode"        // 0=Yue only, 1=Hybrid (default), 2=3rd-party only
    const val KEY_DOWNLOAD_CONFIRM = "download_confirm"  // "1" or "0"
    const val KEY_DOWNLOAD_THREADS = "download_threads"  // 1, 4 (default), 8
    const val KEY_VIDEO_GESTURES = "video_gestures"      // "1" or "0"
    const val KEY_READER_THEME = "reader_theme"          // 0=auto, 1=light, 2=sepia, 3=dark
    const val KEY_READER_FONT_SIZE = "reader_font_size"  // sp int
    const val KEY_READER_SERIF = "reader_serif"          // "1" or "0"
    const val KEY_READER_LINE_SPACING = "reader_line_sp" // percent int e.g. 140, 165, 190
    const val KEY_SHIELDS_GENERATION = "shields_gen"     // monotonic counter for cross-process cache sync
    const val KEY_GLOBAL_JS_ENABLED = "site_global_js"
    const val KEY_COOKIES_POLICY = "site_cookies_policy" // 0=allow all, 1=block 3p (default), 2=block all
    const val KEY_LOAD_IMAGES = "site_load_images"
    const val KEY_GLOBAL_POPUPS = "site_global_popups"
    const val KEY_GLOBAL_LOCATION = "site_global_location" // 0=ask, 1=block
    const val KEY_GLOBAL_CAMERA_MIC = "site_global_cam_mic" // 0=ask, 1=block
    const val KEY_GLOBAL_DRM = "site_global_drm" // 0=allow, 1=block
    const val KEY_GLOBAL_DESKTOP_DEFAULT = "site_global_desktop"
    const val KEY_DO_NOT_TRACK = "site_do_not_track"
    const val KEY_HTTPS_FIRST = "site_https_first"
    const val KEY_CLEAR_ON_EXIT = "clear_on_exit" // 0=off, 1=history, 2=cookies+cache, 3=all
    const val KEY_PULL_TO_REFRESH = "pull_to_refresh"
    const val KEY_RESTORE_TABS_ON_START = "restore_tabs_on_start"
    const val KEY_SEARCH_CUSTOM_URL = "search_custom_url"
    const val KEY_FORCE_DARK_WEB = "force_dark_web"
    const val KEY_ONBOARDING_DONE = "onboarding_done"
    const val KEY_AUTO_TABLET_UI = "auto_tablet_ui"
    const val KEY_AUTO_DESKTOP_WIDE = "auto_desktop_wide"
    const val KEY_HOMEPAGE_URL = "homepage_url"        // "" = Yue new tab page
    const val KEY_BLOCK_AUTOPLAY = "block_autoplay"    // media waits for a tap
    const val KEY_FORCE_ZOOM = "force_zoom"            // ignore user-scalable=no
    const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
    const val KEY_VOLUME_KEY_SCROLL = "volume_key_scroll"
    const val KEY_LIVE_UPDATES = "live_updates"          // status bar island / Live Updates

    private val incognitoSiteOverrides = ConcurrentHashMap<String, SiteSetting>()

    fun bumpShieldsGeneration(ctx: Context) {
        val next = (getLong(ctx, KEY_SHIELDS_GENERATION, 0L) + 1L).coerceAtLeast(1L)
        putLong(ctx, KEY_SHIELDS_GENERATION, next)
    }

    data class SiteSetting(
        val shieldsDisabled: Boolean = false,
        val customUa: String = "",
        val allowExternalApp: Int = 0, // 0=default, 1=always allow, 2=never allow
        val blockJs: Int = 0,          // 0=default(allow), 1=block
        val allowPopups: Int = 0,      // 0=default(block), 1=allow
        val rememberDesktop: Int = 0,  // 0=default, 1=desktop, 2=mobile
        val allowLocation: Int = 0     // 0=ask/default, 1=always allow, 2=never allow
    )

    data class SiteSettingRecord(
        val host: String,
        val setting: SiteSetting
    )

    data class UserscriptEntry(
        val id: Long = 0L,
        val name: String,
        val version: String = "1.0",
        val description: String = "",
        val matchRules: String = "",
        val includeRules: String = "",
        val excludeRules: String = "",
        val runAt: String = "document-end",
        val code: String,
        val sourceUrl: String = "",
        val enabled: Boolean = true,
        val updatedMs: Long = 0L,
        val namespace: String = "",
        val author: String = "",
        val updateUrl: String = "",
        val metaJson: String = "{}"
    )

    data class CredentialEntry(
        val id: Long = 0L,
        val host: String,
        val username: String,
        val passwordEnc: String,
        val updatedMs: Long = 0L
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
        val status: Int, // 0=running, 1=completed, 2=failed, 3=paused, 4=queued
        val isHls: Boolean,
        val refererUrl: String = "",
        val partPath: String = ""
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
        "custom" -> {
            val raw = getString(ctx, KEY_SEARCH_CUSTOM_URL, "").trim()
            if (raw.startsWith("http://") || raw.startsWith("https://")) {
                if (raw.contains("%s")) raw else if (raw.contains("?")) "$raw&q=%s" else "${raw.trimEnd('/')}/search?q=%s"
            } else {
                "https://www.google.com/search?q=%s"
            }
        }
        else -> "https://www.google.com/search?q=%s"
    }

    fun getSiteSetting(ctx: Context, host: String): SiteSetting {
        if (host.isEmpty()) return SiteSetting()
        val key = host.lowercase()
        if (YueApp.isIncognitoProcess) {
            incognitoSiteOverrides[key]?.let { return it }
        }
        val b = call(ctx, YueDataProvider.METHOD_GET_SITE_SETTING, key) ?: return SiteSetting()
        return SiteSetting(
            shieldsDisabled = b.getBoolean("shields_disabled", false),
            customUa = b.getString("custom_ua") ?: "",
            allowExternalApp = b.getInt("allow_external_app", 0),
            blockJs = b.getInt("block_js", 0),
            allowPopups = b.getInt("allow_popups", 0),
            rememberDesktop = b.getInt("remember_desktop", 0),
            allowLocation = b.getInt("allow_location", 0)
        )
    }

    private inline fun mutateSiteSetting(
        ctx: Context,
        host: String,
        incognito: Boolean = YueApp.isIncognitoProcess,
        bundleFill: Bundle.() -> Unit,
        memUpdate: (SiteSetting) -> SiteSetting
    ) {
        if (host.isEmpty()) return
        val key = host.lowercase()
        if (incognito) {
            val base = incognitoSiteOverrides[key] ?: getSiteSetting(ctx, key)
            incognitoSiteOverrides[key] = memUpdate(base)
            return
        }
        call(ctx, YueDataProvider.METHOD_SET_SITE_SETTING, key, Bundle().apply(bundleFill))
    }

    fun setSiteShieldsDisabled(ctx: Context, host: String, disabled: Boolean) {
        mutateSiteSetting(ctx, host, bundleFill = { putBoolean("shields_disabled", disabled) }) {
            it.copy(shieldsDisabled = disabled)
        }
    }

    fun setSiteCustomUa(ctx: Context, host: String, ua: String) {
        mutateSiteSetting(ctx, host, bundleFill = { putString("custom_ua", ua) }) {
            it.copy(customUa = ua)
        }
    }

    fun setSiteExternalAppPolicy(ctx: Context, host: String, policy: Int) {
        mutateSiteSetting(ctx, host, bundleFill = { putInt("allow_external_app", policy) }) {
            it.copy(allowExternalApp = policy)
        }
    }

    fun setSiteBlockJs(ctx: Context, host: String, block: Int) {
        mutateSiteSetting(ctx, host, bundleFill = { putInt("block_js", block) }) {
            it.copy(blockJs = block)
        }
    }

    fun setSiteAllowPopups(ctx: Context, host: String, allow: Int) {
        mutateSiteSetting(ctx, host, bundleFill = { putInt("allow_popups", allow) }) {
            it.copy(allowPopups = allow)
        }
    }

    fun setSiteRememberDesktop(ctx: Context, host: String, mode: Int) {
        mutateSiteSetting(ctx, host, bundleFill = { putInt("remember_desktop", mode) }) {
            it.copy(rememberDesktop = mode)
        }
    }

    fun setSiteAllowLocation(ctx: Context, host: String, policy: Int) {
        mutateSiteSetting(ctx, host, bundleFill = { putInt("allow_location", policy) }) {
            it.copy(allowLocation = policy)
        }
    }

    fun loadAllSiteSettings(ctx: Context): List<SiteSettingRecord> {
        val b = call(ctx, YueDataProvider.METHOD_LOAD_ALL_SITE_SETTINGS) ?: return emptyList()
        val hosts = b.getStringArrayList("hosts") ?: return emptyList()
        val shields = b.getStringArrayList("shields") ?: return emptyList()
        val uas = b.getStringArrayList("uas") ?: return emptyList()
        val exts = b.getStringArrayList("exts") ?: return emptyList()
        val blockJss = b.getStringArrayList("block_jss") ?: return emptyList()
        val popups = b.getStringArrayList("popups") ?: return emptyList()
        val desktops = b.getStringArrayList("desktops") ?: return emptyList()
        val locs = b.getStringArrayList("locs") ?: return emptyList()
        return hosts.indices.map { i ->
            SiteSettingRecord(
                host = hosts[i],
                setting = SiteSetting(
                    shieldsDisabled = shields.getOrNull(i) == "1",
                    customUa = uas.getOrElse(i) { "" },
                    allowExternalApp = exts.getOrNull(i)?.toIntOrNull() ?: 0,
                    blockJs = blockJss.getOrNull(i)?.toIntOrNull() ?: 0,
                    allowPopups = popups.getOrNull(i)?.toIntOrNull() ?: 0,
                    rememberDesktop = desktops.getOrNull(i)?.toIntOrNull() ?: 0,
                    allowLocation = locs.getOrNull(i)?.toIntOrNull() ?: 0
                )
            )
        }
    }

    fun deleteSiteSetting(ctx: Context, host: String? = null) {
        if (YueApp.isIncognitoProcess) {
            if (host.isNullOrEmpty()) incognitoSiteOverrides.clear()
            else incognitoSiteOverrides.remove(host.lowercase())
            return
        }
        call(ctx, YueDataProvider.METHOD_DELETE_SITE_SETTING, host?.lowercase())
    }

    fun getAllSettings(ctx: Context): Map<String, String> {
        val b = call(ctx, YueDataProvider.METHOD_GET_ALL_SETTINGS) ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (k in b.keySet()) {
            out[k] = b.getString(k) ?: ""
        }
        return out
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
            putString("referer_url", rec.refererUrl)
            putString("part_path", rec.partPath)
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
        val referers = b.getStringArrayList("referer_urls") ?: emptyList()
        val partPaths = b.getStringArrayList("part_paths") ?: emptyList()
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
                isHls = hlsFlags.getOrNull(i) == "1",
                refererUrl = referers.getOrElse(i) { "" },
                partPath = partPaths.getOrElse(i) { "" }
            )
        }
    }

    fun deleteDownload(ctx: Context, externalId: Long) {
        call(ctx, YueDataProvider.METHOD_DELETE_DOWNLOAD, null, Bundle().apply { putLong("external_id", externalId) })
    }

    fun loadUserscripts(ctx: Context): List<UserscriptEntry> {
        val result = mutableListOf<UserscriptEntry>()
        var cursorId = Long.MAX_VALUE
        val pageSize = 4
        while (true) {
            val req = Bundle().apply {
                putLong("after_id", cursorId)
                putInt("limit", pageSize)
            }
            val b = call(ctx, YueDataProvider.METHOD_LOAD_USERSCRIPTS, null, req) ?: break
            val ids = b.getStringArrayList("ids") ?: break
            if (ids.isEmpty()) break
            val names = b.getStringArrayList("names") ?: break
            val versions = b.getStringArrayList("versions") ?: break
            val descs = b.getStringArrayList("descriptions") ?: break
            val matches = b.getStringArrayList("match_rules") ?: break
            val includes = b.getStringArrayList("include_rules") ?: break
            val excludes = b.getStringArrayList("exclude_rules") ?: break
            val runAts = b.getStringArrayList("run_ats") ?: break
            val codes = b.getStringArrayList("codes") ?: break
            val sources = b.getStringArrayList("source_urls") ?: break
            val enableds = b.getStringArrayList("enableds") ?: break
            val updateds = b.getStringArrayList("updated_mss") ?: break
            val namespaces = b.getStringArrayList("namespaces")
            val authors = b.getStringArrayList("authors")
            val updateUrls = b.getStringArrayList("update_urls")
            val metaJsons = b.getStringArrayList("meta_jsons")
            for (i in ids.indices) {
                val idVal = ids[i].toLongOrNull() ?: 0L
                cursorId = minOf(cursorId, idVal)
                result += UserscriptEntry(
                    id = idVal,
                    name = names.getOrElse(i) { "Script" },
                    version = versions.getOrElse(i) { "1.0" },
                    description = descs.getOrElse(i) { "" },
                    matchRules = matches.getOrElse(i) { "" },
                    includeRules = includes.getOrElse(i) { "" },
                    excludeRules = excludes.getOrElse(i) { "" },
                    runAt = runAts.getOrElse(i) { "document-end" },
                    code = codes.getOrElse(i) { "" },
                    sourceUrl = sources.getOrElse(i) { "" },
                    enabled = enableds.getOrNull(i) == "1",
                    updatedMs = updateds.getOrNull(i)?.toLongOrNull() ?: 0L,
                    namespace = namespaces?.getOrNull(i) ?: "",
                    author = authors?.getOrNull(i) ?: "",
                    updateUrl = updateUrls?.getOrNull(i) ?: "",
                    metaJson = metaJsons?.getOrNull(i) ?: "{}"
                )
            }
            if (ids.size < pageSize) break
        }
        return result
    }

    fun saveUserscript(ctx: Context, entry: UserscriptEntry): Long {
        val b = Bundle().apply {
            putLong("id", entry.id)
            putString("name", entry.name)
            putString("version", entry.version)
            putString("description", entry.description)
            putString("match_rules", entry.matchRules)
            putString("include_rules", entry.includeRules)
            putString("exclude_rules", entry.excludeRules)
            putString("run_at", entry.runAt)
            putString("code", entry.code)
            putString("source_url", entry.sourceUrl)
            putBoolean("enabled", entry.enabled)
            putString("namespace", entry.namespace)
            putString("author", entry.author)
            putString("update_url", entry.updateUrl)
            putString("meta_json", entry.metaJson)
        }
        return call(ctx, YueDataProvider.METHOD_SAVE_USERSCRIPT, null, b)?.getLong("id", -1L) ?: -1L
    }

    fun toggleUserscript(ctx: Context, id: Long, enabled: Boolean) {
        val b = Bundle().apply {
            putLong("id", id)
            putBoolean("enabled", enabled)
        }
        call(ctx, YueDataProvider.METHOD_TOGGLE_USERSCRIPT, null, b)
    }

    fun deleteUserscript(ctx: Context, id: Long) {
        call(ctx, YueDataProvider.METHOD_DELETE_USERSCRIPT, null, Bundle().apply { putLong("id", id) })
    }

    fun loadCredentials(ctx: Context, hostFilter: String = ""): List<CredentialEntry> {
        val b = call(ctx, YueDataProvider.METHOD_LOAD_CREDENTIALS, hostFilter.ifEmpty { null }) ?: return emptyList()
        val ids = b.getStringArrayList("ids") ?: return emptyList()
        val hosts = b.getStringArrayList("hosts") ?: return emptyList()
        val usernames = b.getStringArrayList("usernames") ?: return emptyList()
        val passEncs = b.getStringArrayList("password_encs") ?: return emptyList()
        val updateds = b.getStringArrayList("updated_mss") ?: return emptyList()
        return ids.indices.map { i ->
            CredentialEntry(
                id = ids[i].toLongOrNull() ?: 0L,
                host = hosts.getOrElse(i) { "" },
                username = usernames.getOrElse(i) { "" },
                passwordEnc = passEncs.getOrElse(i) { "" },
                updatedMs = updateds.getOrNull(i)?.toLongOrNull() ?: 0L
            )
        }
    }

    fun saveCredential(ctx: Context, host: String, username: String, passwordEnc: String) {
        val b = Bundle().apply {
            putString("host", host)
            putString("username", username)
            putString("password_enc", passwordEnc)
        }
        call(ctx, YueDataProvider.METHOD_SAVE_CREDENTIAL, null, b)
    }

    fun deleteCredential(ctx: Context, id: Long) {
        call(ctx, YueDataProvider.METHOD_DELETE_CREDENTIAL, null, Bundle().apply { putLong("id", id) })
    }

    fun clearCredentials(ctx: Context) {
        call(ctx, YueDataProvider.METHOD_CLEAR_CREDENTIALS)
    }
}
