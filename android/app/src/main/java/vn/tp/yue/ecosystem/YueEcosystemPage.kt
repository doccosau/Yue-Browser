package vn.tp.yue.ecosystem

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.net.Uri
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import vn.tp.yue.R
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueTheme

/**
 * Tich Phong Ecosystem screen matching Pin's exact structure & capabilities,
 * styled strictly with Yue Browser's MagicOS 11 x Co Phong UI tokens.
 */
object YueEcosystemPage {

    private enum class EcoAppStatus {
        CURRENT_APP,
        INSTALLED,
        AVAILABLE,
        WEB_TOOL,
        COMING_SOON
    }

    private data class EcoAppItem(
        val id: String,
        val nameRes: Int,
        val tagRes: Int,
        val descRes: Int,
        val packageName: String?,
        val webUrl: String,
        val iconRes: Int,
        val status: EcoAppStatus,
        val installedVersion: String? = null
    )

    private data class InstalledPackageState(
        val isInstalled: Boolean,
        val versionName: String? = null,
        val versionCode: Int = 0,
        val isDebug: Boolean = false
    )

    class SessionState {
        var otaResults: Map<String, EcoOtaInfo> = emptyMap()
        var isChecking: Boolean = false
        var hasChecked: Boolean = false
    }

    fun render(
        act: Activity,
        listCol: LinearLayout,
        palette: YueTheme.Palette,
        uiScope: CoroutineScope,
        state: SessionState,
        onRefresh: () -> Unit,
        onOpenUrl: (String) -> Unit
    ) {
        val piState = checkPackageState(act, "vn.tp.powerintelligence")
        val themeState = checkPackageState(act, "vn.tp.thememanager")
        val nqState = checkPackageState(act, "vn.io.nhacquan")
        val shareState = checkPackageState(act, "vn.tichphong.share")
        val yueVersionName = try {
            act.packageManager.getPackageInfo(act.packageName, 0).versionName ?: "1.0.1"
        } catch (_: Throwable) {
            "1.0.1"
        }
        val yueVersionCode = try {
            val pi = act.packageManager.getPackageInfo(act.packageName, 0)
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
        } catch (_: Throwable) {
            10001
        }

        val installedCount = 1 +
            (if (piState.isInstalled) 1 else 0) +
            (if (themeState.isInstalled) 1 else 0) +
            (if (nqState.isInstalled) 1 else 0) +
            (if (shareState.isInstalled) 1 else 0)

        fun triggerOtaCheck() {
            if (state.isChecking) return
            state.isChecking = true
            onRefresh()
            uiScope.launch {
                try {
                    val targets = buildList {
                        if (!piState.isDebug) add(Triple("power_intelligence", "power", "vn.tp.powerintelligence" to piState.versionCode))
                        if (!themeState.isDebug) add(Triple("tp_theme", "theme", "vn.tp.thememanager" to themeState.versionCode))
                        if (!nqState.isDebug) add(Triple("nhac_quan", "nhacquan", "vn.io.nhacquan" to nqState.versionCode))
                        if (!shareState.isDebug) add(Triple("tp_share", "share", "vn.tichphong.share" to shareState.versionCode))
                    }
                    val resolved = coroutineScope {
                        targets.map { (id, appKey, pkgVer) ->
                            async {
                                val info = EcosystemOtaChecker.checkAppUpdate(
                                    appKey = appKey,
                                    packageName = pkgVer.first,
                                    currentVersionCode = pkgVer.second,
                                    userAgentPrefix = "YueBrowser-Ecosystem/$yueVersionName"
                                )
                                if (info != null) id to info else null
                            }
                        }.awaitAll().filterNotNull().toMap()
                    }
                    state.otaResults = resolved
                    state.hasChecked = true
                } finally {
                    state.isChecking = false
                    onRefresh()
                }
            }
        }

        if (!state.hasChecked && !state.isChecking) {
            triggerOtaCheck()
        }

        val updatesCount = state.otaResults.entries.count { (id, info) ->
            info.isUpdateAvailable && when (id) {
                "power_intelligence" -> piState.isInstalled && !piState.isDebug
                "tp_theme" -> themeState.isInstalled && !themeState.isDebug
                "nhac_quan" -> nqState.isInstalled && !nqState.isDebug
                "tp_share" -> shareState.isInstalled && !shareState.isDebug
                else -> false
            }
        }

        // 1. Hero Card (consistent with Yue card geometry 20dp + Yue palette)
        val heroCard = cardContainer(act, palette)
        val heroCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(
                YueTheme.dp(act, 18f),
                YueTheme.dp(act, 20f),
                YueTheme.dp(act, 18f),
                YueTheme.dp(act, 18f)
            )
        }
        val logoSize = YueTheme.dp(act, 84f)
        val logoWrap = LinearLayout(act).apply {
            gravity = Gravity.CENTER
            background = YueTheme.rounded(
                if (palette.isDark) palette.pillBg else Color.WHITE,
                42f,
                act,
                palette.accent,
                2.2f
            )
            elevation = YueTheme.dpF(act, 4f)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }
        val logoIv = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.img_tich_phong_thien_son)
        }
        logoWrap.addView(logoIv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        heroCol.addView(logoWrap, LinearLayout.LayoutParams(logoSize, logoSize))

        heroCol.addView(YueTheme.text(act, act.getString(R.string.ecosystem_hero_calligraphy), 10.5f, palette.accent, medium = true).apply {
            letterSpacing = 0.08f
            background = YueTheme.rounded(palette.accentSoft, 8f, act)
            setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 4f), YueTheme.dp(act, 10f), YueTheme.dp(act, 4f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(act, 12f)
            }
        })

        heroCol.addView(YueTheme.text(act, act.getString(R.string.ecosystem_hero_motto), 14f, palette.textPrimary, medium = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, YueTheme.dp(act, 8f), 0, 0)
        })

        heroCol.addView(YueTheme.text(act, act.getString(R.string.ecosystem_installed_summary, installedCount), 12f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, YueTheme.dp(act, 4f), 0, YueTheme.dp(act, 10f))
        })

        heroCol.addView(View(act).apply {
            setBackgroundColor(palette.divider)
            alpha = 0.55f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        })

        heroCol.addView(YueTheme.text(act, act.getString(R.string.ecosystem_hero_desc), 12f, palette.textSecondary).apply {
            gravity = Gravity.CENTER
            setLineSpacing(YueTheme.dpF(act, 2f), 1f)
            setPadding(0, YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 14f))
        })

        val btnRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val fanpagePill = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = YueTheme.ripple(act, palette.accentSoft, 12f, palette.isDark, palette.accent, 0.8f)
            setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 8f), YueTheme.dp(act, 12f), YueTheme.dp(act, 8f))
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, YueIcons.EXTERNAL, palette.accent, 14f))
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 16f), YueTheme.dp(act, 16f)))
            addView(YueTheme.text(act, act.getString(R.string.ecosystem_btn_visit_fanpage), 11.5f, palette.accent, medium = true).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(YueTheme.dp(act, 5f), 0, 0, 0)
            })
            setOnClickListener { openFanpage(act, onOpenUrl) }
        }
        val checkOtaPill = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = YueTheme.ripple(act, palette.pillBg, 12f, palette.isDark, palette.divider, 0.8f)
            setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 8f), YueTheme.dp(act, 12f), YueTheme.dp(act, 8f))
            if (state.isChecking) {
                addView(ProgressBar(act, null, android.R.attr.progressBarStyleSmall).apply {
                    isIndeterminate = true
                    YueTheme.tintProgress(this, palette)
                }, LinearLayout.LayoutParams(YueTheme.dp(act, 15f), YueTheme.dp(act, 15f)))
            } else {
                addView(ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(act, YueIcons.RELOAD, palette.textPrimary, 14f))
                }, LinearLayout.LayoutParams(YueTheme.dp(act, 16f), YueTheme.dp(act, 16f)))
            }
            addView(YueTheme.text(
                act,
                act.getString(if (state.isChecking) R.string.ecosystem_ota_checking else R.string.ecosystem_btn_check_all_ota),
                11.5f,
                palette.textPrimary,
                medium = true
            ).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(YueTheme.dp(act, 5f), 0, 0, 0)
            })
            isEnabled = !state.isChecking
            setOnClickListener { triggerOtaCheck() }
        }
        val pillGap = YueTheme.dp(act, 8f)
        btnRow.addView(fanpagePill, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = pillGap / 2 })
        btnRow.addView(checkOtaPill, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f).apply { marginStart = pillGap / 2 })
        heroCol.addView(btnRow)

        if (state.hasChecked) {
            val statusTxt = if (updatesCount > 0) {
                act.getString(R.string.ecosystem_ota_updates_found, updatesCount)
            } else {
                act.getString(R.string.ecosystem_ota_all_latest)
            }
            heroCol.addView(YueTheme.text(act, statusTxt, 11.5f, if (updatesCount > 0) palette.danger else palette.accent, medium = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(act, 10f), 0, 0)
            })
        }
        heroCard.addView(heroCol)
        listCol.addView(heroCard)

        val readyApps = listOf(
            EcoAppItem(
                id = "yue_browser",
                nameRes = R.string.eco_app_yue_name,
                tagRes = R.string.eco_app_yue_tag,
                descRes = R.string.eco_app_yue_desc,
                packageName = act.packageName,
                webUrl = "https://github.com/doccosau/Yue-Browser",
                iconRes = 0,
                status = EcoAppStatus.CURRENT_APP,
                installedVersion = yueVersionName
            ),
            EcoAppItem(
                id = "power_intelligence",
                nameRes = R.string.eco_app_pi_name,
                tagRes = R.string.eco_app_pi_tag,
                descRes = R.string.eco_app_pi_desc,
                packageName = "vn.tp.powerintelligence",
                webUrl = "https://github.com/doccosau/Honor-Optimization-Toolkit",
                iconRes = R.drawable.ic_eco_power_intelligence,
                status = if (piState.isInstalled) EcoAppStatus.INSTALLED else EcoAppStatus.AVAILABLE,
                installedVersion = piState.versionName ?: state.otaResults["power_intelligence"]?.latestVersionName
            ),
            EcoAppItem(
                id = "tp_theme",
                nameRes = R.string.eco_app_theme_name,
                tagRes = R.string.eco_app_theme_tag,
                descRes = R.string.eco_app_theme_desc,
                packageName = "vn.tp.thememanager",
                webUrl = "https://github.com/doccosau/TP-Theme-Extractor",
                iconRes = R.drawable.ic_eco_theme_extractor,
                status = if (themeState.isInstalled) EcoAppStatus.INSTALLED else EcoAppStatus.AVAILABLE,
                installedVersion = themeState.versionName ?: state.otaResults["tp_theme"]?.latestVersionName
            ),
            EcoAppItem(
                id = "nhac_quan",
                nameRes = R.string.eco_app_nq_name,
                tagRes = R.string.eco_app_nq_tag,
                descRes = R.string.eco_app_nq_desc,
                packageName = "vn.io.nhacquan",
                webUrl = "https://nhacquan.io.vn/android",
                iconRes = R.drawable.ic_eco_nhac_quan,
                status = if (nqState.isInstalled) EcoAppStatus.INSTALLED else EcoAppStatus.AVAILABLE,
                installedVersion = nqState.versionName ?: state.otaResults["nhac_quan"]?.latestVersionName
            ),
            EcoAppItem(
                id = "honor_toolkit",
                nameRes = R.string.eco_app_ht_name,
                tagRes = R.string.eco_app_ht_tag,
                descRes = R.string.eco_app_ht_desc,
                packageName = null,
                webUrl = "https://tphntools.pages.dev",
                iconRes = R.drawable.ic_eco_honor_toolkit,
                status = EcoAppStatus.WEB_TOOL
            ),
            EcoAppItem(
                id = "tiet_khi",
                nameRes = R.string.eco_app_tk_name,
                tagRes = R.string.eco_app_tk_tag,
                descRes = R.string.eco_app_tk_desc,
                packageName = null,
                webUrl = "https://tietkhi.tichphongthienson.info.vn",
                iconRes = R.drawable.ic_eco_tiet_khi,
                status = EcoAppStatus.WEB_TOOL
            )
        )

        val upcomingApps = listOf(
            EcoAppItem(
                id = "tp_share",
                nameRes = R.string.eco_app_share_name,
                tagRes = R.string.eco_app_share_tag,
                descRes = R.string.eco_app_share_desc,
                packageName = "vn.tichphong.share",
                webUrl = "https://github.com/doccosau/TichPhong-Share",
                iconRes = R.drawable.ic_eco_tp_share,
                status = if (shareState.isInstalled) EcoAppStatus.INSTALLED else EcoAppStatus.COMING_SOON,
                installedVersion = shareState.versionName
            )
        )

        addSectionHeader(act, listCol, palette, act.getString(R.string.ecosystem_group_ready))
        renderGrid(act, listCol, palette, readyApps, state, onOpenUrl)

        addSectionHeader(act, listCol, palette, act.getString(R.string.ecosystem_group_coming_soon))
        renderGrid(act, listCol, palette, upcomingApps, state, onOpenUrl)
    }

    private fun renderGrid(
        act: Activity,
        listCol: LinearLayout,
        palette: YueTheme.Palette,
        items: List<EcoAppItem>,
        state: SessionState,
        onOpenUrl: (String) -> Unit
    ) {
        val gap = YueTheme.dp(act, 10f)
        var i = 0
        while (i < items.size) {
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = gap }
            }
            for (c in 0..1) {
                if (i + c < items.size) {
                    val item = items[i + c]
                    val card = buildAppCard(act, palette, item, state.otaResults[item.id], onOpenUrl)
                    row.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                        if (c == 0) marginEnd = gap / 2 else marginStart = gap / 2
                    })
                } else {
                    row.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = gap / 2 })
                }
            }
            listCol.addView(row)
            i += 2
        }
    }

    private fun buildAppCard(
        act: Activity,
        palette: YueTheme.Palette,
        app: EcoAppItem,
        otaInfo: EcoOtaInfo?,
        onOpenUrl: (String) -> Unit
    ): LinearLayout {
        val safeGreen = if (palette.isDark) 0xFF6FD0A5.toInt() else 0xFF1C7C59.toInt()
        val safeGreenSoft = if (palette.isDark) 0xFF143B2B.toInt() else 0xFFE3F5EE.toInt()
        val isActiveApp = app.status == EcoAppStatus.CURRENT_APP || app.status == EcoAppStatus.INSTALLED
        val strokeColor = if (app.status == EcoAppStatus.CURRENT_APP) palette.accent else palette.divider
        val strokeWidth = if (app.status == EcoAppStatus.CURRENT_APP) 1.4f else 0.7f

        return LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 18f, act, strokeColor, strokeWidth)
            clipToOutline = true
            setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 10f), YueTheme.dp(act, 12f), YueTheme.dp(act, 12f))

            // Top-right status badge
            val badgeRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val (badgeBg, badgeFg, badgeText) = when (app.status) {
                EcoAppStatus.CURRENT_APP -> Triple(safeGreenSoft, safeGreen, act.getString(R.string.ecosystem_status_current))
                EcoAppStatus.INSTALLED -> Triple(
                    safeGreenSoft,
                    safeGreen,
                    app.installedVersion?.let { "v$it" } ?: act.getString(R.string.ecosystem_status_installed)
                )
                EcoAppStatus.AVAILABLE -> Triple(palette.accentSoft, palette.accent, act.getString(R.string.ecosystem_status_available))
                EcoAppStatus.WEB_TOOL -> Triple(palette.pillBg, palette.accent, "Web")
                EcoAppStatus.COMING_SOON -> Triple(palette.pillBg, palette.textSecondary, act.getString(R.string.ecosystem_status_coming_soon))
            }
            badgeRow.addView(YueTheme.text(act, badgeText, 9.5f, badgeFg, medium = true).apply {
                background = YueTheme.rounded(badgeBg, 6f, act)
                setPadding(YueTheme.dp(act, 6f), YueTheme.dp(act, 2.5f), YueTheme.dp(act, 6f), YueTheme.dp(act, 2.5f))
            })
            addView(badgeRow)

            // 52dp App Icon
            val iconSize = YueTheme.dp(act, 52f)
            val iconFrame = LinearLayout(act).apply {
                gravity = Gravity.CENTER
                background = YueTheme.rounded(palette.pillBg, 14f, act, YueTheme.withAlpha(palette.accent, 65), 1f)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, YueTheme.dpF(act, 14f))
                    }
                }
                layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                    topMargin = YueTheme.dp(act, 6f)
                }
            }
            val iconIv = ImageView(act).apply {
                if (app.iconRes != 0) {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageResource(app.iconRes)
                } else {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.brandEmblem(act, palette.accent, 30f))
                }
            }
            iconFrame.addView(iconIv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
            addView(iconFrame)

            // Name & Tagline & Description
            addView(YueTheme.text(act, act.getString(app.nameRes), 13.5f, palette.textPrimary, medium = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, YueTheme.dp(act, 8f), 0, 0)
            })
            addView(YueTheme.text(act, act.getString(app.tagRes), 10.5f, palette.accent, medium = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, YueTheme.dp(act, 2f), 0, 0)
            })
            addView(YueTheme.text(act, act.getString(app.descRes), 10.5f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(YueTheme.dpF(act, 2f), 1f)
                setPadding(0, YueTheme.dp(act, 6f), 0, YueTheme.dp(act, 10f))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            })

            // Optional OTA update pill
            if (isActiveApp && app.status == EcoAppStatus.INSTALLED && otaInfo?.isUpdateAvailable == true) {
                val updUrl = otaInfo.downloadUrl.ifBlank { app.webUrl }
                addView(YueTheme.text(
                    act,
                    act.getString(R.string.ecosystem_btn_update, "v${otaInfo.latestVersionName}"),
                    11f,
                    palette.accent,
                    medium = true
                ).apply {
                    gravity = Gravity.CENTER
                    background = YueTheme.ripple(act, palette.accentSoft, 10f, palette.isDark, palette.accent, 0.8f)
                    setPadding(0, YueTheme.dp(act, 6f), 0, YueTheme.dp(act, 6f))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = YueTheme.dp(act, 6f)
                    }
                    setOnClickListener { onOpenUrl(updUrl) }
                })
            }

            // Bottom primary action pill
            addView(buildGridActionPill(act, palette, app, safeGreen, safeGreenSoft) {
                val targetUrl = if (!isActiveApp && otaInfo != null && app.status != EcoAppStatus.WEB_TOOL && otaInfo.downloadUrl.isNotBlank()) {
                    otaInfo.downloadUrl
                } else {
                    app.webUrl
                }
                handleAppAction(act, app, targetUrl, onOpenUrl)
            })
        }
    }

    private fun buildGridActionPill(
        act: Activity,
        palette: YueTheme.Palette,
        app: EcoAppItem,
        safeGreen: Int,
        safeGreenSoft: Int,
        onClick: () -> Unit
    ): LinearLayout {
        val (bgDrawable, fgColor, iconPath, labelText, clickable) = when (app.status) {
            EcoAppStatus.CURRENT_APP -> Tuple5(
                YueTheme.rounded(safeGreenSoft, 10f, act),
                safeGreen,
                YueIcons.CHECK_CIRCLE,
                act.getString(R.string.ecosystem_status_running),
                false
            )
            EcoAppStatus.INSTALLED -> Tuple5(
                YueTheme.ripple(act, palette.accent, 10f, palette.isDark),
                YueTheme.onAccent(palette),
                YueIcons.EXTERNAL,
                act.getString(R.string.ecosystem_btn_open),
                true
            )
            EcoAppStatus.AVAILABLE -> Tuple5(
                YueTheme.ripple(act, palette.pillBg, 10f, palette.isDark, palette.accent, 0.9f),
                palette.accent,
                YueIcons.DOWNLOAD,
                act.getString(R.string.ecosystem_btn_install),
                true
            )
            EcoAppStatus.WEB_TOOL -> Tuple5(
                YueTheme.ripple(act, palette.accentSoft, 10f, palette.isDark, palette.accent, 0.7f),
                palette.accent,
                YueIcons.EXTERNAL,
                act.getString(R.string.ecosystem_btn_open_web_short),
                true
            )
            EcoAppStatus.COMING_SOON -> Tuple5(
                YueTheme.rounded(palette.pillBg, 10f, act),
                palette.textSecondary,
                YueIcons.CLOCK,
                act.getString(R.string.ecosystem_btn_coming_soon),
                false
            )
        }
        return LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = bgDrawable
            setPadding(YueTheme.dp(act, 8f), YueTheme.dp(act, 7f), YueTheme.dp(act, 8f), YueTheme.dp(act, 7f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, iconPath, fgColor, 13.5f))
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 16f), YueTheme.dp(act, 16f)))
            addView(YueTheme.text(act, labelText, 11.5f, fgColor, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(YueTheme.dp(act, 5f), 0, 0, 0)
            })
            if (clickable) {
                setOnClickListener { onClick() }
            } else {
                alpha = if (app.status == EcoAppStatus.COMING_SOON) 0.7f else 1f
            }
        }
    }

    private data class Tuple5<A, B, C, D, E>(val first: A, val second: B, val third: C, val fourth: D, val fifth: E)

    private fun handleAppAction(act: Activity, app: EcoAppItem, fallbackUrl: String, onOpenUrl: (String) -> Unit) {
        if (app.status == EcoAppStatus.CURRENT_APP || app.status == EcoAppStatus.COMING_SOON) return
        val pm = act.packageManager
        if (app.packageName != null) {
            val launchIntent = pm.getLaunchIntentForPackage(app.packageName)
                ?: pm.getLaunchIntentForPackage("${app.packageName}.debug")
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                act.startActivity(launchIntent)
                return
            }
        }
        onOpenUrl(fallbackUrl)
    }

    private fun openFanpage(act: Activity, onOpenUrl: (String) -> Unit) {
        val pageUrl = "https://www.facebook.com/cotrangcosplay"
        try {
            val fbIntent = Intent(Intent.ACTION_VIEW, Uri.parse("fb://facewebmodal/f?href=$pageUrl")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (act.packageManager.queryIntentActivities(fbIntent, PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty()) {
                act.startActivity(fbIntent)
                return
            }
        } catch (_: Throwable) {
        }
        onOpenUrl(pageUrl)
    }

    private fun checkPackageState(act: Activity, packageName: String): InstalledPackageState {
        return try {
            val info = act.packageManager.getPackageInfo(packageName, 0)
            @Suppress("DEPRECATION")
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
            InstalledPackageState(isInstalled = true, versionName = info.versionName, versionCode = code)
        } catch (_: PackageManager.NameNotFoundException) {
            try {
                val dbg = act.packageManager.getPackageInfo("$packageName.debug", 0)
                @Suppress("DEPRECATION")
                val code = if (Build.VERSION.SDK_INT >= 28) dbg.longVersionCode.toInt() else dbg.versionCode
                InstalledPackageState(isInstalled = true, versionName = dbg.versionName, versionCode = code, isDebug = true)
            } catch (_: Throwable) {
                InstalledPackageState(isInstalled = false)
            }
        } catch (_: Throwable) {
            InstalledPackageState(isInstalled = false)
        }
    }

    private fun cardContainer(act: Activity, palette: YueTheme.Palette): LinearLayout {
        return LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = YueTheme.dp(act, 10f) }
        }
    }

    private fun addSectionHeader(act: Activity, listCol: LinearLayout, palette: YueTheme.Palette, label: String) {
        listCol.addView(YueTheme.text(act, label.uppercase(), 11.5f, palette.textSecondary, medium = true).apply {
            letterSpacing = 0.08f
            setPadding(
                YueTheme.dp(act, 12f),
                YueTheme.dp(act, 10f),
                YueTheme.dp(act, 12f),
                YueTheme.dp(act, 6f)
            )
        })
    }
}
