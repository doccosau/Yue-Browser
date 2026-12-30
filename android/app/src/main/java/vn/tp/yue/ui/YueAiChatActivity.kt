package vn.tp.yue.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import java.util.Locale
import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import vn.tp.yue.R
import vn.tp.yue.ai.AgentActionCard
import vn.tp.yue.ai.AiMessage
import vn.tp.yue.ai.YueAgentTools
import vn.tp.yue.ai.YueEcosystemBridge
import vn.tp.yue.ai.YueWeatherHelper
import vn.tp.yue.ai.AiModelTier
import vn.tp.yue.ai.AiPageContext
import vn.tp.yue.ai.AiPersona
import vn.tp.yue.ai.AiProvider
import vn.tp.yue.ai.YueAiClient
import vn.tp.yue.ai.YueAiModelCatalog
import vn.tp.yue.ai.YueSkillHub
import vn.tp.yue.ai.YueAiEcosystemKnowledge
import vn.tp.yue.ai.YueAiKeyStore
import vn.tp.yue.ai.YueAiRepository
import vn.tp.yue.ai.YueAiSpeechInput
import vn.tp.yue.ai.YueAiVoiceEngine
import vn.tp.yue.ai.YueDeviceAssistants
import vn.tp.yue.ai.YueLocalActionRouter
import vn.tp.yue.ai.YueScreenCaptureHelper
import vn.tp.yue.ai.YueScreenCaptureService
import vn.tp.yue.core.YueBrowserActivity
import java.io.ByteArrayOutputStream

/**
 * A Yue — YOYO / Gemini-style Floating Blur Overlay & Expandable AI Agent Workspace:
 * - Launches as a translucent Frosted Glass bottom overlay over browser/other apps (Compact <-> Fullscreen)
 * - Opens with YueAuroraView (light rising along the screen edges, halo around the sheet) and a live voice wave
 * - Renders Markdown + Code Cards + interactive Action Cards + Follow-up chips
 * - Uses Multi-Service Auto-Failover Pool (Gemini, Gemma 4, Groq, OpenRouter, NVIDIA, Mistral, DeepSeek)
 */
class YueAiChatActivity : Activity() {

    private lateinit var palette: YueTheme.Palette
    private lateinit var repo: YueAiRepository
    private lateinit var voiceEngine: YueAiVoiceEngine
    private lateinit var speechInput: YueAiSpeechInput

    private val scopeJob = SupervisorJob()
    private val uiScope = CoroutineScope(Dispatchers.Main + scopeJob)
    private var activeJob: Job? = null

    private lateinit var scrimRoot: FrameLayout
    private lateinit var sheetCard: LinearLayout
    private lateinit var auroraView: YueAuroraView
    private lateinit var waveView: YueVoiceWaveView
    private lateinit var stage: FrameLayout
    private lateinit var composerBar: View
    private lateinit var brandBadge: ImageView
    /** Parts that slide in one after another while the sheet unfolds. */
    private var unfoldParts: List<View> = emptyList()
    private var cardBase: GradientDrawable? = null
    private var sheetAnim: ValueAnimator? = null
    /** 0 = floating sheet, 1 = fills the screen. */
    private var expandT = 0f
    /** 1 = folded down to the composer, 0 = fully open. */
    private var foldT = 0f
    private var cardRadiusPx = 0f
    private var imeAnimating = false
    private var inFront = false
    private var backReg: YueBack.Registration? = null
    private lateinit var dragHandle: View
    private lateinit var expandBtn: ImageView
    private lateinit var messagesScroll: ScrollView
    private lateinit var messagesCol: LinearLayout
    private lateinit var emptyStateBox: LinearLayout
    private lateinit var inputEt: EditText
    private lateinit var sendBtn: ImageView
    private lateinit var micBtn: ImageView
    private lateinit var imageBtn: ImageView
    private lateinit var attachPageChip: TextView
    private lateinit var compareTabsChip: TextView
    private lateinit var searchChip: TextView
    private lateinit var statusLineTv: TextView
    private lateinit var pendingImageChip: TextView
    private lateinit var imageActionsScroll: HorizontalScrollView

    private var activeThemeIdSnapshot: String = ""
    private var currentSessionId: Long = -1L
    private var messages: MutableList<AiMessage> = ArrayList()
    private var availablePageContext: AiPageContext? = null
    private var attachPageEnabled: Boolean = false
    private var lastInputWasVoice: Boolean = false
    private var lastTurnSpoke: Boolean = false
    private var isSpeaking: Boolean = false
    private var isExpandedFullscreen: Boolean = false
    private var overlayRequested: Boolean = true
    private var isDismissing: Boolean = false
    private var pendingImageBase64: String? = null
    private var capturedScreenPath: String = ""
    private var screenCaptureConsumed: Boolean = false
    private var pendingCaptureTranslate: Boolean = false
    private var pendingCameraUri: Uri? = null
    private var lastPromptAskedSmartActions: Boolean = false
    private var lastWeatherBrief: YueWeatherHelper.WeatherBrief? = null
    private var weatherFetchFinished: Boolean = false
    private var deferAutoVoiceForLocPerm: Boolean = false
    private var lastLocPermState: Boolean = false
    private var lastLocServiceState: Boolean = false
    private var nhacQuanNowPlaying: String = ""

    private var streamingBubbleTv: TextView? = null
    private var thinkingView: YueLunarThinkingView? = null
    private var streamingBubbleBox: LinearLayout? = null
    private var streamingWrapper: LinearLayout? = null
    private val pendingCards = ArrayList<AgentActionCard>()
    private var lastUsedModel: String = ""
    private var lastSuggestedSkillTopic: String? = null
    private val speakerBtns = ArrayList<ImageView>()
    private var companionHintTv: TextView? = null
    private var companionHintIdx = 0
    private val companionTicker = object : Runnable {
        override fun run() {
            val tv = companionHintTv ?: return
            if (isFinishing || isDestroyed || messages.isNotEmpty() || emptyStateBox.visibility != View.VISIBLE) return
            val hints = listOf(
                getString(R.string.ai_hint_1),
                getString(R.string.ai_hint_2),
                getString(R.string.ai_hint_3),
                getString(R.string.ai_hint_4)
            )
            companionHintIdx = (companionHintIdx + 1) % hints.size
            tv.animate().alpha(0f).setDuration(140L).withEndAction {
                tv.text = hints[companionHintIdx]
                tv.animate().alpha(1f).setDuration(180L).start()
            }.start()
            tv.postDelayed(this, 6_500L)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
        palette = YueTheme.resolve(this, false)
        activeThemeIdSnapshot = YueThemeEngine.activeThemeId(this)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        // The scrim does the dimming, so it can fade together with the light.
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        layoutEdgeToEdge()

        overlayRequested = intent?.getBooleanExtra(EXTRA_OVERLAY_MODE, YueAiKeyStore.isFloatingOverlayMode(this))
            ?: YueAiKeyStore.isFloatingOverlayMode(this)
        isExpandedFullscreen = !overlayRequested

        repo = YueAiRepository(this)
        lastWeatherBrief = YueWeatherHelper.getCachedBrief(this)
        voiceEngine = YueAiVoiceEngine(
            context = this,
            onSpeakingChanged = { speaking ->
                isSpeaking = speaking
                updateSpeakerButtons()
                refreshGlowState()
            },
            onAllDone = {
                refreshGlowState()
                if (inFront &&
                    lastTurnSpoke &&
                    YueAiKeyStore.isContinuousVoice(this) &&
                    activeJob == null
                ) {
                    sheetCard.postDelayed({
                        if (inFront && !isFinishing && !isDestroyed && !isDismissing && activeJob == null && speechInput.hasMicPermission()) {
                            speechInput.start(REQ_VOICE_FALLBACK)
                        }
                    }, 160L)
                }
            }
        )
        speechInput = YueAiSpeechInput(
            activity = this,
            onListeningChanged = { listening ->
                updateMicVisual(listening)
                refreshGlowState()
            },
            onRmsLevel = { rms ->
                auroraView.updateRmsDb(rms)
                waveView.updateRmsDb(rms)
            },
            onPartialText = { partial ->
                inputEt.setText(partial)
                inputEt.setSelection(partial.length)
            },
            onResultText = { spoken ->
                if (YueLocalActionRouter.isVoiceStopCommand(spoken)) {
                    lastTurnSpoke = false
                    voiceEngine.stopSpeaking()
                    speechInput.stop()
                    YueToast.show(this, getString(R.string.ai_voice_loop_ended))
                    return@YueAiSpeechInput
                }
                lastInputWasVoice = true
                inputEt.setText(spoken)
                sendCurrentMessage()
            },
            onErrorMsg = { msg -> if (inFront && !isDismissing) YueToast.show(this, msg) }
        )

        lastLocPermState = YueWeatherHelper.hasLocationPermission(this)
        lastLocServiceState = YueWeatherHelper.isLocationServiceEnabled(this)
        val shouldAutoPromptLoc = !lastLocPermState && !YueWeatherHelper.wasLocationPrompted(this)
        deferAutoVoiceForLocPerm = shouldAutoPromptLoc

        buildUi()
        applyWindowLayoutMode()
        playOpen()
        registerBack()
        handleIncomingIntent(intent)
        refreshLiveSmartBriefAsync()
        if (shouldAutoPromptLoc) {
            sheetCard.postDelayed({
                if (!isFinishing && !isDestroyed && !isDismissing && !YueWeatherHelper.hasLocationPermission(this)) {
                    YueWeatherHelper.markLocationPrompted(this)
                    requestPermissions(
                        arrayOf(
                            android.Manifest.permission.ACCESS_COARSE_LOCATION,
                            android.Manifest.permission.ACCESS_FINE_LOCATION
                        ),
                        REQ_LOCATION_PERMISSION
                    )
                }
            }, 420L)
        }
        uiScope.launch(Dispatchers.IO) {
            repo.seedDefaultSkillsIfEmpty()
            YueAiClient.prewarm(this@YueAiChatActivity)
            YueAiEcosystemKnowledge.refreshManifestIfStale(this@YueAiChatActivity)
            YueAiModelCatalog.refreshIfStale(this@YueAiChatActivity)
            runCatching { YueSkillHub.refreshIfStale(this@YueAiChatActivity) }
            runCatching { YueDeviceAssistants.refreshIfStale(this@YueAiChatActivity) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val wasLeaving = isDismissing
        isDismissing = false
        overlayRequested = intent.getBooleanExtra(EXTRA_OVERLAY_MODE, YueAiKeyStore.isFloatingOverlayMode(this))
        val wasExpanded = isExpandedFullscreen
        isExpandedFullscreen = !overlayRequested
        when {
            wasLeaving -> {
                applyWindowLayoutMode()
                playOpen()
            }
            wasExpanded != isExpandedFullscreen -> morphSheet()
            else -> auroraView.open()
        }
        handleIncomingIntent(intent)
        refreshLiveSmartBriefAsync()
    }

    override fun onResume() {
        super.onResume()
        inFront = true
        val livePalette = YueTheme.resolve(this, false)
        val liveThemeId = YueThemeEngine.activeThemeId(this)
        if (livePalette != palette || liveThemeId != activeThemeIdSnapshot) {
            palette = livePalette
            activeThemeIdSnapshot = liveThemeId
            buildUi()
            applyWindowLayoutMode()
            renderMessages()
        } else {
            renderEmptyStateCard()
            updateModeChips()
        }
        val curPerm = YueWeatherHelper.hasLocationPermission(this)
        val curSvc = YueWeatherHelper.isLocationServiceEnabled(this)
        val locBecameAvailable = (!lastLocPermState && curPerm) || (!lastLocServiceState && curSvc)
        lastLocPermState = curPerm
        lastLocServiceState = curSvc
        refreshLiveSmartBriefAsync(forceWeather = locBecameAvailable)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val livePalette = YueTheme.resolve(this, false, newConfig.uiMode)
        if (livePalette != palette) {
            palette = livePalette
            buildUi()
            applyWindowLayoutMode()
            renderMessages()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        dismissSmoothly()
    }

    /** Android 13+ never calls [onBackPressed]: the back swipe pulls the sheet down, letting go closes it. */
    private fun registerBack() {
        backReg = YueBack.register(this, object : YueBack.Handler {
            override fun canHandle() = true
            override fun onProgress(progress: Float) {
                if (isDismissing || keyboardShown()) return
                sheetAnim?.cancel()
                sheetCard.alpha = 1f
                scrimRoot.alpha = 1f
                sheetCard.translationY = dp(40f) * progress
                if (!isExpandedFullscreen) setFold(0.22f * progress)
                auroraView.invalidate()
            }
            override fun onCancel() {
                if (!isDismissing && !keyboardShown()) settleSheet()
            }
            override fun onBack() {
                if (keyboardShown()) {
                    getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                        ?.hideSoftInputFromWindow(inputEt.windowToken, 0)
                } else {
                    dismissSmoothly()
                }
            }
        })
    }

    private fun keyboardShown(): Boolean = android.os.Build.VERSION.SDK_INT >= 30 &&
        stage.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true

    private fun refreshLiveSmartBriefAsync(forceWeather: Boolean = false) {
        uiScope.launch(Dispatchers.IO) {
            val freshWx = YueWeatherHelper.refreshIfStale(this@YueAiChatActivity, forceWeather)
            val firstFinish = !weatherFetchFinished
            weatherFetchFinished = true
            val nqPlaying = runCatching {
                if (YueEcosystemBridge.isNhacQuanBridgeReady(this@YueAiChatActivity)) {
                    val st = YueEcosystemBridge.getStatus(this@YueAiChatActivity)
                    if (st.ok && st.rawJson.optBoolean("playing", false)) {
                        st.rawJson.optString("title").trim()
                    } else ""
                } else ""
            }.getOrDefault("")
            val wxChanged = freshWx != null && (freshWx.updatedMs != lastWeatherBrief?.updatedMs || forceWeather)
            val nqChanged = nqPlaying != nhacQuanNowPlaying
            if (wxChanged) lastWeatherBrief = freshWx
            if (nqChanged) nhacQuanNowPlaying = nqPlaying
            if (wxChanged || nqChanged || (firstFinish && lastWeatherBrief == null)) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && messages.isEmpty()) {
                        renderEmptyStateCard()
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun dismissSmoothly() {
        if (isDismissing || isFinishing || isDestroyed) return
        isDismissing = true
        speechInput.stop()
        voiceEngine.stopSpeaking()
        sheetAnim?.cancel()
        val fromY = sheetCard.translationY
        val fromFold = foldT
        val fromBlur = blurNow
        val fold = !isExpandedFullscreen
        sheetAnim = YueMotion.animate(0f, 1f, CLOSE_MS, LINEAR, onEnd = {
            finish()
            overridePendingTransition(0, 0)
        }) { t ->
            val e = YueMotion.STANDARD.getInterpolation(t)
            if (fold) setFold(fromFold + (0.8f - fromFold) * e)
            sheetCard.translationY = fromY + dp(if (fold) 56f else 40f) * e
            sheetCard.alpha = 1f - ((t - 0.35f) / 0.65f).coerceIn(0f, 1f)
            scrimRoot.alpha = 1f - ((t - 0.25f) / 0.75f).coerceIn(0f, 1f)
            setBackdropBlur((fromBlur * (1f - e)).toInt())
            auroraView.invalidate()
        }
    }

    override fun onPause() {
        inFront = false
        speechInput.stop()
        voiceEngine.stopSpeaking()
        thinkingView?.stop()
        super.onPause()
    }

    override fun onDestroy() {
        companionHintTv?.removeCallbacks(companionTicker)
        thinkingView?.stop()
        thinkingView = null
        sheetAnim?.cancel()
        backReg?.release()
        activeJob?.cancel()
        scopeJob.cancel()
        YueScreenCaptureService.onResult = null
        if (capturedScreenPath.isNotBlank() && !screenCaptureConsumed) {
            runCatching {
                val f = java.io.File(capturedScreenPath)
                if (f.parentFile == cacheDir) f.delete()
            }
        }
        voiceEngine.release()
        speechInput.release()
        super.onDestroy()
    }

    private fun buildUi() {
        val skin = YueThemeEngine.activeSkin(this)
        val composerRadius = (skin?.pillRadiusDp ?: 22f).coerceIn(16f, 26f)

        scrimRoot = FrameLayout(this).apply {
            setOnClickListener {
                if (!isExpandedFullscreen) dismissSmoothly()
            }
        }
        auroraView = YueAuroraView(this).apply { setPalette(palette) }
        stage = SheetStage().apply {
            clipToPadding = false
            clipChildren = false
        }
        followInsets(stage)

        sheetCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener { }
        }

        dragHandle = View(this).apply {
            background = YueTheme.rounded(YueTheme.withAlpha(palette.textSecondary, 90), 2f, this@YueAiChatActivity)
            layoutParams = FrameLayout.LayoutParams(dp(36f), dp(4f), Gravity.CENTER)
        }
        val dragArea = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(22f))
            addView(dragHandle)
        }
        followDrag(dragArea)
        sheetCard.addView(dragArea)

        // Compact header bar with Brand + Expand/Collapse + Actions
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(2f), dp(10f), dp(6f))
        }
        brandBadge = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            val starTint = if (palette.isDark) Color.WHITE else palette.accent
            setImageDrawable(YueIcons.ayueEmblem(this@YueAiChatActivity, palette.accent, starTint, 24f))
            layoutParams = LinearLayout.LayoutParams(dp(28f), dp(28f)).apply { marginEnd = dp(6f) }
        }
        val titleTv = YueTheme.text(this, getString(R.string.ai_ayue_title), 17f, palette.textPrimary, medium = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        expandBtn = headerIconBtn(YueIcons.CHEVRON_UP, R.string.ai_expand_collapse) {
            isExpandedFullscreen = !isExpandedFullscreen
            morphSheet()
        }
        topBar.addView(brandBadge)
        topBar.addView(titleTv)
        topBar.addView(expandBtn)
        topBar.addView(headerIconBtn(YueIcons.PLUS, R.string.ai_new_chat) { startNewChat() })
        topBar.addView(headerIconBtn(YueIcons.HISTORY, R.string.ai_history) {
            YueAiDialogs.showHistorySheet(
                activity = this,
                palette = palette,
                repo = repo,
                onSelect = { session -> loadSession(session.id) },
                onDeletedCurrent = { deletedId ->
                    if (deletedId == currentSessionId) startNewChat()
                }
            )
        })
        topBar.addView(headerIconBtn(YueIcons.SETTINGS, R.string.ai_settings_title) {
            startActivity(YueSettingsActivity.createIntent(this, YueSettingsActivity.PAGE_KEY_AI))
        })
        topBar.addView(headerIconBtn(YueIcons.CLOSE, R.string.close) {
            dismissSmoothly()
        })
        sheetCard.addView(topBar)

        // Streamlined Context Strip (no manual Fast/Smart, Persona, or Voice toggle clutter)
        val stripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(14f), 0, dp(14f), dp(6f))
        }
        val stripRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val translateScreenChip = buildPillChip {
            onTranslateScreenRequested()
        }.apply {
            text = getString(R.string.ai_chip_translate_screen)
            setTextColor(palette.textPrimary)
            background = YueTheme.ripple(this@YueAiChatActivity, palette.pillBg, 14f, palette.isDark)
        }
        val screenshotChip = buildPillChip {
            onScreenshotRequested()
        }.apply {
            text = getString(R.string.ai_chip_screenshot)
            setTextColor(palette.textPrimary)
            background = YueTheme.ripple(this@YueAiChatActivity, palette.pillBg, 14f, palette.isDark)
        }
        attachPageChip = buildPillChip {
            attachPageEnabled = !attachPageEnabled
            updateModeChips()
        }
        compareTabsChip = buildPillChip {
            inputEt.setText("So s\u00E1nh c\u00E1c tab \u0111ang m\u1EDF nh\u00E9 A Yue")
            sendCurrentMessage()
        }.apply {
            text = getString(R.string.ai_compare_tabs_chip)
            visibility = View.GONE
            setTextColor(palette.textPrimary)
            background = YueTheme.ripple(this@YueAiChatActivity, palette.pillBg, 14f, palette.isDark)
        }
        searchChip = buildPillChip {
            val next = !YueAiKeyStore.isSearchGroundingEnabled(this)
            YueAiKeyStore.setSearchGroundingEnabled(this, next)
            updateModeChips()
        }
        val assistantsChip = buildPillChip {
            YueAiDialogs.showDeviceAssistantsSheet(this, palette, inputEt.text.toString())
        }.apply {
            text = getString(R.string.ai_device_assistants)
            setTextColor(palette.textPrimary)
            background = YueTheme.ripple(this@YueAiChatActivity, palette.pillBg, 14f, palette.isDark)
        }
        stripRow.addView(translateScreenChip)
        stripRow.addView(screenshotChip)
        stripRow.addView(attachPageChip)
        stripRow.addView(compareTabsChip)
        stripRow.addView(searchChip)
        stripRow.addView(assistantsChip)
        stripScroll.addView(stripRow)
        sheetCard.addView(stripScroll)

        // Messages area
        messagesScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(4f), dp(14f), dp(10f))
        }
        emptyStateBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        messagesCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(emptyStateBox)
        container.addView(messagesCol)
        messagesScroll.addView(container)
        sheetCard.addView(messagesScroll)

        statusLineTv = TextView(this).apply {
            visibility = View.GONE
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f), 0, dp(4f))
        }
        waveView = YueVoiceWaveView(this).apply {
            setPalette(palette)
            layoutParams = LinearLayout.LayoutParams(dp(27f), dp(18f)).apply {
                marginEnd = dp(10f)
                topMargin = dp(2f)
                bottomMargin = dp(4f)
            }
        }
        sheetCard.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), 0, dp(18f), 0)
            addView(waveView)
            addView(statusLineTv)
        })

        val imgActRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14f), 0, dp(14f), dp(4f))
        }
        val isViUi = YueLocaleHelper.activeLanguageCode(this).equals("vi", ignoreCase = true)
        fun quickImgChip(labelRes: Int, onTap: () -> Unit) {
            imgActRow.addView(buildPillChip { onTap() }.apply {
                text = getString(labelRes)
                setTextColor(palette.textPrimary)
                background = YueTheme.ripple(this@YueAiChatActivity, palette.pillBg, 12f, palette.isDark)
            })
        }
        quickImgChip(R.string.ai_cts_find_price) {
            inputEt.setText(vn.tp.yue.ai.YueAiQuickSkills.findAndComparePrompt(isViUi))
            sendCurrentMessage()
        }
        quickImgChip(R.string.ai_cts_translate_region) {
            val p = capturedScreenPath
            if (p.isNotBlank() && java.io.File(p).isFile) YueScreenTranslateActivity.start(this, p)
        }
        quickImgChip(R.string.ai_cts_ocr) {
            inputEt.setText(vn.tp.yue.ai.YueAiQuickSkills.ocrPrompt(isViUi))
            sendCurrentMessage()
        }
        quickImgChip(R.string.ai_cts_csv) {
            inputEt.setText(vn.tp.yue.ai.YueAiQuickSkills.ocrPrompt(isViUi, asCsv = true))
            sendCurrentMessage()
        }
        quickImgChip(R.string.ai_cts_solve) {
            inputEt.setText(vn.tp.yue.ai.YueAiQuickSkills.solvePrompt(isViUi))
            sendCurrentMessage()
        }
        quickImgChip(R.string.ai_cts_smart_actions) {
            lastPromptAskedSmartActions = true
            inputEt.setText(vn.tp.yue.ai.YueAiQuickSkills.smartActionsPrompt(isViUi))
            sendCurrentMessage()
        }
        quickImgChip(R.string.ai_cts_safety) {
            inputEt.setText(vn.tp.yue.ai.YueAiQuickSkills.safetyCheckPrompt(isViUi))
            sendCurrentMessage()
        }
        imageActionsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(imgActRow)
        }
        sheetCard.addView(imageActionsScroll)

        pendingImageChip = TextView(this).apply {
            visibility = View.GONE
            text = getString(R.string.ai_image_attached)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            background = YueTheme.ripple(this@YueAiChatActivity, palette.accent, 12f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(16f), 0, dp(16f), dp(4f))
            }
            setOnClickListener {
                pendingImageBase64 = null
                visibility = View.GONE
                imageActionsScroll.visibility = View.GONE
            }
        }
        sheetCard.addView(pendingImageChip)

        // Bottom Composer
        val composerWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            if (skin?.honorLiquidGlass == true && skin.useBaseUiColors) {
                background = HonorLiquidGlassCompat.makeFrostMistDrawable(
                    this@YueAiChatActivity,
                    palette.pillBg,
                    palette.accent,
                    composerRadius,
                    palette.isDark,
                    opacity = if (palette.isDark) 0.56f else 0.68f,
                    withStroke = true
                )
            } else {
                background = YueTheme.rounded(palette.pillBg, composerRadius, this@YueAiChatActivity)
                if (skin?.honorLiquidGlass == true) {
                    foreground = HonorLiquidGlassCompat.rimDrawable(this@YueAiChatActivity, composerRadius)
                }
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(12f), dp(4f), dp(12f), dp(10f))
            }
        }
        micBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(40f))
            background = YueTheme.ripple(this@YueAiChatActivity, Color.TRANSPARENT, 20f, palette.isDark)
            setOnClickListener { onMicClicked() }
        }
        imageBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueAiChatActivity, YueIcons.IMAGE, palette.textSecondary, 19f))
            background = YueTheme.ripple(this@YueAiChatActivity, Color.TRANSPARENT, 20f, palette.isDark)
            contentDescription = getString(R.string.ai_attach_image)
            layoutParams = LinearLayout.LayoutParams(dp(38f), dp(40f))
            setOnClickListener { showAttachMenu() }
        }
        inputEt = EditText(this).apply {
            hint = getString(R.string.ai_input_hint)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = null
            maxLines = 4
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus && speechInput.isListening) speechInput.stop()
            }
            setOnClickListener {
                if (speechInput.isListening) speechInput.stop()
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    lastInputWasVoice = false
                    sendCurrentMessage()
                    true
                } else false
            }
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        sendBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(40f))
            setOnClickListener {
                if (activeJob != null) {
                    activeJob?.cancel()
                    activeJob = null
                    voiceEngine.finishStreamingSession()
                    updateSendButton(false)
                    refreshGlowState()
                } else {
                    lastInputWasVoice = false
                    sendCurrentMessage()
                }
            }
        }
        composerWrap.addView(micBtn)
        composerWrap.addView(imageBtn)
        composerWrap.addView(inputEt)
        composerWrap.addView(sendBtn)
        sheetCard.addView(composerWrap)

        composerBar = composerWrap
        unfoldParts = listOf(dragArea, topBar, stripScroll, messagesScroll)
        sheetCard.outlineProvider = sheetOutline
        sheetCard.clipToOutline = true
        auroraView.attachSheet(sheetCard)
        stage.addView(sheetCard)
        scrimRoot.addView(auroraView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        scrimRoot.addView(stage, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        updateMicVisual(false)
        updateSendButton(false)
        updateModeChips()
        renderEmptyStateCard()
        setContentView(scrimRoot)
    }

    /** Holds the sheet at the bottom: 58 % of the screen when floating, everything when expanded. */
    private inner class SheetStage : FrameLayout(this@YueAiChatActivity) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val full = MeasureSpec.getSize(heightMeasureSpec)
            val room = full - paddingTop - paddingBottom
            val gap = (dp(8f) * (1f - expandT)).toInt()
            val floating = (full * 0.58f).toInt().coerceAtLeast(dp(376f)).coerceAtMost(room - gap)
            (sheetCard.layoutParams as LayoutParams).apply {
                width = LayoutParams.MATCH_PARENT
                height = (floating + (room - floating) * expandT).toInt().coerceAtLeast(0)
                gravity = Gravity.BOTTOM
                setMargins(gap, 0, gap, gap)
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private val sheetOutline = object : android.view.ViewOutlineProvider() {
        override fun getOutline(view: View, outline: android.graphics.Outline) {
            val side = (dp(10f) * foldT).toInt()
            outline.setRoundRect(side, foldTop().toInt(), view.width - side, view.height, cardRadiusPx * (1f - expandT))
        }
    }

    /** How much of the sheet's top is still folded away; what remains is the composer. */
    private fun foldTop(): Float {
        val keep = composerBar.height + dp(22f)
        return ((sheetCard.height - keep) * foldT).coerceAtLeast(0f)
    }

    private fun setFold(value: Float) {
        foldT = value.coerceIn(0f, 1f)
        auroraView.sheetFold = foldTop()
        sheetCard.invalidateOutline()
    }

    private fun setExpand(value: Float) {
        expandT = value.coerceIn(0f, 1f)
        val radius = cardRadiusPx * (1f - expandT)
        cardBase?.cornerRadius = radius
        auroraView.sheetRadius = radius
        scrimRoot.setBackgroundColor(
            android.animation.ArgbEvaluator().evaluate(expandT, overlayScrim(), expandedCanvas()) as Int
        )
        sheetCard.invalidateOutline()
        stage.requestLayout()
        auroraView.invalidate()
    }

    private fun overlayScrim(): Int = if (palette.isDark) 0x8F000000.toInt() else 0x70000000

    private fun expandedCanvas(): Int {
        val skin = YueThemeEngine.activeSkin(this)
        val canvasBg = YueTheme.settingsCanvas(palette)
        return if (skin?.honorLiquidGlass == true && HonorLiquidGlassCompat.shouldUseWindowBlur(this)) {
            YueTheme.withAlpha(canvasBg, skin.toolbarAlpha)
        } else {
            canvasBg
        }
    }

    private var blurNow = 0

    /** Blurs what is behind the window; follows the sheet, so it never snaps on or off. */
    private fun setBackdropBlur(radius: Int) {
        if (android.os.Build.VERSION.SDK_INT < 31 || radius == blurNow) return
        blurNow = radius
        runCatching { window.setBackgroundBlurRadius(radius) }
    }

    private fun backdropBlurGoal(): Int {
        if (!HonorLiquidGlassCompat.shouldUseWindowBlur(this)) return 0
        return if (!isExpandedFullscreen || YueThemeEngine.activeSkin(this)?.honorLiquidGlass == true) {
            HonorLiquidGlassCompat.windowBlurRadiusPx(this, BACKDROP_BLUR_DP)
        } else 0
    }

    @Suppress("DEPRECATION")
    private fun layoutEdgeToEdge() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
    }

    /** The light and the scrim run under the system bars; only the sheet keeps clear of them and the keyboard. */
    private fun followInsets(target: View) {
        fun pad(insets: android.view.WindowInsets) {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val sys = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(android.view.WindowInsets.Type.ime())
                target.setPadding(sys.left, sys.top, sys.right, maxOf(sys.bottom, ime.bottom))
            } else {
                @Suppress("DEPRECATION")
                target.setPadding(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom
                )
            }
        }
        imeAnimating = false
        target.setOnApplyWindowInsetsListener { _, insets ->
            if (!imeAnimating) pad(insets)
            insets
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            target.setWindowInsetsAnimationCallback(object : android.view.WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
                private fun isIme(a: android.view.WindowInsetsAnimation) =
                    a.typeMask and android.view.WindowInsets.Type.ime() != 0

                override fun onPrepare(animation: android.view.WindowInsetsAnimation) {
                    if (isIme(animation)) imeAnimating = true
                }

                override fun onProgress(
                    insets: android.view.WindowInsets,
                    running: MutableList<android.view.WindowInsetsAnimation>
                ): android.view.WindowInsets {
                    if (imeAnimating) {
                        pad(insets)
                        auroraView.invalidate()
                    }
                    return insets
                }

                override fun onEnd(animation: android.view.WindowInsetsAnimation) {
                    if (!isIme(animation)) return
                    imeAnimating = false
                    target.rootWindowInsets?.let { pad(it) }
                    target.post { auroraView.invalidate() }
                }
            })
        }
        target.requestApplyInsets()
    }

    /** The handle: pull down to leave (or shrink), flick up to fill the screen. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun followDrag(handle: View) {
        var startY = 0f
        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> startY = ev.rawY
                android.view.MotionEvent.ACTION_MOVE -> if (!isDismissing) {
                    val dy = ev.rawY - startY
                    sheetCard.translationY = if (dy > 0f) dy * 0.8f else dy * 0.12f
                    auroraView.invalidate()
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    val dy = ev.rawY - startY
                    when {
                        isDismissing -> Unit
                        !isExpandedFullscreen && dy > dp(80f) -> dismissSmoothly()
                        isExpandedFullscreen && dy > dp(96f) || !isExpandedFullscreen && dy < -dp(48f) -> {
                            isExpandedFullscreen = !isExpandedFullscreen
                            morphSheet()
                        }
                        else -> settleSheet()
                    }
                }
            }
            true
        }
    }

    private fun settleSheet() {
        sheetAnim?.cancel()
        val fromY = sheetCard.translationY
        val fromFold = foldT
        sheetAnim = YueMotion.animate(1f, 0f, 420L, YueMotion.SPRING) {
            sheetCard.translationY = fromY * it
            setFold(fromFold * it)
            auroraView.invalidate()
        }
    }

    /** Puts the sheet in its resting state for the current mode, without motion. */
    private fun applyWindowLayoutMode() {
        sheetAnim?.cancel()
        styleSheet(isExpandedFullscreen)
        setFold(0f)
        setExpand(if (isExpandedFullscreen) 1f else 0f)
        sheetCard.translationY = 0f
        sheetCard.alpha = 1f
        scrimRoot.alpha = 1f
        setBackdropBlur(backdropBlurGoal())
    }

    private fun styleSheet(expanded: Boolean) {
        dragHandle.alpha = if (expanded) 0f else 1f
        val canvasBg = YueTheme.settingsCanvas(palette)
        val skin = YueThemeEngine.activeSkin(this)
        val pat = skin?.pattern.orEmpty()
        val isGlass = skin?.honorLiquidGlass == true
        val isGlassWindow = isGlass && HonorLiquidGlassCompat.shouldUseWindowBlur(this)
        val cardRadius = (skin?.pillRadiusDp ?: 26f).coerceIn(18f, 28f)
        cardRadiusPx = YueTheme.dpF(this, cardRadius)

        if (expanded) {
            cardBase = null
            sheetCard.foreground = null
            val wpBg = if (!isGlassWindow) {
                YueThemeEngine.createThemeWallpaperDrawable(
                    this,
                    palette,
                    skin,
                    veilColor = canvasBg,
                    veilAlpha = if (palette.isDark) 108 else 120
                )
            } else null
            sheetCard.background = when {
                isGlassWindow -> null
                wpBg != null -> wpBg
                pat.isNotEmpty() -> YueThemePatternDrawable(
                    this,
                    palette,
                    pat,
                    ((skin?.patternAlpha ?: 36) * 0.55f).toInt().coerceIn(10, 26),
                    ColorDrawable(canvasBg)
                )
                skin?.useLunarHalo != false -> YueTheme.lunarSkyBackground(this, palette)
                else -> ColorDrawable(canvasBg)
            }
        } else {
            val surfaceBase = if (isGlass) {
                YueTheme.withAlpha(palette.surface, skin?.toolbarAlpha ?: if (palette.isDark) 202 else 214)
            } else {
                YueTheme.withAlpha(palette.surface, if (palette.isDark) 240 else 246)
            }
            val strokeCol = YueTheme.withAlpha(palette.accent, if (palette.isDark) 82 else 60)
            val baseBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cardRadiusPx
                setColor(surfaceBase)
                setStroke(dp(1f), strokeCol)
            }
            cardBase = baseBg
            val isSuongVanFrost = isGlass && skin?.useBaseUiColors == true
            val wpBg = if (!isGlassWindow) {
                YueThemeEngine.createThemeWallpaperDrawable(
                    this,
                    palette,
                    skin,
                    veilColor = palette.surface,
                    veilAlpha = if (palette.isDark) 142 else 156,
                    cornerRadiusDp = cardRadius,
                    strokeColor = strokeCol,
                    strokeDp = 1f
                )
            } else null
            sheetCard.background = when {
                isSuongVanFrost && wpBg == null -> HonorLiquidGlassCompat.makeFrostMistDrawable(
                    this,
                    palette.surface,
                    palette.accent,
                    cardRadius,
                    palette.isDark,
                    opacity = if (palette.isDark) 0.68f else 0.72f,
                    withStroke = true
                )
                wpBg != null -> wpBg
                pat.isNotEmpty() && !isGlass -> YueThemePatternDrawable(
                    this,
                    palette,
                    pat,
                    ((skin?.patternAlpha ?: 36) * 0.45f).toInt().coerceIn(8, 20),
                    baseBg
                )
                else -> baseBg
            }
            sheetCard.foreground = if (isGlass && !isSuongVanFrost && android.os.Build.VERSION.SDK_INT >= 23) {
                HonorLiquidGlassCompat.rimDrawable(this, cardRadius)
            } else null
        }
        expandBtn.setImageDrawable(
            YueIcons.stroke(this, if (expanded) YueIcons.CHEVRON_DOWN else YueIcons.CHEVRON_UP, palette.textSecondary, 19f)
        )
        // Expanded, the light lies over the content and only traces the screen edges.
        auroraView.fullscreen = expanded
        if (expanded) auroraView.bringToFront() else stage.bringToFront()
        styleSystemBars(expanded)
    }

    /** Bars are see-through; their icons are light over the scrim and follow the theme when expanded. */
    @Suppress("DEPRECATION")
    private fun styleSystemBars(expanded: Boolean) {
        YueTheme.applySystemBars(this, if (expanded) palette else palette.copy(isDark = true))
        if (android.os.Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = Color.TRANSPARENT
            // Dark navigation icons need API 26; keep a tint behind the white ones before that.
            window.navigationBarColor =
                if (android.os.Build.VERSION.SDK_INT >= 26 || !expanded || palette.isDark) Color.TRANSPARENT else 0x66000000
        }
    }

    /**
     * Opening: the light rises from the bottom edge, the composer lifts off first and the sheet
     * unfolds upward out of it while its parts slide in one after another.
     */
    private fun playOpen() {
        sheetAnim?.cancel()
        val unfold = !isExpandedFullscreen
        val blurGoal = backdropBlurGoal()
        sheetCard.alpha = 0f
        scrimRoot.alpha = 0f
        setBackdropBlur(0)
        scrimRoot.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                scrimRoot.viewTreeObserver.removeOnPreDrawListener(this)
                if (isFinishing || isDestroyed || isDismissing) return true
                if (unfold) setFold(1f)
                auroraView.open()
                unfoldParts.forEachIndexed { i, part ->
                    part.animate().cancel()
                    part.alpha = 0f
                    part.translationY = dp(22f).toFloat()
                    part.animate().alpha(1f).translationY(0f)
                        .setStartDelay(50L + 45L * i).setDuration(360L)
                        .setInterpolator(YueMotion.DECELERATE).start()
                }
                brandBadge.rotation = -50f
                brandBadge.scaleX = 0.5f
                brandBadge.scaleY = 0.5f
                brandBadge.animate().rotation(0f).scaleX(1f).scaleY(1f)
                    .setStartDelay(120L).setDuration(640L).setInterpolator(YueMotion.SPRING).start()
                val lift = dp(if (unfold) 96f else 48f).toFloat()
                sheetAnim = YueMotion.animate(0f, 1f, OPEN_MS, LINEAR) { t ->
                    sheetCard.translationY = lift * (1f - YueMotion.SPRING.getInterpolation(t))
                    sheetCard.alpha = (t / 0.2f).coerceAtMost(1f)
                    if (unfold) setFold(1f - YueMotion.DECELERATE.getInterpolation(((t - 0.12f) / 0.78f).coerceIn(0f, 1f)))
                    scrimRoot.alpha = (t / 0.28f).coerceAtMost(1f)
                    setBackdropBlur((blurGoal * (t / 0.6f).coerceAtMost(1f)).toInt())
                    auroraView.invalidate()
                }
                return true
            }
        })
    }

    /** Floating sheet to full screen and back, one continuous move. */
    private fun morphSheet() {
        sheetAnim?.cancel()
        val toExpanded = isExpandedFullscreen
        val from = expandT
        val to = if (toExpanded) 1f else 0f
        val fromY = sheetCard.translationY
        val fromBlur = blurNow
        val blurGoal = backdropBlurGoal()
        setFold(0f)
        sheetCard.alpha = 1f
        scrimRoot.alpha = 1f
        if (!toExpanded) styleSheet(false)
        sheetAnim = YueMotion.animate(0f, 1f, 440L, YueMotion.DECELERATE, onEnd = {
            if (toExpanded) {
                styleSheet(true)
                setExpand(1f)
            }
        }) { p ->
            sheetCard.translationY = fromY * (1f - p)
            setBackdropBlur((fromBlur + (blurGoal - fromBlur) * p).toInt())
            setExpand(from + (to - from) * p)
        }
    }

    private fun refreshGlowState() {
        val m = when {
            speechInput.isListening -> AyueMode.LISTENING
            activeJob != null -> AyueMode.THINKING
            isSpeaking -> AyueMode.SPEAKING
            else -> AyueMode.IDLE
        }
        auroraView.setMode(m)
        waveView.setMode(m)
    }

    private fun handleIncomingIntent(inIntent: Intent?) {
        if (inIntent == null) return
        if (inIntent.action == Intent.ACTION_SEND) {
            handleSharedIntent(inIntent)
            return
        }
        val openSessionId = inIntent.getLongExtra(EXTRA_SESSION_ID, -1L)
        if (openSessionId > 0L && repo.getMessages(openSessionId).isNotEmpty()) {
            loadSession(openSessionId)
            updateModeChips()
            return
        }
        val pageUrl = inIntent.getStringExtra(EXTRA_PAGE_URL).orEmpty()
        val pageTitle = inIntent.getStringExtra(EXTRA_PAGE_TITLE).orEmpty()
        val pageExcerpt = inIntent.getStringExtra(EXTRA_PAGE_EXCERPT).orEmpty()
        if (pageExcerpt.isNotBlank() || pageUrl.isNotBlank()) {
            availablePageContext = AiPageContext(pageUrl, pageTitle, pageExcerpt)
            attachPageEnabled = pageExcerpt.isNotBlank()
            YueAgentTools.activePageUrl = pageUrl
            YueAgentTools.activePageTitle = pageTitle
        } else {
            availablePageContext = null
            attachPageEnabled = false
            YueAgentTools.activePageUrl = ""
            YueAgentTools.activePageTitle = ""
        }

        val screenShotPath = inIntent.getStringExtra(EXTRA_SCREENSHOT_PATH).orEmpty()
        val autoAttachScreen = inIntent.getBooleanExtra(EXTRA_AUTO_ATTACH_SCREEN, true)
        capturedScreenPath = screenShotPath
        screenCaptureConsumed = false
        if (screenShotPath.isNotBlank() && autoAttachScreen) {
            loadScreenshotFileAsync(screenShotPath)
        }

        val initialQuery = inIntent.getStringExtra(EXTRA_INITIAL_QUERY).orEmpty()
            .ifBlank { inIntent.getStringExtra(Intent.EXTRA_TEXT).orEmpty() }
            .trim()
        val autoVoice = inIntent.getBooleanExtra(EXTRA_AUTO_VOICE, false) ||
            inIntent.action == Intent.ACTION_VOICE_COMMAND

        updateModeChips()
        if (initialQuery.isNotEmpty()) {
            inputEt.setText(initialQuery)
            sendCurrentMessage()
        } else if (autoVoice) {
            lastInputWasVoice = true
            sheetCard.postDelayed({
                if (inFront && !isFinishing && !isDestroyed && !isDismissing && !speechInput.isListening) {
                    onMicClicked()
                }
            }, OPEN_MS)
        } else if (!deferAutoVoiceForLocPerm && YueAiKeyStore.isContinuousVoice(this) && speechInput.hasMicPermission()) {
            sheetCard.postDelayed({
                if (inFront && !isFinishing && !isDestroyed && !isDismissing && !speechInput.isListening && activeJob == null && inputEt.text.isNullOrBlank()) {
                    speechInput.start(REQ_VOICE_FALLBACK)
                }
            }, OPEN_MS)
        }
    }

    private fun handleSharedIntent(inIntent: Intent) {
        val mime = inIntent.type.orEmpty().lowercase(Locale.ROOT)
        pendingImageBase64 = null
        pendingImageChip.visibility = View.GONE
        capturedScreenPath = ""
        screenCaptureConsumed = false
        availablePageContext = null
        attachPageEnabled = false
        YueAgentTools.activePageUrl = ""
        YueAgentTools.activePageTitle = ""

        if (mime.startsWith("image/")) {
            @Suppress("DEPRECATION")
            val streamUri = if (Build.VERSION.SDK_INT >= 33) {
                inIntent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                inIntent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (streamUri != null && streamUri.scheme == "content") {
                uiScope.launch(Dispatchers.IO) {
                    val path = YueScreenCaptureHelper.saveSharedImageUriToCache(this@YueAiChatActivity, streamUri)
                    val encoded = if (path.isNotBlank()) YueScreenCaptureHelper.encodeFileToBase64(path) else null
                    runOnUiThread {
                        if (isFinishing || isDestroyed || isDismissing) return@runOnUiThread
                        if (encoded.isNullOrEmpty()) {
                            YueToast.show(this@YueAiChatActivity, getString(R.string.ai_share_image_failed))
                        } else {
                            capturedScreenPath = path
                            pendingImageBase64 = encoded
                            pendingImageChip.visibility = View.VISIBLE
                            imageActionsScroll.visibility = View.VISIBLE
                            updateModeChips()
                            if (messages.isEmpty()) renderEmptyStateCard()
                            showSharedImageActionMenu(path)
                        }
                    }
                }
            } else {
                YueToast.show(this, getString(R.string.ai_share_image_failed))
            }
            updateModeChips()
            return
        }

        val sharedText = inIntent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
        if (sharedText.isNotEmpty()) {
            val urlMatch = Regex("https?://\\S+").find(sharedText)?.value.orEmpty()
            val title = inIntent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
                .ifBlank { getString(if (urlMatch.isNotEmpty()) R.string.ai_share_shared_link else R.string.ai_share_shared_text) }
            availablePageContext = AiPageContext(
                url = urlMatch,
                title = title,
                excerpt = sharedText.take(6000)
            )
            attachPageEnabled = true
            YueAgentTools.activePageUrl = urlMatch
            YueAgentTools.activePageTitle = title
        }
        updateModeChips()
        if (messages.isEmpty()) renderEmptyStateCard()
    }

    private fun requestLocationPermissionOrOpenSettings() {
        val noRationale = !shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_COARSE_LOCATION) &&
            !shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_FINE_LOCATION)
        if (YueWeatherHelper.wasLocationPrompted(this) && noRationale) {
            YueToast.show(this, getString(R.string.ai_location_open_settings_toast))
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null)
                    )
                )
            }
        } else {
            YueWeatherHelper.markLocationPrompted(this)
            requestPermissions(
                arrayOf(
                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                    android.Manifest.permission.ACCESS_FINE_LOCATION
                ),
                REQ_LOCATION_PERMISSION
            )
        }
    }

    private fun onMicClicked() {
        voiceEngine.stopSpeaking()
        if (!speechInput.hasMicPermission()) {
            speechInput.requestMicPermission(REQ_MIC_PERMISSION)
            return
        }
        speechInput.start(REQ_VOICE_FALLBACK)
    }

    /** Reminders and page alerts arrive as notifications; Android 13+ asks for them once. */
    private fun askNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF_PERMISSION)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_MIC_PERMISSION -> {
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    speechInput.start(REQ_VOICE_FALLBACK)
                } else {
                    YueToast.show(this, getString(R.string.ai_mic_permission_needed))
                }
            }
            REQ_LOCATION_PERMISSION -> {
                lastLocPermState = YueWeatherHelper.hasLocationPermission(this)
                lastLocServiceState = YueWeatherHelper.isLocationServiceEnabled(this)
                if (grantResults.any { it == PackageManager.PERMISSION_GRANTED } || lastLocPermState) {
                    refreshLiveSmartBriefAsync(forceWeather = true)
                    if (messages.isEmpty()) renderEmptyStateCard()
                } else if (messages.isEmpty()) {
                    renderEmptyStateCard()
                }
                if (deferAutoVoiceForLocPerm) {
                    deferAutoVoiceForLocPerm = false
                    if (YueAiKeyStore.isContinuousVoice(this) && speechInput.hasMicPermission() && messages.isEmpty()) {
                        sheetCard.postDelayed({
                            if (inFront && !isFinishing && !isDestroyed && !isDismissing && !speechInput.isListening && activeJob == null && inputEt.text.isNullOrBlank()) {
                                speechInput.start(REQ_VOICE_FALLBACK)
                            }
                        }, 300L)
                    }
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (speechInput.handleActivityResult(requestCode, REQ_VOICE_FALLBACK, resultCode, data)) return
        if (requestCode == REQ_PICK_IMAGE && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) encodePickedImageAsync(uri)
            return
        }
        if (requestCode == REQ_CAMERA_CAPTURE) {
            val camUri = pendingCameraUri
            pendingCameraUri = null
            if (resultCode == RESULT_OK && camUri != null) {
                encodePickedImageAsync(camUri)
            } else if (camUri != null) {
                runCatching { contentResolver.delete(camUri, null, null) }
            }
            return
        }
        if (requestCode == REQ_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                val wantTranslate = pendingCaptureTranslate
                pendingCaptureTranslate = false
                moveTaskToBack(true)
                YueScreenCaptureService.onResult = { path ->
                    if (!isFinishing && !isDestroyed) {
                        if (path.isNullOrBlank()) {
                            bringChatToFront()
                            YueToast.show(this, getString(R.string.ai_screenshot_failed))
                        } else {
                            capturedScreenPath = path
                            if (wantTranslate) {
                                screenCaptureConsumed = true
                                YueScreenTranslateActivity.start(this, path)
                            } else {
                                bringChatToFront()
                                screenCaptureConsumed = false
                                saveCapturedScreenAndReport(path)
                            }
                        }
                    }
                }
                YueScreenCaptureService.startCapture(this, resultCode, data, keepAlive = wantTranslate, delayMs = 450L)
            } else {
                pendingCaptureTranslate = false
            }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun loadScreenshotFileAsync(path: String) {
        uiScope.launch(Dispatchers.IO) {
            val encoded = YueScreenCaptureHelper.encodeFileToBase64(path)
            runOnUiThread {
                if (!encoded.isNullOrEmpty()) {
                    pendingImageBase64 = encoded
                    pendingImageChip.visibility = View.VISIBLE
                    imageActionsScroll.visibility = View.VISIBLE
                    if (messages.isEmpty()) renderEmptyStateCard()
                }
            }
        }
    }

    private fun bringChatToFront() {
        runCatching {
            startActivity(
                Intent(applicationContext, YueAiChatActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            )
        }
    }

    private fun executeSmartAction(sa: vn.tp.yue.ai.YueAiQuickSkills.SmartAction) {
        when (sa.kind) {
            vn.tp.yue.ai.YueAiQuickSkills.ActionKind.CALENDAR -> {
                runCatching {
                    startActivity(Intent(Intent.ACTION_INSERT).apply {
                        data = android.provider.CalendarContract.Events.CONTENT_URI
                        putExtra(android.provider.CalendarContract.Events.TITLE, sa.value)
                        if (sa.extra.isNotBlank()) putExtra(android.provider.CalendarContract.Events.DESCRIPTION, sa.extra)
                    })
                }.onFailure { copyTextQuick(sa.value) }
            }
            vn.tp.yue.ai.YueAiQuickSkills.ActionKind.DIAL -> {
                runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${sa.value}"))) }
                    .onFailure { copyTextQuick(sa.value) }
            }
            vn.tp.yue.ai.YueAiQuickSkills.ActionKind.SMS -> {
                runCatching {
                    startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${sa.value}")).apply {
                        if (sa.extra.isNotBlank()) putExtra("sms_body", sa.extra)
                    })
                }.onFailure { copyTextQuick(sa.value) }
            }
            vn.tp.yue.ai.YueAiQuickSkills.ActionKind.EMAIL -> {
                runCatching {
                    startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${sa.value}")).apply {
                        if (sa.extra.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, sa.extra)
                    })
                }.onFailure { copyTextQuick(sa.value) }
            }
            vn.tp.yue.ai.YueAiQuickSkills.ActionKind.MAP -> {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(sa.value)}"))) }
                    .onFailure { copyTextQuick(sa.value) }
            }
            vn.tp.yue.ai.YueAiQuickSkills.ActionKind.REMINDER -> {
                inputEt.setText("Nhắc mình: ${sa.value} ${sa.extra}".trim())
                sendCurrentMessage()
            }
            vn.tp.yue.ai.YueAiQuickSkills.ActionKind.COPY -> copyTextQuick(sa.value)
        }
    }

    private fun copyTextQuick(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return
        cm.setPrimaryClip(android.content.ClipData.newPlainText("yue_smart_action", text))
        YueToast.show(this, getString(R.string.ai_screen_tr_copied), YueToast.Kind.SUCCESS)
    }

    private fun showAttachMenu() {
        YueDialogs.showActionMenu(
            ctx = this,
            title = getString(R.string.ai_attach_image),
            iconPath = YueIcons.IMAGE,
            palette = palette,
            items = listOf(
                YueDialogs.MenuItem(getString(R.string.ai_chip_translate_screen), YueIcons.TRANSLATE) { onTranslateScreenRequested() },
                YueDialogs.MenuItem(getString(R.string.ai_chip_screenshot), YueIcons.LAYOUT) { onScreenshotRequested() },
                YueDialogs.MenuItem(getString(R.string.ai_camera_ask), YueIcons.CAMERA) { launchCameraCapture() },
                YueDialogs.MenuItem(getString(R.string.ai_attach_gallery), YueIcons.IMAGE) { pickImageForVision() }
            )
        )
    }

    private fun launchCameraCapture() {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(java.util.Date())
        val cv = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "Yue_Cam_$stamp.jpg")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/Yue")
            }
        }
        val uri = runCatching {
            contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
        }.getOrNull()
        if (uri == null) {
            YueToast.show(this, getString(R.string.ai_screenshot_failed))
            return
        }
        pendingCameraUri = uri
        runCatching {
            val intent = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_CAMERA_CAPTURE)
        }.onFailure {
            pendingCameraUri = null
            runCatching { contentResolver.delete(uri, null, null) }
            YueToast.show(this, getString(R.string.ext_app_not_found), YueToast.Kind.ERROR)
        }
    }

    private fun showSharedImageActionMenu(path: String) {
        val isViUi = YueLocaleHelper.activeLanguageCode(this).equals("vi", ignoreCase = true)
        YueDialogs.showActionMenu(
            ctx = this,
            title = getString(R.string.ai_image_attached),
            iconPath = YueIcons.AI_SPARK,
            palette = palette,
            items = listOf(
                YueDialogs.MenuItem(getString(R.string.ai_cts_translate_region), YueIcons.TRANSLATE) {
                    YueScreenTranslateActivity.start(this, path)
                },
                YueDialogs.MenuItem(getString(R.string.ai_cts_find_price), YueIcons.SEARCH) {
                    inputEt.setText(vn.tp.yue.ai.YueAiQuickSkills.findAndComparePrompt(isViUi))
                    sendCurrentMessage()
                },
                YueDialogs.MenuItem(getString(R.string.ai_cts_ocr), YueIcons.TEXT_SIZE) {
                    inputEt.setText(vn.tp.yue.ai.YueAiQuickSkills.ocrPrompt(isViUi))
                    sendCurrentMessage()
                },
                YueDialogs.MenuItem(getString(R.string.ai_cts_scan_qr), YueIcons.QR) {
                    scanSharedImageQr(path)
                },
                YueDialogs.MenuItem(getString(R.string.ai_cts_solve), YueIcons.BOOK_OPEN) {
                    inputEt.setText(vn.tp.yue.ai.YueAiQuickSkills.solvePrompt(isViUi))
                    sendCurrentMessage()
                },
                YueDialogs.MenuItem(getString(R.string.ai_cts_ask), YueIcons.AI_SPARK) {}
            )
        )
    }

    private fun scanSharedImageQr(path: String) {
        uiScope.launch {
            val payload = kotlinx.coroutines.withContext(Dispatchers.IO) {
                val bmp = YueScreenCaptureHelper.decodeSampledBitmap(path, maxDim = 1024) ?: return@withContext ""
                try {
                    val luma = YueScreenCaptureHelper.bitmapToLuma(bmp, maxDim = 1024) ?: return@withContext ""
                    val raw = runCatching {
                        vn.tp.yue.nativecore.YueNative.nativeDecodeQrLuma(luma.first, luma.second, luma.third, luma.second)
                    }.getOrDefault("")
                    if (raw.isBlank()) "" else vn.tp.yue.nativecore.YueNative.nativeSanitizeQrPayload(raw).ifBlank { raw }
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }
            if (isFinishing || isDestroyed) return@launch
            if (payload.isBlank()) {
                YueToast.show(this@YueAiChatActivity, getString(R.string.qr_no_code_found))
            } else if (payload.startsWith("http://") || payload.startsWith("https://")) {
                YueDialogs.showActionMenu(
                    ctx = this@YueAiChatActivity,
                    title = payload.take(64),
                    iconPath = YueIcons.QR,
                    palette = palette,
                    items = listOf(
                        YueDialogs.MenuItem(getString(R.string.open), YueIcons.EXTERNAL) {
                            startActivity(Intent(this@YueAiChatActivity, YueBrowserActivity::class.java).apply {
                                action = Intent.ACTION_VIEW
                                data = Uri.parse(payload)
                            })
                        },
                        YueDialogs.MenuItem(getString(R.string.copy_link), YueIcons.COPY) {
                            copyTextQuick(payload)
                        }
                    )
                )
            } else {
                copyTextQuick(payload)
            }
        }
    }

    private fun onScreenshotRequested() {
        val localPath = capturedScreenPath
        if (localPath.isNotBlank() && java.io.File(localPath).isFile) {
            saveCapturedScreenAndReport(localPath)
        } else {
            requestMediaProjectionCapture(autoTranslate = false)
        }
    }

    private fun onTranslateScreenRequested() {
        val localPath = capturedScreenPath
        if (localPath.isNotBlank() && !screenCaptureConsumed && java.io.File(localPath).isFile) {
            screenCaptureConsumed = true
            YueScreenTranslateActivity.start(this, localPath)
            return
        }
        requestMediaProjectionCapture(autoTranslate = true)
    }

    private fun saveCapturedScreenAndReport(path: String) {
        uiScope.launch(Dispatchers.IO) {
            val saved = YueScreenCaptureHelper.saveJpegFileToGallery(this@YueAiChatActivity, path)
            val encoded = YueScreenCaptureHelper.encodeFileToBase64(path)
            runOnUiThread {
                if (isFinishing || isDestroyed || isDismissing) return@runOnUiThread
                if (saved == null) {
                    YueToast.show(this@YueAiChatActivity, getString(R.string.ai_screenshot_failed))
                    return@runOnUiThread
                }
                val (displayName, uriStr) = saved
                if (!encoded.isNullOrEmpty()) {
                    pendingImageBase64 = encoded
                    pendingImageChip.visibility = View.VISIBLE
                    imageActionsScroll.visibility = View.VISIBLE
                }
                YueToast.show(this@YueAiChatActivity, getString(R.string.ai_screenshot_saved_toast))
                if (currentSessionId < 0L) {
                    currentSessionId = repo.createSession(
                        title = getString(R.string.ai_screenshot_card_title),
                        personaId = YueAiKeyStore.getPersona(this@YueAiChatActivity).id,
                        providerId = YueAiKeyStore.getProvider(this@YueAiChatActivity).id
                    )
                }
                val userPrompt = getString(R.string.ai_chip_screenshot)
                val userMsg = AiMessage(0L, currentSessionId, "user", userPrompt)
                repo.appendMessage(currentSessionId, "user", userPrompt)
                messages.add(userMsg)
                val replyText = getString(R.string.ai_screenshot_saved_reply, displayName)
                messages.add(AiMessage(0L, currentSessionId, "assistant", ""))
                renderMessages()
                pendingCards.clear()
                pendingCards.add(
                    AgentActionCard(
                        "screenshot",
                        getString(R.string.ai_screenshot_card_title),
                        getString(R.string.ai_screenshot_card_sub),
                        actionUrl = uriStr
                    )
                )
                saveAssistantTurn(currentSessionId, replyText)
                if (lastTurnSpoke || YueAiKeyStore.isAlwaysSpeakTextReplies(this@YueAiChatActivity)) {
                    voiceEngine.speakMessage(replyText)
                }
                finalizeStreamingBubble(replyText, "")
            }
        }
    }

    private fun requestMediaProjectionCapture(autoTranslate: Boolean) {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mgr == null) {
            YueToast.show(this, getString(R.string.ai_screenshot_failed))
            return
        }
        if (speechInput.isListening) speechInput.stop()
        pendingCaptureTranslate = autoTranslate
        runCatching {
            @Suppress("DEPRECATION")
            startActivityForResult(YueScreenCaptureHelper.createScreenCaptureIntent(mgr), REQ_MEDIA_PROJECTION)
        }.onFailure {
            pendingCaptureTranslate = false
            YueToast.show(this, getString(R.string.ai_screenshot_failed))
        }
    }

    private fun pickImageForVision() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(Intent.createChooser(intent, getString(R.string.ai_attach_image)), REQ_PICK_IMAGE)
    }

    private fun encodePickedImageAsync(uri: Uri) {
        uiScope.launch(Dispatchers.IO) {
            val path = YueScreenCaptureHelper.saveSharedImageUriToCache(
                this@YueAiChatActivity,
                uri,
                outFileName = YueScreenCaptureHelper.uniqueCaptureName("ayue_cam"),
                maxDim = 1600,
                quality = 86
            )
            val encoded = if (path.isNotBlank()) YueScreenCaptureHelper.encodeFileToBase64(path) else null
            runOnUiThread {
                if (!encoded.isNullOrEmpty()) {
                    capturedScreenPath = path
                    screenCaptureConsumed = false
                    pendingImageBase64 = encoded
                    pendingImageChip.visibility = View.VISIBLE
                    imageActionsScroll.visibility = View.VISIBLE
                    if (messages.isEmpty()) renderEmptyStateCard()
                } else {
                    YueToast.show(this@YueAiChatActivity, getString(R.string.ai_share_image_failed))
                }
            }
        }
    }

    private fun startNewChat() {
        activeJob?.cancel()
        activeJob = null
        voiceEngine.stopSpeaking()
        currentSessionId = -1L
        messages.clear()
        pendingCards.clear()
        streamingBubbleTv = null
        thinkingView?.stop()
        thinkingView = null
        streamingBubbleBox = null
        streamingWrapper = null
        renderMessages()
        updateSendButton(false)
        refreshGlowState()
    }

    private fun loadSession(sessionId: Long) {
        activeJob?.cancel()
        activeJob = null
        voiceEngine.stopSpeaking()
        currentSessionId = sessionId
        pendingCards.clear()
        messages = repo.getMessages(sessionId).toMutableList()
        streamingBubbleTv = null
        thinkingView?.stop()
        thinkingView = null
        streamingBubbleBox = null
        streamingWrapper = null
        renderMessages()
        refreshGlowState()
    }

    private fun sendCurrentMessage() {
        val text = inputEt.text.toString().trim()
        val imagePayload = pendingImageBase64
        if ((text.isEmpty() && imagePayload.isNullOrBlank()) || activeJob != null) return
        if (speechInput.isListening) speechInput.stop()
        if (TRANSLATE_SCREEN_CMD_RE.matches(text)) {
            lastInputWasVoice = false
            inputEt.setText("")
            onTranslateScreenRequested()
            return
        }
        if (imagePayload.isNullOrBlank()) {
            if (SCREENSHOT_CMD_RE.matches(text)) {
                lastTurnSpoke = lastInputWasVoice
                lastInputWasVoice = false
                inputEt.setText("")
                onScreenshotRequested()
                return
            }
        }
        val effectivePrompt = text.ifEmpty { getString(R.string.ai_image_attached) }
        lastPromptAskedSmartActions = effectivePrompt.contains("\"actions\":[")
        inputEt.setText("")
        pendingImageBase64 = null
        pendingImageChip.visibility = View.GONE
        imageActionsScroll.visibility = View.GONE
        pendingCards.clear()
        voiceEngine.stopSpeaking()

        val attached = if (attachPageEnabled) availablePageContext else null
        val pageUrlForTools = attached?.url ?: availablePageContext?.url.orEmpty()
        val pageTitleForTools = attached?.title ?: availablePageContext?.title.orEmpty()
        YueAgentTools.activePageUrl = pageUrlForTools
        YueAgentTools.activePageTitle = pageTitleForTools
        if (currentSessionId < 0L) {
            currentSessionId = repo.createSession(
                title = effectivePrompt.take(60),
                personaId = YueAiKeyStore.getPersona(this).id,
                providerId = YueAiKeyStore.getProvider(this).id
            )
        }

        val userMsg = AiMessage(0L, currentSessionId, "user", effectivePrompt, attached?.url.orEmpty(), attached?.title.orEmpty())
        repo.appendMessage(currentSessionId, "user", effectivePrompt, userMsg.attachedUrl, userMsg.attachedTitle)
        messages.add(userMsg)
        uiScope.launch(Dispatchers.IO) {
            repo.extractAndSavePassiveMemories(effectivePrompt)
        }

        val wasVoice = lastInputWasVoice
        val speakStream = wasVoice || YueAiKeyStore.isAlwaysSpeakTextReplies(this)
        lastInputWasVoice = false
        lastTurnSpoke = wasVoice

        val placeholder = AiMessage(0L, currentSessionId, "assistant", "")
        messages.add(placeholder)
        renderMessages()

        val historySnapshot = messages.dropLast(2)
        val deviceInfo = YueDeviceAssistants.formatSummaryForPrompt(this)
        val memories = repo.listMemories()
        val matchedSkills = repo.matchSkills(effectivePrompt)
        val skillIndex = repo.skillIndexBlock()
        lastSuggestedSkillTopic = repo.recordPromptPatternAndSuggestSkill(effectivePrompt, matchedSkills.isNotEmpty())
        val turnSessionId = currentSessionId
        val wxPromptLine = (lastWeatherBrief ?: YueWeatherHelper.getCachedBrief(this))?.promptLine().orEmpty()
        val systemPrompt = YueAiEcosystemKnowledge.buildSystemPrompt(
            ctx = this,
            userQuery = effectivePrompt,
            pageContext = attached,
            deviceAssistantsInfo = deviceInfo,
            memories = memories,
            matchedSkills = matchedSkills,
            skillIndex = skillIndex,
            weatherBrief = wxPromptLine,
            fromVoice = wasVoice
        )
        if (speakStream) voiceEngine.startStreamingSession()

        updateSendButton(true)
        if (thinkingView == null) {
            statusLineTv.text = getString(R.string.ai_thinking)
            statusLineTv.visibility = View.VISIBLE
        } else {
            statusLineTv.visibility = View.GONE
        }
        val replyBuf = StringBuilder()
        var lastUiTick = 0L
        lastUsedModel = ""

        lateinit var thisJob: kotlinx.coroutines.Job
        thisJob = uiScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            refreshGlowState()
            if (imagePayload.isNullOrBlank()) {
                val readAloudRe = Regex("(?i)^(?:(?:đọc to|doc to|nghe đọc(?:\\s+to)?|nghe doc(?:\\s+to)?)(?:\\s+(?:bài|trang)(?:\\s+này)?)?|read\\s+(?:this\\s+page\\s+)?aloud)\\s*$")
                val ctxPageForRead = availablePageContext
                if (readAloudRe.matches(effectivePrompt) && ctxPageForRead != null && ctxPageForRead.excerpt.isNotBlank()) {
                    val label = ctxPageForRead.title.ifBlank { ctxPageForRead.url }
                    val reply = getString(R.string.ai_reading_page_prefix, label)
                    pendingCards.add(AgentActionCard("browser", label, "Tr\u00ECnh \u0111\u1ECDc trang A Yue", actionUrl = ctxPageForRead.url))
                    saveAssistantTurn(currentSessionId, reply)
                    voiceEngine.speakMessage(ctxPageForRead.excerpt.take(2800))
                    statusLineTv.visibility = View.GONE
                    finalizeStreamingBubble(reply, "")
                    activeJob = null
                    updateSendButton(false)
                    refreshGlowState()
                    return@launch
                }
                val local = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    YueLocalActionRouter.tryHandle(this@YueAiChatActivity, effectivePrompt, pageUrlForTools, pageTitleForTools)
                }
                if (local is YueLocalActionRouter.RouteResult.Handled) {
                    pendingCards.addAll(local.allCards())
                    saveAssistantTurn(currentSessionId, local.replyText)
                    if (speakStream && !local.suppressTts) {
                        voiceEngine.feedStreamingDelta(local.replyText)
                        voiceEngine.finishStreamingSession()
                    } else if (local.suppressTts) {
                        voiceEngine.stopSpeaking()
                    }
                    statusLineTv.visibility = View.GONE
                    finalizeStreamingBubble(local.replyText, "")
                    activeJob = null
                    updateSendButton(false)
                    refreshGlowState()
                    return@launch
                }
            }
            if (!hasAnyConfiguredApiKey()) {
                val offlineFallback = if (imagePayload.isNullOrBlank()) {
                    vn.tp.yue.ai.YueOfflineSkillEngine.tryHandleNoKeyWeather(this@YueAiChatActivity, effectivePrompt)
                        ?: vn.tp.yue.ai.YueOfflineSkillEngine.tryHandleZeroKeyWebSearch(this@YueAiChatActivity, effectivePrompt)
                        ?: vn.tp.yue.ai.YueOfflineSkillEngine.tryAnswerPlaybook(this@YueAiChatActivity, matchedSkills, effectivePrompt)
                        ?: vn.tp.yue.ai.YueOfflineSkillEngine.buildNoKeyUpgradeResult(hasImage = false)
                } else {
                    vn.tp.yue.ai.YueOfflineSkillEngine.buildNoKeyUpgradeResult(hasImage = true)
                }
                pendingCards.addAll(offlineFallback.allCards())
                saveAssistantTurn(currentSessionId, offlineFallback.replyText)
                if (speakStream && !offlineFallback.suppressTts) {
                    voiceEngine.feedStreamingDelta(offlineFallback.replyText)
                    voiceEngine.finishStreamingSession()
                }
                statusLineTv.visibility = View.GONE
                finalizeStreamingBubble(offlineFallback.replyText, "")
                activeJob = null
                updateSendButton(false)
                refreshGlowState()
                return@launch
            }
            var suppressTtsThisTurn = false
            var ttsSentIdx = 0
            try {
                val finalReply = YueAiClient.streamAgentChat(
                    ctx = this@YueAiChatActivity,
                    prompt = effectivePrompt,
                    history = historySnapshot,
                    systemPrompt = systemPrompt,
                    imageBase64 = imagePayload,
                    enableTools = true,
                    currentSessionId = turnSessionId,
                    storedSummary = repo.storedSummary(turnSessionId),
                    extraToolGroups = YueAgentTools.toolGroupsForSkills(matchedSkills),
                    callbacks = YueAiClient.StreamCallbacks(
                        onDelta = { delta ->
                            replyBuf.append(delta)
                            val speakable = YueMarkdownRenderer.streamingSafeSpeechText(replyBuf.toString())
                            if (speakStream && !suppressTtsThisTurn && inFront && speakable.length > ttsSentIdx) {
                                voiceEngine.feedStreamingDelta(speakable.substring(ttsSentIdx))
                                ttsSentIdx = speakable.length
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastUiTick >= 45L) {
                                lastUiTick = now
                                val preview = YueMarkdownRenderer.hideWidgetCodeForStream(replyBuf.toString())
                                runOnUiThread {
                                    val trimmed = preview.trim()
                                    if (trimmed.isNotEmpty() && trimmed != "\u2026") {
                                        thinkingView?.let {
                                            it.stop()
                                            it.visibility = View.GONE
                                        }
                                        streamingBubbleTv?.visibility = View.VISIBLE
                                        streamingBubbleTv?.text = preview
                                    }
                                    scrollToBottom()
                                }
                            }
                        },
                        onModelSelected = { modelName ->
                            lastUsedModel = modelName
                        },
                        onToolStatus = { status ->
                            runOnUiThread {
                                if (status.isBlank()) {
                                    if (!speechInput.isListening) statusLineTv.visibility = View.GONE
                                } else {
                                    val think = thinkingView
                                    if (think != null && think.visibility == View.VISIBLE) {
                                        think.setStatus(status)
                                        statusLineTv.visibility = View.GONE
                                    } else {
                                        statusLineTv.text = status
                                        statusLineTv.visibility = View.VISIBLE
                                    }
                                }
                            }
                        },
                        onActionCard = { card ->
                            runOnUiThread {
                                if (pendingCards.size < 4) pendingCards.add(card)
                            }
                        },
                        onSuppressTts = {
                            suppressTtsThisTurn = true
                            runOnUiThread { voiceEngine.stopSpeaking() }
                        }
                    )
                )
                val cleanFinal = finalReply.ifBlank { replyBuf.toString() }
                if (lastPromptAskedSmartActions) {
                    lastPromptAskedSmartActions = false
                    for (sa in vn.tp.yue.ai.YueAiQuickSkills.parseSmartActions(cleanFinal)) {
                        pendingCards.add(
                            AgentActionCard(
                                kind = SMART_ACTION_CARD_KIND,
                                title = sa.label,
                                subtitle = sa.value,
                                actionUrl = sa.extra,
                                metaJson = sa.kind.name
                            )
                        )
                    }
                }
                ensureFallbackContextCards(effectivePrompt)
                saveAssistantTurn(turnSessionId, cleanFinal)
                val finalSpeakable = YueMarkdownRenderer.streamingSafeSpeechText("$cleanFinal ")
                if (speakStream && !suppressTtsThisTurn && inFront && finalSpeakable.length > ttsSentIdx) {
                    voiceEngine.feedStreamingDelta(finalSpeakable.substring(ttsSentIdx))
                    ttsSentIdx = finalSpeakable.length
                }
                if (speakStream && !suppressTtsThisTurn) voiceEngine.finishStreamingSession()
                statusLineTv.visibility = View.GONE
                finalizeStreamingBubble(cleanFinal, lastUsedModel)
                uiScope.launch(Dispatchers.IO) {
                    runCatching { repo.refreshSummaryIfNeeded(turnSessionId) }
                }
            } catch (e: Exception) {
                val stopped = e is kotlinx.coroutines.CancellationException
                val partial = replyBuf.toString().trim()
                if (stopped || currentSessionId != turnSessionId) {
                    // Stopped by the user or the chat was switched: keep what was written in its own session.
                    if (partial.isNotEmpty()) repo.appendMessage(turnSessionId, "assistant", partial)
                    if (currentSessionId == turnSessionId) {
                        cleanUpdateOnFailure(partial)
                        if (speakStream) voiceEngine.stopSpeaking()
                        statusLineTv.visibility = View.GONE
                        finalizeStreamingBubble(partial.ifBlank { "..." }, lastUsedModel)
                    }
                } else {
                    val prov = YueAiKeyStore.getProvider(this@YueAiChatActivity)
                    val candidates = vn.tp.yue.ai.YueAiModelCatalog.resolve(this@YueAiChatActivity, prov, vn.tp.yue.ai.AiEffort.BALANCED)
                    val supportsImg = candidates.any { vn.tp.yue.ai.YueAiRouter.supportsVision(prov, it) }
                    val reason = if (!imagePayload.isNullOrBlank() && !supportsImg &&
                        !YueAiKeyStore.isCrossProviderFailover(this@YueAiChatActivity)
                    ) {
                        getString(R.string.ai_vision_unsupported)
                    } else {
                        YueAiErrorText.describe(this@YueAiChatActivity, e)
                    }
                    val shown: String
                    if (partial.isNotEmpty()) {
                        shown = "$partial\n\n$reason"
                        cleanUpdateOnFailure(partial)
                        repo.appendMessage(turnSessionId, "assistant", partial)
                    } else {
                        shown = buildOfflineGracefulReply(effectivePrompt, reason)
                        cleanUpdateOnFailure(shown, role = "notice")
                        repo.appendMessage(turnSessionId, "notice", shown)
                    }
                    if (speakStream) voiceEngine.finishStreamingSession()
                    statusLineTv.visibility = View.GONE
                    finalizeStreamingBubble(shown, lastUsedModel)
                }
            } finally {
                if (activeJob === thisJob) {
                    activeJob = null
                    updateSendButton(false)
                    refreshGlowState()
                }
            }
        }
        activeJob = thisJob
        thisJob.start()
    }

    private fun saveAssistantTurn(sessionId: Long, text: String) {
        val serialized = AgentActionCard.toJsonArray(pendingCards)
        val msgId = repo.appendMessage(sessionId, "assistant", text, cardsJson = serialized)
        if (messages.isNotEmpty() && messages.last().role == "assistant") {
            messages[messages.lastIndex] = messages.last().copy(id = msgId, content = text, cardsJson = serialized)
        }
    }

    private fun handleWidgetQuickAction(action: String) {
        if (action == "__REFRESH_WEATHER__") {
            YueToast.show(this, getString(R.string.ai_weather_relocating))
            uiScope.launch(Dispatchers.IO) {
                val fresh = YueWeatherHelper.refreshIfStale(this@YueAiChatActivity, true)
                runOnUiThread {
                    if (fresh != null) {
                        lastWeatherBrief = fresh
                        YueToast.show(this@YueAiChatActivity, "${fresh.city}: ${fresh.tempC}\u00B0C \u2022 ${fresh.conditionText(true)}")
                    }
                }
            }
            return
        }
        inputEt.setText(action)
        sendCurrentMessage()
    }

    private fun ensureFallbackContextCards(prompt: String) {
        if (pendingCards.size >= 4) return
        val lunarCue = Regex("(?i)(âm\\s*lịch|am\\s*lich|lịch\\s*âm|lich\\s*am|tiết\\s*khí|tiet\\s*khi|giờ\\s*hoàng\\s*đạo|gio\\s*hoang\\s*dao)")
        val otherDayCue = Regex("(?i)(\\d{1,2}[/-]\\d{1,2}|rằm|ram|mùng|mung|giỗ|gio|tết|tet|ngày\\s*mai|ngay\\s*mai|hôm\\s*qua|hom\\s*qua|tuần\\s*sau|tuan\\s*sau|tháng|thang|năm\\s*sau|nam\\s*sau)")
        if (pendingCards.none { it.kind == "lunar" } && lunarCue.containsMatchIn(prompt) && !otherDayCue.containsMatchIn(prompt)) {
            val cal = java.util.Calendar.getInstance()
            val d = java.text.SimpleDateFormat("EEEE, dd/MM/yyyy", java.util.Locale("vi")).format(cal.time)
            val lunar = vn.tp.yue.ai.YueLunar.describe(
                cal.get(java.util.Calendar.DAY_OF_MONTH),
                cal.get(java.util.Calendar.MONTH) + 1,
                cal.get(java.util.Calendar.YEAR)
            )
            pendingCards.add(AgentActionCard("lunar", lunar.optString("lunar"), d, metaJson = lunar.toString()))
        }
        val wxCue = Regex("(?i)(thời\\s*tiết|thoi\\s*tiet|nhiệt\\s*độ|nhiet\\s*do|mưa\\s*không|mua\\s*khong|nắng\\s*không|nang\\s*khong)")
        val localCue = Regex("(?i)(hôm\\s*nay|hom\\s*nay|bây\\s*giờ|bay\\s*gio|hiện\\s*tại|hien\\s*tai|ở\\s*đây|o\\s*day|chỗ|cho)")
        val brief = lastWeatherBrief ?: YueWeatherHelper.getCachedBrief(this)
        if (pendingCards.size < 4 && pendingCards.none { it.kind == "weather" } && brief != null && wxCue.containsMatchIn(prompt) && localCue.containsMatchIn(prompt)) {
            val cond = brief.conditionText(true)
            val src = if (brief.usedDeviceLocation) "GPS/Thiết bị" else "Ước lượng IP"
            pendingCards.add(
                AgentActionCard(
                    kind = "weather",
                    title = brief.city.ifBlank { "Khu vực hiện tại" },
                    subtitle = "${brief.tempC}\u00B0C \u2022 $cond \u2022 $src",
                    metaJson = YueAgentTools.weatherCardMeta(brief, cond, src, null)
                )
            )
        }
    }

    private fun buildOfflineGracefulReply(query: String, reason: String): String {
        val ctxPage = availablePageContext
        val wantsSummary = Regex("(?i)(tóm tắt|tom tat|summarize|ý chính|y chinh|đọc|doc)").containsMatchIn(query)
        if (attachPageEnabled && ctxPage != null && ctxPage.excerpt.isNotBlank() && wantsSummary) {
            val snippet = if (vn.tp.yue.nativecore.YueNative.ensureLoaded()) {
                vn.tp.yue.nativecore.YueNative.nativeAiCompressContext(ctxPage.excerpt, 750)
            } else {
                ctxPage.excerpt.take(750)
            }
            return getString(R.string.ai_offline_summary_prefix, snippet, reason)
        }
        val wantsBrowser = Regex("(?i)(lịch sử|lich su|dấu trang|dau trang|bookmark|history)").containsMatchIn(query)
        if (wantsBrowser) {
            val res = vn.tp.yue.ai.YueAgentTools.searchBrowserOfflineFallback(this, query)
            val arr = res.json.optJSONArray("items")
            if (arr != null && arr.length() > 0) {
                res.card?.let { pendingCards.add(it) }
                val listTxt = buildString {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        append("- ").append(o.optString("title").ifBlank { o.optString("url") })
                            .append('\n')
                    }
                }.trim()
                return getString(R.string.ai_offline_browser_hit, arr.length(), listTxt)
            }
        }
        return getString(R.string.ai_offline_graceful_fallback, reason)
    }

    /** Fills the waiting bubble; "notice" messages are shown to the user but never sent back to a model. */
    private fun cleanUpdateOnFailure(text: String, role: String = "assistant") {
        if (messages.isEmpty() || messages.last().role != "assistant") return
        messages[messages.lastIndex] = messages.last().copy(role = role, content = text.ifBlank { "..." })
    }

    private fun renderEmptyStateCard() {
        companionHintTv?.removeCallbacks(companionTicker)
        thinkingView?.stop()
        thinkingView = null
        companionHintTv = null
        emptyStateBox.removeAllViews()
        if (messages.isNotEmpty()) {
            emptyStateBox.visibility = View.GONE
            return
        }
        emptyStateBox.visibility = View.VISIBLE

        val isVi = java.util.Locale.getDefault().language.equals("vi", ignoreCase = true)
        val cardRadius = (YueThemeEngine.activeSkin(this)?.pillRadiusDp ?: 20f).coerceIn(14f, 24f)
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = YueTheme.rounded(YueTheme.settingsCard(palette), cardRadius, this@YueAiChatActivity, palette.divider, 0.7f)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        val cal = java.util.Calendar.getInstance()
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val userName = repo.getUserDisplayName()
        val clockDate = java.text.SimpleDateFormat("HH:mm \u2022 EEEE, dd/MM", java.util.Locale.getDefault()).format(cal.time)
        val greeting = when {
            availablePageContext != null && availablePageContext!!.url.startsWith("http") ->
                getString(R.string.ai_proactive_page, availablePageContext!!.title.ifBlank { availablePageContext!!.url }.take(46))
            availablePageContext != null || !pendingImageBase64.isNullOrEmpty() ->
                getString(R.string.ai_proactive_screen)
            userName.isNotEmpty() -> when (hour) {
                in 5..11 -> getString(R.string.ai_proactive_morning_named, userName)
                in 12..17 -> getString(R.string.ai_proactive_afternoon_named, userName)
                in 18..21 -> getString(R.string.ai_proactive_evening_named, userName)
                else -> getString(R.string.ai_proactive_night_named, userName)
            }
            hour in 5..11 -> getString(R.string.ai_proactive_morning)
            hour in 12..17 -> getString(R.string.ai_proactive_afternoon)
            hour in 18..21 -> getString(R.string.ai_proactive_evening)
            else -> getString(R.string.ai_proactive_night)
        }
        if (availablePageContext == null && pendingImageBase64.isNullOrEmpty()) {
            hero.addView(YueTheme.text(this, clockDate, 11.8f, palette.accent, medium = true).apply {
                setPadding(0, 0, 0, dp(3f))
            })
        }
        hero.addView(YueTheme.text(this, greeting, 14f, palette.textPrimary, medium = true))

        val wxBrief = lastWeatherBrief ?: YueWeatherHelper.getCachedBrief(this)
        val isNight = hour >= 18 || hour < 5
        if (wxBrief != null || !weatherFetchFinished) {
            val wmo = wxBrief?.wmoCode ?: -1
            val wxCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                background = YueIllustrations.weatherCardBackground(
                    this@YueAiChatActivity,
                    wmo,
                    isNight,
                    palette,
                    (cardRadius - 4f).coerceAtLeast(12f)
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10f) }
                setOnClickListener {
                    inputEt.setText(getString(R.string.ai_weather_ask_prompt))
                    sendCurrentMessage()
                }
            }
            val wxIcon = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIllustrations.weatherIcon(this@YueAiChatActivity, wmo, isNight, palette, 44f))
                layoutParams = LinearLayout.LayoutParams(dp(46f), dp(46f)).apply { marginEnd = dp(12f) }
            }
            wxCard.addView(wxIcon)

            val wxInfoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            if (wxBrief != null) {
                val topWxRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                topWxRow.addView(TextView(this).apply {
                    text = "${wxBrief.tempC}\u00B0C"
                    setTextColor(palette.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setTypeface(null, android.graphics.Typeface.BOLD)
                })
                topWxRow.addView(YueTheme.text(this, wxBrief.conditionText(isVi), 13.5f, palette.accent, medium = true).apply {
                    setPadding(dp(8f), 0, 0, 0)
                })
                wxInfoCol.addView(topWxRow)

                val detailStr = buildString {
                    if (wxBrief.city.isNotBlank()) append(wxBrief.city).append(" \u2022 ")
                    if (isVi) {
                        append("Cảm giác ").append(wxBrief.feelsC).append("\u00B0C \u2022 Ẩm ").append(wxBrief.humidity).append('%')
                        if (wxBrief.maxC > wxBrief.minC) append(" \u2022 ").append(wxBrief.minC).append('-').append(wxBrief.maxC).append("\u00B0C")
                        if (wxBrief.rainChancePct > 0) append(" \u2022 Mưa ").append(wxBrief.rainChancePct).append('%')
                    } else {
                        append("Feels ").append(wxBrief.feelsC).append("\u00B0C \u2022 ").append(wxBrief.humidity).append("% RH")
                        if (wxBrief.maxC > wxBrief.minC) append(" \u2022 ").append(wxBrief.minC).append('-').append(wxBrief.maxC).append("\u00B0C")
                        if (wxBrief.rainChancePct > 0) append(" \u2022 Rain ").append(wxBrief.rainChancePct).append('%')
                    }
                }
                wxInfoCol.addView(YueTheme.text(this, detailStr, 11.8f, palette.textSecondary).apply {
                    maxLines = 2
                    setPadding(0, dp(2f), 0, 0)
                })
            } else {
                wxInfoCol.addView(YueTheme.text(this, getString(R.string.ai_weather_loading), 13f, palette.textSecondary))
            }
            wxCard.addView(wxInfoCol)
            val relocateBtn = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(this@YueAiChatActivity, YueIcons.RELOAD, palette.textSecondary, 16f))
                background = YueTheme.ripple(this@YueAiChatActivity, Color.TRANSPARENT, 16f, palette.isDark)
                alpha = 0.72f
                setOnClickListener {
                    YueToast.show(this@YueAiChatActivity, getString(R.string.ai_weather_relocating))
                    refreshLiveSmartBriefAsync(forceWeather = true)
                }
            }
            wxCard.addView(relocateBtn, LinearLayout.LayoutParams(dp(32f), dp(32f)).apply { marginStart = dp(4f) })
            hero.addView(wxCard)
        }
        if (!YueWeatherHelper.hasLocationPermission(this)) {
            hero.addView(TextView(this).apply {
                text = getString(R.string.ai_weather_grant_loc)
                setTextColor(palette.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                background = YueTheme.ripple(this@YueAiChatActivity, palette.pillBg, 12f, palette.isDark, strokeColor = palette.divider, strokeDp = 0.6f)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6f)
                }
                setOnClickListener {
                    requestLocationPermissionOrOpenSettings()
                }
            })
        } else if (!YueWeatherHelper.isLocationServiceEnabled(this)) {
            hero.addView(TextView(this).apply {
                text = getString(R.string.ai_weather_enable_gps)
                setTextColor(palette.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                background = YueTheme.ripple(this@YueAiChatActivity, palette.pillBg, 12f, palette.isDark, strokeColor = palette.divider, strokeDp = 0.6f)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6f)
                }
                setOnClickListener {
                    runCatching { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                }
            })
        }

        if (nhacQuanNowPlaying.isNotBlank()) {
            hero.addView(TextView(this).apply {
                text = getString(R.string.ai_now_playing_pill, nhacQuanNowPlaying)
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                background = YueTheme.ripple(this@YueAiChatActivity, palette.pillBg, 12f, palette.isDark)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6f)
                }
                setOnClickListener {
                    uiScope.launch(Dispatchers.IO) {
                        YueEcosystemBridge.openNhacQuanScreen(this@YueAiChatActivity, "player")
                    }
                }
            })
        }

        val hintTv = TextView(this).apply {
            text = getString(R.string.ai_hint_1)
            setTextColor(palette.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(8f), 0, 0)
        }
        companionHintTv = hintTv
        hero.addView(hintTv)
        hintTv.postDelayed(companionTicker, 6_500L)
        emptyStateBox.addView(hero)

        val hasAnyKey = hasAnyConfiguredApiKey()
        if (!hasAnyKey) {
            val setupCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
                background = YueTheme.rounded(palette.surface, 18f, this@YueAiChatActivity)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10f)
                }
            }
            setupCard.addView(TextView(this).apply {
                text = getString(R.string.ai_key_setup_title)
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            setupCard.addView(TextView(this).apply {
                text = getString(R.string.ai_key_setup_desc)
                setTextColor(palette.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(4f), 0, dp(10f))
            })
            val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btnRow.addView(TextView(this).apply {
                text = getString(R.string.ai_key_setup_btn)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
                background = YueTheme.ripple(this@YueAiChatActivity, palette.accent, 12f, palette.isDark)
                setOnClickListener { startActivity(YueSettingsActivity.createIntent(this@YueAiChatActivity, YueSettingsActivity.PAGE_KEY_AI_SERVICES)) }
            })
            val provider = YueAiKeyStore.getProvider(this)
            if (provider.keyHelpUrl.isNotBlank()) {
                btnRow.addView(TextView(this).apply {
                    text = getString(R.string.ai_get_free_key)
                    setTextColor(palette.accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
                    background = YueTheme.ripple(this@YueAiChatActivity, palette.accentSoft, 12f, palette.isDark)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(8f)
                    }
                    setOnClickListener {
                        startActivity(Intent(this@YueAiChatActivity, YueBrowserActivity::class.java).apply {
                            action = Intent.ACTION_VIEW
                            data = Uri.parse(provider.keyHelpUrl)
                        })
                    }
                })
            }
            setupCard.addView(btnRow)
            emptyStateBox.addView(setupCard)
        }

        val pageCtx = availablePageContext
        val isBareSharedUrl = pageCtx != null && pageCtx.url.isNotEmpty() &&
            pageCtx.excerpt.trim() == pageCtx.url.trim()
        val openInYueLabel = getString(R.string.ai_share_chip_open_yue)
        val starters = when {
            !pendingImageBase64.isNullOrEmpty() -> listOf(
                getString(R.string.ai_starter_screen_yoyo),
                getString(R.string.ai_starter_screen_1),
                getString(R.string.ai_starter_screen_2),
                getString(R.string.ai_starter_4)
            )
            pageCtx != null && pageCtx.url.isEmpty() && pageCtx.excerpt.isNotBlank() -> listOf(
                getString(R.string.ai_share_chip_summarize),
                getString(R.string.ai_share_chip_translate_vi),
                getString(R.string.ai_share_chip_explain),
                getString(R.string.ai_share_chip_remind)
            )
            isBareSharedUrl -> listOf(
                openInYueLabel,
                getString(R.string.ai_share_chip_summarize),
                getString(R.string.ai_share_chip_translate_vi),
                getString(R.string.ai_share_chip_explain)
            )
            pageCtx != null -> when (detectPageContextKind(pageCtx.url, pageCtx.title, pageCtx.excerpt)) {
                PageContextKind.FOREIGN -> listOf(
                    getString(R.string.ai_ctx_chip_translate_sum),
                    getString(R.string.ai_starter_page_read),
                    getString(R.string.ai_starter_page_bookmark),
                    getString(R.string.ai_starter_page_2)
                )
                PageContextKind.SHOPPING -> listOf(
                    getString(R.string.ai_ctx_chip_shopping_pros),
                    getString(R.string.ai_compare_tabs_chip),
                    getString(R.string.ai_starter_page_1),
                    getString(R.string.ai_starter_page_bookmark)
                )
                PageContextKind.VIDEO -> listOf(
                    getString(R.string.ai_ctx_chip_video_sum),
                    getString(R.string.ai_ctx_chip_video_dl),
                    getString(R.string.ai_starter_page_bookmark),
                    getString(R.string.ai_starter_page_2)
                )
                PageContextKind.ARTICLE -> listOf(
                    getString(R.string.ai_ctx_chip_article_sum),
                    getString(R.string.ai_starter_page_read),
                    getString(R.string.ai_starter_page_bookmark),
                    getString(R.string.ai_starter_page_2)
                )
                PageContextKind.GENERAL -> listOf(
                    getString(R.string.ai_starter_page_1),
                    getString(R.string.ai_starter_page_read),
                    getString(R.string.ai_starter_page_bookmark),
                    getString(R.string.ai_starter_page_2)
                )
            }
            !hasAnyKey -> listOf(
                getString(R.string.ai_zero_key_starter_1),
                getString(R.string.ai_zero_key_starter_2),
                getString(R.string.ai_zero_key_starter_3),
                getString(R.string.ai_zero_key_starter_4)
            )
            else -> listOf(
                getString(R.string.ai_starter_ritual),
                getString(R.string.ai_changelog_starter),
                getString(R.string.ai_starter_1),
                getString(R.string.ai_starter_2)
            )
        }
        for (s in starters) {
            emptyStateBox.addView(TextView(this).apply {
                text = s
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                background = YueTheme.ripple(this@YueAiChatActivity, YueTheme.settingsCard(palette), (cardRadius - 4f).coerceAtLeast(12f), palette.isDark, strokeColor = palette.divider, strokeDp = 0.6f)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8f)
                }
                setOnClickListener {
                    if (s == openInYueLabel && pageCtx != null && pageCtx.url.startsWith("http")) {
                        startActivity(Intent(this@YueAiChatActivity, YueBrowserActivity::class.java).apply {
                            action = Intent.ACTION_VIEW
                            data = Uri.parse(pageCtx.url)
                        })
                        return@setOnClickListener
                    }
                    inputEt.setText(s)
                    sendCurrentMessage()
                }
            })
        }
    }

    private fun hasAnyConfiguredApiKey(): Boolean {
        val configuredProviders = YueAiKeyStore.getConfiguredPoolProviders(this)
        return configuredProviders.any { it == AiProvider.CUSTOM || YueAiKeyStore.hasAnyKey(this, it) }
    }

    private fun renderMessages() {
        renderEmptyStateCard()
        messagesCol.removeAllViews()
        speakerBtns.clear()
        streamingBubbleTv = null
        thinkingView?.stop()
        thinkingView = null
        streamingBubbleBox = null
        streamingWrapper = null

        val bubbleRadius = (YueThemeEngine.activeSkin(this)?.pillRadiusDp ?: 18f).coerceIn(14f, 24f)
        for ((idx, m) in messages.withIndex()) {
            val isUser = m.role == "user"
            val wrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (isUser) Gravity.END else Gravity.START
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10f)
                }
            }
            val bubble = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
                background = if (isUser) {
                    YueTheme.ripple(this@YueAiChatActivity, palette.accentSoft, bubbleRadius, palette.isDark)
                } else {
                    YueTheme.rounded(YueTheme.settingsCard(palette), bubbleRadius, this@YueAiChatActivity, palette.divider, 0.65f)
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            if (isUser && m.attachedTitle.isNotBlank()) {
                bubble.addView(TextView(this).apply {
                    text = m.attachedTitle
                    setTextColor(palette.accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    maxLines = 1
                    setPadding(0, 0, 0, dp(4f))
                })
            }
            val maxBubbleW = (resources.displayMetrics.widthPixels * 0.84f).toInt()
            if (!isUser && m.content.isNotBlank()) {
                val rowCards = AgentActionCard.fromJsonArray(m.cardsJson)
                    .ifEmpty { if (idx == messages.lastIndex) pendingCards else emptyList() }
                val smartActs = extractSmartActions(rowCards)
                if (smartActs.isNotEmpty()) {
                    bubble.addView(YueTheme.text(this, getString(R.string.ai_smart_actions_found, smartActs.size), 13.5f, palette.textPrimary, medium = true))
                    bubble.addView(renderSmartActionsView(smartActs))
                } else {
                    val mdBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    YueMarkdownRenderer.renderInto(this, mdBox, m.content, palette, maxBubbleW) { updatedMd ->
                        messages[idx] = messages[idx].copy(content = updatedMd)
                        uiScope.launch(Dispatchers.IO) { repo.updateMessageContent(m.id, updatedMd) }
                    }
                    bubble.addView(mdBox)
                }
                for (c in rowCards) {
                    if (c.kind != SMART_ACTION_CARD_KIND) {
                        bubble.addView(YueAiActionCardView.build(this, c, palette, ::handleWidgetQuickAction))
                    }
                }
            } else {
                val msgTv = TextView(this).apply {
                    text = m.content
                    setTextColor(palette.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTextIsSelectable(true)
                    maxWidth = maxBubbleW
                }
                bubble.addView(msgTv)
                if (!isUser && idx == messages.lastIndex && m.content.isEmpty()) {
                    val tvThink = YueLunarThinkingView(this, palette)
                    bubble.addView(tvThink, 0)
                    msgTv.visibility = View.GONE
                    thinkingView = tvThink
                    streamingBubbleTv = msgTv
                    streamingBubbleBox = bubble
                    streamingWrapper = wrapper
                }
            }
            wrapper.addView(bubble)

            if (!isUser && m.content.isNotBlank()) {
                wrapper.addView(buildAssistantActionsRow(m.content, if (idx == messages.lastIndex) lastUsedModel else ""))
                if (idx == messages.lastIndex) {
                    val rowCards = AgentActionCard.fromJsonArray(m.cardsJson).ifEmpty { pendingCards }
                    wrapper.addView(buildFollowUpRow(m, rowCards.filter { it.kind != SMART_ACTION_CARD_KIND }))
                }
            }
            messagesCol.addView(wrapper)
        }
        scrollToBottom()
    }

    private fun finalizeStreamingBubble(finalText: String, modelName: String) {
        val box = streamingBubbleBox
        val wrap = streamingWrapper
        if (box == null || wrap == null) {
            renderMessages()
            return
        }
        val maxBubbleW = (resources.displayMetrics.widthPixels * 0.84f).toInt()
        thinkingView?.stop()
        thinkingView = null
        box.removeAllViews()
        val lastIdx = messages.lastIndex
        val lastMsg = messages.getOrNull(lastIdx)
        val rowCards = AgentActionCard.fromJsonArray(lastMsg?.cardsJson.orEmpty()).ifEmpty { pendingCards }
        val smartActs = extractSmartActions(rowCards)
        if (smartActs.isNotEmpty()) {
            box.addView(YueTheme.text(this, getString(R.string.ai_smart_actions_found, smartActs.size), 13.5f, palette.textPrimary, medium = true))
            box.addView(renderSmartActionsView(smartActs))
        } else {
            val mdBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            YueMarkdownRenderer.renderInto(this, mdBox, finalText, palette, maxBubbleW) { updatedMd ->
                if (lastMsg != null && lastIdx in messages.indices) {
                    messages[lastIdx] = messages[lastIdx].copy(content = updatedMd)
                    uiScope.launch(Dispatchers.IO) { repo.updateMessageContent(lastMsg.id, updatedMd) }
                }
            }
            box.addView(mdBox)
        }
        val widgetCards = rowCards.filter { it.kind != SMART_ACTION_CARD_KIND }
        for (c in widgetCards) {
            box.addView(YueAiActionCardView.build(this, c, palette, ::handleWidgetQuickAction))
        }
        if (widgetCards.any { it.kind == "reminder" || it.kind == "watch" }) askNotificationsOnce()
        if (finalText.isNotBlank()) {
            wrap.addView(buildAssistantActionsRow(finalText, modelName))
            wrap.addView(buildFollowUpRow(lastMsg, widgetCards))
        }
        streamingBubbleTv = null
        thinkingView?.stop()
        thinkingView = null
        streamingBubbleBox = null
        streamingWrapper = null
        scrollToBottom()
    }

    private fun extractSmartActions(cards: List<AgentActionCard>): List<vn.tp.yue.ai.YueAiQuickSkills.SmartAction> =
        cards.mapNotNull { c ->
            if (c.kind != SMART_ACTION_CARD_KIND) return@mapNotNull null
            val kind = runCatching { vn.tp.yue.ai.YueAiQuickSkills.ActionKind.valueOf(c.metaJson) }.getOrNull() ?: return@mapNotNull null
            vn.tp.yue.ai.YueAiQuickSkills.SmartAction(kind, c.title, c.subtitle, c.actionUrl)
        }

    private fun renderSmartActionsView(smartActs: List<vn.tp.yue.ai.YueAiQuickSkills.SmartAction>): View {
        val actScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8f), 0, dp(2f))
        }
        for (sa in smartActs) {
            val chip = buildPillChip { executeSmartAction(sa) }.apply {
                text = sa.label
                setTextColor(Color.WHITE)
                background = YueTheme.ripple(this@YueAiChatActivity, palette.accent, 14f, palette.isDark)
            }
            actRow.addView(chip)
        }
        actScroll.addView(actRow)
        return actScroll
    }

    private fun buildFollowUpRow(msg: AiMessage? = null, cards: List<AgentActionCard> = emptyList()): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4f), dp(6f), dp(4f), 0)
        }
        val leadKind = cards.firstOrNull()?.kind.orEmpty()
        val txt = msg?.content.orEmpty()
        val followUps = ArrayList<Pair<String, String>>(4)
        when {
            leadKind == "weather" -> {
                followUps.add("D\u1EF1 b\u00E1o 7 ng\u00E0y" to "D\u1EF1 b\u00E1o th\u1EDDi ti\u1EBFt 7 ng\u00E0y t\u1EDBi")
                followUps.add("C\u1EA7n mang \u00E1o m\u01B0a kh\u00F4ng?" to "H\u00F4m nay ra ngo\u00E0i c\u00F3 c\u1EA7n mang \u00E1o m\u01B0a kh\u00F4ng?")
            }
            leadKind == "lunar" -> {
                followUps.add("\u00C2m l\u1ECBch ng\u00E0y mai" to "\u00C2m l\u1ECBch ng\u00E0y mai")
                followUps.add("Gi\u1EDD ho\u00E0ng \u0111\u1EA1o tu\u1EA7n n\u00E0y" to "Xem ng\u00E0y t\u1ED1t v\u00E0 gi\u1EDD ho\u00E0ng \u0111\u1EA1o tu\u1EA7n n\u00E0y")
            }
            leadKind == "tuvi" -> {
                followUps.add("Quan L\u1ED9c & T\u00E0i B\u1EA1ch" to "Lu\u1EADn chi ti\u1EBFt cung Quan L\u1ED9c v\u00E0 T\u00E0i B\u1EA1ch")
                followUps.add("T\u00ECnh duy\u00EAn & Gia \u0111\u1EA1o" to "Lu\u1EADn cung Phu Th\u00EA v\u00E0 Ph\u00FAc \u0110\u1EE9c trong l\u00E1 s\u1ED1 tr\u00EAn")
            }
            leadKind == "music" -> {
                followUps.add("Qua b\u00E0i ti\u1EBFp" to "Qua b\u00E0i ti\u1EBFp tr\u00EAn Nh\u1EA1c Qu\u00E1n")
                followUps.add("H\u1EB9n gi\u1EDD t\u1EAFt nh\u1EA1c 30p" to "H\u1EB9n gi\u1EDD t\u1EAFt nh\u1EA1c sau 30 ph\u00FAt")
            }
            txt.contains("\"type\":\"quote\"") || txt.contains("\"style\":\"copy\"") -> {
                followUps.add("Vi\u1EBFt ng\u1EAFn h\u01A1n" to "Vi\u1EBFt ng\u1EAFn g\u1ECDn v\u00E0 t\u1EF1 nhi\u00EAn h\u01A1n")
                followUps.add("Trang tr\u1ECDng h\u01A1n" to "Ch\u1EC9nh l\u1EA1i gi\u1ECDng v\u0103n trang tr\u1ECDng h\u01A1n")
            }
            txt.contains("\"type\":\"timeline\"") -> {
                followUps.add("T\u1EA1o checklist chu\u1EA9n b\u1ECB" to "T\u1EA1o checklist nh\u1EEFng th\u1EE9 c\u1EA7n chu\u1EA9n b\u1ECB")
                followUps.add("\u01AF\u1EDBc t\u00EDnh chi ph\u00ED" to "\u01AF\u1EDBc t\u00EDnh chi ph\u00ED chi ti\u1EBFt")
            }
            leadKind == "web" || leadKind == "browser" -> {
                followUps.add("T\u00F3m t\u1EAFt ng\u1EAFn g\u1ECDn" to "T\u00F3m t\u1EAFt th\u00E0nh 4 \u00FD ch\u00EDnh ng\u1EAFn g\u1ECDn")
                followUps.add("L\u1EADp b\u1EA3ng so s\u00E1nh" to "L\u1EADp b\u1EA3ng so s\u00E1nh chi ti\u1EBFt")
            }
            else -> {
                val m = getString(R.string.ai_followup_more)
                val s = getString(R.string.ai_followup_shorter)
                followUps.add(m to m)
                followUps.add(s to s)
            }
        }
        val skillTopic = lastSuggestedSkillTopic
        if (!skillTopic.isNullOrBlank()) {
            followUps.add("L\u01B0u k\u1EF9 n\u0103ng ri\u00EAng" to "L\u01B0u quy tr\u00ECnh n\u00E0y th\u00E0nh k\u1EF9 n\u0103ng ri\u00EAng gi\u00FAp anh: $skillTopic")
        }
        for ((label, promptText) in followUps) {
            row.addView(TextView(this).apply {
                text = label
                setTextColor(palette.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                background = YueTheme.ripple(this@YueAiChatActivity, palette.accentSoft, 12f, palette.isDark)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6f)
                }
                setOnClickListener {
                    if (label == "L\u01B0u k\u1EF9 n\u0103ng ri\u00EAng") lastSuggestedSkillTopic = null
                    inputEt.setText(promptText)
                    sendCurrentMessage()
                }
            })
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun buildAssistantActionsRow(content: String, modelName: String): LinearLayout {
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(4f), 0, 0)
        }
        actions.addView(smallActionBtn(YueIcons.COPY, getString(R.string.copy)) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("A Yue", content))
            YueToast.show(this, getString(R.string.ai_copied))
        })
        val speakBtn = smallActionBtn(
            if (isSpeaking) YueIcons.STOP else YueIcons.VOLUME,
            getString(if (isSpeaking) R.string.ai_stop_speak else R.string.ai_speak)
        ) {
            if (isSpeaking) voiceEngine.stopSpeaking() else voiceEngine.speakMessage(YueMarkdownRenderer.stripWidgetsForSpeech(content))
        }
        speakerBtns.add(speakBtn)
        actions.addView(speakBtn)
        actions.addView(smallActionBtn(YueIcons.SHARE, getString(R.string.share)) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, content)
            }, getString(R.string.ai_ayue_title)))
        })
        actions.addView(YueTheme.text(this, getString(R.string.ai_verify_again), 11f, palette.accent, medium = true).apply {
            background = YueTheme.ripple(this@YueAiChatActivity, palette.pillBg, 10f, palette.isDark)
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            setOnClickListener {
                val prevUser = messages.lastOrNull { it.role == "user" && it.content.isNotBlank() }?.content
                if (!prevUser.isNullOrBlank()) {
                    YueAiKeyStore.setSearchGroundingEnabled(this@YueAiChatActivity, true)
                    inputEt.setText(prevUser)
                    sendCurrentMessage()
                }
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(6f)
        })
        if (modelName.isNotBlank()) {
            actions.addView(TextView(this).apply {
                text = modelName
                setTextColor(palette.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(dp(6f), 0, 0, 0)
            })
        }
        return actions
    }

    private fun updateSpeakerButtons() {
        val icon = if (isSpeaking) YueIcons.STOP else YueIcons.VOLUME
        val tint = if (isSpeaking) palette.accent else palette.textSecondary
        val desc = getString(if (isSpeaking) R.string.ai_stop_speak else R.string.ai_speak)
        for (btn in speakerBtns) {
            btn.setImageDrawable(YueIcons.stroke(this, icon, tint, 15f))
            btn.contentDescription = desc
        }
    }

    private fun scrollToBottom() {
        messagesScroll.post { messagesScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun updateModeChips() {
        val ctxAvail = availablePageContext != null
        attachPageChip.visibility = if (ctxAvail) View.VISIBLE else View.GONE
        attachPageChip.text = getString(if (attachPageEnabled) R.string.ai_attach_page_on else R.string.ai_attach_page)
        styleChip(attachPageChip, attachPageEnabled)

        searchChip.visibility = View.VISIBLE
        searchChip.text = getString(R.string.ai_search_web)
        styleChip(searchChip, YueAiKeyStore.isSearchGroundingEnabled(this))

        uiScope.launch(Dispatchers.IO) {
            val openCount = YueAgentTools.countOpenHttpTabs(this@YueAiChatActivity)
            runOnUiThread {
                compareTabsChip.visibility = if (openCount >= 2) View.VISIBLE else View.GONE
            }
        }
    }

    private fun updateMicVisual(listening: Boolean) {
        val color = if (listening) palette.accent else palette.textSecondary
        micBtn.setImageDrawable(YueIcons.stroke(this, YueIcons.MIC, color, 20f))
        micBtn.background = YueTheme.ripple(this, if (listening) palette.accentSoft else Color.TRANSPARENT, 20f, palette.isDark)
        if (listening) {
            statusLineTv.text = getString(R.string.ai_listening)
            statusLineTv.visibility = View.VISIBLE
        } else if (activeJob == null) {
            statusLineTv.visibility = View.GONE
        }
    }

    private fun updateSendButton(streaming: Boolean) {
        val icon = if (streaming) YueIcons.STOP else YueIcons.SEND
        val tint = if (streaming) palette.danger else Color.WHITE
        val bg = if (streaming) palette.pillBg else palette.accent
        sendBtn.setImageDrawable(YueIcons.stroke(this, icon, tint, 18f))
        sendBtn.background = YueTheme.ripple(this, bg, 20f, palette.isDark)
    }

    private fun headerIconBtn(path: String, descRes: Int, onClick: () -> Unit): ImageView = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER
        setImageDrawable(YueIcons.stroke(this@YueAiChatActivity, path, palette.textSecondary, 18.5f))
        background = YueTheme.ripple(this@YueAiChatActivity, Color.TRANSPARENT, 20f, palette.isDark)
        contentDescription = getString(descRes)
        layoutParams = LinearLayout.LayoutParams(dp(38f), dp(38f))
        setOnClickListener { onClick() }
    }

    private fun smallActionBtn(path: String, label: String, onClick: () -> Unit): ImageView = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER
        setImageDrawable(YueIcons.stroke(this@YueAiChatActivity, path, palette.textSecondary, 15f))
        background = YueTheme.ripple(this@YueAiChatActivity, Color.TRANSPARENT, 14f, palette.isDark)
        contentDescription = label
        layoutParams = LinearLayout.LayoutParams(dp(32f), dp(32f)).apply { marginEnd = dp(4f) }
        setOnClickListener { onClick() }
    }

    private fun buildPillChip(onClick: () -> Unit): TextView = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(8f)
        }
        setOnClickListener { onClick() }
    }

    private fun styleChip(tv: TextView, active: Boolean) {
        tv.setTextColor(if (active) Color.WHITE else palette.textPrimary)
        tv.background = YueTheme.ripple(this, if (active) palette.accent else palette.pillBg, 14f, palette.isDark)
    }

    private fun dp(v: Float): Int = YueTheme.dp(this, v)

    companion object {
        private const val OPEN_MS = 680L
        private const val CLOSE_MS = 260L
        private const val BACKDROP_BLUR_DP = 26
        private val LINEAR = android.view.animation.LinearInterpolator()

        private const val REQ_MIC_PERMISSION = 9201
        private const val REQ_VOICE_FALLBACK = 9202
        private const val REQ_PICK_IMAGE = 9203
        private const val REQ_LOCATION_PERMISSION = 9204
        private const val REQ_NOTIF_PERMISSION = 9207
        private const val REQ_MEDIA_PROJECTION = 9208
        private const val REQ_CAMERA_CAPTURE = 9209
        private const val SMART_ACTION_CARD_KIND = "smart_action"

        private val SCREENSHOT_CMD_RE = Regex(
            "(?i)^(?:(?:hãy|hay|giúp|giup|giùm|gium|hộ|ho)\\s+(?:anh|chị|chi|mình|minh|em)\\s+)?(?:chụp|chup)\\s+(?:ảnh\\s+|anh\\s+)?(?:màn hình|man hinh|trang(?:\\s+này|\\s+nay|\\s+web)?)(?:\\s+(?:đi|di|giúp|giup|giùm|gium|nha|nhé|nhe|em|nào|nao))*\\s*[.!?]*$"
        )
        private val TRANSLATE_SCREEN_CMD_RE = Regex(
            "(?i)^(?:(?:hãy|hay|giúp|giup|giùm|gium|hộ|ho)\\s+(?:anh|chị|chi|mình|minh|em)\\s+)?(?:(?:dịch|dich)\\s+(?:toàn bộ\\s+|toan bo\\s+|hết\\s+|het\\s+|cuộn\\s+|cuon\\s+)?(?:màn hình|man hinh|ảnh màn hình|anh man hinh|cuộn|cuon)(?:\\s+(?:này|nay|giúp anh|giup anh|giúp mình|giup minh|sang tiếng việt|sang tieng viet|đi|di|nha|nhé|nhe|em))*|(?:translate|scroll translate)\\s+(?:this\\s+)?screen)\\s*[.!?]*$"
        )

        const val EXTRA_INITIAL_QUERY = "yue_ai_initial_query"
        const val EXTRA_AUTO_VOICE = "yue_ai_auto_voice"
        const val EXTRA_OVERLAY_MODE = "yue_ai_overlay_mode"
        const val EXTRA_PAGE_URL = "yue_ai_page_url"
        const val EXTRA_PAGE_TITLE = "yue_ai_page_title"
        const val EXTRA_PAGE_EXCERPT = "yue_ai_page_excerpt"
        const val EXTRA_SCREENSHOT_PATH = "yue_ai_screenshot_path"
        const val EXTRA_AUTO_ATTACH_SCREEN = "yue_ai_auto_attach_screen"
        const val EXTRA_SESSION_ID = "yue_ai_session_id"

        internal enum class PageContextKind { FOREIGN, SHOPPING, VIDEO, ARTICLE, GENERAL }

        internal fun detectPageContextKind(url: String, title: String, excerpt: String): PageContextKind {
            val lowerUrl = url.lowercase(Locale.ROOT)
            if (lowerUrl.contains("shopee.") || lowerUrl.contains("lazada.") || lowerUrl.contains("tiki.vn") ||
                lowerUrl.contains("taobao.com") || lowerUrl.contains("tmall.com") || lowerUrl.contains("1688.com") ||
                lowerUrl.contains("jd.com") || lowerUrl.contains("amazon.") || lowerUrl.contains("aliexpress.")
            ) {
                return PageContextKind.SHOPPING
            }
            if (lowerUrl.contains("youtube.com") || lowerUrl.contains("youtu.be") || lowerUrl.contains("bilibili.com") ||
                lowerUrl.contains("tiktok.com") || lowerUrl.contains("douyin.com") || lowerUrl.contains("xiaohongshu.com")
            ) {
                return PageContextKind.VIDEO
            }
            val sample = "$title $excerpt".take(1200)
            if (sample.isNotEmpty()) {
                var cjkOrKanaHangul = 0
                var letters = 0
                var viDiacritics = 0
                for (ch in sample) {
                    val code = ch.code
                    if (code in 0x3040..0x30FF || code in 0x3400..0x9FFF || code in 0xAC00..0xD7AF) {
                        cjkOrKanaHangul++
                        letters++
                    } else if (ch.isLetter()) {
                        letters++
                        if (code > 0x00C0) viDiacritics++
                    }
                }
                if (cjkOrKanaHangul >= 8 && cjkOrKanaHangul.toFloat() / letters.coerceAtLeast(1) >= 0.15f) {
                    return PageContextKind.FOREIGN
                }
                if (excerpt.length >= 250 && letters >= 120 && viDiacritics == 0) {
                    return PageContextKind.FOREIGN
                }
            }
            if (excerpt.length >= 1800) {
                return PageContextKind.ARTICLE
            }
            return PageContextKind.GENERAL
        }

        fun createBrowserIntent(
            ctx: Context,
            pageUrl: String = "",
            pageTitle: String = "",
            pageExcerpt: String = "",
            screenshotPath: String = "",
            autoAttachScreen: Boolean = true,
            initialQuery: String = "",
            autoVoice: Boolean = false,
            overlayMode: Boolean = YueAiKeyStore.isFloatingOverlayMode(ctx)
        ): Intent = Intent(ctx, YueAiChatActivity::class.java).apply {
            putExtra(EXTRA_PAGE_URL, pageUrl)
            putExtra(EXTRA_PAGE_TITLE, pageTitle)
            putExtra(EXTRA_PAGE_EXCERPT, pageExcerpt)
            if (screenshotPath.isNotBlank()) putExtra(EXTRA_SCREENSHOT_PATH, screenshotPath)
            putExtra(EXTRA_AUTO_ATTACH_SCREEN, autoAttachScreen)
            putExtra(EXTRA_INITIAL_QUERY, initialQuery)
            putExtra(EXTRA_AUTO_VOICE, autoVoice)
            putExtra(EXTRA_OVERLAY_MODE, overlayMode)
        }
    }
}
