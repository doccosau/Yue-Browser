package vn.tp.yue.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.userscripts.YueUserscriptEngine

/**
 * Portable Backup/Restore (.json) & Netscape Bookmarks (.html) import/export via Android SAF.
 * Never exports plain passwords; credentials remain sealed in hardware KeyStore.
 */
object YueBackupManager {

    fun exportBackupJson(ctx: Context, uri: Uri): Boolean = runCatching {
        val root = JSONObject()
        root.put("format", "yue_backup_v1")
        root.put("exported_ms", System.currentTimeMillis())

        val settingsObj = JSONObject()
        for ((k, v) in YuePrefsClient.getAllSettings(ctx)) {
            settingsObj.put(k, v)
        }
        root.put("settings", settingsObj)

        val bmArr = JSONArray()
        for (bm in YuePrefsClient.loadBookmarks(ctx)) {
            bmArr.put(JSONObject().apply {
                put("url", bm.url)
                put("title", bm.title)
            })
        }
        root.put("bookmarks", bmArr)

        val scArr = JSONArray()
        for (sc in YuePrefsClient.loadShortcuts(ctx)) {
            scArr.put(JSONObject().apply {
                put("title", sc.title)
                put("url", sc.url)
            })
        }
        root.put("shortcuts", scArr)

        val siteArr = JSONArray()
        for (rec in YuePrefsClient.loadAllSiteSettings(ctx)) {
            siteArr.put(JSONObject().apply {
                put("host", rec.host)
                put("shields_disabled", rec.setting.shieldsDisabled)
                put("custom_ua", rec.setting.customUa)
                put("allow_external_app", rec.setting.allowExternalApp)
                put("block_js", rec.setting.blockJs)
                put("allow_popups", rec.setting.allowPopups)
                put("remember_desktop", rec.setting.rememberDesktop)
                put("allow_location", rec.setting.allowLocation)
            })
        }
        root.put("site_settings", siteArr)

        val subArr = JSONArray()
        for (s in YuePrefsClient.loadSubscriptions(ctx)) {
            if (!s.builtin) {
                subArr.put(JSONObject().apply {
                    put("name", s.name)
                    put("url", s.url)
                    put("enabled", s.enabled)
                })
            }
        }
        root.put("custom_subscriptions", subArr)

        val extArr = JSONArray()
        for (u in YuePrefsClient.loadUserscripts(ctx)) {
            extArr.put(JSONObject().apply {
                put("name", u.name)
                put("version", u.version)
                put("description", u.description)
                put("match_rules", u.matchRules)
                put("include_rules", u.includeRules)
                put("exclude_rules", u.excludeRules)
                put("run_at", u.runAt)
                put("code", u.code)
                put("source_url", u.sourceUrl)
                put("enabled", u.enabled)
                put("namespace", u.namespace)
                put("author", u.author)
                put("update_url", u.updateUrl)
                put("meta_json", u.metaJson)
            })
        }
        root.put("extensions", extArr)
        root.put("custom_rules", vn.tp.yue.shields.ShieldsManager.readCustomRules(ctx))

        ctx.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { w ->
            w.write(root.toString(2))
        } ?: return@runCatching false
        true
    }.getOrDefault(false)

    suspend fun importBackupJson(ctx: Context, uri: Uri): Pair<Boolean, Int> = withContext(Dispatchers.IO) {
        val raw = runCatching {
            ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        }.getOrDefault("")
        if (raw.isBlank()) return@withContext false to 0
        runCatching {
            val root = JSONObject(raw)
            if (!root.optString("format", "").startsWith("yue_backup")) return@withContext false to 0
            var count = 0

            val skippedKeys = setOf(
                YuePrefsClient.KEY_NTP_WALLPAPER,
                YuePrefsClient.KEY_SHIELDS_SNAPSHOT_VER
            )
            val settingsObj = root.optJSONObject("settings")
            if (settingsObj != null) {
                val keys = settingsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k in skippedKeys) continue
                    YuePrefsClient.putString(ctx, k, settingsObj.optString(k, ""))
                    count++
                }
            }
            val bmArr = root.optJSONArray("bookmarks")
            if (bmArr != null) {
                for (i in 0 until bmArr.length()) {
                    val o = bmArr.optJSONObject(i) ?: continue
                    val u = o.optString("url", "")
                    if (u.startsWith("http://") || u.startsWith("https://")) {
                        YuePrefsClient.saveBookmark(ctx, u, u, o.optString("title", u))
                        count++
                    }
                }
            }
            val scArr = root.optJSONArray("shortcuts")
            if (scArr != null && scArr.length() > 0) {
                val existingUrls = YuePrefsClient.loadShortcuts(ctx).map { it.url }.toSet()
                for (i in 0 until scArr.length()) {
                    val o = scArr.optJSONObject(i) ?: continue
                    val u = o.optString("url", "")
                    if (u.isNotEmpty() && u !in existingUrls) {
                        YuePrefsClient.saveShortcut(ctx, 0L, o.optString("title", u), u)
                        count++
                    }
                }
            }
            val siteArr = root.optJSONArray("site_settings")
            if (siteArr != null) {
                for (i in 0 until siteArr.length()) {
                    val o = siteArr.optJSONObject(i) ?: continue
                    val host = o.optString("host", "")
                    if (host.isEmpty()) continue
                    YuePrefsClient.setSiteShieldsDisabled(ctx, host, o.optBoolean("shields_disabled", false))
                    val ua = o.optString("custom_ua", "")
                    if (ua.isNotEmpty()) YuePrefsClient.setSiteCustomUa(ctx, host, ua)
                    YuePrefsClient.setSiteExternalAppPolicy(ctx, host, o.optInt("allow_external_app", 0))
                    YuePrefsClient.setSiteBlockJs(ctx, host, o.optInt("block_js", 0))
                    YuePrefsClient.setSiteAllowPopups(ctx, host, o.optInt("allow_popups", 0))
                    YuePrefsClient.setSiteRememberDesktop(ctx, host, o.optInt("remember_desktop", 0))
                    YuePrefsClient.setSiteAllowLocation(ctx, host, o.optInt("allow_location", 0))
                    count++
                }
            }
            val subArr = root.optJSONArray("custom_subscriptions")
            if (subArr != null) {
                for (i in 0 until subArr.length()) {
                    val o = subArr.optJSONObject(i) ?: continue
                    val u = o.optString("url", "")
                    if (u.startsWith("https://") || u.startsWith("http://")) {
                        YuePrefsClient.upsertSubscription(ctx, o.optString("name", u), u, o.optBoolean("enabled", true))
                        count++
                    }
                }
            }
            val extArr = root.optJSONArray("extensions")
            if (extArr != null) {
                val existingScripts = YuePrefsClient.loadUserscripts(ctx)
                val contentKeys = existingScripts.map { "${it.name}|${it.code.hashCode()}|${it.code}" }.toHashSet()
                for (i in 0 until extArr.length()) {
                    val o = extArr.optJSONObject(i) ?: continue
                    val code = o.optString("code", "")
                    if (code.isNotBlank()) {
                        val srcUrl = o.optString("source_url", "")
                        val meta = YueNative.parseUserscriptMeta(code)
                            ?: YueNative.UserscriptMeta(
                                name = o.optString("name", "Script"),
                                version = o.optString("version", "1.0"),
                                description = o.optString("description", ""),
                                runAtStart = o.optString("run_at", "document-end") == "document-start",
                                matches = o.optString("match_rules", "*://*/*"),
                                includes = o.optString("include_rules", ""),
                                excludes = o.optString("exclude_rules", ""),
                                runAt = o.optString("run_at", "document-end"),
                                namespace = o.optString("namespace", ""),
                                author = o.optString("author", ""),
                                updateUrl = o.optString("update_url", "")
                            )
                        val name = o.optString("name", meta.name).ifBlank { meta.name }
                        val cKey = "$name|${code.hashCode()}|$code"
                        val matched = vn.tp.yue.userscripts.UserscriptAssetStore.findMatchingInstalledScript(
                            existingScripts,
                            meta,
                            srcUrl
                        )
                        val existingId = matched?.id ?: 0L
                        if (existingId == 0L && cKey in contentKeys) continue
                        val deps = vn.tp.yue.userscripts.UserscriptAssetStore.prepareAndCacheDependencies(ctx, meta)
                        val savedMetaJson = o.optString("meta_json", "").takeIf { it.startsWith("{") && it != "{}" }
                            ?: deps.metaJson
                        YuePrefsClient.saveUserscript(
                            ctx,
                            YuePrefsClient.UserscriptEntry(
                                id = existingId,
                                name = name,
                                version = o.optString("version", meta.version),
                                description = o.optString("description", meta.description),
                                matchRules = o.optString("match_rules", meta.matches.ifBlank { "*://*/*" }),
                                includeRules = o.optString("include_rules", meta.includes),
                                excludeRules = o.optString("exclude_rules", meta.excludes),
                                runAt = o.optString("run_at", meta.runAt),
                                code = code,
                                sourceUrl = srcUrl,
                                enabled = o.optBoolean("enabled", true),
                                namespace = o.optString("namespace", meta.namespace),
                                author = o.optString("author", meta.author),
                                updateUrl = o.optString("update_url", meta.updateUrl),
                                metaJson = savedMetaJson
                            )
                        )
                        contentKeys.add(cKey)
                        count++
                    }
                }
                YueUserscriptEngine.invalidate()
            }
            val customRules = root.optString("custom_rules", "")
            if (customRules.isNotBlank()) {
                vn.tp.yue.shields.ShieldsManager.saveCustomRulesAndRebuild(ctx, customRules)
                count++
            }
            true to count
        }.getOrDefault(false to 0)
    }

    fun exportBookmarksHtml(ctx: Context, uri: Uri): Boolean = runCatching {
        val list = YuePrefsClient.loadBookmarks(ctx)
        val html = buildString {
            append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
            append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
            append("<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
            for (bm in list) {
                append("    <DT><A HREF=\"").append(escapeHtml(bm.url)).append("\">")
                append(escapeHtml(bm.title.ifBlank { bm.url })).append("</A>\n")
            }
            append("</DL><p>\n")
        }
        ctx.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(html) }
            ?: return@runCatching false
        true
    }.getOrDefault(false)

    fun importBookmarksHtml(ctx: Context, uri: Uri): Int {
        val raw = runCatching {
            ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        }.getOrDefault("")
        if (raw.isBlank()) return 0
        val regex = Regex("<A\\s+[^>]*HREF\\s*=\\s*\"([^\"]+)\"[^>]*>(.*?)</A>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        var imported = 0
        for (m in regex.findAll(raw)) {
            val href = unescapeHtml(m.groupValues[1].trim())
            val title = unescapeHtml(m.groupValues[2].replace(Regex("<[^>]+>"), "").trim())
            if (href.startsWith("http://") || href.startsWith("https://")) {
                YuePrefsClient.saveBookmark(ctx, href, href, title.ifBlank { href })
                imported++
            }
        }
        return imported
    }

    private fun escapeHtml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun unescapeHtml(s: String): String = s
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
}
