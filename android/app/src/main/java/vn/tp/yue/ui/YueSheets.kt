package vn.tp.yue.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import vn.tp.yue.R
import vn.tp.yue.core.ExternalAppLauncher
import vn.tp.yue.core.UserAgentManager
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.shields.ShieldsManager

/**
 * Enterprise MagicOS 11 × Via × Brave Floating Bottom Sheets:
 * - Standardized 4x4 Bottom Menu with crisp corner numeric badge pills & direct Settings deep-links
 * - Modern MagicOS 11 User-Agent Selector Sheet (replaces legacy AlertDialog)
 * - SVG-illustrated Bookmarks, History & Site Info sheets with consistent floating 24dp card geometry
 */
object YueSheets {

    const val MENU_STYLE_VIA_PAGER = 0
    const val MENU_STYLE_COLLAPSIBLE = 1
    const val MENU_STYLE_FULL = 2

    data class MenuActions(
        val canGoBack: Boolean,
        val canGoForward: Boolean,
        val isBookmarked: Boolean,
        val desktopMode: Boolean,
        val bgPlayEnabled: Boolean,
        val translateActive: Boolean = false,
        val mediaCount: Int,
        val blockedCount: Int,
        val onBack: () -> Unit,
        val onForward: () -> Unit,
        val onReload: () -> Unit,
        val onNewTab: () -> Unit,
        val onIncognito: () -> Unit,
        val onBookmarkToggle: () -> Unit,
        val onBookmarks: () -> Unit,
        val onHistory: () -> Unit,
        val onDownloads: () -> Unit,
        val onMediaSniffer: () -> Unit,
        val onQrScanner: () -> Unit,
        val onViewSource: () -> Unit,
        val onUserAgent: () -> Unit,
        val onDesktopToggle: () -> Unit,
        val onTranslate: () -> Unit,
        val onFindInPage: () -> Unit,
        val onShields: () -> Unit,
        val onElementBlocker: () -> Unit,
        val onSecureDns: () -> Unit,
        val onBgPlayToggle: () -> Unit,
        val onBgPlaySettings: () -> Unit,
        val onStorageSettings: () -> Unit,
        val onLayoutPreset: () -> Unit,
        val onSettings: () -> Unit,
        val onCopyLink: () -> Unit,
        val onShare: () -> Unit,
        val onReaderMode: () -> Unit,
        val onExportSheet: () -> Unit,
        val onTextZoom: () -> Unit,
        val onExtensions: () -> Unit,
        val onWebConsole: () -> Unit
    )

    private fun createBottomDialog(act: Activity, palette: YueTheme.Palette, content: View): Dialog? {
        if (act.isFinishing || act.isDestroyed) return null
        val dialog = Dialog(act)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val outer = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val m = YueTheme.dp(act, 10f)
            setPadding(m, 0, m, m)
        }
        val cardBg = YueTheme.settingsCard(palette)
        val wrap = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(
                cardBg,
                24f,
                act,
                if (palette.isDark) palette.divider else 0,
                if (palette.isDark) 0.8f else 0f
            )
            elevation = YueTheme.dpF(act, 10f)
            setPadding(0, YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 12f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val handle = View(act).apply {
            background = YueTheme.rounded(palette.divider, 3f, act)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(act, 36f), YueTheme.dp(act, 4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = YueTheme.dp(act, 10f)
            }
        }
        wrap.addView(handle)
        wrap.addView(content, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        outer.addView(wrap)
        WindowInsetsControllerCompat.applySystemInsets(outer, applyTop = false, applyBottom = true)
        dialog.setContentView(outer)
        dialog.window?.apply {
            decorView.setPadding(0, 0, 0, 0)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
        return dialog
    }

    fun showBottomMenu(act: Activity, palette: YueTheme.Palette, actions: MenuActions) {
        if (act.isFinishing || act.isDestroyed) return
        val grid = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = YueTheme.dp(act, 12f)
            setPadding(p, 0, p, YueTheme.dp(act, 2f))
        }
        var dialog: Dialog? = null

        // MagicOS 11 / Via / Brave Quick-Action Top Pill Strip (Back · Forward · Reload · Bookmark · New Tab)
        val quickStrip = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(palette.pillBg, 18f, act)
            setPadding(YueTheme.dp(act, 4f), YueTheme.dp(act, 3f), YueTheme.dp(act, 4f), YueTheme.dp(act, 3f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(act, 10f)
            }
        }
        fun addQuickIcon(path: String, enabled: Boolean, active: Boolean, desc: String, onLong: (() -> Unit)? = null, click: () -> Unit) {
            val tint = when {
                active -> palette.accent
                enabled -> palette.textPrimary
                else -> palette.textSecondary
            }
            val btn = ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, path, tint, 19.5f))
                background = YueTheme.ripple(act, if (active) palette.accentSoft else Color.TRANSPARENT, 14f, palette.isDark)
                alpha = if (enabled || active) 1f else 0.35f
                contentDescription = desc
                setOnClickListener {
                    dialog?.dismiss()
                    click()
                }
                if (onLong != null) {
                    setOnLongClickListener {
                        dialog?.dismiss()
                        onLong()
                        true
                    }
                }
            }
            quickStrip.addView(btn, LinearLayout.LayoutParams(0, YueTheme.dp(act, 42f), 1f))
        }
        addQuickIcon(YueIcons.BACK, actions.canGoBack, false, act.getString(R.string.back), click = actions.onBack)
        addQuickIcon(YueIcons.FORWARD, actions.canGoForward, false, act.getString(R.string.forward), click = actions.onForward)
        addQuickIcon(YueIcons.RELOAD, true, false, act.getString(R.string.reload), click = actions.onReload)
        addQuickIcon(YueIcons.COPY, true, false, act.getString(R.string.copy_link), onLong = actions.onShare, click = actions.onCopyLink)
        addQuickIcon(YueIcons.BOOKMARK, true, actions.isBookmarked, act.getString(R.string.bookmarks), click = actions.onBookmarkToggle)
        addQuickIcon(YueIcons.PLUS, true, true, act.getString(R.string.new_tab), click = actions.onNewTab)
        grid.addView(quickStrip)

        data class Tile(
            val icon: String,
            val label: String,
            val active: Boolean = false,
            val badgeCount: Int = 0,
            val onLongClick: (() -> Unit)? = null,
            val click: () -> Unit
        )

        // Ordered intentionally: first 8 = Core Daily Tools (Page 1 / Collapsed), last 8 = Pro Power Tools (Page 2 / Expanded)
        val coreTiles = listOf(
            Tile(YueIcons.BOOKMARK, act.getString(R.string.bookmarks), actions.isBookmarked, click = actions.onBookmarks),
            Tile(YueIcons.HISTORY, act.getString(R.string.history), click = actions.onHistory),
            Tile(YueIcons.DOWNLOAD, act.getString(R.string.downloads), onLongClick = actions.onStorageSettings, click = actions.onDownloads),
            Tile(YueIcons.VIDEO, act.getString(R.string.menu_media_short), actions.mediaCount > 0, badgeCount = actions.mediaCount, click = actions.onMediaSniffer),
            Tile(YueIcons.QR, act.getString(R.string.qr_scanner), click = actions.onQrScanner),
            Tile(YueIcons.INCOGNITO, act.getString(R.string.incognito_tab), click = actions.onIncognito),
            Tile(YueIcons.SHIELD, act.getString(R.string.menu_shields_short), true, badgeCount = actions.blockedCount, click = actions.onShields),
            Tile(YueIcons.SETTINGS, act.getString(R.string.settings), onLongClick = actions.onLayoutPreset, click = actions.onSettings)
        )
        val proTiles = listOf(
            Tile(YueIcons.BOOK_OPEN, act.getString(R.string.menu_reader_short), click = actions.onReaderMode),
            Tile(YueIcons.EXPORT, act.getString(R.string.menu_export_short), onLongClick = actions.onShare, click = actions.onExportSheet),
            Tile(YueIcons.TEXT_SIZE, act.getString(R.string.menu_zoom_short), click = actions.onTextZoom),
            Tile(YueIcons.CODE_SCRIPT, act.getString(R.string.menu_extensions_short), click = actions.onExtensions),
            Tile(YueIcons.DNS, act.getString(R.string.menu_dns_short), click = actions.onSecureDns),
            Tile(YueIcons.HEADPHONES, act.getString(R.string.menu_bg_play_short), actions.bgPlayEnabled, onLongClick = actions.onBgPlaySettings, click = actions.onBgPlayToggle),
            Tile(YueIcons.DESKTOP, act.getString(R.string.menu_desktop_short), actions.desktopMode, click = actions.onDesktopToggle),
            Tile(YueIcons.TRANSLATE, act.getString(R.string.translate_page), actions.translateActive, click = actions.onTranslate),
            Tile(YueIcons.FIND, act.getString(R.string.menu_find_short), click = actions.onFindInPage),
            Tile(YueIcons.CODE, act.getString(R.string.menu_source_short), onLongClick = actions.onWebConsole, click = actions.onViewSource),
            Tile(YueIcons.EXTERNAL, act.getString(R.string.menu_ua_short), click = actions.onUserAgent),
            Tile(YueIcons.WARN, act.getString(R.string.menu_blocker_short), click = actions.onElementBlocker)
        )

        fun buildTileGrid(list: List<Tile>): LinearLayout {
            val container = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            var i = 0
            while (i < list.size) {
                val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0 until 4) {
                    if (i + c < list.size) {
                        val t = list[i + c]
                        val cell = LinearLayout(act).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            background = YueTheme.ripple(act, Color.TRANSPARENT, 14f, palette.isDark)
                            setPadding(YueTheme.dp(act, 2f), YueTheme.dp(act, 7f), YueTheme.dp(act, 2f), YueTheme.dp(act, 7f))

                            val icTint = if (t.active) palette.accent else palette.textPrimary
                            val icBg = if (t.active) palette.accentSoft else palette.pillBg

                            val iconSlot = FrameLayout(act).apply {
                                layoutParams = LinearLayout.LayoutParams(YueTheme.dp(act, 54f), YueTheme.dp(act, 50f))
                            }
                            val tileBox = ImageView(act).apply {
                                scaleType = ImageView.ScaleType.CENTER
                                setImageDrawable(YueIcons.stroke(act, t.icon, icTint, 20f))
                                background = YueTheme.rounded(icBg, 15f, act)
                            }
                            iconSlot.addView(tileBox, FrameLayout.LayoutParams(
                                YueTheme.dp(act, 46f),
                                YueTheme.dp(act, 46f),
                                Gravity.CENTER
                            ))

                            if (t.badgeCount > 0) {
                                val badgeText = if (t.badgeCount > 99) "99+" else t.badgeCount.toString()
                                val badgeTv = YueTheme.text(act, badgeText, 9.5f, Color.WHITE, medium = true).apply {
                                    gravity = Gravity.CENTER
                                    background = YueTheme.rounded(palette.accent, 8f, act, YueTheme.settingsCard(palette), 1.5f)
                                    setPadding(YueTheme.dp(act, 5f), YueTheme.dp(act, 1f), YueTheme.dp(act, 5f), YueTheme.dp(act, 1f))
                                    minWidth = YueTheme.dp(act, 18f)
                                }
                                iconSlot.addView(badgeTv, FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.WRAP_CONTENT,
                                    FrameLayout.LayoutParams.WRAP_CONTENT,
                                    Gravity.TOP or Gravity.END
                                ))
                            }

                            addView(iconSlot)
                            addView(YueTheme.text(act, t.label, 11.5f, if (t.active) palette.accent else palette.textPrimary, medium = t.active).apply {
                                gravity = Gravity.CENTER
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setPadding(YueTheme.dp(act, 2f), YueTheme.dp(act, 4f), YueTheme.dp(act, 2f), 0)
                            })
                            setOnClickListener {
                                dialog?.dismiss()
                                t.click()
                            }
                            if (t.onLongClick != null) {
                                setOnLongClickListener {
                                    dialog?.dismiss()
                                    t.onLongClick.invoke()
                                    true
                                }
                            }
                        }
                        row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    } else {
                        row.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
                    }
                }
                container.addView(row)
                i += 4
            }
            return container
        }

        val menuStyle = YuePrefsClient.getInt(act, YuePrefsClient.KEY_MENU_STYLE, MENU_STYLE_COLLAPSIBLE)
        when (menuStyle) {
            MENU_STYLE_FULL -> {
                grid.addView(buildTileGrid(coreTiles + proTiles))
            }
            MENU_STYLE_COLLAPSIBLE -> {
                grid.addView(buildTileGrid(coreTiles))
                val extraBox = buildTileGrid(proTiles).apply { visibility = View.GONE }
                grid.addView(extraBox)

                var expanded = false
                val toggleLabel = YueTheme.text(act, act.getString(R.string.menu_expand_more), 12f, palette.textSecondary, medium = true)
                val toggleChevron = ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(act, YueIcons.CHEVRON_DOWN, palette.textSecondary, 15f))
                }
                val togglePill = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
                    setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 6f), YueTheme.dp(act, 12f), YueTheme.dp(act, 6f))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        topMargin = YueTheme.dp(act, 6f)
                        bottomMargin = YueTheme.dp(act, 2f)
                    }
                    addView(toggleLabel)
                    addView(toggleChevron, LinearLayout.LayoutParams(YueTheme.dp(act, 18f), YueTheme.dp(act, 18f)).apply {
                        marginStart = YueTheme.dp(act, 4f)
                    })
                    setOnClickListener {
                        expanded = !expanded
                        extraBox.visibility = if (expanded) View.VISIBLE else View.GONE
                        toggleLabel.text = act.getString(if (expanded) R.string.menu_collapse else R.string.menu_expand_more)
                        toggleChevron.setImageDrawable(
                            YueIcons.stroke(act, if (expanded) YueIcons.CHEVRON_UP else YueIcons.CHEVRON_DOWN, palette.textSecondary, 15f)
                        )
                    }
                }
                grid.addView(togglePill)
            }
            else -> {
                // Default: Via-style sleek 2-page Horizontal Snap Pager (compact 2 rows, zero clutter!)
                val pageWidth = (act.resources.displayMetrics.widthPixels - YueTheme.dp(act, 44f))
                    .coerceAtLeast(YueTheme.dp(act, 260f))
                val pagesRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                pagesRow.addView(buildTileGrid(coreTiles), LinearLayout.LayoutParams(pageWidth, LinearLayout.LayoutParams.WRAP_CONTENT))
                pagesRow.addView(buildTileGrid(proTiles), LinearLayout.LayoutParams(pageWidth, LinearLayout.LayoutParams.WRAP_CONTENT))

                val dot1 = View(act)
                val dot2 = View(act)
                val tabCoreTv = YueTheme.text(act, act.getString(R.string.menu_page_core), 11.5f, palette.accent, medium = true)
                val tabProTv = YueTheme.text(act, act.getString(R.string.menu_page_tools), 11.5f, palette.textSecondary, medium = false)
                var currentPage = 0

                fun updateIndicator(page: Int) {
                    currentPage = page
                    val wActive = YueTheme.dp(act, 18f)
                    val wIdle = YueTheme.dp(act, 6f)
                    val hDot = YueTheme.dp(act, 5f)
                    dot1.background = YueTheme.rounded(if (page == 0) palette.accent else palette.divider, 3f, act)
                    dot1.layoutParams = LinearLayout.LayoutParams(if (page == 0) wActive else wIdle, hDot).apply {
                        marginEnd = YueTheme.dp(act, 5f)
                    }
                    dot2.background = YueTheme.rounded(if (page == 1) palette.accent else palette.divider, 3f, act)
                    dot2.layoutParams = LinearLayout.LayoutParams(if (page == 1) wActive else wIdle, hDot)
                    tabCoreTv.setTextColor(if (page == 0) palette.accent else palette.textSecondary)
                    tabProTv.setTextColor(if (page == 1) palette.accent else palette.textSecondary)
                }

                var touchStartX = 0f
                val pager = object : HorizontalScrollView(act) {
                    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                            touchStartX = ev.x
                        }
                        return super.onInterceptTouchEvent(ev)
                    }

                    override fun onTouchEvent(ev: MotionEvent): Boolean {
                        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                            touchStartX = ev.x
                        }
                        val handled = super.onTouchEvent(ev)
                        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                            val dx = ev.x - touchStartX
                            val threshold = pageWidth * 0.14f
                            val target = when {
                                dx < -threshold -> 1
                                dx > threshold -> 0
                                scrollX > pageWidth / 2 -> 1
                                else -> 0
                            }
                            post {
                                smoothScrollTo(target * pageWidth, 0)
                                updateIndicator(target)
                            }
                        }
                        return handled
                    }
                }.apply {
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    addView(pagesRow)
                }
                grid.addView(pager, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

                // Interactive MagicOS 11 Page Indicator Bar (tap label or dots to flip pages smoothly)
                val indicatorRow = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(0, YueTheme.dp(act, 6f), 0, YueTheme.dp(act, 2f))
                }
                tabCoreTv.apply {
                    setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 4f), YueTheme.dp(act, 10f), YueTheme.dp(act, 4f))
                    setOnClickListener {
                        pager.smoothScrollTo(0, 0)
                        updateIndicator(0)
                    }
                }
                tabProTv.apply {
                    setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 4f), YueTheme.dp(act, 10f), YueTheme.dp(act, 4f))
                    setOnClickListener {
                        pager.smoothScrollTo(pageWidth, 0)
                        updateIndicator(1)
                    }
                }
                val dotsWrap = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(YueTheme.dp(act, 6f), 0, YueTheme.dp(act, 6f), 0)
                    addView(dot1)
                    addView(dot2)
                    setOnClickListener {
                        val next = if (currentPage == 0) 1 else 0
                        pager.smoothScrollTo(next * pageWidth, 0)
                        updateIndicator(next)
                    }
                }
                indicatorRow.addView(tabCoreTv)
                indicatorRow.addView(dotsWrap)
                indicatorRow.addView(tabProTv)
                updateIndicator(0)
                grid.addView(indicatorRow)
            }
        }

        dialog = createBottomDialog(act, palette, grid)
    }

    fun showSiteInfoSheet(
        act: Activity,
        palette: YueTheme.Palette,
        url: String,
        sslBypassed: Boolean,
        incognito: Boolean,
        onCopyUrl: () -> Unit = {},
        onShareUrl: () -> Unit = {},
        onShowQr: () -> Unit = {},
        onOpenSiteControls: () -> Unit = {},
        onSiteSettingsChanged: () -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        val host = YueNative.nativeExtractHost(url)
        val isInternal = url.startsWith("yue://") || url.startsWith("about:") || host.isEmpty()
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = YueTheme.dp(act, 18f)
            setPadding(p, YueTheme.dp(act, 4f), p, YueTheme.dp(act, 10f))
        }
        val statusText = when {
            isInternal -> act.getString(R.string.site_internal)
            sslBypassed || !url.startsWith("https://") -> act.getString(R.string.site_insecure)
            else -> act.getString(R.string.site_secure)
        }
        val statusRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val statusIcon = if (sslBypassed || (!isInternal && !url.startsWith("https://"))) YueIcons.WARN else YueIcons.LOCK
        val statusTint = if (sslBypassed || (!isInternal && !url.startsWith("https://"))) palette.danger else palette.accent
        statusRow.addView(ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(act, statusIcon, statusTint, 18f))
            background = YueTheme.rounded(
                if (statusTint == palette.danger) YueTheme.withAlpha(palette.danger, 28) else palette.accentSoft,
                10f, act
            )
        }, LinearLayout.LayoutParams(YueTheme.dp(act, 34f), YueTheme.dp(act, 34f)))
        val titleCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 12f), 0, 0, 0)
            addView(YueTheme.text(act, statusText, 15.5f, if (sslBypassed) palette.danger else palette.textPrimary, medium = true))
            addView(YueTheme.text(act, url, 11.5f, palette.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            })
        }
        statusRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(statusRow)

        var dialog: Dialog? = null
        if (!isInternal) {
            val quickLinkBar = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, YueTheme.dp(act, 12f), 0, YueTheme.dp(act, 4f))
            }
            fun linkPill(icon: String, labelRes: Int, onClick: () -> Unit): LinearLayout {
                return LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
                    setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 9f), YueTheme.dp(act, 10f), YueTheme.dp(act, 9f))
                    addView(YueIcons.iconView(act, icon, palette.accent, 16f, 20f))
                    addView(YueTheme.text(act, act.getString(labelRes), 12.5f, palette.textPrimary, medium = true).apply {
                        maxLines = 1
                        setPadding(YueTheme.dp(act, 5f), 0, 0, 0)
                    })
                    setOnClickListener {
                        dialog?.dismiss()
                        onClick()
                    }
                }
            }
            quickLinkBar.addView(linkPill(YueIcons.COPY, R.string.copy_short, onCopyUrl),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
            quickLinkBar.addView(linkPill(YueIcons.SHARE, R.string.share_short, onShareUrl),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
            quickLinkBar.addView(linkPill(YueIcons.QR, R.string.qr_short, onShowQr),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            col.addView(quickLinkBar)

            col.addView(View(act).apply {
                setBackgroundColor(palette.divider)
                alpha = 0.55f
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = YueTheme.dp(act, 8f)
                    bottomMargin = YueTheme.dp(act, 6f)
                }
            })
            val siteSetting = YuePrefsClient.getSiteSetting(act, host)
            val shieldRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, YueTheme.dp(act, 8f), 0, YueTheme.dp(act, 8f))
            }
            shieldRow.addView(YueTheme.text(act, act.getString(R.string.shields_on_site, host), 14f, palette.textPrimary, medium = true),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val sw = Switch(act).apply {
                isChecked = !siteSetting.shieldsDisabled
                setOnCheckedChangeListener { _, checked ->
                    YuePrefsClient.setSiteShieldsDisabled(act, host, !checked)
                    ShieldsManager.invalidateCaches(act)
                    onSiteSettingsChanged()
                }
            }
            shieldRow.addView(sw)
            col.addView(shieldRow)

            // Granular Site Controls + Cookie Viewer/Editor
            col.addView(makeActionRow(act, palette, YueIcons.SLIDERS, act.getString(R.string.site_controls_title)) {
                dialog?.dismiss()
                onOpenSiteControls()
            })

            // Open current URL directly in matching installed native app (YouTube, Shopee, TikTok, etc.)
            col.addView(makeActionRow(act, palette, YueIcons.EXTERNAL, act.getString(R.string.open_in_external_app)) {
                dialog?.dismiss()
                if (!ExternalAppLauncher.openUrlInNativeApp(act, url)) {
                    Toast.makeText(act, act.getString(R.string.ext_app_not_found), Toast.LENGTH_SHORT).show()
                }
            })

            // Per-site User-Agent override button
            col.addView(makeActionRow(act, palette, YueIcons.DESKTOP, act.getString(R.string.ua_site_override, host)) {
                dialog?.dismiss()
                showUserAgentDialog(act, host, palette = palette, onChanged = onSiteSettingsChanged)
            })

            // Clear site cookies (including Secure/Subpath properly)
            col.addView(makeActionRow(act, palette, YueIcons.TRASH, act.getString(R.string.clear_site_data)) {
                clearSiteData(url, host)
                Toast.makeText(act, act.getString(R.string.site_data_cleared, host), Toast.LENGTH_SHORT).show()
                dialog?.dismiss()
                onSiteSettingsChanged()
            })
        }
        dialog = createBottomDialog(act, palette, col)
    }

    /**
     * Enterprise MagicOS 11 Floating User-Agent Selector Sheet (replaces legacy AlertDialog),
     * with crisp SVG checkmarks, inline custom UA editor, and direct Settings link.
     */
    fun showUserAgentDialog(
        act: Activity,
        hostForOverride: String?,
        palette: YueTheme.Palette = YueTheme.resolve(act, false),
        onOpenSettings: (() -> Unit)? = null,
        onChanged: () -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 2f), YueTheme.dp(act, 16f), YueTheme.dp(act, 6f))
        }
        var dialog: Dialog? = null

        val currentKey = if (hostForOverride.isNullOrEmpty()) {
            YuePrefsClient.getString(act, YuePrefsClient.KEY_UA_PRESET, UserAgentManager.PRESET_DEFAULT)
        } else {
            val ov = YuePrefsClient.getSiteSetting(act, hostForOverride).customUa
            when {
                ov.isEmpty() -> UserAgentManager.PRESET_DEFAULT
                ov in listOf(UserAgentManager.PRESET_DESKTOP, UserAgentManager.PRESET_IPHONE, UserAgentManager.PRESET_ANDROID_RAW) -> ov
                else -> UserAgentManager.PRESET_CUSTOM
            }
        }

        // Header
        val title = if (hostForOverride.isNullOrEmpty()) act.getString(R.string.user_agent) else act.getString(R.string.ua_site_override, hostForOverride)
        val subtitle = if (hostForOverride.isNullOrEmpty()) act.getString(R.string.ua_apply_global) else act.getString(R.string.ua_apply_site, hostForOverride)
        col.addView(YueTheme.text(act, title, 16.5f, palette.textPrimary, medium = true))
        col.addView(YueTheme.text(act, subtitle, 12f, palette.textSecondary).apply {
            setPadding(0, YueTheme.dp(act, 2f), 0, YueTheme.dp(act, 12f))
        })

        val options = listOf(
            UserAgentManager.PRESET_DEFAULT to act.getString(R.string.ua_default),
            UserAgentManager.PRESET_DESKTOP to act.getString(R.string.ua_desktop),
            UserAgentManager.PRESET_IPHONE to act.getString(R.string.ua_iphone),
            UserAgentManager.PRESET_ANDROID_RAW to act.getString(R.string.ua_android_raw),
            UserAgentManager.PRESET_CUSTOM to act.getString(R.string.ua_custom)
        )

        val listBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.bg, 16f, act)
            clipToOutline = true
        }

        val customEditorBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentKey == UserAgentManager.PRESET_CUSTOM) View.VISIBLE else View.GONE
            setPadding(0, YueTheme.dp(act, 10f), 0, 0)
        }
        val customInput = EditText(act).apply {
            hint = act.getString(R.string.ua_custom_hint)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            textSize = 13f
            background = YueTheme.rounded(palette.bg, 14f, act, palette.divider, 0.8f)
            setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 10f), YueTheme.dp(act, 12f), YueTheme.dp(act, 10f))
            setText(
                if (hostForOverride.isNullOrEmpty()) {
                    YuePrefsClient.getString(act, YuePrefsClient.KEY_UA_CUSTOM, "")
                } else {
                    YuePrefsClient.getSiteSetting(act, hostForOverride).customUa
                }
            )
        }
        val saveCustomBtn = YueTheme.text(act, act.getString(R.string.save), 13.5f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(act, palette.accentSoft, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 10f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(act, 8f)
            }
            setOnClickListener {
                val raw = customInput.text?.toString()?.trim() ?: ""
                if (hostForOverride.isNullOrEmpty()) {
                    YuePrefsClient.putString(act, YuePrefsClient.KEY_UA_PRESET, UserAgentManager.PRESET_CUSTOM)
                    YuePrefsClient.putString(act, YuePrefsClient.KEY_UA_CUSTOM, raw)
                } else {
                    YuePrefsClient.setSiteCustomUa(act, hostForOverride, raw)
                }
                dialog?.dismiss()
                onChanged()
            }
        }
        customEditorBox.addView(customInput)
        customEditorBox.addView(saveCustomBtn)

        options.forEachIndexed { idx, (key, label) ->
            if (idx > 0) {
                listBox.addView(View(act).apply {
                    setBackgroundColor(palette.divider)
                    alpha = 0.5f
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = YueTheme.dp(act, 14f)
                        marginEnd = YueTheme.dp(act, 14f)
                    }
                })
            }
            val selected = key == currentKey
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(act, Color.TRANSPARENT, 0f, palette.isDark)
                setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 12f), YueTheme.dp(act, 14f), YueTheme.dp(act, 12f))
                addView(YueTheme.text(act, label, 14f, if (selected) palette.accent else palette.textPrimary, medium = selected),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (selected) {
                    addView(ImageView(act).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.stroke(act, YueIcons.CHECK, palette.accent, 18f, 2f))
                    }, LinearLayout.LayoutParams(YueTheme.dp(act, 22f), YueTheme.dp(act, 22f)))
                }
                setOnClickListener {
                    if (key == UserAgentManager.PRESET_CUSTOM) {
                        customEditorBox.visibility = View.VISIBLE
                        customInput.requestFocus()
                    } else {
                        if (hostForOverride.isNullOrEmpty()) {
                            YuePrefsClient.putString(act, YuePrefsClient.KEY_UA_PRESET, key)
                        } else {
                            YuePrefsClient.setSiteCustomUa(act, hostForOverride, if (key == UserAgentManager.PRESET_DEFAULT) "" else key)
                        }
                        dialog?.dismiss()
                        onChanged()
                    }
                }
            }
            listBox.addView(row)
        }
        col.addView(listBox)
        col.addView(customEditorBox)

        if (onOpenSettings != null) {
            col.addView(makeSettingsFooterLink(act, palette) {
                dialog?.dismiss()
                onOpenSettings()
            })
        }
        dialog = createBottomDialog(act, palette, col)
    }

    fun showBookmarksSheet(act: Activity, palette: YueTheme.Palette, onOpen: (String) -> Unit) {
        if (act.isFinishing || act.isDestroyed) return
        val items = YuePrefsClient.loadBookmarks(act)
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        var dialog: Dialog? = null
        col.addView(YueTheme.text(act, act.getString(R.string.bookmarks), 16.5f, palette.textPrimary, medium = true).apply {
            setPadding(YueTheme.dp(act, 18f), YueTheme.dp(act, 2f), YueTheme.dp(act, 18f), YueTheme.dp(act, 10f))
        })
        if (items.isEmpty()) {
            col.addView(buildEmptyIllustrationBlock(act, palette, YueIllustrations.HeroType.BROWSING, act.getString(R.string.bookmarks_empty)))
        } else {
            val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            for (bm in items) {
                list.addView(makeUrlRow(act, palette, YueIcons.BOOKMARK, bm.title, bm.url) {
                    dialog?.dismiss()
                    onOpen(bm.url)
                })
            }
            val maxH = (act.resources.displayMetrics.heightPixels * 0.55f).toInt()
            col.addView(
                ScrollView(act).apply { addView(list) },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    maxH.coerceAtMost(YueTheme.dp(act, (items.size * 60 + 16).toFloat()))
                )
            )
        }
        dialog = createBottomDialog(act, palette, col)
    }

    fun showHistorySheet(
        act: Activity,
        palette: YueTheme.Palette,
        incognito: Boolean,
        onOpenPrivacySettings: (() -> Unit)? = null,
        onOpen: (String) -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        val items = if (incognito) emptyList() else YuePrefsClient.loadHistory(act, 80)
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        var dialog: Dialog? = null

        val header = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(act, 18f), YueTheme.dp(act, 2f), YueTheme.dp(act, 14f), YueTheme.dp(act, 10f))
        }
        header.addView(YueTheme.text(act, act.getString(R.string.history), 16.5f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        // Never allow Incognito History sheet to wipe Normal history!
        if (!incognito && items.isNotEmpty()) {
            header.addView(YueTheme.text(act, act.getString(R.string.clear_browsing_data), 12f, palette.danger, medium = true).apply {
                background = YueTheme.ripple(act, YueTheme.withAlpha(palette.danger, 22), 12f, palette.isDark)
                setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 6f), YueTheme.dp(act, 10f), YueTheme.dp(act, 6f))
                setOnClickListener {
                    YueDialogs.showConfirm(
                        ctx = act,
                        title = act.getString(R.string.clear_browsing_data),
                        message = act.getString(R.string.confirm_clear_history),
                        positiveText = act.getString(R.string.delete),
                        negativeText = act.getString(R.string.cancel),
                        iconPath = YueIcons.TRASH,
                        danger = true,
                        palette = palette,
                        onPositive = {
                            YuePrefsClient.clearHistory(act)
                            dialog?.dismiss()
                        }
                    )
                }
            })
        }
        col.addView(header)

        if (items.isEmpty()) {
            col.addView(buildEmptyIllustrationBlock(act, palette, YueIllustrations.HeroType.PRIVACY, act.getString(R.string.history_empty)))
        } else {
            val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            for (h in items) {
                list.addView(makeUrlRow(act, palette, YueIcons.HISTORY, h.title, h.url) {
                    dialog?.dismiss()
                    onOpen(h.url)
                })
            }
            val maxH = (act.resources.displayMetrics.heightPixels * 0.50f).toInt()
            col.addView(
                ScrollView(act).apply { addView(list) },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    maxH.coerceAtMost(YueTheme.dp(act, (items.size * 60 + 16).toFloat()))
                )
            )
        }
        if (onOpenPrivacySettings != null) {
            val footWrap = LinearLayout(act).apply {
                setPadding(YueTheme.dp(act, 16f), 0, YueTheme.dp(act, 16f), 0)
                addView(makeSettingsFooterLink(act, palette) {
                    dialog?.dismiss()
                    onOpenPrivacySettings()
                })
            }
            col.addView(footWrap)
        }
        dialog = createBottomDialog(act, palette, col)
    }

    /**
     * Live MagicOS 11 Homepage Customization Bottom Sheet — toggle any NTP element ON/OFF
     * and watch the Homepage update in real time behind the sheet!
     */
    fun showNtpCustomizeSheet(
        act: Activity,
        palette: YueTheme.Palette,
        onChanged: () -> Unit,
        onOpenAppearanceSettings: () -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 2f), YueTheme.dp(act, 16f), YueTheme.dp(act, 6f))
        }
        var dialog: Dialog? = null
        col.addView(YueTheme.text(act, act.getString(R.string.ntp_customize), 16.5f, palette.textPrimary, medium = true))
        col.addView(YueTheme.text(act, act.getString(R.string.ntp_customize_desc), 12f, palette.textSecondary).apply {
            setPadding(0, YueTheme.dp(act, 2f), 0, YueTheme.dp(act, 12f))
        })

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.bg, 16f, act)
            clipToOutline = true
        }
        val toggles = listOf(
            Triple(YuePrefsClient.KEY_NTP_SHOW_LOGO, R.string.ntp_show_logo, R.string.ntp_show_logo_desc),
            Triple(YuePrefsClient.KEY_NTP_SHOW_SEARCH, R.string.ntp_show_search, R.string.ntp_show_search_desc),
            Triple(YuePrefsClient.KEY_NTP_SHOW_SHORTCUTS, R.string.ntp_show_shortcuts, R.string.ntp_show_shortcuts_desc),
            Triple(YuePrefsClient.KEY_NTP_SHOW_TELEMETRY, R.string.ntp_show_telemetry, R.string.ntp_show_telemetry_desc),
            Triple(YuePrefsClient.KEY_NTP_SHOW_HALO, R.string.ntp_show_halo, R.string.ntp_show_halo_desc)
        )
        toggles.forEachIndexed { idx, (key, titleRes, descRes) ->
            if (idx > 0) {
                card.addView(View(act).apply {
                    setBackgroundColor(palette.divider)
                    alpha = 0.5f
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = YueTheme.dp(act, 14f)
                        marginEnd = YueTheme.dp(act, 14f)
                    }
                })
            }
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 10f), YueTheme.dp(act, 12f), YueTheme.dp(act, 10f))
                val info = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(YueTheme.text(act, act.getString(titleRes), 14f, palette.textPrimary, medium = true))
                    addView(YueTheme.text(act, act.getString(descRes), 11.5f, palette.textSecondary))
                }
                addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(Switch(act).apply {
                    isChecked = YuePrefsClient.getBool(act, key, true)
                    setOnCheckedChangeListener { _, checked ->
                        YuePrefsClient.putBool(act, key, checked)
                        onChanged()
                    }
                })
            }
            card.addView(row)
        }
        col.addView(card)
        col.addView(makeSettingsFooterLink(act, palette) {
            dialog?.dismiss()
            onOpenAppearanceSettings()
        })
        dialog = createBottomDialog(act, palette, col)
    }

    private fun buildEmptyIllustrationBlock(
        act: Activity,
        palette: YueTheme.Palette,
        hero: YueIllustrations.HeroType,
        caption: String
    ): LinearLayout {
        return LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(YueTheme.dp(act, 20f), YueTheme.dp(act, 8f), YueTheme.dp(act, 20f), YueTheme.dp(act, 20f))
            addView(View(act).apply {
                background = YueIllustrations.heroIllustration(act, hero, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(act, 96f)))
            addView(YueTheme.text(act, caption, 13.5f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(act, 8f), 0, 0)
            })
        }
    }

    private fun makeSettingsFooterLink(act: Activity, palette: YueTheme.Palette, onClick: () -> Unit): LinearLayout {
        return LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
            setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 11f), YueTheme.dp(act, 12f), YueTheme.dp(act, 11f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(act, 10f)
            }
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, YueIcons.SETTINGS, palette.accent, 17f))
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 22f), YueTheme.dp(act, 22f)))
            addView(YueTheme.text(act, act.getString(R.string.sheet_open_in_settings), 13f, palette.accent, medium = true).apply {
                setPadding(YueTheme.dp(act, 10f), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, YueIcons.CHEVRON_RIGHT, palette.accent, 15f))
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 18f), YueTheme.dp(act, 18f)))
            setOnClickListener { onClick() }
        }
    }

    private fun makeActionRow(act: Activity, palette: YueTheme.Palette, icon: String, label: String, onClick: () -> Unit): LinearLayout {
        return LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(act, Color.TRANSPARENT, 12f, palette.isDark)
            setPadding(YueTheme.dp(act, 4f), YueTheme.dp(act, 11f), YueTheme.dp(act, 4f), YueTheme.dp(act, 11f))
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, icon, palette.textSecondary, 18.5f))
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 26f), YueTheme.dp(act, 26f)))
            addView(YueTheme.text(act, label, 14f, palette.textPrimary).apply {
                setPadding(YueTheme.dp(act, 12f), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 15f))
                alpha = 0.55f
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 18f), YueTheme.dp(act, 18f)))
            setOnClickListener { onClick() }
        }
    }

    private fun makeUrlRow(act: Activity, palette: YueTheme.Palette, iconPath: String, title: String, url: String, onClick: () -> Unit): LinearLayout {
        return LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(act, Color.TRANSPARENT, 0f, palette.isDark)
            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 10f), YueTheme.dp(act, 16f), YueTheme.dp(act, 10f))
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, iconPath, palette.accent, 16f))
                background = YueTheme.rounded(palette.accentSoft, 10f, act)
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 34f), YueTheme.dp(act, 34f)))
            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(act, 12f), 0, 0, 0)
                addView(YueTheme.text(act, title.ifBlank { url }, 14f, palette.textPrimary, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(YueTheme.text(act, url, 11.5f, palette.textSecondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            setOnClickListener { onClick() }
        }
    }

    private fun clearSiteData(url: String, host: String) {
        val origin = YueNative.nativeExtractOrigin(url)
        if (origin.isNotEmpty()) {
            WebStorage.getInstance().deleteOrigin(origin)
        }
        val cm = CookieManager.getInstance()
        val existing = cm.getCookie(url) ?: return
        val secureSuffix = if (url.startsWith("https://")) "; Secure" else ""
        for (pair in existing.split(';')) {
            val name = pair.substringBefore('=').trim()
            if (name.isEmpty()) continue
            cm.setCookie(url, "$name=; Max-Age=0; Path=/$secureSuffix")
            cm.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=$host$secureSuffix")
            cm.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=.$host$secureSuffix")
        }
        cm.flush()
    }

    fun showExportSheet(
        act: Activity,
        palette: YueTheme.Palette,
        onShare: () -> Unit,
        onCopy: () -> Unit,
        onQr: () -> Unit,
        onPdf: () -> Unit,
        onOfflineMht: () -> Unit,
        onShotVisible: () -> Unit,
        onShotFull: () -> Unit,
        onWebConsole: () -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 2f), YueTheme.dp(act, 16f), YueTheme.dp(act, 8f))
        }
        var dialog: Dialog? = null
        col.addView(YueTheme.text(act, act.getString(R.string.export_sheet_title), 16.5f, palette.textPrimary, medium = true))
        col.addView(YueTheme.text(act, act.getString(R.string.export_sheet_sub), 12f, palette.textSecondary).apply {
            setPadding(0, YueTheme.dp(act, 2f), 0, YueTheme.dp(act, 10f))
        })
        fun row(icon: String, labelRes: Int, action: () -> Unit) {
            col.addView(makeActionRow(act, palette, icon, act.getString(labelRes)) {
                dialog?.dismiss()
                action()
            })
        }
        row(YueIcons.SHARE, R.string.share_link, onShare)
        row(YueIcons.COPY, R.string.copy_link, onCopy)
        row(YueIcons.QR, R.string.qr_share_title, onQr)
        row(YueIcons.EXPORT, R.string.export_pdf, onPdf)
        row(YueIcons.DOWNLOAD, R.string.save_offline_mht, onOfflineMht)
        row(YueIcons.IMAGE, R.string.capture_screenshot, onShotVisible)
        row(YueIcons.LAYOUT, R.string.capture_full_page, onShotFull)
        row(YueIcons.TERMINAL, R.string.web_inspector_console, onWebConsole)
        dialog = createBottomDialog(act, palette, col)
    }

    fun showTextZoomSheet(
        act: Activity,
        palette: YueTheme.Palette,
        currentZoom: Int,
        onZoomChanged: (Int) -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        var zoom = currentZoom.coerceIn(50, 200)
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 18f), YueTheme.dp(act, 4f), YueTheme.dp(act, 18f), YueTheme.dp(act, 10f))
        }
        val topRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(YueTheme.text(act, act.getString(R.string.text_zoom_title), 16.5f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val valTv = YueTheme.text(act, "$zoom%", 15f, palette.accent, medium = true)
        topRow.addView(valTv)
        col.addView(topRow)

        val seek = android.widget.SeekBar(act).apply {
            max = 150 // 50..200 step 1
            progress = zoom - 50
            setPadding(0, YueTheme.dp(act, 14f), 0, YueTheme.dp(act, 12f))
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    val v = ((50 + p) / 5) * 5
                    if (v != zoom) {
                        zoom = v
                        valTv.text = "$zoom%"
                        onZoomChanged(zoom)
                    }
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
            })
        }
        col.addView(seek)

        val presetsRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        for (pct in listOf(85, 100, 115, 130, 150)) {
            val chip = YueTheme.text(act, "$pct%", 13f, palette.textPrimary, medium = true).apply {
                gravity = Gravity.CENTER
                background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
                setPadding(0, YueTheme.dp(act, 8f), 0, YueTheme.dp(act, 8f))
                setOnClickListener {
                    zoom = pct
                    seek.progress = pct - 50
                    valTv.text = "$pct%"
                    onZoomChanged(pct)
                }
            }
            presetsRow.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = if (pct != 150) YueTheme.dp(act, 6f) else 0
            })
        }
        col.addView(presetsRow)
        createBottomDialog(act, palette, col)
    }
}
