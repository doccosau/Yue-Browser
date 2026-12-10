package vn.tp.yue.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import vn.tp.yue.R
import vn.tp.yue.core.TabManager

/**
 * Clean 2-column Tab Switcher with RTL-safe margins, safe Bitmap handling,
 * and confirmation dialog before closing all tabs.
 */
class YueTabSwitcherView(
    context: Context,
    private val incognito: Boolean,
    private val callbacks: Callbacks
) : LinearLayout(context) {

    interface Callbacks {
        fun onNewTab()
        fun onSwitchIncognito()
        fun onSelectTab(index: Int)
        fun onCloseTab(index: Int)
        fun onCloseAllTabs()
        fun onDismiss()
    }

    private var palette = YueTheme.resolve(context, incognito)
    private val headerRow = LinearLayout(context)
    private val gridCol = LinearLayout(context).apply { orientation = VERTICAL }

    init {
        orientation = VERTICAL
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        addView(headerRow)
        val scroll = ScrollView(context).apply { addView(gridCol) }
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun show(newPalette: YueTheme.Palette, tabs: List<TabManager.BrowserTab>, activeIndex: Int) {
        palette = newPalette
        setBackgroundColor(palette.bg)
        visibility = View.VISIBLE
        renderHeader(tabs.size)
        renderGrid(tabs, activeIndex)
    }

    fun hide() {
        gridCol.removeAllViews() // Release all ImageView bitmap references immediately!
        visibility = View.GONE
    }

    private fun renderHeader(count: Int) {
        headerRow.removeAllViews()
        headerRow.orientation = HORIZONTAL
        headerRow.gravity = Gravity.CENTER_VERTICAL
        headerRow.setBackgroundColor(palette.toolbarBg)
        headerRow.setPadding(YueTheme.dp(context, 10f), YueTheme.dp(context, 8f), YueTheme.dp(context, 10f), YueTheme.dp(context, 8f))

        val newTabBtn = YueTheme.text(context, "+ ${context.getString(R.string.new_tab)}", 13f, palette.accent, medium = true).apply {
            background = YueTheme.ripple(context, palette.accentSoft, 18f, palette.isDark)
            setPadding(YueTheme.dp(context, 12f), YueTheme.dp(context, 8f), YueTheme.dp(context, 12f), YueTheme.dp(context, 8f))
            setOnClickListener {
                hide()
                callbacks.onNewTab()
            }
        }
        val modeLabel = if (incognito) {
            context.getString(R.string.tabs_incognito, count)
        } else {
            context.getString(R.string.tabs_normal, count)
        }
        val switchModeBtn = YueTheme.text(context, modeLabel, 13f, palette.textPrimary, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(context, palette.pillBg, 16f, palette.isDark)
            setPadding(YueTheme.dp(context, 10f), YueTheme.dp(context, 8f), YueTheme.dp(context, 10f), YueTheme.dp(context, 8f))
            setOnClickListener {
                hide()
                callbacks.onSwitchIncognito()
            }
        }
        val closeAllBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.TRASH, palette.textSecondary, 19f))
            background = YueTheme.ripple(context, 0, 20f, palette.isDark)
            contentDescription = context.getString(R.string.close_all_tabs)
            layoutParams = LayoutParams(YueTheme.dp(context, 44f), YueTheme.dp(context, 44f))
            setOnClickListener {
                AlertDialog.Builder(context)
                    .setMessage(context.getString(R.string.confirm_close_all_tabs))
                    .setPositiveButton(context.getString(R.string.close_all_tabs)) { _, _ ->
                        hide()
                        callbacks.onCloseAllTabs()
                    }
                    .setNegativeButton(context.getString(R.string.cancel), null)
                    .show()
            }
        }
        val doneBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.CLOSE, palette.textPrimary, 20f))
            background = YueTheme.ripple(context, 0, 20f, palette.isDark)
            contentDescription = context.getString(R.string.done)
            layoutParams = LayoutParams(YueTheme.dp(context, 44f), YueTheme.dp(context, 44f))
            setOnClickListener {
                hide()
                callbacks.onDismiss()
            }
        }

        headerRow.addView(newTabBtn)
        headerRow.addView(View(context), LayoutParams(YueTheme.dp(context, 8f), 1))
        headerRow.addView(switchModeBtn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(closeAllBtn)
        headerRow.addView(doneBtn)
    }

    private fun renderGrid(tabs: List<TabManager.BrowserTab>, activeIndex: Int) {
        gridCol.removeAllViews()
        val pad = YueTheme.dp(context, 12f)
        gridCol.setPadding(pad, pad, pad, pad)
        val gap = YueTheme.dp(context, 10f)

        var i = 0
        while (i < tabs.size) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                setPadding(0, 0, 0, gap)
            }
            val leftCard = buildCard(tabs[i], i, i == activeIndex)
            row.addView(leftCard, LayoutParams(0, YueTheme.dp(context, 210f), 1f).apply {
                marginEnd = gap / 2
            })
            if (i + 1 < tabs.size) {
                val rightCard = buildCard(tabs[i + 1], i + 1, i + 1 == activeIndex)
                row.addView(rightCard, LayoutParams(0, YueTheme.dp(context, 210f), 1f).apply {
                    marginStart = gap / 2
                })
            } else {
                row.addView(View(context), LayoutParams(0, 1, 1f).apply { marginStart = gap / 2 })
            }
            gridCol.addView(row)
            i += 2
        }
    }

    private fun buildCard(tab: TabManager.BrowserTab, index: Int, isActive: Boolean): LinearLayout {
        val strokeColor = if (isActive) palette.accent else palette.divider
        val strokeDp = if (isActive) 2f else 1f
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 18f, context, strokeColor, strokeDp)
            clipToOutline = true
        }
        val titleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(context, 10f), YueTheme.dp(context, 4f), YueTheme.dp(context, 4f), YueTheme.dp(context, 4f))
        }
        val titleText = tab.title.ifBlank { if (tab.isNtp) context.getString(R.string.new_tab) else tab.url }
        titleRow.addView(YueTheme.text(context, titleText, 12.5f, palette.textPrimary, medium = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val closeBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.CLOSE, palette.textSecondary, 16f))
            background = YueTheme.ripple(context, 0, 18f, palette.isDark)
            layoutParams = LayoutParams(YueTheme.dp(context, 36f), YueTheme.dp(context, 36f))
            setOnClickListener { callbacks.onCloseTab(index) }
        }
        titleRow.addView(closeBtn)
        card.addView(titleRow)

        val preview = FrameLayout(context).apply {
            setBackgroundColor(palette.bg)
        }
        val bmp = tab.thumbnail
        if (bmp != null && !bmp.isRecycled) {
            preview.addView(ImageView(context).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        } else if (tab.isNtp) {
            preview.addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.brandEmblem(context, palette.accent, 34f))
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        } else {
            preview.addView(YueTheme.text(context, titleText.take(1).uppercase(), 24f, palette.textSecondary, medium = true).apply {
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        card.addView(preview, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        card.setOnClickListener {
            hide()
            callbacks.onSelectTab(index)
        }
        return card
    }
}
