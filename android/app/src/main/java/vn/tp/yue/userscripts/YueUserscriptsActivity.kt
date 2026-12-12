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
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueIllustrations
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme

/**
 * Dedicated Native Yue Extensions Management Dashboard:
 * - Highlights extensions active on the current browser tab with live status (`Running` / `Error`).
 * - Supports 1-tap toggle, check updates, GM storage cleanup, detail+auto-translation, and code editing.
 * - Handles full `.user.js` + `@require` + `@resource` installation & deduplication cleanly.
 */
class YueUserscriptsActivity : Activity() {

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var palette: YueTheme.Palette
    private lateinit var rootCol: LinearLayout
    private lateinit var listCol: LinearLayout
    private var lastSearchQuery: String = ""
    private var activeUrl: String = ""
    private var activeTabId: Int = -1
    private var isCheckingAllUpdates: Boolean = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)

        activeUrl = intent.getStringExtra(EXTRA_ACTIVE_URL).orEmpty()
        activeTabId = intent.getIntExtra(EXTRA_ACTIVE_TAB_ID, -1)

        rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        WindowInsetsControllerCompat.applySystemInsets(rootCol, applyTop = true, applyBottom = true)

        val findBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.extensions_find_btn)
            setImageDrawable(YueIcons.stroke(this@YueUserscriptsActivity, YueIcons.SEARCH, palette.textPrimary, 20f))
            background = YueTheme.ripple(this@YueUserscriptsActivity, Color.TRANSPARENT, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueUserscriptsActivity, 44f), YueTheme.dp(this@YueUserscriptsActivity, 44f))
            setOnClickListener { openExtensionsStore() }
        }
        val updateAllBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.extensions_check_all_updates)
            setImageDrawable(YueIcons.stroke(this@YueUserscriptsActivity, YueIcons.RELOAD, palette.textPrimary, 19f))
            background = YueTheme.ripple(this@YueUserscriptsActivity, Color.TRANSPARENT, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueUserscriptsActivity, 44f), YueTheme.dp(this@YueUserscriptsActivity, 44f)).apply {
                marginStart = YueTheme.dp(this@YueUserscriptsActivity, 2f)
            }
            setOnClickListener { checkAllUpdates() }
        }
        val installBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.extensions_install_btn)
            setImageDrawable(YueIcons.stroke(this@YueUserscriptsActivity, YueIcons.PLUS, palette.accent, 21f))
            background = YueTheme.ripple(this@YueUserscriptsActivity, palette.accentSoft, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueUserscriptsActivity, 44f), YueTheme.dp(this@YueUserscriptsActivity, 44f)).apply {
                marginStart = YueTheme.dp(this@YueUserscriptsActivity, 4f)
            }
            setOnClickListener { showInstallOptionsMenu() }
        }
        rootCol.addView(YueTheme.buildPageHeader(
            this,
            palette,
            getString(R.string.extensions_title),
            { finish() },
            listOf(findBtn, updateAllBtn, installBtn)
        ))

        val (searchRow, _) = YueTheme.buildSearchBar(this, palette, getString(R.string.extensions_search_hint)) { q ->
            lastSearchQuery = q
            reloadList(lastSearchQuery)
        }
        rootCol.addView(searchRow)

        listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YueUserscriptsActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YueUserscriptsActivity, 4f), hPad, YueTheme.dp(this@YueUserscriptsActivity, 24f))
        }
        rootCol.addView(YueTheme.createScrollView(this, listCol, maxWidthDp = 680f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(rootCol)
        reloadList()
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

    private fun openFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            startActivityForResult(intent, REQ_PICK_SCRIPT)
        } catch (_: Exception) {
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if ((requestCode == REQ_STORE_BROWSE || requestCode == REQ_DETAIL_OPEN) && resultCode == RESULT_OK) {
            setResult(RESULT_OK)
            reloadList()
            return
        }
        if (requestCode == REQ_PICK_SCRIPT && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            val raw = runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(2 * 1024 * 1024) } ?: ""
            }.getOrDefault("")
            if (raw.isBlank()) {
                Toast.makeText(this, getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
                return
            }
            saveRawScript(raw, existingId = 0L, sourceUrl = "")
        }
    }

    private fun saveRawScript(rawCode: String, existingId: Long, sourceUrl: String = "") {
        val parsedQuick = YueNative.parseUserscriptMeta(rawCode)
        if (parsedQuick == null || (!parsedQuick.hasHeader && !rawCode.contains("==UserScript=="))) {
            Toast.makeText(this, getString(R.string.extensions_invalid_script), Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, getString(R.string.loading), Toast.LENGTH_SHORT).show()
        val safeSourceUrl = if (sourceUrl.startsWith("https://")) sourceUrl else ""
        activityScope.launch {
            val (entryName, failedCount) = withContext(Dispatchers.IO) {
                val deps = UserscriptAssetStore.prepareAndCacheDependencies(this@YueUserscriptsActivity, parsedQuick)
                val existingList = YuePrefsClient.loadUserscripts(this@YueUserscriptsActivity)
                val targetId = if (existingId > 0L) {
                    existingId
                } else {
                    UserscriptAssetStore.findMatchingInstalledScript(existingList, parsedQuick, safeSourceUrl)?.id ?: 0L
                }
                val entry = UserscriptAssetStore.buildEntryFromParsed(
                    existingId = targetId,
                    meta = parsedQuick,
                    rawCode = rawCode,
                    sourceUrl = safeSourceUrl,
                    metaJson = deps.metaJson,
                    enabled = true
                )
                YuePrefsClient.saveUserscript(this@YueUserscriptsActivity, entry)
                YueUserscriptEngine.invalidate()
                UserscriptAssetStore.pruneUnusedAssets(
                    this@YueUserscriptsActivity,
                    YuePrefsClient.loadUserscripts(this@YueUserscriptsActivity)
                )
                entry.name to (deps.failedRequires.size + deps.failedResources.size)
            }
            if (isFinishing || isDestroyed) return@launch
            if (failedCount > 0) {
                Toast.makeText(this@YueUserscriptsActivity, getString(R.string.extensions_requires_warn, failedCount), Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this@YueUserscriptsActivity, getString(R.string.extensions_saved, entryName), Toast.LENGTH_SHORT).show()
            }
            setResult(RESULT_OK)
            reloadList()
        }
    }

    private fun checkAllUpdates() {
        if (isCheckingAllUpdates) return
        isCheckingAllUpdates = true
        Toast.makeText(this, getString(R.string.extensions_updating_all), Toast.LENGTH_SHORT).show()
        activityScope.launch {
            val (hasRemote, updatedCount, failedDepsCount) = withContext(Dispatchers.IO) {
                val remoteScripts = YuePrefsClient.loadUserscripts(this@YueUserscriptsActivity).filter {
                    it.updateUrl.startsWith("https://") || it.sourceUrl.startsWith("https://")
                }
                if (remoteScripts.isEmpty()) return@withContext Triple(false, 0, 0)
                var count = 0
                var depWarn = 0
                for (existing in remoteScripts) {
                    val resolved = UserscriptAssetStore.resolveUpdateScriptPayload(existing) ?: continue
                    val (raw, meta) = resolved
                    if (meta.version == existing.version && raw.trim() == existing.code.trim()) continue
                    val deps = UserscriptAssetStore.prepareAndCacheDependencies(this@YueUserscriptsActivity, meta)
                    depWarn += deps.failedRequires.size + deps.failedResources.size
                    val updatedEntry = UserscriptAssetStore.buildEntryFromParsed(
                        existingId = existing.id,
                        meta = meta,
                        rawCode = raw,
                        sourceUrl = existing.sourceUrl.ifBlank { existing.updateUrl },
                        metaJson = deps.metaJson,
                        enabled = existing.enabled
                    )
                    YuePrefsClient.saveUserscript(this@YueUserscriptsActivity, updatedEntry)
                    count++
                }
                if (count > 0) {
                    YueUserscriptEngine.invalidate()
                    UserscriptAssetStore.pruneUnusedAssets(
                        this@YueUserscriptsActivity,
                        YuePrefsClient.loadUserscripts(this@YueUserscriptsActivity)
                    )
                }
                Triple(true, count, depWarn)
            }
            isCheckingAllUpdates = false
            if (isFinishing || isDestroyed) return@launch
            if (!hasRemote || updatedCount == 0) {
                Toast.makeText(this@YueUserscriptsActivity, getString(R.string.extensions_up_to_date), Toast.LENGTH_SHORT).show()
            } else {
                val toastText = if (failedDepsCount > 0) {
                    "${getString(R.string.extensions_updated_count, updatedCount)} (${getString(R.string.extensions_requires_warn, failedDepsCount)})"
                } else {
                    getString(R.string.extensions_updated_count, updatedCount)
                }
                Toast.makeText(this@YueUserscriptsActivity, toastText, Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                reloadList()
            }
        }
    }

    private fun reloadList(query: String = lastSearchQuery) {
        listCol.removeAllViews()
        val bannerCard = LinearLayout(this).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueUserscriptsActivity)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueUserscriptsActivity, 10f)
            }
            addView(View(this@YueUserscriptsActivity).apply {
                background = YueIllustrations.heroIllustration(this@YueUserscriptsActivity, YueIllustrations.HeroType.EXTENSIONS, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this@YueUserscriptsActivity, 104f)))
        }
        listCol.addView(bannerCard)
        listCol.addView(YueTheme.text(this, getString(R.string.extensions_desc), 12.5f, palette.textSecondary).apply {
            setPadding(YueTheme.dp(this@YueUserscriptsActivity, 4f), 0, 0, YueTheme.dp(this@YueUserscriptsActivity, 10f))
        })
        listCol.addView(buildActionStrip(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = YueTheme.dp(this@YueUserscriptsActivity, 12f) })

        val allItems = YuePrefsClient.loadUserscripts(this)
        val q = query.trim()
        val items = if (q.isEmpty()) allItems else allItems.filter {
            it.name.contains(q, ignoreCase = true) ||
                it.description.contains(q, ignoreCase = true) ||
                it.matchRules.contains(q, ignoreCase = true) ||
                it.includeRules.contains(q, ignoreCase = true)
        }
        if (items.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueUserscriptsActivity)
                setPadding(YueTheme.dp(this@YueUserscriptsActivity, 20f), YueTheme.dp(this@YueUserscriptsActivity, 22f), YueTheme.dp(this@YueUserscriptsActivity, 20f), YueTheme.dp(this@YueUserscriptsActivity, 24f))
            }
            emptyBox.addView(View(this).apply {
                background = YueIllustrations.heroIllustration(this@YueUserscriptsActivity, YueIllustrations.HeroType.EXTENSIONS, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this, 92f)))
            val emptyMsg = if (allItems.isNotEmpty() && q.isNotEmpty()) getString(R.string.search_no_results) else getString(R.string.extensions_empty)
            emptyBox.addView(YueTheme.text(this, emptyMsg, 14f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(this@YueUserscriptsActivity, 10f), 0, 0)
            })
            listCol.addView(emptyBox)
            return
        }

        val isWebActive = activeUrl.startsWith("http://") || activeUrl.startsWith("https://")
        val tabStatusMap = if (activeTabId >= 0) YueUserscriptEngine.getTabStatuses(activeTabId) else emptyMap()
        val matchingHere = if (isWebActive) {
            items.filter { YueNative.nativeUserscriptMatchUrl(activeUrl, it.matchRules, it.includeRules, it.excludeRules) }
        } else emptyList()

        if (isWebActive && matchingHere.isNotEmpty()) {
            val host = YueNative.nativeExtractHost(activeUrl).ifBlank { activeUrl }
            listCol.addView(YueTheme.text(this, getString(R.string.extensions_section_active_here, host), 12.5f, palette.accent, medium = true).apply {
                setPadding(YueTheme.dp(this@YueUserscriptsActivity, 4f), 0, 0, YueTheme.dp(this@YueUserscriptsActivity, 8f))
            })
            for (item in matchingHere) {
                listCol.addView(buildScriptCard(item, tabStatusMap[item.id], showSiteStatus = true), LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = YueTheme.dp(this@YueUserscriptsActivity, 10f) })
            }
        }

        val enabledCount = allItems.count { it.enabled }
        listCol.addView(YueTheme.text(this, getString(R.string.extensions_section_all, enabledCount, allItems.size), 12.5f, palette.textSecondary, medium = true).apply {
            setPadding(
                YueTheme.dp(this@YueUserscriptsActivity, 4f),
                if (matchingHere.isNotEmpty()) YueTheme.dp(this@YueUserscriptsActivity, 6f) else 0,
                0,
                YueTheme.dp(this@YueUserscriptsActivity, 8f)
            )
        })
        for (item in items) {
            listCol.addView(buildScriptCard(item, tabStatusMap[item.id], showSiteStatus = false), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = YueTheme.dp(this@YueUserscriptsActivity, 10f) })
        }
    }

    private fun buildScriptCard(
        item: YuePrefsClient.UserscriptEntry,
        runStatus: YueUserscriptEngine.ScriptRunStatus?,
        showSiteStatus: Boolean
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.ripple(this@YueUserscriptsActivity, YueTheme.settingsCard(palette), 20f, palette.isDark)
            clipToOutline = true
            setPadding(YueTheme.dp(this@YueUserscriptsActivity, 16f), YueTheme.dp(this@YueUserscriptsActivity, 13f), YueTheme.dp(this@YueUserscriptsActivity, 14f), YueTheme.dp(this@YueUserscriptsActivity, 13f))
            setOnClickListener { openExtensionDetail(item, runStatus) }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val cleanVer = item.version.trim().let { if (it.startsWith("v", true)) it else "v$it" }
        val titleLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(YueTheme.text(this@YueUserscriptsActivity, "${item.name}  $cleanVer", 14.5f, palette.textPrimary, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (vn.tp.yue.ui.YueSheets.isOfficialExtension(item.author, item.sourceUrl, item.namespace)) {
                addView(vn.tp.yue.ui.YueSheets.createVerifiedBadgeView(this@YueUserscriptsActivity, palette, item.name, 17f).apply {
                    setPadding(YueTheme.dp(this@YueUserscriptsActivity, 6f), 0, 0, 0)
                })
            }
        }
        titleCol.addView(titleLine)
        val patternPreview = item.matchRules.lines().firstOrNull { it.isNotBlank() } ?: item.includeRules.lines().firstOrNull { it.isNotBlank() } ?: "*://*/*"
        val sub = buildString {
            append(item.description.ifBlank { patternPreview })
            val parsedMeta = UserscriptAssetStore.parseMetaJson(item.metaJson)
            if (parsedMeta.requires.isNotEmpty()) {
                append(" \u2022 ")
                append(getString(R.string.extensions_requires_badge, parsedMeta.requires.size))
            }
        }
        titleCol.addView(YueTheme.text(this, sub, 12f, palette.textSecondary).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })

        var badgeTv: TextView? = null
        if (showSiteStatus) {
            val (badgeText, badgeFg, badgeBg) = when {
                !item.enabled -> Triple(getString(R.string.status_off), palette.textSecondary, palette.pillBg)
                runStatus == null -> Triple(getString(R.string.extensions_status_pending), palette.textSecondary, palette.pillBg)
                runStatus.ok -> Triple(getString(R.string.extensions_status_running), palette.accent, palette.accentSoft)
                else -> Triple(getString(R.string.extensions_status_error, runStatus.errorMessage), palette.danger, YueTheme.withAlpha(palette.danger, 28))
            }
            badgeTv = YueTheme.text(this@YueUserscriptsActivity, badgeText, 11f, badgeFg, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                background = YueTheme.rounded(badgeBg, 8f, this@YueUserscriptsActivity)
                setPadding(YueTheme.dp(this@YueUserscriptsActivity, 8f), YueTheme.dp(this@YueUserscriptsActivity, 2f),
                    YueTheme.dp(this@YueUserscriptsActivity, 8f), YueTheme.dp(this@YueUserscriptsActivity, 2f))
            }
            titleCol.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, YueTheme.dp(this@YueUserscriptsActivity, 6f), 0, 0)
                addView(badgeTv)
            })
        }

        top.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(this).apply {
            isChecked = item.enabled
            YueTheme.tintSwitch(this, palette)
            setOnCheckedChangeListener { _, checked ->
                YuePrefsClient.toggleUserscript(this@YueUserscriptsActivity, item.id, checked)
                YueUserscriptEngine.invalidate()
                setResult(RESULT_OK)
                badgeTv?.apply {
                    text = getString(if (checked) R.string.extensions_status_pending else R.string.status_off)
                    setTextColor(palette.textSecondary)
                    background = YueTheme.rounded(palette.pillBg, 8f, this@YueUserscriptsActivity)
                }
            }
        }
        top.addView(sw)
        card.addView(top)

        val actionsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, YueTheme.dp(this@YueUserscriptsActivity, 8f), 0, 0)
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        fun pill(label: String, color: Int, onClick: () -> Unit): TextView =
            YueTheme.text(this, label, 11.5f, color, medium = true).apply {
                maxLines = 1
                background = YueTheme.ripple(this@YueUserscriptsActivity, palette.pillBg, 10f, palette.isDark)
                setPadding(YueTheme.dp(this@YueUserscriptsActivity, 10f), YueTheme.dp(this@YueUserscriptsActivity, 5f),
                    YueTheme.dp(this@YueUserscriptsActivity, 10f), YueTheme.dp(this@YueUserscriptsActivity, 5f))
                setOnClickListener { onClick() }
            }

        val remoteUrl = item.updateUrl.ifBlank { item.sourceUrl }
        if (remoteUrl.startsWith("https://")) {
            actions.addView(pill(getString(R.string.extensions_check_updates), palette.accent) {
                promptInstallFromUrl(this, remoteUrl, activityScope, palette) {
                    setResult(RESULT_OK)
                    reloadList()
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = YueTheme.dp(this@YueUserscriptsActivity, 6f)
            })
        }
        if (!YueUserscriptEngine.isGmStoreEmpty(this, item.id)) {
            lateinit var clearPill: TextView
            clearPill = pill(getString(R.string.extensions_clear_data), palette.textSecondary) {
                YueDialogs.showConfirm(
                    ctx = this,
                    title = getString(R.string.extensions_clear_data),
                    message = getString(R.string.extensions_clear_data_confirm, item.name),
                    positiveText = getString(R.string.extensions_clear_data),
                    negativeText = getString(R.string.cancel),
                    danger = true,
                    iconPath = YueIcons.TRASH,
                    palette = palette,
                    onPositive = {
                        YueUserscriptEngine.clearGmStore(this, item.id)
                        clearPill.visibility = View.GONE
                        Toast.makeText(this, getString(R.string.extensions_data_cleared, item.name), Toast.LENGTH_SHORT).show()
                    }
                )
            }
            actions.addView(clearPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = YueTheme.dp(this@YueUserscriptsActivity, 6f)
            })
        }
        actions.addView(pill(getString(R.string.edit), palette.textPrimary) { showEditorDialog(item) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = YueTheme.dp(this@YueUserscriptsActivity, 6f)
        })
        actions.addView(pill(getString(R.string.delete), palette.danger) {
            YueDialogs.showConfirm(
                ctx = this,
                title = getString(R.string.delete),
                message = getString(R.string.extensions_delete_confirm, item.name),
                positiveText = getString(R.string.delete),
                negativeText = getString(R.string.cancel),
                danger = true,
                iconPath = YueIcons.TRASH,
                palette = palette,
                onPositive = {
                    YuePrefsClient.deleteUserscript(this, item.id)
                    YueUserscriptEngine.clearGmStore(this, item.id)
                    YueUserscriptEngine.invalidate()
                    activityScope.launch(Dispatchers.IO) {
                        UserscriptAssetStore.pruneUnusedAssets(
                            this@YueUserscriptsActivity,
                            YuePrefsClient.loadUserscripts(this@YueUserscriptsActivity)
                        )
                    }
                    setResult(RESULT_OK)
                    reloadList()
                }
            )
        })
        actionsScroll.addView(actions)
        card.addView(actionsScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return card
    }

    private fun buildActionStrip(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun ctaBtn(icon: String, label: String, primary: Boolean, onClick: () -> Unit): LinearLayout {
            val bg = if (primary) palette.accent else YueTheme.settingsCard(palette)
            val fg = if (primary) YueTheme.onAccent(palette) else palette.textPrimary
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = YueTheme.ripple(this@YueUserscriptsActivity, bg, 16f, palette.isDark)
                if (!primary) {
                    foreground = YueTheme.rounded(Color.TRANSPARENT, 16f, this@YueUserscriptsActivity, palette.divider, 0.9f)
                }
                setPadding(YueTheme.dp(this@YueUserscriptsActivity, 12f), YueTheme.dp(this@YueUserscriptsActivity, 12f),
                    YueTheme.dp(this@YueUserscriptsActivity, 12f), YueTheme.dp(this@YueUserscriptsActivity, 12f))
                addView(YueIcons.iconView(this@YueUserscriptsActivity, icon, fg, 17f, 20f))
                addView(YueTheme.text(this@YueUserscriptsActivity, label, 13.5f, fg, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(YueTheme.dp(this@YueUserscriptsActivity, 7f), 0, 0, 0)
                })
                setOnClickListener { onClick() }
            }
        }
        row.addView(ctaBtn(YueIcons.SEARCH, getString(R.string.extensions_find_btn), primary = true) {
            openExtensionsStore()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = YueTheme.dp(this@YueUserscriptsActivity, 8f)
        })
        row.addView(ctaBtn(YueIcons.IMPORT, getString(R.string.extensions_install_btn), primary = false) {
            showInstallOptionsMenu()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun showInstallOptionsMenu() {
        YueDialogs.showActionMenu(
            ctx = this,
            title = getString(R.string.extensions_install_btn),
            iconPath = YueIcons.CODE_SCRIPT,
            palette = palette,
            items = listOf(
                YueDialogs.MenuItem(getString(R.string.extensions_install_url), YueIcons.EXTERNAL) {
                    promptUrlInstall()
                },
                YueDialogs.MenuItem(getString(R.string.extensions_install_file), YueIcons.IMPORT) {
                    openFilePicker()
                },
                YueDialogs.MenuItem(getString(R.string.extensions_new), YueIcons.PLUS) {
                    showEditorDialog(null)
                }
            )
        )
    }

    private fun promptUrlInstall() {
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
            if (u.isNotEmpty()) {
                promptInstallFromUrl(this, u, activityScope, palette) {
                    setResult(RESULT_OK)
                    reloadList()
                }
            }
        }
    }

    private fun openExtensionsStore() {
        try {
            startActivityForResult(Intent(this, YueExtensionsStoreActivity::class.java), REQ_STORE_BROWSE)
        } catch (_: Exception) {
        }
    }

    private fun openExtensionDetail(
        item: YuePrefsClient.UserscriptEntry,
        runStatus: YueUserscriptEngine.ScriptRunStatus? = null
    ) {
        val parsedMeta = UserscriptAssetStore.parseMetaJson(item.metaJson)
        val intent = Intent(this, YueExtensionDetailActivity::class.java).apply {
            putExtra(YueExtensionDetailActivity.EXTRA_NAME, item.name)
            putExtra(YueExtensionDetailActivity.EXTRA_VERSION, item.version)
            putExtra(YueExtensionDetailActivity.EXTRA_DESCRIPTION, item.description)
            putExtra(YueExtensionDetailActivity.EXTRA_AUTHOR, item.author)
            putExtra(YueExtensionDetailActivity.EXTRA_MATCH, item.matchRules)
            putExtra(YueExtensionDetailActivity.EXTRA_HOME_URL, parsedMeta.homepageUrl)
            putExtra(YueExtensionDetailActivity.EXTRA_CODE_URL, item.sourceUrl)
            putExtra(YueExtensionDetailActivity.EXTRA_INSTALLED_ID, item.id)
            if (runStatus != null && !runStatus.ok && runStatus.errorMessage.isNotBlank()) {
                putExtra(YueExtensionDetailActivity.EXTRA_LAST_ERROR, runStatus.errorMessage)
            }
        }
        try {
            startActivityForResult(intent, REQ_DETAIL_OPEN)
        } catch (_: Exception) {
        }
    }

    private fun showEditorDialog(existing: YuePrefsClient.UserscriptEntry?) {
        val sample = existing?.code ?: """
            // ==UserScript==
            // @name        My Extension
            // @version     1.0
            // @match       https://*/*
            // @run-at      document-end
            // ==/UserScript==
            (function() {
              // code
            })();
        """.trimIndent()
        val et = YueDialogs.styledEditText(
            this,
            palette,
            hint = "",
            initialValue = sample,
            singleLine = false,
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        ).apply {
            minLines = 10
            maxLines = 16
            textSize = 12.5f
            gravity = Gravity.TOP or Gravity.START
            requestFocus()
        }
        YueDialogs.showStyledDialog(
            ctx = this,
            palette = palette,
            title = getString(if (existing == null) R.string.extensions_new else R.string.edit),
            iconPath = YueIcons.CODE_SCRIPT,
            body = et,
            actions = listOf(
                YueDialogs.DialogAction(getString(R.string.cancel), YueDialogs.ActionRole.SECONDARY),
                YueDialogs.DialogAction(getString(R.string.save), YueDialogs.ActionRole.PRIMARY) {
                    val raw = et.text?.toString() ?: ""
                    if (raw.isNotBlank()) saveRawScript(raw, existing?.id ?: 0L, existing?.sourceUrl ?: "")
                }
            )
        )
    }

    companion object {
        const val EXTRA_ACTIVE_URL = "ext_active_url"
        const val EXTRA_ACTIVE_TAB_ID = "ext_active_tab_id"

        private const val REQ_PICK_SCRIPT = 4801
        private const val REQ_STORE_BROWSE = 4802
        private const val REQ_DETAIL_OPEN = 4803

        fun promptInstallFromUrl(
            activity: Activity,
            scriptUrl: String,
            scope: CoroutineScope,
            palette: YueTheme.Palette = YueTheme.resolve(activity, false),
            onInstalled: (() -> Unit)? = null
        ) {
            val normalizedUrl = UserscriptAssetStore.normalizeScriptUrl(scriptUrl)
            if (!normalizedUrl.startsWith("https://") || YueNative.nativeIsLoopbackOrPrivate(normalizedUrl)) {
                Toast.makeText(activity, activity.getString(R.string.extensions_invalid_script), Toast.LENGTH_SHORT).show()
                return
            }
            Toast.makeText(activity, activity.getString(R.string.loading), Toast.LENGTH_SHORT).show()
            scope.launch {
                val prepared = withContext(Dispatchers.IO) {
                    val raw = UserscriptAssetStore.fetchScriptText(normalizedUrl) ?: return@withContext null
                    val meta = YueNative.parseUserscriptMeta(raw) ?: return@withContext null
                    if (!meta.hasHeader && !raw.contains("==UserScript==")) return@withContext null
                    val deps = UserscriptAssetStore.prepareAndCacheDependencies(activity, meta)
                    val existing = UserscriptAssetStore.findMatchingInstalledScript(
                        YuePrefsClient.loadUserscripts(activity),
                        meta,
                        normalizedUrl
                    )
                    Triple(raw, meta, deps) to existing
                }
                if (activity.isFinishing || activity.isDestroyed) return@launch
                if (prepared == null) {
                    Toast.makeText(activity, activity.getString(R.string.extensions_invalid_script), Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val (triple, existing) = prepared
                val (raw, meta, deps) = triple
                val title = meta.name.ifBlank { Uri.parse(normalizedUrl).lastPathSegment ?: "Extension" }
                val baseBody = if (existing != null) {
                    val oldVer = existing.version.ifBlank { "1.0" }
                    val newVer = meta.version.ifBlank { "1.0" }
                    if (oldVer == newVer) {
                        activity.getString(
                            R.string.extensions_update_same_confirm,
                            title,
                            newVer,
                            meta.description.ifBlank { normalizedUrl }
                        )
                    } else {
                        activity.getString(
                            R.string.extensions_update_confirm,
                            title,
                            oldVer,
                            newVer,
                            meta.description.ifBlank { normalizedUrl }
                        )
                    }
                } else {
                    activity.getString(
                        R.string.extensions_install_body,
                        title,
                        meta.version.ifBlank { "1.0" },
                        meta.description.ifBlank { normalizedUrl }
                    )
                }
                val warns = buildList {
                    if (deps.failedRequires.isNotEmpty()) {
                        add(activity.getString(R.string.extensions_requires_warn, deps.failedRequires.size))
                    }
                    if (deps.failedResources.isNotEmpty()) {
                        add(activity.getString(R.string.extensions_resources_warn, deps.failedResources.size))
                    }
                }
                val msg = if (warns.isNotEmpty()) "$baseBody\n\n${warns.joinToString("\n")}" else baseBody

                YueDialogs.showConfirm(
                    ctx = activity,
                    title = activity.getString(R.string.extensions_install_title),
                    message = msg,
                    positiveText = activity.getString(R.string.install_now),
                    negativeText = activity.getString(R.string.cancel),
                    iconPath = YueIcons.CODE_SCRIPT,
                    palette = palette,
                    onPositive = {
                        val entry = UserscriptAssetStore.buildEntryFromParsed(
                            existingId = existing?.id ?: 0L,
                            meta = meta,
                            rawCode = raw,
                            sourceUrl = normalizedUrl,
                            metaJson = deps.metaJson,
                            enabled = true
                        )
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                YuePrefsClient.saveUserscript(activity, entry)
                                YueUserscriptEngine.invalidate()
                                UserscriptAssetStore.pruneUnusedAssets(
                                    activity,
                                    YuePrefsClient.loadUserscripts(activity)
                                )
                            }
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                Toast.makeText(activity, activity.getString(R.string.extensions_saved, title), Toast.LENGTH_SHORT).show()
                                onInstalled?.invoke()
                            }
                        }
                    }
                )
            }
        }
    }
}
