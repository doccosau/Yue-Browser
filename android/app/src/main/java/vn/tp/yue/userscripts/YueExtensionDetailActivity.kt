package vn.tp.yue.userscripts

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.core.YueBrowserActivity
import vn.tp.yue.core.YueTranslator
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Native Yue detail screen for browsing or inspecting a userscript extension.
 * Fetches full `==UserScript==` metadata, permissions, target websites, and GitHub README,
 * and auto-translates overview & documentation into the user's preferred language.
 */
class YueExtensionDetailActivity : Activity() {

    private data class ScriptDetails(
        val name: String,
        val localizedName: String,
        val version: String,
        val author: String,
        val license: String,
        val description: String,
        val localizedDescription: String,
        val runAt: String,
        val homeUrl: String,
        val codeUrl: String,
        val namespace: String,
        val matches: List<String>,
        val excludes: List<String>,
        val grants: List<String>,
        val requiresCount: Int,
        val readmeParagraphs: List<String>,
        val codePreview: String
    )

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var palette: YueTheme.Palette
    private lateinit var rootCol: LinearLayout
    private lateinit var bodyCol: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var translateHeaderBtn: ImageView
    private lateinit var homeHeaderBtn: ImageView

    private var extraName: String = ""
    private var extraVersion: String = ""
    private var extraDescription: String = ""
    private var extraAuthor: String = ""
    private var extraStars: Int = 0
    private var extraMatch: String = ""
    private var extraCodeUrl: String = ""
    private var extraHomeUrl: String = ""
    private var extraRepoFullName: String = ""
    private var extraDefaultBranch: String = "main"
    private var extraInstalledId: Long = 0L
    private var extraLastError: String = ""

    private var details: ScriptDetails? = null
    private var installedEntry: YuePrefsClient.UserscriptEntry? = null
    private var isLoadingDetails: Boolean = false
    private var isTranslating: Boolean = false
    private var showingTranslation: Boolean = false
    private var showCodePreview: Boolean = false

    private var targetLangCode: String = "vi"
    private var translatedName: String = ""
    private var translatedSummary: String = ""
    private var translatedReadme: List<String> = emptyList()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)
        readIntentExtras()

        targetLangCode = YueTranslator.defaultTargetLang(this)

        rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        WindowInsetsControllerCompat.applySystemInsets(rootCol, applyTop = true, applyBottom = true)

        translateHeaderBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.extensions_detail_original_tag, YueTranslator.labelFor(targetLangCode))
            layoutParams = LinearLayout.LayoutParams(
                YueTheme.dp(this@YueExtensionDetailActivity, 44f),
                YueTheme.dp(this@YueExtensionDetailActivity, 44f)
            )
            setOnClickListener { toggleTranslation() }
        }
        val initialHome = extraHomeUrl.ifBlank {
            if (extraRepoFullName.isNotBlank()) "https://github.com/$extraRepoFullName" else ""
        }
        homeHeaderBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.extensions_detail_open_home)
            setImageDrawable(YueIcons.stroke(this@YueExtensionDetailActivity, YueIcons.EXTERNAL, palette.textPrimary, 19f))
            background = YueTheme.ripple(this@YueExtensionDetailActivity, Color.TRANSPARENT, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(
                YueTheme.dp(this@YueExtensionDetailActivity, 44f),
                YueTheme.dp(this@YueExtensionDetailActivity, 44f)
            ).apply { marginStart = YueTheme.dp(this@YueExtensionDetailActivity, 4f) }
            visibility = if (initialHome.startsWith("https://")) View.VISIBLE else View.GONE
            setOnClickListener {
                val url = details?.homeUrl?.takeIf { it.startsWith("https://") } ?: initialHome
                openInBrowser(url)
            }
        }
        val headerActions = listOf<View>(translateHeaderBtn, homeHeaderBtn)
        rootCol.addView(YueTheme.buildPageHeader(
            this,
            palette,
            getString(R.string.extensions_detail_title),
            { finish() },
            headerActions
        ))

        bodyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YueExtensionDetailActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YueExtensionDetailActivity, 6f), hPad, YueTheme.dp(this@YueExtensionDetailActivity, 20f))
        }
        rootCol.addView(YueTheme.createScrollView(this, bodyCol, maxWidthDp = 680f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        rootCol.addView(View(this).apply {
            setBackgroundColor(palette.divider)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this, 1f)))

        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.bg)
            setPadding(
                YueTheme.dp(this@YueExtensionDetailActivity, 16f),
                YueTheme.dp(this@YueExtensionDetailActivity, 10f),
                YueTheme.dp(this@YueExtensionDetailActivity, 16f),
                YueTheme.dp(this@YueExtensionDetailActivity, 12f)
            )
        }
        rootCol.addView(bottomBar)

        setContentView(rootCol)
        updateTranslateHeaderButton()
        loadAllDetails()
    }

    private fun readIntentExtras() {
        extraName = intent.getStringExtra(EXTRA_NAME).orEmpty()
        extraVersion = intent.getStringExtra(EXTRA_VERSION).orEmpty()
        extraDescription = intent.getStringExtra(EXTRA_DESCRIPTION).orEmpty()
        extraAuthor = intent.getStringExtra(EXTRA_AUTHOR).orEmpty()
        extraStars = intent.getIntExtra(EXTRA_STARS, 0)
        extraMatch = intent.getStringExtra(EXTRA_MATCH).orEmpty()
        extraCodeUrl = intent.getStringExtra(EXTRA_CODE_URL).orEmpty()
        extraHomeUrl = intent.getStringExtra(EXTRA_HOME_URL).orEmpty()
        extraRepoFullName = intent.getStringExtra(EXTRA_REPO_FULL_NAME).orEmpty()
        extraDefaultBranch = intent.getStringExtra(EXTRA_DEFAULT_BRANCH).orEmpty().ifBlank { "main" }
        extraInstalledId = intent.getLongExtra(EXTRA_INSTALLED_ID, 0L)
        extraLastError = intent.getStringExtra(EXTRA_LAST_ERROR).orEmpty()
        translatedName = intent.getStringExtra(EXTRA_TRANSLATED_NAME).orEmpty()
        translatedSummary = intent.getStringExtra(EXTRA_TRANSLATED_DESC).orEmpty()
    }

    private fun loadAllDetails() {
        isLoadingDetails = true
        renderUi()

        activityScope.launch {
            val (matchedInstalled, loaded) = withContext(Dispatchers.IO) {
                val installedList = YuePrefsClient.loadUserscripts(this@YueExtensionDetailActivity)
                val existing = findInstalledMatch(installedList)

                var resolvedCodeUrl = UserscriptAssetStore.normalizeScriptUrl(
                    extraCodeUrl.ifBlank { existing?.updateUrl?.ifBlank { existing.sourceUrl }.orEmpty() }
                )
                if (resolvedCodeUrl.isBlank() && extraRepoFullName.isNotBlank()) {
                    resolvedCodeUrl = resolveFirstScriptUrl(extraRepoFullName, extraDefaultBranch)
                }

                val scriptJob = async {
                    if (existing != null && existing.code.isNotBlank()) {
                        existing.code
                    } else if (resolvedCodeUrl.startsWith("https://")) {
                        UserscriptAssetStore.fetchScriptText(resolvedCodeUrl).orEmpty()
                    } else ""
                }
                val readmeJob = async {
                    fetchRepoReadme(resolvedCodeUrl)
                }

                val rawScript = scriptJob.await()
                val readmeParagraphs = readmeJob.await()
                val parsed = parseFullScriptDetails(rawScript, resolvedCodeUrl, readmeParagraphs, existing)
                existing to parsed
            }

            if (isFinishing || isDestroyed) return@launch
            installedEntry = matchedInstalled
            details = loaded
            isLoadingDetails = false
            homeHeaderBtn.visibility = if (loaded.homeUrl.startsWith("https://")) View.VISIBLE else View.GONE

            // Keep native localized metadata ready if author provided it, but only switch on user tap
            if (loaded.localizedDescription.isNotBlank() && isTargetLangNativeText(loaded.localizedDescription)) {
                translatedSummary = loaded.localizedDescription
                translatedName = loaded.localizedName
            }
            renderUi()
        }
    }

    private fun findInstalledMatch(list: List<YuePrefsClient.UserscriptEntry>): YuePrefsClient.UserscriptEntry? {
        if (extraInstalledId > 0L) {
            list.firstOrNull { it.id == extraInstalledId }?.let { return it }
        }
        if (extraCodeUrl.isNotBlank()) {
            list.firstOrNull { it.sourceUrl == extraCodeUrl }?.let { return it }
        }
        if (extraRepoFullName.isNotBlank()) {
            list.firstOrNull { it.sourceUrl.contains("/$extraRepoFullName/", ignoreCase = true) }?.let { return it }
        }
        if (extraName.isNotBlank()) {
            list.firstOrNull { it.name.equals(extraName, ignoreCase = true) }?.let { return it }
        }
        return null
    }

    private fun startAutoTranslateIfNeeded(d: ScriptDetails) {
        val rawName = d.name
        val rawDesc = d.description
        val needsNameTranslation = translatedName.isBlank() && needsTranslation(rawName, targetLangCode)
        val needsDescTranslation = translatedSummary.isBlank() && needsTranslation(rawDesc, targetLangCode)
        val needsReadmeIndices = d.readmeParagraphs.indices.filter { idx ->
            needsTranslation(d.readmeParagraphs[idx], targetLangCode)
        }

        if (!needsNameTranslation && !needsDescTranslation && needsReadmeIndices.isEmpty()) {
            showingTranslation = translatedName.isNotBlank() || translatedSummary.isNotBlank() || translatedReadme.isNotEmpty()
            updateTranslateHeaderButton()
            renderUi()
            return
        }

        isTranslating = true
        renderUi()

        activityScope.launch {
            val translatedResult = withContext(Dispatchers.IO) {
                val batch = mutableListOf<Pair<Int, String>>()
                if (needsNameTranslation) {
                    batch += -2 to rawName
                }
                if (needsDescTranslation) {
                    batch += -1 to rawDesc
                }
                var totalChars = rawDesc.length
                for (idx in needsReadmeIndices) {
                    val p = d.readmeParagraphs[idx]
                    if (totalChars + p.length > 3200) break
                    batch += idx to p
                    totalChars += p.length
                }
                if (batch.isEmpty()) return@withContext emptyMap<Int, String>()

                val out = HashMap<Int, String>(batch.size)
                var pos = 0
                while (pos < batch.size) {
                    var chunkChars = 0
                    val chunk = mutableListOf<Pair<Int, String>>()
                    while (pos < batch.size && chunk.size < 10 && chunkChars + batch[pos].second.length <= 1600) {
                        chunk += batch[pos]
                        chunkChars += batch[pos].second.length
                        pos++
                    }
                    if (chunk.isEmpty() && pos < batch.size) {
                        chunk += batch[pos].first to batch[pos].second.take(1500)
                        pos++
                    }
                    for ((k, v) in YueTranslator.translateBatch(chunk, targetLangCode, "auto")) {
                        out[k] = v.trim()
                    }
                }
                out
            }

            if (isFinishing || isDestroyed) return@launch
            isTranslating = false
            translatedResult[-2]?.takeIf { it.isNotBlank() }?.let { translatedName = it }
            translatedResult[-1]?.takeIf { it.isNotBlank() }?.let { translatedSummary = it }
            if (d.readmeParagraphs.isNotEmpty() && translatedResult.keys.any { it >= 0 }) {
                translatedReadme = d.readmeParagraphs.mapIndexed { idx, orig ->
                    translatedResult[idx]?.takeIf { it.isNotBlank() } ?: orig
                }
            }
            showingTranslation = translatedName.isNotBlank() || translatedSummary.isNotBlank() || translatedReadme.isNotEmpty()
            updateTranslateHeaderButton()
            renderUi()
        }
    }

    private fun toggleTranslation() {
        val d = details ?: return
        if (isTranslating) return
        val hasTranslated = translatedName.isNotBlank() || translatedSummary.isNotBlank() || translatedReadme.isNotEmpty()
        if (!hasTranslated) {
            showingTranslation = true
            startAutoTranslateIfNeeded(d)
            return
        }
        showingTranslation = !showingTranslation
        updateTranslateHeaderButton()
        renderUi()
    }

    private fun updateTranslateHeaderButton() {
        val hasAnyTranslated = translatedName.isNotBlank() || translatedSummary.isNotBlank() || translatedReadme.isNotEmpty()
        val active = showingTranslation && hasAnyTranslated
        translateHeaderBtn.setImageDrawable(
            YueIcons.stroke(
                this,
                YueIcons.TRANSLATE,
                if (active) palette.accent else palette.textPrimary,
                19f
            )
        )
        translateHeaderBtn.background = YueTheme.ripple(
            this,
            if (active) palette.accentSoft else Color.TRANSPARENT,
            22f,
            palette.isDark
        )
    }

    private fun renderUi() {
        bodyCol.removeAllViews()
        val d = details

        val title = when {
            showingTranslation && translatedName.isNotBlank() -> translatedName
            d != null && d.name.isNotBlank() -> d.name
            else -> extraName.ifBlank { getString(R.string.extensions_detail_title) }
        }
        val version = d?.version?.ifBlank { extraVersion }.orEmpty().ifBlank { extraVersion }
        val author = d?.author?.ifBlank { extraAuthor }.orEmpty().ifBlank { extraAuthor }
        val isInstalled = installedEntry != null

        // 1. Hero Card
        val heroCard = makeCard()
        val heroRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroRow.addView(YueIcons.iconView(this, YueIcons.CODE_SCRIPT, palette.accent, 24f, 48f).apply {
            background = YueTheme.rounded(palette.accentSoft, 14f, this@YueExtensionDetailActivity)
        })
        val heroText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(this@YueExtensionDetailActivity, 14f), 0, 0, 0)
        }
        val titleLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(YueTheme.text(this@YueExtensionDetailActivity, title, 16.5f, palette.textPrimary, medium = true),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (vn.tp.yue.ui.YueSheets.isOfficialExtension(author, extraCodeUrl.ifBlank { installedEntry?.sourceUrl.orEmpty() }, installedEntry?.namespace.orEmpty())) {
                addView(vn.tp.yue.ui.YueSheets.createVerifiedBadgeView(this@YueExtensionDetailActivity, palette, title, 19f).apply {
                    setPadding(YueTheme.dp(this@YueExtensionDetailActivity, 8f), 0, 0, 0)
                })
            }
        }
        heroText.addView(titleLine)
        val metaParts = mutableListOf<String>()
        if (author.isNotBlank()) metaParts += author
        if (version.isNotBlank()) metaParts += if (version.startsWith("v", true)) version else "v$version"
        if (extraStars > 0) metaParts += getString(R.string.extensions_stars_label, formatStars(extraStars))
        if (metaParts.isNotEmpty()) {
            heroText.addView(YueTheme.text(this, metaParts.joinToString(" \u2022 "), 12.5f, palette.textSecondary).apply {
                setPadding(0, YueTheme.dp(this@YueExtensionDetailActivity, 3f), 0, 0)
            })
        }
        if (isInstalled) {
            heroText.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, YueTheme.dp(this@YueExtensionDetailActivity, 8f), 0, 0)
                addView(YueTheme.text(this@YueExtensionDetailActivity, getString(R.string.extensions_store_installed), 11.5f, palette.accent, medium = true).apply {
                    background = YueTheme.rounded(palette.accentSoft, 10f, this@YueExtensionDetailActivity)
                    setPadding(
                        YueTheme.dp(this@YueExtensionDetailActivity, 10f),
                        YueTheme.dp(this@YueExtensionDetailActivity, 3f),
                        YueTheme.dp(this@YueExtensionDetailActivity, 10f),
                        YueTheme.dp(this@YueExtensionDetailActivity, 3f)
                    )
                })
            })
        }
        heroRow.addView(heroText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        heroCard.addView(heroRow)
        addCard(heroCard)

        if (extraLastError.isNotBlank()) {
            val errCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = YueTheme.rounded(YueTheme.withAlpha(palette.danger, 26), 18f, this@YueExtensionDetailActivity)
                setPadding(YueTheme.dp(this@YueExtensionDetailActivity, 16f), YueTheme.dp(this@YueExtensionDetailActivity, 12f),
                    YueTheme.dp(this@YueExtensionDetailActivity, 16f), YueTheme.dp(this@YueExtensionDetailActivity, 12f))
            }
            errCard.addView(YueTheme.text(this, getString(R.string.extensions_detail_runtime_error), 13f, palette.danger, medium = true))
            errCard.addView(YueTheme.text(this, extraLastError, 12.5f, palette.textPrimary).apply {
                setPadding(0, YueTheme.dp(this@YueExtensionDetailActivity, 4f), 0, 0)
            })
            addCard(errCard)
        }

        if (isLoadingDetails && d == null) {
            val loadingCard = makeCard()
            loadingCard.gravity = Gravity.CENTER
            loadingCard.addView(ProgressBar(this).apply { YueTheme.tintProgress(this, palette) })
            loadingCard.addView(YueTheme.text(this, getString(R.string.extensions_detail_loading_details), 13f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(this@YueExtensionDetailActivity, 10f), 0, 0)
            })
            addCard(loadingCard)
            renderBottomBar()
            return
        }

        // 2. Overview Card (with auto-translation banner & toggle pill)
        val overviewCard = makeCard()
        val overviewHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        overviewHeader.addView(
            YueTheme.text(this, getString(R.string.extensions_detail_overview), 14f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val hasTranslated = translatedName.isNotBlank() || translatedSummary.isNotBlank() || translatedReadme.isNotEmpty()
        val langDisplay = YueTranslator.labelFor(targetLangCode)
        val pillText = when {
            isTranslating -> getString(R.string.extensions_detail_translating)
            showingTranslation && hasTranslated -> getString(R.string.extensions_detail_translated_tag, langDisplay)
            else -> getString(R.string.extensions_detail_original_tag, langDisplay)
        }
        val pillBg = palette.accentSoft
        val pillFg = palette.accent
        overviewHeader.addView(YueTheme.text(this, pillText, 11.5f, pillFg, medium = true).apply {
            background = YueTheme.ripple(this@YueExtensionDetailActivity, pillBg, 10f, palette.isDark)
            setPadding(
                YueTheme.dp(this@YueExtensionDetailActivity, 10f),
                YueTheme.dp(this@YueExtensionDetailActivity, 4f),
                YueTheme.dp(this@YueExtensionDetailActivity, 10f),
                YueTheme.dp(this@YueExtensionDetailActivity, 4f)
            )
            setOnClickListener { toggleTranslation() }
        })
        overviewCard.addView(overviewHeader)

        val origDesc = d?.description?.ifBlank { extraDescription }.orEmpty().ifBlank { extraDescription }
        val displayDesc = when {
            showingTranslation && translatedSummary.isNotBlank() -> translatedSummary
            origDesc.isNotBlank() -> origDesc
            else -> getString(R.string.extensions_detail_no_desc)
        }
        overviewCard.addView(YueTheme.text(
            this,
            displayDesc,
            13.5f,
            if (origDesc.isBlank() && translatedSummary.isBlank()) palette.textSecondary else palette.textPrimary
        ).apply {
            setLineSpacing(YueTheme.dpF(this@YueExtensionDetailActivity, 3f), 1.0f)
            setPadding(0, YueTheme.dp(this@YueExtensionDetailActivity, 10f), 0, 0)
        })
        addCard(overviewCard)

        // 3. Detailed README Card (auto-translated)
        val readmeOrig = d?.readmeParagraphs.orEmpty()
        if (readmeOrig.isNotEmpty()) {
            val readmeCard = makeCard()
            readmeCard.addView(YueTheme.text(this, getString(R.string.extensions_detail_readme), 14f, palette.textPrimary, medium = true).apply {
                setPadding(0, 0, 0, YueTheme.dp(this@YueExtensionDetailActivity, 8f))
            })
            val linesToShow = if (showingTranslation && translatedReadme.isNotEmpty()) translatedReadme else readmeOrig
            for ((idx, paragraph) in linesToShow.withIndex()) {
                val isBullet = paragraph.startsWith("\u2022 ")
                readmeCard.addView(YueTheme.text(this, paragraph, 13f, palette.textSecondary).apply {
                    setLineSpacing(YueTheme.dpF(this@YueExtensionDetailActivity, 2.5f), 1.0f)
                    setPadding(
                        if (isBullet) YueTheme.dp(this@YueExtensionDetailActivity, 4f) else 0,
                        if (idx == 0) 0 else YueTheme.dp(this@YueExtensionDetailActivity, 6f),
                        0,
                        0
                    )
                })
            }
            addCard(readmeCard)
        }

        // 4. Target Websites Card
        val matchList = d?.matches.orEmpty().ifEmpty {
            extraMatch.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
        val sitesCard = makeCard()
        sitesCard.addView(YueTheme.text(this, getString(R.string.extensions_detail_websites), 14f, palette.textPrimary, medium = true).apply {
            setPadding(0, 0, 0, YueTheme.dp(this@YueExtensionDetailActivity, 8f))
        })
        if (matchList.isEmpty()) {
            sitesCard.addView(YueTheme.text(this, getString(R.string.extensions_detail_all_websites), 13f, palette.textSecondary))
        } else {
            for ((i, pattern) in matchList.take(12).withIndex()) {
                val friendly = if (pattern == "*://*/*" || pattern == "<all_urls>") {
                    getString(R.string.extensions_detail_all_websites)
                } else pattern
                sitesCard.addView(YueTheme.text(this, "\u2022 $friendly", 12.5f, palette.accent).apply {
                    setPadding(0, if (i == 0) 0 else YueTheme.dp(this@YueExtensionDetailActivity, 4f), 0, 0)
                })
            }
        }
        addCard(sitesCard)

        // 5. Technical Details & Permissions Card
        val techCard = makeCard()
        techCard.addView(YueTheme.text(this, getString(R.string.extensions_detail_tech), 14f, palette.textPrimary, medium = true).apply {
            setPadding(0, 0, 0, YueTheme.dp(this@YueExtensionDetailActivity, 8f))
        })
        if (version.isNotBlank()) addMetaRow(techCard, getString(R.string.extensions_detail_version), if (version.startsWith("v", true)) version else "v$version")
        if (author.isNotBlank()) addMetaRow(techCard, getString(R.string.extensions_detail_author), author)
        if (!d?.namespace.isNullOrBlank()) addMetaRow(techCard, getString(R.string.extensions_detail_namespace), d!!.namespace)
        if (!d?.license.isNullOrBlank()) addMetaRow(techCard, getString(R.string.extensions_detail_license), d!!.license)
        if (!d?.runAt.isNullOrBlank()) addMetaRow(techCard, getString(R.string.extensions_detail_run_at), d!!.runAt)
        if ((d?.requiresCount ?: 0) > 0) addMetaRow(techCard, getString(R.string.extensions_detail_requires), getString(R.string.extensions_detail_requires_count, d!!.requiresCount))
        if (!d?.excludes.isNullOrEmpty()) addMetaRow(techCard, getString(R.string.extensions_detail_excludes), d!!.excludes.take(6).joinToString("\n"))
        val grantDesc = formatGrants(d?.grants.orEmpty())
        addMetaRow(techCard, getString(R.string.extensions_detail_grants), grantDesc)
        val effectiveCodeUrl = d?.codeUrl?.ifBlank { extraCodeUrl }.orEmpty()
        if (effectiveCodeUrl.isNotBlank()) {
            addMetaRow(techCard, getString(R.string.extensions_detail_source), effectiveCodeUrl) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("url", effectiveCodeUrl))
                Toast.makeText(this, getString(R.string.extensions_detail_copied), Toast.LENGTH_SHORT).show()
            }
        }

        // Expandable source preview for transparency
        val preview = d?.codePreview.orEmpty()
        if (preview.isNotBlank()) {
            val toggleCodeBtn = YueTheme.text(
                this,
                getString(if (showCodePreview) R.string.extensions_detail_hide_code else R.string.extensions_detail_preview_code),
                12.5f,
                palette.accent,
                medium = true
            ).apply {
                background = YueTheme.ripple(this@YueExtensionDetailActivity, palette.accentSoft, 12f, palette.isDark)
                setPadding(
                    YueTheme.dp(this@YueExtensionDetailActivity, 12f),
                    YueTheme.dp(this@YueExtensionDetailActivity, 6f),
                    YueTheme.dp(this@YueExtensionDetailActivity, 12f),
                    YueTheme.dp(this@YueExtensionDetailActivity, 6f)
                )
                setOnClickListener {
                    showCodePreview = !showCodePreview
                    renderUi()
                }
            }
            techCard.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, YueTheme.dp(this@YueExtensionDetailActivity, 10f), 0, 0)
                addView(toggleCodeBtn)
            })
            if (showCodePreview) {
                techCard.addView(TextView(this).apply {
                    text = preview
                    textSize = 11f
                    typeface = Typeface.MONOSPACE
                    setTextColor(palette.textSecondary)
                    background = YueTheme.rounded(palette.bg, 12f, this@YueExtensionDetailActivity)
                    setPadding(
                        YueTheme.dp(this@YueExtensionDetailActivity, 10f),
                        YueTheme.dp(this@YueExtensionDetailActivity, 10f),
                        YueTheme.dp(this@YueExtensionDetailActivity, 10f),
                        YueTheme.dp(this@YueExtensionDetailActivity, 10f)
                    )
                    val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = YueTheme.dp(this@YueExtensionDetailActivity, 8f)
                    }
                    layoutParams = lp
                })
            }
        }
        addCard(techCard)

        renderBottomBar()
    }

    private fun renderBottomBar() {
        bottomBar.removeAllViews()
        val existing = installedEntry
        val effectiveCodeUrl = details?.codeUrl?.ifBlank { extraCodeUrl }.orEmpty()
        val canRemoteInstall = effectiveCodeUrl.startsWith("https://") || extraRepoFullName.isNotBlank()

        if (existing != null) {
            val removeBtn = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = YueTheme.ripple(this@YueExtensionDetailActivity, YueTheme.withAlpha(palette.danger, 28), 16f, palette.isDark)
                setPadding(
                    YueTheme.dp(this@YueExtensionDetailActivity, 16f),
                    YueTheme.dp(this@YueExtensionDetailActivity, 13f),
                    YueTheme.dp(this@YueExtensionDetailActivity, 16f),
                    YueTheme.dp(this@YueExtensionDetailActivity, 13f)
                )
                addView(YueIcons.iconView(this@YueExtensionDetailActivity, YueIcons.TRASH, palette.danger, 18f, 20f))
                addView(YueTheme.text(this@YueExtensionDetailActivity, getString(R.string.extensions_detail_uninstall), 14f, palette.danger, medium = true).apply {
                    setPadding(YueTheme.dp(this@YueExtensionDetailActivity, 6f), 0, 0, 0)
                })
                setOnClickListener { confirmUninstall(existing) }
            }
            if (canRemoteInstall) {
                bottomBar.addView(removeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = YueTheme.dp(this@YueExtensionDetailActivity, 10f)
                })
            } else {
                bottomBar.addView(removeBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                return
            }
        }

        if (canRemoteInstall) {
            val primaryLabel = getString(if (existing != null) R.string.extensions_detail_reinstall else R.string.install_now)
            val installBtn = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = YueTheme.ripple(this@YueExtensionDetailActivity, palette.accent, 16f, palette.isDark)
                setPadding(
                    YueTheme.dp(this@YueExtensionDetailActivity, 18f),
                    YueTheme.dp(this@YueExtensionDetailActivity, 13f),
                    YueTheme.dp(this@YueExtensionDetailActivity, 18f),
                    YueTheme.dp(this@YueExtensionDetailActivity, 13f)
                )
                val fg = YueTheme.onAccent(palette)
                addView(YueIcons.iconView(this@YueExtensionDetailActivity, YueIcons.DOWNLOAD, fg, 18f, 20f))
                addView(YueTheme.text(this@YueExtensionDetailActivity, primaryLabel, 14.5f, fg, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(YueTheme.dp(this@YueExtensionDetailActivity, 8f), 0, 0, 0)
                })
                setOnClickListener { triggerInstall(effectiveCodeUrl) }
            }
            bottomBar.addView(installBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun triggerInstall(resolvedCodeUrl: String) {
        if (resolvedCodeUrl.startsWith("https://")) {
            YueUserscriptsActivity.promptInstallFromUrl(this, resolvedCodeUrl, activityScope, palette) {
                setResult(RESULT_OK)
                activityScope.launch {
                    val refreshed = withContext(Dispatchers.IO) {
                        findInstalledMatch(YuePrefsClient.loadUserscripts(this@YueExtensionDetailActivity))
                    }
                    if (!isFinishing && !isDestroyed) {
                        installedEntry = refreshed
                        renderUi()
                    }
                }
            }
            return
        }
        if (extraRepoFullName.isBlank()) return
        Toast.makeText(this, getString(R.string.loading), Toast.LENGTH_SHORT).show()
        activityScope.launch {
            val found = withContext(Dispatchers.IO) {
                resolveAllScriptUrlsFromRepo(extraRepoFullName, extraDefaultBranch)
            }
            if (isFinishing || isDestroyed) return@launch
            when {
                found.isEmpty() -> {
                    Toast.makeText(this@YueExtensionDetailActivity, getString(R.string.extensions_store_no_script_found), Toast.LENGTH_SHORT).show()
                }
                found.size == 1 -> triggerInstall(found[0].second)
                else -> {
                    YueDialogs.showActionMenu(
                        ctx = this@YueExtensionDetailActivity,
                        title = getString(R.string.extensions_store_choose_script),
                        iconPath = YueIcons.CODE_SCRIPT,
                        palette = palette,
                        items = found.map { (name, rawUrl) ->
                            YueDialogs.MenuItem(name, YueIcons.CODE_SCRIPT) {
                                triggerInstall(rawUrl)
                            }
                        }
                    )
                }
            }
        }
    }

    private fun confirmUninstall(entry: YuePrefsClient.UserscriptEntry) {
        YueDialogs.showConfirm(
            ctx = this,
            title = getString(R.string.extensions_detail_uninstall),
            message = entry.name,
            positiveText = getString(R.string.delete),
            negativeText = getString(R.string.cancel),
            danger = true,
            iconPath = YueIcons.TRASH,
            palette = palette,
            onPositive = {
                YuePrefsClient.deleteUserscript(this, entry.id)
                YueUserscriptEngine.clearGmStore(this, entry.id)
                YueUserscriptEngine.invalidate()
                activityScope.launch(Dispatchers.IO) {
                    UserscriptAssetStore.pruneUnusedAssets(this@YueExtensionDetailActivity, YuePrefsClient.loadUserscripts(this@YueExtensionDetailActivity))
                }
                installedEntry = null
                setResult(RESULT_OK)
                Toast.makeText(this, getString(R.string.extensions_detail_removed, entry.name), Toast.LENGTH_SHORT).show()
                renderUi()
            }
        )
    }

    private fun openInBrowser(url: String) {
        if (!url.startsWith("https://")) return
        runCatching {
            startActivity(Intent(this, YueBrowserActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse(url)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            })
        }
    }

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueExtensionDetailActivity)
        setPadding(
            YueTheme.dp(this@YueExtensionDetailActivity, 16f),
            YueTheme.dp(this@YueExtensionDetailActivity, 14f),
            YueTheme.dp(this@YueExtensionDetailActivity, 16f),
            YueTheme.dp(this@YueExtensionDetailActivity, 14f)
        )
    }

    private fun addCard(card: View) {
        bodyCol.addView(card, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = YueTheme.dp(this@YueExtensionDetailActivity, 10f)
        })
    }

    private fun addMetaRow(card: LinearLayout, label: String, value: String, onClick: (() -> Unit)? = null) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, YueTheme.dp(this@YueExtensionDetailActivity, 5f), 0, YueTheme.dp(this@YueExtensionDetailActivity, 5f))
            if (onClick != null) setOnClickListener { onClick() }
        }
        row.addView(
            YueTheme.text(this, label, 12.5f, palette.textSecondary),
            LinearLayout.LayoutParams(YueTheme.dp(this, 108f), LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        row.addView(
            YueTheme.text(this, value, 12.5f, if (onClick != null) palette.accent else palette.textPrimary).apply {
                maxLines = 14
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        card.addView(row)
    }

    private fun parseFullScriptDetails(
        rawScript: String,
        resolvedCodeUrl: String,
        readmeParagraphs: List<String>,
        existing: YuePrefsClient.UserscriptEntry?
    ): ScriptDetails {
        var name = extraName.ifBlank { existing?.name.orEmpty() }
        var locName = ""
        var version = extraVersion.ifBlank { existing?.version.orEmpty() }
        var author = extraAuthor.ifBlank { existing?.author.orEmpty() }
        var license = ""
        var desc = extraDescription.ifBlank { existing?.description.orEmpty() }
        var locDesc = ""
        var runAt = existing?.runAt.orEmpty()
        var homeUrl = extraHomeUrl
        var namespace = existing?.namespace.orEmpty()
        val matches = LinkedHashSet<String>()
        val excludes = LinkedHashSet<String>()
        val grants = LinkedHashSet<String>()
        var reqCount = 0

        if (extraMatch.isNotBlank()) {
            extraMatch.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { matches += it }
        }
        if (existing != null) {
            existing.matchRules.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { matches += it }
            existing.includeRules.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { matches += it }
            existing.excludeRules.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { excludes += it }
            val parsedMeta = UserscriptAssetStore.parseMetaJson(existing.metaJson)
            grants += parsedMeta.grants
            reqCount = parsedMeta.requires.size
            if (homeUrl.isBlank()) homeUrl = parsedMeta.homepageUrl
        }

        val start = rawScript.indexOf("==UserScript==")
        val end = rawScript.indexOf("==/UserScript==")
        if (start >= 0 && end > start) {
            val block = rawScript.substring(start, end)
            val langPrefix = targetLangCode.lowercase(Locale.ROOT).substringBefore('-')
            var scriptReqCount = 0
            for (line in block.lines()) {
                val m = HEADER_TAG_RE.matchEntire(line.trim()) ?: continue
                val key = m.groupValues[1].lowercase(Locale.ROOT)
                val value = m.groupValues[2].trim()
                if (value.isEmpty()) continue
                when {
                    key == "name" -> if (extraName.isBlank() || extraCodeUrl.isBlank()) name = value
                    key == "name:$langPrefix" || key == "name:${targetLangCode.lowercase(Locale.ROOT)}" -> locName = value
                    key == "version" -> if (version.isBlank()) version = value
                    key == "author" -> if (author.isBlank()) author = value
                    key == "namespace" -> if (namespace.isBlank()) namespace = value
                    key == "license" -> if (license.isBlank()) license = value
                    key == "description" -> desc = value
                    key == "description:$langPrefix" || key == "description:${targetLangCode.lowercase(Locale.ROOT)}" -> locDesc = value
                    key == "run-at" -> runAt = value
                    key == "homepageurl" || key == "homepage" || key == "website" || key == "supporturl" -> if (homeUrl.isBlank()) homeUrl = value
                    key == "match" || key == "include" -> matches += value
                    key == "exclude" || key == "exclude-match" -> excludes += value
                    key == "grant" -> grants += value
                    key == "require" -> scriptReqCount++
                }
            }
            if (scriptReqCount > 0) reqCount = scriptReqCount
        }

        if (homeUrl.isBlank() && extraRepoFullName.isNotBlank()) {
            homeUrl = "https://github.com/$extraRepoFullName"
        }

        val previewLines = if (rawScript.isNotBlank()) {
            rawScript.lines().take(90).joinToString("\n").take(4500)
        } else ""

        return ScriptDetails(
            name = name.ifBlank { getString(R.string.extensions_detail_title) },
            localizedName = locName,
            version = version,
            author = author,
            license = license,
            description = desc,
            localizedDescription = locDesc,
            runAt = runAt.ifBlank { "document-end" },
            homeUrl = homeUrl,
            codeUrl = resolvedCodeUrl,
            namespace = namespace,
            matches = matches.toList(),
            excludes = excludes.toList(),
            grants = grants.toList(),
            requiresCount = reqCount,
            readmeParagraphs = readmeParagraphs,
            codePreview = previewLines
        )
    }

    private fun fetchRepoReadme(resolvedCodeUrl: String): List<String> {
        val repoInfo = extractGitHubRepo(resolvedCodeUrl) ?: return emptyList()
        val (fullName, branch) = repoInfo
        val candidates = mutableListOf<String>()
        // A script kept in a sub-folder may ship its own doc next to it: `dir/name.user.js` -> `dir/name.md`.
        val rawMatch = RAW_GH_RE.matchEntire(resolvedCodeUrl)
        if (rawMatch != null && resolvedCodeUrl.endsWith(".user.js")) {
            candidates += resolvedCodeUrl.removeSuffix(".user.js") + ".md"
        }
        // The browser's own repo README describes Yue Browser itself, not the extension.
        if (!fullName.equals(YUE_REPO_FULL_NAME, ignoreCase = true)) {
            candidates += listOf(
                "https://raw.githubusercontent.com/$fullName/$branch/README.md",
                "https://raw.githubusercontent.com/$fullName/$branch/readme.md",
                "https://raw.githubusercontent.com/$fullName/$branch/README.MD"
            )
        }
        for (u in candidates) {
            val md = httpGetText(u, 64 * 1024)
            if (!md.isNullOrBlank()) {
                val clean = cleanMarkdownToParagraphs(md)
                if (clean.isNotEmpty()) return clean
            }
        }
        return emptyList()
    }

    private fun extractGitHubRepo(codeUrl: String): Pair<String, String>? {
        if (extraRepoFullName.isNotBlank()) {
            return extraRepoFullName to extraDefaultBranch
        }
        RAW_GH_RE.matchEntire(codeUrl)?.let { m ->
            return "${m.groupValues[1]}/${m.groupValues[2]}" to m.groupValues[3]
        }
        GH_WEB_RE.matchEntire(extraHomeUrl)?.let { m ->
            return "${m.groupValues[1]}/${m.groupValues[2]}" to extraDefaultBranch
        }
        return null
    }

    private fun cleanMarkdownToParagraphs(markdown: String): List<String> {
        val out = mutableListOf<String>()
        val paraBuf = StringBuilder()
        var inCodeFence = false
        var totalChars = 0

        fun flushPara() {
            val s = paraBuf.toString().trim().replace(MULTI_SPACE_RE, " ")
            paraBuf.setLength(0)
            if (s.length < 4) return
            if (totalChars + s.length > 2600) return
            out += s
            totalChars += s.length
        }

        for (rawLine in markdown.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                flushPara()
                inCodeFence = !inCodeFence
                continue
            }
            if (inCodeFence) continue
            if (trimmed.isEmpty() || trimmed == "---" || trimmed == "***" || trimmed == "===") {
                flushPara()
                continue
            }
            var line = trimmed
                .replace(MD_BADGE_LINK_RE, "")
                .replace(MD_IMAGE_RE, "")
                .replace(MD_LINK_RE, "$1")
                .replace(HTML_TAG_RE, " ")
                .replace(MD_STYLE_RE, "")
                .trim()
            if (line.isEmpty() || line.startsWith("http://") || line.startsWith("https://")) continue

            val isHeading = line.startsWith("#")
            val isBullet = line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ")
            if (isHeading) {
                flushPara()
                line = line.trimStart('#').trim()
                if (line.length >= 2 && totalChars + line.length <= 2600) {
                    out += line
                    totalChars += line.length
                }
                continue
            }
            if (isBullet) {
                flushPara()
                line = "\u2022 " + line.substring(2).trim()
                if (line.length >= 4 && totalChars + line.length <= 2600) {
                    out += line
                    totalChars += line.length
                }
                continue
            }
            if (line.startsWith(">")) {
                line = line.trimStart('>').trim()
            }
            if (paraBuf.isNotEmpty()) paraBuf.append(' ')
            paraBuf.append(line)
            if (totalChars >= 2400 || out.size >= 16) break
        }
        flushPara()
        return out
    }

    private fun resolveFirstScriptUrl(fullName: String, branch: String): String =
        resolveAllScriptUrlsFromRepo(fullName, branch).firstOrNull()?.second.orEmpty()

    private fun resolveAllScriptUrlsFromRepo(fullName: String, branch: String): List<Pair<String, String>> {
        val raw = httpGetText("https://api.github.com/repos/$fullName/contents", 256 * 1024) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = mutableListOf<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("type") != "file") continue
                val name = obj.optString("name", "")
                val path = obj.optString("path", name)
                val lower = name.lowercase(Locale.ROOT)
                if (lower.endsWith(".user.js") && !lower.endsWith(".dev.user.js")) {
                    val encodedPath = path.split("/").joinToString("/") { Uri.encode(it) }
                    list += name to "https://raw.githubusercontent.com/$fullName/$branch/$encodedPath"
                }
            }
            list
        }.getOrDefault(emptyList())
    }

    private fun httpGetText(urlStr: String, maxBytes: Int): String? {
        if (!urlStr.startsWith("https://") || YueNative.nativeIsLoopbackOrPrivate(urlStr)) return null
        var conn: HttpURLConnection? = null
        return runCatching {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "YueBrowser-Store/1.0")
            }
            if (conn!!.responseCode !in 200..299) return@runCatching null
            conn!!.inputStream.bufferedReader().use { it.readText().take(maxBytes) }
        }.getOrNull().also {
            conn?.disconnect()
        }
    }

    private fun formatGrants(grants: List<String>): String {
        val active = grants.filter { !it.equals("none", ignoreCase = true) }
        if (active.isEmpty()) return getString(R.string.extensions_detail_grant_none)
        val notes = LinkedHashSet<String>()
        for (g in active) {
            when {
                g.contains("xmlhttpRequest", ignoreCase = true) ->
                    notes += getString(R.string.extensions_detail_grant_net)
                g.contains("Value", ignoreCase = true) ->
                    notes += getString(R.string.extensions_detail_grant_storage)
                g.equals("unsafeWindow", ignoreCase = true) ->
                    notes += getString(R.string.extensions_detail_grant_page)
                else ->
                    notes += getString(R.string.extensions_detail_grant_dom)
            }
        }
        return "${active.joinToString(", ")}\n${notes.joinToString("\n")}"
    }

    private fun isTargetLangNativeText(text: String): Boolean {
        if (targetLangCode.startsWith("vi", ignoreCase = true)) {
            return VIET_DIACRITIC_RE.containsMatchIn(text)
        }
        return targetLangCode.startsWith("en", ignoreCase = true) && !NON_ASCII_LETTER_RE.containsMatchIn(text)
    }

    private fun needsTranslation(text: String, targetLang: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length < 3) return false
        if (targetLang.startsWith("vi", ignoreCase = true)) {
            return !VIET_DIACRITIC_RE.containsMatchIn(trimmed)
        }
        if (targetLang.startsWith("en", ignoreCase = true)) {
            return NON_ASCII_LETTER_RE.containsMatchIn(trimmed)
        }
        return true
    }

    private fun formatStars(stars: Int): String = when {
        stars <= 0 -> ""
        stars >= 1000 -> String.format(Locale.US, "%.1fk", stars / 1000f)
        else -> stars.toString()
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
        const val EXTRA_NAME = "ext_name"
        const val EXTRA_VERSION = "ext_version"
        const val EXTRA_DESCRIPTION = "ext_description"
        const val EXTRA_AUTHOR = "ext_author"
        const val EXTRA_STARS = "ext_stars"
        const val EXTRA_MATCH = "ext_match"
        const val EXTRA_CODE_URL = "ext_code_url"
        const val EXTRA_HOME_URL = "ext_home_url"
        const val EXTRA_REPO_FULL_NAME = "ext_repo_full_name"
        const val EXTRA_DEFAULT_BRANCH = "ext_default_branch"
        const val EXTRA_INSTALLED_ID = "ext_installed_id"
        const val EXTRA_LAST_ERROR = "ext_last_error"
        const val EXTRA_TRANSLATED_NAME = "ext_tr_name"
        const val EXTRA_TRANSLATED_DESC = "ext_tr_desc"

        private val HEADER_TAG_RE = Regex("""^//\s*@([A-Za-z0-9:_-]+)\s+(.+)$""")
        private const val YUE_REPO_FULL_NAME = "doccosau/Yue-Browser"
        private val RAW_GH_RE = Regex("""^https://raw\.githubusercontent\.com/([^/]+)/([^/]+)/([^/]+)/.+$""")
        private val GH_WEB_RE = Regex("""^https://github\.com/([^/]+)/([^/?#]+).*$""")
        private val MD_BADGE_LINK_RE = Regex("""\[!\[[^\]]*]\([^)]*\)]\([^)]*\)""")
        private val MD_IMAGE_RE = Regex("""!\[[^\]]*]\([^)]*\)""")
        private val MD_LINK_RE = Regex("""\[([^\]]+)]\([^)]*\)""")
        private val HTML_TAG_RE = Regex("""<[^>]+>""")
        private val MD_STYLE_RE = Regex("""[*_`~]+""")
        private val MULTI_SPACE_RE = Regex("""\s+""")
        private val VIET_DIACRITIC_RE = Regex("""[\u00C0-\u1EF9]""")
        private val NON_ASCII_LETTER_RE = Regex("""[^\u0000-\u007F]""")
    }
}
