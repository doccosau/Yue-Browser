package vn.tp.yue.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative

/**
 * Dedicated Enterprise Fullscreen Bookmarks Manager (MagicOS 11 × Brave × Tịch Phong):
 * - Instant live search across titles & URLs
 * - Add, Edit, Copy, Open in New Tab, and Delete bookmarks
 * - Clean MagicOS 11 grouped 20dp cards + SVG Hero empty state
 */
class YueBookmarksActivity : Activity() {

    private lateinit var palette: YueTheme.Palette
    private lateinit var listCol: LinearLayout
    private var allBookmarks: List<YuePrefsClient.BookmarkEntry> = emptyList()
    private var currentQuery: String = ""

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incognito = intent.getBooleanExtra(EXTRA_INCOGNITO, false)
        palette = YueTheme.resolve(this, incognito)
        YueTheme.applySystemBars(this, palette)
        val canvasBg = YueTheme.settingsCanvas(palette)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvasBg)
        }
        WindowInsetsControllerCompat.applySystemInsets(root, applyTop = true, applyBottom = true)

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(canvasBg)
            setPadding(
                YueTheme.dp(this@YueBookmarksActivity, 8f),
                YueTheme.dp(this@YueBookmarksActivity, 10f),
                YueTheme.dp(this@YueBookmarksActivity, 10f),
                YueTheme.dp(this@YueBookmarksActivity, 8f)
            )
        }
        topBar.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBookmarksActivity, YueIcons.BACK, palette.textPrimary, 20f))
            background = YueTheme.ripple(this@YueBookmarksActivity, Color.TRANSPARENT, 22f, palette.isDark)
            contentDescription = getString(R.string.back)
            layoutParams = LinearLayout.LayoutParams(
                YueTheme.dp(this@YueBookmarksActivity, 44f),
                YueTheme.dp(this@YueBookmarksActivity, 44f)
            )
            setOnClickListener { finish() }
        })
        topBar.addView(YueTheme.text(this, getString(R.string.bookmarks), 20f, palette.textPrimary, medium = true).apply {
            setPadding(YueTheme.dp(this@YueBookmarksActivity, 6f), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBookmarksActivity, YueIcons.PLUS, palette.accent, 21f))
            background = YueTheme.ripple(this@YueBookmarksActivity, palette.accentSoft, 20f, palette.isDark)
            contentDescription = getString(R.string.bookmarks_add)
            layoutParams = LinearLayout.LayoutParams(
                YueTheme.dp(this@YueBookmarksActivity, 40f),
                YueTheme.dp(this@YueBookmarksActivity, 40f)
            )
            setOnClickListener { showAddOrEditDialog(null) }
        })
        root.addView(topBar)

        // Elevated MagicOS 11 Search Capsule
        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 22f, this@YueBookmarksActivity, palette.divider, 0.7f)
            setPadding(
                YueTheme.dp(this@YueBookmarksActivity, 14f),
                0,
                YueTheme.dp(this@YueBookmarksActivity, 12f),
                0
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                YueTheme.dp(this@YueBookmarksActivity, 44f)
            ).apply {
                marginStart = YueTheme.dp(this@YueBookmarksActivity, 16f)
                marginEnd = YueTheme.dp(this@YueBookmarksActivity, 16f)
                bottomMargin = YueTheme.dp(this@YueBookmarksActivity, 10f)
            }
        }
        searchBox.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBookmarksActivity, YueIcons.SEARCH, palette.textSecondary, 17f))
        }, LinearLayout.LayoutParams(YueTheme.dp(this, 22f), YueTheme.dp(this, 22f)))
        searchBox.addView(EditText(this).apply {
            hint = getString(R.string.bookmarks_search_hint)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            background = null
            textSize = 14f
            isSingleLine = true
            setPadding(YueTheme.dp(this@YueBookmarksActivity, 10f), 0, 0, 0)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    currentQuery = s?.toString()?.trim() ?: ""
                    renderList()
                }
            })
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        root.addView(searchBox)

        listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YueBookmarksActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YueBookmarksActivity, 2f), hPad, YueTheme.dp(this@YueBookmarksActivity, 24f))
        }
        root.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(listCol)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        reloadData()
    }

    private fun reloadData() {
        allBookmarks = YuePrefsClient.loadBookmarks(this)
        renderList()
    }

    private fun renderList() {
        listCol.removeAllViews()
        val filtered = if (currentQuery.isEmpty()) {
            allBookmarks
        } else {
            allBookmarks.filter {
                it.title.contains(currentQuery, ignoreCase = true) ||
                    it.url.contains(currentQuery, ignoreCase = true)
            }
        }

        if (filtered.isEmpty()) {
            val emptyCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueBookmarksActivity)
                setPadding(
                    YueTheme.dp(this@YueBookmarksActivity, 20f),
                    YueTheme.dp(this@YueBookmarksActivity, 22f),
                    YueTheme.dp(this@YueBookmarksActivity, 20f),
                    YueTheme.dp(this@YueBookmarksActivity, 26f)
                )
            }
            emptyCard.addView(View(this).apply {
                background = YueIllustrations.heroIllustration(this@YueBookmarksActivity, YueIllustrations.HeroType.BROWSING, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this, 100f)))
            val msg = if (currentQuery.isNotEmpty()) getString(R.string.search_no_results) else getString(R.string.bookmarks_empty)
            emptyCard.addView(YueTheme.text(this, msg, 14f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(this@YueBookmarksActivity, 10f), 0, 0)
            })
            listCol.addView(emptyCard)
            return
        }

        listCol.addView(YueTheme.text(this, getString(R.string.bookmarks_count, filtered.size).uppercase(), 11.5f, palette.textSecondary, medium = true).apply {
            letterSpacing = 0.08f
            setPadding(YueTheme.dp(this@YueBookmarksActivity, 10f), YueTheme.dp(this@YueBookmarksActivity, 4f), 0, YueTheme.dp(this@YueBookmarksActivity, 8f))
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueBookmarksActivity)
            clipToOutline = true
        }
        filtered.forEachIndexed { idx, bm ->
            if (idx > 0) {
                card.addView(View(this).apply {
                    setBackgroundColor(palette.divider)
                    alpha = 0.5f
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = YueTheme.dp(this@YueBookmarksActivity, 64f)
                        marginEnd = YueTheme.dp(this@YueBookmarksActivity, 16f)
                    }
                })
            }
            card.addView(buildBookmarkRow(bm))
        }
        listCol.addView(card)
    }

    private fun buildBookmarkRow(bm: YuePrefsClient.BookmarkEntry): LinearLayout {
        val host = YueNative.nativeExtractHost(bm.url).ifBlank { bm.url }
        val letter = bm.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "Y"
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(this@YueBookmarksActivity, Color.TRANSPARENT, 0f, palette.isDark)
            setPadding(
                YueTheme.dp(this@YueBookmarksActivity, 14f),
                YueTheme.dp(this@YueBookmarksActivity, 12f),
                YueTheme.dp(this@YueBookmarksActivity, 8f),
                YueTheme.dp(this@YueBookmarksActivity, 12f)
            )
            addView(YueTheme.text(this@YueBookmarksActivity, letter, 15.5f, palette.accent, medium = true).apply {
                gravity = Gravity.CENTER
                background = YueTheme.rounded(palette.accentSoft, 12f, this@YueBookmarksActivity)
            }, LinearLayout.LayoutParams(YueTheme.dp(this@YueBookmarksActivity, 38f), YueTheme.dp(this@YueBookmarksActivity, 38f)))

            val info = LinearLayout(this@YueBookmarksActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(this@YueBookmarksActivity, 12f), 0, YueTheme.dp(this@YueBookmarksActivity, 4f), 0)
                addView(YueTheme.text(this@YueBookmarksActivity, bm.title.ifBlank { host }, 14.5f, palette.textPrimary, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(YueTheme.text(this@YueBookmarksActivity, host, 12f, palette.textSecondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, YueTheme.dp(this@YueBookmarksActivity, 2f), 0, 0)
                })
            }
            addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            addView(ImageView(this@YueBookmarksActivity).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(this@YueBookmarksActivity, YueIcons.MORE_VERT, palette.textSecondary, 18f))
                background = YueTheme.ripple(this@YueBookmarksActivity, Color.TRANSPARENT, 18f, palette.isDark)
                setOnClickListener { showItemMenu(bm) }
            }, LinearLayout.LayoutParams(YueTheme.dp(this@YueBookmarksActivity, 38f), YueTheme.dp(this@YueBookmarksActivity, 38f)))

            setOnClickListener { deliverOpen(bm.url, newTab = false) }
            setOnLongClickListener {
                showItemMenu(bm)
                true
            }
        }
    }

    private fun showItemMenu(bm: YuePrefsClient.BookmarkEntry) {
        val opts = arrayOf(
            getString(R.string.open_in_new_tab),
            getString(R.string.edit),
            getString(R.string.copy_link),
            getString(R.string.delete)
        )
        AlertDialog.Builder(this)
            .setTitle(bm.title.ifBlank { bm.url })
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> deliverOpen(bm.url, newTab = true)
                    1 -> showAddOrEditDialog(bm)
                    2 -> {
                        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Bookmark", bm.url))
                        Toast.makeText(this, getString(R.string.copied), Toast.LENGTH_SHORT).show()
                    }
                    3 -> {
                        YuePrefsClient.deleteBookmark(this, bm.url)
                        reloadData()
                    }
                }
            }
            .show()
    }

    private fun showAddOrEditDialog(existing: YuePrefsClient.BookmarkEntry?) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = YueTheme.dp(this@YueBookmarksActivity, 18f)
            setPadding(p, p, p, p)
        }
        val titleEt = EditText(this).apply {
            hint = getString(R.string.shortcut_title)
            setText(existing?.title ?: "")
            isSingleLine = true
        }
        val urlEt = EditText(this).apply {
            hint = getString(R.string.shortcut_url)
            setText(existing?.url ?: "https://")
            isSingleLine = true
        }
        col.addView(titleEt)
        col.addView(urlEt)

        AlertDialog.Builder(this)
            .setTitle(getString(if (existing == null) R.string.bookmarks_add else R.string.bookmarks_edit))
            .setView(col)
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                val t = titleEt.text?.toString()?.trim() ?: ""
                val u = urlEt.text?.toString()?.trim() ?: ""
                if (u.isNotEmpty()) {
                    YuePrefsClient.saveBookmark(this, existing?.url ?: "", u, t.ifEmpty { u })
                    reloadData()
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun deliverOpen(url: String, newTab: Boolean) {
        setResult(RESULT_OK, Intent().apply {
            putExtra(EXTRA_OPEN_URL, url)
            putExtra(EXTRA_NEW_TAB, newTab)
        })
        finish()
    }

    companion object {
        const val EXTRA_INCOGNITO = "incognito"
        const val EXTRA_OPEN_URL = "open_url"
        const val EXTRA_NEW_TAB = "new_tab"
    }
}
