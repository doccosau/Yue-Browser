package vn.tp.yue.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import vn.tp.yue.YueApp

/**
 * Internal non-exported ContentProvider living in the main process.
 * Eliminates SharedPreferences multi-process drift between `main` and `:incognito`
 * and provides safe IPC for settings, site overrides, bookmarks, history, tabs, and foreground signals.
 */
class YueDataProvider : ContentProvider() {

    private lateinit var dbHelper: YueDbHelper

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        dbHelper = YueDbHelper(ctx)
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val out = Bundle()
        val db = dbHelper.writableDatabase
        when (method) {
            METHOD_GET_SETTING -> {
                val key = arg ?: return out
                val def = extras?.getString("default") ?: ""
                db.rawQuery("SELECT v FROM kv_settings WHERE k = ?", arrayOf(key)).use { c ->
                    out.putString("value", if (c.moveToFirst()) c.getString(0) else def)
                }
            }
            METHOD_SET_SETTING -> {
                val key = arg ?: return out
                val value = extras?.getString("value") ?: ""
                val cv = ContentValues().apply {
                    put("k", key)
                    put("v", value)
                }
                db.insertWithOnConflict("kv_settings", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
                out.putBoolean("ok", true)
            }
            METHOD_GET_ALL_SETTINGS -> {
                db.rawQuery("SELECT k, v FROM kv_settings", null).use { c ->
                    while (c.moveToNext()) {
                        out.putString(c.getString(0), c.getString(1))
                    }
                }
            }
            METHOD_GET_SITE_SETTING -> {
                val host = (arg ?: "").lowercase()
                db.rawQuery(
                    "SELECT shields_disabled, custom_ua, allow_external_app FROM site_settings WHERE host = ?",
                    arrayOf(host)
                ).use { c ->
                    if (c.moveToFirst()) {
                        out.putBoolean("shields_disabled", c.getInt(0) != 0)
                        out.putString("custom_ua", c.getString(1) ?: "")
                        out.putInt("allow_external_app", c.getInt(2))
                    }
                }
            }
            METHOD_SET_SITE_SETTING -> {
                val host = (arg ?: "").lowercase()
                if (host.isEmpty()) return out
                var shieldsDisabled = false
                var customUa = ""
                var allowExt = 0
                db.rawQuery(
                    "SELECT shields_disabled, custom_ua, allow_external_app FROM site_settings WHERE host = ?",
                    arrayOf(host)
                ).use { c ->
                    if (c.moveToFirst()) {
                        shieldsDisabled = c.getInt(0) != 0
                        customUa = c.getString(1) ?: ""
                        allowExt = c.getInt(2)
                    }
                }
                if (extras != null) {
                    if (extras.containsKey("shields_disabled")) {
                        shieldsDisabled = extras.getBoolean("shields_disabled")
                    }
                    if (extras.containsKey("custom_ua")) {
                        customUa = extras.getString("custom_ua") ?: ""
                    }
                    if (extras.containsKey("allow_external_app")) {
                        allowExt = extras.getInt("allow_external_app")
                    }
                }
                val cv = ContentValues().apply {
                    put("host", host)
                    put("shields_disabled", if (shieldsDisabled) 1 else 0)
                    put("custom_ua", customUa)
                    put("allow_external_app", allowExt)
                }
                db.insertWithOnConflict("site_settings", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
                out.putBoolean("ok", true)
            }
            METHOD_RECORD_HISTORY -> {
                val url = extras?.getString("url") ?: return out
                val title = extras.getString("title") ?: url
                if (url.startsWith("yue://") || url.startsWith("about:")) return out
                val cv = ContentValues().apply {
                    put("url", url)
                    put("title", title.take(200))
                    put("visited_ms", System.currentTimeMillis())
                }
                db.insertWithOnConflict("history", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
                db.execSQL(
                    "DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY visited_ms DESC LIMIT 500)"
                )
                out.putBoolean("ok", true)
            }
            METHOD_LOAD_HISTORY -> {
                val limit = extras?.getInt("limit", 100) ?: 100
                val urls = ArrayList<String>()
                val titles = ArrayList<String>()
                val times = ArrayList<String>()
                db.rawQuery(
                    "SELECT url, title, visited_ms FROM history ORDER BY visited_ms DESC LIMIT ?",
                    arrayOf(limit.toString())
                ).use { c ->
                    while (c.moveToNext()) {
                        urls.add(c.getString(0))
                        titles.add(c.getString(1))
                        times.add(c.getLong(2).toString())
                    }
                }
                out.putStringArrayList("urls", urls)
                out.putStringArrayList("titles", titles)
                out.putStringArrayList("times", times)
            }
            METHOD_CLEAR_HISTORY -> {
                db.delete("history", null, null)
                out.putBoolean("ok", true)
            }
            METHOD_DELETE_HISTORY_ITEM -> {
                val url = extras?.getString("url") ?: return out
                val visitedMs = extras.getLong("visited_ms", -1L)
                if (visitedMs > 0L) {
                    db.delete("history", "url = ? AND visited_ms = ?", arrayOf(url, visitedMs.toString()))
                } else {
                    db.delete("history", "url = ?", arrayOf(url))
                }
                out.putBoolean("ok", true)
            }
            METHOD_SAVE_BOOKMARK -> {
                val oldUrl = extras?.getString("old_url")?.trim() ?: ""
                val url = extras?.getString("url")?.trim() ?: return out
                val title = extras.getString("title")?.trim()?.ifEmpty { url } ?: url
                if (url.isEmpty()) return out
                if (oldUrl.isNotEmpty() && oldUrl != url) {
                    db.delete("bookmarks", "url = ?", arrayOf(oldUrl))
                }
                val cv = ContentValues().apply {
                    put("url", url)
                    put("title", title.take(200))
                    put("created_ms", System.currentTimeMillis())
                }
                db.insertWithOnConflict("bookmarks", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
                out.putBoolean("ok", true)
            }
            METHOD_DELETE_BOOKMARK -> {
                val url = extras?.getString("url") ?: return out
                db.delete("bookmarks", "url = ?", arrayOf(url))
                out.putBoolean("ok", true)
            }
            METHOD_TOGGLE_BOOKMARK -> {
                val url = extras?.getString("url") ?: return out
                val title = extras.getString("title") ?: url
                var exists = false
                db.rawQuery("SELECT 1 FROM bookmarks WHERE url = ?", arrayOf(url)).use { c ->
                    exists = c.moveToFirst()
                }
                if (exists) {
                    db.delete("bookmarks", "url = ?", arrayOf(url))
                    out.putBoolean("bookmarked", false)
                } else {
                    val cv = ContentValues().apply {
                        put("url", url)
                        put("title", title.take(200))
                        put("created_ms", System.currentTimeMillis())
                    }
                    db.insertWithOnConflict("bookmarks", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
                    out.putBoolean("bookmarked", true)
                }
            }
            METHOD_IS_BOOKMARKED -> {
                val url = arg ?: return out
                db.rawQuery("SELECT 1 FROM bookmarks WHERE url = ?", arrayOf(url)).use { c ->
                    out.putBoolean("bookmarked", c.moveToFirst())
                }
            }
            METHOD_LOAD_BOOKMARKS -> {
                val urls = ArrayList<String>()
                val titles = ArrayList<String>()
                db.rawQuery("SELECT url, title FROM bookmarks ORDER BY created_ms DESC", null).use { c ->
                    while (c.moveToNext()) {
                        urls.add(c.getString(0))
                        titles.add(c.getString(1))
                    }
                }
                out.putStringArrayList("urls", urls)
                out.putStringArrayList("titles", titles)
            }
            METHOD_LOAD_SHORTCUTS -> {
                val ids = ArrayList<String>()
                val titles = ArrayList<String>()
                val urls = ArrayList<String>()
                db.rawQuery("SELECT id, title, url FROM shortcuts ORDER BY position ASC, id ASC", null).use { c ->
                    while (c.moveToNext()) {
                        ids.add(c.getLong(0).toString())
                        titles.add(c.getString(1))
                        urls.add(c.getString(2))
                    }
                }
                out.putStringArrayList("ids", ids)
                out.putStringArrayList("titles", titles)
                out.putStringArrayList("urls", urls)
            }
            METHOD_SAVE_SHORTCUT -> {
                val id = extras?.getLong("id", -1L) ?: -1L
                val title = extras?.getString("title")?.trim() ?: return out
                val url = extras.getString("url")?.trim() ?: return out
                if (title.isEmpty() || url.isEmpty()) return out
                if (id > 0L) {
                    val cv = ContentValues().apply {
                        put("title", title)
                        put("url", url)
                    }
                    db.update("shortcuts", cv, "id = ?", arrayOf(id.toString()))
                } else {
                    var nextPos = 0
                    db.rawQuery("SELECT COALESCE(MAX(position), -1) + 1 FROM shortcuts", null).use { c ->
                        if (c.moveToFirst()) nextPos = c.getInt(0)
                    }
                    val cv = ContentValues().apply {
                        put("title", title)
                        put("url", url)
                        put("position", nextPos)
                    }
                    db.insert("shortcuts", null, cv)
                }
                out.putBoolean("ok", true)
            }
            METHOD_DELETE_SHORTCUT -> {
                val id = extras?.getLong("id", -1L) ?: -1L
                if (id > 0L) {
                    db.delete("shortcuts", "id = ?", arrayOf(id.toString()))
                }
                out.putBoolean("ok", true)
            }
            METHOD_SAVE_TABS -> {
                val urls = extras?.getStringArrayList("urls") ?: arrayListOf()
                val titles = extras?.getStringArrayList("titles") ?: arrayListOf()
                val activeIdx = extras?.getInt("active_index", 0) ?: 0
                db.beginTransaction()
                try {
                    db.delete("tabs", null, null)
                    val now = System.currentTimeMillis()
                    for (i in urls.indices) {
                        val cv = ContentValues().apply {
                            put("url", urls[i])
                            put("title", titles.getOrElse(i) { urls[i] })
                            put("is_active", if (i == activeIdx) 1 else 0)
                            put("updated_ms", now)
                        }
                        db.insert("tabs", null, cv)
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                out.putBoolean("ok", true)
            }
            METHOD_LOAD_TABS -> {
                val urls = ArrayList<String>()
                val titles = ArrayList<String>()
                var activeIdx = 0
                db.rawQuery("SELECT url, title, is_active FROM tabs ORDER BY id ASC", null).use { c ->
                    var idx = 0
                    while (c.moveToNext()) {
                        urls.add(c.getString(0))
                        titles.add(c.getString(1))
                        if (c.getInt(2) != 0) activeIdx = idx
                        idx++
                    }
                }
                out.putStringArrayList("urls", urls)
                out.putStringArrayList("titles", titles)
                out.putInt("active_index", activeIdx)
            }
            METHOD_INCOGNITO_FOREGROUND -> {
                val fg = extras?.getBoolean("foreground", false) ?: false
                YueApp.onIncognitoForegroundChanged(context, fg)
                out.putBoolean("ok", true)
            }
            METHOD_LOAD_SUBSCRIPTIONS -> {
                val ids = ArrayList<String>()
                val names = ArrayList<String>()
                val urls = ArrayList<String>()
                val enabled = ArrayList<String>()
                val builtin = ArrayList<String>()
                val counts = ArrayList<String>()
                val updated = ArrayList<String>()
                db.rawQuery(
                    "SELECT id, name, url, enabled, builtin, rule_count, last_updated_ms FROM adblock_subscriptions ORDER BY builtin DESC, id ASC",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        ids.add(c.getLong(0).toString())
                        names.add(c.getString(1))
                        urls.add(c.getString(2))
                        enabled.add(c.getInt(3).toString())
                        builtin.add(c.getInt(4).toString())
                        counts.add(c.getInt(5).toString())
                        updated.add(c.getLong(6).toString())
                    }
                }
                out.putStringArrayList("ids", ids)
                out.putStringArrayList("names", names)
                out.putStringArrayList("urls", urls)
                out.putStringArrayList("enabled", enabled)
                out.putStringArrayList("builtin", builtin)
                out.putStringArrayList("counts", counts)
                out.putStringArrayList("updated", updated)
            }
            METHOD_UPSERT_SUBSCRIPTION -> {
                val name = extras?.getString("name")?.trim() ?: return out
                val url = extras.getString("url")?.trim() ?: return out
                val isEnabled = extras.getBoolean("enabled", true)
                val cv = ContentValues().apply {
                    put("name", name)
                    put("url", url)
                    put("enabled", if (isEnabled) 1 else 0)
                    put("builtin", 0)
                }
                db.insertWithOnConflict("adblock_subscriptions", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
                out.putBoolean("ok", true)
            }
            METHOD_TOGGLE_SUBSCRIPTION -> {
                val id = extras?.getLong("id", -1L) ?: -1L
                val isEnabled = extras?.getBoolean("enabled", true) ?: true
                if (id > 0L) {
                    val cv = ContentValues().apply { put("enabled", if (isEnabled) 1 else 0) }
                    db.update("adblock_subscriptions", cv, "id = ?", arrayOf(id.toString()))
                }
                out.putBoolean("ok", true)
            }
            METHOD_UPDATE_SUBSCRIPTION_STATS -> {
                val id = extras?.getLong("id", -1L) ?: -1L
                val count = extras?.getInt("rule_count", 0) ?: 0
                if (id > 0L) {
                    val cv = ContentValues().apply {
                        put("rule_count", count)
                        put("last_updated_ms", System.currentTimeMillis())
                    }
                    db.update("adblock_subscriptions", cv, "id = ?", arrayOf(id.toString()))
                }
                out.putBoolean("ok", true)
            }
            METHOD_DELETE_SUBSCRIPTION -> {
                val id = extras?.getLong("id", -1L) ?: -1L
                if (id > 0L) {
                    db.delete("adblock_subscriptions", "id = ? AND builtin = 0", arrayOf(id.toString()))
                }
                out.putBoolean("ok", true)
            }
            METHOD_UPSERT_DOWNLOAD -> {
                val extId = extras?.getLong("external_id", 0L) ?: 0L
                val cv = ContentValues().apply {
                    put("external_id", extId)
                    put("filename", extras?.getString("filename") ?: "download")
                    put("url", extras?.getString("url") ?: "")
                    put("local_uri", extras?.getString("local_uri") ?: "")
                    put("mime_type", extras?.getString("mime_type") ?: "")
                    put("total_bytes", extras?.getLong("total_bytes", 0L) ?: 0L)
                    put("downloaded_bytes", extras?.getLong("downloaded_bytes", 0L) ?: 0L)
                    put("status", extras?.getInt("status", 0) ?: 0)
                    put("is_hls", if (extras?.getBoolean("is_hls", false) == true) 1 else 0)
                    put("created_ms", System.currentTimeMillis())
                }
                val updated = db.update("downloads", cv, "external_id = ?", arrayOf(extId.toString()))
                if (updated == 0) {
                    db.insert("downloads", null, cv)
                    db.execSQL("DELETE FROM downloads WHERE id NOT IN (SELECT id FROM downloads ORDER BY created_ms DESC LIMIT 300)")
                }
                out.putBoolean("ok", true)
            }
            METHOD_LOAD_DOWNLOADS -> {
                val extIds = ArrayList<String>()
                val names = ArrayList<String>()
                val urls = ArrayList<String>()
                val uris = ArrayList<String>()
                val mimes = ArrayList<String>()
                val totals = ArrayList<String>()
                val done = ArrayList<String>()
                val statuses = ArrayList<String>()
                val hlsFlags = ArrayList<String>()
                db.rawQuery(
                    "SELECT external_id, filename, url, local_uri, mime_type, total_bytes, downloaded_bytes, status, is_hls FROM downloads ORDER BY created_ms DESC LIMIT 200",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        extIds.add(c.getLong(0).toString())
                        names.add(c.getString(1))
                        urls.add(c.getString(2))
                        uris.add(c.getString(3))
                        mimes.add(c.getString(4))
                        totals.add(c.getLong(5).toString())
                        done.add(c.getLong(6).toString())
                        statuses.add(c.getInt(7).toString())
                        hlsFlags.add(c.getInt(8).toString())
                    }
                }
                out.putStringArrayList("external_ids", extIds)
                out.putStringArrayList("filenames", names)
                out.putStringArrayList("urls", urls)
                out.putStringArrayList("local_uris", uris)
                out.putStringArrayList("mime_types", mimes)
                out.putStringArrayList("total_bytes", totals)
                out.putStringArrayList("downloaded_bytes", done)
                out.putStringArrayList("statuses", statuses)
                out.putStringArrayList("is_hls", hlsFlags)
            }
            METHOD_DELETE_DOWNLOAD -> {
                val extId = extras?.getLong("external_id", 0L) ?: 0L
                db.delete("downloads", "external_id = ?", arrayOf(extId.toString()))
                out.putBoolean("ok", true)
            }
        }
        return out
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "vn.tp.yue.provider"
        val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY")

        const val METHOD_GET_SETTING = "get_setting"
        const val METHOD_SET_SETTING = "set_setting"
        const val METHOD_GET_ALL_SETTINGS = "get_all_settings"
        const val METHOD_GET_SITE_SETTING = "get_site_setting"
        const val METHOD_SET_SITE_SETTING = "set_site_setting"
        const val METHOD_RECORD_HISTORY = "record_history"
        const val METHOD_LOAD_HISTORY = "load_history"
        const val METHOD_CLEAR_HISTORY = "clear_history"
        const val METHOD_DELETE_HISTORY_ITEM = "delete_history_item"
        const val METHOD_TOGGLE_BOOKMARK = "toggle_bookmark"
        const val METHOD_SAVE_BOOKMARK = "save_bookmark"
        const val METHOD_DELETE_BOOKMARK = "delete_bookmark"
        const val METHOD_IS_BOOKMARKED = "is_bookmarked"
        const val METHOD_LOAD_BOOKMARKS = "load_bookmarks"
        const val METHOD_LOAD_SHORTCUTS = "load_shortcuts"
        const val METHOD_SAVE_SHORTCUT = "save_shortcut"
        const val METHOD_DELETE_SHORTCUT = "delete_shortcut"
        const val METHOD_SAVE_TABS = "save_tabs"
        const val METHOD_LOAD_TABS = "load_tabs"
        const val METHOD_INCOGNITO_FOREGROUND = "incognito_foreground"
        const val METHOD_LOAD_SUBSCRIPTIONS = "load_subscriptions"
        const val METHOD_UPSERT_SUBSCRIPTION = "upsert_subscription"
        const val METHOD_TOGGLE_SUBSCRIPTION = "toggle_subscription"
        const val METHOD_UPDATE_SUBSCRIPTION_STATS = "update_subscription_stats"
        const val METHOD_DELETE_SUBSCRIPTION = "delete_subscription"
        const val METHOD_UPSERT_DOWNLOAD = "upsert_download"
        const val METHOD_LOAD_DOWNLOADS = "load_downloads"
        const val METHOD_DELETE_DOWNLOAD = "delete_download"
    }
}
