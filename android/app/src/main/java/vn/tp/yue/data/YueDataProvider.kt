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
                    "SELECT shields_disabled, custom_ua, allow_external_app, block_js, allow_popups, remember_desktop, allow_location FROM site_settings WHERE host = ?",
                    arrayOf(host)
                ).use { c ->
                    if (c.moveToFirst()) {
                        out.putBoolean("shields_disabled", c.getInt(0) != 0)
                        out.putString("custom_ua", c.getString(1) ?: "")
                        out.putInt("allow_external_app", c.getInt(2))
                        out.putInt("block_js", c.getInt(3))
                        out.putInt("allow_popups", c.getInt(4))
                        out.putInt("remember_desktop", c.getInt(5))
                        out.putInt("allow_location", c.getInt(6))
                    }
                }
            }
            METHOD_SET_SITE_SETTING -> {
                val host = (arg ?: "").lowercase()
                if (host.isEmpty()) return out
                var shieldsDisabled = false
                var customUa = ""
                var allowExt = 0
                var blockJs = 0
                var allowPopups = 0
                var rememberDesktop = 0
                var allowLocation = 0
                db.rawQuery(
                    "SELECT shields_disabled, custom_ua, allow_external_app, block_js, allow_popups, remember_desktop, allow_location FROM site_settings WHERE host = ?",
                    arrayOf(host)
                ).use { c ->
                    if (c.moveToFirst()) {
                        shieldsDisabled = c.getInt(0) != 0
                        customUa = c.getString(1) ?: ""
                        allowExt = c.getInt(2)
                        blockJs = c.getInt(3)
                        allowPopups = c.getInt(4)
                        rememberDesktop = c.getInt(5)
                        allowLocation = c.getInt(6)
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
                    if (extras.containsKey("block_js")) {
                        blockJs = extras.getInt("block_js")
                    }
                    if (extras.containsKey("allow_popups")) {
                        allowPopups = extras.getInt("allow_popups")
                    }
                    if (extras.containsKey("remember_desktop")) {
                        rememberDesktop = extras.getInt("remember_desktop")
                    }
                    if (extras.containsKey("allow_location")) {
                        allowLocation = extras.getInt("allow_location")
                    }
                }
                val cv = ContentValues().apply {
                    put("host", host)
                    put("shields_disabled", if (shieldsDisabled) 1 else 0)
                    put("custom_ua", customUa)
                    put("allow_external_app", allowExt)
                    put("block_js", blockJs)
                    put("allow_popups", allowPopups)
                    put("remember_desktop", rememberDesktop)
                    put("allow_location", allowLocation)
                }
                db.insertWithOnConflict("site_settings", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
                out.putBoolean("ok", true)
            }
            METHOD_LOAD_ALL_SITE_SETTINGS -> {
                val hosts = ArrayList<String>()
                val shields = ArrayList<String>()
                val uas = ArrayList<String>()
                val exts = ArrayList<String>()
                val blockJss = ArrayList<String>()
                val popups = ArrayList<String>()
                val desktops = ArrayList<String>()
                val locs = ArrayList<String>()
                db.rawQuery(
                    "SELECT host, shields_disabled, custom_ua, allow_external_app, block_js, allow_popups, remember_desktop, allow_location FROM site_settings ORDER BY host ASC",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        hosts.add(c.getString(0))
                        shields.add(c.getInt(1).toString())
                        uas.add(c.getString(2) ?: "")
                        exts.add(c.getInt(3).toString())
                        blockJss.add(c.getInt(4).toString())
                        popups.add(c.getInt(5).toString())
                        desktops.add(c.getInt(6).toString())
                        locs.add(c.getInt(7).toString())
                    }
                }
                out.putStringArrayList("hosts", hosts)
                out.putStringArrayList("shields", shields)
                out.putStringArrayList("uas", uas)
                out.putStringArrayList("exts", exts)
                out.putStringArrayList("block_jss", blockJss)
                out.putStringArrayList("popups", popups)
                out.putStringArrayList("desktops", desktops)
                out.putStringArrayList("locs", locs)
            }
            METHOD_DELETE_SITE_SETTING -> {
                if (arg.isNullOrEmpty()) {
                    db.delete("site_settings", null, null)
                } else {
                    db.delete("site_settings", "host = ?", arrayOf(arg.lowercase()))
                }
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
                val rows = db.delete("bookmarks", "url = ?", arrayOf(url))
                out.putBoolean("ok", rows > 0)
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
                val ok = if (id > 0L) {
                    val cv = ContentValues().apply {
                        put("title", title)
                        put("url", url)
                    }
                    db.update("shortcuts", cv, "id = ?", arrayOf(id.toString())) > 0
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
                    db.insert("shortcuts", null, cv) >= 0L
                }
                out.putBoolean("ok", ok)
            }
            METHOD_DELETE_SHORTCUT -> {
                val id = extras?.getLong("id", -1L) ?: -1L
                val rows = if (id > 0L) db.delete("shortcuts", "id = ?", arrayOf(id.toString())) else 0
                out.putBoolean("ok", rows > 0)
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
                var existingId = -1L
                db.rawQuery("SELECT id FROM adblock_subscriptions WHERE url = ?", arrayOf(url)).use { c ->
                    if (c.moveToFirst()) existingId = c.getLong(0)
                }
                if (existingId > 0L) {
                    val cv = ContentValues().apply {
                        put("name", name)
                        put("enabled", if (isEnabled) 1 else 0)
                    }
                    db.update("adblock_subscriptions", cv, "id = ?", arrayOf(existingId.toString()))
                } else {
                    val cv = ContentValues().apply {
                        put("name", name)
                        put("url", url)
                        put("enabled", if (isEnabled) 1 else 0)
                        put("builtin", 0)
                    }
                    db.insert("adblock_subscriptions", null, cv)
                }
                out.putBoolean("ok", true)
            }
            METHOD_TOGGLE_SUBSCRIPTION -> {
                val id = extras?.getLong("id", -1L) ?: -1L
                val isEnabled = extras?.getBoolean("enabled", true) ?: true
                val rows = if (id > 0L) {
                    val cv = ContentValues().apply { put("enabled", if (isEnabled) 1 else 0) }
                    db.update("adblock_subscriptions", cv, "id = ?", arrayOf(id.toString()))
                } else 0
                out.putBoolean("ok", rows > 0)
            }
            METHOD_UPDATE_SUBSCRIPTION_STATS -> {
                val id = extras?.getLong("id", -1L) ?: -1L
                val count = extras?.getInt("rule_count", 0) ?: 0
                val rows = if (id > 0L) {
                    val cv = ContentValues().apply {
                        put("rule_count", count)
                        put("last_updated_ms", System.currentTimeMillis())
                    }
                    db.update("adblock_subscriptions", cv, "id = ?", arrayOf(id.toString()))
                } else 0
                out.putBoolean("ok", rows > 0)
            }
            METHOD_DELETE_SUBSCRIPTION -> {
                val id = extras?.getLong("id", -1L) ?: -1L
                val rows = if (id > 0L) {
                    db.delete("adblock_subscriptions", "id = ? AND builtin = 0", arrayOf(id.toString()))
                } else 0
                out.putBoolean("ok", rows > 0)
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
                    put("referer_url", extras?.getString("referer_url") ?: "")
                    put("part_path", extras?.getString("part_path") ?: "")
                }
                val updated = db.update("downloads", cv, "external_id = ?", arrayOf(extId.toString()))
                if (updated == 0) {
                    cv.put("created_ms", System.currentTimeMillis())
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
                val referers = ArrayList<String>()
                val partPaths = ArrayList<String>()
                db.rawQuery(
                    "SELECT external_id, filename, url, local_uri, mime_type, total_bytes, downloaded_bytes, status, is_hls, referer_url, part_path FROM downloads ORDER BY created_ms DESC LIMIT 200",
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
                        referers.add(c.getString(9))
                        partPaths.add(c.getString(10))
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
                out.putStringArrayList("referer_urls", referers)
                out.putStringArrayList("part_paths", partPaths)
            }
            METHOD_DELETE_DOWNLOAD -> {
                val extId = extras?.getLong("external_id", 0L) ?: 0L
                val rows = db.delete("downloads", "external_id = ?", arrayOf(extId.toString()))
                out.putBoolean("ok", rows > 0)
            }
            METHOD_LOAD_USERSCRIPTS -> {
                val ids = ArrayList<String>()
                val names = ArrayList<String>()
                val versions = ArrayList<String>()
                val descs = ArrayList<String>()
                val matches = ArrayList<String>()
                val includes = ArrayList<String>()
                val excludes = ArrayList<String>()
                val runAts = ArrayList<String>()
                val codes = ArrayList<String>()
                val sources = ArrayList<String>()
                val enableds = ArrayList<String>()
                val updateds = ArrayList<String>()
                val namespaces = ArrayList<String>()
                val authors = ArrayList<String>()
                val updateUrls = ArrayList<String>()
                val metaJsons = ArrayList<String>()
                val afterId = extras?.getLong("after_id", Long.MAX_VALUE) ?: Long.MAX_VALUE
                val limit = extras?.getInt("limit", 0) ?: 0
                val sql = if (limit > 0) {
                    "SELECT id, name, version, description, match_rules, include_rules, exclude_rules, run_at, code, source_url, enabled, updated_ms, namespace, author, update_url, meta_json FROM userscripts WHERE id < ? ORDER BY id DESC LIMIT ?"
                } else {
                    "SELECT id, name, version, description, match_rules, include_rules, exclude_rules, run_at, code, source_url, enabled, updated_ms, namespace, author, update_url, meta_json FROM userscripts ORDER BY id DESC"
                }
                val args = if (limit > 0) arrayOf(afterId.toString(), limit.toString()) else null
                db.rawQuery(sql, args).use { c ->
                    while (c.moveToNext()) {
                        ids.add(c.getLong(0).toString())
                        names.add(c.getString(1))
                        versions.add(c.getString(2))
                        descs.add(c.getString(3))
                        matches.add(c.getString(4))
                        includes.add(c.getString(5))
                        excludes.add(c.getString(6))
                        runAts.add(c.getString(7))
                        codes.add(c.getString(8))
                        sources.add(c.getString(9))
                        enableds.add(c.getInt(10).toString())
                        updateds.add(c.getLong(11).toString())
                        namespaces.add(c.getString(12) ?: "")
                        authors.add(c.getString(13) ?: "")
                        updateUrls.add(c.getString(14) ?: "")
                        metaJsons.add(c.getString(15) ?: "{}")
                    }
                }
                out.putStringArrayList("ids", ids)
                out.putStringArrayList("names", names)
                out.putStringArrayList("versions", versions)
                out.putStringArrayList("descriptions", descs)
                out.putStringArrayList("match_rules", matches)
                out.putStringArrayList("include_rules", includes)
                out.putStringArrayList("exclude_rules", excludes)
                out.putStringArrayList("run_ats", runAts)
                out.putStringArrayList("codes", codes)
                out.putStringArrayList("source_urls", sources)
                out.putStringArrayList("enableds", enableds)
                out.putStringArrayList("updated_mss", updateds)
                out.putStringArrayList("namespaces", namespaces)
                out.putStringArrayList("authors", authors)
                out.putStringArrayList("update_urls", updateUrls)
                out.putStringArrayList("meta_jsons", metaJsons)
            }
            METHOD_SAVE_USERSCRIPT -> {
                val id = extras?.getLong("id", 0L) ?: 0L
                val name = extras?.getString("name") ?: "Script"
                val cv = ContentValues().apply {
                    put("name", name)
                    put("version", extras?.getString("version") ?: "1.0")
                    put("description", extras?.getString("description") ?: "")
                    put("match_rules", extras?.getString("match_rules") ?: "")
                    put("include_rules", extras?.getString("include_rules") ?: "")
                    put("exclude_rules", extras?.getString("exclude_rules") ?: "")
                    put("run_at", extras?.getString("run_at") ?: "document-end")
                    put("code", extras?.getString("code") ?: "")
                    put("source_url", extras?.getString("source_url") ?: "")
                    put("enabled", if (extras?.getBoolean("enabled", true) != false) 1 else 0)
                    put("updated_ms", System.currentTimeMillis())
                    put("namespace", extras?.getString("namespace") ?: "")
                    put("author", extras?.getString("author") ?: "")
                    put("update_url", extras?.getString("update_url") ?: "")
                    put("meta_json", extras?.getString("meta_json") ?: "{}")
                }
                val newId = if (id > 0L) {
                    val rows = db.update("userscripts", cv, "id = ?", arrayOf(id.toString()))
                    if (rows > 0) id else -1L
                } else {
                    db.insert("userscripts", null, cv)
                }
                out.putLong("id", newId)
                out.putBoolean("ok", newId >= 0L)
            }
            METHOD_TOGGLE_USERSCRIPT -> {
                val id = extras?.getLong("id", 0L) ?: 0L
                val enabled = if (extras?.getBoolean("enabled", true) == true) 1 else 0
                val cv = ContentValues().apply { put("enabled", enabled) }
                val rows = db.update("userscripts", cv, "id = ?", arrayOf(id.toString()))
                out.putBoolean("ok", rows > 0)
            }
            METHOD_DELETE_USERSCRIPT -> {
                val id = extras?.getLong("id", 0L) ?: 0L
                val rows = db.delete("userscripts", "id = ?", arrayOf(id.toString()))
                out.putBoolean("ok", rows > 0)
            }
            METHOD_LOAD_CREDENTIALS -> {
                val hostFilter = (arg ?: "").lowercase()
                val ids = ArrayList<String>()
                val hosts = ArrayList<String>()
                val usernames = ArrayList<String>()
                val passwordEncs = ArrayList<String>()
                val updateds = ArrayList<String>()
                val sql = if (hostFilter.isNotEmpty()) {
                    "SELECT id, host, username, password_enc, updated_ms FROM credentials WHERE host = ? ORDER BY updated_ms DESC"
                } else {
                    "SELECT id, host, username, password_enc, updated_ms FROM credentials ORDER BY host ASC, updated_ms DESC"
                }
                val args = if (hostFilter.isNotEmpty()) arrayOf(hostFilter) else null
                db.rawQuery(sql, args).use { c ->
                    while (c.moveToNext()) {
                        ids.add(c.getLong(0).toString())
                        hosts.add(c.getString(1))
                        usernames.add(c.getString(2))
                        passwordEncs.add(c.getString(3))
                        updateds.add(c.getLong(4).toString())
                    }
                }
                out.putStringArrayList("ids", ids)
                out.putStringArrayList("hosts", hosts)
                out.putStringArrayList("usernames", usernames)
                out.putStringArrayList("password_encs", passwordEncs)
                out.putStringArrayList("updated_mss", updateds)
            }
            METHOD_SAVE_CREDENTIAL -> {
                val host = (extras?.getString("host") ?: "").lowercase()
                val username = extras?.getString("username") ?: ""
                val passwordEnc = extras?.getString("password_enc") ?: ""
                if (host.isNotEmpty() && username.isNotEmpty() && passwordEnc.isNotEmpty()) {
                    val cv = ContentValues().apply {
                        put("host", host)
                        put("username", username)
                        put("password_enc", passwordEnc)
                        put("updated_ms", System.currentTimeMillis())
                    }
                    db.insertWithOnConflict("credentials", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
                    out.putBoolean("ok", true)
                }
            }
            METHOD_DELETE_CREDENTIAL -> {
                val id = extras?.getLong("id", 0L) ?: 0L
                val rows = db.delete("credentials", "id = ?", arrayOf(id.toString()))
                out.putBoolean("ok", rows > 0)
            }
            METHOD_CLEAR_CREDENTIALS -> {
                db.delete("credentials", null, null)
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
        const val METHOD_LOAD_ALL_SITE_SETTINGS = "load_all_site_settings"
        const val METHOD_DELETE_SITE_SETTING = "delete_site_setting"
        const val METHOD_LOAD_USERSCRIPTS = "load_userscripts"
        const val METHOD_SAVE_USERSCRIPT = "save_userscript"
        const val METHOD_TOGGLE_USERSCRIPT = "toggle_userscript"
        const val METHOD_DELETE_USERSCRIPT = "delete_userscript"
        const val METHOD_LOAD_CREDENTIALS = "load_credentials"
        const val METHOD_SAVE_CREDENTIAL = "save_credential"
        const val METHOD_DELETE_CREDENTIAL = "delete_credential"
        const val METHOD_CLEAR_CREDENTIALS = "clear_credentials"
    }
}
