package vn.tp.yue.core

import vn.tp.yue.ui.YueToast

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
import android.os.Looper
import android.os.Message
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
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
import vn.tp.yue.userscripts.UserscriptAssetStore
import vn.tp.yue.userscripts.YueExtensionsStoreActivity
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
    private lateinit var findPrevBtn: ImageView
    private lateinit var findNextBtn: ImageView
    private lateinit var findCloseBtn: ImageView
    private lateinit var translateBar: LinearLayout
    private lateinit var translateIcBtn: ImageView
    private lateinit var translateStatusTv: TextView
    private lateinit var translateLangBtn: TextView
    private lateinit var translateToggleBtn: TextView
    private lateinit var translateOptsBtn: ImageView
    private lateinit var translateCloseBtn: ImageView
    private var suppressFindWatcher = false
    private lateinit var swipeRefresh: YueSwipeRefreshLayout
    private lateinit var viewportContainer: FrameLayout
    private lateinit var errorOverlay: FrameLayout
    private lateinit var errorCard: LinearLayout
    private lateinit var errorIconHolder: FrameLayout
    private lateinit var errorTitleTv: TextView
    private lateinit var errorHostTv: TextView
    private lateinit var errorDescTv: TextView
    private lateinit var errorBypassHintTv: TextView
    private lateinit var errorRetryBtn: TextView
    private lateinit var errorHomeBtn: TextView
    private lateinit var ntpView: YueNtpView
    protected lateinit var fullscreenVideoContainer: YueVideoGestureOverlay
    private lateinit var eqDrawer: vn.tp.yue.media.YueFullscreenEqDrawer
    private lateinit var inlineVideoCapsule: LinearLayout
    private var inlinePlayBtn: ImageView? = null
    private var inlineMuteBtn: ImageView? = null
    private var inlineSpeedTv: TextView? = null
    private lateinit var aiFloatingFab: FrameLayout
    private lateinit var aiFloatingFabIcon: ImageView
    private var aiFabDragging = false
    private var inlineCapsuleDismissedKey = ""
    private var inlineCapsuleVisibleUntilMs = 0L
    private val hideInlineCapsuleRunnable = Runnable { refreshInlineVideoCapsule() }
    private var inlineSpeedIndex = 2
    private lateinit var tabSwitcher: YueTabSwitcherView
    private lateinit var omniboxOverlay: YueOmniboxOverlay
    // Predictive back (Android 13+/14+) and the finger-tracking page swipe it shares with edge gestures
    private lateinit var pageSwipe: vn.tp.yue.ui.YueMotion.PageSwipe
    private var backReg: vn.tp.yue.ui.YueBack.Registration? = null
    private var backMode = 0 // 0 none, 1 page, 2 overlay

    protected var activeCustomView: View? = null
    protected var activeCustomCallback: WebChromeClient.CustomViewCallback? = null
    // WebView drops the page to the top when a video goes fullscreen and never puts it back:
    // remember where each page was (outside fullscreen) and scroll back after the video exits.
    private val lastPageScroll = java.util.WeakHashMap<WebView, IntArray>()
    private var fsRestoreWebView: java.lang.ref.WeakReference<WebView>? = null
    private var fsRestoreScroll: IntArray? = null
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private val httpAllowedHosts = mutableSetOf<String>()
    private val sslAllowedCerts = mutableMapOf<String, String>()
    private val sslPendingCerts = mutableMapOf<SslErrorHandler, String>()
    private val popupPromptedHosts = mutableSetOf<String>()
    private val grantedMediaSites = mutableSetOf<String>()
    private val memoryGuard = YueMemoryGuard()
    private var lastMemPollMs = 0L
    private lateinit var undoBar: vn.tp.yue.ui.YueUndoBar
    private lateinit var barsHandle: vn.tp.yue.ui.YueBarsHandle
    private lateinit var liveTabStrip: vn.tp.yue.ui.YueLiveTabStripOverlay
    private var toolbarSwipeController: vn.tp.yue.ui.YueToolbarSwipeController? = null
    private data class ClosedTabSnapshot(val url: String, val title: String, val desktopMode: Boolean, val index: Int)
    private var lastClosedTab: ClosedTabSnapshot? = null
    private var loadWatchdogRunnable: Runnable? = null
    private var activeSslDialogHost: String? = null
    private val pendingSslHandlers = mutableListOf<SslErrorHandler>()
    private val mediaSnifferRegistry = MediaSnifferRegistry()
    private lateinit var bgMediaController: BackgroundMediaController
    private val xhrBridge by lazy { YueSameOriginXhrBridge(this, isIncognito) }
    private var pipVideoW = 16
    private var pipVideoH = 9
    private var fsAutoRotateCache = true
    private var fsSavedOrientation: Int? = null
    private var fsWasPortrait = false
    private var fsSavedCutoutMode: Int? = null
    private var fsOrientationFromVideo = false
    private var fsDecorEdgeToEdge = false
    private val resetChildInsets = Runnable {
        if (Build.VERSION.SDK_INT >= 30 && !fsDecorEdgeToEdge && activeCustomView == null) {
            for (i in 0 until rootStack.childCount) {
                rootStack.getChildAt(i).dispatchApplyWindowInsets(android.view.WindowInsets.CONSUMED)
            }
        }
    }
    /** The user pressed the rotate button: the video's shape no longer decides. */
    private var fsOrientationManual = false
    private val fsOrientationFallback = Runnable {
        // The page never reported the video size: use the last known one (16:9 by default).
        if (activeCustomView != null && !fsOrientationFromVideo) applyFullscreenOrientation(pipVideoW, pipVideoH)
    }
    private var pipEnteringFromFullscreen = false
    private var lastPipParamsKey = ""
    private var launchingInternalActivity = false
    private var isActivityResumed = false
    private var lastBackgroundedAtMs = 0L
    private val lastSpaVideoKey = HashMap<Int, String>()
    private val lastYtTweakVid = HashMap<Int, String>()
    @Volatile
    private var bgPlayEnabledCache = true
    @Volatile
    private var autoPipEnabledCache = true
    @Volatile
    private var pipPreferBgAudioCache = false
    @Volatile
    private var autoHideToolbarCache = true
    @Volatile
    private var pullToRefreshCache = true
    private var scrollHideCooldownUntilMs = 0L
    @Volatile
    private var openNewTabOnBlankCache = true
    @Volatile
    private var edgeGesturesCache = true
    private var smoothFlingCache = true
    private var homepageUrlCache = ""
    private var blockAutoplayCache = false
    private var forceZoomCache = false
    private var keepScreenOnCache = false
    private var volumeKeyScrollCache = false
    @Volatile
    private var textZoomCache = 100
    @Volatile
    private var videoGesturesCache = true
    @Volatile
    private var dynamicTabColorCache = true
    private var notifPermissionRequested = false
    private var lastPromptedLoginKey = ""
    private var lastOfferedSaveKey = ""
    private var lastFocusAutofillKey = ""
    private var lastFocusAutofillMs = 0L
    private var activeLanguageCode = ""
    private var seenShieldsGen: Long = -1L
    private var seenUserscriptGen: Long = YueUserscriptEngine.currentGeneration()
    private var pendingAutofillTabId: Int = -1
    private var pendingAutofillEntry: YuePrefsClient.CredentialEntry? = null
    private var pendingRuntimePermsOk: (() -> Unit)? = null
    private var pendingRuntimePermsDeny: (() -> Unit)? = null

    private fun handleMediaControlCommand(cmd: String, arg: Int) {
        // A Yue Voice read-aloud session owns the media controls / island while it is active.
        if (vn.tp.yue.userscripts.YueReadingSession.handleCommand(cmd, arg)) return
        val lastMediaId = bgMediaController.latestMedia?.tabId ?: -1
        val targetTab = tabManager.findTabById(lastMediaId)
            ?: tabManager.tabs.firstOrNull { it.isMediaProtected() }
            ?: tabManager.activeTab()
        if (cmd == "STOP_SESSION") {
            MediaPlaybackService.markLocalStopped()
            targetTab?.isMediaPlaying = false
            bgMediaController.sendControl(targetTab?.webView, "PAUSE", "stop")
            return
        }
        bgMediaController.sendControl(targetTab?.webView, cmd, arg.toString())
    }

    private fun runWithRuntimePermissions(perms: Array<String>, onGranted: () -> Unit, onDenied: () -> Unit) {
        if (Build.VERSION.SDK_INT < 23) {
            onGranted()
            return
        }
        val missing = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            onGranted()
            return
        }
        pendingRuntimePermsDeny?.invoke()
        pendingRuntimePermsOk = onGranted
        pendingRuntimePermsDeny = onDenied
        try {
            requestPermissions(missing.toTypedArray(), REQ_WEB_PERM)
        } catch (_: RuntimeException) {
            pendingRuntimePermsOk = null
            pendingRuntimePermsDeny = null
            onDenied()
        }
    }

    private val browserPipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == MediaPlaybackService.ACTION_REMOTE_MEDIA_CMD) {
                val targetIncog = intent.getBooleanExtra(MediaPlaybackService.EXTRA_TARGET_INCOGNITO, false)
                if (targetIncog != isIncognito) return
                // In the main process the service already delivered this command through
                // commandListener; the broadcast copy exists for the :incognito process only.
                // Handling both doubled every command (+10s seeked 20s, Next skipped two items).
                if (!isIncognito && MediaPlaybackService.commandListener != null) return
                val cmd = intent.getStringExtra(MediaPlaybackService.EXTRA_CMD) ?: return
                val arg = intent.getIntExtra(MediaPlaybackService.EXTRA_ARG, 0)
                handleMediaControlCommand(cmd, arg)
                return
            }
            val tab = tabManager.activeTab() ?: return
            val wv = tab.webView ?: return
            when (action) {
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
        installServiceWorkerSniffer()
        YueNetBypass.sync(this, incognito = isIncognito)
        bgPlayEnabledCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_BG_PLAY, true)
        autoPipEnabledCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_PIP, true)
        pipPreferBgAudioCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_PIP_PREFER_BG_AUDIO, false)
        autoHideToolbarCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_HIDE_TOOLBAR, true)
        pullToRefreshCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_PULL_TO_REFRESH, true)
        openNewTabOnBlankCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_OPEN_NEW_TAB_ON_BLANK, true)
        edgeGesturesCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_EDGE_GESTURES, true)
        smoothFlingCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_SMOOTH_FLING, true)
        homepageUrlCache = YuePrefsClient.getString(this, YuePrefsClient.KEY_HOMEPAGE_URL, "").trim()
        blockAutoplayCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_BLOCK_AUTOPLAY, false)
        forceZoomCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_FORCE_ZOOM, false)
        keepScreenOnCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_KEEP_SCREEN_ON, false)
        volumeKeyScrollCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_VOLUME_KEY_SCROLL, false)
        textZoomCache = YuePrefsClient.getInt(this, YuePrefsClient.KEY_TEXT_ZOOM, 100).coerceIn(50, 200)
        videoGesturesCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_VIDEO_GESTURES, true)
        fsAutoRotateCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_FS_AUTO_ROTATE, true)
        dynamicTabColorCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_DYNAMIC_TAB_COLOR, true)
        activeLanguageCode = YueLocaleHelper.activeLanguageCode(this)
        basePalette = YueTheme.resolve(this, isIncognito)
        palette = basePalette
        if (!isIncognito) {
            YueUserscriptEngine.openTabCallback = { targetUrl, active ->
                if (!isFinishing && !isDestroyed) {
                    if (active) openNewTab(targetUrl)
                    else {
                        val bgTab = tabManager.createTab(targetUrl, makeActive = false).apply {
                            manualDesktopOverride = tabManager.activeTab()?.manualDesktopOverride
                        }
                        attachAndLoadTab(bgTab, targetUrl)
                        refreshUi()
                    }
                }
            }
        }
        currentPreset = effectiveLayoutPreset()
        YueTheme.applySystemBars(this, palette)

        bgMediaController = BackgroundMediaController(
            this,
            mediaSnifferRegistry,
            object : BackgroundMediaController.Callbacks {
                override fun activeTabId(): Int = tabManager.activeTab()?.id ?: -1

                override fun onMediaStateUpdated(tab: TabManager.BrowserTab, playing: Boolean, isVideo: Boolean, videoW: Int, videoH: Int) {
                    if (videoW > 0 && videoH > 0) {
                        pipVideoW = videoW
                        pipVideoH = videoH
                    }
                    runOnUiThread {
                        if (playing && bgPlayEnabledCache) {
                            ensureNotificationPermissionForMedia()
                        }
                        if (activeCustomView != null && tab.id == tabManager.activeTab()?.id) {
                            val m = bgMediaController.latestMedia
                            val same = m != null && m.tabId == tab.id
                            val metaTitle = if (same) m!!.title.ifBlank { tab.title } else tab.title
                            val artist = if (same) m!!.artist else ""
                            val hostLbl = if (same) m!!.siteHost else YueNative.nativeExtractHost(tab.url)
                            val pos = if (same) m!!.positionMs else -1L
                            val dur = if (same) m!!.durationMs else -1L
                            val buf = if (same) m!!.bufferedEndMs else 0L
                            val bfg = if (same) m!!.buffering else false
                            val muted = if (same) m!!.muted else false
                            val loop = if (same) m!!.loop else false
                            val rate = if (same) m!!.rate else -1f
                            fullscreenVideoContainer.updatePlaybackState(
                                metaTitle, artist, hostLbl, pos, dur, buf, playing, bfg, muted, loop, rate
                            )
                        }
                        updateBrowserPipParams(playing)
                        refreshToolbarOnly()
                    }
                }

                override fun onPlayerGuardTap(tab: TabManager.BrowserTab, on: Boolean, href: String, here: Boolean, pageHasPlayer: Boolean) {
                    val now = System.currentTimeMillis()
                    tab.playerTapMs = if (on) now else 0L
                    if (pageHasPlayer) tab.playerSeen = true
                    tab.linkTapUrl = href
                    tab.linkTapMs = if (href.isEmpty()) 0L else now
                    tab.linkTapHere = here
                }

                override fun onPlayerGuardBlocked(tab: TabManager.BrowserTab, url: String, isForm: Boolean) {
                    reportPageHijack(
                        tab, url, if (isForm) YueNavigationLog.Kind.FORM else YueNavigationLog.Kind.WINDOW,
                        YuePlayerGuard.Reason.PLAYER, newTab = true, canOpen = !isForm
                    )
                }

                override fun onFullscreenVideoSize(tab: TabManager.BrowserTab, videoW: Int, videoH: Int) {
                    runOnUiThread {
                        if (activeCustomView != null && tab.id == tabManager.activeTab()?.id) {
                            pipVideoW = videoW
                            pipVideoH = videoH
                            fullscreenVideoContainer.setVideoAspect(videoW, videoH)
                            fsOrientationFromVideo = true
                            applyFullscreenOrientation(videoW, videoH)
                        }
                    }
                }

                override fun onFullscreenVideoPreview(tab: TabManager.BrowserTab, dataUrl: String) {
                    val comma = dataUrl.indexOf(',')
                    if (comma < 0) return
                    val b64 = dataUrl.substring(comma + 1)
                    val bytes = try { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) } catch (_: Exception) { return }
                    val bmp = try { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } catch (_: Exception) { null } ?: return
                    runOnUiThread {
                        if (activeCustomView != null && tab.id == tabManager.activeTab()?.id) {
                            fullscreenVideoContainer.updateSeekPreview(bmp)
                        } else {
                            bmp.recycle()
                        }
                    }
                }

                override fun onYouTubeVideoMeta(tab: TabManager.BrowserTab, storyboardSpec: String, heatmap: FloatArray) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && tab.id == tabManager.activeTab()?.id) {
                            fullscreenVideoContainer.setYouTubeMeta(storyboardSpec, heatmap)
                        }
                    }
                }

                override fun onPlayerMeta(tab: TabManager.BrowserTab, meta: vn.tp.yue.media.YuePlayerMeta) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && tab.id == tabManager.activeTab()?.id) {
                            fullscreenVideoContainer.setPlayerMeta(meta)
                        }
                    }
                }

                override fun onVideoFrameCaptured(tab: TabManager.BrowserTab, dataUrl: String) {
                    saveCapturedFrameToPictures(dataUrl)
                }

                override fun onInlinePlayerTap(tab: TabManager.BrowserTab) {
                    runOnUiThread {
                        if (tab.id == tabManager.activeTab()?.id) {
                            showInlineVideoCapsuleTemporarily()
                        }
                    }
                }

                override fun onSniffedMediaAdded(tab: TabManager.BrowserTab) {
                    runOnUiThread { refreshToolbarOnly() }
                }

                override fun onElementBlockedSelector(host: String, selector: String) {
                    if (isIncognito) {
                        val activeWv = tabManager.activeTab()?.webView
                        if (activeWv != null) {
                            val cssLiteral = org.json.JSONObject.quote("$selector{display:none!important;}")
                            activeWv.evaluateJavascript(
                                "(function(){var s=document.createElement('style');s.textContent=$cssLiteral;(document.head||document.documentElement).appendChild(s);})();",
                                null
                            )
                        }
                        YueToast.show(this@YueBrowserActivity, getString(R.string.shields_element_blocked, host), YueToast.Kind.SUCCESS)
                        return
                    }
                    val rule = "$host##$selector"
                    activityScope.launch {
                        ShieldsManager.appendCustomRuleAndRebuild(this@YueBrowserActivity, rule)
                        YuePrefsClient.bumpShieldsGeneration(this@YueBrowserActivity)
                        YueToast.show(this@YueBrowserActivity, getString(R.string.shields_element_blocked, host), YueToast.Kind.SUCCESS)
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
                            tab.translateShowOriginal = false
                            if (tab.id == tabManager.activeTab()?.id && !tab.translateFailed) {
                                val langLabel = YueTranslator.labelFor(YueTranslator.defaultTargetLang(this@YueBrowserActivity))
                                translateStatusTv.text = getString(R.string.translate_translated, langLabel)
                                translateToggleBtn.text = getString(R.string.translate_show_original)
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
                                val failed = list.isNotEmpty() && translated.isEmpty()
                                val outArr = org.json.JSONArray()
                                for ((nodeIdx, trText) in translated) {
                                    outArr.put(org.json.JSONObject().put("i", nodeIdx).put("t", trText))
                                }
                                runOnUiThread {
                                    if (failed) {
                                        tab.translateFailed = true
                                        if (tab.id == tabManager.activeTab()?.id && tab.translateActive) {
                                            translateStatusTv.text = getString(R.string.translate_failed)
                                        }
                                    } else if (translated.isNotEmpty()) {
                                        tab.translateFailed = false
                                    }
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
                        !isYuePasswordCaptureEnabled()
                    ) return
                    val tabHost = YueNative.nativeExtractHost(tab.url)
                    if (!tabHost.equals(host, ignoreCase = true)) return
                    val existing = YuePrefsClient.loadCredentials(this@YueBrowserActivity, host)
                        .firstOrNull { it.username == username }
                    if (existing != null && YuePasswordVault.decryptEntry(existing) == password) return
                    val offerKey = "$host|$username|$password"
                    if (offerKey == lastOfferedSaveKey) return
                    lastOfferedSaveKey = offerKey
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        YueDialogs.showConfirm(
                            ctx = this@YueBrowserActivity,
                            title = getString(if (existing != null) R.string.passwords_update_prompt_title else R.string.passwords_save_prompt_title),
                            message = getString(R.string.passwords_save_prompt_body, username, host),
                            positiveText = getString(R.string.save),
                            negativeText = getString(R.string.cancel),
                            iconPath = YueIcons.KEY,
                            palette = palette,
                            onPositive = {
                                val saved = YuePasswordVault.saveLogin(this@YueBrowserActivity, tab.url, username, password)
                                if (saved) {
                                    YueToast.show(this@YueBrowserActivity, getString(R.string.passwords_saved_ok), YueToast.Kind.SUCCESS)
                                }
                            }
                        )
                    }
                }

                override fun onAutofillFocus(tab: TabManager.BrowserTab, host: String, hasPwd: Boolean) {
                    if (isIncognito || tab.sslBypassedHost.isNotEmpty() || !isYuePasswordCaptureEnabled()) return
                    runOnUiThread {
                        if (isFinishing || isDestroyed || tab.id != tabManager.activeTab()?.id) return@runOnUiThread
                        val wv = tab.webView ?: return@runOnUiThread
                        val url = tab.url
                        if (!url.startsWith("https://")) return@runOnUiThread
                        val tabHost = YueNative.nativeExtractHost(url)
                        if (!tabHost.equals(host, ignoreCase = true)) return@runOnUiThread
                        val focusKey = "${tab.id}:$host"
                        val now = System.currentTimeMillis()
                        if (focusKey == lastFocusAutofillKey && (now - lastFocusAutofillMs) < 4_500L) return@runOnUiThread
                        lastFocusAutofillKey = focusKey
                        lastFocusAutofillMs = now
                        maybeOfferAutofill(tab, wv, url, fromUserFocus = true)
                    }
                }
            },
            isIncognito = isIncognito
        )
        if (!isIncognito) {
            MediaPlaybackService.commandListener = { cmd, arg ->
                handleMediaControlCommand(cmd, arg)
            }
        }
        val pipFilter = IntentFilter().apply {
            addAction(PipController.ACTION_BROWSER_REW)
            addAction(PipController.ACTION_BROWSER_TOGGLE)
            addAction(PipController.ACTION_BROWSER_FWD)
            addAction(PipController.ACTION_BROWSER_BG_AUDIO)
            addAction(MediaPlaybackService.ACTION_REMOTE_MEDIA_CMD)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(browserPipReceiver, pipFilter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(browserPipReceiver, pipFilter)
        }

        if (!isIncognito && YuePrefsClient.getBool(this, YuePrefsClient.KEY_EXIT_CLEAR_DIRTY, false)) {
            YuePrefsClient.clearHistory(this)
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                android.webkit.WebStorage.getInstance().deleteAllData()
                android.webkit.WebView(this).apply {
                    clearCache(true)
                    destroy()
                }
            }
            YuePrefsClient.putBool(this, YuePrefsClient.KEY_EXIT_CLEAR_DIRTY, false)
        }
        buildChrome()
        restoreOrInitTabs(if (savedInstanceState == null) intent else null, savedInstanceState)
        refreshUi()
        if (!isIncognito) {
            if (savedInstanceState == null && intent?.action != Intent.ACTION_VIEW) {
                vn.tp.yue.ui.YueOnboardingDialog.showIfNeeded(this, palette) {
                    applyLiveAppearance()
                }
            }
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
            if (url.startsWith("yue://")) {
                navigateActiveTab(url)
                return@let
            }
            if (UserscriptAssetStore.isUserscriptUrlCandidate(url)) {
                promptInstallUserscriptInBrowser(url)
                return@let
            }
            val cur = tabManager.activeTab()
            if (cur != null && cur.isNtp) {
                navigateActiveTab(url)
            } else {
                val tab = tabManager.createTab(url, makeActive = true)
                attachAndLoadTab(tab, url)
                refreshUi()
            }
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
            override fun onHomeClicked() = navigateActiveTab(homeDestination())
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
                    blockedOnPage = getActiveTabBlockedCount(tab),
                    onHideElement = { onToggleElementBlocker() },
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
            override fun onAiClicked() { openAiAssistant() }
            override fun onReloadOrStopClicked() {
                val tab = tabManager.activeTab() ?: return
                val wv = tab.webView ?: return
                if (tab.isLoading) wv.stopLoading() else reloadActiveTabWithFreshUa()
            }
            override fun onTabSwitcherClicked() = openTabSwitcher()
            override fun onTabSwitcherLongClicked() = showQuickTabDialog()
            override fun onSelectTabIndex(index: Int) = switchToTabIndex(index)
            override fun onCloseTabIndex(index: Int) {
                tabManager.tabs.getOrNull(index)?.let { t ->
                    if (!t.isNtp) {
                        lastClosedTab = ClosedTabSnapshot(t.url, t.title, t.desktopMode, index)
                        undoBar.show(getString(R.string.tab_closed_undo), getString(R.string.action_undo)) {
                            val snap = lastClosedTab ?: return@show
                            lastClosedTab = null
                            val restored = tabManager.createTab(snap.url, snap.title, makeActive = true)
                            restored.manualDesktopOverride = snap.desktopMode
                            attachAndLoadTab(restored, snap.url)
                            refreshUi()
                            persistTabsAsync()
                        }
                    }
                }
                tabManager.closeTabAt(index) { onBeforeWebViewDestroy(it) }
                if (tabManager.tabs.isEmpty()) {
                    tabManager.createTab("yue://newtab", makeActive = true)
                }
                refreshUi()
                persistTabsAsync()
            }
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
        toolbarHost.onScrollHiddenChanged = { hidden ->
            scrollHideCooldownUntilMs = android.os.SystemClock.uptimeMillis() + 300L
            syncBrowserFrameMargins(animate = true)
            tabManager.activeTab()?.webView?.evaluateJavascript(
                vn.tp.yue.ui.YuePageBottomFit.liftJs(lift = !hidden, ms = 180L), null
            )
        }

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
            override fun onAiClicked() = openAiAssistant()
            override fun onShortcutClicked(url: String) = navigateActiveTab(url)
            override fun onShieldsClicked() = onOpenShields()
            override fun onDnsClicked() = onOpenSecureDns()
            override fun onCustomizeClicked() {
                YueSheets.showNtpCustomizeSheet(
                    this@YueBrowserActivity,
                    palette,
                    onChanged = { refreshUi() },
                    onOpenAppearanceSettings = { openSettingsPage(YueSettingsActivity.PAGE_KEY_NEW_TAB) }
                )
            }
        })
        errorOverlay = buildErrorOverlay()
        viewportContainer.addView(ntpView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        viewportContainer.addView(errorOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))

        swipeRefresh = YueSwipeRefreshLayout(this).apply {
            applyPalette(palette)
            addView(viewportContainer, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
            canStartRefresh = {
                val tab = tabManager.activeTab()
                val wv = tab?.webView
                activeCustomView == null && !isInPictureInPictureMode &&
                    pullToRefreshCache &&
                    tab != null && !tab.isNtp && !tab.isVideoProtected() &&
                    wv != null &&
                    wv.scrollY <= 0 &&
                    !wv.canScrollVertically(-1) &&
                    ptrBlockedByWebView[wv] != true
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

        fullscreenVideoContainer = YueVideoGestureOverlay(this, object : YueVideoGestureOverlay.Host {
            private fun ctl(cmd: String, arg: String) = bgMediaController.sendControl(tabManager.activeTab()?.webView, cmd, arg)
            override fun onSeekBySeconds(seconds: Int) = ctl("SEEK_BY", seconds.toString())
            override fun onSeekToSeconds(seconds: Long) = ctl("SEEK_TO", seconds.toString())
            override fun onRequestSeekPreview() = ctl("SEEK_PREVIEW", "null")
            override fun onTogglePlayPause() = ctl("TOGGLE", "null")
            override fun getPlaybackPositionMs(): Pair<Long, Long> {
                val m = bgMediaController.latestMedia
                return if (m != null && m.tabId == tabManager.activeTab()?.id) m.positionMs to m.durationMs else 0L to 0L
            }
            override fun queryLivePlaybackMs(onResult: (Long, Long) -> Unit) {
                val wv = tabManager.activeTab()?.webView ?: return
                wv.evaluateJavascript("window.__yueSeekSnapshot?window.__yueSeekSnapshot():''") { raw ->
                    val cleaned = raw?.trim()?.removeSurrounding("\"").orEmpty()
                    val parts = cleaned.split(',')
                    val p = parts.getOrNull(0)?.toLongOrNull() ?: -1L
                    val d = parts.getOrNull(1)?.toLongOrNull() ?: -1L
                    if (p >= 0L) onResult(p, d.coerceAtLeast(0L))
                }
            }
            override fun queryLiveSnapshot(
                onResult: (posMs: Long, durMs: Long, bufEndMs: Long, buffering: Boolean, muted: Boolean, loop: Boolean, rate: Float) -> Unit
            ) {
                val wv = tabManager.activeTab()?.webView ?: return
                wv.evaluateJavascript("window.__yueSeekSnapshot?window.__yueSeekSnapshot():''") { raw ->
                    val cleaned = raw?.trim()?.removeSurrounding("\"").orEmpty()
                    val parts = cleaned.split(',')
                    val p = parts.getOrNull(0)?.toLongOrNull() ?: -1L
                    val d = parts.getOrNull(1)?.toLongOrNull() ?: -1L
                    val b = parts.getOrNull(2)?.toLongOrNull() ?: 0L
                    val bfg = parts.getOrNull(3) == "1"
                    val muted = parts.getOrNull(4) == "1"
                    val loop = parts.getOrNull(5) == "1"
                    val rate = parts.getOrNull(6)?.toFloatOrNull() ?: -1f
                    if (p >= 0L) onResult(p, d.coerceAtLeast(0L), b.coerceAtLeast(0L), bfg, muted, loop, rate)
                }
            }
            override fun onToggleRotation() = toggleFullscreenRotation()
            override fun onPip() { enterVideoPipNow(fromAuto = false) }
            override fun hasDownloads(): Boolean = tabManager.activeTab()?.let { getActiveTabMediaCount(it) > 0 } == true
            override fun onDownload() = onOpenMediaSniffer()
            override fun showNhacQuanButton(): Boolean {
                val u = tabManager.activeTab()?.url
                return ExternalAppLauncher.isYoutubeUrl(u) && ExternalAppLauncher.isNhacQuanInstalled(this@YueBrowserActivity)
            }
            override fun onOpenNhacQuan() {
                val u = tabManager.activeTab()?.url ?: return
                if (!ExternalAppLauncher.openInNhacQuan(this@YueBrowserActivity, u)) {
                    YueToast.show(this@YueBrowserActivity, getString(R.string.open_in_nhac_quan_fail), YueToast.Kind.ERROR)
                }
            }
            override fun onSetRate(rate: Float) {
                ctl("SET_RATE", rate.toString())
                if (YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_YT_REMEMBER_SPEED, false)) {
                    YuePrefsClient.putString(this@YueBrowserActivity, YuePrefsClient.KEY_YT_SAVED_SPEED, rate.toString())
                }
            }
            override fun onHoldFastPlay(active: Boolean) = ctl("HOLD_RATE", active.toString())
            override fun onSetFitMode(mode: Int) = ctl("FIT_MODE", mode.toString())
            override fun onExitFullscreen() {
                val wv = tabManager.activeTab()?.webView
                wv?.evaluateJavascript(
                    "try{if(document.fullscreenElement)document.exitFullscreen();else if(document.webkitFullscreenElement&&document.webkitExitFullscreen)document.webkitExitFullscreen();}catch(_){}",
                    null
                )
                rootStack.postDelayed({
                    if (activeCustomView != null) {
                        runCatching { activeCustomCallback?.onCustomViewHidden() }
                    }
                }, 180L)
            }
            override fun onToggleCaptions() = ctl("TOGGLE_CC", "null")
            override fun onSelectCaptionTrack(index: Int) = ctl("SET_CC_TRACK", index.toString())
            override fun onSetCaptionStyle(sizeIdx: Int, bgEnabled: Boolean) {
                ctl("SET_CC_STYLE", "{\"size\":$sizeIdx,\"bg\":$bgEnabled}")
            }
            override fun onSetQuality(qualityId: String) = ctl("SET_QUALITY", org.json.JSONObject.quote(qualityId))
            override fun onSelectAudioTrack(trackId: String) = ctl("SET_AUDIO_TRACK", org.json.JSONObject.quote(trackId))
            override fun onRequestPlayerMeta() = ctl("GET_PLAYER_META", "null")
            override fun onSetLoop(loop: Boolean) = ctl("SET_LOOP", loop.toString())
            override fun onSetMuted(muted: Boolean) = ctl("SET_MUTE", muted.toString())
            override fun onPrevVideo() = ctl("PREV", "null")
            override fun onNextVideo() = ctl("NEXT", "null")
            override fun onCaptureSnapshot() = ctl("CAPTURE_FRAME", "null")
            override fun onShareTimestamp(posSec: Long) {
                val tab = tabManager.activeTab() ?: return
                val u = tab.url
                if (u.startsWith("http")) {
                    val clean = u.substringBefore('#').replace(Regex("([?&])t=\\d+s?(&|$)")) { m ->
                        if (m.groupValues[2].isEmpty()) "" else m.groupValues[1]
                    }.trimEnd('?', '&')
                    val sep = if (clean.contains('?')) '&' else '?'
                    shareUrl("$clean${sep}t=${posSec}s", tab.title)
                }
            }
            override fun onSetAutoRotate(enabled: Boolean) {
                fsAutoRotateCache = enabled
                YuePrefsClient.putBool(this@YueBrowserActivity, YuePrefsClient.KEY_FS_AUTO_ROTATE, enabled)
            }
            override fun isAutoRotateEnabled(): Boolean = fsAutoRotateCache
            override fun onSetGesturesEnabled(enabled: Boolean) {
                videoGesturesCache = enabled
                YuePrefsClient.putBool(this@YueBrowserActivity, YuePrefsClient.KEY_VIDEO_GESTURES, enabled)
            }
            override fun onSetNativeUi(useNative: Boolean) = ctl("FS_UI_HIDE", (!useNative).toString())
            override fun onSetCueSafe(safe: Boolean) = ctl("SET_FIT", safe.toString())
            override fun onBackgroundAudio() {
                tabManager.activeTab()?.let { switchPipToBackgroundAudio(it) }
            }
            override fun onOpenEq() = openEqDrawerFromVideo()
            override fun onSleepTimerExpired() {
                bgMediaController.sendControl(tabManager.activeTab()?.webView, "PAUSE", "stop")
                MediaPlaybackService.stopCleanly(this@YueBrowserActivity)
            }
        }).apply {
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

        inlineVideoCapsule = buildInlineVideoCapsule()
        browserFrame.addView(inlineVideoCapsule, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = YueTheme.dp(this@YueBrowserActivity, 232f)
        })

        aiFloatingFab = buildAiFloatingFab()
        val fabSize = YueTheme.dp(this, 44f)
        browserFrame.addView(aiFloatingFab, FrameLayout.LayoutParams(fabSize, fabSize, Gravity.TOP or Gravity.START))
        browserFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (!aiFabDragging) positionAiFloatingFab()
        }

        eqDrawer = vn.tp.yue.media.YueFullscreenEqDrawer(this, object : vn.tp.yue.media.YueFullscreenEqDrawer.Callbacks {
            override fun onApplyPatch(patch: org.json.JSONObject) {
                tabManager.activeTab()?.webView?.evaluateJavascript(
                    "if(window.__yueEqNative){window.__yueEqNative.apply($patch);}",
                    null
                )
            }
            override fun onOpenStore() {
                if (activeCustomView != null) {
                    try { activeCustomCallback?.onCustomViewHidden() } catch (_: RuntimeException) {}
                }
                prepareForInternalActivity()
                startActivity(Intent(this@YueBrowserActivity, YueExtensionsStoreActivity::class.java))
            }
            override fun onOpenManager() {
                val tab = tabManager.activeTab()
                if (activeCustomView != null) {
                    try { activeCustomCallback?.onCustomViewHidden() } catch (_: RuntimeException) {}
                }
                prepareForInternalActivity()
                startActivity(Intent(this@YueBrowserActivity, YueUserscriptsActivity::class.java).apply {
                    putExtra(YueUserscriptsActivity.EXTRA_ACTIVE_URL, tab?.url ?: "")
                    putExtra(YueUserscriptsActivity.EXTRA_ACTIVE_TAB_ID, tab?.id ?: -1)
                })
            }
            override fun onDismissed() {}
        })
        WindowInsetsControllerCompat.applySystemInsets(eqDrawer, applyTop = true, applyBottom = true)

        rootStack.addView(mainColumn, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        rootStack.addView(fullscreenVideoContainer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        rootStack.addView(eqDrawer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        rootStack.addView(tabSwitcher, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        rootStack.addView(omniboxOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        setContentView(rootStack)
        undoBar = vn.tp.yue.ui.YueUndoBar(this, rootStack) {
            val botH = toolbarHost.bottomSlot.height.takeIf { toolbarHost.bottomSlot.visibility == View.VISIBLE } ?: 0
            botH + YueTheme.dp(this, 14f)
        }
        barsHandle = vn.tp.yue.ui.YueBarsHandle(this) {
            barsHandle.visibility = View.GONE
            toolbarHost.resetScrollVisibility()
            toolbarHost.bottomSlot.visibility = View.VISIBLE
            toolbarHost.topSlot.visibility = View.VISIBLE
        }.apply {
            visibility = View.GONE
            style(palette, left = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_BARS_HANDLE_LEFT, false))
        }
        rootStack.addView(barsHandle, barsHandle.makeLayoutParams())
        liveTabStrip = vn.tp.yue.ui.YueLiveTabStripOverlay(
            this,
            onSwitch = { idx ->
                if (idx in tabManager.tabs.indices && idx != tabManager.activeIndex) {
                    switchToTabIndex(idx)
                }
            },
            onClose = { idx ->
                val target = tabManager.tabs.getOrNull(idx) ?: return@YueLiveTabStripOverlay
                if (!isIncognito && !target.isNtp && target.url.startsWith("http")) {
                    lastClosedTab = ClosedTabSnapshot(target.url, target.title, target.desktopMode, idx)
                    if (::undoBar.isInitialized) {
                        undoBar.show(getString(R.string.tab_closed_undo), getString(R.string.action_undo)) {
                            val snap = lastClosedTab ?: return@show
                            lastClosedTab = null
                            val restored = tabManager.createTab(snap.url, snap.title, makeActive = true)
                            restored.manualDesktopOverride = snap.desktopMode
                            attachAndLoadTab(restored, snap.url)
                            refreshUi()
                            persistTabsAsync()
                        }
                    }
                }
                tabManager.closeTabAt(idx) { onBeforeWebViewDestroy(it) }
                if (tabManager.tabs.isEmpty()) tabManager.createTab("yue://newtab", makeActive = true)
                refreshUi()
                persistTabsAsync()
            }
        )
        rootStack.addView(liveTabStrip, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        if (!isIncognito) {
            vn.tp.yue.core.YueCrashLog.takePendingReport(this)?.let { report ->
                rootStack.postDelayed({
                    if (!isFinishing && !isDestroyed) {
                        YueDialogs.showConfirm(
                            ctx = this,
                            title = getString(R.string.crash_report_title),
                            message = getString(R.string.crash_report_body),
                            positiveText = getString(R.string.crash_report_share),
                            negativeText = getString(R.string.close),
                            iconPath = YueIcons.WARN,
                            palette = palette,
                            onPositive = {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "Yue Browser Crash Log")
                                    putExtra(Intent.EXTRA_TEXT, report)
                                }
                                runCatching { startActivity(Intent.createChooser(send, getString(R.string.crash_report_share))) }
                            }
                        )
                    }
                }, 900L)
            }
        }
        setupPredictiveBack()
        toolbarSwipeController = vn.tp.yue.ui.YueToolbarSwipeController(this, object : vn.tp.yue.ui.YueToolbarSwipeController.Host {
            override fun swipeAllowed(): Boolean =
                activeCustomView == null && !isInPictureInPictureMode &&
                    omniboxOverlay.visibility != View.VISIBLE && tabSwitcher.visibility != View.VISIBLE
            override fun isIgnoredArea(rawX: Float, rawY: Float): Boolean =
                toolbarHost.isInsideTabStrip(rawX, rawY)
            override fun topBar(): View? = toolbarHost.topSlot
            override fun bottomBar(): View? = toolbarHost.bottomSlot
            override fun viewport(): View? = viewportContainer
            override fun activeIndex(): Int = tabManager.activeIndex
            override fun tabCount(): Int = tabManager.tabs.size
            override fun cancelChildren(ev: MotionEvent) {
                val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                super@YueBrowserActivity.dispatchTouchEvent(cancel)
                cancel.recycle()
            }
            override fun onSwitchTabDelta(delta: Int) {
                val next = (tabManager.activeIndex + delta).coerceIn(0, tabManager.tabs.lastIndex.coerceAtLeast(0))
                if (next != tabManager.activeIndex) switchToTabIndex(next, transitionDir = delta)
                else vn.tp.yue.ui.YueMotion.tabTransition(viewportContainer, delta)
            }
            override fun onOpenTabStrip(fromTopBar: Boolean, rawX: Float, rawY: Float) {
                if (!::liveTabStrip.isInitialized) { openTabSwitcher(); return }
                val chips = tabManager.tabs.mapIndexed { idx, t ->
                    vn.tp.yue.ui.YueLiveTabStripOverlay.TabChip(t.title, t.url, idx == tabManager.activeIndex)
                }
                liveTabStrip.show(chips, tabManager.activeIndex, fromTopBar, rawX, rawY, palette)
            }
            override fun onStripScrub(rawX: Float, rawY: Float) {
                if (::liveTabStrip.isInitialized) liveTabStrip.scrub(rawX, rawY)
            }
            override fun onStripEnd(cancelled: Boolean) {
                if (::liveTabStrip.isInitialized) liveTabStrip.end(cancelled)
            }
        })
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (toolbarSwipeController?.onTouch(ev) == true) return true
        return super.dispatchTouchEvent(ev)
    }

    /** Overlay currently on top that back would close (it also previews the back swipe). */
    private fun backOverlayView(): View? = when {
        omniboxOverlay.visibility == View.VISIBLE -> omniboxOverlay
        tabSwitcher.visibility == View.VISIBLE -> tabSwitcher
        else -> null
    }

    private fun isPageLevelBack(): Boolean {
        if (backOverlayView() != null || activeCustomView != null) return false
        if (findBar.visibility == View.VISIBLE || translateBar.visibility == View.VISIBLE) return false
        val tab = tabManager.activeTab() ?: return false
        return !tab.isNtp
    }

    private fun hasInAppBack(): Boolean {
        if (!::tabManager.isInitialized || !::omniboxOverlay.isInitialized) return false
        return backOverlayView() != null || activeCustomView != null ||
            findBar.visibility == View.VISIBLE || translateBar.visibility == View.VISIBLE ||
            tabManager.activeTab()?.isNtp == false
    }

    private fun setupPredictiveBack() {
        pageSwipe = vn.tp.yue.ui.YueMotion.PageSwipe(swipeRefresh)
        backReg?.release()
        backReg = vn.tp.yue.ui.YueBack.register(this, object : vn.tp.yue.ui.YueBack.Handler {
            override fun canHandle() = hasInAppBack()
            override fun onStart(fromLeftEdge: Boolean) {
                backMode = when {
                    isPageLevelBack() -> { pageSwipe.start(fromLeftEdge); 1 }
                    backOverlayView() != null -> 2
                    else -> 0
                }
            }
            override fun onProgress(progress: Float) {
                when (backMode) {
                    1 -> pageSwipe.progress(progress)
                    2 -> backOverlayView()?.let { v ->
                        val s = 1f - 0.06f * progress
                        v.scaleX = s
                        v.scaleY = s
                        v.alpha = 1f - 0.25f * progress
                    }
                }
            }
            override fun onCancel() {
                when (backMode) {
                    1 -> pageSwipe.cancel()
                    2 -> backOverlayView()?.animate()?.scaleX(1f)?.scaleY(1f)?.alpha(1f)
                        ?.setDuration(220L)?.setInterpolator(vn.tp.yue.ui.YueMotion.STANDARD)?.start()
                }
                backMode = 0
            }
            override fun onBack() {
                val page = backMode == 1 || (backMode == 0 && isPageLevelBack())
                backMode = 0
                if (page) pageSwipe.commit { performInAppBack() } else performInAppBack()
            }
        })
        // Overlays, bars and navigation all change layout: re-check whether back stays in-app.
        rootStack.viewTreeObserver.addOnGlobalLayoutListener { backReg?.refresh() }
    }

    /** What back does inside the browser; false = nothing left (leave the app). */
    private fun performInAppBack(): Boolean {
        when {
            eqDrawer.visibility == View.VISIBLE -> eqDrawer.dismiss()
            fullscreenVideoContainer.dismissOptions() -> {}
            omniboxOverlay.visibility == View.VISIBLE -> omniboxOverlay.hide()
            tabSwitcher.visibility == View.VISIBLE -> tabSwitcher.hide()
            findBar.visibility == View.VISIBLE -> {
                closeFindBar()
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
                    return false
                }
            }
        }
        backReg?.refresh()
        return true
    }

    private fun buildErrorOverlay(): FrameLayout {
        val wrap = FrameLayout(this).apply {
            setBackgroundColor(palette.bg)
            visibility = View.GONE
            setPadding(YueTheme.dp(this@YueBrowserActivity, 22f), YueTheme.dp(this@YueBrowserActivity, 24f),
                YueTheme.dp(this@YueBrowserActivity, 22f), YueTheme.dp(this@YueBrowserActivity, 24f))
        }
        errorCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = YueTheme.rounded(palette.surface, 20f, this@YueBrowserActivity, palette.divider, 0.8f)
            setPadding(YueTheme.dp(this@YueBrowserActivity, 22f), YueTheme.dp(this@YueBrowserActivity, 26f),
                YueTheme.dp(this@YueBrowserActivity, 22f), YueTheme.dp(this@YueBrowserActivity, 22f))
        }
        errorIconHolder = FrameLayout(this).apply {
            background = YueTheme.rounded(palette.accentSoft, 22f, this@YueBrowserActivity)
            addView(YueIcons.iconView(this@YueBrowserActivity, YueIcons.WARN, palette.accent, 28f),
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        errorCard.addView(errorIconHolder, LinearLayout.LayoutParams(YueTheme.dp(this, 58f), YueTheme.dp(this, 58f)).apply {
            bottomMargin = YueTheme.dp(this@YueBrowserActivity, 16f)
        })
        errorTitleTv = YueTheme.text(this, getString(R.string.error_page_title), 17f, palette.textPrimary, medium = true).apply {
            gravity = Gravity.CENTER
        }
        errorCard.addView(errorTitleTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(this@YueBrowserActivity, 6f)
        })
        errorHostTv = YueTheme.text(this, "", 13f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        errorCard.addView(errorHostTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(this@YueBrowserActivity, 6f)
        })
        errorDescTv = YueTheme.text(this, "", 12.5f, palette.textSecondary).apply {
            gravity = Gravity.CENTER
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        errorCard.addView(errorDescTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(this@YueBrowserActivity, 12f)
        })
        errorBypassHintTv = YueTheme.text(this, getString(R.string.bypass_error_reenable_hint), 12f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            background = YueTheme.ripple(this@YueBrowserActivity, palette.accentSoft, 10f, palette.isDark)
            setPadding(YueTheme.dp(this@YueBrowserActivity, 12f), YueTheme.dp(this@YueBrowserActivity, 8f), YueTheme.dp(this@YueBrowserActivity, 12f), YueTheme.dp(this@YueBrowserActivity, 8f))
            setOnClickListener {
                YueNetBypass.setState(this@YueBrowserActivity, YueNetBypass.STATE_ON)
                val active = tabManager.activeTab() ?: return@setOnClickListener
                active.loadErrorDesc = null
                refreshUi()
                active.webView?.loadUrl(active.url)
            }
        }
        errorCard.addView(errorBypassHintTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(this@YueBrowserActivity, 14f)
        })
        errorRetryBtn = YueTheme.text(this, getString(R.string.error_page_retry), 14.5f, YueTheme.onAccent(palette), medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueBrowserActivity, palette.accent, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(this@YueBrowserActivity, 13f), 0, YueTheme.dp(this@YueBrowserActivity, 13f))
            setOnClickListener {
                val active = tabManager.activeTab() ?: return@setOnClickListener
                active.loadErrorDesc = null
                active.webView?.reload()
                refreshUi()
            }
        }
        errorCard.addView(errorRetryBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(this@YueBrowserActivity, 8f)
        })
        errorHomeBtn = YueTheme.text(this, getString(R.string.error_page_home), 14f, palette.textPrimary, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueBrowserActivity, palette.pillBg, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(this@YueBrowserActivity, 12f), 0, YueTheme.dp(this@YueBrowserActivity, 12f))
            setOnClickListener {
                tabManager.activeTab()?.loadErrorDesc = null
                navigateActiveTab("yue://newtab")
            }
        }
        errorCard.addView(errorHomeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        wrap.addView(errorCard, FrameLayout.LayoutParams(YueTheme.responsiveWidthPx(this, 480f), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        return wrap
    }

    private fun refreshErrorOverlayPalette() {
        if (!::errorOverlay.isInitialized) return
        errorOverlay.setBackgroundColor(palette.bg)
        errorCard.background = YueTheme.rounded(palette.surface, 20f, this, palette.divider, 0.8f)
        errorIconHolder.background = YueTheme.rounded(palette.accentSoft, 22f, this)
        (errorIconHolder.getChildAt(0) as? ImageView)?.setImageDrawable(YueIcons.stroke(this, YueIcons.WARN, palette.accent, 28f))
        errorTitleTv.setTextColor(palette.textPrimary)
        errorHostTv.setTextColor(palette.accent)
        errorDescTv.setTextColor(palette.textSecondary)
        errorBypassHintTv.setTextColor(palette.accent)
        errorBypassHintTv.background = YueTheme.ripple(this, palette.accentSoft, 10f, palette.isDark)
        errorRetryBtn.setTextColor(YueTheme.onAccent(palette))
        errorRetryBtn.background = YueTheme.ripple(this, palette.accent, 14f, palette.isDark)
        errorHomeBtn.setTextColor(palette.textPrimary)
        errorHomeBtn.background = YueTheme.ripple(this, palette.pillBg, 14f, palette.isDark)
    }

    private fun buildFindBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(palette.surface, 0f, this@YueBrowserActivity, palette.divider, 0.8f)
            visibility = View.GONE
            setPadding(YueTheme.dp(this@YueBrowserActivity, 12f), YueTheme.dp(this@YueBrowserActivity, 5f),
                YueTheme.dp(this@YueBrowserActivity, 8f), YueTheme.dp(this@YueBrowserActivity, 5f))
        }
        findInput = EditText(this).apply {
            hint = getString(R.string.find_hint)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            typeface = YueTheme.typefaceRegular()
            isSingleLine = true
            textSize = 14f
            background = null
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (suppressFindWatcher) return
                    val q = s?.toString() ?: ""
                    val active = tabManager.activeTab()
                    active?.findQuery = q
                    active?.webView?.findAllAsync(q)
                }
            })
        }
        findCountTv = YueTheme.text(this, "", 12f, palette.textSecondary).apply {
            setPadding(YueTheme.dp(this@YueBrowserActivity, 6f), 0, YueTheme.dp(this@YueBrowserActivity, 4f), 0)
        }
        findPrevBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.CHEVRON_UP, palette.textPrimary, 18f))
            background = YueTheme.ripple(this@YueBrowserActivity, Color.TRANSPARENT, 19f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 38f), YueTheme.dp(this@YueBrowserActivity, 38f))
            setOnClickListener { tabManager.activeTab()?.webView?.findNext(false) }
        }
        findNextBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.CHEVRON_DOWN, palette.textPrimary, 18f))
            background = YueTheme.ripple(this@YueBrowserActivity, Color.TRANSPARENT, 19f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 38f), YueTheme.dp(this@YueBrowserActivity, 38f))
            setOnClickListener { tabManager.activeTab()?.webView?.findNext(true) }
        }
        findCloseBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.CLOSE, palette.textPrimary, 18f))
            background = YueTheme.ripple(this@YueBrowserActivity, Color.TRANSPARENT, 19f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 38f), YueTheme.dp(this@YueBrowserActivity, 38f))
            setOnClickListener {
                closeFindBar()
            }
        }
        bar.addView(findInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(findCountTv)
        bar.addView(findPrevBtn)
        bar.addView(findNextBtn)
        bar.addView(findCloseBtn)
        return bar
    }

    private fun buildTranslateBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(palette.surface, 0f, this@YueBrowserActivity, palette.divider, 0.8f)
            visibility = View.GONE
            setPadding(YueTheme.dp(this@YueBrowserActivity, 12f), YueTheme.dp(this@YueBrowserActivity, 6f),
                YueTheme.dp(this@YueBrowserActivity, 8f), YueTheme.dp(this@YueBrowserActivity, 6f))
        }
        translateIcBtn = ImageView(this).apply {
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
                val tab = tabManager.activeTab() ?: return@setOnClickListener
                val wv = tab.webView ?: return@setOnClickListener
                if (!tab.translateShowOriginal) {
                    tab.translateShowOriginal = true
                    wv.evaluateJavascript("if(window.__yueTranslateApi)window.__yueTranslateApi.restoreOriginal();", null)
                    text = getString(R.string.translate_apply)
                    translateStatusTv.text = getString(R.string.translate_page)
                } else {
                    startPageTranslation()
                }
            }
        }
        translateOptsBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.translate_options)
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.SLIDERS, palette.textSecondary, 16.5f))
            background = YueTheme.ripple(this@YueBrowserActivity, Color.TRANSPARENT, 18f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 34f), YueTheme.dp(this@YueBrowserActivity, 34f)).apply {
                marginStart = YueTheme.dp(this@YueBrowserActivity, 4f)
            }
            setOnClickListener { showTranslateCustomizeSheet() }
        }
        translateCloseBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, YueIcons.CLOSE, palette.textSecondary, 17f))
            background = YueTheme.ripple(this@YueBrowserActivity, Color.TRANSPARENT, 18f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 34f), YueTheme.dp(this@YueBrowserActivity, 34f)).apply {
                marginStart = YueTheme.dp(this@YueBrowserActivity, 2f)
            }
            setOnClickListener { closeTranslateBar(restore = false) }
        }
        bar.addView(translateIcBtn)
        bar.addView(translateStatusTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(translateLangBtn)
        bar.addView(translateToggleBtn)
        bar.addView(translateOptsBtn)
        bar.addView(translateCloseBtn)
        return bar
    }

    private fun startPageTranslation() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (tab.isNtp || wv == null) {
            YueToast.show(this, getString(R.string.translate_unavailable))
            return
        }
        val targetLang = YueTranslator.defaultTargetLang(this)
        val sourceLang = YueTranslator.defaultSourceLang(this)
        translateLangBtn.text = YueTranslator.labelFor(targetLang)
        translateStatusTv.text = getString(R.string.translate_translating)
        translateToggleBtn.text = getString(R.string.translate_show_original)
        tab.translateActive = true
        tab.translateShowOriginal = false
        tab.translateFailed = false
        if (translateBar.visibility != View.VISIBLE) {
            toolbarHost.resetScrollVisibility()
            translateBar.visibility = View.VISIBLE
            vn.tp.yue.ui.YueMotion.barIn(translateBar, fromTop = true)
            syncBrowserFrameMargins()
        }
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
        }
        lateinit var autoSw: android.widget.Switch
        val autoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(this@YueBrowserActivity, Color.TRANSPARENT, 14f, palette.isDark)
            setPadding(YueTheme.dp(this@YueBrowserActivity, 4f), YueTheme.dp(this@YueBrowserActivity, 6f),
                YueTheme.dp(this@YueBrowserActivity, 4f), YueTheme.dp(this@YueBrowserActivity, 10f))
        }
        autoRow.addView(YueTheme.text(this, getString(R.string.translate_auto_title), 14.5f, palette.textPrimary),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        autoSw = android.widget.Switch(this).apply {
            isChecked = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_AUTO_TRANSLATE, false)
            YueTheme.tintSwitch(this, palette)
            setOnCheckedChangeListener { _, checked ->
                YuePrefsClient.putBool(this@YueBrowserActivity, YuePrefsClient.KEY_AUTO_TRANSLATE, checked)
            }
        }
        autoRow.addView(autoSw)
        autoRow.setOnClickListener { autoSw.toggle() }
        col.addView(autoRow)

        var dlg: android.app.Dialog? = null

        fun optionRow(label: String, valLabel: String, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(this@YueBrowserActivity, palette.pillBg, 14f, palette.isDark)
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

        if (!isIncognito && host.isNotEmpty()) {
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

    private fun closeTranslateBar(restore: Boolean, tab: TabManager.BrowserTab? = tabManager.activeTab()) {
        tab?.translateActive = false
        tab?.translateShowOriginal = false
        if (tab == null || tab.id == tabManager.activeTab()?.id) {
            translateBar.visibility = View.GONE
            syncBrowserFrameMargins()
        }
        if (restore) {
            tab?.webView?.evaluateJavascript(
                "if(window.__yueTranslateApi)window.__yueTranslateApi.restoreOriginal();",
                null
            )
        }
    }

    private fun closeFindBar(tab: TabManager.BrowserTab? = tabManager.activeTab()) {
        tab?.findActive = false
        tab?.findQuery = ""
        if (tab == null || tab.id == tabManager.activeTab()?.id) {
            findBar.visibility = View.GONE
            findCountTv.text = ""
            syncBrowserFrameMargins()
        }
        tab?.webView?.clearMatches()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (isIncognito) {
            outState.putStringArrayList("incog_urls", ArrayList(tabManager.tabs.map { it.url }))
            outState.putStringArrayList("incog_titles", ArrayList(tabManager.tabs.map { it.title }))
            outState.putInt("incog_active_idx", tabManager.activeIndex)
        }
    }

    private fun restoreOrInitTabs(launchIntent: Intent?, savedInstanceState: Bundle?) {
        val incomingUrl = launchIntent?.let { handleIncomingIntent(it) }
        if (!isIncognito) {
            if (YuePrefsClient.getBool(this, YuePrefsClient.KEY_RESTORE_TABS_ON_START, true)) {
                val saved = YuePrefsClient.loadTabs(this)
                for (i in saved.urls.indices) {
                    tabManager.createTab(saved.urls[i], saved.titles.getOrElse(i) { "" }, makeActive = false)
                }
                if (tabManager.tabs.isNotEmpty()) {
                    tabManager.selectTab(saved.activeIndex.coerceIn(0, tabManager.tabs.lastIndex))
                }
            }
        } else if (savedInstanceState != null) {
            val urls = savedInstanceState.getStringArrayList("incog_urls").orEmpty()
            val titles = savedInstanceState.getStringArrayList("incog_titles").orEmpty()
            val activeIdx = savedInstanceState.getInt("incog_active_idx", 0)
            for (i in urls.indices) {
                tabManager.createTab(urls[i], titles.getOrElse(i) { "" }, makeActive = false)
            }
            if (tabManager.tabs.isNotEmpty()) {
                tabManager.selectTab(activeIdx.coerceIn(0, tabManager.tabs.lastIndex))
            }
        }
        if (incomingUrl != null) {
            if (incomingUrl.startsWith("yue://")) {
                if (tabManager.tabs.isEmpty()) tabManager.createTab("yue://newtab", makeActive = true)
                window.decorView.post {
                    if (!isFinishing && !isDestroyed) navigateActiveTab(incomingUrl)
                }
            } else if (UserscriptAssetStore.isUserscriptUrlCandidate(incomingUrl)) {
                if (tabManager.tabs.isEmpty()) tabManager.createTab("yue://newtab", makeActive = true)
                window.decorView.post {
                    if (!isFinishing && !isDestroyed) promptInstallUserscriptInBrowser(incomingUrl)
                }
            } else {
                val active = tabManager.activeTab()
                if (active != null && active.isNtp) {
                    attachAndLoadTab(active, incomingUrl)
                } else {
                    val t = tabManager.createTab(incomingUrl, makeActive = true)
                    attachAndLoadTab(t, incomingUrl)
                }
            }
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
            Intent.ACTION_VIEW -> {
                val raw = intent.dataString ?: return null
                when {
                    raw.startsWith("http://") || raw.startsWith("https://") -> raw
                    raw.startsWith("yue://ai") || raw.startsWith("yue://lunar") ||
                        raw.startsWith("yue://open") || raw.startsWith("yue://dl") -> raw
                    else -> null
                }
            }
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
        if (UserscriptAssetStore.isUserscriptUrlCandidate(url)) {
            promptInstallUserscriptInBrowser(url)
            return
        }
        tabManager.activeTab()?.let {
            tabManager.captureThumbnail(it)
            if (!isIncognito && !it.isNtp) {
                vn.tp.yue.data.YueTabThumbStore.saveThumb(this, vn.tp.yue.data.YueTabThumbStore.keyFor(it.url, it.id), it.thumbnail, false)
            }
        }
        val tab = tabManager.createTab(url, makeActive = true)
        toolbarHost.resetScrollVisibility()
        if (!tab.isNtp) {
            attachAndLoadTab(tab, url)
        }
        refreshUi()
        persistTabsAsync()
        backReg?.refresh()
    }

    protected fun switchToTabIndex(index: Int, transitionDir: Int = 0) {
        tabManager.activeTab()?.let {
            tabManager.captureThumbnail(it)
            saveReadingPosition(it)
            if (!isIncognito && !it.isNtp) {
                vn.tp.yue.data.YueTabThumbStore.saveThumb(this, vn.tp.yue.data.YueTabThumbStore.keyFor(it.url, it.id), it.thumbnail, false)
            }
        }
        val target = tabManager.selectTab(index) ?: return
        toolbarHost.resetScrollVisibility()
        if (!target.isNtp && (target.webView == null || target.needsRendererReload)) {
            target.needsRendererReload = false
            attachAndLoadTab(target, target.url)
        }
        refreshUi()
        if (transitionDir != 0 && ::viewportContainer.isInitialized) {
            vn.tp.yue.ui.YueMotion.tabTransition(viewportContainer, transitionDir)
        }
        persistTabsAsync()
        backReg?.refresh()
    }

    protected fun navigateActiveTab(url: String) {
        val tab = tabManager.activeTab() ?: tabManager.createTab("yue://newtab", makeActive = true)
        val lower = url.lowercase()
        when (lower) {
            "yue://newtab" -> {
                tab.webView?.let { wv ->
                    wv.stopLoading()
                    bgMediaController.sendControl(wv, "PAUSE", "0")
                    onBeforeWebViewDestroy(tab)
                    viewportContainer.removeView(wv)
                    wv.destroy()
                }
                tab.webView = null
                tab.isMediaPlaying = false
                tab.isVideoPlaying = false
                tab.lastMediaPlayingMs = 0L
                tab.lastVideoPlayingMs = 0L
                tab.url = "yue://newtab"
                tab.title = ""
                tab.isLoading = false
                tab.sslBypassedHost = ""
                tab.themeColor = null
                tab.savedStateBundle = null
                tab.translateActive = false
                tab.translateShowOriginal = false
                tab.findActive = false
                tab.findQuery = ""
                tab.loadErrorDesc = null
                refreshUi()
                persistTabsAsync()
                return
            }
            "yue://shields" -> { onOpenShields(); return }
            "yue://dns" -> { onOpenSecureDns(); return }
            "yue://downloads" -> { onOpenDownloads(); return }
            "yue://settings" -> { openSettings(); return }
            "yue://ai" -> {
                val uri = Uri.parse(url)
                val q = uri.getQueryParameter("q").orEmpty()
                val voice = uri.getQueryParameter("voice") == "1"
                startActivity(vn.tp.yue.ui.YueAiChatActivity.createBrowserIntent(this, initialQuery = q, autoVoice = voice, overlayMode = true))
                return
            }
            "yue://lunar" -> {
                startActivity(vn.tp.yue.ui.YueAiChatActivity.createBrowserIntent(this, initialQuery = "hôm nay âm lịch ngày mấy", overlayMode = true))
                return
            }
            "yue://open" -> {
                val target = Uri.parse(url).getQueryParameter("url").orEmpty().trim()
                if (target.startsWith("https://") || target.startsWith("http://")) {
                    openNewTab(target)
                }
                return
            }
            "yue://dl" -> {
                val target = Uri.parse(url).getQueryParameter("url").orEmpty().trim()
                if (target.startsWith("https://") || target.startsWith("http://")) {
                    val tab = tabManager.activeTab() ?: tabManager.createTab("yue://newtab", makeActive = true)
                    val rawName = DownloadCoordinator.resolveSmartFileName(target, "", "", "")
                    promptOrStartDownload(tab, tab.webView, target, rawName, "", -1L, "")
                }
                return
            }
        }
        if (UserscriptAssetStore.isUserscriptUrlCandidate(url)) {
            promptInstallUserscriptInBrowser(url)
            return
        }
        tab.savedStateBundle = null
        tab.translateActive = false
        tab.translateShowOriginal = false
        tab.findActive = false
        tab.findQuery = ""
        tab.loadErrorDesc = null
        attachAndLoadTab(tab, url)
        refreshUi()
        refreshAiFloatingFabVisibility()
    }

    private fun attachAndLoadTab(tab: TabManager.BrowserTab, url: String) {
        val bundle = tab.savedStateBundle
        tab.savedStateBundle = null
        tab.playerTapMs = 0L
        val cleaned = if (YuePrefsClient.getBool(this, YuePrefsClient.KEY_SHIELDS_CLEAN_URLS, true)) {
            YueNative.nativeStripTrackingParams(url)
        } else url
        tab.url = cleaned
        tab.sslBypassedHost = ""
        val wv = ensureWebView(tab)
        applySitePoliciesToWebView(tab, wv, cleaned)
        val restored = if (bundle != null) wv.restoreState(bundle) else null
        if (restored == null || restored.size == 0) {
            if (YuePrefsClient.getBool(this, YuePrefsClient.KEY_DO_NOT_TRACK, true)) {
                wv.loadUrl(cleaned, mapOf("DNT" to "1"))
            } else {
                wv.loadUrl(cleaned)
            }
        }
        tabManager.hibernateExcessBackgroundTabs { onBeforeWebViewDestroy(it) }
    }

    private val ptrBlockedByWebView: MutableMap<WebView, Boolean> =
        java.util.Collections.synchronizedMap(java.util.WeakHashMap())

    private fun attachPullToRefreshProbe(wv: WebView) {
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.WEB_MESSAGE_LISTENER)) {
            return
        }
        runCatching {
            androidx.webkit.WebViewCompat.addWebMessageListener(
                wv,
                "__yuePtr",
                setOf("*")
            ) { view, message, _, isMainFrame, _ ->
                if (!isMainFrame) return@addWebMessageListener
                ptrBlockedByWebView[view] = message.data == "1"
            }
        }
    }

    protected fun ensureWebView(tab: TabManager.BrowserTab): WebView {
        tab.webView?.let { return it }
        val wv = object : WebView(this) {
            private fun shouldKeepWindowVisible(): Boolean =
                bgPlayEnabledCache && (tab.isMediaProtected() || MediaPlaybackService.isSessionActiveInProcess())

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
        attachPullToRefreshProbe(wv)
        tab.webView = wv
        tabManager.ensureTimersResumed(wv)
        viewportContainer.addView(wv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        onWebViewAttached(wv, tab)
        return wv
    }

    private fun configureWebView(wv: WebView, tab: TabManager.BrowserTab) {
        val initHost = YueNative.nativeExtractHost(tab.url)
        val initSite = if (initHost.isNotEmpty()) YuePrefsClient.getSiteSetting(this, initHost) else YuePrefsClient.SiteSetting()
        tab.desktopMode = resolveDesktopMode(initSite.rememberDesktop, tab.manualDesktopOverride)
        wv.settings.apply {
            javaScriptEnabled = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_GLOBAL_JS_ENABLED, true)
            domStorageEnabled = true
            databaseEnabled = !isIncognito
            loadsImagesAutomatically = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_LOAD_IMAGES, true)
            useWideViewPort = tab.desktopMode
            loadWithOverviewMode = tab.desktopMode
            layoutAlgorithm = if (tab.desktopMode) WebSettings.LayoutAlgorithm.NORMAL else WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
            builtInZoomControls = true
            displayZoomControls = false
            textZoom = textZoomCache
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            mediaPlaybackRequiresUserGesture = blockAutoplayCache
            userAgentString = UserAgentManager.resolveFor(this@YueBrowserActivity, tab.url, tab.desktopMode)
            if (Build.VERSION.SDK_INT >= 26) {
                safeBrowsingEnabled = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_SAFE_BROWSING, true)
            }
            if (Build.VERSION.SDK_INT >= 33) {
                val siteDark = vn.tp.yue.data.YueSiteRules.darkOverride(this@YueBrowserActivity, tab.url)
                val globalDark = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_FORCE_DARK_WEB, true)
                isAlgorithmicDarkeningAllowed = palette.isDark && vn.tp.yue.data.YueSiteRules.effectiveDark(siteDark, globalDark)
            } else if (Build.VERSION.SDK_INT >= 29 && androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.ALGORITHMIC_DARKENING)) {
                val siteDark = vn.tp.yue.data.YueSiteRules.darkOverride(this@YueBrowserActivity, tab.url)
                val globalDark = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_FORCE_DARK_WEB, true)
                androidx.webkit.WebSettingsCompat.setAlgorithmicDarkeningAllowed(this, palette.isDark && vn.tp.yue.data.YueSiteRules.effectiveDark(siteDark, globalDark))
            }
        }
        if (Build.VERSION.SDK_INT >= 26) {
            val keepImportant = tab.id == tabManager.activeTab()?.id || tab.isMediaProtected()
            wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, !keepImportant)
            wv.importantForAutofill = resolveWebViewAutofillImportance()
        }
        attachWebViewScrollAndEdgeGestures(wv, tab)
        attachWebViewLongPressMenu(wv, tab)
        val cookiePolicy = YuePrefsClient.getInt(this, YuePrefsClient.KEY_COOKIES_POLICY, 1)
        CookieManager.getInstance().apply {
            setAcceptCookie(cookiePolicy != 2)
            setAcceptThirdPartyCookies(wv, !isIncognito && cookiePolicy == 0)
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
                if (request.isForMainFrame) {
                    val linkSwap = !request.isRedirect && tab.playerSeen && YuePlayerGuard.blocksLinkSwap(
                        tab.url, tab.linkTapUrl, reqUrl, System.currentTimeMillis() - tab.linkTapMs
                    )
                    val reason = if (linkSwap) YuePlayerGuard.Reason.PLAYER else pageHijackReason(tab, reqUrl, request.isRedirect)
                    if (reason != null) {
                        view.stopLoading()
                        // The script cancelled the link it raced against: open what was really tapped.
                        val tapped = tab.linkTapUrl.takeIf { linkSwap && tab.linkTapHere }
                        val isWindow = tab.url == "about:blank" && tab.openerUrl.isNotEmpty()
                        view.post {
                            reportPageHijack(
                                tab, reqUrl, if (isWindow) YueNavigationLog.Kind.WINDOW else YueNavigationLog.Kind.PAGE,
                                reason, newTab = isWindow
                            )
                            closeTransientEmptyPopupTab(tab)
                            if (tapped != null) loadLinkInTabSameOriginAware(tab, view, tapped)
                        }
                        return true
                    }
                }
                if (tab.pendingFoldBackParentId > 0) {
                    if (lower == "about:blank") return false
                    if (request.isForMainFrame && (lower.startsWith("http://") || lower.startsWith("https://"))) {
                        val probeHost = tab.probePopupOnlyAuthHost
                        val parentId = tab.pendingFoldBackParentId
                        if (probeHost.isNotEmpty()) {
                            tab.probePopupOnlyAuthHost = ""
                            tab.pendingFoldBackParentId = -1
                            if (isPopupAuthUrl(reqUrl)) {
                                revealPendingPopupTab(tab.id)
                                return false
                            }
                            view.stopLoading()
                            val blockedByFilter = YueNative.nativeAdblockCheckRequest(reqUrl, tab.openerUrl, "document").isNotEmpty() ||
                                YueNative.nativeAdblockCheckRequest(reqUrl, tab.openerUrl, "popup").isNotEmpty()
                            view.post {
                                closeTransientEmptyPopupTab(tab)
                                if (blockedByFilter) {
                                    reportPageHijack(tab, reqUrl, YueNavigationLog.Kind.WINDOW, YuePlayerGuard.Reason.FILTER, newTab = true)
                                } else {
                                    maybePromptAllowPopup(probeHost)
                                }
                            }
                            return true
                        }
                        tab.pendingFoldBackParentId = -1
                        if (!isPopupAuthUrl(reqUrl)) {
                            view.stopLoading()
                            view.post { foldPopupBackIntoParent(tab, parentId, reqUrl) }
                            return true
                        }
                        revealPendingPopupTab(tab.id)
                    }
                }
                if (lower.startsWith("yue://")) {
                    // Only allow internal yue:// from main frame with gesture (block cross-origin iframes)
                    if (request.isForMainFrame && request.hasGesture()) {
                        navigateActiveTab(lower)
                    }
                    return true
                }
                if (lower.startsWith("http://") || lower.startsWith("https://")) {
                    if (request.isForMainFrame && UserscriptAssetStore.isUserscriptUrlCandidate(reqUrl)) {
                        promptInstallUserscriptInBrowser(reqUrl, transientPopupTab = tab)
                        return true
                    }
                    val srcHost = YueNative.nativeExtractHost(tab.url)
                    val reqHost = YueNative.nativeExtractHost(reqUrl)
                    // Non-player click-hijack guard (blocks silent cross-site / app-scheme redirects on unrelated taps)
                    val nonPlayerHijack = request.isForMainFrame && srcHost.isNotEmpty() && reqHost.isNotEmpty() &&
                        request.hasGesture() && !request.isRedirect &&
                        YueJumpGuard.isTapHijack(
                            tapOnThisPage = (System.currentTimeMillis() - tab.linkTapMs) in 0..2200L,
                            hitType = view.hitTestResult?.type ?: WebView.HitTestResult.UNKNOWN_TYPE,
                            tappedLinkUrl = tab.linkTapUrl,
                            pageUrl = tab.url,
                            targetUrl = reqUrl
                        ) && ShieldsManager.isShieldsActiveFor(this@YueBrowserActivity, tab.url)
                    if (nonPlayerHijack) {
                        view.stopLoading()
                        undoBar.show(
                            getString(R.string.jump_blocked_msg, YueNative.nativeFormatDisplayHost(reqUrl)),
                            getString(R.string.action_open_anyway)
                        ) { view.loadUrl(reqUrl) }
                        return true
                    }
                    val isAdOrPlayerHijack = request.isForMainFrame && srcHost.isNotEmpty() &&
                        reqHost.isNotEmpty() && reqHost != srcHost && !isPopupAuthUrl(reqUrl) &&
                        ShieldsManager.isShieldsActiveFor(this@YueBrowserActivity, tab.url) && (
                        YueNative.nativeAdblockCheckRequest(reqUrl, tab.url, "document").isNotEmpty() ||
                            YueNative.nativeAdblockCheckRequest(reqUrl, tab.url, "popup").isNotEmpty() ||
                            ((tab.isVideoPlaying || tab.isVideoProtected()) && !tab.justTappedLink(reqUrl) &&
                                view.hitTestResult?.type == WebView.HitTestResult.UNKNOWN_TYPE)
                        )
                    if (isAdOrPlayerHijack) {
                        view.stopLoading()
                        reportPageHijack(tab, reqUrl, YueNavigationLog.Kind.PAGE, YuePlayerGuard.Reason.FILTER, newTab = false)
                        closeTransientEmptyPopupTab(tab)
                        return true
                    }
                    if (ExternalAppLauncher.maybeHandleHttpAppLink(
                            activity = this@YueBrowserActivity,
                            url = reqUrl,
                            sourceHost = srcHost,
                            isMainFrame = request.isForMainFrame,
                            hasGesture = request.hasGesture(),
                            isIncognito = isIncognito,
                            onStayInBrowser = { view.loadUrl(reqUrl) },
                            onWillLaunchExternal = {
                                pauseMediaForExternalAppHandoff(tab)
                                closeTransientEmptyPopupTab(tab)
                            },
                            palette = palette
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
                    if (request.isForMainFrame && YueNative.nativeExtractHost(reqUrl) != srcHost) {
                        applySitePoliciesToWebView(tab, view, reqUrl)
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
                    isIncognito = isIncognito,
                    onFallbackUrl = { fallback -> view.loadUrl(fallback) },
                    onWillLaunchExternal = {
                        pauseMediaForExternalAppHandoff(tab)
                        closeTransientEmptyPopupTab(tab)
                    },
                    palette = palette
                )
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                val lowerUrl = url.lowercase()
                if (tab.pendingFoldBackParentId > 0 && lowerUrl != "about:blank" &&
                    (lowerUrl.startsWith("http://") || lowerUrl.startsWith("https://"))
                ) {
                    val probeHost = tab.probePopupOnlyAuthHost
                    val parentId = tab.pendingFoldBackParentId
                    if (probeHost.isNotEmpty()) {
                        tab.probePopupOnlyAuthHost = ""
                        tab.pendingFoldBackParentId = -1
                        if (isPopupAuthUrl(url)) {
                            revealPendingPopupTab(tab.id)
                        } else {
                            view.stopLoading()
                            val blockedByFilter = YueNative.nativeAdblockCheckRequest(url, tab.openerUrl, "document").isNotEmpty() ||
                                YueNative.nativeAdblockCheckRequest(url, tab.openerUrl, "popup").isNotEmpty()
                            view.post {
                                closeTransientEmptyPopupTab(tab)
                                if (blockedByFilter) {
                                    reportPageHijack(tab, url, YueNavigationLog.Kind.WINDOW, YuePlayerGuard.Reason.FILTER, newTab = true)
                                } else {
                                    maybePromptAllowPopup(probeHost)
                                }
                            }
                            return
                        }
                    } else {
                        tab.pendingFoldBackParentId = -1
                        if (!isPopupAuthUrl(url)) {
                            view.stopLoading()
                            view.post { foldPopupBackIntoParent(tab, parentId, url) }
                            return
                        }
                        revealPendingPopupTab(tab.id)
                    }
                }
                val prevHost = YueNative.nativeExtractHost(tab.url)
                val nextHost = YueNative.nativeExtractHost(url)
                if (!isIncognito && lowerUrl.startsWith("http")) {
                    YueNavigationLog.add(YueNavigationLog.Kind.PAGE, tab.url.ifBlank { tab.openerUrl }, url)
                }
                // A same-site stop on the way to an ad keeps the guard up.
                if (!YuePlayerGuard.sameSite(tab.url, url)) tab.playerTapMs = 0L
                ptrBlockedByWebView[view] = false
                tab.playerSeen = false
                tab.linkTapUrl = ""
                if (url != "about:blank") {
                    tab.openerLinkTapUrl = ""
                    tab.openerLinkTapMs = 0L
                }
                tab.url = url
                tab.isLoading = true
                tab.progress = 15
                tab.loadErrorDesc = null
                // The page's scripts are gone: drop a read-aloud session they owned (the next page re-publishes it).
                vn.tp.yue.userscripts.YueReadingSession.onTabGone(this@YueBrowserActivity, tab.id)
                if (prevHost != nextHost) {
                    tab.themeColor = null
                    bgMediaController.clearTabMeta(tab.id)
                    if (nextHost.isNotEmpty()) {
                        applySitePoliciesToWebView(tab, view, url)
                    }
                    if (tab.id == tabManager.activeTab()?.id) {
                        syncActiveTabPalette()
                    }
                }
                onPageNavigationStarted(tab, url)
                refreshToolbarOnly()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                backReg?.refresh()
                if (tab.url != url) {
                    tab.url = url
                    onSpaUrlChanged(tab, url)
                    refreshToolbarOnly()
                }
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                super.onPageCommitVisible(view, url)
                // Early theme-color probe on first visual frame.
                view.evaluateJavascript(
                    "(function(){var m=document.querySelector('meta[name=\"theme-color\"]');return m?m.content:'';})()"
                ) { raw ->
                    val hex = raw?.trim()?.removeSurrounding("\"").orEmpty()
                    if (hex.startsWith("#")) {
                        runCatching {
                            tab.themeColor = Color.parseColor(hex)
                            if (tab.id == tabManager.activeTab()?.id) syncActiveTabPalette()
                        }
                    }
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                loadWatchdogRunnable?.let { rootStack.removeCallbacks(it) }
                loadWatchdogRunnable = null
                tab.url = url
                tab.isLoading = false
                tab.progress = 100
                // Strictly lock down allowFileAccess outside verified offline .mht archive URLs.
                view.settings.allowFileAccess = vn.tp.yue.data.YueOfflinePages.isOfflineUrl(this@YueBrowserActivity, url)
                swipeRefresh.setRefreshing(false)
                onPageNavigationFinished(tab, view, url)
                if (forceZoomCache) view.evaluateJavascript(FORCE_ZOOM_JS, null)
                if (vn.tp.yue.media.YueYoutubeHd.isYoutubePage(url)) {
                    if (YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_YT_SHORTS_TO_WATCH, false)) {
                        vn.tp.yue.media.YueYoutubeTweaks.rewriteShortsToWatchUrl(url)?.let { watchUrl ->
                            tab.url = watchUrl
                            view.post { view.loadUrl(watchUrl) }
                            return
                        }
                    }
                    val hdJs = vn.tp.yue.media.YueYoutubeHd.pageScript(this@YueBrowserActivity)
                    if (hdJs.isNotEmpty()) view.evaluateJavascript(hdJs, null)
                    applyYoutubeEnhancements(tab, view, url)
                }
                if (tab.id == tabManager.activeTab()?.id) {
                    toolbarHost.resetScrollVisibility()
                }
                if (!isIncognito) {
                    activityScope.launch(Dispatchers.IO) {
                        YuePrefsClient.recordHistory(this@YueBrowserActivity, url, tab.title.ifBlank { url })
                    }
                    persistTabsAsync()
                }
                refreshToolbarOnly()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) {
                    onPagePartFailed(tab, request.url?.host.orEmpty(), error.errorCode)
                    return
                }
                val failedUrl = request.url?.toString() ?: return
                val desc = error.description?.toString() ?: ""
                if (!desc.contains("ERR_ABORTED", ignoreCase = true) && error.errorCode != ERROR_UNSUPPORTED_SCHEME) {
                    tab.loadErrorDesc = desc.ifBlank { "ERR_${error.errorCode}" }
                    if (tab.id == tabManager.activeTab()?.id) refreshUi()
                }
                val host = YueNative.nativeExtractHost(failedUrl)
                if (openIfBlockedByOperator(tab, host, failedUrl, error.errorCode) { offerHttpFallback(view, tab, failedUrl, host, error.errorCode) }) return
                offerHttpFallback(view, tab, failedUrl, host, error.errorCode)
            }

            private fun offerHttpFallback(view: WebView, tab: TabManager.BrowserTab, failedUrl: String, host: String, errorCode: Int) {
                // Explicit warning before HTTPS -> HTTP fallback (never silent MITM downgrade when HTTPS-First is enabled)
                if (failedUrl.startsWith("https://") && host.isNotEmpty() && host !in httpAllowedHosts &&
                    errorCode != ERROR_HOST_LOOKUP
                ) {
                    val httpUrl = failedUrl.replaceFirst("https://", "http://")
                    if (YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_HTTPS_FIRST, true)) {
                        showHttpsFallbackDialog(host, httpUrl, view)
                    } else {
                        httpAllowedHosts.add(host)
                        tab.loadErrorDesc = null
                        refreshUi()
                        view.loadUrl(httpUrl)
                    }
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                // Recover gracefully without crashing the browser process if OS kills renderer under extreme RAM pressure.
                // If the activity is currently stopped/backgrounded, defer reload until onResume() so the new WebView
                // attaches to a live visible window surface instead of rendering a blank white frame.
                val targetUrl = tab.url
                tabManager.destroyTabWebView(tab) { onBeforeWebViewDestroy(it) }
                if (!isFinishing && !isDestroyed && isActivityResumed &&
                    tab.id == tabManager.activeTab()?.id && !tab.isNtp && targetUrl.isNotEmpty()
                ) {
                    tab.needsRendererReload = false
                    attachAndLoadTab(tab, targetUrl)
                    refreshUi()
                } else if (!tab.isNtp && targetUrl.isNotEmpty()) {
                    tab.needsRendererReload = true
                }
                return true
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                val errUrl = error.url ?: tab.url
                val errHost = YueNative.nativeExtractHost(errUrl)
                val mainHost = YueNative.nativeExtractHost(tab.url)
                val certFp = extractSslCertSha256(error.certificate)
                if (errHost.isNotEmpty() && certFp.isNotEmpty() && sslAllowedCerts[errHost] == certFp) {
                    handler.proceed()
                    return
                }
                if (errHost != mainHost || isFinishing || isDestroyed) {
                    handler.cancel()
                    return
                }
                // The operator's warning server answers with a certificate of its own: no point in asking about that one.
                val checking = openIfBlockedByOperator(tab, errHost, errUrl, ERROR_FAILED_SSL_HANDSHAKE, onBlocked = { handler.cancel() }) {
                    if (isFinishing || isDestroyed) handler.cancel() else showSslWarning(handler, error, errHost, certFp)
                }
                if (!checking) showSslWarning(handler, error, errHost, certFp)
            }

            private fun extractSslCertSha256(cert: android.net.http.SslCertificate?): String {
                if (cert == null) return ""
                return runCatching {
                    val der = if (Build.VERSION.SDK_INT >= 29) {
                        cert.x509Certificate?.encoded
                    } else {
                        val bundle = android.net.http.SslCertificate.saveState(cert)
                        bundle.getByteArray("x509-certificate")
                    } ?: return ""
                    java.security.MessageDigest.getInstance("SHA-256")
                        .digest(der)
                        .joinToString("") { "%02x".format(it) }
                }.getOrDefault("")
            }

            private fun showSslWarning(handler: SslErrorHandler, error: SslError, errHost: String, certFp: String) {
                pendingSslHandlers.add(handler)
                if (certFp.isNotEmpty()) sslPendingCerts[handler] = certFp
                if (activeSslDialogHost == errHost) {
                    return
                }
                activeSslDialogHost = errHost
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
                        if (certFp.isNotEmpty()) sslAllowedCerts[errHost] = certFp
                        YueSameOriginXhrBridge.trustBypassedCertificate(errHost, error.certificate)
                        val toProceed = pendingSslHandlers.toList()
                        pendingSslHandlers.clear()
                        activeSslDialogHost = null
                        toProceed.forEach { h ->
                            val hFp = sslPendingCerts.remove(h)
                            if (certFp.isEmpty() || hFp == null || hFp == certFp) h.proceed() else h.cancel()
                        }
                        refreshToolbarOnly()
                    },
                    onNegative = {
                        val toCancel = pendingSslHandlers.toList()
                        pendingSslHandlers.clear()
                        activeSslDialogHost = null
                        toCancel.forEach {
                            sslPendingCerts.remove(it)
                            it.cancel()
                        }
                    },
                    onCancel = {
                        val toCancel = pendingSslHandlers.toList()
                        pendingSslHandlers.clear()
                        activeSslDialogHost = null
                        toCancel.forEach {
                            sslPendingCerts.remove(it)
                            it.cancel()
                        }
                    }
                )
            }

            override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
                if (isFinishing || isDestroyed) {
                    handler.cancel()
                    return
                }
                val isCleartext = tab.url.startsWith("http://", ignoreCase = true)
                val sub = buildString {
                    append(getString(R.string.http_auth_message, host, realm.ifBlank { host }))
                    if (isCleartext) {
                        append('\n')
                        append(getString(R.string.http_auth_insecure_warning))
                    }
                }
                YueDialogs.showDualInput(
                    ctx = this@YueBrowserActivity,
                    title = getString(R.string.http_auth_title),
                    subtitle = sub,
                    hint1 = getString(R.string.username_label),
                    val1 = "",
                    hint2 = getString(R.string.passwords_password_hint),
                    val2 = "",
                    positiveText = getString(R.string.ok),
                    negativeText = getString(R.string.cancel),
                    iconPath = if (isCleartext) YueIcons.WARN else YueIcons.LOCK,
                    palette = palette,
                    secret2 = true,
                    onCancel = { handler.cancel() }
                ) { user, pass ->
                    handler.proceed(user, pass)
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                loadWatchdogRunnable?.let { rootStack.removeCallbacks(it) }
                loadWatchdogRunnable = null
                tab.progress = newProgress
                tab.isLoading = newProgress < 100
                if (newProgress >= 100) {
                    val r = Runnable {
                        loadWatchdogRunnable = null
                        if (tab.isLoading || swipeRefresh.isRefreshing()) {
                            tab.isLoading = false
                            swipeRefresh.setRefreshing(false)
                            refreshToolbarOnly()
                        }
                    }
                    loadWatchdogRunnable = r
                    rootStack.postDelayed(r, 3_000L)
                }
                refreshToolbarOnly()
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                if (!title.isNullOrBlank()) {
                    tab.title = title
                    refreshToolbarOnly()
                }
            }

            override fun onReceivedIcon(view: WebView, icon: android.graphics.Bitmap?) {
                // Kept for bookmarks and the new tab page; private windows leave no trace.
                if (!isIncognito && icon != null) {
                    val u = view.url ?: tab.url
                    if (u.startsWith("http")) vn.tp.yue.data.YueFavicons.save(this@YueBrowserActivity, u, icon)
                }
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                val host = YueNative.nativeExtractHost(tab.url)
                val site = YuePrefsClient.getSiteSetting(this@YueBrowserActivity, host)
                val globalPopups = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_GLOBAL_POPUPS, false)
                val siteAllowed = site.allowPopups == 1 || (site.allowPopups == 0 && globalPopups)
                if (!isUserGesture && !siteAllowed) {
                    if (site.allowPopups == 0 && host.isNotEmpty() && host !in popupPromptedHosts && !isFinishing && !isDestroyed) {
                        popupPromptedHosts.add(host)
                        YueDialogs.showConfirm(
                            ctx = this@YueBrowserActivity,
                            title = getString(R.string.popup_blocked_title),
                            message = getString(R.string.popup_blocked_body, host),
                            positiveText = getString(R.string.popup_allow_site),
                            negativeText = getString(R.string.cancel),
                            iconPath = YueIcons.EXTERNAL,
                            palette = palette,
                            onPositive = {
                                YuePrefsClient.setSiteAllowPopups(this@YueBrowserActivity, host, 1)
                                YueToast.show(this@YueBrowserActivity, getString(R.string.popup_allowed_toast, host))
                            }
                        )
                    }
                    return false
                }
                val hitResult = view.hitTestResult
                val hitAnchorUrl = hitResult?.extra
                val hitType = hitResult?.type ?: WebView.HitTestResult.UNKNOWN_TYPE
                if (isPlayerGuardUp(tab) && !siteAllowed) {
                    // The page half already refused every window it could see; this one took another road.
                    reportPageHijack(tab, "", YueNavigationLog.Kind.WINDOW, YuePlayerGuard.Reason.PLAYER, newTab = true)
                    return false
                }
                val tappedLink = !hitAnchorUrl.isNullOrBlank() && tab.justTappedLink(hitAnchorUrl)
                var probeOnlyAuthHost = ""
                if (ShieldsManager.isShieldsActiveFor(this@YueBrowserActivity, tab.url) && !siteAllowed) {
                    // Block invisible JS window.open() overlays on <video>/player taps (gambling/ad hijacks).
                    val isExplicitAnchor = hitType == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                        hitType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                    if (!tappedLink && (tab.isVideoPlaying || tab.isVideoProtected())) {
                        if (hitAnchorUrl.isNullOrBlank() || !isPopupAuthUrl(hitAnchorUrl)) {
                            return false
                        }
                    } else if (!tappedLink && !isExplicitAnchor) {
                        if (!hitAnchorUrl.isNullOrBlank() && !isPopupAuthUrl(hitAnchorUrl)) {
                            return false
                        }
                        // Non-anchor user-gesture popup (e.g. `<button>` Google Sign-In / OAuth on Grab, Shopee, Canva):
                        // create a hidden probe tab and reveal ONLY if its first navigation is an OAuth/auth URL.
                        if (hitAnchorUrl.isNullOrBlank()) {
                            probeOnlyAuthHost = host.ifEmpty { "this site" }
                        }
                    }
                    if (!hitAnchorUrl.isNullOrBlank() &&
                        (YueNative.nativeAdblockCheckRequest(hitAnchorUrl, tab.url, "document").isNotEmpty() ||
                            YueNative.nativeAdblockCheckRequest(hitAnchorUrl, tab.url, "popup").isNotEmpty())
                    ) {
                        reportPageHijack(tab, hitAnchorUrl, YueNavigationLog.Kind.WINDOW, YuePlayerGuard.Reason.FILTER, newTab = true)
                        return false
                    }
                }
                if (!hitAnchorUrl.isNullOrBlank() && UserscriptAssetStore.isUserscriptUrlCandidate(hitAnchorUrl)) {
                    promptInstallUserscriptInBrowser(hitAnchorUrl)
                    return false
                }
                val silentHold = probeOnlyAuthHost.isNotEmpty() || (!openNewTabOnBlankCache && !isDialog)
                if (silentHold && probeOnlyAuthHost.isEmpty()) {
                    val hr = view.hitTestResult
                    val hitType = hr?.type
                    val hitUrl = hr?.extra
                    if (!hitUrl.isNullOrBlank() &&
                        (hitType == WebView.HitTestResult.SRC_ANCHOR_TYPE || hitType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) &&
                        (hitUrl.startsWith("http://") || hitUrl.startsWith("https://")) &&
                        !isPopupAuthUrl(hitUrl)
                    ) {
                        loadLinkInTabSameOriginAware(tab, view, hitUrl)
                        return false
                    }
                }
                // Preserve real WebViewTransport so OAuth `window.opener` / `postMessage` works intact!
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                val popupTab = tabManager.createTab("about:blank", makeActive = !silentHold).apply {
                    pendingFoldBackParentId = if (silentHold) tab.id else -1
                    probePopupOnlyAuthHost = probeOnlyAuthHost
                    openerUrl = tab.url
                    openerLinkTapUrl = tab.linkTapUrl
                    openerLinkTapMs = tab.linkTapMs
                    manualDesktopOverride = tab.manualDesktopOverride
                }
                val popupWv = ensureWebView(popupTab)
                transport.webView = popupWv
                resultMsg.sendToTarget()
                if (silentHold) {
                    popupWv.visibility = View.GONE
                    val waitMs = if (probeOnlyAuthHost.isNotEmpty()) 2_500L else 650L
                    popupWv.postDelayed({
                        val stillWaiting = tabManager.tabs.firstOrNull { it.id == popupTab.id }
                        if (stillWaiting != null && stillWaiting.pendingFoldBackParentId > 0) {
                            if (stillWaiting.probePopupOnlyAuthHost.isNotEmpty()) {
                                closeTransientEmptyPopupTab(stillWaiting)
                            } else {
                                revealPendingPopupTab(popupTab.id)
                            }
                        }
                    }, waitMs)
                } else {
                    refreshUi()
                }
                return true
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                val host = YueNative.nativeExtractHost(origin)
                val site = YuePrefsClient.getSiteSetting(this@YueBrowserActivity, host)
                val grantLocation = {
                    runWithRuntimePermissions(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                        onGranted = { callback.invoke(origin, true, false) },
                        onDenied = { callback.invoke(origin, false, false) }
                    )
                }
                when (site.allowLocation) {
                    1 -> grantLocation()
                    2 -> callback.invoke(origin, false, false)
                    else -> {
                        if (YuePrefsClient.getInt(this@YueBrowserActivity, YuePrefsClient.KEY_GLOBAL_LOCATION, 0) == 1) {
                            callback.invoke(origin, false, false)
                            return
                        }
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
                                grantLocation()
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
                rememberScrollForFullscreen()
                fullscreenVideoContainer.setVideoAspect(pipVideoW, pipVideoH)
                fullscreenVideoContainer.showVideo(view)
                fullscreenVideoContainer.visibility = View.VISIBLE
                // CRITICAL: NEVER set mainColumn.visibility = View.GONE during fullscreen!
                // Hiding the WebView underneath tears down its GPU surface and causes black screens on exit/PiP.
                onFullscreenVideoChanged(true)
            }

            override fun onHideCustomView() {
                val cb = activeCustomCallback
                activeCustomCallback = null
                activeCustomView = null
                fullscreenVideoContainer.clearVideo()
                fullscreenVideoContainer.visibility = View.GONE
                mainColumn.visibility = View.VISIBLE
                try { cb?.onCustomViewHidden() } catch (_: RuntimeException) {}
                onFullscreenVideoChanged(false)
                restoreScrollAfterFullscreen()
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                return try {
                    val intent = fileChooserParams.createIntent()
                    if (fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                    startActivityForResult(intent, REQ_FILE_CHOOSER)
                    true
                } catch (_: Exception) {
                    fileChooserCallback = null
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                val res = request.resources ?: emptyArray()
                val wantAudio = res.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                val wantVideo = res.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                val wantDrm = !isIncognito &&
                    YuePrefsClient.getInt(this@YueBrowserActivity, YuePrefsClient.KEY_GLOBAL_DRM, 0) == 0 &&
                    res.contains(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID) &&
                    request.origin?.scheme == "https"
                if (wantAudio || wantVideo) {
                    if (isFinishing || isDestroyed ||
                        YuePrefsClient.getInt(this@YueBrowserActivity, YuePrefsClient.KEY_GLOBAL_CAMERA_MIC, 0) == 1
                    ) {
                        request.deny()
                        return
                    }
                    val host = request.origin?.host ?: ""
                    val permKey = "${request.origin}|$wantAudio|$wantVideo"
                    val grantedList = mutableListOf<String>()
                    val runtimePerms = mutableListOf<String>()
                    if (wantAudio) {
                        grantedList += PermissionRequest.RESOURCE_AUDIO_CAPTURE
                        runtimePerms += Manifest.permission.RECORD_AUDIO
                    }
                    if (wantVideo) {
                        grantedList += PermissionRequest.RESOURCE_VIDEO_CAPTURE
                        runtimePerms += Manifest.permission.CAMERA
                    }
                    if (wantDrm) grantedList += PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                    if (permKey in grantedMediaSites) {
                        runWithRuntimePermissions(
                            runtimePerms.toTypedArray(),
                            onGranted = { request.grant(grantedList.toTypedArray()) },
                            onDenied = { request.deny() }
                        )
                        return
                    }
                    val (titleRes, bodyRes, iconPath) = when {
                        wantAudio && wantVideo -> Triple(R.string.perm_mic_cam_title, R.string.perm_mic_cam_body, YueIcons.VIDEO)
                        wantVideo -> Triple(R.string.perm_camera_title, R.string.perm_camera_body, YueIcons.VIDEO)
                        else -> Triple(R.string.perm_mic_title, R.string.perm_mic_body, YueIcons.MIC)
                    }
                    YueDialogs.showConfirm(
                        ctx = this@YueBrowserActivity,
                        title = getString(titleRes),
                        message = getString(bodyRes, host),
                        positiveText = getString(R.string.allow),
                        negativeText = getString(R.string.deny),
                        iconPath = iconPath,
                        palette = palette,
                        onPositive = {
                            grantedMediaSites.add(permKey)
                            runWithRuntimePermissions(
                                runtimePerms.toTypedArray(),
                                onGranted = { request.grant(grantedList.toTypedArray()) },
                                onDenied = { request.deny() }
                            )
                        },
                        onNegative = { request.deny() },
                        onCancel = { request.deny() }
                    )
                } else if (wantDrm) {
                    request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
                } else {
                    request.deny()
                }
            }

            override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
                if (isFinishing || isDestroyed) {
                    result.cancel()
                    return true
                }
                YueDialogs.showConfirm(
                    ctx = this@YueBrowserActivity,
                    title = YueNative.nativeExtractHost(url ?: "").ifBlank { getString(R.string.app_name) },
                    message = message ?: "",
                    positiveText = getString(R.string.ok),
                    iconPath = YueIcons.INFO,
                    palette = palette,
                    onPositive = { result.confirm() },
                    onCancel = { result.cancel() }
                )
                return true
            }

            override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
                if (isFinishing || isDestroyed) {
                    result.cancel()
                    return true
                }
                YueDialogs.showConfirm(
                    ctx = this@YueBrowserActivity,
                    title = YueNative.nativeExtractHost(url ?: "").ifBlank { getString(R.string.app_name) },
                    message = message ?: "",
                    positiveText = getString(R.string.ok),
                    negativeText = getString(R.string.cancel),
                    iconPath = YueIcons.INFO,
                    palette = palette,
                    onPositive = { result.confirm() },
                    onNegative = { result.cancel() },
                    onCancel = { result.cancel() }
                )
                return true
            }

            override fun onJsPrompt(
                view: WebView,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: JsPromptResult
            ): Boolean {
                if (isFinishing || isDestroyed) {
                    result.cancel()
                    return true
                }
                YueDialogs.showTextInput(
                    ctx = this@YueBrowserActivity,
                    title = YueNative.nativeExtractHost(url ?: "").ifBlank { getString(R.string.app_name) },
                    hint = message ?: "",
                    initialValue = defaultValue ?: "",
                    positiveText = getString(R.string.ok),
                    negativeText = getString(R.string.cancel),
                    iconPath = YueIcons.INFO,
                    palette = palette,
                    onCancel = { result.cancel() }
                ) { txt ->
                    result.confirm(txt)
                }
                return true
            }
        }
    }

    private var lastHijackNoticeMs = 0L

    /** The person tapped a player moments ago, so the page may not take them anywhere. */
    private fun isPlayerGuardUp(tab: TabManager.BrowserTab): Boolean =
        System.currentTimeMillis() - tab.playerTapMs < YuePlayerGuard.WINDOW_MS &&
            ShieldsManager.isShieldsActiveFor(this, tab.url)

    /** Why the page in [tab] must not open [target] in the main frame, or null when it may. */
    private fun pageHijackReason(tab: TabManager.BrowserTab, target: String, isRedirect: Boolean = false): YuePlayerGuard.Reason? {
        if (!target.startsWith("http://", true) && !target.startsWith("https://", true)) return null
        val isWindow = tab.url.isBlank() || tab.url == "about:blank"
        val source = if (isWindow) tab.openerUrl else tab.url
        if (source.isEmpty() || !ShieldsManager.isShieldsActiveFor(this, source) ||
            ShieldsManager.popupsAllowedFor(this, source)
        ) return null
        if (YuePlayerGuard.blocksNavigation(source, target, System.currentTimeMillis() - tab.playerTapMs)) {
            return YuePlayerGuard.Reason.PLAYER
        }
        if (isWindow && !isRedirect && YuePlayerGuard.blocksExtraWindow(
                source, tab.openerLinkTapUrl, target, System.currentTimeMillis() - tab.openerLinkTapMs
            )
        ) return YuePlayerGuard.Reason.PLAYER
        if (YuePlayerGuard.isPopDoor(target) && !tab.justTappedLink(target)) return YuePlayerGuard.Reason.FILTER
        // Windows of the same site are asked about too: that is how pop-unders get past the host check.
        if (isWindow && !YuePlayerGuard.isTrustedTarget(target) &&
            YueNative.nativeAdblockCheckRequest(target, source, "popup").isNotEmpty()
        ) return YuePlayerGuard.Reason.FILTER
        return null
    }

    /** Notes a refused page or window, and offers to open it in case the guess was wrong. */
    private fun reportPageHijack(
        tab: TabManager.BrowserTab,
        url: String,
        kind: YueNavigationLog.Kind,
        reason: YuePlayerGuard.Reason,
        newTab: Boolean,
        canOpen: Boolean = true
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread { reportPageHijack(tab, url, kind, reason, newTab, canOpen) }
            return
        }
        if (isFinishing || isDestroyed) return
        if (!isIncognito) YueNavigationLog.add(kind, tab.openerUrl.takeIf { tab.url == "about:blank" } ?: tab.url, url, reason)
        val host = YueNative.nativeFormatDisplayHost(url)
        // A copy of the page itself is not worth a notice; the ad that comes with it is.
        if (host.isBlank() || (reason == YuePlayerGuard.Reason.PLAYER && YuePlayerGuard.sameSite(url, tab.url))) return
        // Ad scripts try many times per tap: one notice is enough.
        val now = System.currentTimeMillis()
        if (now - lastHijackNoticeMs < 6_000L) return
        lastHijackNoticeMs = now
        YueToast.show(
            this, getString(R.string.hijack_blocked, host), YueToast.Kind.INFO, long = true,
            actionLabel = if (canOpen) getString(R.string.hijack_open) else null,
            onAction = if (!canOpen) null else {
                {
                    if (!isFinishing && !isDestroyed) {
                        tab.playerTapMs = 0L
                        tab.linkTapUrl = url
                        tab.linkTapMs = System.currentTimeMillis()
                        if (newTab || tabManager.findTabById(tab.id) == null) {
                            val opened = tabManager.createTab("about:blank", makeActive = true)
                            attachAndLoadTab(opened, url)
                            refreshUi()
                        } else {
                            tab.webView?.loadUrl(url)
                        }
                    }
                }
            }
        )
    }

    private fun foldPopupBackIntoParent(popupTab: TabManager.BrowserTab, parentId: Int, targetUrl: String) {
        if (isFinishing || isDestroyed) return
        val curIdx = tabManager.tabs.indexOfFirst { it.id == popupTab.id }
        if (curIdx >= 0) {
            tabManager.closeTabAt(curIdx) { onBeforeWebViewDestroy(it) }
        }
        val parentIdx = tabManager.tabs.indexOfFirst { it.id == parentId }
        val parent = if (parentIdx >= 0) tabManager.tabs[parentIdx] else tabManager.activeTab()
        if (parentIdx >= 0 && tabManager.activeIndex != parentIdx) {
            tabManager.selectTab(parentIdx)
        }
        refreshUi()
        val parentWv = parent?.webView
        if (parent != null && parentWv != null) {
            loadLinkInTabSameOriginAware(parent, parentWv, targetUrl)
        } else {
            navigateActiveTab(targetUrl)
        }
    }

    private fun revealPendingPopupTab(popupTabId: Int) {
        if (isFinishing || isDestroyed) return
        val idx = tabManager.tabs.indexOfFirst { it.id == popupTabId }
        if (idx >= 0) {
            tabManager.tabs[idx].pendingFoldBackParentId = -1
            if (tabManager.activeIndex != idx) {
                tabManager.selectTab(idx)
            }
            refreshUi()
        }
    }

    private fun maybePromptAllowPopup(host: String) {
        if (host.isEmpty() || host == "this site" || host in popupPromptedHosts || isFinishing || isDestroyed) return
        val site = YuePrefsClient.getSiteSetting(this, host)
        if (site.allowPopups != 0) return
        popupPromptedHosts.add(host)
        YueDialogs.showConfirm(
            ctx = this,
            title = getString(R.string.popup_blocked_title),
            message = getString(R.string.popup_blocked_body, host),
            positiveText = getString(R.string.popup_allow_site),
            negativeText = getString(R.string.cancel),
            iconPath = YueIcons.EXTERNAL,
            palette = palette,
            onPositive = {
                YuePrefsClient.setSiteAllowPopups(this, host, 1)
                YueToast.show(this, getString(R.string.popup_allowed_toast, host))
            }
        )
    }

    private fun isPopupAuthUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("accounts.google.") ||
            lower.contains("accounts.youtube.") ||
            lower.contains("/o/oauth2/") ||
            lower.contains("/gsi/") ||
            lower.contains("github.com/login/oauth") ||
            lower.contains("appleid.apple.") ||
            lower.contains("login.microsoftonline.") ||
            lower.contains("login.live.") ||
            lower.contains("facebook.com/v") ||
            lower.contains("facebook.com/dialog/oauth") ||
            lower.contains("facebook.com/login") ||
            lower.contains("oauth.zaloapp.") ||
            lower.contains("oauth.telegram.") ||
            lower.contains("/oauth") ||
            lower.contains("/authorize") ||
            lower.contains("/signin/") ||
            lower.contains("/sso/") ||
            lower.contains("/checkout") ||
            lower.contains("captcha") ||
            lower.contains("challenge") ||
            lower.contains("turnstile") ||
            lower.contains("id.zalo.me")
    }

    private fun loadLinkInTabSameOriginAware(tab: TabManager.BrowserTab, wv: WebView, rawUrl: String) {
        if (UserscriptAssetStore.isUserscriptUrlCandidate(rawUrl)) {
            promptInstallUserscriptInBrowser(rawUrl)
            return
        }
        val srcHost = YueNative.nativeExtractHost(tab.url)
        if (ExternalAppLauncher.maybeHandleHttpAppLink(
                activity = this,
                url = rawUrl,
                sourceHost = srcHost,
                isMainFrame = true,
                hasGesture = true,
                isIncognito = isIncognito,
                onStayInBrowser = { wv.loadUrl(rawUrl) },
                onWillLaunchExternal = {
                    pauseMediaForExternalAppHandoff(tab)
                    closeTransientEmptyPopupTab(tab)
                },
                palette = palette
            )
        ) {
            return
        }
        val finalUrl = if (YuePrefsClient.getBool(this, YuePrefsClient.KEY_SHIELDS_CLEAN_URLS, true)) {
            YueNative.nativeStripTrackingParams(rawUrl)
        } else rawUrl
        if (YueNative.nativeExtractHost(finalUrl) != srcHost) {
            applySitePoliciesToWebView(tab, wv, finalUrl)
        }
        wv.loadUrl(finalUrl)
    }

    /**
     * A page did not open: finds out whether the operator blocks it and, if so, opens it through [YueNetBypass].
     * Returns false when that cannot be the reason; otherwise [onNotBlocked] runs if the check says so.
     */
    private fun openIfBlockedByOperator(
        tab: TabManager.BrowserTab,
        host: String,
        url: String,
        errorCode: Int,
        onBlocked: () -> Unit = {},
        onNotBlocked: () -> Unit
    ): Boolean {
        if (YueNetBypass.covers(host) || !YueNetBypass.worthChecking(this, host, errorCode)) return false
        val original = tab.loadErrorDesc
        val note = getString(R.string.bypass_checking)
        val started = YueNetBypass.check(host) { blocked, byDns ->
            if (isFinishing || isDestroyed) {
                onBlocked()
                return@check
            }
            // Still on the page that failed, or the answer is no longer wanted.
            val waiting = tab.loadErrorDesc == note && tabManager.findTabById(tab.id) != null
            if (!waiting) {
                onBlocked()
                return@check
            }
            if (!blocked) {
                tab.loadErrorDesc = original
                refreshUi()
                onNotBlocked()
                return@check
            }
            onBlocked()
            offerBypass(tab, host, url, byDns)
        }
        if (!started) return false
        tab.loadErrorDesc = note
        if (tab.id == tabManager.activeTab()?.id) refreshUi()
        return true
    }

    private fun offerBypass(tab: TabManager.BrowserTab, host: String, url: String, byDns: Boolean) {
        val shown = YueNative.nativeFormatDisplayHost(url).ifBlank { host }
        tab.loadErrorDesc = getString(R.string.bypass_blocked_desc)
        if (tab.id == tabManager.activeTab()?.id) refreshUi()
        if (!YueNetBypass.isSupported()) {
            // This WebView cannot route single sites. A wrong address can still be fixed by Secure DNS.
            if (byDns) {
                YueToast.show(
                    this, getString(R.string.bypass_blocked_title, shown), YueToast.Kind.INFO, long = true,
                    actionLabel = getString(R.string.bypass_use_dns), onAction = { onOpenSecureDns() }
                )
            }
            return
        }
        val open = {
            YueNetBypass.add(this, host, wholeSite = true) {
                if (!isFinishing && !isDestroyed && tabManager.findTabById(tab.id) != null) {
                    tab.loadErrorDesc = null
                    refreshUi()
                    tab.webView?.loadUrl(url)
                }
            }
        }
        if (YueNetBypass.state(this) == YueNetBypass.STATE_ON) {
            open()
            return
        }
        if (tab.id != tabManager.activeTab()?.id) return
        YueDialogs.showConfirm(
            ctx = this,
            title = getString(R.string.bypass_blocked_title, shown),
            message = getString(R.string.bypass_ask_body),
            positiveText = getString(R.string.bypass_ask_open),
            negativeText = getString(R.string.cancel),
            neutralText = getString(R.string.bypass_ask_never),
            onNeutral = { YueNetBypass.setState(this, YueNetBypass.STATE_OFF) },
            iconPath = YueIcons.SHIELD,
            palette = palette,
            onPositive = {
                YueNetBypass.setState(this, YueNetBypass.STATE_ON)
                open()
            }
        )
    }

    /** Pictures and scripts of a blocked site often sit on another blocked host. */
    private fun onPagePartFailed(tab: TabManager.BrowserTab, host: String, errorCode: Int) {
        if (YueNetBypass.state(this) != YueNetBypass.STATE_ON || YueNetBypass.covers(host) ||
            !YueNetBypass.covers(YueNative.nativeExtractHost(tab.url)) || !checkedPartHosts.add(host) ||
            !YueNetBypass.worthChecking(this, host, errorCode)
        ) return
        val page = tab.url
        YueNetBypass.check(host) { blocked, _ ->
            if (!blocked || isFinishing || isDestroyed) return@check
            YueNetBypass.add(this, host, wholeSite = false) {
                if (tab.url == page && tab.bypassReloadedUrl != page && !tab.isVideoProtected()) {
                    tab.bypassReloadedUrl = page
                    tab.webView?.reload()
                }
            }
        }
    }

    private val checkedPartHosts = HashSet<String>()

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
                tabManager.activeTab()?.let {
                    if (YueNative.nativeExtractHost(it.url) == host) {
                        it.loadErrorDesc = null
                        refreshUi()
                    }
                }
                view.loadUrl(httpUrl)
            }
        )
    }

    protected fun refreshUi() {
        val active = tabManager.activeTab() ?: return
        syncActiveTabPalette()
        val showError = !active.isNtp && !active.loadErrorDesc.isNullOrBlank()
        for (t in tabManager.tabs) {
            t.webView?.visibility = if (t.id == active.id && !active.isNtp && !showError) View.VISIBLE else View.GONE
        }
        errorOverlay.visibility = if (showError) View.VISIBLE else View.GONE
        if (showError) {
            toolbarHost.resetScrollVisibility()
            errorHostTv.text = YueNative.nativeFormatDisplayHost(active.url).ifBlank { active.url }
            errorDescTv.text = active.loadErrorDesc ?: ""
            val errDesc = active.loadErrorDesc.orEmpty()
            val showBypassHint = YueNetBypass.state(this) == YueNetBypass.STATE_OFF &&
                (active.url.startsWith("https://") || active.url.startsWith("http://")) &&
                !YueNative.nativeIsLoopbackOrPrivate(active.url) &&
                !errDesc.contains("ERR_ABORTED", ignoreCase = true) &&
                !errDesc.contains("ERR_INVALID_URL", ignoreCase = true)
            errorBypassHintTv.visibility = if (showBypassHint) View.VISIBLE else View.GONE
        }
        ntpView.visibility = if (active.isNtp) View.VISIBLE else View.GONE
        if (active.isNtp) {
            toolbarHost.resetScrollVisibility()
            val shortcuts = YuePrefsClient.loadShortcuts(this)
            val blocked = YuePrefsClient.getLong(this, YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED, 0L)
            val dnsOn = YuePrefsClient.getBool(this, YuePrefsClient.KEY_DNS_ENABLED, false)
            val dnsLabel = if (dnsOn) dnsProviderSummary() else getString(R.string.dns_off)
            ntpView.render(palette, shortcuts, blocked, dnsLabel)
        }
        translateBar.visibility = if (active.translateActive && !active.isNtp) View.VISIBLE else View.GONE
        if (active.translateActive && !active.isNtp) {
            val langLabel = YueTranslator.labelFor(YueTranslator.defaultTargetLang(this))
            translateLangBtn.text = langLabel
            if (active.translateShowOriginal) {
                translateStatusTv.text = getString(R.string.translate_page)
                translateToggleBtn.text = getString(R.string.translate_apply)
            } else {
                translateStatusTv.text = getString(R.string.translate_translated, langLabel)
                translateToggleBtn.text = getString(R.string.translate_show_original)
            }
        }
        findBar.visibility = if (active.findActive && !active.isNtp) View.VISIBLE else View.GONE
        if (findInput.text?.toString() != active.findQuery) {
            suppressFindWatcher = true
            findInput.setText(active.findQuery)
            findInput.setSelection(active.findQuery.length)
            suppressFindWatcher = false
        }
        if (active.findActive && active.findQuery.isNotEmpty()) {
            active.webView?.findAllAsync(active.findQuery)
        } else if (!active.findActive) {
            findCountTv.text = ""
        }
        if (!autoHideToolbarCache) toolbarHost.resetScrollVisibility()
        syncBrowserFrameMargins()
        refreshToolbarOnly()
    }

    protected fun refreshToolbarOnly() {
        val active = tabManager.activeTab() ?: return
        val displayHost = if (active.isNtp) "" else YueNative.nativeFormatDisplayHost(active.url)
        val shieldsOn = !active.isNtp && ShieldsManager.isShieldsActiveFor(this, active.url)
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
            videoPlaying = active.isVideoProtected() || activeCustomView != null,
            shieldsActive = shieldsOn
        )
        toolbarHost.updateTabStrip(this, tabManager.tabs, tabManager.activeIndex)
        refreshInlineVideoCapsule()
    }

    private fun handleToolbarBack() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (!tab.isNtp && wv != null && wv.canGoBack()) {
            wv.goBack()
            return
        }
        // Nothing to go back to: the button is (or acts as) Home. Honour the user's homepage,
        // and fall back to the new tab page when already on it.
        val home = homeDestination()
        val onHome = home != "yue://newtab" && tab.url.trimEnd('/') == home.trimEnd('/')
        when {
            tab.isNtp -> if (home != "yue://newtab" && toolbarHost.backDoublesAsHome()) navigateActiveTab(home)
            onHome -> navigateActiveTab("yue://newtab")
            else -> navigateActiveTab(home)
        }
    }

    private fun reloadActiveTabWithFreshUa() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView ?: return
        if (tab.isNtp) return
        wv.stopLoading()
        val host = YueNative.nativeExtractHost(tab.url)
        val site = if (host.isNotEmpty()) YuePrefsClient.getSiteSetting(this, host) else YuePrefsClient.SiteSetting()
        val cookiePolicy = YuePrefsClient.getInt(this, YuePrefsClient.KEY_COOKIES_POLICY, 1)
        CookieManager.getInstance().apply {
            setAcceptCookie(cookiePolicy != 2)
            setAcceptThirdPartyCookies(wv, !isIncognito && cookiePolicy == 0)
        }
        wv.settings.apply {
            val globalJs = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_GLOBAL_JS_ENABLED, true)
            val globalPopups = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_GLOBAL_POPUPS, false)
            javaScriptEnabled = if (site.blockJs == 1) false else globalJs
            javaScriptCanOpenWindowsAutomatically = true
            loadsImagesAutomatically = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_LOAD_IMAGES, true)
            textZoom = textZoomCache
            userAgentString = UserAgentManager.resolveFor(this@YueBrowserActivity, tab.url, tab.desktopMode)
            useWideViewPort = tab.desktopMode
            loadWithOverviewMode = tab.desktopMode
            layoutAlgorithm = if (tab.desktopMode) WebSettings.LayoutAlgorithm.NORMAL else WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
        }
        wv.setInitialScale(0)
        wv.clearCache(false)

        // Rewrite mobile/desktop subdomains smoothly (like Chrome/Brave/Via) & bypass stale cached HTML
        val targetUrl = rewriteUrlForDesktopMode(tab.url, tab.desktopMode)
        tab.url = targetUrl
        YueUserscriptEngine.clearTabTelemetry(tab.id)
        YueUserscriptEngine.syncWebViewDocumentStartScripts(this, wv, tab, isIncognito)
        seenUserscriptGen = YueUserscriptEngine.currentGeneration()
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
        tabManager.activeTab()?.let {
            tabManager.captureThumbnail(it)
            if (!isIncognito && !it.isNtp) {
                vn.tp.yue.data.YueTabThumbStore.saveThumb(this, vn.tp.yue.data.YueTabThumbStore.keyFor(it.url, it.id), it.thumbnail, false)
            }
        }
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

    private fun promptInstallUserscriptInBrowser(url: String, transientPopupTab: TabManager.BrowserTab? = null) {
        YueUserscriptsActivity.promptInstallFromUrl(this, url, activityScope, palette) {
            for (t in tabManager.tabs) {
                val twv = t.webView ?: continue
                YueUserscriptEngine.syncWebViewDocumentStartScripts(this, twv, t, isIncognito)
            }
            seenUserscriptGen = YueUserscriptEngine.currentGeneration()
            val cur = tabManager.activeTab()
            if (cur != null && !cur.isNtp && !isIncognito &&
                YueUserscriptEngine.matchingScripts(this, cur.url).isNotEmpty()
            ) {
                YueDialogs.showConfirm(
                    ctx = this,
                    title = getString(R.string.extensions_title),
                    message = getString(R.string.extensions_reload_hint),
                    positiveText = getString(R.string.reload),
                    negativeText = getString(R.string.cancel),
                    iconPath = YueIcons.RELOAD,
                    palette = palette,
                    onPositive = {
                        cur.webView?.let { wv ->
                            YueUserscriptEngine.clearTabTelemetry(cur.id)
                            YueUserscriptEngine.syncWebViewDocumentStartScripts(this, wv, cur, isIncognito)
                            wv.reload()
                        }
                    }
                )
            }
        }
        if (transientPopupTab != null) {
            closeTransientEmptyPopupTab(transientPopupTab)
        }
    }

    private fun openBottomMenu() {
        val tab = tabManager.activeTab() ?: return
        val bookmarked = !tab.isNtp && YuePrefsClient.isBookmarked(this, tab.url)
        val bgOn = YuePrefsClient.getBool(this, YuePrefsClient.KEY_BG_PLAY, true)
        val activeExtCount = if (isIncognito || tab.isNtp) 0 else YueUserscriptEngine.matchingScripts(this, tab.url).size
        val installedExtCount = YuePrefsClient.loadUserscripts(this).size
        YueSheets.showBottomMenu(
            this,
            palette,
            YueSheets.MenuActions(
                canGoBack = !tab.isNtp && (tab.webView?.canGoBack() == true),
                canGoForward = !tab.isNtp && (tab.webView?.canGoForward() == true),
                isBookmarked = bookmarked,
                desktopMode = tab.desktopMode,
                bgPlayEnabled = bgOn,
                translateActive = tab.translateActive && !tab.translateShowOriginal,
                shieldsEnabled = ShieldsManager.isShieldsActiveFor(this, tab.url),
                mediaCount = getActiveTabMediaCount(tab),
                blockedCount = getActiveTabBlockedCount(tab),
                activeExtensionsCount = activeExtCount,
                installedExtensionsCount = installedExtCount,
                currentTabId = tab.id,
                currentUrl = if (tab.isNtp) "" else tab.url,
                closedTabTitle = lastClosedTab?.title?.takeIf { it.isNotBlank() },
                onRequestSiteHint = { onHint ->
                    val wv = tab.webView
                    if (!tab.isNtp && wv != null) {
                        wv.evaluateJavascript(vn.tp.yue.ui.YueSiteCardHints.PROBE_JS) { raw ->
                            onHint(
                                vn.tp.yue.ui.YueSiteCardHints.chooseHint(
                                    probeRaw = raw,
                                    onWebPage = true,
                                    translated = tab.translateActive && !tab.translateShowOriginal,
                                    targetLang = YueTranslator.defaultTargetLang(this),
                                    closedTitle = lastClosedTab?.title
                                )
                            )
                        }
                    } else {
                        onHint(
                            vn.tp.yue.ui.YueSiteCardHints.chooseHint(
                                probeRaw = null,
                                onWebPage = false,
                                translated = false,
                                targetLang = YueTranslator.defaultTargetLang(this),
                                closedTitle = lastClosedTab?.title
                            )
                        )
                    }
                },
                onReopenClosedTab = {
                    lastClosedTab?.let { snap ->
                        lastClosedTab = null
                        val restored = tabManager.createTab(snap.url, snap.title, makeActive = true)
                        restored.manualDesktopOverride = snap.desktopMode
                        attachAndLoadTab(restored, snap.url)
                        refreshUi()
                        persistTabsAsync()
                    }
                },
                onOpenOfflinePages = {
                    vn.tp.yue.data.YueOfflinePages.showSavedList(this, palette) { file ->
                        val fileUrl = "file://${file.absolutePath}"
                        if (vn.tp.yue.data.YueOfflinePages.isOfflineUrl(this, fileUrl)) {
                            val t = tabManager.activeTab() ?: tabManager.createTab("yue://newtab", makeActive = true)
                            val wv = t.webView ?: ensureWebView(t)
                            wv.settings.allowFileAccess = true
                            t.url = fileUrl
                            wv.loadUrl(fileUrl)
                            refreshUi()
                        }
                    }
                },
                onBack = { handleToolbarBack() },
                onForward = { tab.webView?.goForward() },
                onReload = { if (!tab.isNtp) reloadActiveTabWithFreshUa() },
                onNewTab = { openNewTab("yue://newtab") },
                onIncognito = { switchIncognitoWindow() },
                onBookmarkToggle = {
                    if (!tab.isNtp) {
                        val added = YuePrefsClient.toggleBookmark(this, tab.url, tab.title.ifBlank { tab.url })
                        YueToast.show(this, getString(if (added) R.string.bookmark_added else R.string.bookmark_removed), YueToast.Kind.SUCCESS)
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
                        incognito = isIncognito,
                        onOpenSettings = { openSettingsPage(YueSettingsActivity.PAGE_KEY_BROWSING) }
                    ) { reloadActiveTabWithFreshUa() }
                },
                onDesktopToggle = {
                    tab.desktopMode = !tab.desktopMode
                    tab.manualDesktopOverride = tab.desktopMode
                    reloadActiveTabWithFreshUa()
                    YueToast.show(this, "${getString(R.string.desktop_site)}: ${getString(if (tab.desktopMode) R.string.status_on else R.string.status_off)}")
                },
                onTranslate = { startPageTranslation() },
                onFindInPage = {
                    tab.findActive = true
                    toolbarHost.resetScrollVisibility()
                    findBar.visibility = View.VISIBLE
                    vn.tp.yue.ui.YueMotion.barIn(findBar, fromTop = true)
                    syncBrowserFrameMargins()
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
                    YueToast.show(this, "${getString(R.string.background_play)}: ${getString(if (next) R.string.status_on else R.string.status_off)}")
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
                onReadLater = { saveForLater() },
                onBookmarkOptions = { showBookmarkOptions() },
                onExportSheet = { openExportSheet() },
                onTextZoom = { openTextZoomSheet() },
                onExtensions = {
                    if (tab.isNtp || isIncognito) {
                        prepareForInternalActivity()
                        startActivity(Intent(this, YueUserscriptsActivity::class.java))
                    } else {
                        YueSheets.showExtensionsQuickSheet(
                            act = this,
                            palette = palette,
                            pageUrl = tab.url,
                            tabId = tab.id,
                            onInvokeMenuCommand = { cmdId ->
                                YueUserscriptEngine.invokeMenuCommand(tab.webView, cmdId)
                            },
                            onReloadPage = {
                                tab.webView?.let { wv ->
                                    YueUserscriptEngine.clearTabTelemetry(tab.id)
                                    YueUserscriptEngine.syncWebViewDocumentStartScripts(this, wv, tab, isIncognito)
                                    seenUserscriptGen = YueUserscriptEngine.currentGeneration()
                                    wv.reload()
                                }
                            },
                            onOpenDetail = { entry ->
                                openExtensionDetailFor(entry, tab.id)
                            },
                            onOpenManager = {
                                prepareForInternalActivity()
                                startActivity(Intent(this, YueUserscriptsActivity::class.java).apply {
                                    putExtra(YueUserscriptsActivity.EXTRA_ACTIVE_URL, tab.url)
                                    putExtra(YueUserscriptsActivity.EXTRA_ACTIVE_TAB_ID, tab.id)
                                })
                            },
                            onOpenStore = {
                                prepareForInternalActivity()
                                startActivity(Intent(this, YueExtensionsStoreActivity::class.java))
                            }
                        )
                    }
                },
                onInvokeMenuCommand = { cmdId ->
                    YueUserscriptEngine.invokeMenuCommand(tab.webView, cmdId)
                },
                onAiAssistant = { openAiAssistant() },
                onOpenExtensionDetail = { entry ->
                    openExtensionDetailFor(entry, tab.id)
                },
                onWebConsole = { toggleWebConsole() }
            )
        )
    }

    private fun openExtensionDetailFor(entry: YuePrefsClient.UserscriptEntry, tabId: Int) {
        val st = YueUserscriptEngine.getTabStatuses(tabId)[entry.id]
        prepareForInternalActivity()
        startActivity(Intent(this, vn.tp.yue.userscripts.YueExtensionDetailActivity::class.java).apply {
            putExtra(vn.tp.yue.userscripts.YueExtensionDetailActivity.EXTRA_NAME, entry.name)
            putExtra(vn.tp.yue.userscripts.YueExtensionDetailActivity.EXTRA_VERSION, entry.version)
            putExtra(vn.tp.yue.userscripts.YueExtensionDetailActivity.EXTRA_DESCRIPTION, entry.description)
            putExtra(vn.tp.yue.userscripts.YueExtensionDetailActivity.EXTRA_AUTHOR, entry.author)
            putExtra(vn.tp.yue.userscripts.YueExtensionDetailActivity.EXTRA_CODE_URL, entry.sourceUrl)
            putExtra(vn.tp.yue.userscripts.YueExtensionDetailActivity.EXTRA_INSTALLED_ID, entry.id)
            if (st != null && !st.ok && st.errorMessage.isNotBlank()) {
                putExtra(vn.tp.yue.userscripts.YueExtensionDetailActivity.EXTRA_LAST_ERROR, st.errorMessage)
            }
        })
    }

    private fun openSourceViewer() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (tab.isNtp || wv == null) {
            YueToast.show(this, getString(R.string.source_empty))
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
        startActivityForResult(
            Intent(this, YueVoiceSearchActivity::class.java).putExtra(YueVoiceSearchActivity.EXTRA_INCOGNITO, isIncognito),
            REQ_VOICE
        )
    }

    private fun openSettings() {
        openSettingsPage(null)
    }

    private fun openSettingsPage(pageKey: String?) {
        prepareForInternalActivity()
        startActivityForResult(YueSettingsActivity.createIntent(this, pageKey, tabManager.tabs.size), REQ_SETTINGS)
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

    private fun effectiveLayoutPreset(): BrowserLayoutPreset {
        val chosen = BrowserLayoutPreset.fromId(
            YuePrefsClient.getInt(this, YuePrefsClient.KEY_LAYOUT_PRESET, BrowserLayoutPreset.DEFAULT.id)
        )
        if (YueTheme.isWideScreen(this) && YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_TABLET_UI, true)) {
            return BrowserLayoutPreset.VIVALDI_TABS
        }
        return chosen
    }

    private fun resolveDesktopMode(siteRememberDesktop: Int, manualOverride: Boolean?): Boolean {
        if (manualOverride != null) return manualOverride
        return when (siteRememberDesktop) {
            1 -> true
            2 -> false
            else -> (YuePrefsClient.getBool(this, YuePrefsClient.KEY_GLOBAL_DESKTOP_DEFAULT, false)
                || (YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_DESKTOP_WIDE, true) && YueTheme.isLargeDevice(this)))
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::toolbarHost.isInitialized) {
            val nextBase = YueTheme.resolve(this, isIncognito, newConfig.uiMode)
            val nextPreset = effectiveLayoutPreset()
            if (nextBase != basePalette || nextPreset != currentPreset) {
                applyLiveAppearance(newConfig.uiMode)
            }
        }
        if (::tabManager.isInitialized) {
            val active = tabManager.activeTab()
            if (active != null && active.isNtp) {
                refreshUi()
            } else if (active != null) {
                if (active.manualDesktopOverride == null && active.url.startsWith("http") &&
                    // Rotating for a fullscreen video (or PiP) must not reload the page into desktop mode:
                    // the reload would end the fullscreen video.
                    activeCustomView == null && !isInPictureInPictureMode
                ) {
                    val host = YueNative.nativeExtractHost(active.url)
                    val site = if (host.isNotEmpty()) YuePrefsClient.getSiteSetting(this, host) else YuePrefsClient.SiteSetting()
                    val nextDesktop = resolveDesktopMode(site.rememberDesktop, null)
                    if (nextDesktop != active.desktopMode) {
                        active.desktopMode = nextDesktop
                        reloadActiveTabWithFreshUa()
                    }
                }
                refreshUi()
                active.webView?.post {
                    if (!isDestroyed && active.id == tabManager.activeTab()?.id) {
                        syncBrowserFrameMargins()
                        active.webView?.requestLayout()
                        active.webView?.invalidate()
                    }
                }
            }
            if (::tabSwitcher.isInitialized && tabSwitcher.visibility == View.VISIBLE) {
                tabSwitcher.show(palette, tabManager.tabs, tabManager.activeIndex)
            }
        }
    }

    private fun computeEffectivePalette(): YueTheme.Palette {
        val active = if (::tabManager.isInitialized) tabManager.activeTab() else null
        val isLiquidGlass = !isIncognito && vn.tp.yue.ui.YueThemeEngine.activeSkin(this)?.honorLiquidGlass == true
        return if (!isIncognito && !isLiquidGlass && dynamicTabColorCache && active != null && !active.isNtp) {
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
        translateIcBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.TRANSLATE, palette.accent, 18f))
        translateStatusTv.setTextColor(palette.textPrimary)
        translateLangBtn.setTextColor(palette.accent)
        translateLangBtn.background = YueTheme.ripple(this, palette.accentSoft, 12f, palette.isDark)
        translateToggleBtn.setTextColor(palette.textPrimary)
        translateToggleBtn.background = YueTheme.ripple(this, palette.pillBg, 12f, palette.isDark)
        translateOptsBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.SLIDERS, palette.textSecondary, 16.5f))
        translateOptsBtn.background = YueTheme.ripple(this, Color.TRANSPARENT, 18f, palette.isDark)
        translateCloseBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.CLOSE, palette.textSecondary, 17f))
        translateCloseBtn.background = YueTheme.ripple(this, Color.TRANSPARENT, 18f, palette.isDark)
        if (!vn.tp.yue.ui.HonorLiquidGlassCompat.applyGlassIfActive(this, findBar, palette.surface, palette.isDark, 0f, vn.tp.yue.ui.HonorLiquidGlassCompat.GlassStyle.FROST)) {
            findBar.background = YueTheme.rounded(palette.surface, 0f, this, palette.divider, 0.8f)
        }
        if (!vn.tp.yue.ui.HonorLiquidGlassCompat.applyGlassIfActive(this, translateBar, palette.surface, palette.isDark, 0f, vn.tp.yue.ui.HonorLiquidGlassCompat.GlassStyle.FROST)) {
            translateBar.background = YueTheme.rounded(palette.surface, 0f, this, palette.divider, 0.8f)
        }
        findInput.setTextColor(palette.textPrimary)
        findInput.setHintTextColor(palette.textSecondary)
        findCountTv.setTextColor(palette.textSecondary)
        findPrevBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.CHEVRON_UP, palette.textPrimary, 18f))
        findPrevBtn.background = YueTheme.ripple(this, Color.TRANSPARENT, 19f, palette.isDark)
        findNextBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.CHEVRON_DOWN, palette.textPrimary, 18f))
        findNextBtn.background = YueTheme.ripple(this, Color.TRANSPARENT, 19f, palette.isDark)
        findCloseBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.CLOSE, palette.textPrimary, 18f))
        findCloseBtn.background = YueTheme.ripple(this, Color.TRANSPARENT, 19f, palette.isDark)
        refreshErrorOverlayPalette()
        applyAiFloatingFabPalette()
        if (::fullscreenVideoContainer.isInitialized) {
            fullscreenVideoContainer.applyPalette(palette)
        }
        if (::eqDrawer.isInitialized) {
            eqDrawer.applyPalette(palette)
        }
        if (::inlineVideoCapsule.isInitialized) {
            applyInlineCapsulePalette()
        }
        toolbarHost.rebuild(this, currentPreset, palette)
        toolbarHost.onScrollHiddenChanged = { hidden ->
            scrollHideCooldownUntilMs = android.os.SystemClock.uptimeMillis() + 300L
            syncBrowserFrameMargins(animate = true)
            tabManager.activeTab()?.webView?.evaluateJavascript(
                vn.tp.yue.ui.YuePageBottomFit.liftJs(lift = !hidden, ms = 180L), null
            )
        }
        toolbarHost.resetScrollVisibility()
    }

    private fun dnsProviderSummary(): String = when (YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_PROVIDER, "auto")) {
        "google" -> "Google"
        "adguard" -> "AdGuard"
        "quad9" -> "Quad9"
        "opendns" -> "OpenDNS"
        "cleanbrowsing" -> "CleanBrowsing"
        "custom" -> getString(R.string.dns_custom_short)
        else -> "Cloudflare"
    }

    private fun applyLiveAppearance(overrideUiMode: Int? = null) {
        basePalette = YueTheme.resolve(this, isIncognito, overrideUiMode)
        currentPreset = effectiveLayoutPreset()
        toolbarHost.resetScrollVisibility()
        if (::swipeRefresh.isInitialized) {
            swipeRefresh.animate().cancel()
            swipeRefresh.alpha = 1f
            swipeRefresh.translationX = 0f
            swipeRefresh.scaleX = 1f
            swipeRefresh.scaleY = 1f
        }
        applyResolvedPalette(computeEffectivePalette())
        if (Build.VERSION.SDK_INT >= 33) {
            val forceDarkWeb = YuePrefsClient.getBool(this, YuePrefsClient.KEY_FORCE_DARK_WEB, true)
            for (t in tabManager.tabs) {
                t.webView?.settings?.isAlgorithmicDarkeningAllowed = basePalette.isDark && forceDarkWeb
            }
        }
        refreshUi()
        refreshAiFloatingFabVisibility()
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
                val closeOpenTabs = data?.getBooleanExtra(YueSettingsActivity.EXTRA_CLOSE_OPEN_TABS, false) == true
                if (closeOpenTabs) {
                    tabManager.closeAllTabs { onBeforeWebViewDestroy(it) }
                    tabManager.createTab("yue://newtab", makeActive = true)
                    refreshUi()
                    persistTabsAsync()
                }
                val newLang = YueLocaleHelper.activeLanguageCode(this)
                if (newLang != activeLanguageCode) {
                    recreate() // Recreate ONLY when app language actually changed!
                } else {
                    refreshRuntimeSettingCaches()
        refreshAiFloatingFabVisibility()
                    applyLiveAppearance()
                    val active = tabManager.activeTab()
                    if (active != null && active.manualDesktopOverride == null && active.url.startsWith("http")) {
                        val host = YueNative.nativeExtractHost(active.url)
                        val site = if (host.isNotEmpty()) YuePrefsClient.getSiteSetting(this, host) else YuePrefsClient.SiteSetting()
                        val nextDesktop = resolveDesktopMode(site.rememberDesktop, null)
                        if (nextDesktop != active.desktopMode) {
                            active.desktopMode = nextDesktop
                            reloadActiveTabWithFreshUa()
                        }
                    }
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
                        tab.url.startsWith("https://", ignoreCase = true) &&
                        YuePasswordVault.hostsMatchForCredential(tab.url, entry.host)
                    ) {
                        fillCredentialWithDomainGuard(wv, tab.url, entry)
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
            YueToast.show(this, getString(R.string.copied), YueToast.Kind.SUCCESS)
        }
    }

    // Android 12 and older (13+ uses the predictive back callback from setupPredictiveBack)
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isPageLevelBack()) {
            pageSwipe.start(true)
            pageSwipe.commit { performInAppBack() }
            return
        }
        if (!performInAppBack()) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    /** Where the toolbar Home button goes: the user's homepage, or Yue's new tab page. */
    private fun homeDestination(): String {
        val url = homepageUrlCache
        return if (url.startsWith("https://") || url.startsWith("http://")) url else "yue://newtab"
    }

    private fun applyKeepScreenOn() {
        if (keepScreenOnCache) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else if (fullscreenVideoContainer.visibility != View.VISIBLE) {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /**
     * Volume keys page through the article (reading mode), like dedicated reader apps.
     * Skipped while audio is playing (the keys must stay volume controls), in fullscreen
     * video, and on Yue's own new tab page.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (volumeKeyScrollCache && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP)) {
            val tab = tabManager.activeTab()
            val wv = tab?.webView
            val audio = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager
            val usable = wv != null && wv.isShown && !tab.url.startsWith("yue://") &&
                fullscreenVideoContainer.visibility != View.VISIBLE &&
                audio?.isMusicActive != true
            if (usable) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val dir = if (code == KeyEvent.KEYCODE_VOLUME_DOWN) 1 else -1
                    if (wv!!.settings.javaScriptEnabled) {
                        wv.evaluateJavascript(
                            "window.scrollBy({top:$dir*Math.round(window.innerHeight*0.85),behavior:'smooth'})",
                            null
                        )
                    } else if (dir > 0) wv.pageDown(false) else wv.pageUp(false)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun refreshRuntimeSettingCaches() {
        bgPlayEnabledCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_BG_PLAY, true)
        autoPipEnabledCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_PIP, true)
        pipPreferBgAudioCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_PIP_PREFER_BG_AUDIO, false)
        autoHideToolbarCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_HIDE_TOOLBAR, true)
        pullToRefreshCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_PULL_TO_REFRESH, true)
        openNewTabOnBlankCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_OPEN_NEW_TAB_ON_BLANK, true)
        edgeGesturesCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_EDGE_GESTURES, true)
        smoothFlingCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_SMOOTH_FLING, true)
        homepageUrlCache = YuePrefsClient.getString(this, YuePrefsClient.KEY_HOMEPAGE_URL, "").trim()
        blockAutoplayCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_BLOCK_AUTOPLAY, false)
        forceZoomCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_FORCE_ZOOM, false)
        keepScreenOnCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_KEEP_SCREEN_ON, false)
        volumeKeyScrollCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_VOLUME_KEY_SCROLL, false)
        textZoomCache = YuePrefsClient.getInt(this, YuePrefsClient.KEY_TEXT_ZOOM, 100).coerceIn(50, 200)
        videoGesturesCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_VIDEO_GESTURES, true)
        fsAutoRotateCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_FS_AUTO_ROTATE, true)
        dynamicTabColorCache = YuePrefsClient.getBool(this, YuePrefsClient.KEY_DYNAMIC_TAB_COLOR, true)
        fullscreenVideoContainer.gesturesEnabled = videoGesturesCache
        applyKeepScreenOn()
        for (t in tabManager.tabs) {
            t.webView?.settings?.textZoom = textZoomCache
            t.webView?.settings?.mediaPlaybackRequiresUserGesture = blockAutoplayCache
            if (Build.VERSION.SDK_INT >= 26) {
                t.webView?.importantForAutofill = resolveWebViewAutofillImportance()
            }
        }
        if (!autoHideToolbarCache) toolbarHost.resetScrollVisibility()
        syncBrowserFrameMargins()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_WEB_PERM) {
            val ok = pendingRuntimePermsOk
            val deny = pendingRuntimePermsDeny
            pendingRuntimePermsOk = null
            pendingRuntimePermsDeny = null
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                ok?.invoke()
            } else {
                deny?.invoke()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        launchingInternalActivity = false
        vn.tp.yue.ui.HonorLiquidGlassCompat.attachFrameMonitor(this)
        YueNetBypass.sync(this, incognito = isIncognito)
        val curGen = YuePrefsClient.getLong(this, YuePrefsClient.KEY_SHIELDS_GENERATION, 0L)
        if (seenShieldsGen < 0L) {
        seenShieldsGen = curGen
        } else if (curGen != seenShieldsGen) {
            seenShieldsGen = curGen
            activityScope.launch(Dispatchers.IO) {
                ShieldsManager.reloadAllEnginesSync(this@YueBrowserActivity)
            }
        }
        val curUsGen = YueUserscriptEngine.currentGeneration()
        if (!isIncognito && curUsGen != seenUserscriptGen) {
            seenUserscriptGen = curUsGen
            for (t in tabManager.tabs) {
                val twv = t.webView ?: continue
                YueUserscriptEngine.syncWebViewDocumentStartScripts(this, twv, t, isIncognito)
            }
            val curTab = tabManager.activeTab()
            if (curTab != null && !curTab.isNtp && YueUserscriptEngine.matchingScripts(this, curTab.url).isNotEmpty()) {
                YueToast.show(this, getString(R.string.extensions_reload_hint))
            }
        }
        refreshRuntimeSettingCaches()
        refreshAiFloatingFabVisibility()
        if (!isIncognito && ::toolbarHost.isInitialized) {
            val liveBase = YueTheme.resolve(this, false)
            if (liveBase != basePalette) {
                applyLiveAppearance()
            } else {
                syncActiveTabPalette()
                refreshToolbarOnly()
            }
        }
        tabManager.ensureTimersResumed()
        val activeTab = tabManager.activeTab()
        if (activeTab != null && !activeTab.isNtp && activeTab.url.isNotEmpty() &&
            (activeTab.needsRendererReload || activeTab.webView == null)
        ) {
            activeTab.needsRendererReload = false
            attachAndLoadTab(activeTab, activeTab.url)
            refreshUi()
        } else {
            val activeWv = activeTab?.webView
            if (activeWv != null) {
                activeWv.onResume()
                activeWv.resumeTimers()
                activeWv.visibility = View.VISIBLE
                activeWv.invalidate()
                val bgDurationMs = if (lastBackgroundedAtMs > 0L) {
                    android.os.SystemClock.elapsedRealtime() - lastBackgroundedAtMs
                } else 0L
                if (bgDurationMs >= 20_000L && !activeTab.isNtp && activeTab.url.isNotEmpty()) {
                    // Kick Chromium's GPU compositor to re-rasterize after long backgrounding and verify renderer liveness.
                    activeWv.post {
                        if (activeWv.isAttachedToWindow) {
                            activeWv.scrollBy(0, 1)
                            activeWv.scrollBy(0, -1)
                            activeWv.invalidate()
                        }
                    }
                    val expectTabId = activeTab.id
                    val expectUrl = activeTab.url
                    activeWv.evaluateJavascript(
                        "(function(){try{if(!document.documentElement)return 'dead';window.requestAnimationFrame(function(){});return 'ok';}catch(_){return 'dead';}})();"
                    ) { res ->
                        if ((res == null || res == "null" || res.contains("dead")) &&
                            !isFinishing && !isDestroyed &&
                            tabManager.activeTab()?.id == expectTabId
                        ) {
                            tabManager.destroyTabWebView(activeTab) { onBeforeWebViewDestroy(it) }
                            attachAndLoadTab(activeTab, expectUrl)
                            refreshUi()
                        }
                    }
                }
            }
            val curWv = tabManager.activeTab()?.webView
            bgMediaController.sendControl(curWv, "ENTER_FG")
            if (!isInPictureInPictureMode) {
                applyPipChromeVisibility(inPip = false)
            if (activeCustomView != null) {
                applyImmersiveFullscreenBars(true)
            }
                bgMediaController.sendControl(curWv, "FS_PIP", "{active:false,resume:false}")
            }
        }
        lastBackgroundedAtMs = 0L
        if (tabManager.activeTab()?.isNtp == true) {
            refreshUi()
        }
        lastPipParamsKey = ""
        updateBrowserPipParams(tabManager.activeTab()?.isMediaPlaying == true)
    }

    private fun saveReadingPosition(tab: TabManager.BrowserTab) {
        if (isIncognito || tab.isNtp || !tab.url.startsWith("http")) return
        val wv = tab.webView ?: return
        val url = tab.url
        wv.evaluateJavascript(
            "(function(){var se=document.scrollingElement||document.documentElement;var m=se.scrollHeight-window.innerHeight;return m>200?Math.round(((window.scrollY||se.scrollTop||0)/m)*1000):-1;})()"
        ) { raw ->
            val p = raw?.trim()?.toIntOrNull() ?: -1
            if (p >= 0) vn.tp.yue.data.YueReadingPositions.save(this, url, p)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val am = getSystemService(ACTIVITY_SERVICE) as? android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val normalCap = YueMemoryGuard.normalLiveTabs(mi.totalMem, am?.isLowRamDevice == true, am?.memoryClass ?: 128)
        val budget = memoryGuard.onTrim(level, normalCap, System.currentTimeMillis())
        tabManager.hibernateExcessBackgroundTabs(budget) { onBeforeWebViewDestroy(it) }
        if (YueMemoryGuard.shouldDropThumbnails(level)) {
            val activeId = tabManager.activeTab()?.id
            for (t in tabManager.tabs) if (t.id != activeId) t.thumbnail = null
        }
    }

    override fun onPause() {
        super.onPause()
        isActivityResumed = false
        tabManager.activeTab()?.let { saveReadingPosition(it) }
        vn.tp.yue.ui.HonorLiquidGlassCompat.detachFrameMonitor(this)
        ShieldsManager.flushPendingStatsSync(this)
        // Gesture-bar quick-switch / Recents / split-screen can bypass onUserLeaveHint():
        // ALWAYS arm background playback + MediaSession right here on onPause() (unless navigating inside Yue)!
        if (!launchingInternalActivity && !isFinishing && !isChangingConfigurations && bgPlayEnabledCache && !isInPictureInPictureMode) {
            val mediaTab = tabManager.tabs.firstOrNull { it.isMediaProtected() } ?: tabManager.activeTab()
            bgMediaController.onAppEnteringBackground(mediaTab)
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !launchingInternalActivity) {
            lastBackgroundedAtMs = android.os.SystemClock.elapsedRealtime()
        }
        val keepAlive = bgPlayEnabledCache && (tabManager.hasAnyMediaPlaying() || MediaPlaybackService.isSessionActiveInProcess())
        tabManager.pauseAllNonMediaWebViews(freezeTimersIfIdle = !keepAlive && !isInPictureInPictureMode)
        if (keepAlive && !isInPictureInPictureMode && !isChangingConfigurations) {
            val mediaTab = tabManager.tabs.firstOrNull { it.isMediaProtected() } ?: tabManager.activeTab()
            bgMediaController.sendControl(mediaTab?.webView, "ENTER_BG_WINDOW")
        }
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
            if (!fromAuto) YueToast.show(this, getString(R.string.pip_no_video))
            return false
        }
        val params = PipController.buildParams(
            this,
            pipVideoW,
            pipVideoH,
            tab.isMediaPlaying || tab.isVideoProtected(),
            autoEnter = autoPipEnabledCache,
            forCinema = false,
            preferBgAudio = pipPreferBgAudioCache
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
            if (activeCustomView != null) {
                applyImmersiveFullscreenBars(true)
            }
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
            if (!autoHideToolbarCache) toolbarHost.resetScrollVisibility()
        syncBrowserFrameMargins()
        }
        refreshAiFloatingFabVisibility()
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
            if (activeCustomView != null) {
                applyImmersiveFullscreenBars(true)
            }
            // When the user closes the PiP window (X), the activity stays stopped instead of resuming:
            // pause playback cleanly so audio does not keep running in the background.
            rootStack.postDelayed({
                if (!isDestroyed && !isChangingConfigurations && !isInPictureInPictureMode && !isActivityResumed) {
                    bgMediaController.sendControl(tabManager.activeTab()?.webView, "PAUSE", "stop")
                    MediaPlaybackService.stopCleanly(this)
                }
            }, 450L)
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
        val key = "$pipVideoW:$pipVideoH:$playing:$allowAutoEnter:$pipPreferBgAudioCache"
        if (key == lastPipParamsKey) return
        lastPipParamsKey = key
        val params = PipController.buildParams(
            this, pipVideoW, pipVideoH, playing,
            autoEnter = allowAutoEnter, forCinema = false, preferBgAudio = pipPreferBgAudioCache
        ) ?: return
        try {
            setPictureInPictureParams(params)
        } catch (_: RuntimeException) {
        }
    }

    override fun onDestroy() {
        vn.tp.yue.ui.HonorLiquidGlassCompat.detachFrameMonitor(this)
        backReg?.release()
        MediaPlaybackService.commandListener = null
        try { unregisterReceiver(browserPipReceiver) } catch (_: RuntimeException) {}
        if (!isChangingConfigurations && (!isIncognito || MediaPlaybackService.localSessionActive)) {
            MediaPlaybackService.stopCleanly(this)
        }
        if (!isIncognito) {
            YueUserscriptEngine.openTabCallback = null
            if (!isChangingConfigurations) {
                val exitClear = YuePrefsClient.getInt(this, YuePrefsClient.KEY_CLEAR_ON_EXIT, 0)
                if (exitClear == 1 || exitClear == 3) {
                    YuePrefsClient.clearHistory(this)
                }
                if (exitClear == 2 || exitClear == 3) {
                    YuePrefsClient.putBool(this, YuePrefsClient.KEY_EXIT_CLEAR_DIRTY, true)
                    val appCtx = applicationContext
                    runCatching {
                        CookieManager.getInstance().removeAllCookies {
                            CookieManager.getInstance().flush()
                            YuePrefsClient.putBool(appCtx, YuePrefsClient.KEY_EXIT_CLEAR_DIRTY, false)
                        }
                        android.webkit.WebStorage.getInstance().deleteAllData()
                        tabManager.activeTab()?.webView?.clearCache(true)
                    }
                    Thread({
                        runCatching { appCtx.cacheDir?.deleteRecursively() }
                    }, "YueExitCacheClear").start()
                }
            }
        }
        activityScope.cancel()
        tabManager.closeAllTabs { onBeforeWebViewDestroy(it) }
        super.onDestroy()
    }

    // Wired Phase 3-6 hooks
    protected open fun onWebViewAttached(wv: WebView, tab: TabManager.BrowserTab) {
        if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(
                    wv,
                    YuePageGuard.wrap("window.__yueInitBgPlay=${bgPlayEnabledCache};\n$playerGuardJs"),
                    setOf("*")
                )
            } catch (_: RuntimeException) {
            }
        }
        bgMediaController.attachToWebView(wv, tab)
        xhrBridge.attachToWebView(wv, tab)
        installDocumentStartShields(wv)
        installYouTubeAdShield(wv)
        YueUserscriptEngine.syncWebViewDocumentStartScripts(this, wv, tab, isIncognito)
        if (!isIncognito && isYuePasswordCaptureEnabled() &&
            pwdBridgeJs.isNotEmpty() &&
            androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            try {
                // Use OriginMatcher "*" (note: "https://*" throws IllegalArgumentException in androidx.webkit!)
                // HTTPS-only restriction is enforced inside pwd_bridge.js AND onCredentialSubmitted().
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(wv, YuePageGuard.wrap(pwdBridgeJs), setOf("*"))
            } catch (_: RuntimeException) {
            }
        }
        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            val rawName = DownloadCoordinator.resolveSmartFileName(url, contentDisposition, mimeType ?: "", "")
            if (UserscriptAssetStore.isUserscriptUrlCandidate(url, rawName, mimeType ?: "")) {
                promptInstallUserscriptInBrowser(url)
                return@setDownloadListener
            }
            val effMime = vn.tp.yue.downloads.YueFileType.resolveMime(rawName, mimeType)
            promptOrStartDownload(tab, wv, url, rawName, effMime, contentLength, userAgent.orEmpty())
        }
    }

    protected open fun onBeforeWebViewDestroy(tab: TabManager.BrowserTab) {
        vn.tp.yue.userscripts.YueReadingSession.onTabGone(this, tab.id)
        mediaSnifferRegistry.clearTab(tab.id)
        ShieldsManager.clearTabCount(tab.id)
        YueUserscriptEngine.releaseWebViewHandlers(tab.id)
        YueUserscriptEngine.clearTabTelemetry(tab.id)
    }

    protected open fun onInterceptNetworkRequest(tab: TabManager.BrowserTab, request: WebResourceRequest): WebResourceResponse? {
        val uri = request.url ?: return null
        if (uri.encodedPath == "/__yue_shields_init__") {
            val qUrl = uri.getQueryParameter("u") ?: tab.url
            val reqHost = uri.host ?: ""
            val qHost = YueNative.nativeExtractHost(qUrl)
            val safeUrl = if (reqHost.isNotEmpty() && reqHost.equals(qHost, ignoreCase = true)) qUrl else "https://$reqHost/"
            return ShieldsManager.buildCosmeticBundleResponse(this, safeUrl, tab.desktopMode, isIncognito, topUrl = tab.url)
        }
        // Forms never reach shouldOverrideUrlLoading: answer "no content" and the page stays where it is.
        if (request.isForMainFrame && request.method != "GET" && isPlayerGuardUp(tab) &&
            pageHijackReason(tab, uri.toString()) == YuePlayerGuard.Reason.PLAYER
        ) {
            reportPageHijack(
                tab, uri.toString(), YueNavigationLog.Kind.FORM, YuePlayerGuard.Reason.PLAYER,
                newTab = false, canOpen = false
            )
            return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
        }
        val reqUrl = uri.toString()
        val blocked = ShieldsManager.shouldIntercept(this, tab.id, tab.url, request, isIncognito)
        if (blocked != null) return blocked

        if (request.isForMainFrame && request.method == "GET" &&
            (uri.scheme == "http" || uri.scheme == "https") &&
            YueNetBypass.state(this) == YueNetBypass.STATE_ON &&
            YueNetBypass.isSupported()
        ) {
            val host = uri.host.orEmpty()
            if (host.isNotEmpty() && !YueNetBypass.covers(host) &&
                !YueNative.nativeIsLoopbackOrPrivate(reqUrl)
            ) {
                YueBlockCheck.precheckAsync(host) {
                    YueNetBypass.check(host) { isBlocked, _ ->
                        if (isBlocked && !isFinishing && !isDestroyed) {
                            YueNetBypass.add(this, host, wholeSite = true) {
                                if (!isFinishing && !isDestroyed && tabManager.findTabById(tab.id) != null) {
                                    tab.webView?.reload()
                                }
                            }
                        }
                    }
                }
            }
        }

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

    /**
     * Requests a page's service worker makes never reach the tab's WebViewClient, so media
     * fetched that way (some PWAs) was invisible to the sniffer. Credit them to the tab in front.
     */
    private fun installServiceWorkerSniffer() {
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)) return
        runCatching {
            androidx.webkit.ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(
                object : androidx.webkit.ServiceWorkerClientCompat() {
                    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                        val tab = if (::tabManager.isInitialized) tabManager.activeTab() else null
                        if (tab == null || tab.isNtp) return null
                        val url = request.url?.toString() ?: return null
                        var dest = ""
                        var accept = ""
                        request.requestHeaders?.forEach { (k, v) ->
                            if (k.equals("Sec-Fetch-Dest", ignoreCase = true)) dest = v
                            else if (k.equals("Accept", ignoreCase = true)) accept = v
                        }
                        if (dest.equals("image", ignoreCase = true) || accept.startsWith("image/", ignoreCase = true)) return null
                        if (mediaSnifferRegistry.record(tab.id, tab.url, url, dest, accept)) {
                            runOnUiThread { refreshToolbarOnly() }
                        }
                        return null
                    }
                }
            )
        }
    }

    protected open fun onPageNavigationStarted(tab: TabManager.BrowserTab, url: String) {
        lastSpaVideoKey.remove(tab.id)
        lastYtTweakVid.remove(tab.id)
        mediaSnifferRegistry.clearTab(tab.id)
        ShieldsManager.resetTabCount(tab.id)
        YueUserscriptEngine.clearTabTelemetryExceptUrl(tab.id, url)
        tab.webView?.let { YueUserscriptEngine.syncWebViewDocumentStartScripts(this, it, tab, isIncognito) }
        tab.isMediaPlaying = false
        tab.isVideoPlaying = false
        tab.lastVideoPlayingMs = 0L
        toolbarHost.resetScrollVisibility()
        closeTranslateBar(restore = false, tab = tab)
        updateBrowserPipParams(false)
    }

    protected open fun onSpaUrlChanged(tab: TabManager.BrowserTab, url: String) {
        val uri = runCatching { android.net.Uri.parse(url) }.getOrNull()
        val ytVid = uri?.getQueryParameter("v")?.takeIf { it.isNotEmpty() }
        val spaKey = ytVid ?: ((uri?.host ?: "") + (uri?.path ?: url))
        val prevKey = lastSpaVideoKey.put(tab.id, spaKey)
        if (prevKey != null && prevKey != spaKey) {
            mediaSnifferRegistry.clearTab(tab.id)
            bgMediaController.sendControl(tab.webView, "RESET_SNIFF_CACHE")
        }
        val lower = url.lowercase()
        val isWatchRoute = lower.contains("/watch") || lower.contains("/shorts/") || lower.contains("/live/")
        if (!isWatchRoute) {
            tab.isVideoPlaying = false
            tab.lastVideoPlayingMs = 0L
            updateBrowserPipParams(false)
        }
        if (vn.tp.yue.media.YueYoutubeHd.isYoutubePage(url)) {
            if (YuePrefsClient.getBool(this, YuePrefsClient.KEY_YT_SHORTS_TO_WATCH, false)) {
                vn.tp.yue.media.YueYoutubeTweaks.rewriteShortsToWatchUrl(url)?.let { watchUrl ->
                    tab.url = watchUrl
                    tab.webView?.post { tab.webView?.loadUrl(watchUrl) }
                    return
                }
            }
            tab.webView?.postDelayed({
                if (!isFinishing && !isDestroyed && tab.url == url) {
                    tab.webView?.let { wv -> applyYoutubeEnhancements(tab, wv, url) }
                }
            }, 300L)
        }
        if (!isIncognito && tab.sslBypassedHost.isEmpty() && url.startsWith("https://") &&
            isYuePasswordCaptureEnabled()
        ) {
            tab.webView?.postDelayed({
                if (!isFinishing && !isDestroyed && tab.url == url) {
                    tab.webView?.let { maybeOfferAutofill(tab, it, url) }
                }
            }, 350L)
        }
        tab.webView?.postDelayed({
            if (!isFinishing && !isDestroyed && tab.url == url) {
                if (!isIncognito) {
                    YueUserscriptEngine.dispatchSpaUrlChange(tab.webView, url)
                }
                tab.webView?.let { probeTabThemeColor(tab, it, url) }
                bgMediaController.sendControl(tab.webView, "PROBE_MEDIA")
                vn.tp.yue.media.YouTubeExtractor.probeAsync(tab.id, url, mediaSnifferRegistry, this)
                vn.tp.yue.media.XhsExtractor.probeWebView(tab.id, tab.webView, url, mediaSnifferRegistry)
                vn.tp.yue.media.FacebookExtractor.scheduleProbe(tab.id, tab.webView, url, mediaSnifferRegistry) {
                    !isFinishing && !isDestroyed && tab.url == url
                }
            }
        }, 280L)
        tab.webView?.postDelayed({
            if (!isFinishing && !isDestroyed && tab.url == url) {
                bgMediaController.sendControl(tab.webView, "PROBE_MEDIA")
                vn.tp.yue.media.XhsExtractor.probeWebView(tab.id, tab.webView, url, mediaSnifferRegistry)
            }
        }, 1200L)
    }

    protected open fun onPageNavigationFinished(tab: TabManager.BrowserTab, wv: WebView, url: String) {
        bgMediaController.injectFallbackIfNeeded(wv)
        vn.tp.yue.media.YouTubeExtractor.probeAsync(tab.id, url, mediaSnifferRegistry, this)
        vn.tp.yue.media.XhsExtractor.probeWebView(tab.id, wv, url, mediaSnifferRegistry)
        vn.tp.yue.media.FacebookExtractor.scheduleProbe(tab.id, wv, url, mediaSnifferRegistry) {
            !isFinishing && !isDestroyed && tab.url == url
        }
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
                YuePageGuard.wrap("if(!window.__yueShieldsRanAtStart){$shieldsBootstrapJs;if(window.__yueApplyBundle)window.__yueApplyBundle($fallbackJson);}"),
                null
            )
        }
        if (YueNative.nativeExtractHost(url).endsWith("youtube.com")) {
            val on = ShieldsManager.isShieldsActiveFor(this, url)
            wv.evaluateJavascript("if(window.__yueSetYtShields){window.__yueSetYtShields($on);}", null)
        }
        // Insecure password/card field warning on unencrypted http:// pages
        if (YueInsecureField.applies(url)) {
            wv.evaluateJavascript(YueInsecureField.js(activeLanguageCode == YueLocaleHelper.LANG_VI), null)
        }
        // Per-site textZoom, always-translate & reading position restore (normal mode)
        if (!isIncognito && url.startsWith("http")) {
            val siteZoom = vn.tp.yue.data.YueSiteRules.textZoom(this, url)
            if (siteZoom != 100) wv.settings.textZoom = siteZoom
            if (vn.tp.yue.data.YueSiteRules.isAlwaysTranslate(this, url) && !tab.translateActive && tab.id == tabManager.activeTab()?.id) {
                startPageTranslation()
            }
            val savedPermille = vn.tp.yue.data.YueReadingPositions.lookup(this, url)
            if (savedPermille > 0) wv.evaluateJavascript(vn.tp.yue.data.YueReadingPositions.resumeScript(savedPermille), null)
            // Persist bottom-toolbar PageBottomFit for smooth Zen/bottom bars
            val botStrip = toolbarHost.bottomSlot.height
            if (botStrip > 0 && wv.height > 0 && wv.width > 0) {
                wv.evaluateJavascript(vn.tp.yue.ui.YuePageBottomFit.js(botStrip, wv.height, wv.width), null)
            }
            // Adaptive memory polling (Android 14+ friendly) + idle tab hibernation
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastMemPollMs >= YueMemoryGuard.CHECK_MIN_MS) {
                lastMemPollMs = nowMs
                val am = getSystemService(ACTIVITY_SERVICE) as? android.app.ActivityManager
                val mi = android.app.ActivityManager.MemoryInfo()
                am?.getMemoryInfo(mi)
                val normalCap = YueMemoryGuard.normalLiveTabs(mi.totalMem, am?.isLowRamDevice == true, am?.memoryClass ?: 128)
                val lvl = YueMemoryGuard.pressureLevel(mi.availMem, mi.threshold, mi.lowMemory)
                val budget = if (lvl > 0) memoryGuard.onTrim(lvl, normalCap, nowMs) else memoryGuard.effectiveBudget(normalCap, nowMs)
                tabManager.hibernateExcessBackgroundTabs(budget) { onBeforeWebViewDestroy(it) }
                tabManager.hibernateIdleBackgroundTabs(nowMs) { onBeforeWebViewDestroy(it) }
            }
            // Fully hidden toolbar mode shows the draggable edge handle
            if (YuePrefsClient.getInt(this, YuePrefsClient.KEY_TOOLBAR_HIDDEN_MODE, 1) == 2 && ::barsHandle.isInitialized) {
                toolbarHost.bottomSlot.visibility = View.GONE
                toolbarHost.topSlot.visibility = View.GONE
                barsHandle.style(palette, left = YuePrefsClient.getBool(this, YuePrefsClient.KEY_BARS_HANDLE_LEFT, false))
                barsHandle.visibility = View.VISIBLE
                barsHandle.comeIn()
            }
        }
        if (!isIncognito) {
            val legacyNoDocStart = !androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)
            for (sJs in YueUserscriptEngine.buildOversizedOrLegacyFallbackJsList(this, url, legacyNoDocStart)) {
                wv.evaluateJavascript(sJs, null)
            }
        }
        if (UserscriptAssetStore.isUserscriptUrlCandidate(url)) {
            wv.evaluateJavascript(
                "(function(){var t=(document.body&&document.body.innerText)||'';return t.indexOf('==UserScript==')!==-1&&t.indexOf('==/UserScript==')!==-1?'1':'0';})()"
            ) { rawRes ->
                if (rawRes == "\"1\"" && !isFinishing && !isDestroyed) {
                    promptInstallUserscriptInBrowser(url)
                }
            }
        }
        if (!isIncognito && tab.sslBypassedHost.isEmpty() && url.startsWith("https://") &&
            isYuePasswordCaptureEnabled()
        ) {
            if (pwdBridgeJs.isNotEmpty()) {
                wv.evaluateJavascript(pwdBridgeJs, null)
            }
            maybeOfferAutofill(tab, wv, url)
        }
        if (!isIncognito && tab.id == tabManager.activeTab()?.id &&
            YuePrefsClient.getBool(this, YuePrefsClient.KEY_AUTO_TRANSLATE, false)
        ) {
            maybeAutoTranslatePage(tab, wv, url)
        }
        probeTabThemeColor(tab, wv, url)
        wv.evaluateJavascript(PULL_TO_REFRESH_GUARD_JS, null)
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
            if (isFinishing || isDestroyed || tab.id != tabManager.activeTab()?.id || tab.translateActive) return@evaluateJavascript
            val pageLang = decodeEvaluateJsString(raw).trim().lowercase().substringBefore('-')
            if (pageLang.isNotEmpty() && pageLang != targetPrefix) {
                startPageTranslation()
            }
        }
    }

    private fun isYuePasswordCaptureEnabled(): Boolean =
        YuePasswordVault.getAutofillMode(this) != YuePasswordVault.AUTOFILL_THIRD_PARTY_ONLY

    private fun resolveWebViewAutofillImportance(): Int {
        if (isIncognito) return View.IMPORTANT_FOR_AUTOFILL_NO
        return if (YuePasswordVault.getAutofillMode(this) == YuePasswordVault.AUTOFILL_YUE_ONLY) {
            View.IMPORTANT_FOR_AUTOFILL_NO
        } else {
            View.IMPORTANT_FOR_AUTOFILL_YES
        }
    }

    private fun maybeOfferAutofill(tab: TabManager.BrowserTab, wv: WebView, url: String, fromUserFocus: Boolean = false) {
        if (tab.sslBypassedHost.isNotEmpty() || !url.startsWith("https://") || !isYuePasswordCaptureEnabled()) return
        val entries = YuePasswordVault.listEntriesForUrl(this, url)
        if (entries.isEmpty()) return
        val host = YueNative.nativeExtractHost(url)
        val promptKey = "${tab.id}:$host"
        if (!fromUserFocus && promptKey == lastPromptedLoginKey) return
        val jsCheck = if (fromUserFocus) {
            "(function(){return !!(document.querySelector('input[type=\"password\"]')||document.querySelector('input[type=\"email\"],input[autocomplete*=\"user\" i],input[autocomplete*=\"email\" i]'));})()"
        } else {
            "(function(){return !!document.querySelector('input[type=\"password\"]');})()"
        }
        wv.evaluateJavascript(jsCheck) { res ->
            if (res == "true" && !isFinishing && !isDestroyed && tab.id == tabManager.activeTab()?.id) {
                lastPromptedLoginKey = promptKey
                YueDialogs.showActionMenu(
                    ctx = this,
                    title = getString(R.string.passwords_autofill_title, host),
                    iconPath = YueIcons.KEY,
                    palette = palette,
                    items = entries.map { entry ->
                        val label = if (YuePasswordVault.isExactHostMatch(url, entry.host)) entry.username
                        else "${entry.username} (${entry.host})"
                        YueDialogs.MenuItem(label, YueIcons.PERSON) {
                            authenticateAndFillEntry(tab.id, wv, entry)
                        }
                    }
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun authenticateAndFillEntry(tabId: Int, wv: WebView, entry: YuePrefsClient.CredentialEntry) {
        if (Build.VERSION.SDK_INT >= 28 && entry.passwordEnc.startsWith("v3:")) {
            val cipher = YuePasswordVault.prepareBiometricDecryptCipher(entry)
            if (cipher != null) {
                val tab = tabManager.findTabById(tabId)
                val promptBuilder = android.hardware.biometrics.BiometricPrompt.Builder(this)
                    .setTitle(getString(R.string.passwords_autofill_title, entry.host))
                    .setSubtitle(getString(R.string.passwords_unlock_desc))
                if (Build.VERSION.SDK_INT >= 30) {
                    promptBuilder.setAllowedAuthenticators(
                        android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG or
                            android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    )
                } else {
                    promptBuilder.setNegativeButton(getString(R.string.cancel), mainExecutor) { _, _ -> }
                }
                val cancel = android.os.CancellationSignal()
                val ok = runCatching {
                    promptBuilder.build().authenticate(
                        android.hardware.biometrics.BiometricPrompt.CryptoObject(cipher),
                        cancel,
                        mainExecutor,
                        object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                            override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult) {
                                val unlocked = result.cryptoObject?.cipher ?: return
                                if (tab != null && tab.sslBypassedHost.isEmpty() &&
                                    tab.url.startsWith("https://", ignoreCase = true) &&
                                    YuePasswordVault.hostsMatchForCredential(tab.url, entry.host)
                                ) {
                                    fillCredentialWithDomainGuard(wv, tab.url, entry, unlocked)
                                }
                            }
                            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                                YueToast.show(this@YueBrowserActivity, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
                            }
                        }
                    )
                }.isSuccess
                if (ok) return
                YueToast.show(this, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
                return
            }
        }
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        if (km != null && km.isDeviceSecure) {
            val intent = km.createConfirmDeviceCredentialIntent(
                getString(R.string.passwords_autofill_title, entry.host),
                getString(R.string.passwords_unlock_desc)
            )
            if (intent == null) {
                YueToast.show(this, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
                return
            }
            pendingAutofillTabId = tabId
            pendingAutofillEntry = entry
            prepareForInternalActivity()
            try {
                startActivityForResult(intent, REQ_AUTOFILL_AUTH)
            } catch (_: Exception) {
                pendingAutofillEntry = null
                pendingAutofillTabId = -1
                YueToast.show(this, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
            }
            return
        }
        val curUrl = tabManager.findTabById(tabId)?.url.orEmpty()
        fillCredentialWithDomainGuard(wv, curUrl, entry)
    }

    private fun fillCredentialWithDomainGuard(
        wv: WebView,
        pageUrl: String,
        entry: YuePrefsClient.CredentialEntry,
        unlockedCipher: javax.crypto.Cipher? = null
    ) {
        if (YuePasswordVault.isExactHostMatch(pageUrl, entry.host)) {
            fillCredentialIntoWebView(wv, entry, unlockedCipher)
            return
        }
        val curHost = YueNative.nativeExtractHost(pageUrl)
        YueDialogs.showConfirm(
            ctx = this,
            title = getString(R.string.passwords_autofill_title, entry.host),
            message = getString(R.string.passwords_autofill_subdomain_warn, entry.host, curHost),
            positiveText = getString(R.string.ok),
            negativeText = getString(R.string.cancel),
            iconPath = YueIcons.WARN,
            palette = palette,
            onPositive = { fillCredentialIntoWebView(wv, entry, unlockedCipher) }
        )
    }

    private fun fillCredentialIntoWebView(
        wv: WebView,
        entry: YuePrefsClient.CredentialEntry,
        unlockedCipher: javax.crypto.Cipher? = null
    ) {
        val plain = YuePasswordVault.decryptEntry(entry, unlockedCipher)
        if (plain.isEmpty()) return
        val uJson = org.json.JSONObject.quote(entry.username)
        val pJson = org.json.JSONObject.quote(plain)
        wv.evaluateJavascript("if(window.__yueFillLogin){window.__yueFillLogin($uJson,$pJson);}", null)
    }

    private fun canAutoHideCurrentBars(): Boolean = autoHideToolbarCache

    private var lastMarginIsNtp = true

    private fun syncBrowserFrameMargins(@Suppress("UNUSED_PARAMETER") animate: Boolean = false) {
        val lp = swipeRefresh.layoutParams as? FrameLayout.LayoutParams ?: return
        val topH = if (topChromeGroup.visibility == View.VISIBLE) topChromeGroup.height else 0
        val botH = if (toolbarHost.bottomSlot.visibility == View.VISIBLE) toolbarHost.bottomSlot.height else 0
        val isFloatingZen = currentPreset == BrowserLayoutPreset.TICH_PHONG_ZEN
        val activeIsNtp = if (::tabManager.isInitialized) tabManager.activeTab()?.isNtp != false else true
        if (activeIsNtp != lastMarginIsNtp) {
            lastMarginIsNtp = activeIsNtp
            vn.tp.yue.ui.HonorLiquidGlassCompat.notifySceneChanged()
        }
        val isGlass = !isIncognito &&
            activeIsNtp &&
            vn.tp.yue.ui.HonorLiquidGlassCompat.shouldUseLiveBackdrop(this) &&
            vn.tp.yue.ui.YueThemeEngine.activeSkin(this)?.honorLiquidGlass == true
        val hiddenByScroll = toolbarHost.isScrollHidden()
        val wantTop = if (isGlass || hiddenByScroll) 0 else topH
        val wantBot = if (!activeIsNtp || isFloatingZen || isGlass || hiddenByScroll) 0 else botH

        if (swipeRefresh.translationY != 0f) swipeRefresh.translationY = 0f
        if (lp.topMargin != wantTop || lp.bottomMargin != wantBot) {
            lp.topMargin = wantTop
            lp.bottomMargin = wantBot
            swipeRefresh.layoutParams = lp
        }
        ntpView.setContentPadding(if (isGlass) topH else 0, if (isFloatingZen || isGlass) botH else 0)
        positionInlineVideoCapsule(topH, botH)
        if (!aiFabDragging) positionAiFloatingFab(topH, botH)
    }

    private fun saveCapturedFrameToPictures(dataUrl: String) {
        if (dataUrl.isBlank() || !dataUrl.startsWith("data:image/")) {
            runOnUiThread { YueToast.show(this, getString(R.string.fs_opt_snapshot_fail), YueToast.Kind.ERROR) }
            return
        }
        val appCtx = applicationContext
        activityScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val b64 = dataUrl.substringAfter(',', "")
                val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                val name = "Yue_${System.currentTimeMillis()}.jpg"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val cv = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_PICTURES}/Yue")
                        put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val uri = appCtx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                        ?: return@runCatching false
                    appCtx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: run {
                        appCtx.contentResolver.delete(uri, null, null)
                        return@runCatching false
                    }
                    appCtx.contentResolver.update(uri, android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                    }, null, null)
                } else {
                    val dir = java.io.File(getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "Yue").apply { mkdirs() }
                    java.io.File(dir, name).writeBytes(bytes)
                }
                true
            }.getOrDefault(false)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    YueToast.show(
                        this@YueBrowserActivity,
                        getString(if (ok) R.string.fs_opt_snapshot_ok else R.string.fs_opt_snapshot_fail),
                        if (ok) YueToast.Kind.SUCCESS else YueToast.Kind.ERROR
                    )
                }
            }
        }
    }

    private fun applyInlineCapsulePalette() {
        if (!::inlineVideoCapsule.isInitialized) return
        val base = Color.parseColor("#101319")
        val r = (Color.red(base) * 0.76f + Color.red(palette.toolbarBg) * 0.24f).toInt().coerceIn(0, 255)
        val g = (Color.green(base) * 0.76f + Color.green(palette.toolbarBg) * 0.24f).toInt().coerceIn(0, 255)
        val b = (Color.blue(base) * 0.76f + Color.blue(palette.toolbarBg) * 0.24f).toInt().coerceIn(0, 255)
        val bg = YueTheme.withAlpha(Color.rgb(r, g, b), 204)
        val rim = YueTheme.withAlpha(palette.accent, 68)
        inlineVideoCapsule.background = YueTheme.rounded(bg, 20f, this, rim, 0.9f)
    }

    private fun positionInlineVideoCapsule(
        topH: Int = if (topChromeGroup.visibility == View.VISIBLE) topChromeGroup.height else 0,
        botH: Int = if (toolbarHost.bottomSlot.visibility == View.VISIBLE) toolbarHost.bottomSlot.height else 0
    ) {
        if (!::inlineVideoCapsule.isInitialized) return
        // Anchor neatly inside the top edge of the viewport so it NEVER covers titles/playlists below the video.
        val tab = tabManager.activeTab()
        val host = tab?.url?.let { YueNative.nativeExtractHost(it) }.orEmpty()
        val extraTop = if (host.endsWith("youtube.com")) YueTheme.dp(this, 48f) else YueTheme.dp(this, 8f)
        val frameH = if (browserFrame.height > 0) browserFrame.height else resources.displayMetrics.heightPixels
        val maxTop = (frameH - botH - YueTheme.dp(this, 52f)).coerceAtLeast(topH + YueTheme.dp(this, 8f))
        val wantTop = (topH + extraTop).coerceIn(topH + YueTheme.dp(this, 8f), maxTop)
        (inlineVideoCapsule.layoutParams as? FrameLayout.LayoutParams)?.let { clp ->
            if (clp.topMargin != wantTop) {
                clp.topMargin = wantTop
                inlineVideoCapsule.layoutParams = clp
            }
        }
    }

    private fun openEqDrawerFromVideo() {
        val tab = tabManager.activeTab()
        val eqScript = YuePrefsClient.loadUserscripts(this).firstOrNull {
            it.name.contains("Yue EQ", ignoreCase = true)
        }
        if (eqScript == null) {
            eqDrawer.show(vn.tp.yue.media.YueFullscreenEqDrawer.EqStatus.NOT_INSTALLED, null)
            return
        }
        if (!eqScript.enabled || tab?.webView == null) {
            eqDrawer.show(vn.tp.yue.media.YueFullscreenEqDrawer.EqStatus.DISABLED_OR_OLD, null)
            return
        }
        tab.webView?.evaluateJavascript(
            "(function(){try{return window.__yueEqNative?JSON.stringify(window.__yueEqNative.get()):'';}catch(_){return '';}})();"
        ) { raw ->
            val jsonStr = try { org.json.JSONTokener(raw ?: "\"\"").nextValue()?.toString().orEmpty() } catch (_: Exception) { "" }
            val obj = if (jsonStr.startsWith("{")) try { org.json.JSONObject(jsonStr) } catch (_: Exception) { null } else null
            if (obj != null) {
                eqDrawer.show(vn.tp.yue.media.YueFullscreenEqDrawer.EqStatus.READY, obj)
            } else {
                eqDrawer.show(vn.tp.yue.media.YueFullscreenEqDrawer.EqStatus.DISABLED_OR_OLD, null)
            }
        }
    }

    private fun buildInlineVideoCapsule(): LinearLayout {
        val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        fun speedText(r: Float) = if (r == r.toInt().toFloat()) "${r.toInt()}x" else "${r}x"

        fun pillIcon(path: String, descRes: Int, extendTimer: Boolean = true, click: () -> Unit): ImageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBrowserActivity, path, Color.WHITE, 17.5f))
            background = YueTheme.ripple(this@YueBrowserActivity, Color.TRANSPARENT, 18f, true)
            contentDescription = getString(descRes)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueBrowserActivity, 36f), YueTheme.dp(this@YueBrowserActivity, 36f))
            setOnClickListener {
                if (extendTimer) showInlineVideoCapsuleTemporarily()
                click()
            }
        }

        val speedTv = YueTheme.text(this, "1x", 12f, Color.WHITE, medium = true).apply {
            gravity = Gravity.CENTER
            minWidth = YueTheme.dp(this@YueBrowserActivity, 38f)
            background = YueTheme.ripple(this@YueBrowserActivity, Color.TRANSPARENT, 18f, true)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, YueTheme.dp(this@YueBrowserActivity, 36f))
            setOnClickListener {
                showInlineVideoCapsuleTemporarily()
                inlineSpeedIndex = (inlineSpeedIndex + 1) % speeds.size
                val rate = speeds[inlineSpeedIndex]
                text = speedText(rate)
                bgMediaController.sendControl(tabManager.activeTab()?.webView, "SET_RATE", rate.toString())
                YueToast.show(this@YueBrowserActivity, speedText(rate))
            }
        }
        val playBtn = pillIcon(YueIcons.PAUSE, R.string.fs_ctrl_pause) {
            bgMediaController.sendControl(tabManager.activeTab()?.webView, "TOGGLE", "null")
        }
        val muteBtn = pillIcon(YueIcons.VOLUME, R.string.fs_ctrl_mute) {
            val curMuted = bgMediaController.latestMedia?.muted == true
            bgMediaController.sendControl(tabManager.activeTab()?.webView, "SET_MUTE", (!curMuted).toString())
        }
        val pipBtn = pillIcon(YueIcons.PIP, R.string.fs_ctrl_pip) { enterVideoPipNow(fromAuto = false) }
        val eqBtn = pillIcon(YueIcons.SLIDERS, R.string.fs_ctrl_eq) { openEqDrawerFromVideo() }
        val dlBtn = pillIcon(YueIcons.DOWNLOAD, R.string.fs_ctrl_download) { onOpenMediaSniffer() }
        val fsBtn = pillIcon(YueIcons.FS_ENTER, R.string.fs_ctrl_enter, extendTimer = false) {
            inlineCapsuleVisibleUntilMs = 0L
            inlineVideoCapsule.visibility = View.GONE
            bgMediaController.sendControl(tabManager.activeTab()?.webView, "REQ_FULLSCREEN", "null")
        }
        val closeBtn = pillIcon(YueIcons.CLOSE, R.string.close, extendTimer = false) {
            val t = tabManager.activeTab()
            inlineCapsuleDismissedKey = if (t != null) "${t.id}:${t.url}" else ""
            inlineCapsuleVisibleUntilMs = 0L
            inlineVideoCapsule.removeCallbacks(hideInlineCapsuleRunnable)
            inlineVideoCapsule.visibility = View.GONE
        }
        inlinePlayBtn = playBtn
        inlineMuteBtn = muteBtn
        inlineSpeedTv = speedTv

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(Color.parseColor("#CC101319"), 20f, this@YueBrowserActivity, YueTheme.withAlpha(palette.accent, 68), 0.9f)
            val hp = YueTheme.dp(this@YueBrowserActivity, 6f)
            setPadding(hp, 0, hp, 0)
            visibility = View.GONE
            alpha = 0f
            addView(playBtn)
            addView(speedTv)
            addView(muteBtn)
            addView(pipBtn)
            addView(eqBtn)
            addView(dlBtn)
            addView(fsBtn)
            addView(closeBtn)
        }
    }

    private fun showInlineVideoCapsuleTemporarily() {
        if (!::inlineVideoCapsule.isInitialized) return
        val tab = tabManager.activeTab() ?: return
        if (tab.isNtp || activeCustomView != null || !(tab.isVideoPlaying || tab.isVideoProtected())) return
        inlineCapsuleDismissedKey = ""
        inlineCapsuleVisibleUntilMs = android.os.SystemClock.uptimeMillis() + 2_500L
        inlineVideoCapsule.removeCallbacks(hideInlineCapsuleRunnable)
        inlineVideoCapsule.postDelayed(hideInlineCapsuleRunnable, 2_550L)
        refreshInlineVideoCapsule()
    }

    private fun refreshInlineVideoCapsule() {
        if (!::inlineVideoCapsule.isInitialized) return
        val tab = tabManager.activeTab()
        val key = if (tab != null) "${tab.id}:${tab.url}" else ""
        val withinTapWindow = android.os.SystemClock.uptimeMillis() < inlineCapsuleVisibleUntilMs
        val show = tab != null && !tab.isNtp && activeCustomView == null &&
            (tab.isVideoPlaying || tab.isVideoProtected()) &&
            withinTapWindow &&
            inlineCapsuleDismissedKey != key
        if (show) {
            applyInlineCapsulePalette()
            positionInlineVideoCapsule()
            val meta = bgMediaController.latestMedia
            val isPlay = meta?.playing ?: tab.isVideoPlaying
            val isMuted = meta?.muted == true
            val rate = meta?.rate ?: 1f
            inlinePlayBtn?.setImageDrawable(YueIcons.stroke(this, if (isPlay) YueIcons.PAUSE else YueIcons.PLAY, Color.WHITE, 17.5f))
            inlineMuteBtn?.setImageDrawable(YueIcons.stroke(this, if (isMuted) YueIcons.MUTE else YueIcons.VOLUME, if (isMuted) palette.accent else Color.WHITE, 17.5f))
            inlineSpeedTv?.text = if (rate == rate.toInt().toFloat()) "${rate.toInt()}x" else "${rate}x"
            if (inlineVideoCapsule.visibility != View.VISIBLE) {
                inlineVideoCapsule.visibility = View.VISIBLE
                inlineVideoCapsule.alpha = 0f
                inlineVideoCapsule.translationY = -YueTheme.dpF(this, 6f)
                inlineVideoCapsule.animate().cancel()
                inlineVideoCapsule.animate().alpha(1f).translationY(0f)
                    .setDuration(190L).setInterpolator(vn.tp.yue.ui.YueMotion.SILK_GLIDE).start()
            }
        } else if (inlineVideoCapsule.visibility == View.VISIBLE) {
            inlineVideoCapsule.animate().cancel()
            inlineVideoCapsule.animate().alpha(0f).translationY(-YueTheme.dpF(this, 6f))
                .setDuration(150L).setInterpolator(vn.tp.yue.ui.YueMotion.ACCELERATE)
                .withEndAction { inlineVideoCapsule.visibility = View.GONE }.start()
        }
    }

    private fun applySitePoliciesToWebView(tab: TabManager.BrowserTab, wv: WebView, url: String) {
        val host = YueNative.nativeExtractHost(url)
        val site = if (host.isNotEmpty()) YuePrefsClient.getSiteSetting(this, host) else YuePrefsClient.SiteSetting()
        tab.desktopMode = resolveDesktopMode(site.rememberDesktop, tab.manualDesktopOverride)
        val cookiePolicy = YuePrefsClient.getInt(this, YuePrefsClient.KEY_COOKIES_POLICY, 1)
        CookieManager.getInstance().apply {
            setAcceptCookie(cookiePolicy != 2)
            setAcceptThirdPartyCookies(wv, !isIncognito && cookiePolicy == 0)
        }
        wv.settings.apply {
            val globalJs = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_GLOBAL_JS_ENABLED, true)
            val globalPopups = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_GLOBAL_POPUPS, false)
            javaScriptEnabled = if (site.blockJs == 1) false else globalJs
            javaScriptCanOpenWindowsAutomatically = true
            loadsImagesAutomatically = YuePrefsClient.getBool(this@YueBrowserActivity, YuePrefsClient.KEY_LOAD_IMAGES, true)
            textZoom = textZoomCache
            useWideViewPort = tab.desktopMode
            loadWithOverviewMode = tab.desktopMode
            layoutAlgorithm = if (tab.desktopMode) WebSettings.LayoutAlgorithm.NORMAL else WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
            userAgentString = UserAgentManager.resolveFor(this@YueBrowserActivity, url, tab.desktopMode)
        }
    }

    private fun attachWebViewScrollAndEdgeGestures(wv: WebView, tab: TabManager.BrowserTab) {
        val canHideBars = { findBar.visibility != View.VISIBLE && translateBar.visibility != View.VISIBLE }
        wv.setOnScrollChangeListener { _, scrollX, scrollY, _, oldScrollY ->
            if (activeCustomView == null) lastPageScroll[wv] = intArrayOf(scrollX, scrollY)
            if (!canAutoHideCurrentBars() || tab.isNtp || activeCustomView != null || tab.id != tabManager.activeTab()?.id) return@setOnScrollChangeListener
            if (android.os.SystemClock.uptimeMillis() < scrollHideCooldownUntilMs) return@setOnScrollChangeListener
            val dy = scrollY - oldScrollY
            if (scrollY <= 8 || dy < -24) {
                toolbarHost.setScrollHidden(false)
            } else if (dy > 32 && scrollY > 80 && canHideBars()) {
                toolbarHost.setScrollHidden(true)
            }
        }
        var edgeStartX = 0f
        var edgeStartY = 0f
        var edgeActive = 0 // 0=none, 1=left(back), 2=right(fwd)
        var edgeTracking = false // the page follows the finger (same motion as predictive back)
        var edgeRawX = 0f
        var edgeRawY = 0f
        var lastMoveY = 0f
        var accumScrollDy = 0f
        val baseEdgeWidthPx = YueTheme.dpF(this, 26f)
        val triggerPx = YueTheme.dpF(this, 76f)
        val hideTriggerPx = YueTheme.dpF(this, 48f)
        val showTriggerPx = YueTheme.dpF(this, 34f)
        val smoothFling = YueSmoothFling(wv)
        wv.setOnTouchListener { view, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) smoothFling.enabled = smoothFlingCache
            smoothFling.track(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    edgeStartX = ev.x
                    edgeStartY = ev.y
                    edgeRawX = ev.rawX
                    edgeRawY = ev.rawY
                    lastMoveY = ev.rawY
                    accumScrollDy = 0f
                    val sysGestL = if (Build.VERSION.SDK_INT >= 29) {
                        view.rootWindowInsets?.systemGestureInsets?.left?.toFloat() ?: 0f
                    } else 0f
                    val sysGestR = if (Build.VERSION.SDK_INT >= 29) {
                        view.rootWindowInsets?.systemGestureInsets?.right?.toFloat() ?: 0f
                    } else 0f
                    val leftBand = maxOf(baseEdgeWidthPx, sysGestL * 0.9f)
                    val rightBand = maxOf(baseEdgeWidthPx, sysGestR * 0.9f)
                    edgeActive = if (edgeGesturesCache) {
                        when {
                            ev.x <= leftBand && wv.canGoBack() -> 1
                            ev.x >= view.width - rightBand && wv.canGoForward() -> 2
                            else -> 0
                        }
                    } else 0
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (edgeTracking) pageSwipe.cancel()
                    edgeTracking = false
                    edgeActive = 0
                }
                MotionEvent.ACTION_MOVE -> {
                    if (edgeGesturesCache && edgeActive != 0) {
                        val dx = ev.rawX - edgeRawX
                        val dy = ev.rawY - edgeRawY
                        // Release edge lock immediately once the user clearly scrolls vertically.
                        if (!edgeTracking && abs(dy) > baseEdgeWidthPx * 0.6f && abs(dy) > abs(dx) * 1.2f) {
                            edgeActive = 0
                        } else {
                            val wantsDir = if (edgeActive == 1) dx > 0f else dx < 0f
                            val allowed = if (edgeActive == 1) wv.canGoBack() else wv.canGoForward()
                            if (!edgeTracking && allowed && wantsDir && abs(dx) > baseEdgeWidthPx * 0.5f && abs(dx) > abs(dy) * 1.8f) {
                                edgeTracking = true
                                pageSwipe.start(fromLeftEdge = edgeActive == 1)
                            }
                            if (edgeTracking) {
                                pageSwipe.progress((abs(dx) / (view.width * 0.4f)).coerceIn(0f, 1f) * if (wantsDir) 1f else 0f)
                            }
                        }
                    }
                    if (canAutoHideCurrentBars() && !tab.isNtp && activeCustomView == null && tab.id == tabManager.activeTab()?.id) {
                        val stepDy = lastMoveY - ev.rawY
                        lastMoveY = ev.rawY
                        accumScrollDy = if ((accumScrollDy > 0f && stepDy < 0f) || (accumScrollDy < 0f && stepDy > 0f)) stepDy else accumScrollDy + stepDy
                        val totalDx = abs(ev.rawX - edgeRawX)
                        val totalDy = abs(ev.rawY - edgeRawY)
                        if (!edgeTracking && totalDy > totalDx * 1.2f &&
                            android.os.SystemClock.uptimeMillis() >= scrollHideCooldownUntilMs
                        ) {
                            if (accumScrollDy > hideTriggerPx && canHideBars()) {
                                toolbarHost.setScrollHidden(true)
                                accumScrollDy = 0f
                            } else if (accumScrollDy < -showTriggerPx) {
                                toolbarHost.setScrollHidden(false)
                                accumScrollDy = 0f
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    accumScrollDy = 0f
                    if (!edgeTracking && smoothFling.onRelease(ev)) {
                        edgeActive = 0
                        return@setOnTouchListener true
                    }
                    if (edgeGesturesCache && edgeActive != 0) {
                        val dx = ev.rawX - edgeRawX
                        val dy = ev.rawY - edgeRawY
                        var done = false
                        if (abs(dx) > triggerPx && abs(dx) > abs(dy) * 2.0f) {
                            if (edgeActive == 1 && dx > 0f && wv.canGoBack()) {
                                view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                                if (!edgeTracking) pageSwipe.start(fromLeftEdge = true)
                                pageSwipe.commit { wv.goBack() }
                                done = true
                            } else if (edgeActive == 2 && dx < 0f && wv.canGoForward()) {
                                view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                                if (!edgeTracking) pageSwipe.start(fromLeftEdge = false)
                                pageSwipe.commit { wv.goForward() }
                                done = true
                            }
                        }
                        if (edgeTracking && !done) pageSwipe.cancel()
                    }
                    edgeTracking = false
                    edgeActive = 0
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (edgeTracking) pageSwipe.cancel()
                    edgeTracking = false
                    edgeActive = 0
                    accumScrollDy = 0f
                }
            }
            false
        }
    }

    private fun copyLinkWithPreference(rawUrl: String) {
        val clean = if (YuePrefsClient.getBool(this, YuePrefsClient.KEY_CLEAN_COPY_LINK, true)) {
            YueNative.nativeStripTrackingParams(rawUrl)
        } else rawUrl
        copyToClipboard(clean, showToast = false)
        YueToast.show(this, getString(R.string.link_copied), YueToast.Kind.SUCCESS)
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

    /** Bookmarks the page into Read later and keeps the readable text for offline reading. */
    private fun saveForLater() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (tab.isNtp || wv == null || !tab.url.startsWith("http")) {
            YueToast.show(this, getString(R.string.reader_empty))
            return
        }
        val url = tab.url
        val title = tab.title.ifBlank { url }
        if (!YuePrefsClient.isBookmarked(this, url)) YuePrefsClient.saveBookmark(this, "", url, title)
        YuePrefsClient.setBookmarkMeta(this, url, readLater = true)
        if (isIncognito || readerModeJs.isEmpty()) {
            YueToast.show(this, getString(R.string.bm_saved_link_only), YueToast.Kind.SUCCESS)
            return
        }
        wv.evaluateJavascript(readerModeJs) { rawJson ->
            val decoded = decodeEvaluateJsString(rawJson)
            val hasText = decoded.length > 200 && runCatching {
                (org.json.JSONObject(decoded).optJSONArray("blocks")?.length() ?: 0) >= 2
            }.getOrDefault(false)
            val path = if (hasText) runCatching {
                val dir = java.io.File(filesDir, "read_later").apply { mkdirs() }
                val f = java.io.File(dir, "${Integer.toHexString(url.hashCode())}_${url.length}.json")
                f.writeText(decoded, Charsets.UTF_8)
                f.absolutePath
            }.getOrNull() else null
            if (path != null) YuePrefsClient.setBookmarkMeta(this, url, offlinePath = path)
            YueToast.show(
                this,
                getString(if (path != null) R.string.bm_saved_offline else R.string.bm_saved_link_only),
                YueToast.Kind.SUCCESS
            )
        }
    }

    /** Long-press on the bookmark button: pick a folder, star it, or keep it for later. */
    private fun showBookmarkOptions() {
        val tab = tabManager.activeTab() ?: return
        if (tab.isNtp) return
        val url = tab.url
        if (!YuePrefsClient.isBookmarked(this, url)) YuePrefsClient.saveBookmark(this, "", url, tab.title.ifBlank { url })
        val entry = YuePrefsClient.loadBookmarks(this).firstOrNull { it.url == url } ?: return
        val folders = YuePrefsClient.loadBookmarkFolders(this)
        YueDialogs.showActionMenu(
            ctx = this,
            title = getString(R.string.bm_save_options),
            subtitle = entry.title,
            iconPath = YueIcons.BOOKMARK,
            palette = palette,
            items = listOf(
                YueDialogs.MenuItem(getString(if (entry.favorite) R.string.bm_remove_favorite else R.string.bm_add_favorite), YueIcons.STAR) {
                    YuePrefsClient.setBookmarkMeta(this, url, favorite = !entry.favorite)
                    YueToast.show(this, getString(R.string.bookmark_added), YueToast.Kind.SUCCESS)
                },
                YueDialogs.MenuItem(getString(R.string.bm_read_later), YueIcons.BOOK_OPEN) { saveForLater() },
                YueDialogs.MenuItem(
                    getString(R.string.bm_move_to) + if (entry.folder.isNotEmpty()) " (${entry.folder})" else "",
                    YueIcons.FOLDER
                ) {
                    val names = listOf(getString(R.string.bm_no_folder)) + folders + ("+ " + getString(R.string.bm_new_folder))
                    val sel = if (entry.folder.isEmpty()) 0 else (folders.indexOf(entry.folder) + 1).coerceAtLeast(0)
                    YueDialogs.showSingleChoice(this, getString(R.string.bm_move_to), names, sel, YueIcons.FOLDER, palette) { i ->
                        if (i <= folders.size) {
                            YuePrefsClient.setBookmarkMeta(this, url, folder = if (i == 0) "" else folders[i - 1])
                            YueToast.show(this, getString(R.string.bookmark_added), YueToast.Kind.SUCCESS)
                        } else {
                            YueDialogs.showTextInput(
                                ctx = this,
                                title = getString(R.string.bm_new_folder),
                                hint = getString(R.string.bm_folder_name),
                                iconPath = YueIcons.FOLDER,
                                palette = palette
                            ) { raw ->
                                val n = raw.trim().take(80)
                                if (n.isNotEmpty()) {
                                    YuePrefsClient.setBookmarkMeta(this, url, folder = n)
                                    YueToast.show(this, getString(R.string.bookmark_added), YueToast.Kind.SUCCESS)
                                }
                            }
                        }
                    }
                }
            )
        )
    }

    private fun openReaderMode() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (tab.isNtp || wv == null || readerModeJs.isEmpty()) {
            YueToast.show(this, getString(R.string.reader_empty))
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

    private fun setChromeVisibleForCapture(visible: Boolean) {
        if (!::toolbarHost.isInitialized) return
        val vis = if (visible) View.VISIBLE else View.GONE
        topChromeGroup.visibility = vis
        toolbarHost.bottomSlot.visibility = vis
    }

    private fun openExportSheet() {
        val tab = tabManager.activeTab() ?: return
        val wv = tab.webView
        if (tab.isNtp || wv == null) {
            YueToast.show(this, getString(R.string.source_empty))
            return
        }
        YueSheets.showExportSheet(
            this,
            palette,
            onShare = { shareUrl(tab.url, tab.title) },
            onCopy = { copyLinkWithPreference(tab.url) },
            onQr = { QrMatrixEncoder.showQrDialog(this, tab.url, tab.title, palette) },
            onPdf = { YuePageExporter.exportPdf(this, wv, tab.title) },
            onOfflineMht = {
                if (!isIncognito && tab.url.startsWith("http")) {
                    vn.tp.yue.data.YueOfflinePages.saveOffline(this, wv, tab.title, tab.url)
                } else {
                    YuePageExporter.saveOfflineMht(this, wv, tab.title, tab.url, isIncognito, activityScope)
                }
            },
            onShotVisible = {
                YuePageExporter.captureScreenshot(this, wv, tab.title, fullPage = false, scope = activityScope) { hide ->
                    setChromeVisibleForCapture(!hide)
                }
            },
            onShotFull = {
                YuePageExporter.captureScreenshot(this, wv, tab.title, fullPage = true, scope = activityScope) { hide ->
                    setChromeVisibleForCapture(!hide)
                }
            },
            onAddToHomeScreen = {
                YuePageExporter.addToHomeScreen(this, wv, tab.url, tab.title, palette, activityScope)
            },
            onWebConsole = { toggleWebConsole() },
            onOpenNhacQuan = if (ExternalAppLauncher.isYoutubeUrl(tab.url) && ExternalAppLauncher.isNhacQuanInstalled(this)) {
                {
                    if (!ExternalAppLauncher.openInNhacQuan(this, tab.url)) {
                        YueToast.show(this, getString(R.string.open_in_nhac_quan_fail), YueToast.Kind.ERROR)
                    }
                }
            } else null
        )
    }

    private fun applyYoutubeEnhancements(tab: TabManager.BrowserTab, wv: WebView, url: String) {
        val localJs = vn.tp.yue.media.YueYoutubeTweaks.buildLocalTweaksScript(this)
        wv.evaluateJavascript(localJs, null)
        val vid = vn.tp.yue.media.YouTubeExtractor.extractVideoId(url) ?: return
        val useSb = YuePrefsClient.getBool(this, YuePrefsClient.KEY_YT_SPONSORBLOCK, false)
        val useRyd = YuePrefsClient.getBool(this, YuePrefsClient.KEY_YT_RYD, false)
        if (!useSb && !useRyd) return
        val fetchKey = "$vid:$useSb:$useRyd"
        if (lastYtTweakVid.put(tab.id, fetchKey) == fetchKey) return
        val skippedLbl = getString(R.string.yt_sponsorblock_skipped)
        activityScope.launch(Dispatchers.IO) {
            if (useSb) {
                val segs = vn.tp.yue.media.YueYoutubeTweaks.fetchSponsorSegments(vid)
                if (segs.isNotEmpty()) {
                    val sbJs = vn.tp.yue.media.YueYoutubeTweaks.buildSponsorSkipScript(vid, segs, skippedLbl)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && tab.url.contains(vid)) {
                            tab.webView?.evaluateJavascript(sbJs, null)
                        }
                    }
                }
            }
            if (useRyd) {
                val dislikes = vn.tp.yue.media.YueYoutubeTweaks.fetchRydDislikes(vid)
                if (dislikes >= 0L) {
                    val badge = vn.tp.yue.media.YueYoutubeTweaks.formatCompactCount(dislikes)
                    val rydJs = vn.tp.yue.media.YueYoutubeTweaks.buildRydBadgeScript(vid, badge)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && tab.url.contains(vid)) {
                            tab.webView?.evaluateJavascript(rydJs, null)
                        }
                    }
                }
            }
        }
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
            YueToast.show(this, getString(R.string.source_empty))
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

    private val playerGuardJs: String by lazy {
        try {
            assets.open("js/player_guard.js").bufferedReader().use { it.readText() }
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
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(wv, YuePageGuard.wrap(shieldsBootstrapJs), setOf("*"))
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

    /** Rotation is only forced on phones in a single window; tablets and split screen keep theirs. */
    private fun canForceFullscreenOrientation(): Boolean =
        !(Build.VERSION.SDK_INT >= 24 && isInMultiWindowMode) && !isInPictureInPictureMode &&
            resources.configuration.smallestScreenWidthDp < 600

    private fun enterFullscreenWindow() {
        // Draw into the camera cutout too (Android 15+ already does this for edge-to-edge apps).
        if (Build.VERSION.SDK_INT >= 28 && fsSavedCutoutMode == null) {
            val lp = window.attributes
            fsSavedCutoutMode = lp.layoutInDisplayCutoutMode
            lp.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            window.attributes = lp
        }
        // Android 11-14: the window still fits the status bar / cutout area even with the bars
        // hidden, leaving a blank strip. Draw edge to edge while the video is fullscreen
        // (Android 15+ is always edge to edge for this app; below 11 the LAYOUT_* flags do it).
        if (Build.VERSION.SDK_INT in 30..34 && !fsDecorEdgeToEdge) {
            window.setDecorFitsSystemWindows(false)
            fsDecorEdgeToEdge = true
        }
        fsOrientationFromVideo = false
        fsOrientationManual = false
        fsWasPortrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        if (fsAutoRotateCache && canForceFullscreenOrientation()) {
            if (fsSavedOrientation == null) fsSavedOrientation = requestedOrientation
            bgMediaController.sendControl(tabManager.activeTab()?.webView, "FS_INFO")
            rootStack.removeCallbacks(fsOrientationFallback)
            rootStack.postDelayed(fsOrientationFallback, 1500L)
        }
    }

    private fun exitFullscreenWindow() {
        rootStack.removeCallbacks(fsOrientationFallback)
        if (fsDecorEdgeToEdge) {
            fsDecorEdgeToEdge = false
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(true)
                // With the decor fitting again it consumes the insets, so the views below never
                // hear that the fullscreen-time padding (e.g. a landscape cutout) is gone.
                // Hand them empty insets once the rotation back has settled.
                rootStack.post(resetChildInsets)
                rootStack.postDelayed(resetChildInsets, 600L)
            }
        }
        fsOrientationFromVideo = false
        fsOrientationManual = false
        val wasPortrait = fsWasPortrait
        fsWasPortrait = false
        val saved = fsSavedOrientation
        fsSavedOrientation = null
        val sysAutoRotateOff = runCatching {
            android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.ACCELEROMETER_ROTATION, 0) == 0
        }.getOrDefault(false)
        if (wasPortrait && sysAutoRotateOff) {
            // Force return to portrait briefly when system auto-rotate is off so user_rotation=1 never sticks sideways.
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            rootStack.postDelayed({
                if (activeCustomView == null && !isFinishing && !isDestroyed) {
                    requestedOrientation = saved ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }, 650L)
        } else if (saved != null && requestedOrientation != saved) {
            requestedOrientation = saved
        }
        val lp = window.attributes
        var changed = false
        fsSavedCutoutMode?.let { saved ->
            fsSavedCutoutMode = null
            if (Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode = saved
                changed = true
            }
        }
        // A brightness swipe in fullscreen must not stick to the whole browser.
        if (lp.screenBrightness != android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
            lp.screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            changed = true
        }
        if (changed) window.attributes = lp
    }

    /** Rotate button in the fullscreen controls: flip between landscape and portrait. */
    private fun toggleFullscreenRotation() {
        if (activeCustomView == null || (Build.VERSION.SDK_INT >= 24 && isInMultiWindowMode)) return
        rootStack.removeCallbacks(fsOrientationFallback)
        if (fsSavedOrientation == null) fsSavedOrientation = requestedOrientation
        fsOrientationManual = true
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (landscape) {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    /** Landscape video → landscape, portrait video → portrait, square → leave the screen as it is. */
    private fun applyFullscreenOrientation(videoW: Int, videoH: Int) {
        if (activeCustomView == null || fsOrientationManual || !fsAutoRotateCache || !canForceFullscreenOrientation()) return
        rootStack.removeCallbacks(fsOrientationFallback)
        if (fsSavedOrientation == null) fsSavedOrientation = requestedOrientation
        val target = when {
            videoW * 100 >= videoH * 105 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            videoH * 100 >= videoW * 105 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> return
        }
        if (requestedOrientation != target) requestedOrientation = target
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
            if (fullscreen) {
                // LAYOUT_* keep the page from jumping while the bars slide in and out.
                decor.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            } else {
                decor.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
                // VISIBLE also cleared the light status/navigation bar flags.
                YueTheme.applySystemBars(this, palette)
            }
        }
    }

    private fun rememberScrollForFullscreen() {
        val wv = tabManager.activeTab()?.webView
        if (wv == null) {
            fsRestoreWebView = null
            fsRestoreScroll = null
            return
        }
        // The page may already be at 0 by now; the last position seen outside fullscreen is the real one.
        val seen = lastPageScroll[wv]
        fsRestoreWebView = java.lang.ref.WeakReference(wv)
        fsRestoreScroll = if (wv.scrollY > 0 || seen == null) intArrayOf(wv.scrollX, wv.scrollY) else seen
    }

    private fun restoreScrollAfterFullscreen() {
        val wv = fsRestoreWebView?.get()
        val target = fsRestoreScroll
        fsRestoreWebView = null
        fsRestoreScroll = null
        if (wv == null || target == null || target[1] <= 0) return
        val url = wv.url
        // Blink settles the layout over a few frames after fullscreen ends: retry until it sticks,
        // but stop as soon as the page navigates, re-enters fullscreen or the user scrolls elsewhere.
        val delays = longArrayOf(0L, 120L, 300L, 600L)
        var applied = false
        for (d in delays) {
            wv.postDelayed({
                if (activeCustomView != null || wv.url != url || tabManager.activeTab()?.webView !== wv) return@postDelayed
                val cur = wv.scrollY
                if (applied && kotlin.math.abs(cur - target[1]) > 4 && cur != 0) return@postDelayed
                if (kotlin.math.abs(cur - target[1]) > 4) wv.scrollTo(target[0], target[1])
                lastPageScroll[wv] = target
                applied = true
            }, d)
        }
    }

    protected open fun onFullscreenVideoChanged(fullscreen: Boolean) {
        // NOTE: Never toggle window.colorMode dynamically here — doing so recreates SurfaceControl on OLED
        // and causes black screen flashes during YouTube fullscreen transitions!
        if (fullscreen) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else if (!keepScreenOnCache) {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (!isInPictureInPictureMode) {
            applyImmersiveFullscreenBars(fullscreen)
        }
        if (fullscreen) {
            enterFullscreenWindow()
            val tab = tabManager.activeTab()
            val m = bgMediaController.latestMedia
            val same = m != null && m.tabId == tab?.id
            val metaTitle = if (same) m!!.title.ifBlank { tab?.title.orEmpty() } else tab?.title.orEmpty()
            val artist = if (same) m!!.artist else ""
            val hostLbl = if (same) m!!.siteHost else tab?.url?.let { YueNative.nativeExtractHost(it) }.orEmpty()
            val pos = if (same) m!!.positionMs else 0L
            val dur = if (same) m!!.durationMs else 0L
            val buf = if (same) m!!.bufferedEndMs else 0L
            val bfg = if (same) m!!.buffering else false
            val muted = if (same) m!!.muted else false
            val loop = if (same) m!!.loop else false
            val rate = if (same) m!!.rate else -1f
            fullscreenVideoContainer.applyPalette(palette)
            if (::eqDrawer.isInitialized) eqDrawer.applyPalette(palette)
            fullscreenVideoContainer.updatePlaybackState(
                metaTitle, artist, hostLbl, pos, dur, buf, tab?.isMediaPlaying != false, bfg, muted, loop, rate
            )
            bgMediaController.sendControl(tab?.webView, "FS_UI_HIDE", "true")
            bgMediaController.sendControl(tab?.webView, "PROBE_YT_META")
            bgMediaController.sendControl(tab?.webView, "GET_PLAYER_META")
            rootStack.postDelayed({
                if (activeCustomView != null) {
                    bgMediaController.sendControl(tabManager.activeTab()?.webView, "FS_UI_HIDE", "true")
                    bgMediaController.sendControl(tabManager.activeTab()?.webView, "GET_PLAYER_META")
                }
            }, 300L)
        } else {
            bgMediaController.sendControl(tabManager.activeTab()?.webView, "FS_UI_HIDE", "false")
            exitFullscreenWindow()
        }
        refreshAiFloatingFabVisibility()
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
        vn.tp.yue.media.YouTubeExtractor.probeAsync(tab.id, tab.url, mediaSnifferRegistry, this)
        vn.tp.yue.media.XhsExtractor.probeWebView(tab.id, tab.webView, tab.url, mediaSnifferRegistry)
        vn.tp.yue.media.FacebookExtractor.probeWebView(tab.id, tab.webView, tab.url, mediaSnifferRegistry)
        val openSheet = { nowSec: Double ->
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
                    if (vn.tp.yue.media.YueMetaMedia.isPage(item.pageUrl) && vn.tp.yue.media.YueMetaMedia.isMediaUrl(item.url) && item.audioUrl.isEmpty()) {
                        val allMetaUrls = mediaSnifferRegistry.listForTab(tab.id, 0).map { it.url }
                        val pick = vn.tp.yue.media.YueMetaMedia.pick(item.url, item.durationSec, emptyList(), emptyList(), allMetaUrls)
                        if (pick != null) {
                            val tabUa = runCatching { tab.webView?.settings?.userAgentString.orEmpty() }.getOrDefault("")
                            val vidId = pick.video.videoId
                            Thread({
                                val choices = vn.tp.yue.media.YueMetaMedia.choices(pick, vidId, item.pageUrl, tabUa, isIncognito)
                                runOnUiThread {
                                    if (isFinishing || isDestroyed) return@runOnUiThread
                                    if (choices.size <= 1) {
                                        val c = choices.firstOrNull()
                                        if (c?.audio != null) {
                                            DownloadCoordinator.startDashDownload(this@YueBrowserActivity, c.video.url, c.audio.url, item.filename, item.pageUrl, isIncognito, item.thumbUrl)
                                        } else {
                                            DownloadCoordinator.startDirectDownload(this@YueBrowserActivity, c?.video?.url ?: item.url, item.filename, item.pageUrl, item.contentType.ifBlank { "video/mp4" }, isIncognito, item.thumbUrl, tabUa)
                                        }
                                    } else {
                                        val labels = choices.map { it.label() }
                                        YueDialogs.showSingleChoice(
                                            this@YueBrowserActivity,
                                            item.filename,
                                            labels,
                                            0,
                                            iconPath = YueIcons.VIDEO,
                                            palette = palette
                                        ) { idx ->
                                            val c = choices.getOrNull(idx) ?: return@showSingleChoice
                                            if (c.audio != null) {
                                                DownloadCoordinator.startDashDownload(this@YueBrowserActivity, c.video.url, c.audio.url, item.filename, item.pageUrl, isIncognito, item.thumbUrl)
                                            } else {
                                                DownloadCoordinator.startDirectDownload(this@YueBrowserActivity, c.video.url, item.filename, item.pageUrl, "video/mp4", isIncognito, item.thumbUrl, tabUa)
                                            }
                                        }
                                    }
                                }
                            }, "YueMetaChoices").start()
                            return
                        }
                    }
                    if (item.audioUrl.isNotEmpty()) {
                        DownloadCoordinator.startDashDownload(
                            this@YueBrowserActivity, item.url, item.audioUrl, item.filename, item.pageUrl, isIncognito, item.thumbUrl
                        )
                    } else if (vn.tp.yue.downloads.YueDash.isMpdUrl(item.url)) {
                        val tabUa = runCatching { tab.webView?.settings?.userAgentString.orEmpty() }.getOrDefault("")
                        DownloadCoordinator.startDirectDownload(this@YueBrowserActivity, item.url, item.filename, item.pageUrl, "application/dash+xml", isIncognito, item.thumbUrl, tabUa)
                    } else if (item.isHls) {
                        promptAndStartHlsDownload(item.url, item.filename, item.pageUrl, item.thumbUrl)
                    } else {
                        val tabUa = runCatching { tab.webView?.settings?.userAgentString.orEmpty() }.getOrDefault("")
                        DownloadCoordinator.startDirectDownload(this@YueBrowserActivity, item.url, item.filename, item.pageUrl, item.contentType.ifBlank { "*/*" }, isIncognito, item.thumbUrl, tabUa)
                    }
                }
                override fun onDownloadAudioOnly(item: MediaSnifferRegistry.MediaItem) {
                    val m4aName = vn.tp.yue.media.MediaAudioTool.replaceExtension(item.filename, "m4a")
                    when {
                        item.audioUrl.isNotEmpty() -> {
                            val tabUa = runCatching { tab.webView?.settings?.userAgentString.orEmpty() }.getOrDefault("")
                            DownloadCoordinator.startDirectDownload(
                                this@YueBrowserActivity, item.audioUrl, m4aName, item.pageUrl, "audio/mp4", isIncognito, item.thumbUrl, tabUa
                            )
                        }
                        item.isHls -> {
                            val tabUa = runCatching { tab.webView?.settings?.userAgentString.orEmpty() }.getOrDefault("")
                            val ref = vn.tp.yue.media.SniffRules.refererHeader(item.pageUrl)
                            val ck = if (!isIncognito && item.url.startsWith("https://")) CookieManager.getInstance().getCookie(item.url).orEmpty() else ""
                            Thread({
                                val variants = YueNative.inspectHlsMaster(item.url, ref, ck, tabUa)
                                val firstAudio = variants.firstOrNull { it.audioUrl.startsWith("http") }?.audioUrl
                                runOnUiThread {
                                    DownloadCoordinator.startHlsDownload(
                                        this@YueBrowserActivity, firstAudio ?: item.url, m4aName, item.pageUrl, isIncognito,
                                        audioOnly = true, thumbUrl = item.thumbUrl
                                    )
                                }
                            }, "YueHlsAudPick").start()
                        }
                    }
                }
                override fun onDownloadMp3(item: MediaSnifferRegistry.MediaItem) {
                    val tabUa = runCatching { tab.webView?.settings?.userAgentString.orEmpty() }.getOrDefault("")
                    when {
                        item.audioUrl.isNotEmpty() -> {
                            val m4aName = vn.tp.yue.media.MediaAudioTool.replaceExtension(item.filename, "m4a")
                            DownloadCoordinator.startDirectDownload(
                                this@YueBrowserActivity, item.audioUrl, m4aName, item.pageUrl, "audio/mp4", isIncognito, item.thumbUrl, tabUa, convertToMp3 = true
                            )
                        }
                        item.isHls -> {
                            val m4aName = vn.tp.yue.media.MediaAudioTool.replaceExtension(item.filename, "m4a")
                            val ref = vn.tp.yue.media.SniffRules.refererHeader(item.pageUrl)
                            val ck = if (!isIncognito && item.url.startsWith("https://")) CookieManager.getInstance().getCookie(item.url).orEmpty() else ""
                            Thread({
                                val variants = YueNative.inspectHlsMaster(item.url, ref, ck, tabUa)
                                val firstAudio = variants.firstOrNull { it.audioUrl.startsWith("http") }?.audioUrl
                                runOnUiThread {
                                    DownloadCoordinator.startHlsDownload(
                                        this@YueBrowserActivity, firstAudio ?: item.url, m4aName, item.pageUrl, isIncognito,
                                        audioOnly = true, thumbUrl = item.thumbUrl, convertToMp3 = true
                                    )
                                }
                            }, "YueHlsMp3Pick").start()
                        }
                        else -> {
                            DownloadCoordinator.startDirectDownload(
                                this@YueBrowserActivity, item.url, item.filename, item.pageUrl, item.contentType.ifBlank { "*/*" }, isIncognito, item.thumbUrl, tabUa, convertToMp3 = true
                            )
                        }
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
                        YueToast.show(this@YueBrowserActivity, getString(R.string.ext_app_not_found), YueToast.Kind.ERROR)
                    }
                }
                override fun onClearAll() {
                    mediaSnifferRegistry.clearTab(tab.id)
                    refreshToolbarOnly()
                }
            },
            incognito = isIncognito,
            nowPlayingSec = nowSec
        )
        }
        val wv = tab.webView
        if (wv == null) {
            openSheet(0.0)
        } else {
            var opened = false
            val launchOnce = { sec: Double ->
                if (!opened && !isFinishing && !isDestroyed) {
                    opened = true
                    openSheet(sec)
                }
            }
            wv.postDelayed({ launchOnce(0.0) }, 160L)
            wv.evaluateJavascript("window.__yueNowPlaying?window.__yueNowPlaying():''") { raw ->
                val sec = runCatching {
                    val clean = org.json.JSONTokener(raw ?: "\"\"").nextValue() as? String ?: ""
                    val durMs = org.json.JSONObject(clean).optLong("dur", 0L)
                    if (durMs > 0L) durMs / 1000.0 else 0.0
                }.getOrDefault(0.0)
                launchOnce(sec)
            }
        }
    }

    private fun promptOrStartDownload(
        tab: TabManager.BrowserTab,
        wv: WebView?,
        url: String,
        initialName: String,
        mimeType: String,
        contentLength: Long,
        userAgent: String = ""
    ) {
        ensureNotificationPermissionForMedia()
        val isHls = url.lowercase().contains(".m3u8")
        val isMpd = vn.tp.yue.downloads.YueDash.isMpdUrl(url)
        val effUa = userAgent.ifBlank { runCatching { wv?.settings?.userAgentString.orEmpty() }.getOrDefault("") }
        val executeDownload: (String) -> Unit = { chosenName ->
            val safeName = DownloadCoordinator.sanitizeFileName(chosenName.ifBlank { initialName })
            when {
                url.startsWith("blob:", ignoreCase = true) -> {
                    wv?.let { startBlobJsDownload(it, url, safeName, mimeType) }
                }
                url.startsWith("data:", ignoreCase = true) -> {
                    DownloadCoordinator.saveDataUriDownload(this, url, safeName, tab.url, isIncognito)
                }
                isHls -> {
                    promptAndStartHlsDownload(url, safeName, tab.url)
                }
                else -> {
                    DownloadCoordinator.startDirectDownload(this, url, safeName, tab.url, mimeType.ifBlank { "*/*" }, isIncognito, userAgent = effUa)
                }
            }
        }

        if (!YuePrefsClient.getBool(this, YuePrefsClient.KEY_DOWNLOAD_CONFIRM, true) || isFinishing || isDestroyed) {
            executeDownload(initialName)
            return
        }

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val nameEt = YueDialogs.styledEditText(this, palette, getString(R.string.download_filename_hint), initialName).apply {
            requestFocus()
            setSelection(text?.length ?: 0)
        }
        body.addView(nameEt, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = YueTheme.dp(this@YueBrowserActivity, 10f) })

        val metaCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.bg, 14f, this@YueBrowserActivity, palette.divider, 0.8f)
            setPadding(YueTheme.dp(this@YueBrowserActivity, 12f), YueTheme.dp(this@YueBrowserActivity, 10f),
                YueTheme.dp(this@YueBrowserActivity, 12f), YueTheme.dp(this@YueBrowserActivity, 10f))
        }
        val hostLabel = YueNative.nativeExtractHost(url).ifBlank {
            YueNative.nativeExtractHost(tab.url).ifBlank { url.substringBefore(':') }
        }
        metaCard.addView(YueTheme.text(this, getString(R.string.download_source_label, hostLabel), 12.5f, palette.textSecondary).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        })
        val sizeText = if (contentLength > 0L) DownloadCoordinator.formatSize(contentLength) else getString(R.string.download_size_unknown)
        val mimeLabel = mimeType.substringBefore(';').trim()
        val infoLine = when {
            isMpd -> getString(R.string.download_dash_video_hint)
            mimeLabel.isNotEmpty() -> "$sizeText \u2022 $mimeLabel"
            else -> sizeText
        }
        val infoTv = YueTheme.text(this, infoLine, 12.5f, palette.textPrimary, medium = true).apply {
            setPadding(0, YueTheme.dp(this@YueBrowserActivity, 4f), 0, 0)
        }
        metaCard.addView(infoTv)
        body.addView(metaCard)

        if (contentLength <= 0L && (url.startsWith("http://") || url.startsWith("https://")) && !isHls && !isMpd &&
            !vn.tp.yue.downloads.DownloadHeaders.isSensitiveOrSignedUrl(url)
        ) {
            activityScope.launch(Dispatchers.IO) {
                val probe = DownloadCoordinator.probeRemoteMetaQuick(this@YueBrowserActivity, url, tab.url, isIncognito, effUa)
                if (probe != null) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            val shownName = nameEt.text?.toString()?.trim().orEmpty()
                            if (vn.tp.yue.downloads.YueFileType.shouldReplaceName(initialName, probe.filename) && shownName == initialName) {
                                nameEt.setText(probe.filename)
                            }
                            val currentName = nameEt.text?.toString()?.trim().orEmpty().ifBlank { initialName }
                            val sz = if (probe.totalBytes > 0L) DownloadCoordinator.formatSize(probe.totalBytes) else getString(R.string.download_size_unknown)
                            val m = vn.tp.yue.downloads.YueFileType.resolveMime(currentName, probe.mimeType.ifBlank { mimeLabel })
                            infoTv.text = if (m.isNotEmpty()) "$sz \u2022 $m" else sz
                        }
                    }
                }
            }
        }

        val actions = mutableListOf<YueDialogs.DialogAction>()
        actions += YueDialogs.DialogAction(getString(R.string.cancel), YueDialogs.ActionRole.SECONDARY)
        if (url.startsWith("http://") || url.startsWith("https://")) {
            actions += YueDialogs.DialogAction(getString(R.string.copy_link), YueDialogs.ActionRole.SECONDARY) {
                copyToClipboard(url)
            }
        }
        actions += YueDialogs.DialogAction(getString(R.string.download_btn_now), YueDialogs.ActionRole.PRIMARY) {
            executeDownload(nameEt.text?.toString()?.trim().orEmpty())
        }
        YueDialogs.showStyledDialog(
            ctx = this,
            palette = palette,
            title = getString(R.string.download_prompt_title),
            iconPath = YueIcons.DOWNLOAD,
            body = body,
            actions = actions
        )
    }

    private fun promptAndStartHlsDownload(playlistUrl: String, suggestedName: String, refererUrl: String, thumbUrl: String = "") {
        val cookie = if (!isIncognito && playlistUrl.startsWith("https://")) {
            CookieManager.getInstance().getCookie(playlistUrl) ?: ""
        } else ""
        val ua = UserAgentManager.cleanMobileUserAgent(this)
        activityScope.launch {
            val variants = kotlinx.coroutines.withContext(Dispatchers.IO) {
                val native = runCatching { YueNative.inspectHlsMaster(playlistUrl, refererUrl, cookie, ua) }.getOrDefault(emptyList())
                if (native.isNotEmpty()) native else fallbackInspectHlsMasterJvm(playlistUrl, refererUrl, cookie, ua)
            }
            if (isFinishing || isDestroyed) return@launch
            if (variants.size <= 1 && variants.none { it.audioUrl.isNotEmpty() }) {
                val single = variants.firstOrNull()
                DownloadCoordinator.startHlsDownload(
                    this@YueBrowserActivity,
                    single?.videoUrl ?: playlistUrl,
                    suggestedName,
                    refererUrl,
                    isIncognito,
                    extraAudioUrl = single?.audioUrl ?: "",
                    audioOnly = false,
                    thumbUrl = thumbUrl
                )
                return@launch
            }
            val menuItems = mutableListOf<YueDialogs.MenuItem>()
            for (v in variants) {
                val kbps = if (v.bandwidth > 0L) " (${v.bandwidth / 1000} kbps)" else ""
                menuItems += YueDialogs.MenuItem("${v.label}$kbps", YueIcons.DOWNLOAD) {
                    DownloadCoordinator.startHlsDownload(
                        this@YueBrowserActivity, v.videoUrl, suggestedName, refererUrl, isIncognito,
                        extraAudioUrl = v.audioUrl, audioOnly = false, thumbUrl = thumbUrl
                    )
                }
            }
            val firstAudio = variants.firstOrNull { it.audioUrl.isNotEmpty() }?.audioUrl
            if (!firstAudio.isNullOrEmpty()) {
                menuItems += YueDialogs.MenuItem(getString(R.string.media_audio_only), YueIcons.AUDIO) {
                    DownloadCoordinator.startHlsDownload(
                        this@YueBrowserActivity, firstAudio, suggestedName, refererUrl, isIncognito,
                        extraAudioUrl = "", audioOnly = true, thumbUrl = thumbUrl
                    )
                }
            }
            YueDialogs.showActionMenu(
                ctx = this@YueBrowserActivity,
                title = getString(R.string.media_pick_quality),
                iconPath = YueIcons.DOWNLOAD,
                palette = palette,
                items = menuItems
            )
        }
    }

    /** Kotlin HTTP fallback if native TLS/DNS fails to inspect an HLS master playlist. */
    private fun fallbackInspectHlsMasterJvm(
        playlistUrl: String,
        refererUrl: String,
        cookie: String,
        ua: String
    ): List<YueNative.HlsVariant> = runCatching {
        val conn = (vn.tp.yue.core.YueNetBypass.open(java.net.URL(playlistUrl)) as java.net.HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 8_000
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
            if (ua.isNotEmpty()) setRequestProperty("User-Agent", ua)
            if (refererUrl.isNotEmpty()) setRequestProperty("Referer", vn.tp.yue.media.SniffRules.refererHeader(refererUrl))
            if (cookie.isNotEmpty() && playlistUrl.startsWith("https://")) setRequestProperty("Cookie", cookie)
        }
        val text = try {
            if (conn.responseCode !in 200..299) return@runCatching emptyList()
            conn.inputStream.bufferedReader().use { it.readText().take(1024 * 1024) }
        } finally {
            conn.disconnect()
        }
        if (!text.contains("#EXT-X-STREAM-INF")) return@runCatching emptyList()
        val bwRx = Regex("(?<![A-Z-])BANDWIDTH=(\\d+)")
        val resRx = Regex("RESOLUTION=(\\d+)x(\\d+)")
        val lines = text.lines().map { it.trim() }
        val out = ArrayList<YueNative.HlsVariant>()
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            if (l.startsWith("#EXT-X-STREAM-INF:")) {
                val bw = bwRx.find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val rm = resRx.find(l)
                val label = if (rm != null) {
                    val w = rm.groupValues[1].toIntOrNull() ?: 0
                    val h = rm.groupValues[2].toIntOrNull() ?: 0
                    "${minOf(w, h).takeIf { it > 0 } ?: h}p"
                } else if (bw > 0L) "${bw / 1000} kbps" else "Video"
                var j = i + 1
                while (j < lines.size && (lines[j].isEmpty() || lines[j].startsWith('#'))) j++
                if (j < lines.size) {
                    out += YueNative.HlsVariant(label, bw, vn.tp.yue.downloads.YueDash.resolveUri(playlistUrl, lines[j]), "")
                }
                i = j
            }
            i++
        }
        out.sortedByDescending { it.bandwidth }
    }.getOrDefault(emptyList())

    private fun startBlobJsDownload(wv: WebView, blobUrl: String, filename: String, mimeType: String) {
        val urlJson = org.json.JSONObject.quote(blobUrl)
        val nameJson = org.json.JSONObject.quote(filename)
        val mimeJson = org.json.JSONObject.quote(mimeType)
        val idJson = org.json.JSONObject.quote("b_${java.util.UUID.randomUUID()}")
        val js =
            "(function(){try{" +
            "var tid=$idJson,fn=$nameJson,mt=$mimeJson;" +
            "fetch($urlJson).then(function(r){return r.blob();}).then(function(b){" +
            "var chunkBytes=393216;var off=0;var mime=b.type||mt;" +
            "if(b.size===0){window.__yueChannel&&window.__yueChannel.postMessage(JSON.stringify({type:'BLOB_CHUNK',transferId:tid,filename:fn,mimeType:mime,chunk:'',done:true}));return;}" +
            "function sendNext(){if(off>=b.size)return;" +
            "var slice=b.slice(off,off+chunkBytes);var isLast=(off+chunkBytes>=b.size);off+=chunkBytes;" +
            "var reader=new FileReader();" +
            "reader.onloadend=function(){var res=String(reader.result||'');var idx=res.indexOf(',');" +
            "if(idx<0){window.__yueChannel&&window.__yueChannel.postMessage(JSON.stringify({type:'BLOB_CHUNK',transferId:tid,error:true}));return;}" +
            "window.__yueChannel&&window.__yueChannel.postMessage(JSON.stringify({type:'BLOB_CHUNK',transferId:tid,filename:fn,mimeType:mime,chunk:res.slice(idx+1),done:isLast}));" +
            "if(!isLast)sendNext();};" +
            "reader.onerror=function(){window.__yueChannel&&window.__yueChannel.postMessage(JSON.stringify({type:'BLOB_CHUNK',transferId:tid,error:true}));};" +
            "reader.readAsDataURL(slice);}sendNext();" +
            "}).catch(function(){window.__yueChannel&&window.__yueChannel.postMessage(JSON.stringify({type:'BLOB_CHUNK',transferId:tid,error:true}));});" +
            "}catch(e){}})()"
        YueToast.show(this, getString(R.string.download_started), YueToast.Kind.DOWNLOAD)
        wv.evaluateJavascript(js, null)
    }

    private fun attachWebViewLongPressMenu(wv: WebView, tab: TabManager.BrowserTab) {
        wv.setOnLongClickListener {
            val hit = wv.hitTestResult
            val type = hit.type
            if (type != WebView.HitTestResult.IMAGE_TYPE &&
                type != WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE &&
                type != WebView.HitTestResult.SRC_ANCHOR_TYPE
            ) {
                return@setOnLongClickListener false
            }
            val msg = android.os.Message.obtain(android.os.Handler(android.os.Looper.getMainLooper()) { m ->
                val data = m.data
                val linkUrl = data?.getString("url").orEmpty().ifBlank {
                    if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) hit.extra.orEmpty() else ""
                }
                val imgUrl = data?.getString("src").orEmpty().ifBlank {
                    if (type == WebView.HitTestResult.IMAGE_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                        hit.extra.orEmpty()
                    } else ""
                }
                showWebContextMenu(tab, wv, linkUrl, imgUrl)
                true
            })
            wv.requestFocusNodeHref(msg)
            true
        }
    }

    private fun showWebContextMenu(tab: TabManager.BrowserTab, wv: WebView, linkUrl: String, imgUrl: String) {
        if (isFinishing || isDestroyed) return
        val items = mutableListOf<YueDialogs.MenuItem>()
        if (linkUrl.startsWith("http://") || linkUrl.startsWith("https://")) {
            items += YueDialogs.MenuItem(getString(R.string.lp_open_new_tab), YueIcons.PLUS) { openNewTab(linkUrl) }
            items += YueDialogs.MenuItem(getString(R.string.lp_open_incognito), YueIcons.INCOGNITO) {
                val i = Intent(this, YueIncognitoActivity::class.java).apply {
                    action = Intent.ACTION_SEND
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, linkUrl)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                prepareForInternalActivity()
                startActivity(i)
            }
            items += YueDialogs.MenuItem(getString(R.string.lp_download_link), YueIcons.DOWNLOAD) {
                val guessed = DownloadCoordinator.resolveSmartFileName(linkUrl, "", "", "")
                promptOrStartDownload(tab, wv, linkUrl, guessed, "", -1L)
            }
            items += YueDialogs.MenuItem(getString(R.string.copy_link), YueIcons.COPY) {
                copyToClipboard(linkUrl)
            }
        }
        if (imgUrl.isNotEmpty() && (imgUrl.startsWith("http://") || imgUrl.startsWith("https://") ||
                imgUrl.startsWith("data:") || imgUrl.startsWith("blob:"))
        ) {
            items += YueDialogs.MenuItem(getString(R.string.download_image), YueIcons.IMAGE) {
                val urlLeaf = vn.tp.yue.downloads.YueFileType.fileNameFromUrlPath(imgUrl)
                val imgMimeHint = vn.tp.yue.downloads.YueFileType.mimeForName(urlLeaf) ?: when {
                    imgUrl.contains("!nd_", ignoreCase = true) && imgUrl.contains("webp", ignoreCase = true) -> "image/webp"
                    imgUrl.contains("!nd_", ignoreCase = true) && imgUrl.contains("avif", ignoreCase = true) -> "image/avif"
                    imgUrl.contains("format/webp", ignoreCase = true) || imgUrl.contains("format=webp", ignoreCase = true) -> "image/webp"
                    imgUrl.contains("format/avif", ignoreCase = true) || imgUrl.contains("format=avif", ignoreCase = true) -> "image/avif"
                    imgUrl.contains("format/png", ignoreCase = true) || imgUrl.contains("format=png", ignoreCase = true) -> "image/png"
                    imgUrl.contains("format/gif", ignoreCase = true) || imgUrl.contains("format=gif", ignoreCase = true) -> "image/gif"
                    else -> "image/jpeg"
                }
                val imgName = DownloadCoordinator.resolveSmartFileName(imgUrl, "", imgMimeHint, "")
                promptOrStartDownload(tab, wv, imgUrl, imgName, imgMimeHint, -1L)
            }
            items += YueDialogs.MenuItem(getString(R.string.lp_view_image), YueIcons.EXTERNAL) {
                openNewTab(imgUrl)
            }
            if (!imgUrl.startsWith("data:")) {
                items += YueDialogs.MenuItem(getString(R.string.lp_copy_image_link), YueIcons.COPY) {
                    copyToClipboard(imgUrl)
                }
            }
        }
        if (items.isEmpty()) return
        val headerTitle = (linkUrl.ifBlank { imgUrl }).take(48)
        YueDialogs.showActionMenu(
            ctx = this,
            title = headerTitle,
            iconPath = if (imgUrl.isNotEmpty() && linkUrl.isEmpty()) YueIcons.IMAGE else YueIcons.EXTERNAL,
            palette = palette,
            items = items
        )
    }

    protected open fun onOpenShields() {
        prepareForInternalActivity()
        startActivity(Intent(this, YueShieldsActivity::class.java))
    }

    protected open fun onToggleElementBlocker() {
        val wv = tabManager.activeTab()?.webView ?: return
        YueToast.show(this, getString(R.string.shields_element_hint))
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
        /** Re-enables pinch zoom on pages whose viewport meta forbids it (accessibility). */
        private const val FORCE_ZOOM_JS = "(function(){var ms=document.querySelectorAll('meta[name=viewport]');" +
            "for(var i=0;i<ms.length;i++){var c=(ms[i].getAttribute('content')||'')" +
            ".replace(/(^|,)\\s*(user-scalable|maximum-scale|minimum-scale)\\s*=\\s*[^,]*/gi,'')" +
            ".replace(/^\\s*,/,'');ms[i].setAttribute('content',(c?c+',':'')+'user-scalable=yes,maximum-scale=5');}})()"
        private const val REQ_FILE_CHOOSER = 4501
        private const val REQ_VOICE = 4502
        private const val REQ_QR = 4503
        private const val REQ_SETTINGS = 4504
        private const val REQ_NOTIF_PERM = 4505
        private const val REQ_BOOKMARKS = 4506
        private const val REQ_HISTORY = 4507
        private const val REQ_AUTOFILL_AUTH = 4508
        private const val REQ_WEB_PERM = 4509

        private const val PULL_TO_REFRESH_GUARD_JS =
            "(function(){try{" +
            "if(window.__yuePtrInstalled)return;window.__yuePtrInstalled=1;" +
            "var send=function(b){try{if(window.__yuePtr&&window.__yuePtr.postMessage)window.__yuePtr.postMessage(b?'1':'0');}catch(_){}};" +
            "var isScrollable=function(el){if(!el||el.nodeType!==1)return false;" +
            "if(el.scrollHeight<=el.clientHeight+1)return false;" +
            "var ov=(getComputedStyle(el).overflowY||'').toLowerCase();" +
            "return ov==='auto'||ov==='scroll'||ov==='overlay';};" +
            "var isBlocked=function(target){" +
            "var se=document.scrollingElement||document.documentElement;" +
            "if((window.scrollY||0)>1||(se&&se.scrollTop>1))return true;" +
            "var h=(document.documentElement&&getComputedStyle(document.documentElement).overscrollBehaviorY)||'';" +
            "var bd=(document.body&&getComputedStyle(document.body).overscrollBehaviorY)||'';" +
            "if(h==='none'||bd==='none'||h==='contain'||bd==='contain')return true;" +
            "var el=target;" +
            "while(el&&el!==document&&el!==document.documentElement){" +
            "if(el.nodeType===1){var st=getComputedStyle(el);" +
            "if(st.overscrollBehaviorY==='none'||st.overscrollBehaviorY==='contain')return true;" +
            "if(el.scrollTop>1&&isScrollable(el))return true;}" +
            "el=el.parentElement;}return false;};" +
            "document.addEventListener('touchstart',function(e){send(isBlocked(e.target));},{passive:true,capture:true});" +
            "document.addEventListener('scroll',function(e){send(isBlocked(e.target===document?document.body:e.target));},{passive:true,capture:true});" +
            "}catch(_){}})();"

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

        private const val MENU_ASK_AYUE_ID = 0x5941
    }

    private fun buildAiFloatingFab(): FrameLayout {
        val ctx = this
        val container = FrameLayout(ctx).apply {
            contentDescription = getString(R.string.ai_shortcut_long)
            elevation = YueTheme.dp(ctx, 6f).toFloat()
            alpha = 0.92f
        }
        val iconSize = YueTheme.dp(ctx, 26f)
        aiFloatingFabIcon = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
        }
        container.addView(aiFloatingFabIcon, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))

        val touchSlop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startTransX = 0f
        var startTransY = 0f
        var moved = false

        container.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startTransX = v.translationX
                    startTransY = v.translationY
                    moved = false
                    aiFabDragging = false
                    v.alpha = 1f
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!moved && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                        moved = true
                        aiFabDragging = true
                    }
                    if (moved) {
                        val b = aiFabBounds()
                        v.translationX = (startTransX + dx).coerceIn(b[0], b[1])
                        v.translationY = (startTransY + dy).coerceIn(b[2], b[3])
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    aiFabDragging = false
                    v.alpha = 0.92f
                    if (!moved) {
                        openAiAssistant()
                    } else {
                        val b = aiFabBounds()
                        val rightSide = (v.translationX >= (b[0] + b[1]) * 0.5f)
                        val targetX = if (rightSide) b[1] else b[0]
                        val spanY = (b[3] - b[2]).coerceAtLeast(1f)
                        val ratio = ((v.translationY - b[2]) / spanY).coerceIn(0.12f, 0.90f)
                        vn.tp.yue.ai.YueAiKeyStore.saveBrowserFabPosition(ctx, rightSide, ratio)
                        v.animate()
                            .translationX(targetX)
                            .setDuration(220L)
                            .setInterpolator(vn.tp.yue.ui.YueMotion.DECELERATE)
                            .start()
                    }
                    true
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    aiFabDragging = false
                    v.alpha = 0.92f
                    positionAiFloatingFab()
                    true
                }
                else -> false
            }
        }
        applyAiFloatingFabPalette()
        refreshAiFloatingFabVisibility()
        return container
    }

    private fun aiFabBounds(
        topH: Int = if (::topChromeGroup.isInitialized && topChromeGroup.visibility == View.VISIBLE && !toolbarHost.isScrollHidden()) topChromeGroup.height else 0,
        botH: Int = if (::toolbarHost.isInitialized && toolbarHost.bottomSlot.visibility == View.VISIBLE && !toolbarHost.isScrollHidden()) toolbarHost.bottomSlot.height else 0
    ): FloatArray {
        val frameW = (if (::browserFrame.isInitialized && browserFrame.width > 0) browserFrame.width else resources.displayMetrics.widthPixels).toFloat()
        val frameH = (if (::browserFrame.isInitialized && browserFrame.height > 0) browserFrame.height else resources.displayMetrics.heightPixels).toFloat()
        val fabPx = YueTheme.dp(this, 44f).toFloat()
        val margin = YueTheme.dp(this, 10f).toFloat()
        val minX = margin
        val maxX = (frameW - fabPx - margin).coerceAtLeast(minX)
        val minY = topH.toFloat() + margin
        val maxY = (frameH - botH.toFloat() - fabPx - margin).coerceAtLeast(minY)
        return floatArrayOf(minX, maxX, minY, maxY)
    }

    private fun positionAiFloatingFab(
        topH: Int = if (::topChromeGroup.isInitialized && topChromeGroup.visibility == View.VISIBLE && !toolbarHost.isScrollHidden()) topChromeGroup.height else 0,
        botH: Int = if (::toolbarHost.isInitialized && toolbarHost.bottomSlot.visibility == View.VISIBLE && !toolbarHost.isScrollHidden()) toolbarHost.bottomSlot.height else 0
    ) {
        if (!::aiFloatingFab.isInitialized) return
        val bounds = aiFabBounds(topH, botH)
        val minX = bounds[0]
        val maxX = bounds[1]
        val minY = bounds[2]
        val maxY = bounds[3]
        val rightSide = vn.tp.yue.ai.YueAiKeyStore.isBrowserFabRightSide(this)
        val ratio = vn.tp.yue.ai.YueAiKeyStore.getBrowserFabYRatio(this)
        aiFloatingFab.translationX = if (rightSide) maxX else minX
        aiFloatingFab.translationY = minY + (maxY - minY) * ratio
    }

    private fun applyAiFloatingFabPalette() {
        if (!::aiFloatingFab.isInitialized || !::aiFloatingFabIcon.isInitialized) return
        val rimColor = YueTheme.withAlpha(palette.accent, 140)
        val bgSurface = YueTheme.withAlpha(palette.surface, if (palette.isDark) 218 else 235)
        val fabSkin = vn.tp.yue.ui.YueThemeEngine.activeSkin(this)
        if (!vn.tp.yue.ui.HonorLiquidGlassCompat.applyGlassIfActive(
                this,
                aiFloatingFab,
                bgSurface,
                palette.isDark,
                22f,
                vn.tp.yue.ui.HonorLiquidGlassCompat.styleFor(fabSkin)
            )
        ) {
            aiFloatingFab.background = YueTheme.ripple(this, bgSurface, 22f, palette.isDark, strokeColor = rimColor, strokeDp = 1.15f)
        }
        val starColor = if (palette.isDark) Color.WHITE else palette.accent
        aiFloatingFabIcon.setImageDrawable(YueIcons.ayueEmblem(this, palette.accent, starColor, 25f))
    }

    private fun refreshAiFloatingFabVisibility() {
        if (!::aiFloatingFab.isInitialized) return
        val inPip = if (Build.VERSION.SDK_INT >= 26) isInPictureInPictureMode else false
        val show = vn.tp.yue.ai.YueAiKeyStore.isBrowserFloatingButtonEnabled(this) &&
            activeCustomView == null &&
            !inPip
        aiFloatingFab.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun openAiAssistant(initialQuery: String = "") {
        val tab = tabManager.activeTab()
        val wv = tab?.webView
        if (tab == null || tab.isNtp || wv == null || !tab.url.startsWith("http")) {
            launchAiWithBrowserShot(initialQuery = initialQuery)
            return
        }
        wv.evaluateJavascript("(function(){try{return (document.body&&document.body.innerText?document.body.innerText:'').slice(0,60000);}catch(e){return '';}})()") { raw ->
            val excerpt = decodeEvaluateJsString(raw)
            launchAiWithBrowserShot(
                pageUrl = tab.url,
                pageTitle = tab.title,
                pageExcerpt = excerpt,
                initialQuery = initialQuery
            )
        }
    }

    private fun launchAiWithBrowserShot(
        pageUrl: String = "",
        pageTitle: String = "",
        pageExcerpt: String = "",
        initialQuery: String = ""
    ) {
        val launched = java.util.concurrent.atomic.AtomicBoolean(false)
        fun fire(shotPath: String) {
            if (!launched.compareAndSet(false, true) || isFinishing || isDestroyed) return
            prepareForInternalActivity()
            startActivity(
                vn.tp.yue.ui.YueAiChatActivity.createBrowserIntent(
                    ctx = this,
                    pageUrl = pageUrl,
                    pageTitle = pageTitle,
                    pageExcerpt = pageExcerpt,
                    screenshotPath = shotPath,
                    autoAttachScreen = false,
                    initialQuery = initialQuery
                )
            )
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ fire("") }, 1200L)
        val shotName = vn.tp.yue.ai.YueScreenCaptureHelper.uniqueCaptureName("ayue_browser")
        vn.tp.yue.ai.YueScreenCaptureHelper.captureWindowToCache(this, shotName) { path ->
            fire(path)
        }
    }

    override fun onActionModeStarted(mode: android.view.ActionMode?) {
        super.onActionModeStarted(mode)
        val tab = tabManager.activeTab()
        val wv = tab?.webView ?: return
        if (tab.isNtp) return
        val menu = mode?.menu ?: return
        if (menu.findItem(MENU_ASK_AYUE_ID) != null) return
        menu.add(0, MENU_ASK_AYUE_ID, 0, getString(R.string.ai_ask_ayue)).setOnMenuItemClickListener {
            wv.evaluateJavascript("(function(){try{return String(window.getSelection()||'');}catch(e){return '';}})()") { raw ->
                val selected = decodeEvaluateJsString(raw).trim()
                mode.finish()
                if (selected.isNotEmpty()) {
                    startActivity(
                        Intent(this, vn.tp.yue.ui.YueProcessTextActivity::class.java).apply {
                            action = Intent.ACTION_PROCESS_TEXT
                            type = "text/plain"
                            putExtra(Intent.EXTRA_PROCESS_TEXT, selected)
                        }
                    )
                } else {
                    openAiAssistant()
                }
            }
            true
        }
    }
}
