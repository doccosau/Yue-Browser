package vn.tp.yue.core

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.dns.YueSecureDnsActivity
import vn.tp.yue.downloads.DownloadCoordinator
import vn.tp.yue.downloads.YueDownloadsActivity
import vn.tp.yue.media.BackgroundMediaController
import vn.tp.yue.media.MediaPlaybackService
import vn.tp.yue.media.MediaSnifferRegistry
import vn.tp.yue.media.PipController
import vn.tp.yue.media.YueCinemaActivity
import vn.tp.yue.media.YueMediaSnifferSheet
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.qr.YueQrScannerActivity
import vn.tp.yue.shields.ElementBlocker
import vn.tp.yue.shields.ShieldsManager
import vn.tp.yue.shields.YueShieldsActivity
import vn.tp.yue.ui.BrowserLayoutPreset
import vn.tp.yue.ui.YueBookmarksActivity
import vn.tp.yue.ui.YueHistoryActivity
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueNtpView
import vn.tp.yue.ui.YueOmniboxOverlay
import vn.tp.yue.ui.YueSettingsActivity
import vn.tp.yue.ui.YueSheets
import vn.tp.yue.ui.YueSourceViewerActivity
import vn.tp.yue.ui.YueSwipeRefreshLayout
import vn.tp.yue.ui.YueTabSwitcherView
import vn.tp.yue.ui.YueTheme
import vn.tp.yue.ui.YueToolbarHost
import vn.tp.yue.ui.YueVoiceSearchActivity

/**
 * Core browser shell supporting:
 * - 6 switchable modern layouts (Via Classic, Chrome Modern, Brave Compact, Firefox Clean, Vivaldi Tabs, Tịch Phong Zen)
 * - 6 surface themes (including Tịch Phong Mist/Ink & AMOLED) + 5 accent palettes + bilingual vi/en
 * - Hardened WebView (HTTPS-First with explicit warning, SSL bypass indicator, real OAuth popups, OnCancelListener on permissions)
 * - QR scanner, HTML Source Viewer, Global + Per-site User-Agent, Via-style safe App Link launcher
 */
open class YueBrowserActivity : Activity() {

    protected open val isIncognito: Boolean = false

    protected val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected lateinit var tabManager: TabManager
    protected lateinit var palette: YueTheme.Palette
    protected var currentPreset: BrowserLayoutPreset = BrowserLayoutPreset.DEFAULT

    private lateinit var rootStack: FrameLayout
    private lateinit var mainColumn: LinearLayout
    private lateinit var toolbarHost: YueToolbarHost
    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var findCountTv: TextView
    private lateinit var translateBar: LinearLayout
    private lateinit var translateStatusTv: TextView
    private lateinit var translateLangBtn: TextView
    private lateinit var translateToggleBtn: TextView
    private var translateActive = false
    private var translateShowOriginal = false
    private lateinit var swipeRefresh: YueSwipeRefreshLayout
    private lateinit var viewportContainer: FrameLayout
    private lateinit var ntpView: YueNtpView
    protected lateinit var fullscreenVideoContainer: FrameLayout
    private lateinit var tabSwitcher: YueTabSwitcherView
    private lateinit var omniboxOverlay: YueOmniboxOverlay

    protected var activeCustomView: View? = null
    protected var activeCustomCallback: WebChromeClient.CustomViewCallback? = null
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private val httpAllowedHosts = mutableSetOf<String>()
    private val mediaSnifferRegistry = MediaSnifferRegistry()
    private lateinit var bgMediaController: BackgroundMediaController
    private var pipVideoW = 16
    private var pipVideoH = 9
    private var pipEnteringFromFullscreen = false
    private var lastPipParamsKey = ""
    private var launchingInternalActivity = false
    @Volatile
    private var bgPlayEnabledCache = true
    @Volatile
    private var autoPipEnabledCache = true
    private var notifPermissionRequested = false

    private val browserPipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val tab = tabManager.activeTab() ?: return
            val wv = tab.webView ?: return
            when (intent?.action) {
                PipController.ACTION_BROWSER_REW -> bgMediaController.sendControl(wv, "SEEK_BY", "-10")
                PipController.ACTION_BROWSER_TOGGLE -> bgMediaController.sendControl(wv, "TOGGLE")
                PipController.ACTION_BROWSER_FWD -> bgMediaController.sendControl(wv, "SEEK_BY", "10")
                PipController.ACTION_BROWSER_BG_AUDIO -> switchPipToBackgroundAudio(tab)
            }
        }
    }

    private fun switchPipToBackgroundAudio(tab: TabManager.BrowserTab) {
        // Ensure background audio stays alive when closing PiP window -> seamless YouTube-Premium-style handoff!
        bgPlayEnabledCache = true
        YuePrefsClient.putBool(this, YuePrefsClient.KEY_BG_PLAY, true)
        bgMediaController.sendControl(tab.webView, "SET_BG", "true")
        bgMediaController.onAppEnteringBackground(tab)
        if (activeCustomView != null) {
            try { activeCustomCallback?.onCustomViewHidden() } catch (_: RuntimeException) {}
        }
        moveTaskToBack(true)
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tabManager = TabManager(isIncognito)
        bgPlayEnabledCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_BG_PLAY, true)
        autoPipEnabledCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_PIP, true)
        palette = YueTheme.resolve(this, isIncognito)
        currentPreset = BrowserLayoutPreset.fromId(
            YuePrefsClient.getInt(this, YuePrefsClient.KEY_LAYOUT_PRESET, BrowserLayoutPreset.DEFAULT.id)
        )
        YueTheme.applySystemBars(this, palette)

        bgMediaController = BackgroundMediaController(
            this,
            mediaSnifferRegistry,
            object : BackgroundMediaController.Callbacks {
                override fun onMediaStateUpdated(tab: TabManager.BrowserTab, playing: Boolean, isVideo: Boolean, videoW: Int, videoH: Int) {
                    if (videoW > 0 && videoH > 0) {
                        pipVideoW = videoW
                        pipVideoH = videoH
                    }
                    runOnUiThread {
                        if (playing && bgPlayEnabledCache) {
                            ensureNotificationPermissionForMedia()
                        }
                        updateBrowserPipParams(playing)
                        refreshToolbarOnly()
                    }
                }

                override fun onSniffedMediaAdded(tab: TabManager.BrowserTab) {
                    runOnUiThread { refreshToolbarOnly() }
                }

                override fun onElementBlockedSelector(host: String, selector: String) {
                    val rule = "$host##$selector"
                    activityScope.launch {
                        ShieldsManager.appendCustomRuleAndRebuild(this@YueBrowserActivity, rule)
                        Toast.makeText(this@YueBrowserActivity, getString(R.string.shields_element_blocked, host), Toast.LENGTH_SHORT).show()
                    }
                }

                override fun onTranslateMessage(tab: TabManager.BrowserTab, type: String, payload: org.json.JSONObject) {
                    when (type) {
                        "TRANSLATE_PROGRESS" -> runOnUiThread {
                            if (tab.id == tabManager.activeTab()?.id) {
                                translateStatusTv.text = getString(R.string.translate_translating)
                            }
                        }
                        "TRANSLATE_DONE" -> runOnUiThread {
                            if (tab.id == tabManager.activeTab()?.id) {
                                val langLabel = YueTranslator.labelFor(YueTranslator.defaultTargetLang(this@YueBrowserActivity))
                                translateStatusTv.text = getString(R.string.translate_translated, langLabel)
                                translateToggleBtn.text = getString(R.string.translate_show_original)
                                translateShowOriginal = false
                            }
                        }
                        "TRANSLATE_BATCH" -> {
                            val seq = payload.optInt("seq", 0)
                            val batchId = payload.optString("batchId", "")
                            val tl = payload.optString("tl", "vi")
                            val arr = payload.optJSONArray("items") ?: return
                            val list = ArrayList<Pair<Int, String>>(arr.length())
                            for (i in 0 until arr.length()) {
                                val it = arr.optJSONObject(i) ?: continue
                                list.add(it.optInt("i") to it.optString("t"))
                            }
                            activityScope.launch(Dispatchers.IO) {
                                val translated = YueTranslator.translateBatch(list, tl)
                                val outArr = org.json.JSONArray()
                                for ((nodeIdx, trText) in translated) {
                                    outArr.put(org.json.JSONObject().put("i", nodeIdx).put("t", trText))
                                }
                                runOnUiThread {
                                    tab.webView?.evaluateJavascript(
                                        "if(window.__yueTranslateApi){window.__yueTranslateApi.applyBatch($seq,${org.json.JSONObject.quote(batchId)},$outArr);}",
                                        null
                                    )
                                }
                            }
                        }
                    }
                }
            }
        )
        MediaPlaybackService.commandListener = { cmd, arg ->
            val lastMediaId = bgMediaController.latestMedia?.tabId ?: -1
            val targetTab = tabManager.findTabById(lastMediaId)
                ?: tabManager.tabs.firstOrNull { it.isMediaProtected() }
                ?: tabManager.activeTab()
            bgMediaController.sendControl(targetTab?.webView, cmd, arg.toString())
        }
        val pipFilter = IntentFilter().apply {
            addAction(PipController.ACTION_BROWSER_REW)
            addAction(PipController.ACTION_BROWSER_TOGGLE)
            addAction(PipController.ACTION_BROWSER_FWD)
            addAction(PipController.ACTION_BROWSER_BG_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(browserPipReceiver, pipFilter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(browserPipReceiver, pipFilter)
        }

        buildChrome()
        restoreOrInitTabs(if (savedInstanceState == null) intent else null)
        refreshUi()
        if (!isIncognito) {
            vn.tp.yue.ota.YueOtaUpdater.checkSilentlyIfDue(this, activityScope)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)?.let { url ->
            val tab = tabManager.createTab(url, makeActive = true)
            attachAndLoadTab(tab, url)
            refreshUi()
        }
    }

    private fun buildChrome() {
        rootStack = FrameLayout(this).apply { setBackgroundColor(palette.bg) }
        mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        WindowInsetsControllerCompat.applySystemInsets(mainColumn, applyTop = true, applyBottom = true)

        toolbarHost = YueToolbarHost(this, object : YueToolbarHost.Callbacks {
            override fun onBackClicked() = handleToolbarBack()
            override fun onForwardClicked() { tabManager.activeTab()?.webView?.goForward() }
            override fun onHomeClicked() = navigateActiveTab("yue://newtab")
            override fun onOmniboxClicked() {
                omniboxOverlay.applyPalette(palette)
                omniboxOverlay.show(tabManager.activeTab()?.url ?: "")
            }
            override fun onSecurityBadgeClicked() {
                val tab = tabManager.activeTab() ?: return
                YueSheets.showSiteInfoSheet(
                    this@YueBrowserActivity,
                    palette,
                    tab.url,
                    tab.sslBypassedHost.isNotEmpty(),
                    isIncognito
                ) { reloadActiveTabWithFreshUa() }
            }
            override fun onPipChipClicked() { enterVideoPipNow(fromAuto = false) }
            override fun onMediaChipClicked() = onOpenMediaSniffer()
            override fun onReloadOrStopClicked() {
                val tab = tabManager.activeTab() ?: return
                val wv = tab.webView ?: return
                if (tab.isLoading) wv.stopLoading() else reloadActiveTabWithFreshUa()
            }
            override fun onTabSwitcherClicked() = openTabSwitcher()
            override fun onTabSwitcherLongClicked() = showQuickTabDialog()
            override fun onSelectTabIndex(index: Int) = switchToTabIndex(index)
            override fun onNewTabClicked() = openNewTab("yue://newtab")
            override fun onMenuClicked(anchor: View) = openBottomMenu()
            override fun onSwipeTabDelta(delta: Int) {
                if (tabManager.tabs.size <= 1) return
                val next = (tabManager.activeIndex + delta).coerceIn(0, tabManager.tabs.lastIndex)
                if (next != tabManager.activeIndex) switchToTabIndex(next)
            }
        })
        toolbarHost.rebuild(this, currentPreset, palette)

        findBar = buildFindBar()
        translateBar = buildTranslateBar()

        viewportContainer = FrameLayout(this).apply { setBackgroundColor(palette.bg) }
        ntpView = YueNtpView(this, isIncognito, object : YueNtpView.Callbacks {
            override fun onSearchClicked() {
                omniboxOverlay.applyPalette(palette)
                omniboxOverlay.show("")
            }
            override fun onVoiceClicked() = launchVoiceSearch()
            override fun onQrClicked() = launchQrScanner()
            override fun onShortcutClicked(url: String) = navigateActiveTab(url)
            override fun onShieldsClicked() = onOpenShields()
            override fun onDnsClicked() = onOpenSecureDns()
            override fun onCustomizeClicked() {
                YueSheets.showNtpCustomizeSheet(
                    this@YueBrowserActivity,
                    palette,
                    onChanged = { refreshUi() },
                    onOpenAppearanceSettings = { openSettingsPage(YueSettingsActivity.PAGE_KEY_APPEARANCE) }
                )
            }
        })
        viewportContainer.addView(ntpView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))

        swipeRefresh = YueSwipeRefreshLayout(this).apply {
            applyPalette(palette)
            addView(viewportContainer, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
            canStartRefresh = {
                val tab = tabManager.activeTab()
                activeCustomView == null && !isInPictureInPictureMode &&
                    tab != null && !tab.isNtp && !tab.isVideoProtected() && (tab.webView?.scrollY ?: 0) == 0
            }
            onRefreshListener = {
                reloadActiveTabWithFreshUa()
                postDelayed({ setRefreshing(false) }, 900L)
            }
        }

        mainColumn.addView(toolbarHost.topSlot)
        mainColumn.addView(translateBar)
        mainColumn.addView(findBar)
        mainColumn.addView(swipeRefresh, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        mainColumn.addView(toolbarHost.bottomSlot)

        fullscreenVideoContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        tabSwitcher = YueTabSwitcherView(this, isIncognito, object : YueTabSwitcherView.Callbacks {
            override fun onNewTab() = openNewTab("yue://newtab")
            override fun onSwitchIncognito() = switchIncognitoWindow()
            override fun onSelectTab(index: Int) = switchToTabIndex(index)
            override fun onCloseTab(index: Int) {
                tabManager.closeTabAt(index) { onBeforeWebViewDestroy(it) }
                if (tabManager.tabs.isEmpty()) {
                    tabManager.createTab("yue://newtab", makeActive = true)
                }
                tabSwitcher.show(palette, tabManager.tabs, tabManager.activeIndex)
                refreshUi()
                persistTabsAsync()
            }
            override fun onCloseAllTabs() {
                tabManager.closeAllTabs { onBeforeWebViewDestroy(it) }
                tabManager.createTab("yue://newtab", makeActive = true)
                refreshUi()
                persistTabsAsync()
            }
            override fun onDismiss() {}
        })
        WindowInsetsControllerCompat.applySystemInsets(tabSwitcher, applyTop = true, applyBottom = true)

        omniboxOverlay = YueOmniboxOverlay(this, isIncognito, activityScope, object : YueOmniboxOverlay.Callbacks {
            override fun onSubmit(input: String) = openUserInput(input)
            override fun onVoiceClicked() = launchVoiceSearch()
            override fun onQrClicked() = launchQrScanner()
            override fun onDismiss() {}
        })
        WindowInsetsControllerCompat.applySystemInsets(omniboxOverlay, applyTop = true, applyBottom = true)

        rootStack.addView(mainColumn, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        rootStack.addView(fullscreenVideoContainer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        rootStack.addView(tabSwitcher, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        rootStack.addView(omniboxOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        setContentView(rootStack)
    }

    private fun buildFindBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.surface)
            visibility = View.GONE
            setPadding(YueTheme.dp(this@YueBrowserActivity, 10f), YueTheme.dp(this@YueBrowserActivity, 4f),
                YueTheme.dp(this@YueBrowserActivity, 6f), YueTheme.dp(this@YueBrowserActivity, 4f))
        }
        findInput = EditText(this).apply {
            hint = getString(R.string.find_hint)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            isSingleLine = true
            textSize = 14f
            background = null
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString() ?: ""
                    tabManager.activeTab()?.webView?.findAllAsync(q)
                }
            })
        }
        findCountTv = YueTheme.text(this, "", 12f, palette.textSecondary)
        val prevBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.BACK, palette.textPrimary, 18f))
            background = YueTheme.ripple(this@YueBrowserActivity, 0, 19f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 38f), YueTheme.dp(this@YueBrowserActivity, 38f))
            setOnClickListener { tabManager.activeTab()?.webView?.findNext(false) }
        }
        val nextBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.FORWARD, palette.textPrimary, 18f))
            background = YueTheme.ripple(this@YueBrowserActivity, 0, 19f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 38f), YueTheme.dp(this@YueBrowserActivity, 38f))
            setOnClickListener { tabManager.activeTab()?.webView?.findNext(true) }
        }
        val closeBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.CLOSE, palette.textPrimary, 18f))
            background = YueTheme.ripple(this@YueBrowserActivity, 0, 19f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 38f), YueTheme.dp(this@YueBrowserActivity, 38f))
            setOnClickListener {
                bar.visibility = View.GONE
                tabManager.activeTab()?.webView?.clearMatches()
            }
        }
        bar.addView(findInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(findCountTv)
        bar.addView(prevBtn)
        bar.addView(nextBtn)
        bar.addView(closeBtn)
        return bar
    }

    private fun buildTranslateBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.surface)
            visibility = View.GONE
            setPadding(YueTheme.dp(this@YueBrowserActivity, 10f), YueTheme.dp(this@YueBrowserActivity, 6f),
                YueTheme.dp(this@YueBrowserActivity, 6f), YueTheme.dp(this@YueBrowserActivity, 6f))
        }
        val ic = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.TRANSLATE, palette.accent, 18f))
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 28f), YueTheme.dp(this@YueBrowserActivity, 28f))
        }
        translateStatusTv = YueTheme.text(this, getString(R.string.translate_page), 12.5f, palette.textPrimary, medium = true).apply {
            setPadding(YueTheme.dp(this@YueBrowserActivity, 6f), 0, YueTheme.dp(this@YueBrowserActivity, 6f), 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        translateLangBtn = YueTheme.text(this, YueTranslator.labelFor(YueTranslator.defaultTargetLang(this)), 12f, palette.accent, medium = true).apply {
            background = YueTheme.ripple(this@YueBrowserActivity, palette.accentSoft, 12f, palette.isDark)
            setPadding(YueTheme.dp(this@YueBrowserActivity, 8f), YueTheme.dp(this@YueBrowserActivity, 5f),
                YueTheme.dp(this@YueBrowserActivity, 8f), YueTheme.dp(this@YueBrowserActivity, 5f))
            setOnClickListener { showTranslateLanguagePicker() }
        }
        translateToggleBtn = YueTheme.text(this, getString(R.string.translate_show_original), 12f, palette.textPrimary, medium = true).apply {
            background = YueTheme.ripple(this@YueBrowserActivity, palette.pillBg, 12f, palette.isDark)
            setPadding(YueTheme.dp(this@YueBrowserActivity, 9f), YueTheme.dp(this@YueBrowserActivity, 5f),
                YueTheme.dp(this@YueBrowserActivity, 9f), YueTheme.dp(this@YueBrowserActivity, 5f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = YueTheme.dp(this@YueBrowserActivity, 6f)
            }
            setOnClickListener {
                val wv = tabManager.activeTab()?.webView ?: return@setOnClickListener
                if (!translateShowOriginal) {
                    translateShowOriginal = true
                    wv.evaluateJavascript("if(window.__yueTranslateApi)window.__yueTranslateApi.restoreOriginal();", null)
                    text = getString(R.string.translate_apply)
                    translateStatusTv.text = getString(R.string.translate_page)
                } else {
                    startPageTranslation()
                }
            }
        }
        val closeBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.CLOSE, palette.textSecondary, 17f))
            background = YueTheme.ripple(this@YueBrowserActivity, 0, 18f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 34f), YueTheme.dp(this@YueBrowserActivity, 34f)).apply {
                marginStart = YueTheme.dp(this@YueBrowserActivity, 4f)
            }
            setOnClickListener { closeTranslateBar(restore = false) }
        }
        bar.addView(ic)
        bar.addView(translateStatusTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(translateLangBtn)
        bar.addView(translateToggleBtn)
        bar.addView(closeBtn)
        return bar
    }

    private fun startPageTranslation() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (tab.isNtp || wv == null) {
            Toast.makeText(this, getString(R.string.translate_unavailable), Toast.LENGTH_SHORT).show()
            return
        }
        val targetLang = YueTranslator.defaultTargetLang(this)
        translateLangBtn.text = YueTranslator.labelFor(targetLang)
        translateStatusTv.text = getString(R.string.translate_translating)
        translateToggleBtn.text = getString(R.string.translate_show_original)
        translateActive = true
        translateShowOriginal = false
        translateBar.visibility = View.VISIBLE
        if (translateScriptJs.isNotEmpty()) {
            wv.evaluateJavascript(
                "$translateScriptJs\nif(window.__yueTranslateApi){window.__yueTranslateApi.start(${org.json.JSONObject.quote(targetLang)});}",
                null
            )
        }
    }

    private fun showTranslateLanguagePicker() {
        val langs = YueTranslator.LANGUAGES
        val labels = langs.map { it.label }.toTypedArray()
        val cur = YueTranslator.defaultTargetLang(this)
        val checked = langs.indexOfFirst { it.code == cur }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.translate_pick_lang))
            .setSingleChoiceItems(labels, checked) { dlg, which ->
                val chosen = langs[which].code
                YuePrefsClient.putString(this, YuePrefsClient.KEY_TRANSLATE_LANG, chosen)
                dlg.dismiss()
                startPageTranslation()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun closeTranslateBar(restore: Boolean) {
        translateActive = false
        translateShowOriginal = false
        translateBar.visibility = View.GONE
        if (restore) {
            tabManager.activeTab()?.webView?.evaluateJavascript(
                "if(window.__yueTranslateApi)window.__yueTranslateApi.restoreOriginal();",
                null
            )
        }
    }

    private fun restoreOrInitTabs(launchIntent: Intent?) {
        val incomingUrl = launchIntent?.let { handleIncomingIntent(it) }
        if (!isIncognito) {
            val saved = YuePrefsClient.loadTabs(this)
            for (i in saved.urls.indices) {
                tabManager.createTab(saved.urls[i], saved.titles.getOrElse(i) { "" }, makeActive = false)
            }
            if (tabManager.tabs.isNotEmpty()) {
                tabManager.selectTab(saved.activeIndex.coerceIn(0, tabManager.tabs.lastIndex))
            }
        }
        if (incomingUrl != null) {
            val t = tabManager.createTab(incomingUrl, makeActive = true)
            attachAndLoadTab(t, incomingUrl)
        } else if (tabManager.tabs.isEmpty()) {
            tabManager.createTab("yue://newtab", makeActive = true)
        } else {
            val active = tabManager.activeTab()
            if (active != null && !active.isNtp) {
                attachAndLoadTab(active, active.url)
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent): String? {
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            Intent.ACTION_WEB_SEARCH -> {
                val q = intent.getStringExtra("query") ?: return null
                YueNative.nativeClassifyInput(q, YuePrefsClient.getSearchTemplate(this))
            }
            Intent.ACTION_SEND -> {
                val txt = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
                YueNative.nativeClassifyInput(txt, YuePrefsClient.getSearchTemplate(this))
            }
            else -> null
        }
    }

    protected fun openUserInput(raw: String) {
        val resolved = YueNative.nativeClassifyInput(raw, YuePrefsClient.getSearchTemplate(this))
        navigateActiveTab(resolved)
    }

    protected fun openNewTab(url: String) {
        tabManager.activeTab()?.let { tabManager.captureThumbnail(it) }
        val tab = tabManager.createTab(url, makeActive = true)
        if (!tab.isNtp) {
            attachAndLoadTab(tab, url)
        }
        refreshUi()
        persistTabsAsync()
    }

    protected fun switchToTabIndex(index: Int) {
        tabManager.activeTab()?.let { tabManager.captureThumbnail(it) }
        val target = tabManager.selectTab(index) ?: return
        if (!target.isNtp && target.webView == null) {
            attachAndLoadTab(target, target.url)
        }
        refreshUi()
        persistTabsAsync()
    }

    protected fun navigateActiveTab(url: String) {
        val tab = tabManager.activeTab() ?: tabManager.createTab("yue://newtab", makeActive = true)
        val lower = url.lowercase()
        when (lower) {
            "yue://newtab" -> {
                tab.url = "yue://newtab"
                tab.title = ""
                tab.isLoading = false
                tab.sslBypassedHost = ""
                refreshUi()
                persistTabsAsync()
                return
            }
            "yue://shields" -> { onOpenShields(); return }
            "yue://dns" -> { onOpenSecureDns(); return }
            "yue://downloads" -> { onOpenDownloads(); return }
            "yue://settings" -> { openSettings(); return }
        }
        attachAndLoadTab(tab, url)
        refreshUi()
    }

    private fun attachAndLoadTab(tab: TabManager.BrowserTab, url: String) {
        val cleaned = if (YuePrefsClient.getBool(this, YuePrefsClient.KEY_SHIELDS_CLEAN_URLS, true)) {
            YueNative.nativeStripTrackingParams(url)
        } else url
        tab.url = cleaned
        tab.sslBypassedHost = ""
        val wv = ensureWebView(tab)
        wv.settings.userAgentString = UserAgentManager.resolveFor(this, cleaned, tab.desktopMode)
        wv.loadUrl(cleaned)
        tabManager.hibernateExcessBackgroundTabs { onBeforeWebViewDestroy(it) }
    }

    protected fun ensureWebView(tab: TabManager.BrowserTab): WebView {
        tab.webView?.let { return it }
        val wv = object : WebView(this) {
            private fun shouldKeepWindowVisible(): Boolean =
                bgPlayEnabledCache && (tab.isMediaProtected() || MediaPlaybackService.isRunning)

            override fun dispatchWindowVisibilityChanged(visibility: Int) {
                if (visibility != View.VISIBLE && shouldKeepWindowVisible()) {
                    super.dispatchWindowVisibilityChanged(View.VISIBLE)
                } else {
                    super.dispatchWindowVisibilityChanged(visibility)
                }
            }

            override fun onWindowVisibilityChanged(visibility: Int) {
                if (visibility != View.VISIBLE && shouldKeepWindowVisible()) {
                    super.onWindowVisibilityChanged(View.VISIBLE)
                } else {
                    super.onWindowVisibilityChanged(visibility)
                }
            }
        }
        configureWebView(wv, tab)
        tab.webView = wv
        tabManager.ensureTimersResumed(wv)
        viewportContainer.addView(wv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        onWebViewAttached(wv, tab)
        return wv
    }

    private fun configureWebView(wv: WebView, tab: TabManager.BrowserTab) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = !isIncognito
            useWideViewPort = true
            loadWithOverviewMode = tab.desktopMode
            layoutAlgorithm = if (tab.desktopMode) WebSettings.LayoutAlgorithm.NORMAL else WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = false
            userAgentString = UserAgentManager.resolveFor(this@YueBrowserActivity, tab.url, tab.desktopMode)
            if (Build.VERSION.SDK_INT >= 33) {
                isAlgorithmicDarkeningAllowed = palette.isDark
            }
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, !isIncognito)
        }
        wv.setFindListener { active, total, _ ->
            findCountTv.text = if (total > 0) "${active + 1}/$total" else "0/0"
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return onInterceptNetworkRequest(tab, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val reqUrl = request.url?.toString() ?: return false
                val lower = reqUrl.lowercase()
                if (lower.startsWith("yue://")) {
                    // Only allow internal yue:// from main frame with gesture (block cross-origin iframes)
                    if (request.isForMainFrame && request.hasGesture()) {
                        navigateActiveTab(lower)
                    }
                    return true
                }
                if (lower.startsWith("http://") || lower.startsWith("https://")) {
                    val srcHost = YueNative.nativeExtractHost(tab.url)
                    if (ExternalAppLauncher.maybeHandleHttpAppLink(
                            activity = this@YueBrowserActivity,
                            url = reqUrl,
                            sourceHost = srcHost,
                            isMainFrame = request.isForMainFrame,
                            hasGesture = request.hasGesture(),
                            onStayInBrowser = { view.loadUrl(reqUrl) },
                            onWillLaunchExternal = {
                                pauseMediaForExternalAppHandoff(tab)
                                closeTransientEmptyPopupTab(tab)
                            }
                        )
                    ) {
                        return true
                    }
                    if (request.isForMainFrame && YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_SHIELDS_CLEAN_URLS, true)) {
                        val stripped = YueNative.nativeStripTrackingParams(reqUrl)
                        if (stripped != reqUrl) {
                            view.loadUrl(stripped)
                            return true
                        }
                    }
                    return false
                }
                val srcHost = YueNative.nativeExtractHost(tab.url)
                return ExternalAppLauncher.handleExternalScheme(
                    activity = this@YueBrowserActivity,
                    uriStr = reqUrl,
                    sourceHost = srcHost,
                    isMainFrame = request.isForMainFrame,
                    hasGesture = request.hasGesture(),
                    onFallbackUrl = { fallback -> view.loadUrl(fallback) },
                    onWillLaunchExternal = {
                        pauseMediaForExternalAppHandoff(tab)
                        closeTransientEmptyPopupTab(tab)
                    }
                )
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                tab.url = url
                tab.isLoading = true
                tab.progress = 15
                onPageNavigationStarted(tab, url)
                refreshToolbarOnly()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (tab.url != url) {
                    tab.url = url
                    onSpaUrlChanged(tab, url)
                    refreshToolbarOnly()
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                tab.url = url
                tab.isLoading = false
                tab.progress = 100
                swipeRefresh.setRefreshing(false)
                onPageNavigationFinished(tab, view, url)
                if (!isIncognito) {
                    activityScope.launch(Dispatchers.IO) {
                        YuePrefsClient.recordHistory(this@YueBrowserActivity, url, tab.title.ifBlank { url })
                    }
                    persistTabsAsync()
                }
                refreshToolbarOnly()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                val failedUrl = request.url?.toString() ?: return
                val host = YueNative.nativeExtractHost(failedUrl)
                // Explicit warning before HTTPS -> HTTP fallback (never silent MITM downgrade!)
                if (failedUrl.startsWith("https://") && host.isNotEmpty() && host !in httpAllowedHosts &&
                    error.errorCode != ERROR_HOST_LOOKUP
                ) {
                    showHttpsFallbackDialog(host, failedUrl.replaceFirst("https://", "http://"), view)
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                val errUrl = error.url ?: tab.url
                val errHost = YueNative.nativeExtractHost(errUrl)
                val mainHost = YueNative.nativeExtractHost(tab.url)
                if (errHost != mainHost || isFinishing || isDestroyed) {
                    handler.cancel()
                    return
                }
                AlertDialog.Builder(this@YueBrowserActivity)
                    .setTitle(getString(R.string.ssl_warning_title))
                    .setMessage(getString(R.string.ssl_warning_body, errHost))
                    .setPositiveButton(getString(R.string.ssl_proceed)) { _, _ ->
                        tab.sslBypassedHost = errHost
                        handler.proceed()
                        refreshToolbarOnly()
                    }
                    .setNegativeButton(getString(R.string.cancel)) { _, _ -> handler.cancel() }
                    .setOnCancelListener { handler.cancel() }
                    .show()
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                tab.progress = newProgress
                tab.isLoading = newProgress < 100
                refreshToolbarOnly()
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                if (!title.isNullOrBlank()) {
                    tab.title = title
                    refreshToolbarOnly()
                }
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                if (!isUserGesture) return false
                // Preserve real WebViewTransport so OAuth `window.opener` / `postMessage` works intact!
                val popupTab = tabManager.createTab("about:blank", makeActive = true)
                val popupWv = ensureWebView(popupTab)
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                transport.webView = popupWv
                resultMsg.sendToTarget()
                refreshUi()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                val idx = tabManager.tabs.indexOfFirst { it.webView === window }
                if (idx >= 0) {
                    tabManager.closeTabAt(idx) { onBeforeWebViewDestroy(it) }
                    if (tabManager.tabs.isEmpty()) tabManager.createTab("yue://newtab", makeActive = true)
                    refreshUi()
                }
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (activeCustomView != null) {
                    val prevCb = activeCustomCallback
                    activeCustomCallback = null
                    activeCustomView = null
                    try { prevCb?.onCustomViewHidden() } catch (_: RuntimeException) {}
                }
                activeCustomView = view
                activeCustomCallback = callback
                fullscreenVideoContainer.removeAllViews()
                fullscreenVideoContainer.addView(view, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
                ))
                fullscreenVideoContainer.visibility = View.VISIBLE
                // CRITICAL: NEVER set mainColumn.visibility = View.GONE during fullscreen!
                // Hiding the WebView underneath tears down its GPU surface and causes black screens on exit/PiP.
                onFullscreenVideoChanged(true)
            }

            override fun onHideCustomView() {
                val cb = activeCustomCallback
                activeCustomCallback = null
                activeCustomView = null
                fullscreenVideoContainer.removeAllViews()
                fullscreenVideoContainer.visibility = View.GONE
                mainColumn.visibility = View.VISIBLE
                try { cb?.onCustomViewHidden() } catch (_: RuntimeException) {}
                onFullscreenVideoChanged(false)
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                return try {
                    startActivityForResult(fileChooserParams.createIntent(), REQ_FILE_CHOOSER)
                    true
                } catch (_: Exception) {
                    fileChooserCallback = null
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                val res = request.resources ?: emptyArray()
                // Only prompt for audio/video capture; never blindly auto-grant EME fingerprinting in incognito
                if (res.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) {
                    if (isFinishing || isDestroyed) {
                        request.deny()
                        return
                    }
                    val host = request.origin?.host ?: ""
                    AlertDialog.Builder(this@YueBrowserActivity)
                        .setTitle(getString(R.string.perm_mic_title))
                        .setMessage(getString(R.string.perm_mic_body, host))
                        .setPositiveButton(getString(R.string.allow)) { _, _ -> request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) }
                        .setNegativeButton(getString(R.string.deny)) { _, _ -> request.deny() }
                        .setOnCancelListener { request.deny() }
                        .show()
                } else if (!isIncognito && res.contains(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID) &&
                    request.origin?.scheme == "https"
                ) {
                    request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
                } else {
                    request.deny()
                }
            }
        }
    }

    private fun showHttpsFallbackDialog(host: String, httpUrl: String, view: WebView) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.https_warning_title))
            .setMessage(getString(R.string.https_warning_body, host))
            .setPositiveButton(getString(R.string.https_continue_http)) { _, _ ->
                httpAllowedHosts.add(host)
                view.loadUrl(httpUrl)
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    protected fun refreshUi() {
        val active = tabManager.activeTab() ?: return
        for (t in tabManager.tabs) {
            t.webView?.visibility = if (t.id == active.id && !active.isNtp) View.VISIBLE else View.GONE
        }
        ntpView.visibility = if (active.isNtp) View.VISIBLE else View.GONE
        if (active.isNtp) {
            val shortcuts = YuePrefsClient.loadShortcuts(this)
            val blocked = YuePrefsClient.getLong(this, YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED, 0L)
            val dnsOn = YuePrefsClient.getBool(this, YuePrefsClient.KEY_DNS_ENABLED, false)
            val dnsLabel = if (dnsOn) getString(R.string.dns_auto) else getString(R.string.dns_off)
            ntpView.render(palette, shortcuts, blocked, dnsLabel)
        }
        refreshToolbarOnly()
    }

    protected fun refreshToolbarOnly() {
        val active = tabManager.activeTab() ?: return
        val displayHost = if (active.isNtp) "" else YueNative.nativeFormatDisplayHost(active.url)
        toolbarHost.updateState(
            ctx = this,
            displayHost = displayHost,
            isNtp = active.isNtp,
            isHttps = active.url.startsWith("https://"),
            sslBypassed = active.sslBypassedHost.isNotEmpty(),
            isLoading = active.isLoading,
            progress = active.progress,
            tabCount = tabManager.tabs.size,
            canGoBack = !active.isNtp && (active.webView?.canGoBack() == true),
            canGoForward = !active.isNtp && (active.webView?.canGoForward() == true),
            mediaCount = getActiveTabMediaCount(active),
            videoPlaying = active.isVideoProtected() || activeCustomView != null
        )
        toolbarHost.updateTabStrip(this, tabManager.tabs, tabManager.activeIndex)
    }

    private fun handleToolbarBack() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (!tab.isNtp && wv != null && wv.canGoBack()) {
            wv.goBack()
        } else if (!tab.isNtp) {
            navigateActiveTab("yue://newtab")
        }
    }

    private fun reloadActiveTabWithFreshUa() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView ?: return
        if (tab.isNtp) return
        wv.stopLoading()
        wv.settings.apply {
            userAgentString = UserAgentManager.resolveFor(this@YueBrowserActivity, tab.url, tab.desktopMode)
            useWideViewPort = true
            loadWithOverviewMode = tab.desktopMode
            layoutAlgorithm = if (tab.desktopMode) WebSettings.LayoutAlgorithm.NORMAL else WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
        }
        wv.setInitialScale(0)
        wv.clearCache(false)

        // Rewrite mobile/desktop subdomains smoothly (like Chrome/Brave/Via) & bypass stale cached HTML
        val targetUrl = rewriteUrlForDesktopMode(tab.url, tab.desktopMode)
        tab.url = targetUrl
        val headers = mapOf("Cache-Control" to "no-cache")
        wv.loadUrl(targetUrl, headers)
        refreshToolbarOnly()
    }

    private fun rewriteUrlForDesktopMode(url: String, desktop: Boolean): String {
        val uri = try { Uri.parse(url) } catch (_: Exception) { return url }
        val host = uri.host?.lowercase() ?: return url
        val newHost = if (desktop) {
            when {
                host == "m.youtube.com" -> "www.youtube.com"
                host == "m.facebook.com" || host == "mbasic.facebook.com" || host == "touch.facebook.com" -> "www.facebook.com"
                host == "m.tiktok.com" -> "www.tiktok.com"
                host.endsWith(".m.wikipedia.org") -> host.replace(".m.wikipedia.org", ".wikipedia.org")
                host.startsWith("m.") && host.count { it == '.' } >= 2 -> host.removePrefix("m.")
                host.startsWith("mobile.") && host.count { it == '.' } >= 2 -> host.removePrefix("mobile.")
                else -> host
            }
        } else {
            when {
                host == "www.youtube.com" -> "m.youtube.com"
                host == "www.facebook.com" -> "m.facebook.com"
                else -> host
            }
        }
        val b = uri.buildUpon().authority(newHost)
        val rawQuery = uri.query
        if (desktop && rawQuery != null && (rawQuery.contains("app=m") || rawQuery.contains("view=mobile"))) {
            b.clearQuery()
            for (k in uri.queryParameterNames) {
                for (v in uri.getQueryParameters(k)) {
                    if (k == "app" && v == "m") b.appendQueryParameter("app", "desktop")
                    else b.appendQueryParameter(k, v)
                }
            }
        } else if (!desktop && rawQuery != null && rawQuery.contains("app=desktop")) {
            b.clearQuery()
            for (k in uri.queryParameterNames) {
                for (v in uri.getQueryParameters(k)) {
                    if (k == "app" && v == "desktop") b.appendQueryParameter("app", "m")
                    else b.appendQueryParameter(k, v)
                }
            }
        }
        return b.build().toString()
    }

    private fun openTabSwitcher() {
        tabManager.activeTab()?.let { tabManager.captureThumbnail(it) }
        tabSwitcher.show(palette, tabManager.tabs, tabManager.activeIndex)
    }

    private fun showQuickTabDialog() {
        val items = arrayOf(getString(R.string.new_tab), getString(R.string.incognito_tab), getString(R.string.close_all_tabs))
        AlertDialog.Builder(this)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openNewTab("yue://newtab")
                    1 -> switchIncognitoWindow()
                    2 -> {
                        tabManager.closeAllTabs { onBeforeWebViewDestroy(it) }
                        tabManager.createTab("yue://newtab", makeActive = true)
                        refreshUi()
                        persistTabsAsync()
                    }
                }
            }
            .show()
    }

    private fun openBottomMenu() {
        val tab = tabManager.activeTab() ?: return
        val bookmarked = !tab.isNtp && YuePrefsClient.isBookmarked(this, tab.url)
        val bgOn = YuePrefsClient.getBool(this, YuePrefsClient.KEY_BG_PLAY, true)
        YueSheets.showBottomMenu(
            this,
            palette,
            YueSheets.MenuActions(
                canGoBack = !tab.isNtp && (tab.webView?.canGoBack() == true),
                canGoForward = !tab.isNtp && (tab.webView?.canGoForward() == true),
                isBookmarked = bookmarked,
                desktopMode = tab.desktopMode,
                bgPlayEnabled = bgOn,
                translateActive = translateActive && !translateShowOriginal,
                mediaCount = getActiveTabMediaCount(tab),
                blockedCount = getActiveTabBlockedCount(tab),
                onBack = { handleToolbarBack() },
                onForward = { tab.webView?.goForward() },
                onReload = { if (!tab.isNtp) tab.webView?.reload() },
                onNewTab = { openNewTab("yue://newtab") },
                onIncognito = { switchIncognitoWindow() },
                onBookmarkToggle = {
                    if (!tab.isNtp) {
                        val added = YuePrefsClient.toggleBookmark(this, tab.url, tab.title.ifBlank { tab.url })
                        Toast.makeText(this, getString(if (added) R.string.bookmark_added else R.string.bookmark_removed), Toast.LENGTH_SHORT).show()
                    }
                },
                onBookmarks = {
                    prepareForInternalActivity()
                    startActivityForResult(
                        Intent(this, YueBookmarksActivity::class.java).putExtra(YueBookmarksActivity.EXTRA_INCOGNITO, isIncognito),
                        REQ_BOOKMARKS
                    )
                },
                onHistory = {
                    prepareForInternalActivity()
                    startActivityForResult(
                        Intent(this, YueHistoryActivity::class.java).putExtra(YueHistoryActivity.EXTRA_INCOGNITO, isIncognito),
                        REQ_HISTORY
                    )
                },
                onDownloads = { onOpenDownloads() },
                onMediaSniffer = { onOpenMediaSniffer() },
                onQrScanner = { launchQrScanner() },
                onViewSource = { openSourceViewer() },
                onUserAgent = {
                    val host = if (tab.isNtp) null else YueNative.nativeExtractHost(tab.url)
                    YueSheets.showUserAgentDialog(
                        this,
                        host,
                        palette = palette,
                        onOpenSettings = { openSettingsPage(YueSettingsActivity.PAGE_KEY_BROWSING) }
                    ) { reloadActiveTabWithFreshUa() }
                },
                onDesktopToggle = {
                    tab.desktopMode = !tab.desktopMode
                    reloadActiveTabWithFreshUa()
                    Toast.makeText(
                        this,
                        "${getString(R.string.desktop_site)}: ${if (tab.desktopMode) "ON" else "OFF"}",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onTranslate = { startPageTranslation() },
                onFindInPage = {
                    findBar.visibility = View.VISIBLE
                    findInput.requestFocus()
                },
                onShields = { onOpenShields() },
                onElementBlocker = { onToggleElementBlocker() },
                onSecureDns = { onOpenSecureDns() },
                onBgPlayToggle = {
                    val next = !bgOn
                    bgPlayEnabledCache = next
                    YuePrefsClient.putBool(this, YuePrefsClient.KEY_BG_PLAY, next)
                    for (t in tabManager.tabs) {
                        bgMediaController.sendControl(t.webView, "SET_BG", if (next) "true" else "false")
                    }
                    if (!next) MediaPlaybackService.stopCleanly(this)
                    Toast.makeText(this, "${getString(R.string.background_play)}: ${if (next) "ON" else "OFF"}", Toast.LENGTH_SHORT).show()
                },
                onBgPlaySettings = { openSettingsPage(YueSettingsActivity.PAGE_KEY_MEDIA) },
                onStorageSettings = { openSettingsPage(YueSettingsActivity.PAGE_KEY_STORAGE) },
                onLayoutPreset = { openSettingsPage(YueSettingsActivity.PAGE_KEY_APPEARANCE) },
                onSettings = { openSettingsPage(null) }
            )
        )
    }

    private fun openSourceViewer() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (tab.isNtp || wv == null) {
            Toast.makeText(this, getString(R.string.source_empty), Toast.LENGTH_SHORT).show()
            return
        }
        wv.evaluateJavascript("(function(){return document.documentElement?document.documentElement.outerHTML:'';})()") { rawJson ->
            val decoded = decodeEvaluateJsString(rawJson)
            YueSourceViewerActivity.pendingSourceText = decoded
            prepareForInternalActivity()
            startActivity(Intent(this, YueSourceViewerActivity::class.java).apply {
                putExtra(YueSourceViewerActivity.EXTRA_URL, tab.url)
                putExtra(YueSourceViewerActivity.EXTRA_INCOGNITO, isIncognito)
            })
        }
    }

    private fun launchQrScanner() {
        prepareForInternalActivity()
        startActivityForResult(Intent(this, YueQrScannerActivity::class.java), REQ_QR)
    }

    private fun launchVoiceSearch() {
        prepareForInternalActivity()
        startActivityForResult(Intent(this, YueVoiceSearchActivity::class.java), REQ_VOICE)
    }

    private fun openSettings() {
        openSettingsPage(null)
    }

    private fun openSettingsPage(pageKey: String?) {
        prepareForInternalActivity()
        startActivityForResult(YueSettingsActivity.createIntent(this, pageKey), REQ_SETTINGS)
    }

    private fun switchIncognitoWindow() {
        prepareForInternalActivity()
        val target = if (isIncognito) YueBrowserActivity::class.java else YueIncognitoActivity::class.java
        startActivity(Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun prepareForInternalActivity() {
        launchingInternalActivity = true
        if (Build.VERSION.SDK_INT >= 26) {
            val params = PipController.buildParams(this, pipVideoW, pipVideoH, false, autoEnter = false, forCinema = false)
            if (params != null) {
                lastPipParamsKey = ""
                try { setPictureInPictureParams(params) } catch (_: RuntimeException) {}
            }
        }
    }

    private fun pauseMediaForExternalAppHandoff(tab: TabManager.BrowserTab) {
        prepareForInternalActivity()
        if (tab.isMediaPlaying || tab.isVideoProtected()) {
            bgMediaController.sendControl(tab.webView, "PAUSE")
        }
        MediaPlaybackService.stopCleanly(this)
    }

    private fun closeTransientEmptyPopupTab(tab: TabManager.BrowserTab) {
        if (tab.url != "about:blank" || tabManager.tabs.size <= 1) return
        val idx = tabManager.tabs.indexOfFirst { it.id == tab.id }
        if (idx >= 0) {
            tabManager.closeTabAt(idx) { onBeforeWebViewDestroy(it) }
            refreshUi()
        }
    }

    private fun applyLiveAppearance() {
        palette = YueTheme.resolve(this, isIncognito)
        currentPreset = BrowserLayoutPreset.fromId(
            YuePrefsClient.getInt(this, YuePrefsClient.KEY_LAYOUT_PRESET, BrowserLayoutPreset.DEFAULT.id)
        )
        YueTheme.applySystemBars(this, palette)
        rootStack.setBackgroundColor(palette.bg)
        mainColumn.setBackgroundColor(palette.bg)
        viewportContainer.setBackgroundColor(palette.bg)
        swipeRefresh.applyPalette(palette)
        translateBar.setBackgroundColor(palette.surface)
        translateStatusTv.setTextColor(palette.textPrimary)
        translateLangBtn.setTextColor(palette.accent)
        translateLangBtn.background = YueTheme.ripple(this, palette.accentSoft, 12f, palette.isDark)
        translateToggleBtn.setTextColor(palette.textPrimary)
        translateToggleBtn.background = YueTheme.ripple(this, palette.pillBg, 12f, palette.isDark)
        toolbarHost.rebuild(this, currentPreset, palette)
        if (Build.VERSION.SDK_INT >= 33) {
            for (t in tabManager.tabs) {
                t.webView?.settings?.isAlgorithmicDarkeningAllowed = palette.isDark
            }
        }
        refreshUi()
    }

    private fun persistTabsAsync() {
        if (isIncognito) return
        val urls = tabManager.tabs.map { it.url }
        val titles = tabManager.tabs.map { it.title }
        val idx = tabManager.activeIndex
        activityScope.launch(Dispatchers.IO) {
            YuePrefsClient.saveTabs(this@YueBrowserActivity, urls, titles, idx)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_FILE_CHOOSER -> {
                val uris = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
                fileChooserCallback?.onReceiveValue(uris)
                fileChooserCallback = null
            }
            REQ_VOICE -> if (resultCode == RESULT_OK) {
                data?.getStringExtra(YueVoiceSearchActivity.EXTRA_VOICE_TEXT)?.let { openUserInput(it) }
            }
            REQ_QR -> if (resultCode == RESULT_OK) {
                val raw = data?.getStringExtra(YueQrScannerActivity.EXTRA_QR_RESULT) ?: return
                val parsed = YueNative.parseQrPayload(raw)
                if (parsed.isUrl) {
                    AlertDialog.Builder(this)
                        .setTitle(getString(R.string.qr_result_url))
                        .setMessage(parsed.value)
                        .setPositiveButton(getString(R.string.open)) { _, _ -> navigateActiveTab(parsed.value) }
                        .setNeutralButton(getString(R.string.copy)) { _, _ -> copyToClipboard(parsed.value) }
                        .setNegativeButton(getString(R.string.cancel), null)
                        .show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle(getString(R.string.qr_result_text))
                        .setMessage(parsed.value)
                        .setPositiveButton(getString(R.string.copy)) { _, _ -> copyToClipboard(parsed.value) }
                        .setNeutralButton(getString(R.string.open)) { _, _ -> openUserInput(parsed.value) }
                        .setNegativeButton(getString(R.string.cancel), null)
                        .show()
                }
            }
            REQ_SETTINGS -> {
                recreate() // Ensures language + layout + theme reload cleanly
            }
            REQ_BOOKMARKS -> if (resultCode == RESULT_OK) {
                val url = data?.getStringExtra(YueBookmarksActivity.EXTRA_OPEN_URL) ?: return
                val openNew = data.getBooleanExtra(YueBookmarksActivity.EXTRA_NEW_TAB, false)
                if (openNew) openNewTab(url) else navigateActiveTab(url)
            }
            REQ_HISTORY -> if (resultCode == RESULT_OK) {
                val url = data?.getStringExtra(YueHistoryActivity.EXTRA_OPEN_URL) ?: return
                navigateActiveTab(url)
            }
        }
    }

    protected fun copyToClipboard(text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Yue", text)
        if (isIncognito && Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = android.os.PersistableBundle().apply {
                putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        Toast.makeText(this, getString(R.string.copied), Toast.LENGTH_SHORT).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            omniboxOverlay.visibility == View.VISIBLE -> omniboxOverlay.hide()
            tabSwitcher.visibility == View.VISIBLE -> tabSwitcher.hide()
            findBar.visibility == View.VISIBLE -> {
                findBar.visibility = View.GONE
                tabManager.activeTab()?.webView?.clearMatches()
            }
            activeCustomView != null -> activeCustomCallback?.onCustomViewHidden()
            else -> {
                val tab = tabManager.activeTab()
                if (tab != null && !tab.isNtp && tab.webView?.canGoBack() == true) {
                    tab.webView?.goBack()
                } else if (tab != null && !tab.isNtp) {
                    navigateActiveTab("yue://newtab")
                } else {
                    @Suppress("DEPRECATION")
                    super.onBackPressed()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        launchingInternalActivity = false
        bgPlayEnabledCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_BG_PLAY, true)
        autoPipEnabledCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_PIP, true)
        val activeWv = tabManager.activeTab()?.webView
        activeWv?.onResume()
        bgMediaController.sendControl(activeWv, "ENTER_FG")
        if (!isInPictureInPictureMode) {
            applyPipChromeVisibility(inPip = false)
            bgMediaController.sendControl(activeWv, "FS_PIP", "{active:false,resume:false}")
        }
        tabManager.ensureTimersResumed()
        if (tabManager.activeTab()?.isNtp == true) {
            refreshUi()
        }
        lastPipParamsKey = ""
        updateBrowserPipParams(tabManager.activeTab()?.isMediaPlaying == true)
    }

    override fun onPause() {
        super.onPause()
        // Gesture-bar quick-switch / Recents / split-screen can bypass onUserLeaveHint():
        // ALWAYS arm background playback + MediaSession right here on onPause()!
        if (!isFinishing && !isChangingConfigurations && bgPlayEnabledCache && !isInPictureInPictureMode) {
            val mediaTab = tabManager.tabs.firstOrNull { it.isMediaProtected() } ?: tabManager.activeTab()
            bgMediaController.onAppEnteringBackground(mediaTab)
        }
    }

    override fun onStop() {
        super.onStop()
        val keepAlive = bgPlayEnabledCache && (tabManager.hasAnyMediaPlaying() || MediaPlaybackService.isRunning)
        tabManager.pauseAllNonMediaWebViews(freezeTimersIfIdle = !keepAlive && !isInPictureInPictureMode)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Never trigger Auto-PiP when opening our own Settings / Bookmarks / History / Shields screens!
        if (launchingInternalActivity) return
        val tab = tabManager.activeTab()
        // Auto-PiP for BOTH Fullscreen & Inline playing videos (YouTube, live web players, etc.)
        if (autoPipEnabledCache && Build.VERSION.SDK_INT >= 26 && !isInPictureInPictureMode &&
            (activeCustomView != null || tab?.isVideoProtected() == true)
        ) {
            if (enterVideoPipNow(fromAuto = true)) return
        }
        // Otherwise activate Brave-grade Background Playback if audio/media is running
        val mediaTab = tabManager.tabs.firstOrNull { it.isMediaProtected() } ?: tab
        bgMediaController.onAppEnteringBackground(mediaTab)
    }

    private fun enterVideoPipNow(fromAuto: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < 26 || isInPictureInPictureMode) return false
        val tab = tabManager.activeTab() ?: return false
        val hasVideo = activeCustomView != null || tab.isVideoProtected()
        if (!hasVideo) {
            if (!fromAuto) Toast.makeText(this, getString(R.string.pip_no_video), Toast.LENGTH_SHORT).show()
            return false
        }
        val params = PipController.buildParams(
            this,
            pipVideoW,
            pipVideoH,
            tab.isMediaPlaying || tab.isVideoProtected(),
            autoEnter = autoPipEnabledCache,
            forCinema = false
        ) ?: return false
        return try {
            pipEnteringFromFullscreen = activeCustomView != null
            bgMediaController.sendControl(tab.webView, "SET_PIP_GUARD", "true")
            if (activeCustomView == null) {
                bgMediaController.sendControl(tab.webView, "FS_PIP", "{active:true,resume:true}")
            }
            enterPictureInPictureMode(params)
            true
        } catch (_: RuntimeException) {
            pipEnteringFromFullscreen = false
            applyPipChromeVisibility(inPip = false)
            false
        }
    }

    private fun applyPipChromeVisibility(inPip: Boolean) {
        if (inPip) {
            swipeRefresh.isEnabled = false
            toolbarHost.topSlot.visibility = View.GONE
            toolbarHost.bottomSlot.visibility = View.GONE
            findBar.visibility = View.GONE
            mainColumn.setPadding(0, 0, 0, 0)
        } else {
            swipeRefresh.isEnabled = true
            toolbarHost.topSlot.visibility = View.VISIBLE
            toolbarHost.bottomSlot.visibility = View.VISIBLE
            mainColumn.visibility = View.VISIBLE
            mainColumn.requestApplyInsets()
        }
    }

    private fun ensureNotificationPermissionForMedia() {
        if (Build.VERSION.SDK_INT < 33 || notifPermissionRequested) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifPermissionRequested = true
            try {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF_PERM)
            } catch (_: RuntimeException) {
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (!isInPictureInPictureMode) {
            pipEnteringFromFullscreen = false
            bgMediaController.sendControl(tabManager.activeTab()?.webView, "SET_PIP_GUARD", "false")
            bgMediaController.sendControl(tabManager.activeTab()?.webView, "FS_PIP", "{active:false,resume:false}")
            applyPipChromeVisibility(inPip = false)
        } else {
            bgMediaController.sendControl(tabManager.activeTab()?.webView, "SET_PIP_GUARD", "true")
            // Only inject O(1) inline video mask when NOT using native fullscreen SurfaceView
            if (activeCustomView == null) {
                bgMediaController.sendControl(tabManager.activeTab()?.webView, "FS_PIP", "{active:true,resume:true}")
            }
            applyPipChromeVisibility(inPip = true)
        }
    }

    private fun updateBrowserPipParams(playing: Boolean) {
        if (Build.VERSION.SDK_INT < 26) return
        val tab = tabManager.activeTab()
        val hasVideo = activeCustomView != null || tab?.isVideoProtected() == true
        val allowAutoEnter = autoPipEnabledCache && hasVideo && playing
        // Deduplicate Binder IPC to WindowManagerService to prevent PiP task re-transaction stutter!
        val key = "$pipVideoW:$pipVideoH:$playing:$allowAutoEnter"
        if (key == lastPipParamsKey) return
        lastPipParamsKey = key
        val params = PipController.buildParams(this, pipVideoW, pipVideoH, playing, autoEnter = allowAutoEnter, forCinema = false)
            ?: return
        try {
            setPictureInPictureParams(params)
        } catch (_: RuntimeException) {
        }
    }

    override fun onDestroy() {
        try { unregisterReceiver(browserPipReceiver) } catch (_: RuntimeException) {}
        if (!isChangingConfigurations) {
            MediaPlaybackService.stopCleanly(this)
        }
        activityScope.cancel()
        tabManager.closeAllTabs { onBeforeWebViewDestroy(it) }
        super.onDestroy()
    }

    // Wired Phase 3-6 hooks
    protected open fun onWebViewAttached(wv: WebView, tab: TabManager.BrowserTab) {
        bgMediaController.attachToWebView(wv, tab)
        installDocumentStartShields(wv)
        installYouTubeAdShield(wv)
        wv.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            val name = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
            if (url.lowercase().contains(".m3u8")) {
                DownloadCoordinator.startHlsDownload(this, url, name, tab.url, isIncognito)
            } else {
                DownloadCoordinator.startDirectDownload(this, url, name, tab.url, mimeType ?: "*/*", isIncognito)
            }
        }
    }

    protected open fun onBeforeWebViewDestroy(tab: TabManager.BrowserTab) {
        mediaSnifferRegistry.clearTab(tab.id)
        ShieldsManager.clearTabCount(tab.id)
    }

    protected open fun onInterceptNetworkRequest(tab: TabManager.BrowserTab, request: WebResourceRequest): WebResourceResponse? {
        val uri = request.url ?: return null
        if (uri.encodedPath == "/__yue_shields_init__") {
            val qUrl = uri.getQueryParameter("u") ?: tab.url
            val reqHost = uri.host ?: ""
            val qHost = YueNative.nativeExtractHost(qUrl)
            val safeUrl = if (reqHost.isNotEmpty() && reqHost.equals(qHost, ignoreCase = true)) qUrl else "https://$reqHost/"
            return ShieldsManager.buildCosmeticBundleResponse(this, safeUrl, tab.desktopMode)
        }
        val reqUrl = uri.toString()
        val blocked = ShieldsManager.shouldIntercept(this, tab.id, tab.url, request, isIncognito)
        if (blocked != null) return blocked

        var dest = ""
        var accept = ""
        request.requestHeaders?.forEach { (k, v) ->
            when {
                k.equals("Sec-Fetch-Dest", ignoreCase = true) -> dest = v
                k.equals("Accept", ignoreCase = true) -> accept = v
            }
        }
        if (mediaSnifferRegistry.record(tab.id, tab.url, reqUrl, dest, accept)) {
            runOnUiThread { refreshToolbarOnly() }
        }
        return null
    }

    protected open fun onPageNavigationStarted(tab: TabManager.BrowserTab, url: String) {
        mediaSnifferRegistry.clearTab(tab.id)
        ShieldsManager.resetTabCount(tab.id)
        tab.isMediaPlaying = false
        tab.isVideoPlaying = false
        tab.lastVideoPlayingMs = 0L
        closeTranslateBar(restore = false)
        updateBrowserPipParams(false)
    }

    protected open fun onSpaUrlChanged(tab: TabManager.BrowserTab, url: String) {
        mediaSnifferRegistry.clearTab(tab.id)
        val lower = url.lowercase()
        val isWatchRoute = lower.contains("/watch") || lower.contains("/shorts/") || lower.contains("/live/")
        if (!isWatchRoute) {
            tab.isVideoPlaying = false
            tab.lastVideoPlayingMs = 0L
            updateBrowserPipParams(false)
        }
    }

    protected open fun onPageNavigationFinished(tab: TabManager.BrowserTab, wv: WebView, url: String) {
        bgMediaController.injectFallbackIfNeeded(wv)
        if (!isInPictureInPictureMode) {
            bgMediaController.sendControl(wv, "FS_PIP", "{active:false,resume:false}")
        }
        // Fallback for strict connect-src CSP sites or older WebViews without DocumentStartScript:
        val rawBundle = if (ShieldsManager.isShieldsActiveFor(this, url)) {
            try { YueNative.nativeAdblockGetCosmeticBundle(url) } catch (_: Throwable) { "" }
        } else ""
        val fallbackJson = when {
            rawBundle.startsWith("{") && rawBundle.endsWith("}") ->
                if (tab.desktopMode) "${rawBundle.dropLast(1)},\"desktop\":true}" else rawBundle
            tab.desktopMode -> "{\"css\":\"\",\"js\":\"\",\"proc\":[],\"desktop\":true}"
            else -> ""
        }
        if (fallbackJson.isNotEmpty() && shieldsBootstrapJs.isNotEmpty()) {
            wv.evaluateJavascript(
                "if(!window.__yueShieldsRanAtStart){$shieldsBootstrapJs;if(window.__yueApplyBundle)window.__yueApplyBundle($fallbackJson);}",
                null
            )
        }
        if (YueNative.nativeExtractHost(url).endsWith("youtube.com")) {
            val on = ShieldsManager.isShieldsActiveFor(this, url)
            wv.evaluateJavascript("if(window.__yueSetYtShields){window.__yueSetYtShields($on);}", null)
        }
    }

    private val shieldsBootstrapJs: String by lazy {
        try {
            assets.open("js/shields_bootstrap.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
    }

    private val translateScriptJs: String by lazy {
        try {
            assets.open("js/page_translate.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
    }

    private val ytAdShieldJs: String by lazy {
        try {
            assets.open("js/yt_ad_shield.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
    }

    /** Injects CSS + uBO scriptlets + procedural filters + Desktop environment BEFORE any page script runs. */
    private fun installDocumentStartShields(wv: WebView) {
        if (shieldsBootstrapJs.isEmpty()) return
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(wv, shieldsBootstrapJs, setOf("*"))
        } catch (_: RuntimeException) {
        }
    }

    /** Brave-style YouTube ad shield: strips adPlacements/adSlots from player JSON at document start. */
    private fun installYouTubeAdShield(wv: WebView) {
        if (ytAdShieldJs.isEmpty()) return
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(
                wv,
                ytAdShieldJs,
                setOf("https://m.youtube.com", "https://www.youtube.com", "https://youtube.com", "https://music.youtube.com")
            )
        } catch (_: RuntimeException) {
        }
    }

    @Suppress("DEPRECATION")
    private fun applyImmersiveFullscreenBars(fullscreen: Boolean) {
        val decor = window?.decorView ?: return
        if (Build.VERSION.SDK_INT >= 30) {
            decor.post {
                val ctrl = decor.windowInsetsController ?: return@post
                val types = android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars()
                if (fullscreen) {
                    ctrl.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    ctrl.hide(types)
                } else {
                    ctrl.show(types)
                }
            }
        } else {
            decor.systemUiVisibility = if (fullscreen) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
    }

    protected open fun onFullscreenVideoChanged(fullscreen: Boolean) {
        // NOTE: Never toggle window.colorMode dynamically here — doing so recreates SurfaceControl on OLED
        // and causes black screen flashes during YouTube fullscreen transitions!
        if (fullscreen) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (!isInPictureInPictureMode) {
            applyImmersiveFullscreenBars(fullscreen)
        }
        if (!fullscreen && (isInPictureInPictureMode || pipEnteringFromFullscreen)) {
            mainColumn.visibility = View.VISIBLE
            applyPipChromeVisibility(inPip = true)
            bgMediaController.sendControl(tabManager.activeTab()?.webView, "FS_PIP", "{active:true,resume:true}")
        }
        updateBrowserPipParams(tabManager.activeTab()?.isMediaPlaying == true)
    }

    protected open fun getActiveTabMediaCount(tab: TabManager.BrowserTab): Int =
        mediaSnifferRegistry.countForTab(tab.id)

    protected open fun getActiveTabBlockedCount(tab: TabManager.BrowserTab): Int =
        ShieldsManager.getTabBlockedCount(tab.id)

    protected open fun onOpenMediaSniffer() {
        val tab = tabManager.activeTab() ?: return
        bgMediaController.sendControl(tab.webView, "PROBE_MEDIA")
        YueMediaSnifferSheet.show(
            this,
            palette,
            mediaSnifferRegistry,
            tab.id,
            object : YueMediaSnifferSheet.Callbacks {
                override fun onPlay(item: MediaSnifferRegistry.MediaItem) {
                    startActivity(Intent(this@YueBrowserActivity, YueCinemaActivity::class.java).apply {
                        putExtra(YueCinemaActivity.EXTRA_VIDEO_URL, item.url)
                        putExtra(YueCinemaActivity.EXTRA_REFERER, item.pageUrl)
                        putExtra(YueCinemaActivity.EXTRA_TITLE, item.filename)
                        putExtra(YueCinemaActivity.EXTRA_INCOGNITO, isIncognito)
                    })
                }
                override fun onDownload(item: MediaSnifferRegistry.MediaItem) {
                    if (item.isHls) {
                        DownloadCoordinator.startHlsDownload(this@YueBrowserActivity, item.url, item.filename, item.pageUrl, isIncognito)
                    } else {
                        DownloadCoordinator.startDirectDownload(this@YueBrowserActivity, item.url, item.filename, item.pageUrl, "*/*", isIncognito)
                    }
                }
                override fun onCopy(item: MediaSnifferRegistry.MediaItem) = copyToClipboard(item.url)
                override fun onOpenExternal(item: MediaSnifferRegistry.MediaItem) {
                    val mime = when (item.category) {
                        1 -> "video/*"
                        2 -> "audio/*"
                        3 -> "image/*"
                        else -> "*/*"
                    }
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(Uri.parse(item.url), mime)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    } catch (_: Exception) {
                    }
                }
                override fun onClearAll() {
                    mediaSnifferRegistry.clearTab(tab.id)
                    refreshToolbarOnly()
                }
            }
        )
    }

    protected open fun onOpenShields() {
        prepareForInternalActivity()
        startActivity(Intent(this, YueShieldsActivity::class.java))
    }

    protected open fun onToggleElementBlocker() {
        val wv = tabManager.activeTab()?.webView ?: return
        Toast.makeText(this, getString(R.string.shields_element_hint), Toast.LENGTH_SHORT).show()
        ElementBlocker.activate(wv)
    }

    protected open fun onOpenSecureDns() {
        prepareForInternalActivity()
        startActivity(Intent(this, YueSecureDnsActivity::class.java))
    }

    protected open fun onOpenDownloads() {
        prepareForInternalActivity()
        startActivity(Intent(this, YueDownloadsActivity::class.java))
    }

    companion object {
        private const val REQ_FILE_CHOOSER = 4501
        private const val REQ_VOICE = 4502
        private const val REQ_QR = 4503
        private const val REQ_SETTINGS = 4504
        private const val REQ_NOTIF_PERM = 4505
        private const val REQ_BOOKMARKS = 4506
        private const val REQ_HISTORY = 4507

        /** Properly decodes Chromium evaluateJavascript JSON string including \uXXXX escapes! */
        fun decodeEvaluateJsString(raw: String?): String {
            if (raw.isNullOrEmpty() || raw == "null") return ""
            return try {
                org.json.JSONArray("[$raw]").optString(0, "")
            } catch (_: Exception) {
                raw.trim('"')
            }
        }
    }
}
