package vn.tp.yue.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.animation.LinearInterpolator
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tp.yue.R
import vn.tp.yue.ai.ScreenTranslateResult
import vn.tp.yue.ai.TranslatedBlock
import vn.tp.yue.ai.YueAiKeyStore
import vn.tp.yue.ai.YueAiRouter
import vn.tp.yue.ai.YueCtsGeometry
import vn.tp.yue.ai.YueScreenCaptureHelper
import vn.tp.yue.ai.YueScreenCaptureService
import vn.tp.yue.ai.YueScreenTranslator
import vn.tp.yue.ai.YueScrollStitch
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Google Lens / YOYO style fullscreen visual screen translator with overlap-dedup scroll stitching,
 * display-cutout insets, median background sampling, cached StaticLayouts, target language picker,
 * press-and-hold original peek, Copy All, TTS read-aloud, and 1-tap handoff to Circle to Search.
 */
class YueScreenTranslateActivity : android.app.Activity() {

    private class PageEntry(
        val path: String,
        val bitmap: Bitmap,
        val canvasView: ScreenOverlayCanvasView,
        var stitchLuma: Triple<ByteArray, Int, Int>? = null,
        var trimTopPx: Int = 0,
        var blocks: List<TranslatedBlock> = emptyList(),
        var summary: String = "",
        var isScanning: Boolean = true,
        var failed: Boolean = false
    )

    private lateinit var palette: YueTheme.Palette
    private val scopeJob = SupervisorJob()
    private val uiScope = CoroutineScope(Dispatchers.Main + scopeJob)
    private val activeJobs = ArrayList<Job>()

    private lateinit var pagesScroll: ScrollView
    private lateinit var pagesContainer: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBarWrap: HorizontalScrollView
    private lateinit var statusTv: TextView
    private lateinit var langBtn: TextView
    private lateinit var retryBtn: TextView
    private lateinit var detailCard: LinearLayout
    private lateinit var detailSrcTv: TextView
    private lateinit var detailTransTv: TextView
    private lateinit var toggleBtn: TextView
    private lateinit var scrollNextBtn: TextView
    private lateinit var summaryCard: LinearLayout
    private lateinit var summaryTv: TextView

    private val pages = ArrayList<PageEntry>()
    private var showTranslated = true
    private var peekOriginal = false
    private var targetLangCode = "vi"
    private var scanAnimator: ValueAnimator? = null
    private var scanProgress = 0f
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var insetTop = 0
    private var insetBottom = 0

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        targetLangCode = YueAiKeyStore.getScreenTranslateLang(this)
            .ifBlank { YueLocaleHelper.activeLanguageCode(this) }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = 0xFF0A0D12.toInt()
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }

        buildUi()
        val initialPath = intent?.getStringExtra(EXTRA_SCREENSHOT_PATH).orEmpty()
        if (initialPath.isBlank() || !File(initialPath).isFile) {
            YueToast.show(this, getString(R.string.ai_screenshot_failed))
            finish()
            return
        }
        appendScreenshotAsync(initialPath)
    }

    private fun dp(v: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v,
        resources.displayMetrics
    ).roundToInt()

    private fun buildUi() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF0A0D12.toInt())
        }

        pagesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(64f), 0, dp(148f))
        }
        pagesScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            addView(pagesContainer, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        root.addView(pagesScroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Top floating status pill + target language selector
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(7f), dp(10f), dp(7f))
            background = YueTheme.rounded(0xE6141922.toInt(), 22f, this@YueScreenTranslateActivity, strokeColor = 0x33FFFFFF, strokeDp = 1f)
            elevation = dp(6f).toFloat()
        }
        topBar.addView(ImageView(this).apply {
            setImageDrawable(YueIcons.stroke(this@YueScreenTranslateActivity, YueIcons.AI_SPARK, palette.accent, 16f))
        }, LinearLayout.LayoutParams(dp(16f), dp(16f)))

        statusTv = YueTheme.text(this, getString(R.string.ai_screen_tr_scanning), 12.5f, Color.WHITE, medium = true).apply {
            setPadding(dp(8f), 0, dp(6f), 0)
            maxLines = 1
        }
        topBar.addView(statusTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        langBtn = TextView(this).apply {
            text = targetLangCode.uppercase(Locale.ROOT)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = YueTheme.ripple(this@YueScreenTranslateActivity, 0x26FFFFFF, 12f, true)
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            setOnClickListener { showTargetLanguagePicker() }
        }
        topBar.addView(langBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(4f)
        })

        retryBtn = TextView(this).apply {
            text = getString(R.string.ai_screen_tr_retry)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(8f), dp(4f), dp(4f), dp(4f))
            visibility = View.GONE
            setOnClickListener { retryFailedPages() }
        }
        topBar.addView(retryBtn)

        val topLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = dp(40f) }
        root.addView(topBar, topLp)

        // Fallback summary card when AI returns prose instead of bounding boxes
        summaryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(0xEB151A24.toInt(), 18f, this@YueScreenTranslateActivity, strokeColor = 0x33FFFFFF, strokeDp = 1f)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            elevation = dp(8f).toFloat()
            visibility = View.GONE
        }
        summaryTv = YueTheme.text(this, "", 14f, Color.WHITE).apply {
            setLineSpacing(dp(4f).toFloat(), 1.15f)
            setTextIsSelectable(true)
        }
        val summaryFooter = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(8f), 0, 0)
            addView(TextView(this@YueScreenTranslateActivity).apply {
                text = getString(R.string.copy_short)
                setTextColor(palette.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
                setOnClickListener { copyText(summaryTv.text.toString()) }
            })
            addView(TextView(this@YueScreenTranslateActivity).apply {
                text = getString(R.string.close)
                setTextColor(0xFFB8C2D1.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(8f), dp(4f), dp(4f), dp(4f))
                setOnClickListener { summaryCard.visibility = View.GONE }
            })
        }
        summaryCard.addView(ScrollView(this).apply { addView(summaryTv) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220f)))
        summaryCard.addView(summaryFooter)

        val summaryLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ).apply { setMargins(dp(16f), 0, dp(16f), dp(84f)) }
        root.addView(summaryCard, summaryLp)

        // Selected block inspection card (tap any translated box to view original & copy)
        detailCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(0xEB151A24.toInt(), 16f, this@YueScreenTranslateActivity, strokeColor = palette.accent, strokeDp = 1.2f)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            elevation = dp(8f).toFloat()
            visibility = View.GONE
        }
        detailTransTv = YueTheme.text(this, "", 14.5f, Color.WHITE, medium = true).apply {
            setLineSpacing(dp(2f).toFloat(), 1.15f)
            setTextIsSelectable(true)
        }
        detailSrcTv = YueTheme.text(this, "", 12f, 0xFFB8C2D1.toInt()).apply {
            setPadding(0, dp(4f), 0, 0)
            setTextIsSelectable(true)
        }
        val detailFooter = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, 0)
            addView(TextView(this@YueScreenTranslateActivity).apply {
                text = getString(R.string.ai_screen_tr_listen)
                setTextColor(palette.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
                setOnClickListener { speakText(detailTransTv.text.toString()) }
            })
            addView(TextView(this@YueScreenTranslateActivity).apply {
                text = getString(R.string.copy_short)
                setTextColor(palette.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
                setOnClickListener { copyText(detailTransTv.text.toString()) }
            })
            addView(TextView(this@YueScreenTranslateActivity).apply {
                text = getString(R.string.close)
                setTextColor(0xFFB8C2D1.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(8f), dp(4f), dp(4f), dp(4f))
                setOnClickListener { clearBlockSelection() }
            })
        }
        detailCard.addView(detailTransTv)
        detailCard.addView(detailSrcTv)
        detailCard.addView(detailFooter)

        val detailLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ).apply { setMargins(dp(16f), 0, dp(16f), dp(84f)) }
        root.addView(detailCard, detailLp)

        // Scrollable bottom floating control pill (safe on narrow screens & large font scales)
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(0xEB151A24.toInt(), 26f, this@YueScreenTranslateActivity, strokeColor = 0x33FFFFFF, strokeDp = 1f)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            elevation = dp(10f).toFloat()
        }

        toggleBtn = actionChip(getString(R.string.ai_screen_tr_show_orig), YueIcons.LAYOUT) {
            showTranslated = !showTranslated
            toggleBtn.text = getString(if (showTranslated) R.string.ai_screen_tr_show_orig else R.string.ai_screen_tr_show_trans)
            for (p in pages) p.canvasView.invalidate()
            if (!showTranslated) clearBlockSelection()
        }
        scrollNextBtn = actionChip(getString(R.string.ai_screen_tr_scroll_next), YueIcons.CHEVRON_DOWN) {
            onScrollNextRequested()
        }
        val copyAllBtn = actionChip(getString(R.string.ai_screen_tr_copy_all), YueIcons.COPY) {
            showCopyAllMenu()
        }
        val listenBtn = actionChip(getString(R.string.ai_screen_tr_listen), YueIcons.VOLUME) {
            val all = pages.flatMap { it.blocks }.joinToString(". ") { it.text }.take(1800)
            if (all.isNotBlank()) speakText(all)
        }
        val saveBtn = actionChip(getString(R.string.ai_screen_tr_save), YueIcons.DOWNLOAD) {
            saveTranslatedResult()
        }
        val askBtn = actionChip(getString(R.string.ai_screen_tr_ask_ayue), YueIcons.AI_SPARK) {
            askAyueAboutScreen()
        }
        val closeBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueScreenTranslateActivity, YueIcons.CLOSE, Color.WHITE, 18f))
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            background = YueTheme.ripple(this@YueScreenTranslateActivity, 0x22FFFFFF, 18f, true)
            setOnClickListener { finish() }
        }

        bottomBar.addView(toggleBtn)
        bottomBar.addView(scrollNextBtn)
        bottomBar.addView(copyAllBtn)
        bottomBar.addView(listenBtn)
        bottomBar.addView(saveBtn)
        bottomBar.addView(askBtn)
        bottomBar.addView(closeBtn, LinearLayout.LayoutParams(dp(38f), dp(38f)).apply { leftMargin = dp(2f) })

        bottomBarWrap = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(bottomBar)
        }
        val bottomLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = dp(18f)
            leftMargin = dp(10f)
            rightMargin = dp(10f)
        }
        root.addView(bottomBarWrap, bottomLp)

        root.setOnApplyWindowInsetsListener { _, insets ->
            val (top, bot) = if (Build.VERSION.SDK_INT >= 30) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                sys.top to sys.bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop to insets.systemWindowInsetBottom
            }
            insetTop = top
            insetBottom = bot
            topLp.topMargin = top + dp(10f)
            bottomLp.bottomMargin = bot + dp(14f)
            detailLp.bottomMargin = bot + dp(78f)
            summaryLp.bottomMargin = bot + dp(78f)
            pagesContainer.setPadding(0, top + dp(58f), 0, bot + dp(100f))
            topBar.layoutParams = topLp
            bottomBarWrap.layoutParams = bottomLp
            detailCard.layoutParams = detailLp
            summaryCard.layoutParams = summaryLp
            insets
        }

        setContentView(root)
    }

    private fun actionChip(label: String, iconPath: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER_VERTICAL
        compoundDrawablePadding = dp(4f)
        val icon = YueIcons.stroke(this@YueScreenTranslateActivity, iconPath, palette.accent, 14f)
        setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        setPadding(dp(9f), dp(8f), dp(9f), dp(8f))
        background = YueTheme.ripple(this@YueScreenTranslateActivity, Color.TRANSPARENT, 18f, true)
        setOnClickListener { onClick() }
    }

    private fun showTargetLanguagePicker() {
        val items = YueScreenTranslator.TARGET_LANGUAGES
        val labels = items.map { "${it.second} (${it.first})" }
        val curIdx = items.indexOfFirst { it.first.equals(targetLangCode, true) }.coerceAtLeast(0)
        YueDialogs.showSingleChoice(
            this,
            getString(R.string.ai_screen_tr_target_lang),
            labels,
            curIdx,
            iconPath = YueIcons.TRANSLATE,
            palette = palette
        ) { idx ->
            val chosen = items.getOrNull(idx) ?: return@showSingleChoice
            targetLangCode = chosen.first
            YueAiKeyStore.setScreenTranslateLang(this, targetLangCode)
            langBtn.text = targetLangCode.uppercase(Locale.ROOT)
            retranslateAllPages()
        }
    }

    private fun retranslateAllPages() {
        val job = uiScope.launch {
            for (p in pages) {
                val b64 = withContext(Dispatchers.IO) { YueScreenCaptureHelper.encodeFileToBase64(p.path) }
                if (!b64.isNullOrBlank()) translatePage(p, b64)
            }
        }
        activeJobs.add(job)
    }

    private fun showCopyAllMenu() {
        val blocks = pages.flatMap { it.blocks }
        if (blocks.isEmpty()) {
            YueToast.show(this, getString(R.string.ai_screen_tr_empty))
            return
        }
        YueDialogs.showActionMenu(
            ctx = this,
            title = getString(R.string.ai_screen_tr_copy_all),
            iconPath = YueIcons.COPY,
            palette = palette,
            items = listOf(
                YueDialogs.MenuItem(getString(R.string.ai_screen_tr_copy_translated), YueIcons.COPY) {
                    copyText(blocks.joinToString("\n") { it.text })
                },
                YueDialogs.MenuItem(getString(R.string.ai_screen_tr_copy_bilingual), YueIcons.TRANSLATE) {
                    copyText(blocks.joinToString("\n") { if (it.src.isNotBlank()) "${it.src}\n${it.text}" else it.text })
                }
            )
        )
    }

    private fun speakText(text: String) {
        if (text.isBlank()) return
        val locale = when (targetLangCode.lowercase(Locale.ROOT)) {
            "vi" -> Locale("vi", "VN")
            "ja" -> Locale.JAPAN
            "ko" -> Locale.KOREA
            "zh-cn" -> Locale.SIMPLIFIED_CHINESE
            "zh-tw" -> Locale.TRADITIONAL_CHINESE
            "fr" -> Locale.FRANCE
            "de" -> Locale.GERMANY
            "es" -> Locale("es", "ES")
            "ru" -> Locale("ru", "RU")
            "th" -> Locale("th", "TH")
            "id" -> Locale("id", "ID")
            else -> Locale.US
        }
        if (tts == null) {
            tts = TextToSpeech(applicationContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = locale
                    tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "yue_tr_tts")
                }
            }
        } else if (ttsReady) {
            tts?.language = locale
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "yue_tr_tts")
        }
    }

    private fun ensureScanAnimator() {
        if (scanAnimator != null) return
        scanAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                scanProgress = anim.animatedValue as Float
                var anyScanning = false
                for (p in pages) {
                    if (p.isScanning) {
                        anyScanning = true
                        p.canvasView.invalidate()
                    }
                }
                if (!anyScanning) {
                    cancel()
                    scanAnimator = null
                }
            }
            start()
        }
    }

    private fun appendScreenshotAsync(path: String) {
        val prevLuma = pages.lastOrNull()?.stitchLuma
        val job = uiScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val bmp = YueScreenCaptureHelper.decodeSampledBitmap(path, maxDim = 1600) ?: return@withContext null
                val b64 = YueScreenCaptureHelper.encodeFileToBase64(path)
                if (b64.isNullOrBlank()) {
                    bmp.recycle()
                    return@withContext null
                }
                val luma = YueScreenCaptureHelper.bitmapToStitchLuma(bmp, targetWidth = 64)
                var trimTop = 0
                if (prevLuma != null && luma != null) {
                    val overlap = YueScrollStitch.findOverlap(
                        prev = prevLuma.first, prevH = prevLuma.third,
                        next = luma.first, nextH = luma.third,
                        width = luma.second
                    )
                    if (overlap.confident && luma.third > 0) {
                        trimTop = (overlap.cropTopRowsInNext.toFloat() * bmp.height / luma.third)
                            .roundToInt()
                            .coerceIn(0, (bmp.height * 0.78f).toInt())
                    }
                }
                Triple(bmp, b64, Pair(luma, trimTop))
            }
            if (loaded == null || isFinishing || isDestroyed) {
                if (pages.isEmpty()) {
                    YueToast.show(this@YueScreenTranslateActivity, getString(R.string.ai_screenshot_failed))
                    finish()
                }
                return@launch
            }
            val (bmp, b64, meta) = loaded
            val canvasView = ScreenOverlayCanvasView(this@YueScreenTranslateActivity)
            val entry = PageEntry(
                path = path,
                bitmap = bmp,
                canvasView = canvasView,
                stitchLuma = meta.first,
                trimTopPx = meta.second
            )
            canvasView.bind(entry)
            pages.add(entry)
            pagesContainer.addView(canvasView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (pages.size > 1 && entry.trimTopPx == 0) topMargin = dp(4f)
            })
            if (pages.size > 1) {
                pagesScroll.post { pagesScroll.fullScroll(View.FOCUS_DOWN) }
            }
            ensureScanAnimator()
            updateStatusHeader()
            translatePage(entry, b64)
        }
        activeJobs.add(job)
    }

    private fun translatePage(entry: PageEntry, b64: String) {
        entry.isScanning = true
        entry.failed = false
        summaryCard.visibility = View.GONE
        ensureScanAnimator()
        updateStatusHeader()
        val job = uiScope.launch {
            val res: Result<ScreenTranslateResult> = runCatching {
                YueScreenTranslator.translateScreenshot(this@YueScreenTranslateActivity, b64, targetLangCode)
            }
            if (isFinishing || isDestroyed) return@launch
            entry.isScanning = false
            res.onSuccess { tr ->
                entry.blocks = tr.blocks
                entry.summary = tr.summary
                entry.canvasView.recomputeCaches()
                entry.canvasView.invalidate()
                if (tr.blocks.isEmpty() && tr.summary.isNotBlank()) {
                    summaryTv.text = tr.summary
                    summaryCard.visibility = View.VISIBLE
                }
            }.onFailure { err ->
                entry.failed = true
                entry.canvasView.invalidate()
                val prov = YueAiKeyStore.getProvider(this@YueScreenTranslateActivity)
                val candidates = vn.tp.yue.ai.YueAiModelCatalog.resolve(this@YueScreenTranslateActivity, prov, vn.tp.yue.ai.AiEffort.BALANCED)
                val supportsImg = candidates.any { YueAiRouter.supportsVision(prov, it) }
                if (!supportsImg && !YueAiKeyStore.isCrossProviderFailover(this@YueScreenTranslateActivity)) {
                    YueToast.show(this@YueScreenTranslateActivity, getString(R.string.ai_vision_unsupported), YueToast.Kind.ERROR, long = true)
                } else if (err.message?.contains("KEY", true) == true) {
                    YueToast.show(this@YueScreenTranslateActivity, getString(R.string.ai_err_no_key), YueToast.Kind.ERROR, long = true)
                }
            }
            updateStatusHeader()
        }
        activeJobs.add(job)
    }

    private fun retryFailedPages() {
        val job = uiScope.launch {
            for (p in pages) {
                if (p.failed || (p.blocks.isEmpty() && p.summary.isBlank() && !p.isScanning)) {
                    val b64 = withContext(Dispatchers.IO) { YueScreenCaptureHelper.encodeFileToBase64(p.path) }
                    if (!b64.isNullOrBlank()) translatePage(p, b64)
                }
            }
        }
        activeJobs.add(job)
    }

    private fun updateStatusHeader() {
        val scanning = pages.any { it.isScanning }
        val totalBlocks = pages.sumOf { it.blocks.size }
        val anyFailed = pages.any { it.failed }
        retryBtn.visibility = if (anyFailed && !scanning) View.VISIBLE else View.GONE
        statusTv.text = when {
            scanning -> getString(R.string.ai_screen_tr_scanning)
            anyFailed && totalBlocks == 0 -> getString(R.string.ai_screen_tr_failed)
            pages.size > 1 -> getString(R.string.ai_screen_tr_done_pages, pages.size, totalBlocks)
            totalBlocks > 0 -> getString(R.string.ai_screen_tr_done, totalBlocks)
            pages.any { it.summary.isNotBlank() } -> getString(R.string.ai_chip_translate_screen)
            else -> getString(R.string.ai_screen_tr_empty)
        }
    }

    private fun onScrollNextRequested() {
        if (YueScreenCaptureService.hasActiveSession()) {
            YueToast.show(this, getString(R.string.ai_screen_tr_scroll_hint), long = true)
            moveTaskToBack(true)
            val ok = YueScreenCaptureService.captureNextFrame(2600L) { newPath ->
                if (isFinishing || isDestroyed) return@captureNextFrame
                bringActivityToFront()
                if (!newPath.isNullOrBlank()) {
                    appendScreenshotAsync(newPath)
                } else {
                    YueToast.show(this, getString(R.string.ai_screenshot_failed))
                }
            }
            if (!ok) {
                requestMediaProjectionForScroll()
            }
        } else {
            requestMediaProjectionForScroll()
        }
    }

    private fun requestMediaProjectionForScroll() {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return
        runCatching {
            @Suppress("DEPRECATION")
            startActivityForResult(YueScreenCaptureHelper.createScreenCaptureIntent(mgr), REQ_SCROLL_PROJECTION)
        }.onFailure {
            YueToast.show(this, getString(R.string.ai_screenshot_failed))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_SCROLL_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                YueToast.show(this, getString(R.string.ai_screen_tr_scroll_hint), long = true)
                moveTaskToBack(true)
                YueScreenCaptureService.onResult = { newPath ->
                    if (!isFinishing && !isDestroyed) {
                        bringActivityToFront()
                        if (!newPath.isNullOrBlank()) {
                            appendScreenshotAsync(newPath)
                        } else {
                            YueToast.show(this, getString(R.string.ai_screenshot_failed))
                        }
                    }
                }
                YueScreenCaptureService.startCapture(this, resultCode, data, keepAlive = true, delayMs = 2600L)
            }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun bringActivityToFront() {
        runCatching {
            startActivity(
                Intent(applicationContext, YueScreenTranslateActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                }
            )
        }
    }

    private fun saveTranslatedResult() {
        if (pages.isEmpty()) return
        val wasShowTranslated = showTranslated
        val snapshots = pages.toList()
        uiScope.launch {
            val saved = withContext(Dispatchers.IO) {
                val baseW = snapshots.first().bitmap.width.coerceAtLeast(1)
                val visibleHeights = snapshots.map { p ->
                    val effH = (p.bitmap.height - p.trimTopPx).coerceAtLeast(1)
                    (effH.toFloat() * baseW / p.bitmap.width.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
                }
                val totalH = visibleHeights.sum().coerceAtMost(12_000).coerceAtLeast(1)
                val outBmp = runCatching { Bitmap.createBitmap(baseW, totalH, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return@withContext null
                try {
                    val canvas = Canvas(outBmp)
                    var yOff = 0
                    for (idx in snapshots.indices) {
                        val p = snapshots[idx]
                        val visH = visibleHeights[idx]
                        if (yOff >= totalH) break
                        val fullScaledH = (p.bitmap.height.toFloat() * baseW / p.bitmap.width.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
                        val cropScaledTop = (p.trimTopPx.toFloat() * baseW / p.bitmap.width.coerceAtLeast(1)).roundToInt()
                        canvas.save()
                        canvas.clipRect(0, yOff, baseW, (yOff + visH).coerceAtMost(totalH))
                        canvas.translate(0f, (yOff - cropScaledTop).toFloat())
                        p.canvasView.renderIntoCanvas(canvas, baseW, fullScaledH, drawOverlay = wasShowTranslated, drawScan = false)
                        canvas.restore()
                        yOff += visH
                    }
                    YueScreenCaptureHelper.saveBitmapToGallery(this@YueScreenTranslateActivity, outBmp)
                } finally {
                    outBmp.recycle()
                }
            }
            if (saved != null) {
                YueToast.show(this@YueScreenTranslateActivity, getString(R.string.ai_screen_tr_saved), YueToast.Kind.SUCCESS)
            } else {
                YueToast.show(this@YueScreenTranslateActivity, getString(R.string.ai_screenshot_failed))
            }
        }
    }

    private fun askAyueAboutScreen() {
        val latest = pages.lastOrNull() ?: return
        val combinedText = pages.flatMap { it.blocks }.joinToString("\n") {
            if (it.src.isNotBlank()) "${it.src} -> ${it.text}" else it.text
        }.take(2500)
        val launch = YueAiChatActivity.createBrowserIntent(
            ctx = this,
            pageTitle = getString(R.string.ai_chip_translate_screen),
            pageExcerpt = combinedText,
            screenshotPath = latest.path,
            autoAttachScreen = true,
            autoVoice = false,
            overlayMode = true
        )
        startActivity(launch)
        finish()
    }

    private fun showBlockSelection(block: TranslatedBlock) {
        detailTransTv.text = block.text
        if (block.src.isNotBlank()) {
            detailSrcTv.text = getString(R.string.ai_screen_tr_src_prefix, block.src)
            detailSrcTv.visibility = View.VISIBLE
        } else {
            detailSrcTv.visibility = View.GONE
        }
        detailCard.visibility = View.VISIBLE
    }

    private fun clearBlockSelection() {
        detailCard.visibility = View.GONE
        for (p in pages) {
            if (p.canvasView.selectedIdx != -1) {
                p.canvasView.selectedIdx = -1
                p.canvasView.invalidate()
            }
        }
    }

    private fun copyText(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("yue_screen_translation", text))
        YueToast.show(this, getString(R.string.ai_screen_tr_copied), YueToast.Kind.SUCCESS)
    }

    override fun onDestroy() {
        scanAnimator?.cancel()
        scanAnimator = null
        activeJobs.forEach { it.cancel() }
        scopeJob.cancel()
        uiScope.cancel()
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        YueScreenCaptureService.stopSession(this)
        for (p in pages) {
            runCatching { if (!p.bitmap.isRecycled) p.bitmap.recycle() }
        }
        pages.clear()
        super.onDestroy()
    }

    private inner class ScreenOverlayCanvasView(ctx: Context) : View(ctx) {
        private var entry: PageEntry? = null
        private var cachedBgColors: IntArray = IntArray(0)
        private var cachedTextColors: IntArray = IntArray(0)
        private var cachedRects: Array<RectF> = emptyArray()
        private var cachedLayouts: Array<StaticLayout?> = emptyArray()
        private var cachedW: Int = 0
        private var cachedH: Int = 0
        var selectedIdx: Int = -1
        private var peekRunnable: Runnable? = null

        private val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val dimPaint = Paint().apply { color = 0x55000000 }
        private val scanPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val boxFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val boxStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val srcRect = android.graphics.Rect()
        private val dstRect = RectF()
        private val tmpRect = RectF()

        fun bind(page: PageEntry) {
            entry = page
            recomputeCaches()
        }

        fun recomputeCaches() {
            val page = entry ?: return
            val bmp = page.bitmap
            if (bmp.isRecycled) return
            cachedBgColors = IntArray(page.blocks.size) { idx ->
                sampleMedianPerimeterColor(bmp, page.blocks[idx])
            }
            cachedTextColors = IntArray(page.blocks.size) { idx ->
                YueCtsGeometry.highContrastTextColor(cachedBgColors[idx])
            }
            cachedW = 0
            cachedH = 0
            if (width > 0 && height > 0) rebuildLayouts(width, height)
        }

        private fun rebuildLayouts(w: Int, h: Int) {
            val page = entry ?: return
            if (page.blocks.isEmpty() || w <= 0 || h <= 0) {
                cachedRects = emptyArray()
                cachedLayouts = emptyArray()
                cachedW = w
                cachedH = h
                return
            }
            val fullH = if (page.bitmap.width > 0) (w.toFloat() * page.bitmap.height / page.bitmap.width) else h.toFloat()
            val cropTopScaled = if (page.bitmap.width > 0) (page.trimTopPx.toFloat() * w / page.bitmap.width) else 0f
            val scale = w.toFloat() / resources.displayMetrics.widthPixels.coerceAtLeast(1)
            val padH = dp(4f) * scale
            val padV = dp(2.5f) * scale
            val maxTxtPx = dp(17f) * scale
            val minTxtPx = dp(8.5f) * scale

            cachedRects = Array(page.blocks.size) { RectF() }
            cachedLayouts = arrayOfNulls(page.blocks.size)
            for (i in page.blocks.indices) {
                val b = page.blocks[i]
                val rect = cachedRects[i]
                val left = (b.xmin / 1000f * w - padH).coerceIn(0f, w.toFloat())
                val top = (b.ymin / 1000f * fullH - cropTopScaled - padV).coerceIn(0f, h.toFloat())
                val right = (b.xmax / 1000f * w + padH).coerceIn((left + 8f).coerceAtMost(w.toFloat()), w.toFloat())
                var bottom = (b.ymax / 1000f * fullH - cropTopScaled + padV).coerceIn((top + 8f).coerceAtMost(h.toFloat()), h.toFloat())
                val innerW = (right - left - padH * 1.4f).roundToInt().coerceAtLeast(8)
                var availH = (bottom - top - padV * 0.8f).coerceAtLeast(6f)
                val startSize = minOf(maxTxtPx, availH * 0.72f).coerceAtLeast(minTxtPx)
                var layout = fitTextLayout(b.text, innerW, availH, startSize, minTxtPx)
                // Allow gentle bottom expansion (up to +22%) when Vietnamese text wraps taller than source.
                if (layout.height > availH) {
                    val grow = minOf(layout.height - availH + padV, (bottom - top) * 0.22f + dp(6f) * scale)
                    bottom = (bottom + grow).coerceAtMost(h.toFloat())
                    availH = (bottom - top - padV * 0.8f).coerceAtLeast(6f)
                    layout = fitTextLayout(b.text, innerW, availH, startSize, minTxtPx)
                }
                rect.set(left, top, right, bottom)
                cachedLayouts[i] = layout
            }
            cachedW = w
            cachedH = h
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val page = entry
            val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
            val h = if (page != null && page.bitmap.width > 0) {
                val effH = (page.bitmap.height - page.trimTopPx).coerceAtLeast(1)
                (w.toFloat() * effH / page.bitmap.width).roundToInt().coerceAtLeast(1)
            } else {
                MeasureSpec.getSize(heightMeasureSpec).coerceAtLeast(1)
            }
            setMeasuredDimension(w, h)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val page = entry ?: return
            if (page.bitmap.isRecycled || width <= 0 || height <= 0) return
            srcRect.set(0, page.trimTopPx.coerceIn(0, page.bitmap.height - 1), page.bitmap.width, page.bitmap.height)
            dstRect.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(page.bitmap, srcRect, dstRect, imgPaint)

            if (page.isScanning) {
                canvas.drawRect(dstRect, dimPaint)
                val lineY = height * scanProgress
                val bandH = dp(48f).toFloat()
                scanPaint.shader = LinearGradient(
                    0f, lineY - bandH, 0f, lineY + bandH,
                    intArrayOf(Color.TRANSPARENT, (palette.accent and 0x00FFFFFF) or 0x99000000.toInt(), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, (lineY - bandH).coerceAtLeast(0f), width.toFloat(), (lineY + bandH).coerceAtMost(height.toFloat()), scanPaint)
                return
            }

            if (!showTranslated || peekOriginal || page.blocks.isEmpty()) return
            if (cachedW != width || cachedH != height || cachedLayouts.size != page.blocks.size) {
                rebuildLayouts(width, height)
            }
            val scale = width.toFloat() / resources.displayMetrics.widthPixels.coerceAtLeast(1)
            val padH = dp(4f) * scale
            val radius = dp(5f) * scale
            for (i in page.blocks.indices) {
                val rect = cachedRects.getOrNull(i) ?: continue
                if (rect.bottom <= 0f || rect.top >= height) continue
                val layout = cachedLayouts.getOrNull(i) ?: continue
                val fill = cachedBgColors.getOrElse(i) { 0xFF1A1F29.toInt() }
                val ink = cachedTextColors.getOrElse(i) { 0xFFF8FAFC.toInt() }
                val lum = (0.299f * Color.red(fill) + 0.587f * Color.green(fill) + 0.114f * Color.blue(fill)) / 255f
                boxFillPaint.color = Color.argb(246, Color.red(fill), Color.green(fill), Color.blue(fill))
                canvas.drawRoundRect(rect, radius, radius, boxFillPaint)

                if (i == selectedIdx) {
                    boxStrokePaint.color = palette.accent
                    boxStrokePaint.strokeWidth = dp(2f) * scale
                } else {
                    boxStrokePaint.color = if (lum > 0.54f) 0x26000000 else 0x33FFFFFF
                    boxStrokePaint.strokeWidth = dp(1f) * scale
                }
                canvas.drawRoundRect(rect, radius, radius, boxStrokePaint)

                textPaint.color = ink
                canvas.save()
                canvas.clipRect(rect)
                val dy = rect.top + (rect.height() - layout.height) * 0.5f
                canvas.translate(rect.left + padH * 0.7f, dy.coerceAtLeast(rect.top))
                layout.draw(canvas)
                canvas.restore()
            }
        }

        /** Synchronous full-frame render used when exporting stitched translated screenshots. */
        fun renderIntoCanvas(canvas: Canvas, w: Int, h: Int, drawOverlay: Boolean, drawScan: Boolean) {
            val page = entry ?: return
            if (page.bitmap.isRecycled || w <= 0 || h <= 0) return
            dstRect.set(0f, 0f, w.toFloat(), h.toFloat())
            canvas.drawBitmap(page.bitmap, null, dstRect, imgPaint)
            if (!drawOverlay || page.blocks.isEmpty()) return
            val scale = w.toFloat() / resources.displayMetrics.widthPixels.coerceAtLeast(1)
            val padH = dp(4f) * scale
            val padV = dp(2.5f) * scale
            val radius = dp(5f) * scale
            val maxTxtPx = dp(17f) * scale
            val minTxtPx = dp(8.5f) * scale
            for (i in page.blocks.indices) {
                val b = page.blocks[i]
                val left = (b.xmin / 1000f * w - padH).coerceIn(0f, w.toFloat())
                val top = (b.ymin / 1000f * h - padV).coerceIn(0f, h.toFloat())
                val right = (b.xmax / 1000f * w + padH).coerceIn((left + 8f).coerceAtMost(w.toFloat()), w.toFloat())
                var bottom = (b.ymax / 1000f * h + padV).coerceIn((top + 8f).coerceAtMost(h.toFloat()), h.toFloat())
                val innerW = (right - left - padH * 1.4f).roundToInt().coerceAtLeast(8)
                var availH = (bottom - top - padV * 0.8f).coerceAtLeast(6f)
                val startSize = minOf(maxTxtPx, availH * 0.72f).coerceAtLeast(minTxtPx)
                var layout = fitTextLayout(b.text, innerW, availH, startSize, minTxtPx)
                // Mirror rebuildLayouts(): gently expand bottom up to +22% so Vietnamese lines are not clipped on export.
                if (layout.height > availH) {
                    val grow = minOf(layout.height - availH + padV, (bottom - top) * 0.22f + dp(6f) * scale)
                    bottom = (bottom + grow).coerceAtMost(h.toFloat())
                    availH = (bottom - top - padV * 0.8f).coerceAtLeast(6f)
                    layout = fitTextLayout(b.text, innerW, availH, startSize, minTxtPx)
                }
                tmpRect.set(left, top, right, bottom)
                val fill = cachedBgColors.getOrElse(i) { 0xFF1A1F29.toInt() }
                val ink = cachedTextColors.getOrElse(i) { 0xFFF8FAFC.toInt() }
                boxFillPaint.color = Color.argb(246, Color.red(fill), Color.green(fill), Color.blue(fill))
                canvas.drawRoundRect(tmpRect, radius, radius, boxFillPaint)
                textPaint.color = ink
                canvas.save()
                canvas.clipRect(tmpRect)
                canvas.translate(tmpRect.left + padH * 0.7f, (tmpRect.top + (tmpRect.height() - layout.height) * 0.5f).coerceAtLeast(tmpRect.top))
                layout.draw(canvas)
                canvas.restore()
            }
        }

        private fun fitTextLayout(
            txt: String,
            innerW: Int,
            availH: Float,
            startSize: Float,
            minSize: Float
        ): StaticLayout {
            var sz = startSize
            while (sz > minSize) {
                textPaint.textSize = sz
                val layout = StaticLayout.Builder.obtain(txt, 0, txt.length, textPaint, innerW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .setLineSpacing(0f, 1.02f)
                    .build()
                if (layout.height <= availH) return layout
                sz -= 1.5f
            }
            textPaint.textSize = minSize
            return StaticLayout.Builder.obtain(txt, 0, txt.length, textPaint, innerW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setLineSpacing(0f, 1.0f)
                .build()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val page = entry ?: return false
            if (!showTranslated || page.isScanning) return false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    peekRunnable?.let { removeCallbacks(it) }
                    val r = Runnable {
                        peekOriginal = true
                        for (p in pages) p.canvasView.invalidate()
                    }
                    peekRunnable = r
                    postDelayed(r, 220L)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    peekRunnable?.let { removeCallbacks(it); peekRunnable = null }
                    if (peekOriginal) {
                        peekOriginal = false
                        for (p in pages) p.canvasView.invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    peekRunnable?.let { removeCallbacks(it); peekRunnable = null }
                    if (peekOriginal) {
                        peekOriginal = false
                        for (p in pages) p.canvasView.invalidate()
                        return true
                    }
                    for (i in page.blocks.indices.reversed()) {
                        val rect = cachedRects.getOrNull(i) ?: continue
                        if (rect.contains(event.x, event.y)) {
                            clearBlockSelection()
                            selectedIdx = i
                            invalidate()
                            showBlockSelection(page.blocks[i])
                            return true
                        }
                    }
                    clearBlockSelection()
                    return true
                }
            }
            return true
        }

        private fun sampleMedianPerimeterColor(bmp: Bitmap, b: TranslatedBlock): Int {
            val bw = bmp.width
            val bh = bmp.height
            if (bw <= 4 || bh <= 4) return 0xFF1A1F29.toInt()
            val x0 = (b.xmin * bw / 1000).coerceIn(0, bw - 1)
            val x1 = (b.xmax * bw / 1000).coerceIn(x0, bw - 1)
            val y0 = (b.ymin * bh / 1000).coerceIn(0, bh - 1)
            val y1 = (b.ymax * bh / 1000).coerceIn(y0, bh - 1)
            val mx = (x0 + x1) / 2
            val q1x = x0 + (x1 - x0) / 4
            val q3x = x0 + (x1 - x0) * 3 / 4
            val my = (y0 + y1) / 2
            val topE = (y0 - 3).coerceIn(0, bh - 1)
            val botE = (y1 + 3).coerceIn(0, bh - 1)
            val leftE = (x0 - 3).coerceIn(0, bw - 1)
            val rightE = (x1 + 3).coerceIn(0, bw - 1)
            val samples = intArrayOf(
                bmp.getPixel(leftE, topE), bmp.getPixel(q1x, topE), bmp.getPixel(mx, topE),
                bmp.getPixel(q3x, topE), bmp.getPixel(rightE, topE),
                bmp.getPixel(leftE, my), bmp.getPixel(rightE, my),
                bmp.getPixel(leftE, botE), bmp.getPixel(q1x, botE), bmp.getPixel(mx, botE),
                bmp.getPixel(q3x, botE), bmp.getPixel(rightE, botE)
            )
            return YueCtsGeometry.medianColor(samples)
        }
    }

    companion object {
        private const val EXTRA_SCREENSHOT_PATH = "yue_translate_screenshot_path"
        private const val REQ_SCROLL_PROJECTION = 9412

        fun start(ctx: Context, screenshotPath: String) {
            ctx.startActivity(
                Intent(ctx, YueScreenTranslateActivity::class.java).apply {
                    putExtra(EXTRA_SCREENSHOT_PATH, screenshotPath)
                }
            )
        }
    }
}
