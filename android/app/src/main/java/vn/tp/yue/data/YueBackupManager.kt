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
                if (bm.folder.isNotEmpty()) put("folder", bm.folder)
                if (bm.favorite) put("favorite", true)
                if (bm.readLater) put("readLater", true)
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
        val macroArr = JSONArray()
        for (m in vn.tp.yue.ai.YueAgentMacros.listCustom(ctx)) {
            macroArr.put(JSONObject().apply {
                put("id", m.id)
                put("name", m.name)
                put("steps", JSONArray(m.steps))
            })
        }
        root.put("custom_macros", macroArr)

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
                        YuePrefsClient.saveBookmark(
                            ctx, u, u, o.optString("title", u),
                            folder = o.optString("folder", "").takeIf { it.isNotEmpty() },
                            favorite = o.optBoolean("favorite", false)
                        )
                        if (o.optBoolean("favorite", false)) YuePrefsClient.setBookmarkMeta(ctx, u, favorite = true)
                        if (o.optBoolean("readLater", false)) YuePrefsClient.setBookmarkMeta(ctx, u, readLater = true)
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
            val macroArr = root.optJSONArray("custom_macros")
            if (macroArr != null) {
                for (i in 0 until macroArr.length()) {
                    val o = macroArr.optJSONObject(i) ?: continue
                    val name = o.optString("name", "").trim()
                    val stepsArr = o.optJSONArray("steps") ?: continue
                    val steps = buildList {
                        for (j in 0 until stepsArr.length()) {
                            val s = stepsArr.optString(j).trim()
                            if (s.isNotEmpty()) add(s)
                        }
                    }
                    if (name.isNotEmpty() && steps.isNotEmpty()) {
                        vn.tp.yue.ai.YueAgentMacros.saveCustom(ctx, name, steps)
                        count++
                    }
                }
            }
            true to count
        }.getOrDefault(false to 0)
    }

    /**
     * Netscape bookmark file, the format every browser reads. Favorites go in the toolbar folder
     * (Chrome's "Bookmarks bar"), each Yue folder becomes an H3 folder.
     */
    fun exportBookmarksHtml(ctx: Context, uri: Uri): Boolean = runCatching {
        val list = YuePrefsClient.loadBookmarks(ctx)
        val html = buildString {
            append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
            append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
            append("<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
            fun link(bm: YuePrefsClient.BookmarkEntry, indent: String) {
                append(indent).append("<DT><A HREF=\"").append(escapeHtml(bm.url)).append("\">")
                append(escapeHtml(bm.title.ifBlank { bm.url })).append("</A>\n")
            }
            fun group(items: List<YuePrefsClient.BookmarkEntry>, indent: String) {
                for ((folder, inFolder) in items.filter { it.folder.isNotEmpty() }.groupBy { it.folder }) {
                    append(indent).append("<DT><H3>").append(escapeHtml(folder)).append("</H3>\n")
                    append(indent).append("<DL><p>\n")
                    inFolder.forEach { link(it, "$indent    ") }
                    append(indent).append("</DL><p>\n")
                }
                items.filter { it.folder.isEmpty() }.forEach { link(it, indent) }
            }
            val favs = list.filter { it.favorite }
            if (favs.isNotEmpty()) {
                append("    <DT><H3 PERSONAL_TOOLBAR_FOLDER=\"true\">Favorites</H3>\n    <DL><p>\n")
                group(favs, "        ")
                append("    </DL><p>\n")
            }
            group(list.filter { !it.favorite }, "    ")
            append("</DL><p>\n")
        }
        ctx.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(html) }
            ?: return@runCatching false
        true
    }.getOrDefault(false)

    /**
     * Reads Chrome, Firefox, Edge and Yue bookmark files. Links in the toolbar folder become
     * favorites; a link takes the name of the closest folder around it (Yue folders are flat).
     */
    fun importBookmarksHtml(ctx: Context, uri: Uri): Int {
        val raw = runCatching {
            ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        }.getOrDefault("")
        if (raw.isBlank()) return 0
        val token = Regex(
            "<H3([^>]*)>(.*?)</H3>|<A\\s+([^>]*)>(.*?)</A>|<DL\\b[^>]*>|</DL\\s*>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val hrefRe = Regex("HREF\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
        data class Level(val name: String, val toolbar: Boolean)
        val stack = ArrayList<Level?>()
        var pending: Level? = null
        var imported = 0
        for (m in token.findAll(raw)) {
            val t = m.value
            when {
                t.startsWith("<H3", ignoreCase = true) -> {
                    val attrs = m.groupValues[1]
                    val name = unescapeHtml(m.groupValues[2].replace(Regex("<[^>]+>"), "").trim())
                    pending = Level(name, attrs.contains("PERSONAL_TOOLBAR_FOLDER", ignoreCase = true))
                }
                t.startsWith("<DL", ignoreCase = true) -> {
                    stack.add(pending)
                    pending = null
                }
                t.startsWith("</DL", ignoreCase = true) -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                else -> {
                    val href = unescapeHtml(hrefRe.find(m.groupValues[3])?.groupValues?.get(1)?.trim().orEmpty())
                    if (!href.startsWith("http://") && !href.startsWith("https://")) continue
                    val title = unescapeHtml(m.groupValues[4].replace(Regex("<[^>]+>"), "").trim())
                    val levels = stack.filterNotNull()
                    val favorite = levels.any { it.toolbar }
                    val folder = levels.lastOrNull { !it.toolbar }?.name.orEmpty()
                    YuePrefsClient.saveBookmark(ctx, href, href, title.ifBlank { href }, folder = folder.ifEmpty { null }, favorite = favorite)
                    if (favorite) YuePrefsClient.setBookmarkMeta(ctx, href, favorite = true)
                    imported++
                }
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
