package vn.tp.yue.ui

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import vn.tp.yue.R
import vn.tp.yue.core.TabManager
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import kotlin.math.abs

/**
 * Multi-Mode Tab Switcher (Mi Browser style):
 * - 0: 2-Column Grid
 * - 1: Vertical Stack Cards (full-width preview)
 * - 2: Horizontal Carousel Cards
 * - 3: Compact List (high density)
 * Uses View.foreground for crisp uniform rounded active borders over thumbnail previews.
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
    private val contentHost = FrameLayout(context)
    private var currentTabs: List<TabManager.BrowserTab> = emptyList()
    private var currentActiveIndex: Int = 0

    init {
        orientation = VERTICAL
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        addView(headerRow)
        addView(contentHost, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun show(newPalette: YueTheme.Palette, tabs: List<TabManager.BrowserTab>, activeIndex: Int) {
        palette = newPalette
        currentTabs = tabs
        currentActiveIndex = activeIndex
        setBackgroundColor(palette.bg)
        visibility = View.VISIBLE
        renderHeader(tabs.size)
        renderTabsByMode()
    }

    fun hide() {
        contentHost.removeAllViews() // Release all ImageView bitmap references immediately
        currentTabs = emptyList()
        visibility = View.GONE
    }

    private fun currentMode(): Int =
        YuePrefsClient.getInt(context, YuePrefsClient.KEY_TAB_VIEW_MODE, MODE_GRID).coerceIn(0, 3)

    private fun renderHeader(count: Int) {
        headerRow.removeAllViews()
        headerRow.orientation = HORIZONTAL
        headerRow.gravity = Gravity.CENTER_VERTICAL
        headerRow.setBackgroundColor(palette.toolbarBg)
        headerRow.setPadding(YueTheme.dp(context, 10f), YueTheme.dp(context, 8f), YueTheme.dp(context, 6f), YueTheme.dp(context, 8f))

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
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = YueTheme.ripple(context, palette.pillBg, 16f, palette.isDark)
            setPadding(YueTheme.dp(context, 10f), YueTheme.dp(context, 8f), YueTheme.dp(context, 10f), YueTheme.dp(context, 8f))
            setOnClickListener {
                hide()
                callbacks.onSwitchIncognito()
            }
        }
        val viewModeBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.LAYOUT, palette.textPrimary, 19f))
            background = YueTheme.ripple(context, 0, 20f, palette.isDark)
            contentDescription = context.getString(R.string.tab_view_mode_title)
            layoutParams = LayoutParams(YueTheme.dp(context, 42f), YueTheme.dp(context, 42f))
            setOnClickListener { showViewModePicker() }
        }
        val closeAllBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.TRASH, palette.textSecondary, 19f))
            background = YueTheme.ripple(context, 0, 20f, palette.isDark)
            contentDescription = context.getString(R.string.close_all_tabs)
            layoutParams = LayoutParams(YueTheme.dp(context, 42f), YueTheme.dp(context, 42f))
            setOnClickListener {
                YueDialogs.showConfirm(
                    ctx = context,
                    title = context.getString(R.string.close_all_tabs),
                    message = context.getString(R.string.confirm_close_all_tabs),
                    positiveText = context.getString(R.string.close_all_tabs),
                    negativeText = context.getString(R.string.cancel),
                    iconPath = YueIcons.TRASH,
                    danger = true,
                    palette = palette,
                    onPositive = {
                        hide()
                        callbacks.onCloseAllTabs()
                    }
                )
            }
        }
        val doneBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.CLOSE, palette.textPrimary, 20f))
            background = YueTheme.ripple(context, 0, 20f, palette.isDark)
            contentDescription = context.getString(R.string.done)
            layoutParams = LayoutParams(YueTheme.dp(context, 42f), YueTheme.dp(context, 42f))
            setOnClickListener {
                hide()
                callbacks.onDismiss()
            }
        }

        headerRow.addView(newTabBtn)
        headerRow.addView(View(context), LayoutParams(YueTheme.dp(context, 6f), 1))
        headerRow.addView(switchModeBtn, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(viewModeBtn)
        headerRow.addView(closeAllBtn)
        headerRow.addView(doneBtn)
    }

    private fun showViewModePicker() {
        val options = listOf(
            context.getString(R.string.tab_view_grid),
            context.getString(R.string.tab_view_vertical),
            context.getString(R.string.tab_view_horizontal),
            context.getString(R.string.tab_view_list)
        )
        val cur = currentMode()
        YueDialogs.showSingleChoice(
            ctx = context,
            title = context.getString(R.string.tab_view_mode_title),
            options = options,
            selectedIndex = cur,
            iconPath = YueIcons.LAYOUT,
            palette = palette
        ) { which ->
            YuePrefsClient.putInt(context, YuePrefsClient.KEY_TAB_VIEW_MODE, which)
            renderTabsByMode()
        }
    }

    private fun renderTabsByMode() {
        contentHost.removeAllViews()
        when (currentMode()) {
            MODE_VERTICAL_CARDS -> renderVerticalCards()
            MODE_HORIZONTAL -> renderHorizontalCarousel()
            MODE_COMPACT_LIST -> renderCompactList()
            else -> renderGrid()
        }
    }

    private fun renderGrid() {
        val gridCol = LinearLayout(context).apply {
            orientation = VERTICAL
            val pad = YueTheme.dp(context, 12f)
            setPadding(pad, pad, pad, pad)
        }
        val gap = YueTheme.dp(context, 10f)
        var i = 0
        while (i < currentTabs.size) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                setPadding(0, 0, 0, gap)
            }
            val leftCard = buildPreviewCard(currentTabs[i], i, i == currentActiveIndex, showHost = false)
            row.addView(leftCard, LayoutParams(0, YueTheme.dp(context, 215f), 1f).apply {
                marginEnd = gap / 2
            })
            if (i + 1 < currentTabs.size) {
                val rightCard = buildPreviewCard(currentTabs[i + 1], i + 1, i + 1 == currentActiveIndex, showHost = false)
                row.addView(rightCard, LayoutParams(0, YueTheme.dp(context, 215f), 1f).apply {
                    marginStart = gap / 2
                })
            } else {
                row.addView(View(context), LayoutParams(0, 1, 1f).apply { marginStart = gap / 2 })
            }
            gridCol.addView(row)
            i += 2
        }
        val scroll = ScrollView(context).apply { addView(gridCol) }
        contentHost.addView(scroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    private fun renderVerticalCards() {
        val listCol = LinearLayout(context).apply {
            orientation = VERTICAL
            val hPad = YueTheme.dp(context, 16f)
            setPadding(hPad, YueTheme.dp(context, 14f), hPad, YueTheme.dp(context, 24f))
        }
        val cardH = YueTheme.dp(context, 232f)
        val gap = YueTheme.dp(context, 14f)
        currentTabs.forEachIndexed { idx, tab ->
            val card = buildPreviewCard(tab, idx, idx == currentActiveIndex, showHost = true, cornerDp = 20f)
            listCol.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, cardH).apply {
                bottomMargin = gap
            })
        }
        val scroll = ScrollView(context).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(listCol)
            post {
                val y = (currentActiveIndex * (cardH + gap) - gap).coerceAtLeast(0)
                scrollTo(0, y)
            }
        }
        contentHost.addView(scroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    private fun renderHorizontalCarousel() {
        val metrics = context.resources.displayMetrics
        val cardW = (metrics.widthPixels * 0.76f).toInt().coerceAtLeast(YueTheme.dp(context, 240f))
        val cardH = (metrics.heightPixels * 0.64f).toInt().coerceAtLeast(YueTheme.dp(context, 340f))
        val gap = YueTheme.dp(context, 14f)
        val step = cardW + gap
        val sidePad = ((metrics.widthPixels - cardW) / 2).coerceAtLeast(YueTheme.dp(context, 22f))
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(sidePad, YueTheme.dp(context, 20f), sidePad, YueTheme.dp(context, 20f))
        }
        val cards = mutableListOf<View>()
        currentTabs.forEachIndexed { idx, tab ->
            val card = buildPreviewCard(tab, idx, idx == currentActiveIndex, showHost = true, cornerDp = 22f)
            attachSwipeUpToClose(card, idx, cardH)
            cards.add(card)
            row.addView(card, LayoutParams(cardW, cardH).apply {
                marginEnd = if (idx < currentTabs.lastIndex) gap else 0
            })
        }

        fun updateDeckTransforms(scrollX: Int) {
            for (i in cards.indices) {
                val v = cards[i]
                val dist = abs(i * step - scrollX).toFloat() / step.coerceAtLeast(1)
                val clamped = dist.coerceIn(0f, 1.4f)
                val scale = 1.0f - (clamped * 0.085f).coerceAtMost(0.11f)
                v.scaleX = scale
                v.scaleY = scale
                v.alpha = 1.0f - (clamped * 0.14f).coerceAtMost(0.20f)
            }
        }

        val hScroll = object : HorizontalScrollView(context) {
            private var pendingFling = false
            override fun fling(velocityX: Int) {
                val cur = ((scrollX + step / 2) / step).coerceIn(0, currentTabs.lastIndex.coerceAtLeast(0))
                val target = when {
                    velocityX > 420 -> (cur + 1).coerceAtMost(currentTabs.lastIndex.coerceAtLeast(0))
                    velocityX < -420 -> (cur - 1).coerceAtLeast(0)
                    else -> cur
                }
                pendingFling = true
                post { smoothScrollTo(target * step, 0) }
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) pendingFling = false
                val handled = super.onTouchEvent(ev)
                if ((ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) && !pendingFling) {
                    val nearest = ((scrollX + step / 2) / step).coerceIn(0, currentTabs.lastIndex.coerceAtLeast(0))
                    post { smoothScrollTo(nearest * step, 0) }
                }
                return handled
            }
        }.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(row)
            viewTreeObserver.addOnScrollChangedListener { updateDeckTransforms(scrollX) }
            post {
                val targetX = (currentActiveIndex * step).coerceAtLeast(0)
                scrollTo(targetX, 0)
                updateDeckTransforms(targetX)
            }
        }
        contentHost.addView(hScroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    private fun attachSwipeUpToClose(card: View, index: Int, cardH: Int) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        val closeThreshold = YueTheme.dpF(context, 92f)
        var downX = 0f
        var downY = 0f
        var dragging = false
        card.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    dragging = false
                    v.animate().cancel()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!dragging && dy < -touchSlop && abs(dy) > abs(dx) * 1.15f) {
                        dragging = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) {
                        val pullUp = dy.coerceAtMost(0f)
                        v.translationY = pullUp
                        v.alpha = (1f - abs(pullUp) / (cardH * 0.65f)).coerceIn(0.25f, 1f)
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        if (ev.actionMasked == MotionEvent.ACTION_UP && v.translationY < -closeThreshold) {
                            v.animate()
                                .translationY(-cardH * 0.78f)
                                .alpha(0f)
                                .setDuration(150L)
                                .withEndAction { callbacks.onCloseTab(index) }
                                .start()
                        } else {
                            v.animate().translationY(0f).alpha(1f).setDuration(180L).start()
                        }
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    private fun renderCompactList() {
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            val p = YueTheme.dp(context, 12f)
            setPadding(p, p, p, YueTheme.dp(context, 20f))
        }
        val cardBg = YueTheme.settingsCard(palette)
        currentTabs.forEachIndexed { idx, tab ->
            val isActive = idx == currentActiveIndex
            val strokeColor = if (isActive) palette.accent else palette.divider
            val strokeDp = if (isActive) 2f else 0.9f
            val rowCard = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.rounded(cardBg, 14f, context)
                foreground = YueTheme.rounded(Color.TRANSPARENT, 14f, context, strokeColor, strokeDp)
                clipToOutline = true
                setPadding(YueTheme.dp(context, 12f), YueTheme.dp(context, 10f), YueTheme.dp(context, 6f), YueTheme.dp(context, 10f))
                setOnClickListener {
                    hide()
                    callbacks.onSelectTab(idx)
                }
            }

            val badge = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = YueTheme.rounded(if (isActive) palette.accentSoft else palette.pillBg, 10f, context)
                clipToOutline = true
                val bmp = tab.thumbnail
                when {
                    bmp != null && !bmp.isRecycled -> setImageBitmap(bmp)
                    tab.isNtp -> {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.brandEmblem(context, palette.accent, 22f))
                    }
                    else -> {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.stroke(context, YueIcons.BOOKMARK, if (isActive) palette.accent else palette.textSecondary, 18f))
                    }
                }
            }
            rowCard.addView(badge, LayoutParams(YueTheme.dp(context, 38f), YueTheme.dp(context, 38f)))

            val textCol = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(YueTheme.dp(context, 12f), 0, YueTheme.dp(context, 6f), 0)
            }
            val titleText = tab.title.ifBlank { if (tab.isNtp) context.getString(R.string.new_tab) else tab.url }
            val subText = if (tab.isNtp) "yue://newtab" else YueNative.nativeExtractHost(tab.url).ifEmpty { tab.url }
            textCol.addView(YueTheme.text(context, titleText, 14f, if (isActive) palette.accent else palette.textPrimary, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            textCol.addView(YueTheme.text(context, subText, 11.5f, palette.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            rowCard.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val closeBtn = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(context, YueIcons.CLOSE, palette.textSecondary, 16f))
                background = YueTheme.ripple(context, 0, 18f, palette.isDark)
                layoutParams = LayoutParams(YueTheme.dp(context, 38f), YueTheme.dp(context, 38f))
                setOnClickListener { callbacks.onCloseTab(idx) }
            }
            rowCard.addView(closeBtn)

            col.addView(rowCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(context, 8f)
            })
        }
        val scroll = ScrollView(context).apply { addView(col) }
        contentHost.addView(scroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    private fun buildPreviewCard(
        tab: TabManager.BrowserTab,
        index: Int,
        isActive: Boolean,
        showHost: Boolean,
        cornerDp: Float = 18f
    ): LinearLayout {
        val strokeColor = if (isActive) palette.accent else palette.divider
        val strokeDp = if (isActive) 2.2f else 1f
        val cardBg = YueTheme.settingsCard(palette)
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = YueTheme.rounded(cardBg, cornerDp, context)
            // Draw stroke OVER children so opaque thumbnails never cover the left/right/bottom border!
            foreground = YueTheme.rounded(Color.TRANSPARENT, cornerDp, context, strokeColor, strokeDp)
            clipToOutline = true
            elevation = YueTheme.dpF(context, if (isActive) 4f else 1.5f)
        }
        val titleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(if (isActive) palette.accentSoft else cardBg)
            setPadding(YueTheme.dp(context, 11f), YueTheme.dp(context, 4f), YueTheme.dp(context, 4f), YueTheme.dp(context, 4f))
        }
        val titleText = tab.title.ifBlank { if (tab.isNtp) context.getString(R.string.new_tab) else tab.url }
        val titleCol = LinearLayout(context).apply { orientation = VERTICAL }
        titleCol.addView(YueTheme.text(context, titleText, 12.5f, if (isActive) palette.accent else palette.textPrimary, medium = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (showHost) {
            val sub = if (tab.isNtp) "yue://newtab" else YueNative.nativeExtractHost(tab.url).ifEmpty { tab.url }
            titleCol.addView(YueTheme.text(context, sub, 10.5f, palette.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        titleRow.addView(titleCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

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

    companion object {
        const val MODE_GRID = 0
        const val MODE_VERTICAL_CARDS = 1
        const val MODE_HORIZONTAL = 2
        const val MODE_COMPACT_LIST = 3
    }
}
