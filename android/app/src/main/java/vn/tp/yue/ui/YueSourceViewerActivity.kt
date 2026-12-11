package vn.tp.yue.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat

/**
 * Via-style HTML Page Source Viewer:
 * - Pure plain-text monospace view (100% XSS-safe)
 * - Line numbers + lightweight tag/attribute syntax highlighting
 * - Live search in source, Word Wrap toggle, Copy, and Save `.html` via SAF
 */
class YueSourceViewerActivity : Activity() {

    private var rawSource: String = ""
    private var pageUrl: String = ""
    private var isIncognito = false
    private var wordWrap = true
    private lateinit var codeTv: TextView
    private lateinit var wrapBtn: TextView
    private lateinit var emptyCard: LinearLayout
    private lateinit var vScroll: ScrollView
    private lateinit var hScroll: HorizontalScrollView
    private lateinit var palette: YueTheme.Palette
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var highlightJob: Job? = null

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isIncognito = intent.getBooleanExtra(EXTRA_INCOGNITO, false)
        if (isIncognito) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
        palette = YueTheme.resolve(this, isIncognito)
        YueTheme.applySystemBars(this, palette)

        pageUrl = intent.getStringExtra(EXTRA_URL) ?: ""
        val filePayload = intent.getStringExtra(EXTRA_PAYLOAD_FILE)?.let { path ->
            val f = java.io.File(path)
            val txt = runCatching { if (f.isFile) f.readText(Charsets.UTF_8) else "" }.getOrDefault("")
            runCatching { f.delete() }
            txt
        }
        rawSource = (filePayload?.takeIf { it.isNotEmpty() } ?: pendingSourceText ?: intent.getStringExtra(EXTRA_SOURCE) ?: "").take(512_000)
        pendingSourceText = null

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        WindowInsetsControllerCompat.applySystemInsets(root, applyTop = true, applyBottom = true)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.bg)
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 8f), YueTheme.dp(this@YueSourceViewerActivity, 10f),
                YueTheme.dp(this@YueSourceViewerActivity, 12f), YueTheme.dp(this@YueSourceViewerActivity, 10f))
        }
        header.addView(iconBtn(YueIcons.BACK, getString(R.string.back)) { finish() })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 6f), 0, YueTheme.dp(this@YueSourceViewerActivity, 8f), 0)
        }
        titleCol.addView(YueTheme.text(this, getString(R.string.view_source), 20f, palette.textPrimary, medium = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (pageUrl.isNotEmpty()) {
            titleCol.addView(YueTheme.text(this, pageUrl, 11.5f, palette.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(iconBtn(YueIcons.COPY, getString(R.string.copy)) { copySource() })
        header.addView(iconBtn(YueIcons.DOWNLOAD, getString(R.string.source_save_html)) { saveHtmlViaSaf() })
        root.addView(header)

        // Unified Search Capsule + Word-wrap chip
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 16f), 0,
                YueTheme.dp(this@YueSourceViewerActivity, 16f), YueTheme.dp(this@YueSourceViewerActivity, 10f))
        }
        val (searchPill, _) = YueTheme.buildSearchBar(this, palette, getString(R.string.find_hint)) { q ->
            renderSource(q.trim())
        }
        (searchPill.layoutParams as? LinearLayout.LayoutParams)?.apply {
            leftMargin = 0
            rightMargin = 0
            topMargin = 0
            bottomMargin = 0
        }
        wrapBtn = YueTheme.text(this, getString(R.string.source_wrap), 12.5f, palette.accent, medium = true).apply {
            background = YueTheme.ripple(this@YueSourceViewerActivity, palette.accentSoft, 16f, palette.isDark)
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 12f), YueTheme.dp(this@YueSourceViewerActivity, 10f),
                YueTheme.dp(this@YueSourceViewerActivity, 12f), YueTheme.dp(this@YueSourceViewerActivity, 10f))
            setOnClickListener {
                wordWrap = !wordWrap
                applyWrapContainer()
            }
        }
        searchRow.addView(searchPill, LinearLayout.LayoutParams(0, YueTheme.dp(this, 44f), 1f))
        searchRow.addView(View(this), LinearLayout.LayoutParams(YueTheme.dp(this, 8f), 1))
        searchRow.addView(wrapBtn)
        root.addView(searchRow)

        emptyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueSourceViewerActivity)
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 20f), YueTheme.dp(this@YueSourceViewerActivity, 24f),
                YueTheme.dp(this@YueSourceViewerActivity, 20f), YueTheme.dp(this@YueSourceViewerActivity, 26f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                val m = YueTheme.dp(this@YueSourceViewerActivity, 16f)
                setMargins(m, m, m, m)
            }
            addView(View(this@YueSourceViewerActivity).apply {
                background = YueIllustrations.heroIllustration(this@YueSourceViewerActivity, YueIllustrations.HeroType.SOURCE, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this@YueSourceViewerActivity, 96f)))
            addView(YueTheme.text(this@YueSourceViewerActivity, getString(R.string.source_empty), 14f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(this@YueSourceViewerActivity, 10f), 0, 0)
            })
            visibility = View.GONE
        }
        root.addView(emptyCard)

        // Scrollable code area
        codeTv = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(palette.textPrimary)
            setTextIsSelectable(true)
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 14f), YueTheme.dp(this@YueSourceViewerActivity, 10f),
                YueTheme.dp(this@YueSourceViewerActivity, 14f), YueTheme.dp(this@YueSourceViewerActivity, 20f))
        }
        hScroll = HorizontalScrollView(this).apply {
            isFillViewport = true
        }
        vScroll = YueTheme.createScrollView(this)
        applyWrapContainer()
        root.addView(vScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        renderSource("")
    }

    override fun onResume() {
        super.onResume()
        val live = YueTheme.resolve(this, isIncognito)
        if (live != palette) {
            recreate()
            return
        }
        YueTheme.applySystemBars(this, palette)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val live = YueTheme.resolve(this, isIncognito, newConfig.uiMode)
        if (live != palette) recreate()
    }

    private fun applyWrapContainer() {
        (codeTv.parent as? android.view.ViewGroup)?.removeView(codeTv)
        vScroll.removeAllViews()
        hScroll.removeAllViews()
        codeTv.setHorizontallyScrolling(!wordWrap)
        if (wordWrap) {
            vScroll.addView(codeTv, android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            wrapBtn.setTextColor(palette.accent)
            wrapBtn.background = YueTheme.ripple(this, palette.accentSoft, 14f, palette.isDark)
        } else {
            hScroll.addView(codeTv, android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            vScroll.addView(hScroll, android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            wrapBtn.setTextColor(palette.textSecondary)
            wrapBtn.background = YueTheme.ripple(this, palette.pillBg, 14f, palette.isDark)
        }
    }

    private fun iconBtn(path: String, desc: String, onClick: () -> Unit): ImageView {
        return ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueSourceViewerActivity, path, palette.textPrimary, 20f))
            background = YueTheme.ripple(this@YueSourceViewerActivity, android.graphics.Color.TRANSPARENT, 22f, palette.isDark)
            contentDescription = desc
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueSourceViewerActivity, 44f), YueTheme.dp(this@YueSourceViewerActivity, 44f))
            setOnClickListener { onClick() }
        }
    }

    private fun renderSource(query: String) {
        highlightJob?.cancel()
        if (rawSource.isEmpty()) {
            emptyCard.visibility = View.VISIBLE
            vScroll.visibility = View.GONE
            return
        }
        emptyCard.visibility = View.GONE
        vScroll.visibility = View.VISIBLE
        val numColor = palette.textSecondary
        val tagColor = palette.accent
        val highlightBg = palette.accentSoft
        val qLower = query.lowercase()
        val src = rawSource

        highlightJob = uiScope.launch {
            val sb = withContext(Dispatchers.Default) {
                val lines = src.split('\n')
                val out = SpannableStringBuilder()
                for (idx in lines.indices) {
                    val numStr = String.format("%4d  ", idx + 1)
                    val startLine = out.length
                    out.append(numStr)
                    out.setSpan(ForegroundColorSpan(numColor), startLine, startLine + numStr.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    val textStart = out.length
                    val line = lines[idx]
                    out.append(line)
                    if (idx < lines.lastIndex) out.append('\n')

                    // Lightweight HTML tag highlighting (capped to first 400 lines for instant rendering)
                    if (idx < 400) {
                        var pos = 0
                        while (pos < line.length) {
                            val lt = line.indexOf('<', pos)
                            if (lt < 0) break
                            val gt = line.indexOf('>', lt + 1)
                            if (gt < 0) break
                            out.setSpan(ForegroundColorSpan(tagColor), textStart + lt, textStart + gt + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            pos = gt + 1
                        }
                    }
                    if (qLower.isNotEmpty()) {
                        val lineLower = line.lowercase()
                        var from = 0
                        while (true) {
                            val hit = lineLower.indexOf(qLower, from)
                            if (hit < 0) break
                            out.setSpan(BackgroundColorSpan(highlightBg), textStart + hit, textStart + hit + qLower.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            from = hit + qLower.length
                        }
                    }
                }
                out
            }
            if (!isFinishing && !isDestroyed) {
                codeTv.text = sb
            }
        }
    }

    private fun copySource() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("HTML Source", rawSource))
        Toast.makeText(this, getString(R.string.copied), Toast.LENGTH_SHORT).show()
    }

    private fun saveHtmlViaSaf() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/html"
            putExtra(Intent.EXTRA_TITLE, "page_source.html")
        }
        startActivityForResult(intent, REQ_SAVE_HTML)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SAVE_HTML && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(rawSource.toByteArray(Charsets.UTF_8)) }
                Toast.makeText(this, getString(R.string.source_saved), Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this, getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_SOURCE = "source"
        const val EXTRA_INCOGNITO = "incognito"
        const val EXTRA_PAYLOAD_FILE = "payload_file"
        private const val REQ_SAVE_HTML = 4201

        @Volatile
        var pendingSourceText: String? = null
    }
}
