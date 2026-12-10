package vn.tp.yue.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient

/**
 * distraction-free Native Reader View for web articles.
 * Supports Paper Light, Warm Sepia, and Night Ink themes plus dynamic font scaling.
 */
class YueReaderActivity : Activity() {

    private lateinit var rootCol: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var scrollView: ScrollView
    private lateinit var articleCol: LinearLayout
    private var readerTheme = 0 // 0=auto, 1=paper, 2=sepia, 3=night, 4=amoled
    private var fontSizeSp = 17f
    private var lineSpacingMult = 1.65f
    private var useSerif = false
    private var parsedTitle = ""
    private var parsedByline = ""
    private var parsedSite = ""
    private val parsedBlocks = ArrayList<Triple<String, String, String>>()
    private var pageUrl = ""

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(EXTRA_INCOGNITO, false) == true) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
        pageUrl = intent?.getStringExtra(EXTRA_URL) ?: ""
        readerTheme = YuePrefsClient.getInt(this, YuePrefsClient.KEY_READER_THEME, 0)
        fontSizeSp = YuePrefsClient.getInt(this, YuePrefsClient.KEY_READER_FONT_SIZE, 17).coerceIn(14, 24).toFloat()
        val filePayload = intent?.getStringExtra(EXTRA_PAYLOAD_FILE)?.let { path ->
            val f = java.io.File(path)
            val txt = runCatching { if (f.isFile) f.readText(Charsets.UTF_8) else "" }.getOrDefault("")
            runCatching { f.delete() }
            txt
        }
        parsePayload(filePayload?.takeIf { it.isNotEmpty() } ?: pendingArticleJson)
        pendingArticleJson = ""

        rootCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        WindowInsetsControllerCompat.applySystemInsets(rootCol, applyTop = true, applyBottom = true)

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(this@YueReaderActivity, 6f), YueTheme.dp(this@YueReaderActivity, 4f), YueTheme.dp(this@YueReaderActivity, 8f), YueTheme.dp(this@YueReaderActivity, 4f))
        }
        articleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(this@YueReaderActivity, 22f), YueTheme.dp(this@YueReaderActivity, 14f), YueTheme.dp(this@YueReaderActivity, 22f), YueTheme.dp(this@YueReaderActivity, 36f))
        }
        scrollView = ScrollView(this).apply {
            addView(articleCol, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        rootCol.addView(topBar)
        rootCol.addView(scrollView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(rootCol)
        render()
    }

    private fun parsePayload(jsonStr: String) {
        if (jsonStr.isBlank()) return
        try {
            val obj = JSONObject(jsonStr)
            parsedTitle = obj.optString("title", "")
            parsedByline = obj.optString("byline", "")
            parsedSite = obj.optString("siteName", "")
            val arr = obj.optJSONArray("blocks") ?: return
            for (i in 0 until arr.length()) {
                val b = arr.optJSONObject(i) ?: continue
                parsedBlocks.add(Triple(b.optString("t", "p"), b.optString("c", ""), b.optString("a", "")))
            }
        } catch (_: Exception) {
        }
    }

    private data class ReaderColors(val bg: Int, val surface: Int, val text: Int, val sub: Int, val accent: Int, val dark: Boolean)

    private fun resolveColors(): ReaderColors {
        val sysDark = YueTheme.resolve(this, false).isDark
        val mode = if (readerTheme == 0) (if (sysDark) 3 else 1) else readerTheme
        return when (mode) {
            2 -> ReaderColors(
                bg = Color.parseColor("#F4ECD8"),
                surface = Color.parseColor("#EAE0C8"),
                text = Color.parseColor("#3B2E1E"),
                sub = Color.parseColor("#73624D"),
                accent = Color.parseColor("#8A5A2B"),
                dark = false
            )
            3 -> ReaderColors(
                bg = Color.parseColor("#111316"),
                surface = Color.parseColor("#1B1F24"),
                text = Color.parseColor("#E3E7EE"),
                sub = Color.parseColor("#9BA3AE"),
                accent = Color.parseColor("#7FB3D5"),
                dark = true
            )
            4 -> ReaderColors(
                bg = Color.BLACK,
                surface = Color.parseColor("#0D0E10"),
                text = Color.parseColor("#E5E7EB"),
                sub = Color.parseColor("#94A3B8"),
                accent = Color.parseColor("#7FB3D5"),
                dark = true
            )
            else -> ReaderColors(
                bg = Color.parseColor("#FAF9F6"),
                surface = Color.parseColor("#EFECE6"),
                text = Color.parseColor("#1D2024"),
                sub = Color.parseColor("#5C636E"),
                accent = Color.parseColor("#2B6A6C"),
                dark = false
            )
        }
    }

    private fun render() {
        val c = resolveColors()
        rootCol.setBackgroundColor(c.bg)
        topBar.setBackgroundColor(c.surface)

        @Suppress("DEPRECATION")
        window.statusBarColor = c.surface
        @Suppress("DEPRECATION")
        window.navigationBarColor = c.bg

        topBar.removeAllViews()
        fun navBtn(icon: String, desc: String, onClick: () -> Unit): ImageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = desc
            setImageDrawable(YueIcons.stroke(this@YueReaderActivity, icon, c.text, 19f))
            background = YueTheme.ripple(this@YueReaderActivity, 0, 18f, c.dark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueReaderActivity, 40f), YueTheme.dp(this@YueReaderActivity, 40f))
            setOnClickListener { onClick() }
        }
        topBar.addView(navBtn(YueIcons.BACK, getString(R.string.back)) { finish() })
        topBar.addView(YueTheme.text(this, parsedSite.ifEmpty { getString(R.string.reader_mode) }, 14f, c.text, medium = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(YueTheme.dp(this@YueReaderActivity, 6f), 0, YueTheme.dp(this@YueReaderActivity, 6f), 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        fun chipBtn(label: String, onClick: () -> Unit): TextView = YueTheme.text(this, label, 13f, c.text, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueReaderActivity, c.bg, 14f, c.dark)
            setPadding(YueTheme.dp(this@YueReaderActivity, 10f), YueTheme.dp(this@YueReaderActivity, 6f), YueTheme.dp(this@YueReaderActivity, 10f), YueTheme.dp(this@YueReaderActivity, 6f))
            setOnClickListener { onClick() }
        }
        topBar.addView(chipBtn("A-") {
            fontSizeSp = (fontSizeSp - 1.5f).coerceAtLeast(14f)
            YuePrefsClient.putInt(this, YuePrefsClient.KEY_READER_FONT_SIZE, fontSizeSp.toInt())
            render()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = YueTheme.dp(this@YueReaderActivity, 4f) })
        topBar.addView(chipBtn("A+") {
            fontSizeSp = (fontSizeSp + 1.5f).coerceAtMost(24f)
            YuePrefsClient.putInt(this, YuePrefsClient.KEY_READER_FONT_SIZE, fontSizeSp.toInt())
            render()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = YueTheme.dp(this@YueReaderActivity, 4f) })
        topBar.addView(chipBtn(if (useSerif) "Sans" else "Serif") {
            useSerif = !useSerif
            render()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = YueTheme.dp(this@YueReaderActivity, 4f) })
        val spacingLabel = when {
            lineSpacingMult < 1.5f -> "1.4x"
            lineSpacingMult > 1.75f -> "1.9x"
            else -> "1.6x"
        }
        topBar.addView(chipBtn(spacingLabel) {
            lineSpacingMult = when {
                lineSpacingMult < 1.5f -> 1.65f
                lineSpacingMult > 1.75f -> 1.4f
                else -> 1.9f
            }
            render()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = YueTheme.dp(this@YueReaderActivity, 4f) })
        val themeTag = when (readerTheme) {
            1 -> getString(R.string.reader_theme_paper)
            2 -> getString(R.string.reader_theme_sepia)
            3 -> getString(R.string.reader_theme_night)
            4 -> getString(R.string.theme_amoled)
            else -> getString(R.string.theme_system)
        }
        topBar.addView(chipBtn(themeTag) {
            readerTheme = (readerTheme + 1) % 5
            YuePrefsClient.putInt(this, YuePrefsClient.KEY_READER_THEME, readerTheme)
            render()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = YueTheme.dp(this@YueReaderActivity, 4f) })
        topBar.addView(navBtn(YueIcons.COPY, getString(R.string.copy_link)) {
            val allText = buildString {
                if (parsedTitle.isNotEmpty()) append(parsedTitle).append("\n\n")
                for ((t, body, _) in parsedBlocks) {
                    if (t != "img") append(body).append("\n\n")
                }
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(parsedTitle, allText))
            Toast.makeText(this, getString(R.string.copied_article), Toast.LENGTH_SHORT).show()
        })

        articleCol.removeAllViews()
        val tf = if (useSerif) Typeface.SERIF else Typeface.SANS_SERIF
        val tfBold = Typeface.create(tf, Typeface.BOLD)

        if (parsedTitle.isNotEmpty()) {
            articleCol.addView(TextView(this).apply {
                text = parsedTitle
                textSize = fontSizeSp + 6f
                typeface = tfBold
                setTextColor(c.text)
                setLineSpacing(0f, 1.25f)
                setPadding(0, 0, 0, YueTheme.dp(this@YueReaderActivity, 8f))
            })
        }
        val meta = listOf(parsedSite, parsedByline).filter { it.isNotBlank() }.joinToString("  \u2022  ")
        if (meta.isNotEmpty()) {
            articleCol.addView(TextView(this).apply {
                text = meta
                textSize = 13f
                typeface = tf
                setTextColor(c.sub)
                setPadding(0, 0, 0, YueTheme.dp(this@YueReaderActivity, 14f))
            })
        }
        articleCol.addView(View(this).apply {
            setBackgroundColor(c.surface)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this@YueReaderActivity, 1.5f)).apply {
                bottomMargin = YueTheme.dp(this@YueReaderActivity, 16f)
            }
        })

        if (parsedBlocks.isEmpty()) {
            articleCol.addView(YueTheme.text(this, getString(R.string.reader_empty), fontSizeSp, c.sub))
        } else {
            for ((kind, content, alt) in parsedBlocks) {
                when (kind) {
                    "img" -> {
                        if (alt.isNotBlank()) {
                            articleCol.addView(TextView(this).apply {
                                text = "[ " + alt.take(90) + " ]"
                                textSize = 12.5f
                                typeface = tf
                                setTextColor(c.sub)
                                setPadding(0, YueTheme.dp(this@YueReaderActivity, 6f), 0, YueTheme.dp(this@YueReaderActivity, 10f))
                            })
                        }
                    }
                    "h" -> {
                        articleCol.addView(TextView(this).apply {
                            text = content
                            textSize = fontSizeSp + 2.5f
                            typeface = tfBold
                            setTextColor(c.text)
                            setLineSpacing(0f, 1.3f)
                            setPadding(0, YueTheme.dp(this@YueReaderActivity, 10f), 0, YueTheme.dp(this@YueReaderActivity, 6f))
                        })
                    }
                    "q" -> {
                        val qBox = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(YueTheme.dp(this@YueReaderActivity, 12f), YueTheme.dp(this@YueReaderActivity, 8f), YueTheme.dp(this@YueReaderActivity, 10f), YueTheme.dp(this@YueReaderActivity, 8f))
                            background = YueTheme.rounded(c.surface, 10f, this@YueReaderActivity)
                        }
                        qBox.addView(View(this).apply {
                            setBackgroundColor(c.accent)
                            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueReaderActivity, 3f), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                                marginEnd = YueTheme.dp(this@YueReaderActivity, 10f)
                            }
                        })
                        qBox.addView(TextView(this).apply {
                            text = content
                            textSize = fontSizeSp - 0.5f
                            typeface = tf
                            setTextColor(c.sub)
                            setLineSpacing(0f, lineSpacingMult)
                        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                        articleCol.addView(qBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = YueTheme.dp(this@YueReaderActivity, 12f)
                        })
                    }
                    "li" -> {
                        articleCol.addView(TextView(this).apply {
                            text = "\u2022  $content"
                            textSize = fontSizeSp
                            typeface = tf
                            setTextColor(c.text)
                            setLineSpacing(0f, lineSpacingMult)
                            setPadding(YueTheme.dp(this@YueReaderActivity, 10f), 0, 0, YueTheme.dp(this@YueReaderActivity, 8f))
                        })
                    }
                    else -> {
                        articleCol.addView(TextView(this).apply {
                            text = content
                            textSize = fontSizeSp
                            typeface = tf
                            setTextColor(c.text)
                            setLineSpacing(0f, lineSpacingMult)
                            setPadding(0, 0, 0, YueTheme.dp(this@YueReaderActivity, 12f))
                        })
                    }
                }
            }
        }
        if (pageUrl.isNotEmpty()) {
            articleCol.addView(TextView(this).apply {
                text = pageUrl
                textSize = 12f
                setTextColor(c.accent)
                setPadding(0, YueTheme.dp(this@YueReaderActivity, 18f), 0, 0)
                setOnClickListener {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(pageUrl)))
                }
            })
        }
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_INCOGNITO = "incognito"
        const val EXTRA_PAYLOAD_FILE = "payload_file"
        var pendingArticleJson: String = ""
    }
}
