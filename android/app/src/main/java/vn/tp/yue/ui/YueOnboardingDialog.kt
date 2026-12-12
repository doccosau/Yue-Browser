package vn.tp.yue.ui

import android.app.Activity
import android.app.Dialog
import android.app.role.RoleManager
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient

/**
 * First-run Welcome & Setup Experience in MagicOS 11 x Co Phong style.
 * Shown once on initial install (skipped when launching an external link or Incognito).
 */
object YueOnboardingDialog {

    fun showIfNeeded(
        act: Activity,
        initialPalette: YueTheme.Palette,
        onAppearanceChanged: () -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        if (YuePrefsClient.getBool(act, YuePrefsClient.KEY_ONBOARDING_DONE, false)) return

        var palette = initialPalette
        var step = 0
        val dialog = Dialog(act, android.R.style.Theme_Translucent_NoTitleBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(false)

        val root = FrameLayout(act)
        val contentCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
        }
        WindowInsetsControllerCompat.applySystemInsets(contentCol, applyTop = true, applyBottom = true)

        val watermarkIv = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            alpha = if (palette.isDark) 0.07f else 0.06f
        }
        root.addView(watermarkIv, FrameLayout.LayoutParams(YueTheme.dp(act, 190f), YueTheme.dp(act, 190f)).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = YueTheme.dp(act, 28f)
            marginEnd = YueTheme.dp(act, -34f)
        })
        root.addView(contentCol, FrameLayout.LayoutParams(
            YueTheme.responsiveWidthPx(act, 540f),
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER_HORIZONTAL
        ))

        val topBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(act, 20f), YueTheme.dp(act, 14f), YueTheme.dp(act, 16f), YueTheme.dp(act, 8f))
        }
        val stepIndicator = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val skipBtn = YueTheme.text(act, act.getString(R.string.onboard_skip), 13.5f, palette.textSecondary, medium = true).apply {
            setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 6f), YueTheme.dp(act, 12f), YueTheme.dp(act, 6f))
            setOnClickListener {
                YuePrefsClient.putBool(act, YuePrefsClient.KEY_ONBOARDING_DONE, true)
                dialog.dismiss()
            }
        }
        topBar.addView(stepIndicator, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(skipBtn)
        contentCol.addView(topBar)

        val bodyHost = FrameLayout(act)
        val bodyScroll = YueTheme.createScrollView(act, bodyHost)
        contentCol.addView(bodyScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottomBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(act, 20f), YueTheme.dp(act, 12f), YueTheme.dp(act, 20f), YueTheme.dp(act, 20f))
        }
        val backBtn = YueTheme.text(act, act.getString(R.string.onboard_back), 14f, palette.textPrimary, medium = true).apply {
            gravity = Gravity.CENTER
            minHeight = YueTheme.dp(act, 48f)
            setPadding(YueTheme.dp(act, 18f), YueTheme.dp(act, 12f), YueTheme.dp(act, 18f), YueTheme.dp(act, 12f))
        }
        val nextBtn = YueTheme.text(act, act.getString(R.string.onboard_next), 14.5f, YueTheme.onAccent(palette), medium = true).apply {
            gravity = Gravity.CENTER
            minHeight = YueTheme.dp(act, 48f)
            setPadding(YueTheme.dp(act, 20f), YueTheme.dp(act, 12f), YueTheme.dp(act, 20f), YueTheme.dp(act, 12f))
        }
        bottomBar.addView(backBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = YueTheme.dp(act, 10f)
        })
        bottomBar.addView(nextBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        contentCol.addView(bottomBar)

        fun blendColors(base: Int, tint: Int, ratio: Float): Int {
            val t = ratio.coerceIn(0f, 1f)
            val inv = 1f - t
            return Color.rgb(
                (Color.red(base) * inv + Color.red(tint) * t).toInt(),
                (Color.green(base) * inv + Color.green(tint) * t).toInt(),
                (Color.blue(base) * inv + Color.blue(tint) * t).toInt()
            )
        }

        fun applyRootBackground() {
            val canvasBg = YueTheme.settingsCanvas(palette)
            val topOpaque = blendColors(canvasBg, palette.accent, if (palette.isDark) 0.14f else 0.08f)
            root.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(topOpaque, canvasBg, canvasBg)
            )
            watermarkIv.setImageDrawable(YueIcons.brandEmblem(act, palette.accent, 170f))
            watermarkIv.alpha = if (palette.isDark) 0.07f else 0.055f
            dialog.window?.let { win ->
                if (Build.VERSION.SDK_INT >= 30) {
                    win.decorView.post {
                        val ctrl = win.decorView.windowInsetsController ?: win.insetsController ?: return@post
                        val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                        ctrl.setSystemBarsAppearance(if (palette.isDark) 0 else mask, mask)
                    }
                }
            }
            skipBtn.setTextColor(palette.textSecondary)
            skipBtn.background = YueTheme.ripple(act, Color.TRANSPARENT, 14f, palette.isDark)
            backBtn.setTextColor(palette.textPrimary)
            backBtn.background = YueTheme.ripple(act, palette.pillBg, 16f, palette.isDark)
            nextBtn.setTextColor(YueTheme.onAccent(palette))
            nextBtn.background = YueTheme.ripple(act, palette.accent, 16f, palette.isDark)
        }

        fun renderStep() {
            palette = YueTheme.resolve(act, false)
            applyRootBackground()

            stepIndicator.removeAllViews()
            for (i in 0..2) {
                val active = i == step
                stepIndicator.addView(View(act).apply {
                    background = YueTheme.rounded(if (active) palette.accent else palette.divider, 4f, act)
                    layoutParams = LinearLayout.LayoutParams(
                        YueTheme.dp(act, if (active) 24f else 8f),
                        YueTheme.dp(act, 6f)
                    ).apply { marginEnd = YueTheme.dp(act, 6f) }
                })
            }

            skipBtn.visibility = if (step == 2) View.INVISIBLE else View.VISIBLE
            backBtn.visibility = if (step == 0) View.GONE else View.VISIBLE
            nextBtn.text = act.getString(if (step == 2) R.string.onboard_start else R.string.onboard_next)

            bodyHost.removeAllViews()
            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(act, 20f), YueTheme.dp(act, 14f), YueTheme.dp(act, 20f), YueTheme.dp(act, 16f))
            }

            when (step) {
                0 -> {
                    val crestBox = FrameLayout(act).apply {
                        background = YueTheme.rounded(palette.accentSoft, 24f, act, palette.accent, 1.2f)
                        addView(YueIcons.iconView(act, YueIcons.YUE_MOON, palette.accent, 38f).apply {
                            setImageDrawable(YueIcons.brandEmblem(act, palette.accent, 42f))
                        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                    }
                    col.addView(crestBox, LinearLayout.LayoutParams(YueTheme.dp(act, 76f), YueTheme.dp(act, 76f)).apply {
                        bottomMargin = YueTheme.dp(act, 18f)
                    })
                    col.addView(YueTheme.text(act, act.getString(R.string.onboard_p1_title), 24f, palette.textPrimary, medium = true))
                    col.addView(YueTheme.text(act, act.getString(R.string.onboard_p1_sub), 14.5f, palette.textSecondary).apply {
                        setPadding(0, YueTheme.dp(act, 8f), 0, YueTheme.dp(act, 22f))
                        setLineSpacing(YueTheme.dpF(act, 3f), 1f)
                    })
                    val features = listOf(
                        Triple(YueIcons.SHIELD, R.string.onboard_f1_title, R.string.onboard_f1_desc),
                        Triple(YueIcons.DNS, R.string.onboard_f2_title, R.string.onboard_f2_desc),
                        Triple(YueIcons.HEADPHONES, R.string.onboard_f3_title, R.string.onboard_f3_desc)
                    )
                    for ((ic, tRes, dRes) in features) {
                        val card = LinearLayout(act).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = YueTheme.rounded(YueTheme.settingsCard(palette), 18f, act, palette.divider, 0.8f)
                            setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 14f), YueTheme.dp(act, 14f), YueTheme.dp(act, 14f))
                        }
                        card.addView(YueIcons.iconView(act, ic, palette.accent, 21f, 40f).apply {
                            background = YueTheme.rounded(palette.accentSoft, 12f, act)
                        })
                        val txtCol = LinearLayout(act).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(YueTheme.dp(act, 12f), 0, 0, 0)
                        }
                        txtCol.addView(YueTheme.text(act, act.getString(tRes), 14.5f, palette.textPrimary, medium = true))
                        txtCol.addView(YueTheme.text(act, act.getString(dRes), 12.5f, palette.textSecondary).apply {
                            setPadding(0, YueTheme.dp(act, 2f), 0, 0)
                        })
                        card.addView(txtCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                        col.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = YueTheme.dp(act, 10f)
                        })
                    }
                }
                1 -> {
                    col.addView(YueTheme.text(act, act.getString(R.string.onboard_p2_title), 22f, palette.textPrimary, medium = true))
                    col.addView(YueTheme.text(act, act.getString(R.string.onboard_p2_sub), 13.5f, palette.textSecondary).apply {
                        setPadding(0, YueTheme.dp(act, 6f), 0, YueTheme.dp(act, 18f))
                    })
                    col.addView(YueTheme.text(act, act.getString(R.string.onboard_p2_theme), 13f, palette.accent, medium = true).apply {
                        setPadding(0, 0, 0, YueTheme.dp(act, 8f))
                    })
                    val curTheme = YuePrefsClient.getInt(act, YuePrefsClient.KEY_THEME_MODE, YueTheme.MODE_SYSTEM)
                    val themeCard = LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        background = YueTheme.rounded(YueTheme.settingsCard(palette), 18f, act, palette.divider, 0.8f)
                    }
                    val themes = listOf(
                        YueTheme.MODE_SYSTEM to R.string.theme_system,
                        YueTheme.MODE_TP_MIST to R.string.theme_tp_mist,
                        YueTheme.MODE_TP_INK to R.string.theme_tp_ink,
                        YueTheme.MODE_DARK to R.string.theme_dark
                    )
                    themes.forEachIndexed { idx, (mode, labelRes) ->
                        val sel = mode == curTheme
                        val row = LinearLayout(act).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = YueTheme.ripple(act, Color.TRANSPARENT, 14f, palette.isDark)
                            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 13f), YueTheme.dp(act, 16f), YueTheme.dp(act, 13f))
                            setOnClickListener {
                                YuePrefsClient.putInt(act, YuePrefsClient.KEY_THEME_MODE, mode)
                                vn.tp.yue.userscripts.YueUserscriptEngine.invalidate()
                                onAppearanceChanged()
                                renderStep()
                            }
                        }
                        row.addView(YueTheme.text(act, act.getString(labelRes), 14f, if (sel) palette.accent else palette.textPrimary, medium = sel).apply {
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                        if (sel) {
                            row.addView(YueIcons.iconView(act, YueIcons.CHECK, palette.accent, 18f, 20f))
                        }
                        themeCard.addView(row)
                        if (idx < themes.lastIndex) {
                            themeCard.addView(View(act).apply { setBackgroundColor(palette.divider) },
                                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                                    marginStart = YueTheme.dp(act, 16f)
                                    marginEnd = YueTheme.dp(act, 16f)
                                })
                        }
                    }
                    col.addView(themeCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = YueTheme.dp(act, 18f)
                    })

                    col.addView(YueTheme.text(act, act.getString(R.string.onboard_p2_layout), 13f, palette.accent, medium = true).apply {
                        setPadding(0, 0, 0, YueTheme.dp(act, 8f))
                    })
                    val curLayout = YuePrefsClient.getInt(act, YuePrefsClient.KEY_LAYOUT_PRESET, BrowserLayoutPreset.DEFAULT.id)
                    val presets = listOf(
                        BrowserLayoutPreset.TICH_PHONG_ZEN,
                        BrowserLayoutPreset.VIA_CLASSIC,
                        BrowserLayoutPreset.CHROME_MODERN
                    )
                    val layoutRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                    presets.forEachIndexed { idx, preset ->
                        val sel = preset.id == curLayout
                        val pCard = LinearLayout(act).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            background = YueTheme.ripple(
                                act,
                                if (sel) palette.accentSoft else YueTheme.settingsCard(palette),
                                16f,
                                palette.isDark,
                                if (sel) palette.accent else palette.divider,
                                if (sel) 1.8f else 0.8f
                            )
                            setPadding(YueTheme.dp(act, 8f), YueTheme.dp(act, 10f), YueTheme.dp(act, 8f), YueTheme.dp(act, 10f))
                            addView(ImageView(act).apply {
                                scaleType = ImageView.ScaleType.CENTER
                                setImageDrawable(YueIllustrations.layoutWireframe(act, preset, palette, sel))
                            }, LinearLayout.LayoutParams(YueTheme.dp(act, 60f), YueTheme.dp(act, 84f)))
                            addView(YueTheme.text(act, act.getString(preset.titleRes).substringBefore(" ("), 11.5f, if (sel) palette.accent else palette.textPrimary, medium = sel).apply {
                                gravity = Gravity.CENTER
                                maxLines = 2
                                ellipsize = TextUtils.TruncateAt.END
                                setPadding(0, YueTheme.dp(act, 6f), 0, 0)
                            })
                            setOnClickListener {
                                YuePrefsClient.putInt(act, YuePrefsClient.KEY_LAYOUT_PRESET, preset.id)
                                onAppearanceChanged()
                                renderStep()
                            }
                        }
                        layoutRow.addView(pCard, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx < presets.lastIndex) marginEnd = YueTheme.dp(act, 8f)
                        })
                    }
                    col.addView(layoutRow)
                }
                else -> {
                    val readyBox = FrameLayout(act).apply {
                        background = YueTheme.rounded(palette.accentSoft, 24f, act, palette.accent, 1.2f)
                        addView(YueIcons.iconView(act, YueIcons.CHECK_CIRCLE, palette.accent, 36f),
                            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                    }
                    col.addView(readyBox, LinearLayout.LayoutParams(YueTheme.dp(act, 72f), YueTheme.dp(act, 72f)).apply {
                        bottomMargin = YueTheme.dp(act, 18f)
                    })
                    col.addView(YueTheme.text(act, act.getString(R.string.onboard_p3_title), 24f, palette.textPrimary, medium = true))
                    col.addView(YueTheme.text(act, act.getString(R.string.onboard_p3_sub), 14.5f, palette.textSecondary).apply {
                        setPadding(0, YueTheme.dp(act, 8f), 0, YueTheme.dp(act, 22f))
                        setLineSpacing(YueTheme.dpF(act, 3f), 1f)
                    })
                    val defBtn = YueTheme.text(act, act.getString(R.string.onboard_set_default), 14f, palette.accent, medium = true).apply {
                        gravity = Gravity.CENTER
                        background = YueTheme.ripple(act, palette.accentSoft, 16f, palette.isDark, palette.accent, 1.1f)
                        setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 14f), YueTheme.dp(act, 16f), YueTheme.dp(act, 14f))
                        setOnClickListener { openDefaultBrowserChooser(act) }
                    }
                    col.addView(defBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                }
            }
            bodyHost.addView(col)
            bodyScroll.post { bodyScroll.scrollTo(0, 0) }
        }

        backBtn.setOnClickListener {
            if (step > 0) {
                step--
                renderStep()
            }
        }
        nextBtn.setOnClickListener {
            if (step < 2) {
                step++
                renderStep()
            } else {
                YuePrefsClient.putBool(act, YuePrefsClient.KEY_ONBOARDING_DONE, true)
                dialog.dismiss()
            }
        }

        renderStep()
        dialog.setContentView(root)
        dialog.window?.apply {
            decorView.setPadding(0, 0, 0, 0)
            decorView.setBackgroundColor(Color.TRANSPARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        }
        dialog.show()
    }

    private fun openDefaultBrowserChooser(act: Activity) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = act.getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_BROWSER) && !rm.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                    act.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER), 0)
                    return
                }
            }
            act.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        } catch (_: Exception) {
        }
    }
}
