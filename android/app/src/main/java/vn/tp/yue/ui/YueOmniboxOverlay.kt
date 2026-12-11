package vn.tp.yue.ui

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Privacy-respecting Omnibox & Search Overlay:
 * - Reads clipboard ONLY ONCE when opened (never on every keystroke — zero Android 12+ toast spam!)
 *   and skips auto-reading clipboard in Incognito mode.
 * - Loads bookmarks/history & remote suggestions off the UI thread via Coroutines (zero ANR / thread leak!).
 * - Respects user's Remote Suggest toggle and active language (`vi`/`en`).
 */
class YueOmniboxOverlay(
    context: Context,
    private val incognito: Boolean,
    private val scope: CoroutineScope,
    private val callbacks: Callbacks
) : LinearLayout(context) {

    interface Callbacks {
        fun onSubmit(input: String)
        fun onVoiceClicked()
        fun onQrClicked()
        fun onCopyUrl(url: String)
        fun onShareUrl(url: String)
        fun onShowQr(url: String)
        fun onDismiss()
    }

    private var palette = YueTheme.resolve(context, incognito)
    private val inputEt: EditText
    private val clearOrMicBtn: ImageView
    private val qrBtn: ImageView
    private val backBtn: ImageView
    private val currentActionRow: LinearLayout
    private val currentHostTv: android.widget.TextView
    private val copyCurrentBtn: ImageView
    private val shareCurrentBtn: ImageView
    private val qrCurrentBtn: ImageView
    private val listCol: LinearLayout
    private var suggestJob: Job? = null
    private var cachedClipboard: String = ""
    private var currentActiveUrl: String = ""

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = View.GONE
        isClickable = true
        isFocusable = true

        val panelW = YueTheme.responsiveWidthPx(context, 640f)

        val bar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(context, 6f), YueTheme.dp(context, 6f), YueTheme.dp(context, 6f), YueTheme.dp(context, 6f))
        }
        backBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LayoutParams(YueTheme.dp(context, 44f), YueTheme.dp(context, 44f))
            setOnClickListener { hide() }
        }
        inputEt = EditText(context).apply {
            hint = context.getString(R.string.omnibox_hint)
            typeface = YueTheme.typefaceRegular()
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            textSize = 14.5f
            setPadding(YueTheme.dp(context, 14f), 0, YueTheme.dp(context, 10f), 0)
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_GO ||
                    (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                ) {
                    val q = text?.toString()?.trim() ?: ""
                    hide()
                    if (q.isNotEmpty()) callbacks.onSubmit(q)
                    true
                } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString() ?: ""
                    updateActionIcon(q.isNotEmpty())
                    scheduleSuggestions(q)
                }
            })
        }
        qrBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LayoutParams(YueTheme.dp(context, 42f), YueTheme.dp(context, 42f))
            contentDescription = context.getString(R.string.qr_scanner)
            setOnClickListener {
                hide()
                callbacks.onQrClicked()
            }
        }
        clearOrMicBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LayoutParams(YueTheme.dp(context, 42f), YueTheme.dp(context, 42f))
            setOnClickListener {
                if (!inputEt.text.isNullOrEmpty()) {
                    inputEt.setText("")
                } else {
                    hide()
                    callbacks.onVoiceClicked()
                }
            }
        }
        bar.addView(backBtn)
        bar.addView(inputEt, LayoutParams(0, YueTheme.dp(context, 42f), 1f))
        bar.addView(qrBtn)
        bar.addView(clearOrMicBtn)
        addView(bar, LayoutParams(panelW, LayoutParams.WRAP_CONTENT))

        currentHostTv = YueTheme.text(context, "", 13f, palette.textSecondary, medium = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        fun actionChip(descRes: Int, onClick: () -> Unit): ImageView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = context.getString(descRes)
            layoutParams = LayoutParams(YueTheme.dp(context, 40f), YueTheme.dp(context, 38f))
            setOnClickListener { onClick() }
        }
        copyCurrentBtn = actionChip(R.string.copy_link) {
            val u = currentActiveUrl
            hide()
            if (u.isNotEmpty()) callbacks.onCopyUrl(u)
        }
        shareCurrentBtn = actionChip(R.string.share_link) {
            val u = currentActiveUrl
            hide()
            if (u.isNotEmpty()) callbacks.onShareUrl(u)
        }
        qrCurrentBtn = actionChip(R.string.qr_share_title) {
            val u = currentActiveUrl
            hide()
            if (u.isNotEmpty()) callbacks.onShowQr(u)
        }
        currentActionRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(YueTheme.dp(context, 14f), YueTheme.dp(context, 4f), YueTheme.dp(context, 10f), YueTheme.dp(context, 4f))
            addView(currentHostTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(copyCurrentBtn)
            addView(shareCurrentBtn)
            addView(qrCurrentBtn)
        }
        addView(currentActionRow, LayoutParams(panelW, LayoutParams.WRAP_CONTENT))

        listCol = LinearLayout(context).apply { orientation = VERTICAL }
        val scroll = YueTheme.createScrollView(context, listCol, maxWidthDp = 640f)
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun applyPalette(newPalette: YueTheme.Palette) {
        palette = newPalette
        setBackgroundColor(palette.bg)
        inputEt.setTextColor(palette.textPrimary)
        inputEt.setHintTextColor(palette.textSecondary)
        inputEt.background = YueTheme.rounded(palette.pillBg, 21f, context, palette.divider, 0.75f)
        backBtn.setImageDrawable(YueIcons.stroke(context, YueIcons.BACK, palette.textPrimary, 20f))
        backBtn.background = YueTheme.ripple(context, Color.TRANSPARENT, 22f, palette.isDark)
        qrBtn.setImageDrawable(YueIcons.stroke(context, YueIcons.QR, palette.textPrimary, 19f))
        qrBtn.background = YueTheme.ripple(context, Color.TRANSPARENT, 21f, palette.isDark)
        clearOrMicBtn.background = YueTheme.ripple(context, Color.TRANSPARENT, 21f, palette.isDark)
        currentActionRow.background = YueTheme.rounded(palette.surface, 0f, context, palette.divider, 0.75f)
        currentHostTv.setTextColor(palette.textSecondary)
        copyCurrentBtn.setImageDrawable(YueIcons.stroke(context, YueIcons.COPY, palette.textPrimary, 18f))
        copyCurrentBtn.background = YueTheme.ripple(context, Color.TRANSPARENT, 20f, palette.isDark)
        shareCurrentBtn.setImageDrawable(YueIcons.stroke(context, YueIcons.SHARE, palette.textPrimary, 18f))
        shareCurrentBtn.background = YueTheme.ripple(context, 0, 18f, palette.isDark)
        qrCurrentBtn.setImageDrawable(YueIcons.stroke(context, YueIcons.QR, palette.textPrimary, 18f))
        qrCurrentBtn.background = YueTheme.ripple(context, 0, 18f, palette.isDark)
        updateActionIcon(!inputEt.text.isNullOrEmpty())
    }

    fun show(initialUrl: String) {
        // Read clipboard ONCE on open (skip in Incognito for strict privacy)
        cachedClipboard = if (incognito) "" else readClipboardOnce()
        currentActiveUrl = initialUrl
        val isHttp = initialUrl.startsWith("http://") || initialUrl.startsWith("https://")
        currentActionRow.visibility = if (isHttp) View.VISIBLE else View.GONE
        if (isHttp) {
            currentHostTv.text = initialUrl
        }
        visibility = View.VISIBLE
        val display = if (initialUrl.startsWith("yue://")) "" else initialUrl
        inputEt.setText(display)
        inputEt.selectAll()
        inputEt.requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(inputEt, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hide() {
        suggestJob?.cancel()
        visibility = View.GONE
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(inputEt.windowToken, 0)
        callbacks.onDismiss()
    }

    private fun updateActionIcon(hasText: Boolean) {
        val path = if (hasText) YueIcons.CLOSE else YueIcons.MIC
        clearOrMicBtn.setImageDrawable(YueIcons.stroke(context, path, palette.textPrimary, 19f))
    }

    private fun readClipboardOnce(): String {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.take(256) ?: ""
        } catch (_: RuntimeException) {
            ""
        }
    }

    private fun scheduleSuggestions(rawQuery: String) {
        suggestJob?.cancel()
        val q = rawQuery.trim()
        suggestJob = scope.launch {
            val localRows = withContext(Dispatchers.IO) {
                val out = mutableListOf<Triple<String, String, String>>() // icon, title, target
                if (q.isEmpty() && cachedClipboard.isNotEmpty()) {
                    out.add(Triple(YueIcons.COPY, context.getString(R.string.paste_and_go) + ": " + cachedClipboard, cachedClipboard))
                }
                val bms = YuePrefsClient.loadBookmarks(context)
                for (bm in bms) {
                    if (q.isEmpty() || bm.title.contains(q, true) || bm.url.contains(q, true)) {
                        out.add(Triple(YueIcons.BOOKMARK, bm.title, bm.url))
                        if (out.size >= 4) break
                    }
                }
                if (!incognito) {
                    val hist = YuePrefsClient.loadHistory(context, 40)
                    for (h in hist) {
                        if (q.isEmpty() || h.title.contains(q, true) || h.url.contains(q, true)) {
                            if (out.none { it.third == h.url }) {
                                out.add(Triple(YueIcons.HISTORY, h.title, h.url))
                            }
                            if (out.size >= 8) break
                        }
                    }
                }
                out
            }
            renderRows(localRows)

            val remoteEnabled = !incognito && YuePrefsClient.getBool(context, YuePrefsClient.KEY_REMOTE_SUGGEST, true)
            if (remoteEnabled && q.length >= 2 && !q.contains("://") && !q.contains("192.168.") && !q.startsWith("127.")) {
                delay(180L)
                val remote = withContext(Dispatchers.IO) { fetchRemoteSuggestions(q) }
                if (remote.isNotEmpty()) {
                    val merged = localRows + remote.map { Triple(YueIcons.SEARCH, it, it) }
                    renderRows(merged.take(12))
                }
            }
        }
    }

    private fun fetchRemoteSuggestions(query: String): List<String> {
        val lang = YueLocaleHelper.activeLanguageCode(context)
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://suggestqueries.google.com/complete/search?client=firefox&hl=$lang&q=$encoded")
        var conn: HttpURLConnection? = null
        return try {
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 2000
                readTimeout = 2000
                requestMethod = "GET"
            }
            if (conn.responseCode != 200) return emptyList()
            val body = conn.inputStream.bufferedReader().use { r ->
                val buf = CharArray(16_384)
                val n = r.read(buf)
                if (n > 0) String(buf, 0, n) else ""
            }
            val root = JSONArray(body)
            val arr = root.optJSONArray(1) ?: return emptyList()
            (0 until minOf(arr.length(), 6)).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    private fun renderRows(rows: List<Triple<String, String, String>>) {
        listCol.removeAllViews()
        for ((icon, title, target) in rows) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(context, 0, 0f, palette.isDark)
                setPadding(YueTheme.dp(context, 16f), YueTheme.dp(context, 11f), YueTheme.dp(context, 16f), YueTheme.dp(context, 11f))
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(context, icon, palette.textSecondary, 18f))
                }, LayoutParams(YueTheme.dp(context, 24f), YueTheme.dp(context, 24f)))
                val col = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(YueTheme.dp(context, 14f), 0, 0, 0)
                    addView(YueTheme.text(context, title, 14f, palette.textPrimary).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    if (target != title) {
                        addView(YueTheme.text(context, target, 11.5f, palette.textSecondary).apply {
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                    }
                }
                addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                setOnClickListener {
                    hide()
                    callbacks.onSubmit(target)
                }
            }
            listCol.addView(row)
        }
    }
}
