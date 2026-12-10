package vn.tp.yue.core

import android.Manifest
import android.app.Activity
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
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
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
import vn.tp.yue.data.YuePasswordVault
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
import vn.tp.yue.media.YueVideoGestureOverlay
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.qr.QrMatrixEncoder
import vn.tp.yue.qr.YueQrScannerActivity
import vn.tp.yue.shields.ElementBlocker
import vn.tp.yue.shields.ShieldsManager
import vn.tp.yue.shields.YueShieldsActivity
import vn.tp.yue.ui.BrowserLayoutPreset
import vn.tp.yue.ui.YueBookmarksActivity
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueHistoryActivity
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueNtpView
import vn.tp.yue.ui.YueOmniboxOverlay
import vn.tp.yue.ui.YueReaderActivity
import vn.tp.yue.ui.YueSettingsActivity
import vn.tp.yue.ui.YueSheets
import vn.tp.yue.ui.YueSiteControlsSheet
import vn.tp.yue.ui.YueSourceViewerActivity
import vn.tp.yue.ui.YueSwipeRefreshLayout
import vn.tp.yue.ui.YueTabSwitcherView
import vn.tp.yue.ui.YueTheme
import vn.tp.yue.ui.YueToolbarHost
import vn.tp.yue.ui.YueVoiceSearchActivity
import vn.tp.yue.userscripts.YueUserscriptEngine
import vn.tp.yue.userscripts.YueUserscriptsActivity
import kotlin.math.abs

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
    protected lateinit var basePalette: YueTheme.Palette
    protected lateinit var palette: YueTheme.Palette
    protected var currentPreset: BrowserLayoutPreset = BrowserLayoutPreset.DEFAULT

    private lateinit var rootStack: FrameLayout
    private lateinit var mainColumn: LinearLayout
    private lateinit var browserFrame: FrameLayout
    private lateinit var topChromeGroup: LinearLayout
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
    protected lateinit var fullscreenVideoContainer: YueVideoGestureOverlay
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
    @Volatile
    private var autoHideToolbarCache = false
    @Volatile
    private var edgeGesturesCache = true
    @Volatile
    private var textZoomCache = 100
    @Volatile
    private var videoGesturesCache = true
    @Volatile
    private var dynamicTabColorCache = true
    private var notifPermissionRequested = false
    private var lastPromptedLoginKey = ""
    private var activeLanguageCode = ""
    private var pendingAutofillTabId: Int = -1
    private var pendingAutofillEntry: YuePrefsClient.CredentialEntry? = null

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
        autoHideToolbarCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_HIDE_TOOLBAR, false)
        edgeGesturesCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_EDGE_GESTURES, true)
        textZoomCache = YuePrefsClient.getInt(this, YuePrefsClient.KEY_TEXT_ZOOM, 100).coerceIn(50, 200)
        videoGesturesCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_VIDEO_GESTURES, true)
        dynamicTabColorCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_DYNAMIC_TAB_COLOR, true)
        activeLanguageCode = YueLocaleHelper.activeLanguageCode(this)
        basePalette = YueTheme.resolve(this, isIncognito)
        palette = basePalette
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
                            val sl = payload.optString("sl", "auto")
                            val tl = payload.optString("tl", "vi")
                            val arr = payload.optJSONArray("items") ?: return
                            val list = ArrayList<Pair<Int, String>>(arr.length())
                            for (i in 0 until arr.length()) {
                                val it = arr.optJSONObject(i) ?: continue
                                list.add(it.optInt("i") to it.optString("t"))
                            }
                            activityScope.launch(Dispatchers.IO) {
                                val translated = YueTranslator.translateBatch(list, tl, sl)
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

                override fun onCredentialSubmitted(tab: TabManager.BrowserTab, host: String, username: String, password: String) {
                    if (isIncognito || tab.sslBypassedHost.isNotEmpty() || !tab.url.startsWith("https://") ||
                        !YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_SAVE_PASSWORDS, true)
                    ) return
                    val tabHost = YueNative.nativeExtractHost(tab.url)
                    if (!tabHost.equals(host, ignoreCase = true)) return
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        YueDialogs.showConfirm(
                            ctx = this@YueBrowserActivity,
                            title = getString(R.string.passwords_save_prompt_title),
                            message = getString(R.string.passwords_save_prompt_body, username, host),
                            positiveText = getString(R.string.save),
                            negativeText = getString(R.string.cancel),
                            iconPath = YueIcons.KEY,
                            palette = palette,
                            onPositive = {
                                val saved = YuePasswordVault.saveLogin(this@YueBrowserActivity, tab.url, username, password)
                                if (saved) {
                                    Toast.makeText(this@YueBrowserActivity, getString(R.string.passwords_saved_ok), Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                }
            },
            isIncognito = isIncognito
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
        if (intent.action == MediaPlaybackService.ACTION_RESUME_FROM_MEDIA) {
            val mediaTabId = bgMediaController.latestMedia?.tabId ?: -1
            if (mediaTabId > 0) {
                val idx = tabManager.tabs.indexOfFirst { it.id == mediaTabId }
                if (idx >= 0 && idx != tabManager.activeIndex) {
                    switchToTabIndex(idx)
                }
            }
            return
        }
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
                    isIncognito,
                    onCopyUrl = { if (!tab.isNtp) copyLinkWithPreference(tab.url) },
                    onShareUrl = { if (!tab.isNtp) shareUrl(tab.url, tab.title) },
                    onShowQr = { if (!tab.isNtp) QrMatrixEncoder.showQrDialog(this@YueBrowserActivity, tab.url, tab.title, palette) },
                    onOpenSiteControls = {
                        if (!tab.isNtp) {
                            YueSiteControlsSheet.show(this@YueBrowserActivity, palette, tab.url, isIncognito) { reloadNeeded ->
                                if (reloadNeeded) {
                                    ShieldsManager.invalidateCaches(this@YueBrowserActivity)
                                    reloadActiveTabWithFreshUa()
                                }
                            }
                        }
                    }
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
            override fun onMenuLongClicked() {
                when (YuePrefsClient.getInt(this@YueBrowserActivity, YuePrefsClient.KEY_MENU_LONG_PRESS, 0)) {
                    1 -> openNewTab("yue://newtab")
                    2 -> tabManager.activeTab()?.takeIf { !it.isNtp }?.let { shareUrl(it.url, it.title) }
                    3 -> openReaderMode()
                    4 -> tabManager.activeTab()?.takeIf { !it.isNtp }?.let { copyLinkWithPreference(it.url) }
                    else -> openSettings()
                }
            }
            override fun onHomeLongClicked() {
                when (YuePrefsClient.getInt(this@YueBrowserActivity, YuePrefsClient.KEY_HOME_LONG_PRESS, 0)) {
                    1 -> openTabSwitcher()
                    2 -> {
                        prepareForInternalActivity()
                        startActivityForResult(
                            Intent(this@YueBrowserActivity, YueBookmarksActivity::class.java).putExtra(YueBookmarksActivity.EXTRA_INCOGNITO, isIncognito),
                            REQ_BOOKMARKS
                        )
                    }
                    3 -> tabManager.activeTab()?.takeIf { !it.isNtp }?.let { copyLinkWithPreference(it.url) }
                    4 -> launchQrScanner()
                    else -> {
                        omniboxOverlay.applyPalette(palette)
                        omniboxOverlay.show("")
                    }
                }
            }
            override fun onBackLongClicked() {
                prepareForInternalActivity()
                startActivityForResult(
                    Intent(this@YueBrowserActivity, YueHistoryActivity::class.java).putExtra(YueHistoryActivity.EXTRA_INCOGNITO, isIncognito),
                    REQ_HISTORY
                )
            }
            override fun onCopyCurrentUrl() {
                val tab = tabManager.activeTab() ?: return
                if (!tab.isNtp && tab.url.isNotEmpty()) {
                    copyLinkWithPreference(tab.url)
                }
            }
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

        browserFrame = FrameLayout(this)
        topChromeGroup = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        topChromeGroup.addView(toolbarHost.topSlot)
        topChromeGroup.addView(translateBar)
        topChromeGroup.addView(findBar)

        browserFrame.addView(swipeRefresh, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        browserFrame.addView(topChromeGroup, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP
        ))
        browserFrame.addView(toolbarHost.bottomSlot, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ))
        topChromeGroup.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncBrowserFrameMargins() }
        toolbarHost.bottomSlot.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncBrowserFrameMargins() }

        mainColumn.addView(browserFrame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        fullscreenVideoContainer = YueVideoGestureOverlay(this) { deltaSec ->
            bgMediaController.sendControl(tabManager.activeTab()?.webView, "SEEK_BY", deltaSec.toString())
        }.apply {
            gesturesEnabled = videoGesturesCache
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
                refreshUi()
                tabSwitcher.show(palette, tabManager.tabs, tabManager.activeIndex)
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
            override fun onCopyUrl(url: String) = copyLinkWithPreference(url)
            override fun onShareUrl(url: String) = shareUrl(url, tabManager.activeTab()?.title ?: "")
            override fun onShowQr(url: String) = QrMatrixEncoder.showQrDialog(this@YueBrowserActivity, url, tabManager.activeTab()?.title ?: "", palette)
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
        val optsBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.translate_options)
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.SLIDERS, palette.textSecondary, 16.5f))
            background = YueTheme.ripple(this@YueBrowserActivity, 0, 18f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 34f), YueTheme.dp(this@YueBrowserActivity, 34f)).apply {
                marginStart = YueTheme.dp(this@YueBrowserActivity, 4f)
            }
            setOnClickListener { showTranslateCustomizeSheet() }
        }
        val closeBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.CLOSE, palette.textSecondary, 17f))
            background = YueTheme.ripple(this@YueBrowserActivity, 0, 18f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 34f), YueTheme.dp(this@YueBrowserActivity, 34f)).apply {
                marginStart = YueTheme.dp(this@YueBrowserActivity, 2f)
            }
            setOnClickListener { closeTranslateBar(restore = false) }
        }
        bar.addView(ic)
        bar.addView(translateStatusTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(translateLangBtn)
        bar.addView(translateToggleBtn)
        bar.addView(optsBtn)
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
        val sourceLang = YueTranslator.defaultSourceLang(this)
        translateLangBtn.text = YueTranslator.labelFor(targetLang)
        translateStatusTv.text = getString(R.string.translate_translating)
        translateToggleBtn.text = getString(R.string.translate_show_original)
        translateActive = true
        translateShowOriginal = false
        translateBar.visibility = View.VISIBLE
        if (translateScriptJs.isNotEmpty()) {
            wv.evaluateJavascript(
                "$translateScriptJs\nif(window.__yueTranslateApi){window.__yueTranslateApi.start(${org.json.JSONObject.quote(targetLang)},${org.json.JSONObject.quote(sourceLang)});}",
                null
            )
        }
    }

    private fun showTranslateCustomizeSheet() {
        val host = tabManager.activeTab()?.let { if (it.isNtp) "" else YueNative.nativeExtractHost(it.url) } ?: ""
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(this@YueBrowserActivity, 18f), YueTheme.dp(this@YueBrowserActivity, 14f), YueTheme.dp(this@YueBrowserActivity, 18f), YueTheme.dp(this@YueBrowserActivity, 14f))
        }
        val autoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, YueTheme.dp(this@YueBrowserActivity, 4f), 0, YueTheme.dp(this@YueBrowserActivity, 10f))
        }
        autoRow.addView(YueTheme.text(this, getString(R.string.translate_auto_title), 14.5f, palette.textPrimary),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        autoRow.addView(android.widget.Switch(this).apply {
            isChecked = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_AUTO_TRANSLATE, false)
            setOnCheckedChangeListener { _, checked ->
                YuePrefsClient.putBool(this@YueBrowserActivity, YuePrefsClient.KEY_AUTO_TRANSLATE, checked)
            }
        })
        col.addView(autoRow)

        var dlg: android.app.Dialog? = null

        fun optionRow(label: String, valLabel: String, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(this@YueBrowserActivity, palette.pillBg, 12f, palette.isDark)
                setPadding(YueTheme.dp(this@YueBrowserActivity, 12f), YueTheme.dp(this@YueBrowserActivity, 11f), YueTheme.dp(this@YueBrowserActivity, 12f), YueTheme.dp(this@YueBrowserActivity, 11f))
                setOnClickListener {
                    dlg?.dismiss()
                    onClick()
                }
            }
            row.addView(YueTheme.text(this, label, 14f, palette.textPrimary), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(YueTheme.text(this, valLabel, 13f, palette.accent, medium = true))
            col.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueBrowserActivity, 8f)
            })
        }

        val curSrc = YueTranslator.defaultSourceLang(this)
        val curDst = YueTranslator.defaultTargetLang(this)
        optionRow(getString(R.string.translate_source_lang), YueTranslator.labelFor(curSrc)) { showTranslateSourcePicker() }
        optionRow(getString(R.string.translate_pick_lang), YueTranslator.labelFor(curDst)) { showTranslateLanguagePicker() }

        if (host.isNotEmpty()) {
            val never = YueTranslator.isNeverTranslateHost(this, host)
            optionRow(
                if (never) getString(R.string.translate_allow_site, host) else getString(R.string.translate_never_site, host),
                ""
            ) {
                YueTranslator.setNeverTranslateHost(this, host, !never)
                if (!never) closeTranslateBar(restore = true)
            }
        }
        dlg = YueDialogs.showStyledDialog(
            ctx = this,
            palette = palette,
            title = getString(R.string.translate_options),
            iconPath = YueIcons.TRANSLATE,
            asBottomSheet = true,
            body = col
        )
    }

    private fun showTranslateSourcePicker() {
        val opts = listOf(YueTranslator.LangOption("auto", getString(R.string.translate_source_auto))) + YueTranslator.LANGUAGES
        val labels = opts.map { it.label }
        val cur = YueTranslator.defaultSourceLang(this)
        val checked = opts.indexOfFirst { it.code == cur }.coerceAtLeast(0)
        YueDialogs.showSingleChoice(
            ctx = this,
            title = getString(R.string.translate_source_lang),
            options = labels,
            selectedIndex = checked,
            iconPath = YueIcons.LANGUAGE,
            palette = palette
        ) { which ->
            YuePrefsClient.putString(this, YuePrefsClient.KEY_TRANSLATE_SOURCE_LANG, opts[which].code)
            startPageTranslation()
        }
    }

    private fun showTranslateLanguagePicker() {
        val langs = YueTranslator.LANGUAGES
        val labels = langs.map { it.label }
        val cur = YueTranslator.defaultTargetLang(this)
        val checked = langs.indexOfFirst { it.code == cur }.coerceAtLeast(0)
        YueDialogs.showSingleChoice(
            ctx = this,
            title = getString(R.string.translate_pick_lang),
            options = labels,
            selectedIndex = checked,
            iconPath = YueIcons.TRANSLATE,
            palette = palette
        ) { which ->
            val chosen = langs[which].code
            YuePrefsClient.putString(this, YuePrefsClient.KEY_TRANSLATE_LANG, chosen)
            startPageTranslation()
        }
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
                tab.themeColor = null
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
        applySitePoliciesToWebView(tab, wv, cleaned)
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
            textZoom = textZoomCache
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = false
            userAgentString = UserAgentManager.resolveFor(this@YueBrowserActivity, tab.url, tab.desktopMode)
            if (Build.VERSION.SDK_INT >= 26) {
                safeBrowsingEnabled = false
            }
            if (Build.VERSION.SDK_INT >= 33) {
                isAlgorithmicDarkeningAllowed = palette.isDark
            }
        }
        if (Build.VERSION.SDK_INT >= 26) {
            // Keep Chromium renderer alive at IMPORTANT priority while background media plays across app switches!
            wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }
        attachWebViewScrollAndEdgeGestures(wv, tab)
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
                    val reqPath = (request.url?.path ?: "").lowercase()
                    if (request.isForMainFrame && request.hasGesture() && reqPath.endsWith(".user.js")) {
                        YueUserscriptsActivity.promptInstallFromUrl(this@YueBrowserActivity, reqUrl, activityScope)
                        return true
                    }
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
                val prevHost = YueNative.nativeExtractHost(tab.url)
                val nextHost = YueNative.nativeExtractHost(url)
                tab.url = url
                tab.isLoading = true
                tab.progress = 15
                if (prevHost != nextHost) {
                    tab.themeColor = null
                    bgMediaController.clearTabMeta(tab.id)
                    if (tab.id == tabManager.activeTab()?.id) {
                        syncActiveTabPalette()
                    }
                }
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

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                // Recover gracefully without crashing the browser process if OS kills renderer under extreme RAM pressure
                val targetUrl = tab.url
                tabManager.destroyTabWebView(tab) { onBeforeWebViewDestroy(it) }
                if (!isFinishing && !isDestroyed && tab.id == tabManager.activeTab()?.id && !tab.isNtp && targetUrl.isNotEmpty()) {
                    attachAndLoadTab(tab, targetUrl)
                    refreshUi()
                }
                return true
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                val errUrl = error.url ?: tab.url
                val errHost = YueNative.nativeExtractHost(errUrl)
                val mainHost = YueNative.nativeExtractHost(tab.url)
                if (errHost != mainHost || isFinishing || isDestroyed) {
                    handler.cancel()
                    return
                }
                YueDialogs.showConfirm(
                    ctx = this@YueBrowserActivity,
                    title = getString(R.string.ssl_warning_title),
                    message = getString(R.string.ssl_warning_body, errHost),
                    positiveText = getString(R.string.ssl_proceed),
                    negativeText = getString(R.string.cancel),
                    iconPath = YueIcons.WARN,
                    danger = true,
                    palette = palette,
                    onPositive = {
                        tab.sslBypassedHost = errHost
                        handler.proceed()
                        refreshToolbarOnly()
                    },
                    onNegative = { handler.cancel() },
                    onCancel = { handler.cancel() }
                )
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
                val site = YuePrefsClient.getSiteSetting(this@YueBrowserActivity, YueNative.nativeExtractHost(tab.url))
                if (!isUserGesture && site.allowPopups != 1) return false
                // Preserve real WebViewTransport so OAuth `window.opener` / `postMessage` works intact!
                val popupTab = tabManager.createTab("about:blank", makeActive = true)
                val popupWv = ensureWebView(popupTab)
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                transport.webView = popupWv
                resultMsg.sendToTarget()
                refreshUi()
                return true
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                val host = YueNative.nativeExtractHost(origin)
                val site = YuePrefsClient.getSiteSetting(this@YueBrowserActivity, host)
                when (site.allowLocation) {
                    1 -> callback.invoke(origin, true, false)
                    2 -> callback.invoke(origin, false, false)
                    else -> {
                        if (isFinishing || isDestroyed) {
                            callback.invoke(origin, false, false)
                            return
                        }
                        YueDialogs.showConfirm(
                            ctx = this@YueBrowserActivity,
                            title = getString(R.string.site_location_perm),
                            message = getString(R.string.perm_location_body, host.ifEmpty { origin }),
                            positiveText = getString(R.string.allow),
                            negativeText = getString(R.string.deny),
                            iconPath = YueIcons.SHIELD,
                            palette = palette,
                            onPositive = {
                                if (!isIncognito && host.isNotEmpty()) YuePrefsClient.setSiteAllowLocation(this@YueBrowserActivity, host, 1)
                                callback.invoke(origin, true, false)
                            },
                            onNegative = {
                                if (!isIncognito && host.isNotEmpty()) YuePrefsClient.setSiteAllowLocation(this@YueBrowserActivity, host, 2)
                                callback.invoke(origin, false, false)
                            },
                            onCancel = { callback.invoke(origin, false, false) }
                        )
                    }
                }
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
                    YueDialogs.showConfirm(
                        ctx = this@YueBrowserActivity,
                        title = getString(R.string.perm_mic_title),
                        message = getString(R.string.perm_mic_body, host),
                        positiveText = getString(R.string.allow),
                        negativeText = getString(R.string.deny),
                        iconPath = YueIcons.MIC,
                        palette = palette,
                        onPositive = { request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) },
                        onNegative = { request.deny() },
                        onCancel = { request.deny() }
                    )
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
        YueDialogs.showConfirm(
            ctx = this,
            title = getString(R.string.https_warning_title),
            message = getString(R.string.https_warning_body, host),
            positiveText = getString(R.string.https_continue_http),
            negativeText = getString(R.string.cancel),
            iconPath = YueIcons.LOCK,
            danger = true,
            palette = palette,
            onPositive = {
                httpAllowedHosts.add(host)
                view.loadUrl(httpUrl)
            }
        )
    }

    protected fun refreshUi() {
        val active = tabManager.activeTab() ?: return
        syncActiveTabPalette()
        for (t in tabManager.tabs) {
            t.webView?.visibility = if (t.id == active.id && !active.isNtp) View.VISIBLE else View.GONE
        }
        ntpView.visibility = if (active.isNtp) View.VISIBLE else View.GONE
        if (active.isNtp) {
            toolbarHost.resetScrollVisibility()
            val shortcuts = YuePrefsClient.loadShortcuts(this)
            val blocked = YuePrefsClient.getLong(this, YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED, 0L)
            val dnsOn = YuePrefsClient.getBool(this, YuePrefsClient.KEY_DNS_ENABLED, false)
            val dnsLabel = if (dnsOn) getString(R.string.dns_auto) else getString(R.string.dns_off)
            ntpView.render(palette, shortcuts, blocked, dnsLabel)
        }
        syncBrowserFrameMargins()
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
        val host = YueNative.nativeExtractHost(tab.url)
        val site = if (host.isNotEmpty()) YuePrefsClient.getSiteSetting(this, host) else YuePrefsClient.SiteSetting()
        wv.settings.apply {
            javaScriptEnabled = site.blockJs == 0
            javaScriptCanOpenWindowsAutomatically = site.allowPopups == 1
            textZoom = textZoomCache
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
        YueDialogs.showActionMenu(
            ctx = this,
            title = getString(R.string.tabs_normal, tabManager.tabs.size),
            iconPath = YueIcons.LAYOUT,
            palette = palette,
            items = listOf(
                YueDialogs.MenuItem(getString(R.string.new_tab), YueIcons.PLUS) { openNewTab("yue://newtab") },
                YueDialogs.MenuItem(getString(R.string.incognito_tab), YueIcons.INCOGNITO) { switchIncognitoWindow() },
                YueDialogs.MenuItem(getString(R.string.close_all_tabs), YueIcons.TRASH, danger = true) {
                    tabManager.closeAllTabs { onBeforeWebViewDestroy(it) }
                    tabManager.createTab("yue://newtab", makeActive = true)
                    refreshUi()
                    persistTabsAsync()
                }
            )
        )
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
                onSettings = { openSettingsPage(null) },
                onCopyLink = {
                    if (!tab.isNtp && tab.url.isNotEmpty()) copyLinkWithPreference(tab.url)
                },
                onShare = {
                    if (!tab.isNtp && tab.url.isNotEmpty()) shareUrl(tab.url, tab.title)
                },
                onReaderMode = { openReaderMode() },
                onExportSheet = { openExportSheet() },
                onTextZoom = { openTextZoomSheet() },
                onExtensions = {
                    prepareForInternalActivity()
                    startActivity(Intent(this, YueUserscriptsActivity::class.java))
                },
                onWebConsole = { toggleWebConsole() }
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
            val payloadPath = writeTempIpcPayload("source", decoded)
            if (payloadPath == null) YueSourceViewerActivity.pendingSourceText = decoded
            prepareForInternalActivity()
            startActivity(Intent(this, YueSourceViewerActivity::class.java).apply {
                putExtra(YueSourceViewerActivity.EXTRA_URL, tab.url)
                putExtra(YueSourceViewerActivity.EXTRA_INCOGNITO, isIncognito)
                if (payloadPath != null) putExtra(YueSourceViewerActivity.EXTRA_PAYLOAD_FILE, payloadPath)
            })
        }
    }

    private fun writeTempIpcPayload(prefix: String, text: String): String? {
        if (text.isEmpty()) return null
        return runCatching {
            val dir = java.io.File(cacheDir, "ipc_payload").apply { mkdirs() }
            val f = java.io.File(dir, "${prefix}_${System.nanoTime()}.tmp")
            f.writeText(text, Charsets.UTF_8)
            f.absolutePath
        }.getOrNull()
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

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!isIncognito && ::toolbarHost.isInitialized) {
            val nextBase = YueTheme.resolve(this, false, newConfig.uiMode)
            if (nextBase != basePalette) {
                applyLiveAppearance(newConfig.uiMode)
            }
        }
    }

    private fun computeEffectivePalette(): YueTheme.Palette {
        val active = if (::tabManager.isInitialized) tabManager.activeTab() else null
        return if (!isIncognito && dynamicTabColorCache && active != null && !active.isNtp) {
            YueTheme.forTabColor(basePalette, active.themeColor)
        } else {
            basePalette
        }
    }

    private fun syncActiveTabPalette() {
        if (!::toolbarHost.isInitialized) return
        val target = computeEffectivePalette()
        if (target != palette) {
            applyResolvedPalette(target)
        }
    }

    private fun applyResolvedPalette(target: YueTheme.Palette) {
        palette = target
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
    }

    private fun applyLiveAppearance(overrideUiMode: Int? = null) {
        basePalette = YueTheme.resolve(this, isIncognito, overrideUiMode)
        currentPreset = BrowserLayoutPreset.fromId(
            YuePrefsClient.getInt(this, YuePrefsClient.KEY_LAYOUT_PRESET, BrowserLayoutPreset.DEFAULT.id)
        )
        applyResolvedPalette(computeEffectivePalette())
        if (Build.VERSION.SDK_INT >= 33) {
            for (t in tabManager.tabs) {
                t.webView?.settings?.isAlgorithmicDarkeningAllowed = basePalette.isDark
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
                    YueDialogs.showConfirm(
                        ctx = this,
                        title = getString(R.string.qr_result_url),
                        message = parsed.value,
                        positiveText = getString(R.string.open),
                        negativeText = getString(R.string.cancel),
                        neutralText = getString(R.string.copy),
                        onNeutral = { copyToClipboard(parsed.value) },
                        iconPath = YueIcons.QR,
                        palette = palette,
                        onPositive = { navigateActiveTab(parsed.value) }
                    )
                } else {
                    YueDialogs.showConfirm(
                        ctx = this,
                        title = getString(R.string.qr_result_text),
                        message = parsed.value,
                        positiveText = getString(R.string.copy),
                        negativeText = getString(R.string.cancel),
                        neutralText = getString(R.string.open),
                        onNeutral = { openUserInput(parsed.value) },
                        iconPath = YueIcons.QR,
                        palette = palette,
                        onPositive = { copyToClipboard(parsed.value) }
                    )
                }
            }
            REQ_SETTINGS -> {
                val openUrl = data?.getStringExtra(YueSettingsActivity.EXTRA_OPEN_URL)
                val newLang = YueLocaleHelper.activeLanguageCode(this)
                if (newLang != activeLanguageCode) {
                    recreate() // Recreate ONLY when app language actually changed!
                } else {
                    refreshRuntimeSettingCaches()
                    applyLiveAppearance()
                }
                if (!openUrl.isNullOrEmpty()) {
                    openNewTab(openUrl)
                }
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
            REQ_AUTOFILL_AUTH -> {
                val entry = pendingAutofillEntry
                val targetTabId = pendingAutofillTabId
                pendingAutofillEntry = null
                pendingAutofillTabId = -1
                if (resultCode == RESULT_OK && entry != null) {
                    val tab = tabManager.findTabById(targetTabId)
                    val wv = tab?.webView
                    if (tab != null && wv != null && tab.sslBypassedHost.isEmpty() &&
                        YueNative.nativeExtractHost(tab.url).equals(entry.host, ignoreCase = true)
                    ) {
                        fillCredentialIntoWebView(wv, entry)
                    }
                }
            }
        }
    }

    protected fun copyToClipboard(text: String, showToast: Boolean = true) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Yue", text)
        if (isIncognito && Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = android.os.PersistableBundle().apply {
                putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        if (showToast) {
            Toast.makeText(this, getString(R.string.copied), Toast.LENGTH_SHORT).show()
        }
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
            translateBar.visibility == View.VISIBLE -> closeTranslateBar(restore = false)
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

    private fun refreshRuntimeSettingCaches() {
        bgPlayEnabledCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_BG_PLAY, true)
        autoPipEnabledCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_PIP, true)
        autoHideToolbarCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_HIDE_TOOLBAR, false)
        edgeGesturesCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_EDGE_GESTURES, true)
        textZoomCache = YuePrefsClient.getInt(this, YuePrefsClient.KEY_TEXT_ZOOM, 100).coerceIn(50, 200)
        videoGesturesCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_VIDEO_GESTURES, true)
        dynamicTabColorCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_DYNAMIC_TAB_COLOR, true)
        fullscreenVideoContainer.gesturesEnabled = videoGesturesCache
        for (t in tabManager.tabs) {
            t.webView?.settings?.textZoom = textZoomCache
        }
        syncBrowserFrameMargins()
    }

    override fun onResume() {
        super.onResume()
        launchingInternalActivity = false
        refreshRuntimeSettingCaches()
        if (!isIncognito && ::toolbarHost.isInitialized) {
            val liveBase = YueTheme.resolve(this, false)
            if (liveBase != basePalette) {
                applyLiveAppearance()
            } else {
                syncActiveTabPalette()
                refreshToolbarOnly()
            }
        }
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
            toolbarHost.resetScrollVisibility()
            topChromeGroup.visibility = View.GONE
            toolbarHost.bottomSlot.visibility = View.GONE
            mainColumn.setPadding(0, 0, 0, 0)
        } else {
            swipeRefresh.isEnabled = true
            topChromeGroup.visibility = View.VISIBLE
            toolbarHost.bottomSlot.visibility = View.VISIBLE
            mainColumn.visibility = View.VISIBLE
            mainColumn.requestApplyInsets()
            syncBrowserFrameMargins()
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
        MediaPlaybackService.commandListener = null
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
        if (!isIncognito && YuePrefsClient.getBool(this, YuePrefsClient.KEY_SAVE_PASSWORDS, true) &&
            pwdBridgeJs.isNotEmpty() &&
            androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            try {
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(wv, pwdBridgeJs, setOf("https://*"))
            } catch (_: RuntimeException) {
            }
        }
        wv.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            val name = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
            val lowerUrl = url.lowercase()
            when {
                lowerUrl.endsWith(".user.js") || lowerUrl.contains(".user.js?") || name.lowercase().endsWith(".user.js") ->
                    YueUserscriptsActivity.promptInstallFromUrl(this, url, activityScope)
                lowerUrl.contains(".m3u8") ->
                    DownloadCoordinator.startHlsDownload(this, url, name, tab.url, isIncognito)
                else ->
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
            return ShieldsManager.buildCosmeticBundleResponse(this, safeUrl, tab.desktopMode, isIncognito)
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
        // Keep network sniffing strictly limited to real media/stream/document assets like Via (ignore noisy icons/images)
        val lowerReqPath = (uri.path ?: "").lowercase()
        val isUiImageNoise = dest.equals("image", ignoreCase = true) ||
            accept.startsWith("image/", ignoreCase = true) ||
            lowerReqPath.endsWith(".png") || lowerReqPath.endsWith(".jpg") || lowerReqPath.endsWith(".jpeg") ||
            lowerReqPath.endsWith(".webp") || lowerReqPath.endsWith(".gif") || lowerReqPath.endsWith(".svg") ||
            lowerReqPath.endsWith(".avif") || lowerReqPath.endsWith(".ico")
        if (!isUiImageNoise && mediaSnifferRegistry.record(tab.id, tab.url, reqUrl, dest, accept)) {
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
        toolbarHost.resetScrollVisibility()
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
        if (!isIncognito && tab.sslBypassedHost.isEmpty() && url.startsWith("https://") &&
            YuePrefsClient.getBool(this, YuePrefsClient.KEY_SAVE_PASSWORDS, true)
        ) {
            tab.webView?.postDelayed({
                if (!isFinishing && !isDestroyed && tab.url == url) {
                    tab.webView?.let { maybeOfferAutofill(tab, it, url) }
                }
            }, 350L)
        }
        tab.webView?.postDelayed({
            if (!isFinishing && !isDestroyed && tab.url == url) {
                tab.webView?.let { probeTabThemeColor(tab, it, url) }
            }
        }, 280L)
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
        val docEndScripts = if (isIncognito) "" else YueUserscriptEngine.buildDocumentEndJs(this, url)
        if (docEndScripts.isNotEmpty()) {
            wv.evaluateJavascript(docEndScripts, null)
        }
        if (!isIncognito && tab.sslBypassedHost.isEmpty() && url.startsWith("https://") &&
            YuePrefsClient.getBool(this, YuePrefsClient.KEY_SAVE_PASSWORDS, true)
        ) {
            maybeOfferAutofill(tab, wv, url)
        }
        if (!isIncognito && tab.id == tabManager.activeTab()?.id &&
            YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_TRANSLATE, false)
        ) {
            maybeAutoTranslatePage(tab, wv, url)
        }
        probeTabThemeColor(tab, wv, url)
    }

    private fun probeTabThemeColor(tab: TabManager.BrowserTab, wv: WebView, expectedUrl: String) {
        if (isIncognito || tab.isNtp || !dynamicTabColorCache) return
        if (!expectedUrl.startsWith("http://") && !expectedUrl.startsWith("https://")) return
        wv.evaluateJavascript(THEME_COLOR_EXTRACT_JS) { raw ->
            if (isFinishing || isDestroyed || tab.url != expectedUrl) return@evaluateJavascript
            val parsed = YueTheme.parseCssColor(decodeEvaluateJsString(raw))
            if (parsed != tab.themeColor) {
                tab.themeColor = parsed
                if (tab.id == tabManager.activeTab()?.id) {
                    syncActiveTabPalette()
                    refreshToolbarOnly()
                }
            }
        }
    }

    private fun maybeAutoTranslatePage(tab: TabManager.BrowserTab, wv: WebView, url: String) {
        val host = YueNative.nativeExtractHost(url)
        if (host.isEmpty() || YueTranslator.isNeverTranslateHost(this, host)) return
        val targetLang = YueTranslator.defaultTargetLang(this)
        val targetPrefix = targetLang.substringBefore('-').lowercase()
        wv.evaluateJavascript("(function(){return (document.documentElement&&document.documentElement.lang)||'';})()") { raw ->
            if (isFinishing || isDestroyed || tab.id != tabManager.activeTab()?.id || translateActive) return@evaluateJavascript
            val pageLang = decodeEvaluateJsString(raw).trim().lowercase().substringBefore('-')
            if (pageLang.isNotEmpty() && pageLang != targetPrefix) {
                startPageTranslation()
            }
        }
    }

    private fun maybeOfferAutofill(tab: TabManager.BrowserTab, wv: WebView, url: String) {
        if (tab.sslBypassedHost.isNotEmpty() || !url.startsWith("https://")) return
        val entries = YuePasswordVault.listEntriesForUrl(this, url)
        if (entries.isEmpty()) return
        val host = YueNative.nativeExtractHost(url)
        val promptKey = "${tab.id}:$host"
        if (promptKey == lastPromptedLoginKey) return
        wv.evaluateJavascript("(function(){return !!document.querySelector('input[type=\"password\"]');})()") { res ->
            if (res == "true" && !isFinishing && !isDestroyed && tab.id == tabManager.activeTab()?.id) {
                lastPromptedLoginKey = promptKey
                YueDialogs.showActionMenu(
                    ctx = this,
                    title = getString(R.string.passwords_autofill_title, host),
                    iconPath = YueIcons.KEY,
                    palette = palette,
                    items = entries.map { entry ->
                        YueDialogs.MenuItem(entry.username, YueIcons.PERSON) {
                            authenticateAndFillEntry(tab.id, wv, entry)
                        }
                    }
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun authenticateAndFillEntry(tabId: Int, wv: WebView, entry: YuePrefsClient.CredentialEntry) {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        if (km != null && km.isDeviceSecure) {
            val intent = km.createConfirmDeviceCredentialIntent(
                getString(R.string.passwords_autofill_title, entry.host),
                getString(R.string.passwords_unlock_desc)
            )
            if (intent != null) {
                pendingAutofillTabId = tabId
                pendingAutofillEntry = entry
                prepareForInternalActivity()
                try {
                    startActivityForResult(intent, REQ_AUTOFILL_AUTH)
                    return
                } catch (_: Exception) {
                    pendingAutofillEntry = null
                    pendingAutofillTabId = -1
                }
            }
        }
        fillCredentialIntoWebView(wv, entry)
    }

    private fun fillCredentialIntoWebView(wv: WebView, entry: YuePrefsClient.CredentialEntry) {
        val plain = YuePasswordVault.decryptEntry(entry)
        if (plain.isEmpty()) return
        val uJson = org.json.JSONObject.quote(entry.username)
        val pJson = org.json.JSONObject.quote(plain)
        wv.evaluateJavascript("if(window.__yueFillLogin){window.__yueFillLogin($uJson,$pJson);}", null)
    }

    private fun syncBrowserFrameMargins() {
        val lp = swipeRefresh.layoutParams as? FrameLayout.LayoutParams ?: return
        val topH = if (topChromeGroup.visibility == View.VISIBLE) topChromeGroup.height else 0
        val botH = if (toolbarHost.bottomSlot.visibility == View.VISIBLE) toolbarHost.bottomSlot.height else 0
        val isFloatingZen = currentPreset == BrowserLayoutPreset.TICH_PHONG_ZEN
        val wantTopMargin = if (autoHideToolbarCache) 0 else topH
        val wantBotMargin = if (autoHideToolbarCache || isFloatingZen) 0 else botH
        if (lp.topMargin != wantTopMargin || lp.bottomMargin != wantBotMargin) {
            lp.topMargin = wantTopMargin
            lp.bottomMargin = wantBotMargin
            swipeRefresh.layoutParams = lp
        }
        val ntpPadTop = if (autoHideToolbarCache) topH else 0
        val ntpPadBot = if (autoHideToolbarCache || isFloatingZen) botH else 0
        if (ntpView.paddingTop != ntpPadTop || ntpView.paddingBottom != ntpPadBot) {
            ntpView.setPadding(0, ntpPadTop, 0, ntpPadBot)
        }
    }

    private fun applySitePoliciesToWebView(tab: TabManager.BrowserTab, wv: WebView, url: String) {
        val host = YueNative.nativeExtractHost(url)
        val site = if (host.isNotEmpty()) YuePrefsClient.getSiteSetting(this, host) else YuePrefsClient.SiteSetting()
        when (site.rememberDesktop) {
            1 -> tab.desktopMode = true
            2 -> tab.desktopMode = false
        }
        wv.settings.apply {
            javaScriptEnabled = site.blockJs == 0
            javaScriptCanOpenWindowsAutomatically = site.allowPopups == 1
            textZoom = textZoomCache
            useWideViewPort = true
            loadWithOverviewMode = tab.desktopMode
            layoutAlgorithm = if (tab.desktopMode) WebSettings.LayoutAlgorithm.NORMAL else WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
            userAgentString = UserAgentManager.resolveFor(this@YueBrowserActivity, url, tab.desktopMode)
        }
    }

    private fun attachWebViewScrollAndEdgeGestures(wv: WebView, tab: TabManager.BrowserTab) {
        wv.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            if (!autoHideToolbarCache || tab.isNtp || activeCustomView != null || tab.id != tabManager.activeTab()?.id) return@setOnScrollChangeListener
            val dy = scrollY - oldScrollY
            if (scrollY <= 8 || dy < -18) {
                toolbarHost.setScrollHidden(false)
            } else if (dy > 22 && scrollY > 64) {
                toolbarHost.setScrollHidden(true)
            }
        }
        var edgeStartX = 0f
        var edgeStartY = 0f
        var edgeActive = 0 // 0=none, 1=left(back), 2=right(fwd)
        val edgeWidthPx = YueTheme.dpF(this, 26f)
        val triggerPx = YueTheme.dpF(this, 76f)
        wv.setOnTouchListener { view, ev ->
            if (!edgeGesturesCache) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    edgeStartX = ev.x
                    edgeStartY = ev.y
                    edgeActive = when {
                        ev.x <= edgeWidthPx -> 1
                        ev.x >= view.width - edgeWidthPx -> 2
                        else -> 0
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (edgeActive != 0) {
                        val dx = ev.x - edgeStartX
                        val dy = ev.y - edgeStartY
                        if (abs(dx) > triggerPx && abs(dx) > abs(dy) * 2.0f) {
                            if (edgeActive == 1 && dx > 0f && wv.canGoBack()) {
                                view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                                wv.goBack()
                            } else if (edgeActive == 2 && dx < 0f && wv.canGoForward()) {
                                view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                                wv.goForward()
                            }
                        }
                        edgeActive = 0
                    }
                }
                MotionEvent.ACTION_CANCEL -> edgeActive = 0
            }
            false
        }
    }

    private fun copyLinkWithPreference(rawUrl: String) {
        val clean = if (YuePrefsClient.getBool(this, YuePrefsClient.KEY_CLEAN_COPY_LINK, true)) {
            YueNative.nativeStripTrackingParams(rawUrl)
        } else rawUrl
        copyToClipboard(clean, showToast = false)
        Toast.makeText(this, getString(R.string.link_copied), Toast.LENGTH_SHORT).show()
    }

    private fun shareUrl(url: String, title: String) {
        if (url.isBlank()) return
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
            if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
        }
        startActivity(Intent.createChooser(share, getString(R.string.share_link)))
    }

    private fun openReaderMode() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (tab.isNtp || wv == null || readerModeJs.isEmpty()) {
            Toast.makeText(this, getString(R.string.reader_empty), Toast.LENGTH_SHORT).show()
            return
        }
        wv.evaluateJavascript(readerModeJs) { rawJson ->
            val decoded = decodeEvaluateJsString(rawJson)
            val payloadPath = writeTempIpcPayload("reader", decoded)
            if (payloadPath == null) YueReaderActivity.pendingArticleJson = decoded
            prepareForInternalActivity()
            startActivity(Intent(this, YueReaderActivity::class.java).apply {
                putExtra(YueReaderActivity.EXTRA_URL, tab.url)
                putExtra(YueReaderActivity.EXTRA_INCOGNITO, isIncognito)
                if (payloadPath != null) putExtra(YueReaderActivity.EXTRA_PAYLOAD_FILE, payloadPath)
            })
        }
    }

    private fun openExportSheet() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (tab.isNtp || wv == null) {
            Toast.makeText(this, getString(R.string.source_empty), Toast.LENGTH_SHORT).show()
            return
        }
        YueSheets.showExportSheet(
            this,
            palette,
            onShare = { shareUrl(tab.url, tab.title) },
            onCopy = { copyLinkWithPreference(tab.url) },
            onQr = { QrMatrixEncoder.showQrDialog(this, tab.url, tab.title, palette) },
            onPdf = { YuePageExporter.exportPdf(this, wv, tab.title) },
            onOfflineMht = { YuePageExporter.saveOfflineMht(this, wv, tab.title) },
            onShotVisible = { YuePageExporter.captureScreenshot(this, wv, tab.title, fullPage = false, scope = activityScope) },
            onShotFull = { YuePageExporter.captureScreenshot(this, wv, tab.title, fullPage = true, scope = activityScope) },
            onWebConsole = { toggleWebConsole() }
        )
    }

    private fun openTextZoomSheet() {
        YueSheets.showTextZoomSheet(this, palette, textZoomCache) { newZoom ->
            textZoomCache = newZoom
            YuePrefsClient.putInt(this, YuePrefsClient.KEY_TEXT_ZOOM, newZoom)
            for (t in tabManager.tabs) {
                t.webView?.settings?.textZoom = newZoom
            }
        }
    }

    private fun toggleWebConsole() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (tab.isNtp || wv == null || webConsoleJs.isEmpty()) {
            Toast.makeText(this, getString(R.string.source_empty), Toast.LENGTH_SHORT).show()
            return
        }
        wv.evaluateJavascript(webConsoleJs, null)
    }

    private val readerModeJs: String by lazy {
        try { assets.open("js/reader_mode.js").bufferedReader().use { it.readText() } } catch (_: Exception) { "" }
    }

    private val webConsoleJs: String by lazy {
        try { assets.open("js/yue_console.js").bufferedReader().use { it.readText() } } catch (_: Exception) { "" }
    }

    private val pwdBridgeJs: String by lazy {
        try { assets.open("js/pwd_bridge.js").bufferedReader().use { it.readText() } } catch (_: Exception) { "" }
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
        mediaSnifferRegistry.listForTab(tab.id).count { it.category != 3 }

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
        private const val REQ_AUTOFILL_AUTH = 4508

        private const val THEME_COLOR_EXTRACT_JS =
            "(function(){try{" +
            "var ms=document.querySelectorAll('meta[name=\"theme-color\" i]');" +
            "for(var i=0;i<ms.length;i++){var m=ms[i];var mq=m.getAttribute('media');" +
            "if(mq&&window.matchMedia&&!window.matchMedia(mq).matches)continue;" +
            "var c=(m.getAttribute('content')||'').trim();if(c)return c;}" +
            "var probe=function(el){if(!el)return '';var bg=getComputedStyle(el).backgroundColor;" +
            "if(!bg||bg==='transparent'||bg==='rgba(0, 0, 0, 0)')return '';" +
            "var r=bg.match(/rgba?\\(\\s*\\d+\\s*,\\s*\\d+\\s*,\\s*\\d+(?:\\s*,\\s*([\\d.]+))?\\s*\\)/i);" +
            "if(r&&r[1]!==undefined&&parseFloat(r[1])<0.78)return '';return bg;};" +
            "var els=document.elementsFromPoint?document.elementsFromPoint(Math.floor(window.innerWidth/2),12):[];" +
            "for(var j=0;j<els.length&&j<4;j++){if(els[j]===document.documentElement)continue;" +
            "var pr=probe(els[j]);if(pr)return pr;}" +
            "var hd=probe(document.querySelector('header,nav,[role=\"banner\"]'));if(hd)return hd;" +
            "return probe(document.body)||probe(document.documentElement)||'';" +
            "}catch(e){return '';}})()"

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
