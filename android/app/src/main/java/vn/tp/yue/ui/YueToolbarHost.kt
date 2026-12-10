package vn.tp.yue.ui

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.core.TabManager
import kotlin.math.abs

/**
 * Multi-layout Toolbar Host supporting all 6 curated modern browser presets (zero framework bloat):
 * - VIA_CLASSIC: compact 52dp bottom toolbar (Back/Home · Omnibox pill · [Tab] · Menu)
 * - CHROME_MODERN: 56dp top toolbar (Home · Omnibox pill · [Tab] · ⋮ Menu)
 * - BRAVE_COMPACT: top Omnibox with prominent Shield icon + 5-action bottom nav bar
 * - FIREFOX_CLEAN: sleek 56dp bottom address bar with Home + wider pill + [Tab] + ⋮
 * - VIVALDI_TABS: top toolbar + ultra-lightweight 32dp horizontal Tab Strip (1-tap tab switch)
 * - TICH_PHONG_ZEN: floating 44dp rounded bottom pill maximizing viewport
 */
class YueToolbarHost(
    context: Context,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onBackClicked()
        fun onForwardClicked()
        fun onHomeClicked()
        fun onOmniboxClicked()
        fun onSecurityBadgeClicked()
        fun onPipChipClicked()
        fun onMediaChipClicked()
        fun onReloadOrStopClicked()
        fun onTabSwitcherClicked()
        fun onTabSwitcherLongClicked()
        fun onSelectTabIndex(index: Int)
        fun onNewTabClicked()
        fun onMenuClicked(anchor: View)
        fun onMenuLongClicked()
        fun onHomeLongClicked()
        fun onBackLongClicked()
        fun onCopyCurrentUrl()
        fun onSwipeTabDelta(delta: Int)
    }

    val topSlot = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val bottomSlot = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var scrollHidden = false

    private var preset: BrowserLayoutPreset = BrowserLayoutPreset.DEFAULT
    private var palette: YueTheme.Palette = YueTheme.resolve(context, false)

    private var backBtn: ImageView? = null
    private var fwdBtn: ImageView? = null
    private var homeBtn: ImageView? = null
    private var securityIcon: ImageView? = null
    private var addressTv: TextView? = null
    private var pipChipBtn: ImageView? = null
    private var mediaChipBox: LinearLayout? = null
    private var mediaBadgeTv: TextView? = null
    private var reloadBtn: ImageView? = null
    private var tabCountTv: TextView? = null
    private var menuBtn: ImageView? = null
    private var progressFill: View? = null
    private var progressTrack: FrameLayout? = null
    private var tabStripRow: LinearLayout? = null

    private var swipeStartX = 0f
    private var swipeStartY = 0f

    fun rebuild(ctx: Context, newPreset: BrowserLayoutPreset, newPalette: YueTheme.Palette) {
        preset = newPreset
        palette = newPalette
        topSlot.removeAllViews()
        bottomSlot.removeAllViews()
        backBtn = null
        fwdBtn = null
        homeBtn = null
        securityIcon = null
        addressTv = null
        pipChipBtn = null
        mediaChipBox = null
        mediaBadgeTv = null
        reloadBtn = null
        tabCountTv = null
        menuBtn = null
        tabStripRow = null

        val progress = buildProgressBar(ctx)

        when (preset) {
            BrowserLayoutPreset.VIA_CLASSIC -> {
                bottomSlot.setBackgroundColor(palette.toolbarBg)
                bottomSlot.addView(buildDivider(ctx))
                bottomSlot.addView(progress)
                bottomSlot.addView(buildSingleRowBar(ctx, bottomStyle = true, floating = false, firefoxStyle = false))
            }
            BrowserLayoutPreset.CHROME_MODERN -> {
                topSlot.setBackgroundColor(palette.toolbarBg)
                topSlot.addView(buildSingleRowBar(ctx, bottomStyle = false, floating = false, firefoxStyle = false))
                topSlot.addView(progress)
                topSlot.addView(buildDivider(ctx))
            }
            BrowserLayoutPreset.BRAVE_COMPACT -> {
                topSlot.setBackgroundColor(palette.toolbarBg)
                topSlot.addView(buildBraveTopBar(ctx))
                topSlot.addView(progress)
                bottomSlot.setBackgroundColor(palette.toolbarBg)
                bottomSlot.addView(buildDivider(ctx))
                bottomSlot.addView(buildBraveBottomNav(ctx))
            }
            BrowserLayoutPreset.FIREFOX_CLEAN -> {
                bottomSlot.setBackgroundColor(palette.toolbarBg)
                bottomSlot.addView(buildDivider(ctx))
                bottomSlot.addView(progress)
                bottomSlot.addView(buildSingleRowBar(ctx, bottomStyle = true, floating = false, firefoxStyle = true))
            }
            BrowserLayoutPreset.VIVALDI_TABS -> {
                topSlot.setBackgroundColor(palette.toolbarBg)
                topSlot.addView(buildVivaldiTabStrip(ctx))
                topSlot.addView(buildSingleRowBar(ctx, bottomStyle = false, floating = false, firefoxStyle = false))
                topSlot.addView(progress)
                topSlot.addView(buildDivider(ctx))
            }
            BrowserLayoutPreset.TICH_PHONG_ZEN -> {
                bottomSlot.setBackgroundColor(Color.TRANSPARENT)
                bottomSlot.addView(buildSingleRowBar(ctx, bottomStyle = true, floating = true, firefoxStyle = false))
                val zenProg = progress.apply {
                    (layoutParams as? LinearLayout.LayoutParams)?.apply {
                        leftMargin = YueTheme.dp(ctx, 28f)
                        rightMargin = YueTheme.dp(ctx, 28f)
                        bottomMargin = YueTheme.dp(ctx, 2f)
                    }
                    visibility = View.GONE
                }
                bottomSlot.addView(zenProg, 0)
            }
        }
    }

    private fun buildVivaldiTabStrip(ctx: Context): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(ctx, 6f), YueTheme.dp(ctx, 4f), YueTheme.dp(ctx, 6f), YueTheme.dp(ctx, 2f))
        }
        tabStripRow = row
        val hScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        val addBtn = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, YueIcons.PLUS, palette.textSecondary, 16f))
            background = YueTheme.ripple(ctx, 0, 14f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 32f), YueTheme.dp(ctx, 32f))
            setOnClickListener { callbacks.onNewTabClicked() }
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.surface)
            addView(hScroll, LinearLayout.LayoutParams(0, YueTheme.dp(ctx, 34f), 1f))
            addView(addBtn)
        }
    }

    fun updateTabStrip(ctx: Context, tabs: List<TabManager.BrowserTab>, activeIndex: Int) {
        val row = tabStripRow ?: return
        row.removeAllViews()
        tabs.forEachIndexed { idx, tab ->
            val isActive = idx == activeIndex
            val label = tab.title.ifBlank { if (tab.isNtp) ctx.getString(R.string.new_tab) else tab.url }.take(18)
            val chip = YueTheme.text(ctx, label, 11.5f, if (isActive) palette.accent else palette.textSecondary, medium = isActive).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                background = YueTheme.ripple(ctx, if (isActive) palette.accentSoft else palette.pillBg, 12f, palette.isDark)
                setPadding(YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 4f), YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 4f))
                setOnClickListener { callbacks.onSelectTabIndex(idx) }
            }
            row.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = YueTheme.dp(ctx, 6f)
            })
        }
    }

    private fun buildProgressBar(ctx: Context): FrameLayout {
        val fill = View(ctx).apply { setBackgroundColor(palette.accent) }
        val track = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(ctx, 2f))
            addView(fill, FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT))
            visibility = View.INVISIBLE
        }
        progressFill = fill
        progressTrack = track
        return track
    }

    private fun buildDivider(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(palette.divider)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
    }

    private fun buildSingleRowBar(ctx: Context, bottomStyle: Boolean, floating: Boolean, firefoxStyle: Boolean): LinearLayout {
        val heightDp = when {
            floating -> 50f
            firefoxStyle -> 56f
            bottomStyle -> 54f
            else -> 56f
        }
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val hPad = YueTheme.dp(ctx, if (floating) 8f else 6f)
            setPadding(hPad, 0, hPad, 0)
            if (floating) {
                val pillFill = YueTheme.withAlpha(palette.toolbarBg, if (palette.isDark) 235 else 242)
                background = YueTheme.rounded(pillFill, 26f, ctx, palette.divider, 0.85f)
                elevation = YueTheme.dpF(ctx, 10f)
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(ctx, heightDp)).apply {
                if (floating) {
                    val m = YueTheme.dp(ctx, 14f)
                    setMargins(m, YueTheme.dp(ctx, 2f), m, YueTheme.dp(ctx, 10f))
                }
            }
        }
        attachHorizontalTabSwipe(bar)

        if (bottomStyle && !firefoxStyle) {
            backBtn = makeIconBtn(ctx, YueIcons.BACK, ctx.getString(R.string.back), { callbacks.onBackLongClicked() }) { callbacks.onBackClicked() }
            bar.addView(backBtn)
        } else {
            homeBtn = makeIconBtn(ctx, YueIcons.HOME, ctx.getString(R.string.home), { callbacks.onHomeLongClicked() }) { callbacks.onHomeClicked() }
            bar.addView(homeBtn)
        }

        val pillH = if (floating) 36f else if (firefoxStyle) 40f else 40f
        bar.addView(buildOmniboxPill(ctx, compact = floating), LinearLayout.LayoutParams(0, YueTheme.dp(ctx, pillH), 1f).apply {
            marginStart = YueTheme.dp(ctx, 4f)
            marginEnd = YueTheme.dp(ctx, 4f)
        })

        bar.addView(buildTabCounterBtn(ctx))
        val menuIcon = if (bottomStyle && !firefoxStyle) YueIcons.MENU else YueIcons.MORE_VERT
        menuBtn = makeIconBtn(ctx, menuIcon, ctx.getString(R.string.settings), { callbacks.onMenuLongClicked() }) { v -> callbacks.onMenuClicked(v) }
        bar.addView(menuBtn)
        return bar
    }

    private fun buildBraveTopBar(ctx: Context): LinearLayout {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(ctx, 8f), YueTheme.dp(ctx, 6f), YueTheme.dp(ctx, 8f), YueTheme.dp(ctx, 6f))
        }
        attachHorizontalTabSwipe(bar)
        bar.addView(buildOmniboxPill(ctx, compact = false), LinearLayout.LayoutParams(0, YueTheme.dp(ctx, 38f), 1f))
        return bar
    }

    private fun buildBraveBottomNav(ctx: Context): LinearLayout {
        val nav = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(ctx, 48f))
        }
        attachHorizontalTabSwipe(nav)
        fun slot(v: View) = nav.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        backBtn = makeIconBtn(ctx, YueIcons.BACK, ctx.getString(R.string.back), { callbacks.onBackLongClicked() }) { callbacks.onBackClicked() }
        fwdBtn = makeIconBtn(ctx, YueIcons.FORWARD, ctx.getString(R.string.forward)) { callbacks.onForwardClicked() }
        homeBtn = makeIconBtn(ctx, YueIcons.HOME, ctx.getString(R.string.home), { callbacks.onHomeLongClicked() }) { callbacks.onHomeClicked() }
        menuBtn = makeIconBtn(ctx, YueIcons.MENU, ctx.getString(R.string.settings), { callbacks.onMenuLongClicked() }) { v -> callbacks.onMenuClicked(v) }
        slot(backBtn!!)
        slot(fwdBtn!!)
        slot(homeBtn!!)
        slot(buildTabCounterBtn(ctx))
        slot(menuBtn!!)
        return nav
    }

    private fun buildOmniboxPill(ctx: Context, compact: Boolean): LinearLayout {
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(palette.pillBg, if (compact) 17f else 20f, ctx)
            setPadding(YueTheme.dp(ctx, 6f), 0, YueTheme.dp(ctx, 4f), 0)
        }
        securityIcon = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, YueIcons.SEARCH, palette.textSecondary, 16f))
            background = YueTheme.ripple(ctx, 0, 16f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 32f), YueTheme.dp(ctx, 32f))
            setOnClickListener { callbacks.onSecurityBadgeClicked() }
        }
        addressTv = YueTheme.text(ctx, ctx.getString(R.string.omnibox_hint), 14f, palette.textSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(ctx, 4f), 0, YueTheme.dp(ctx, 4f), 0)
            setOnClickListener { callbacks.onOmniboxClicked() }
            setOnLongClickListener {
                callbacks.onCopyCurrentUrl()
                true
            }
        }
        pipChipBtn = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, YueIcons.PIP, palette.accent, 16f))
            background = YueTheme.ripple(ctx, palette.accentSoft, 12f, palette.isDark)
            contentDescription = ctx.getString(R.string.pip_enter)
            visibility = View.GONE
            setOnClickListener { callbacks.onPipChipClicked() }
        }
        val mediaIc = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.fill(ctx, YueIcons.PLAY, palette.accent, 11f))
        }
        val mediaCountTv = YueTheme.text(ctx, "", 11f, palette.accent, medium = true).apply {
            setPadding(YueTheme.dp(ctx, 3f), 0, 0, 0)
        }
        mediaBadgeTv = mediaCountTv
        mediaChipBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(ctx, palette.accentSoft, 12f, palette.isDark)
            setPadding(YueTheme.dp(ctx, 7f), YueTheme.dp(ctx, 3f), YueTheme.dp(ctx, 7f), YueTheme.dp(ctx, 3f))
            visibility = View.GONE
            addView(mediaIc, LinearLayout.LayoutParams(YueTheme.dp(ctx, 12f), YueTheme.dp(ctx, 12f)))
            addView(mediaCountTv)
            setOnClickListener { callbacks.onMediaChipClicked() }
        }
        reloadBtn = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, YueIcons.RELOAD, palette.textSecondary, 16f))
            background = YueTheme.ripple(ctx, 0, 16f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 32f), YueTheme.dp(ctx, 32f))
            setOnClickListener { callbacks.onReloadOrStopClicked() }
        }

        pill.addView(securityIcon)
        pill.addView(addressTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        pill.addView(pipChipBtn, LinearLayout.LayoutParams(YueTheme.dp(ctx, 28f), YueTheme.dp(ctx, 26f)).apply {
            marginEnd = YueTheme.dp(ctx, 4f)
        })
        pill.addView(mediaChipBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = YueTheme.dp(ctx, 4f)
        })
        pill.addView(reloadBtn)
        return pill
    }

    private fun buildTabCounterBtn(ctx: Context): FrameLayout {
        val box = TextView(ctx).apply {
            text = "1"
            textSize = 11f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            background = YueTheme.rounded(Color.TRANSPARENT, 5.5f, ctx, palette.textPrimary, 1.55f)
        }
        tabCountTv = box
        return FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 44f), YueTheme.dp(ctx, 48f))
            background = YueTheme.ripple(ctx, 0, 22f, palette.isDark)
            addView(box, FrameLayout.LayoutParams(YueTheme.dp(ctx, 20f), YueTheme.dp(ctx, 20f), Gravity.CENTER))
            setOnClickListener { callbacks.onTabSwitcherClicked() }
            setOnLongClickListener {
                callbacks.onTabSwitcherLongClicked()
                true
            }
        }
    }

    private fun makeIconBtn(
        ctx: Context,
        iconPath: String,
        desc: String,
        onLongClick: (() -> Unit)? = null,
        onClick: (View) -> Unit
    ): ImageView {
        return ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, iconPath, palette.textPrimary, 20f))
            background = YueTheme.ripple(ctx, 0, 20f, palette.isDark)
            contentDescription = desc
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 44f), YueTheme.dp(ctx, 46f))
            setOnClickListener { onClick(this) }
            if (onLongClick != null) {
                setOnLongClickListener {
                    onLongClick()
                    true
                }
            }
        }
    }

    fun setScrollHidden(hidden: Boolean) {
        if (scrollHidden == hidden) return
        scrollHidden = hidden
        val topTarget = if (hidden && topSlot.childCount > 0) -topSlot.height.toFloat().coerceAtLeast(YueTheme.dpF(topSlot.context, 60f)) else 0f
        val botTarget = if (hidden && bottomSlot.childCount > 0) bottomSlot.height.toFloat().coerceAtLeast(YueTheme.dpF(bottomSlot.context, 64f)) else 0f
        topSlot.animate().translationY(topTarget).setDuration(180L).start()
        bottomSlot.animate().translationY(botTarget).setDuration(180L).start()
    }

    fun resetScrollVisibility() {
        scrollHidden = false
        topSlot.animate().cancel()
        bottomSlot.animate().cancel()
        topSlot.translationY = 0f
        bottomSlot.translationY = 0f
    }

    private fun attachHorizontalTabSwipe(view: View) {
        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swipeStartX = ev.x
                    swipeStartY = ev.y
                }
                MotionEvent.ACTION_UP -> {
                    val dx = ev.x - swipeStartX
                    val dy = ev.y - swipeStartY
                    val minSwipe = YueTheme.dp(view.context, 56f)
                    if (abs(dx) > minSwipe && abs(dx) > abs(dy) * 1.8f) {
                        callbacks.onSwipeTabDelta(if (dx < 0) 1 else -1)
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    fun updateState(
        ctx: Context,
        displayHost: String,
        isNtp: Boolean,
        isHttps: Boolean,
        sslBypassed: Boolean,
        isLoading: Boolean,
        progress: Int,
        tabCount: Int,
        canGoBack: Boolean,
        canGoForward: Boolean,
        mediaCount: Int,
        videoPlaying: Boolean = false
    ) {
        addressTv?.apply {
            text = if (isNtp || displayHost.isEmpty()) ctx.getString(R.string.omnibox_hint) else displayHost
            setTextColor(if (isNtp) palette.textSecondary else palette.textPrimary)
        }
        val secPath = when {
            isNtp -> YueIcons.SEARCH
            sslBypassed -> YueIcons.WARN
            isHttps -> if (preset == BrowserLayoutPreset.BRAVE_COMPACT) YueIcons.SHIELD else YueIcons.LOCK
            else -> YueIcons.WARN
        }
        val secColor = when {
            sslBypassed -> palette.danger
            !isNtp && !isHttps -> palette.danger
            !isNtp && preset == BrowserLayoutPreset.BRAVE_COMPACT -> palette.accent
            else -> palette.textSecondary
        }
        securityIcon?.setImageDrawable(YueIcons.stroke(ctx, secPath, secColor, 17f))
        reloadBtn?.apply {
            visibility = if (isNtp) View.GONE else View.VISIBLE
            setImageDrawable(YueIcons.stroke(ctx, if (isLoading) YueIcons.CLOSE else YueIcons.RELOAD, palette.textSecondary, 17f))
        }
        pipChipBtn?.visibility = if (videoPlaying && !isNtp) View.VISIBLE else View.GONE
        mediaChipBox?.visibility = View.GONE
        tabCountTv?.text = if (tabCount > 99) "99+" else tabCount.toString()
        backBtn?.apply {
            val showHomeWhenCantBack = preset == BrowserLayoutPreset.VIA_CLASSIC || preset == BrowserLayoutPreset.TICH_PHONG_ZEN
            val path = if (showHomeWhenCantBack && !canGoBack) YueIcons.HOME else YueIcons.BACK
            setImageDrawable(YueIcons.stroke(ctx, path, palette.textPrimary, 20f))
            alpha = if (canGoBack || showHomeWhenCantBack) 1f else 0.35f
        }
        fwdBtn?.alpha = if (canGoForward) 1f else 0.35f

        val track = progressTrack ?: return
        val fill = progressFill ?: return
        if (isLoading && progress in 1..99) {
            track.visibility = View.VISIBLE
            track.post {
                val w = (track.width * (progress / 100f)).toInt().coerceAtLeast(1)
                fill.layoutParams = FrameLayout.LayoutParams(w, FrameLayout.LayoutParams.MATCH_PARENT)
            }
        } else {
            track.visibility = if (preset == BrowserLayoutPreset.TICH_PHONG_ZEN) View.GONE else View.INVISIBLE
        }
    }
}
