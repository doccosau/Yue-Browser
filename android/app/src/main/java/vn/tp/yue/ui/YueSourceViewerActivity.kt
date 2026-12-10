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
    private var wordWrap = true
    private lateinit var codeTv: TextView
    private lateinit var palette: YueTheme.Palette

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incognito = intent.getBooleanExtra(EXTRA_INCOGNITO, false)
        if (incognito) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
        palette = YueTheme.resolve(this, incognito)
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

        // Header bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.toolbarBg)
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 8f), YueTheme.dp(this@YueSourceViewerActivity, 6f),
                YueTheme.dp(this@YueSourceViewerActivity, 8f), YueTheme.dp(this@YueSourceViewerActivity, 6f))
        }
        header.addView(iconBtn(YueIcons.BACK, getString(R.string.back)) { finish() })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 8f), 0, YueTheme.dp(this@YueSourceViewerActivity, 8f), 0)
        }
        titleCol.addView(YueTheme.text(this, getString(R.string.view_source), 16f, palette.textPrimary, medium = true))
        if (pageUrl.isNotEmpty()) {
            titleCol.addView(YueTheme.text(this, pageUrl, 11f, palette.textSecondary).apply {
                maxLines = 1
            })
        }
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(iconBtn(YueIcons.COPY, getString(R.string.copy)) { copySource() })
        header.addView(iconBtn(YueIcons.DOWNLOAD, getString(R.string.source_save_html)) { saveHtmlViaSaf() })
        root.addView(header)

        // Search + Word-wrap toolbar
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.surface)
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 12f), YueTheme.dp(this@YueSourceViewerActivity, 6f),
                YueTheme.dp(this@YueSourceViewerActivity, 12f), YueTheme.dp(this@YueSourceViewerActivity, 6f))
        }
        val searchInput = EditText(this).apply {
            hint = getString(R.string.find_hint)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            background = YueTheme.rounded(palette.pillBg, 16f, this@YueSourceViewerActivity)
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 12f), YueTheme.dp(this@YueSourceViewerActivity, 6f),
                YueTheme.dp(this@YueSourceViewerActivity, 12f), YueTheme.dp(this@YueSourceViewerActivity, 6f))
            textSize = 13f
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    renderSource(s?.toString()?.trim() ?: "")
                }
            })
        }
        val wrapBtn = YueTheme.text(this, getString(R.string.source_wrap), 12f, palette.accent, medium = true).apply {
            background = YueTheme.ripple(this@YueSourceViewerActivity, palette.accentSoft, 14f, palette.isDark)
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 10f), YueTheme.dp(this@YueSourceViewerActivity, 6f),
                YueTheme.dp(this@YueSourceViewerActivity, 10f), YueTheme.dp(this@YueSourceViewerActivity, 6f))
            setOnClickListener {
                wordWrap = !wordWrap
                codeTv.setHorizontallyScrolling(!wordWrap)
            }
        }
        searchRow.addView(searchInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        searchRow.addView(View(this), LinearLayout.LayoutParams(YueTheme.dp(this, 8f), 1))
        searchRow.addView(wrapBtn)
        root.addView(searchRow)

        // Scrollable code area
        codeTv = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(palette.textPrimary)
            setTextIsSelectable(true)
            setPadding(YueTheme.dp(this@YueSourceViewerActivity, 10f), YueTheme.dp(this@YueSourceViewerActivity, 10f),
                YueTheme.dp(this@YueSourceViewerActivity, 10f), YueTheme.dp(this@YueSourceViewerActivity, 20f))
        }
        val vScroll = ScrollView(this).apply {
            val hScroll = HorizontalScrollView(this@YueSourceViewerActivity).apply {
                isFillViewport = true
                addView(codeTv)
            }
            addView(hScroll)
        }
        root.addView(vScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        renderSource("")
    }

    private fun iconBtn(path: String, desc: String, onClick: () -> Unit): ImageView {
        return ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueSourceViewerActivity, path, palette.textPrimary, 20f))
            background = YueTheme.ripple(this@YueSourceViewerActivity, 0, 20f, palette.isDark)
            contentDescription = desc
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueSourceViewerActivity, 44f), YueTheme.dp(this@YueSourceViewerActivity, 44f))
            setOnClickListener { onClick() }
        }
    }

    private fun renderSource(query: String) {
        if (rawSource.isEmpty()) {
            codeTv.text = getString(R.string.source_empty)
            return
        }
        val lines = rawSource.split('\n')
        val sb = SpannableStringBuilder()
        val numColor = palette.textSecondary
        val tagColor = palette.accent
        val highlightBg = if (palette.isDark) 0xFF665200.toInt() else 0xFFFFEB3B.toInt()
        val qLower = query.lowercase()

        for (idx in lines.indices) {
            val numStr = String.format("%4d  ", idx + 1)
            val startLine = sb.length
            sb.append(numStr)
            sb.setSpan(ForegroundColorSpan(numColor), startLine, startLine + numStr.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val textStart = sb.length
            val line = lines[idx]
            sb.append(line)
            if (idx < lines.lastIndex) sb.append('\n')

            // Lightweight HTML tag highlighting (capped to first 400 lines for instant rendering)
            if (idx < 400) {
                var pos = 0
                while (pos < line.length) {
                    val lt = line.indexOf('<', pos)
                    if (lt < 0) break
                    val gt = line.indexOf('>', lt + 1)
                    if (gt < 0) break
                    sb.setSpan(ForegroundColorSpan(tagColor), textStart + lt, textStart + gt + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    pos = gt + 1
                }
            }
            if (qLower.isNotEmpty()) {
                val lineLower = line.lowercase()
                var from = 0
                while (true) {
                    val hit = lineLower.indexOf(qLower, from)
                    if (hit < 0) break
                    sb.setSpan(BackgroundColorSpan(highlightBg), textStart + hit, textStart + hit + qLower.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    from = hit + qLower.length
                }
            }
        }
        codeTv.text = sb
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
