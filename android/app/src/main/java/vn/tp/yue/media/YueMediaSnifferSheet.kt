package vn.tp.yue.media

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.nativecore.YueNative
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
        val dialog = Dialog(act)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val outer = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val m = YueTheme.dp(act, 10f)
            setPadding(m, 0, m, m)
        }
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(
                YueTheme.settingsCard(palette),
                24f,
                act,
                if (palette.isDark) palette.divider else 0,
                if (palette.isDark) 0.8f else 0f
            )
            elevation = YueTheme.dpF(act, 10f)
            setPadding(0, YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 14f))
        }
        root.addView(View(act).apply {
            background = YueTheme.rounded(palette.divider, 3f, act)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(act, 36f), YueTheme.dp(act, 4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = YueTheme.dp(act, 10f)
            }
        })
        outer.addView(root)
        WindowInsetsControllerCompat.applySystemInsets(outer, applyTop = false, applyBottom = true)

        // Header
        val header = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(act, 16f), 0, YueTheme.dp(act, 12f), YueTheme.dp(act, 8f))
        }
        header.addView(
            YueTheme.text(act, act.getString(R.string.media_sniffer), 16f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(YueTheme.text(act, act.getString(R.string.media_clear), 12.5f, palette.danger, medium = true).apply {
            setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 6f), YueTheme.dp(act, 10f), YueTheme.dp(act, 6f))
            setOnClickListener {
                callbacks.onClearAll()
                dialog.dismiss()
            }
        })
        root.addView(header)

        // Filter chips
        val tabRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(YueTheme.dp(act, 12f), 0, YueTheme.dp(act, 12f), YueTheme.dp(act, 10f))
        }
        val listCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        var activeFilter = 0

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
                    setPadding(YueTheme.dp(act, 20f), YueTheme.dp(act, 8f), YueTheme.dp(act, 20f), YueTheme.dp(act, 22f))
                })
            } else {
                for (item in items) {
                    listCol.addView(buildItemRow(act, palette, item, dialog, callbacks))
                }
            }
        }

        root.addView(tabRow)
        val maxH = (act.resources.displayMetrics.heightPixels * 0.56f).toInt()
        root.addView(ScrollView(act).apply { addView(listCol) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxH))
        renderContent()

        dialog.setContentView(outer)
        dialog.window?.apply {
            decorView.setPadding(0, 0, 0, 0)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    private fun buildItemRow(
        act: Activity,
        palette: YueTheme.Palette,
        item: MediaSnifferRegistry.MediaItem,
        dialog: Dialog,
        callbacks: Callbacks
    ): LinearLayout {
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.bg, 14f, act, palette.divider, 1f)
            setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 10f), YueTheme.dp(act, 12f), YueTheme.dp(act, 10f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                val m = YueTheme.dp(act, 12f)
                setMargins(m, 0, m, YueTheme.dp(act, 8f))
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
                    setPadding(YueTheme.dp(act, 4f), 0, 0, 0)
                })
                setOnClickListener {
                    dialog.dismiss()
                    click()
                }
            }
        }
        if (item.category == 1 || item.category == 2) {
            btnRow.addView(smallBtn(YueIcons.PLAY, act.getString(R.string.media_play), false) { callbacks.onPlay(item) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
        }
        btnRow.addView(smallBtn(YueIcons.DOWNLOAD, act.getString(R.string.media_download), true) { callbacks.onDownload(item) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
        btnRow.addView(smallBtn(YueIcons.COPY, act.getString(R.string.copy), false) { callbacks.onCopy(item) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
        btnRow.addView(smallBtn(YueIcons.EXTERNAL, act.getString(R.string.media_external), false) { callbacks.onOpenExternal(item) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(btnRow)
        return card
    }
}
