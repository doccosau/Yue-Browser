package vn.tp.yue.userscripts

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueSheets
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueIllustrations
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * 100% Native Yue UI Extensions Store powered by the isolated Yue Hub Cloudflare Worker
 * (`https://yue-hub-worker.tichphong.workers.dev`) with 6h disk cache, GitHub remote search,
 * and 1-tap `.user.js` installation.
 */
class YueExtensionsStoreActivity : Activity() {

    private data class CatalogItem(
        val id: String,
        val name: String,
        val version: String,
        val description: String,
        val author: String,
        val stars: Int,
        val match: String,
        val codeUrl: String,
        val homeUrl: String,
        val repoFullName: String,
        val defaultBranch: String
    )

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var palette: YueTheme.Palette
    private lateinit var rootCol: LinearLayout
    private lateinit var discoverSearchEt: EditText
    private lateinit var discoverListCol: LinearLayout

    private var catalogItems: List<CatalogItem> = emptyList()
    private var searchQuery: String = ""
    private var isFetchingCatalog: Boolean = false
    private var lastLoadedWasRemote: Boolean = false
    private var catalogJob: Job? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)

        rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        WindowInsetsControllerCompat.applySystemInsets(rootCol, applyTop = true, applyBottom = true)

        val reloadBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.reload)
            setImageDrawable(YueIcons.stroke(this@YueExtensionsStoreActivity, YueIcons.RELOAD, palette.textPrimary, 19f))
            background = YueTheme.ripple(this@YueExtensionsStoreActivity, Color.TRANSPARENT, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueExtensionsStoreActivity, 44f), YueTheme.dp(this@YueExtensionsStoreActivity, 44f))
            setOnClickListener {
                val q = discoverSearchEt.text?.toString()?.trim().orEmpty()
                loadCatalog(forceRefresh = true, remoteQuery = q)
            }
        }
        val urlInstallBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.extensions_install_url)
            setImageDrawable(YueIcons.stroke(this@YueExtensionsStoreActivity, YueIcons.PLUS, palette.accent, 21f))
            background = YueTheme.ripple(this@YueExtensionsStoreActivity, palette.accentSoft, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueExtensionsStoreActivity, 44f), YueTheme.dp(this@YueExtensionsStoreActivity, 44f)).apply {
                marginStart = YueTheme.dp(this@YueExtensionsStoreActivity, 4f)
            }
            setOnClickListener { promptManualUrlInstall() }
        }
        rootCol.addView(YueTheme.buildPageHeader(
            this,
            palette,
            getString(R.string.extensions_store_title),
            { finish() },
            listOf(reloadBtn, urlInstallBtn)
        ))

        val (searchRow, et) = YueTheme.buildSearchBar(this, palette, getString(R.string.extensions_search_hint)) { q ->
            searchQuery = q
            if (q.isBlank() && lastLoadedWasRemote) {
                loadCatalog(forceRefresh = false, remoteQuery = "")
            } else {
                renderDiscoverList()
            }
        }
        et.imeOptions = EditorInfo.IME_ACTION_SEARCH
        et.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val q = et.text?.toString()?.trim().orEmpty()
                if (q.isNotEmpty()) {
                    loadCatalog(forceRefresh = true, remoteQuery = q)
                } else {
                    renderDiscoverList()
                }
                true
            } else false
        }
        discoverSearchEt = et
        rootCol.addView(searchRow)

        rootCol.addView(YueTheme.text(this, getString(R.string.extensions_store_discover_hint), 12f, palette.textSecondary).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(YueTheme.dp(this@YueExtensionsStoreActivity, 20f), 0,
                YueTheme.dp(this@YueExtensionsStoreActivity, 20f), YueTheme.dp(this@YueExtensionsStoreActivity, 8f))
        })

        discoverListCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YueExtensionsStoreActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YueExtensionsStoreActivity, 4f), hPad, YueTheme.dp(this@YueExtensionsStoreActivity, 24f))
        }
        rootCol.addView(YueTheme.createScrollView(this, discoverListCol, maxWidthDp = 680f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(rootCol)
        loadCatalog(forceRefresh = false, remoteQuery = "")
    }

    private fun loadCatalog(forceRefresh: Boolean, remoteQuery: String) {
        catalogJob?.cancel()
        isFetchingCatalog = true
        lastLoadedWasRemote = remoteQuery.isNotBlank()
        renderDiscoverLoading()

        catalogJob = activityScope.launch {
            val cacheFile = File(cacheDir, "ext_store_catalog_v3.json")
            val useCache = !forceRefresh && remoteQuery.isEmpty() && cacheFile.isFile &&
                (System.currentTimeMillis() - cacheFile.lastModified() < CACHE_TTL_MS)

            val loaded = withContext(Dispatchers.IO) {
                if (useCache) {
                    runCatching { parseCachedPayload(cacheFile.readText(Charsets.UTF_8)) }.getOrNull()
                        ?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
                }
                val fromWorker = if (remoteQuery.isEmpty()) {
                    fetchFromWorker(DEFAULT_WORKER_URL)
                } else emptyList()
                val items = if (fromWorker.isNotEmpty()) {
                    fromWorker
                } else {
                    fetchFromGitHubSearch(remoteQuery)
                }
                if (items.isNotEmpty() && remoteQuery.isEmpty()) {
                    runCatching { cacheFile.writeText(serializeCatalog(items, DEFAULT_WORKER_URL), Charsets.UTF_8) }
                }
                items
            }

            isFetchingCatalog = false
            if (isFinishing || isDestroyed) return@launch
            if (loaded.isNotEmpty()) {
                catalogItems = loaded
                renderDiscoverList()
            } else {
                renderDiscoverError()
            }
        }
    }

    private fun renderDiscoverLoading() {
        discoverListCol.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueExtensionsStoreActivity)
            setPadding(YueTheme.dp(this@YueExtensionsStoreActivity, 20f), YueTheme.dp(this@YueExtensionsStoreActivity, 28f),
                YueTheme.dp(this@YueExtensionsStoreActivity, 20f), YueTheme.dp(this@YueExtensionsStoreActivity, 28f))
        }
        val pb = ProgressBar(this).apply {
            YueTheme.tintProgress(this, palette)
        }
        box.addView(pb)
        box.addView(YueTheme.text(this, getString(R.string.extensions_store_loading), 13.5f, palette.textSecondary).apply {
            gravity = Gravity.CENTER
            setPadding(0, YueTheme.dp(this@YueExtensionsStoreActivity, 12f), 0, 0)
        })
        discoverListCol.addView(box)
    }

    private fun renderDiscoverError() {
        discoverListCol.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueExtensionsStoreActivity)
            setPadding(YueTheme.dp(this@YueExtensionsStoreActivity, 20f), YueTheme.dp(this@YueExtensionsStoreActivity, 22f),
                YueTheme.dp(this@YueExtensionsStoreActivity, 20f), YueTheme.dp(this@YueExtensionsStoreActivity, 24f))
        }
        box.addView(View(this).apply {
            background = YueIllustrations.heroIllustration(this@YueExtensionsStoreActivity, YueIllustrations.HeroType.EXTENSIONS, palette)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this, 96f)))
        box.addView(YueTheme.text(this, getString(R.string.extensions_store_fetch_error), 14f, palette.textSecondary).apply {
            gravity = Gravity.CENTER
            setPadding(0, YueTheme.dp(this@YueExtensionsStoreActivity, 10f), 0, YueTheme.dp(this@YueExtensionsStoreActivity, 14f))
        })
        box.addView(YueTheme.text(this, getString(R.string.error_page_retry), 13.5f, YueTheme.onAccent(palette), medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueExtensionsStoreActivity, palette.accent, 14f, palette.isDark)
            setPadding(YueTheme.dp(this@YueExtensionsStoreActivity, 20f), YueTheme.dp(this@YueExtensionsStoreActivity, 10f),
                YueTheme.dp(this@YueExtensionsStoreActivity, 20f), YueTheme.dp(this@YueExtensionsStoreActivity, 10f))
            setOnClickListener { loadCatalog(forceRefresh = true, remoteQuery = searchQuery) }
        })
        discoverListCol.addView(box)
    }

    private fun renderDiscoverList() {
        if (isFetchingCatalog) return
        discoverListCol.removeAllViews()
        val q = searchQuery.trim()
        val filtered = if (q.isEmpty()) catalogItems else catalogItems.filter {
            it.name.contains(q, ignoreCase = true) ||
                it.description.contains(q, ignoreCase = true) ||
                it.author.contains(q, ignoreCase = true) ||
                it.match.contains(q, ignoreCase = true)
        }
        if (filtered.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueExtensionsStoreActivity)
                setPadding(YueTheme.dp(this@YueExtensionsStoreActivity, 20f), YueTheme.dp(this@YueExtensionsStoreActivity, 22f),
                    YueTheme.dp(this@YueExtensionsStoreActivity, 20f), YueTheme.dp(this@YueExtensionsStoreActivity, 24f))
            }
            emptyBox.addView(View(this).apply {
                background = YueIllustrations.heroIllustration(this@YueExtensionsStoreActivity, YueIllustrations.HeroType.EXTENSIONS, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this, 92f)))
            emptyBox.addView(YueTheme.text(this, getString(R.string.extensions_store_empty), 14f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(this@YueExtensionsStoreActivity, 10f), 0, 0)
            })
            discoverListCol.addView(emptyBox)
            return
        }

        val installed = YuePrefsClient.loadUserscripts(this)
        val installedUrls = installed.map { UserscriptAssetStore.normalizeScriptUrl(it.sourceUrl) }.filter { it.isNotEmpty() }.toSet()
        val installedNames = installed.map { it.name.lowercase(Locale.ROOT) }.toSet()

        for (item in filtered) {
            val normItemCode = UserscriptAssetStore.normalizeScriptUrl(item.codeUrl)
            val isInstalled = (normItemCode.isNotEmpty() && normItemCode in installedUrls) ||
                item.name.lowercase(Locale.ROOT) in installedNames ||
                installedUrls.any { item.repoFullName.isNotEmpty() && it.contains("/${item.repoFullName}/", ignoreCase = true) }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = YueTheme.ripple(this@YueExtensionsStoreActivity, YueTheme.settingsCard(palette), 20f, palette.isDark)
                setPadding(YueTheme.dp(this@YueExtensionsStoreActivity, 16f), YueTheme.dp(this@YueExtensionsStoreActivity, 14f),
                    YueTheme.dp(this@YueExtensionsStoreActivity, 16f), YueTheme.dp(this@YueExtensionsStoreActivity, 14f))
                setOnClickListener { openExtensionDetail(item) }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val isOfficial = item.author == "Yue Browser Official Team"
            topRow.addView(YueIcons.iconView(this, if (isOfficial) YueIcons.AUDIO else YueIcons.CODE_SCRIPT, palette.accent, 18f, 36f).apply {
                background = YueTheme.rounded(palette.accentSoft, 12f, this@YueExtensionsStoreActivity)
            })
            val titleCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(this@YueExtensionsStoreActivity, 12f), 0, YueTheme.dp(this@YueExtensionsStoreActivity, 8f), 0)
            }
            val cleanVer = item.version.trim().let { v -> if (v.isBlank()) "" else if (v.startsWith("v", true)) v else "v$v" }
            val titleLabel = if (cleanVer.isNotBlank()) "${item.name}  $cleanVer" else item.name
            val titleLine = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(YueTheme.text(this@YueExtensionsStoreActivity, titleLabel, 14.5f, palette.textPrimary, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (YueSheets.isOfficialExtension(item.author, item.codeUrl)) {
                    addView(YueSheets.createVerifiedBadgeView(this@YueExtensionsStoreActivity, palette, item.name, 17f).apply {
                        setPadding(YueTheme.dp(this@YueExtensionsStoreActivity, 6f), 0, 0, 0)
                    })
                }
            }
            titleCol.addView(titleLine)
            val starStr = formatStars(item.stars)
            val meta = buildString {
                if (item.author.isNotBlank()) append(item.author)
                if (starStr.isNotEmpty()) {
                    if (isNotEmpty()) append(" \u2022 ")
                    append(getString(R.string.extensions_stars_label, starStr))
                }
            }
            if (meta.isNotEmpty()) {
                titleCol.addView(YueTheme.text(this, meta, 11.5f, palette.textSecondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            topRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val actionLabel = getString(if (isInstalled) R.string.extensions_store_installed else R.string.install_now)
            val actionBg = if (isInstalled) palette.accentSoft else palette.accent
            val actionFg = if (isInstalled) palette.accent else YueTheme.onAccent(palette)
            val installPill = YueTheme.text(this, actionLabel, 12.5f, actionFg, medium = true).apply {
                maxLines = 1
                background = YueTheme.ripple(this@YueExtensionsStoreActivity, actionBg, 14f, palette.isDark)
                setPadding(YueTheme.dp(this@YueExtensionsStoreActivity, 14f), YueTheme.dp(this@YueExtensionsStoreActivity, 7f),
                    YueTheme.dp(this@YueExtensionsStoreActivity, 14f), YueTheme.dp(this@YueExtensionsStoreActivity, 7f))
                setOnClickListener { onCatalogItemInstall(item) }
            }
            topRow.addView(installPill)
            card.addView(topRow)

            if (item.description.isNotBlank()) {
                card.addView(YueTheme.text(this, item.description, 12.5f, palette.textSecondary).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, YueTheme.dp(this@YueExtensionsStoreActivity, 8f), 0, 0)
                })
            }
            if (item.match.isNotBlank()) {
                card.addView(YueTheme.text(this, item.match, 11f, palette.accent).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, YueTheme.dp(this@YueExtensionsStoreActivity, 4f), 0, 0)
                })
            }
            discoverListCol.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = YueTheme.dp(this@YueExtensionsStoreActivity, 10f) })
        }
    }

    private fun onCatalogItemInstall(item: CatalogItem) {
        if (item.codeUrl.isNotBlank()) {
            installScriptUrl(item.codeUrl)
            return
        }
        if (item.repoFullName.isBlank()) return
        Toast.makeText(this, getString(R.string.loading), Toast.LENGTH_SHORT).show()
        activityScope.launch {
            val found = withContext(Dispatchers.IO) {
                resolveUserscriptUrlsFromRepo(item.repoFullName, item.defaultBranch)
            }
            if (isFinishing || isDestroyed) return@launch
            when {
                found.isEmpty() -> {
                    Toast.makeText(this@YueExtensionsStoreActivity, getString(R.string.extensions_store_no_script_found), Toast.LENGTH_SHORT).show()
                }
                found.size == 1 -> installScriptUrl(found[0].second)
                else -> {
                    YueDialogs.showActionMenu(
                        ctx = this@YueExtensionsStoreActivity,
                        title = getString(R.string.extensions_store_choose_script),
                        iconPath = YueIcons.CODE_SCRIPT,
                        palette = palette,
                        items = found.map { (name, rawUrl) ->
                            YueDialogs.MenuItem(name, YueIcons.CODE_SCRIPT) {
                                installScriptUrl(rawUrl)
                            }
                        }
                    )
                }
            }
        }
    }

    private fun fetchFromWorker(workerBase: String): List<CatalogItem> {
        val url = "$workerBase/extensions.json"
        val raw = httpGetJson(url) ?: return emptyList()
        return parseWorkerJson(raw)
    }

    private fun fetchFromGitHubSearch(remoteQuery: String): List<CatalogItem> {
        val q = if (remoteQuery.isBlank()) {
            "topic:userscript stars:>100"
        } else {
            "${remoteQuery.trim()} topic:userscript"
        }
        val encoded = URLEncoder.encode(q, "UTF-8")
        val url = "https://api.github.com/search/repositories?q=$encoded&sort=stars&order=desc&per_page=25"
        val raw = httpGetJson(url) ?: return emptyList()
        return runCatching {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("items") ?: JSONArray()
            val list = mutableListOf<CatalogItem>()
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val fullName = r.optString("full_name", "")
                if (fullName.isEmpty() || r.optBoolean("archived", false)) continue
                val shortName = r.optString("name", fullName.substringAfterLast('/'))
                val owner = r.optJSONObject("owner")?.optString("login", "").orEmpty()
                list += CatalogItem(
                    id = fullName,
                    name = shortName,
                    version = "",
                    description = r.optString("description", "").takeUnless { it == "null" }.orEmpty(),
                    author = owner,
                    stars = r.optInt("stargazers_count", 0),
                    match = "",
                    codeUrl = "",
                    homeUrl = "https://github.com/$fullName",
                    repoFullName = fullName,
                    defaultBranch = r.optString("default_branch", "main").ifBlank { "main" }
                )
            }
            list
        }.getOrDefault(emptyList())
    }

    private fun resolveUserscriptUrlsFromRepo(fullName: String, defaultBranch: String): List<Pair<String, String>> {
        val contentsRaw = httpGetJson("https://api.github.com/repos/$fullName/contents")
        val rootHits = extractJsFromEntries(contentsRaw, fullName, defaultBranch)
        if (rootHits.isNotEmpty()) return rootHits

        val treeRaw = httpGetJson("https://api.github.com/repos/$fullName/git/trees/$defaultBranch?recursive=1")
            ?: return emptyList()
        return runCatching {
            val arr = JSONObject(treeRaw).optJSONArray("tree") ?: JSONArray()
            val out = mutableListOf<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("type") != "blob") continue
                val path = obj.optString("path", "")
                val lower = path.lowercase(Locale.ROOT)
                if (lower.endsWith(".user.js") && !lower.endsWith(".dev.user.js")) {
                    val label = path.substringAfterLast('/')
                    val encodedPath = path.split("/").joinToString("/") { Uri.encode(it) }
                    out += label to "https://raw.githubusercontent.com/$fullName/$defaultBranch/$encodedPath"
                    if (out.size >= 12) break
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun extractJsFromEntries(raw: String?, fullName: String, branch: String): List<Pair<String, String>> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = mutableListOf<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("type") != "file") continue
                val name = obj.optString("name", "")
                val path = obj.optString("path", name)
                val lower = name.lowercase(Locale.ROOT)
                if (lower.endsWith(".user.js") && !lower.endsWith(".dev.user.js")) {
                    val encodedPath = path.split("/").joinToString("/") { Uri.encode(it) }
                    out += name to "https://raw.githubusercontent.com/$fullName/$branch/$encodedPath"
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun httpGetJson(urlStr: String): String? {
        if (!urlStr.startsWith("https://") || YueNative.nativeIsLoopbackOrPrivate(urlStr)) return null
        var conn: HttpURLConnection? = null
        return runCatching {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "YueBrowser-Store/1.0")
                setRequestProperty("Accept", "application/json")
            }
            if (conn!!.responseCode != 200) return@runCatching null
            conn!!.inputStream.bufferedReader().use { it.readText().take(2 * 1024 * 1024) }
        }.getOrNull().also {
            conn?.disconnect()
        }
    }

    private fun parseWorkerJson(raw: String): List<CatalogItem> {
        return runCatching {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("items") ?: JSONArray()
            val out = mutableListOf<CatalogItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name", "")
                val codeUrl = o.optString("codeUrl", "")
                if (name.isEmpty() || !codeUrl.startsWith("https://")) continue
                out += CatalogItem(
                    id = o.optString("id", codeUrl),
                    name = name,
                    version = o.optString("version", ""),
                    description = o.optString("description", ""),
                    author = o.optString("author", ""),
                    stars = o.optInt("stars", 0),
                    match = o.optString("match", ""),
                    codeUrl = codeUrl,
                    homeUrl = o.optString("homeUrl", ""),
                    repoFullName = "",
                    defaultBranch = "main"
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun parseCachedPayload(raw: String): List<CatalogItem> {
        return runCatching {
            val obj = JSONObject(raw)
            val expectedWorker = obj.optString("workerUrl", "")
            if (expectedWorker != DEFAULT_WORKER_URL) return emptyList()
            val arr = obj.optJSONArray("items") ?: JSONArray()
            val out = mutableListOf<CatalogItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out += CatalogItem(
                    id = o.optString("id", ""),
                    name = o.optString("name", ""),
                    version = o.optString("version", ""),
                    description = o.optString("description", ""),
                    author = o.optString("author", ""),
                    stars = o.optInt("stars", 0),
                    match = o.optString("match", ""),
                    codeUrl = o.optString("codeUrl", ""),
                    homeUrl = o.optString("homeUrl", ""),
                    repoFullName = o.optString("repoFullName", ""),
                    defaultBranch = o.optString("defaultBranch", "main")
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun serializeCatalog(items: List<CatalogItem>, workerUrl: String): String {
        val arr = JSONArray()
        for (item in items) {
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("version", item.version)
                put("description", item.description)
                put("author", item.author)
                put("stars", item.stars)
                put("match", item.match)
                put("codeUrl", item.codeUrl)
                put("homeUrl", item.homeUrl)
                put("repoFullName", item.repoFullName)
                put("defaultBranch", item.defaultBranch)
            })
        }
        return JSONObject().apply {
            put("workerUrl", workerUrl)
            put("items", arr)
        }.toString()
    }

    private fun formatStars(stars: Int): String = when {
        stars <= 0 -> ""
        stars >= 1000 -> String.format(Locale.US, "%.1fk", stars / 1000f)
        else -> stars.toString()
    }

    private fun openExtensionDetail(item: CatalogItem) {
        val intent = Intent(this, YueExtensionDetailActivity::class.java).apply {
            putExtra(YueExtensionDetailActivity.EXTRA_NAME, item.name)
            putExtra(YueExtensionDetailActivity.EXTRA_VERSION, item.version)
            putExtra(YueExtensionDetailActivity.EXTRA_DESCRIPTION, item.description)
            putExtra(YueExtensionDetailActivity.EXTRA_AUTHOR, item.author)
            putExtra(YueExtensionDetailActivity.EXTRA_STARS, item.stars)
            putExtra(YueExtensionDetailActivity.EXTRA_MATCH, item.match)
            putExtra(YueExtensionDetailActivity.EXTRA_CODE_URL, item.codeUrl)
            putExtra(YueExtensionDetailActivity.EXTRA_HOME_URL, item.homeUrl)
            putExtra(YueExtensionDetailActivity.EXTRA_REPO_FULL_NAME, item.repoFullName)
            putExtra(YueExtensionDetailActivity.EXTRA_DEFAULT_BRANCH, item.defaultBranch)
        }
        runCatching { startActivityForResult(intent, REQ_DETAIL_OPEN) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_DETAIL_OPEN && resultCode == RESULT_OK) {
            setResult(RESULT_OK)
            renderDiscoverList()
        }
    }

    private fun installScriptUrl(url: String) {
        YueUserscriptsActivity.promptInstallFromUrl(this, url, activityScope, palette) {
            setResult(RESULT_OK)
            renderDiscoverList()
        }
    }

    private fun promptManualUrlInstall() {
        YueDialogs.showTextInput(
            ctx = this,
            title = getString(R.string.extensions_install_url),
            hint = getString(R.string.extensions_install_url_hint),
            message = getString(R.string.extensions_install_url_desc),
            positiveText = getString(R.string.install_now),
            negativeText = getString(R.string.cancel),
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI,
            iconPath = YueIcons.CODE_SCRIPT,
            palette = palette
        ) { rawUrl ->
            val u = rawUrl.trim()
            if (u.isNotEmpty()) installScriptUrl(u)
        }
    }

    override fun onResume() {
        super.onResume()
        val live = YueTheme.resolve(this, false)
        if (live != palette) {
            recreate()
            return
        }
        YueTheme.applySystemBars(this, palette)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val live = YueTheme.resolve(this, false, newConfig.uiMode)
        if (live != palette) recreate()
    }

    override fun onDestroy() {
        activityScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val DEFAULT_WORKER_URL = "https://yue-hub-worker.tichphong.workers.dev"
        private const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L
        private const val REQ_DETAIL_OPEN = 4810
    }
}
