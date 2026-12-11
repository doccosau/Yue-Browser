package vn.tp.yue.media

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueIllustrations
import vn.tp.yue.ui.YueTheme

/**
 * Via-style Multi-Media Sniffer Bottom Sheet:
 * Category tabs (All | Video | Audio | Images | Other) + 1-tap Play, Download, Copy, External App.
 */
object YueMediaSnifferSheet {

    interface Callbacks {
        fun onPlay(item: MediaSnifferRegistry.MediaItem)
        fun onDownload(item: MediaSnifferRegistry.MediaItem)
        fun onCopy(item: MediaSnifferRegistry.MediaItem)
        fun onOpenExternal(item: MediaSnifferRegistry.MediaItem)
        fun onClearAll()
    }

    fun show(
        act: Activity,
        palette: YueTheme.Palette,
        registry: MediaSnifferRegistry,
        tabId: Int,
        callbacks: Callbacks
    ) {
        if (act.isFinishing || act.isDestroyed) return
        val bodyCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val tabRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, YueTheme.dp(act, 10f))
        }
        val listCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        var activeFilter = 0
        var dialogRef: Dialog? = null

        val filters = listOf(
            0 to act.getString(R.string.media_tab_all),
            1 to act.getString(R.string.media_tab_video),
            2 to act.getString(R.string.media_tab_audio),
            3 to act.getString(R.string.media_tab_image),
            4 to act.getString(R.string.media_tab_other)
        )

        lateinit var renderContent: () -> Unit
        renderContent = {
            tabRow.removeAllViews()
            for ((code, label) in filters) {
                val sel = code == activeFilter
                val chip = YueTheme.text(act, label, 12f, if (sel) palette.accent else palette.textSecondary, medium = sel).apply {
                    background = YueTheme.ripple(act, if (sel) palette.accentSoft else palette.pillBg, 14f, palette.isDark)
                    setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 6f), YueTheme.dp(act, 10f), YueTheme.dp(act, 6f))
                    setOnClickListener {
                        activeFilter = code
                        renderContent()
                    }
                }
                tabRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = YueTheme.dp(act, 6f)
                })
            }

            listCol.removeAllViews()
            val items = registry.listForTab(tabId, activeFilter)
            if (items.isEmpty()) {
                listCol.addView(View(act).apply {
                    background = YueIllustrations.heroIllustration(act, YueIllustrations.HeroType.MEDIA, palette)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(act, 92f)))
                listCol.addView(YueTheme.text(act, act.getString(R.string.media_sniffer_empty), 13.5f, palette.textSecondary).apply {
                    gravity = Gravity.CENTER
                    setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 8f), YueTheme.dp(act, 16f), YueTheme.dp(act, 14f))
                })
            } else {
                val d = dialogRef
                for (item in items) {
                    listCol.addView(buildItemRow(act, palette, item, d, callbacks))
                }
            }
        }

        bodyCol.addView(HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(tabRow)
        })
        val scrollWrap = YueTheme.createScrollView(act, listCol)
        bodyCol.addView(scrollWrap, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        dialogRef = YueDialogs.showStyledDialog(
            ctx = act,
            palette = palette,
            title = act.getString(R.string.media_sniffer),
            iconPath = YueIcons.VIDEO,
            asBottomSheet = true,
            body = bodyCol,
            actions = listOf(
                YueDialogs.DialogAction(act.getString(R.string.media_clear), YueDialogs.ActionRole.DANGER) {
                    callbacks.onClearAll()
                },
                YueDialogs.DialogAction(act.getString(R.string.close), YueDialogs.ActionRole.SECONDARY)
            )
        )
        val clampSnifferHeight = {
            val maxH = (act.resources.displayMetrics.heightPixels * 0.44f).toInt().coerceAtLeast(YueTheme.dp(act, 180f))
            val lp = scrollWrap.layoutParams as? LinearLayout.LayoutParams
            if (lp != null && scrollWrap.height > maxH && lp.height != maxH) {
                scrollWrap.layoutParams = lp.apply { height = maxH }
            }
        }
        renderContent()
        scrollWrap.post(clampSnifferHeight)
        listCol.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> clampSnifferHeight() }

        val dlg = dialogRef ?: return
        registry.onChangedListener = { changedTabId ->
            if (changedTabId == tabId) {
                act.runOnUiThread {
                    if (dlg.isShowing && !act.isFinishing && !act.isDestroyed) {
                        renderContent()
                    }
                }
            }
        }
        dlg.setOnDismissListener { registry.onChangedListener = null }
    }

    private fun buildItemRow(
        act: Activity,
        palette: YueTheme.Palette,
        item: MediaSnifferRegistry.MediaItem,
        dialog: Dialog?,
        callbacks: Callbacks
    ): LinearLayout {
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.bg, 14f, act, palette.divider, 1f)
            setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 10f), YueTheme.dp(act, 12f), YueTheme.dp(act, 10f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(act, 8f)
            }
        }
        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = YueTheme.text(act, item.badge, 10.5f, palette.accent, medium = true).apply {
            background = YueTheme.rounded(palette.accentSoft, 8f, act)
            setPadding(YueTheme.dp(act, 7f), YueTheme.dp(act, 3f), YueTheme.dp(act, 7f), YueTheme.dp(act, 3f))
        }
        val titleCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 10f), 0, 0, 0)
            addView(YueTheme.text(act, item.filename, 13.5f, palette.textPrimary, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            })
            addView(YueTheme.text(act, YueNative.nativeExtractHost(item.url), 11.5f, palette.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        top.addView(badge)
        top.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(top)

        val btnRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, YueTheme.dp(act, 8f), 0, 0)
        }
        fun smallBtn(icon: String, label: String, primary: Boolean, click: () -> Unit): LinearLayout {
            return LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = YueTheme.ripple(act, if (primary) palette.accentSoft else palette.pillBg, 12f, palette.isDark)
                setPadding(YueTheme.dp(act, 8f), YueTheme.dp(act, 6f), YueTheme.dp(act, 8f), YueTheme.dp(act, 6f))
                val c = if (primary) palette.accent else palette.textPrimary
                addView(ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(act, icon, c, 14f))
                }, LinearLayout.LayoutParams(YueTheme.dp(act, 16f), YueTheme.dp(act, 16f)))
                addView(YueTheme.text(act, label, 11.5f, c, medium = primary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(YueTheme.dp(act, 4f), 0, 0, 0)
                })
                setOnClickListener {
                    dialog?.dismiss()
                    click()
                }
            }
        }
        if (item.category == 1 || item.category == 2) {
            btnRow.addView(smallBtn(YueIcons.PLAY, act.getString(R.string.media_play), false) {
                if (item.badge == "DASH") {
                    Toast.makeText(act, act.getString(R.string.media_dash_download_only), Toast.LENGTH_SHORT).show()
                } else {
                    callbacks.onPlay(item)
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
        }
        btnRow.addView(smallBtn(YueIcons.DOWNLOAD, act.getString(R.string.media_download), true) {
            if (item.badge == "DASH") {
                YueDialogs.showConfirm(
                    ctx = act,
                    title = item.filename,
                    message = act.getString(R.string.media_dash_download_only),
                    positiveText = act.getString(R.string.media_download),
                    negativeText = act.getString(R.string.cancel),
                    iconPath = YueIcons.WARN,
                    palette = palette,
                    onPositive = { callbacks.onDownload(item) }
                )
            } else {
                callbacks.onDownload(item)
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
        btnRow.addView(smallBtn(YueIcons.COPY, act.getString(R.string.copy), false) { callbacks.onCopy(item) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
        btnRow.addView(smallBtn(YueIcons.EXTERNAL, act.getString(R.string.media_external), false) { callbacks.onOpenExternal(item) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(btnRow)
        return card
    }
}
