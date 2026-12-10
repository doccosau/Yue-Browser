package vn.tp.yue.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative

/**
 * Per-Site Permissions Matrix + Live Cookie Viewer & Editor (Via-grade granular site control).
 */
object YueSiteControlsSheet {

    fun show(
        ctx: Context,
        palette: YueTheme.Palette,
        url: String,
        incognito: Boolean,
        onSiteChanged: (reloadNeeded: Boolean) -> Unit
    ) {
        val host = YueNative.nativeExtractHost(url)
        if (host.isEmpty()) return

        var setting = YuePrefsClient.getSiteSetting(ctx, host)
        var reloadNeeded = false

        val dlg = android.app.Dialog(ctx, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.surface, 20f, ctx)
            setPadding(YueTheme.dp(ctx, 18f), YueTheme.dp(ctx, 16f), YueTheme.dp(ctx, 18f), YueTheme.dp(ctx, 16f))
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, YueTheme.dp(ctx, 12f))
        }
        header.addView(YueIcons.iconView(ctx, YueIcons.SLIDERS, palette.accent, 20f, 30f))
        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(ctx, 10f), 0, 0, 0)
        }
        titleCol.addView(YueTheme.text(ctx, ctx.getString(R.string.site_controls_title), 16f, palette.textPrimary, medium = true))
        titleCol.addView(YueTheme.text(ctx, host, 12.5f, palette.textSecondary))
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header)

        fun addToggleRow(titleRes: Int, checked: Boolean, onChanged: (Boolean) -> Unit) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(YueTheme.dp(ctx, 4f), YueTheme.dp(ctx, 8f), YueTheme.dp(ctx, 4f), YueTheme.dp(ctx, 8f))
            }
            row.addView(YueTheme.text(ctx, ctx.getString(titleRes), 14f, palette.textPrimary),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val sw = Switch(ctx).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, isChecked ->
                    reloadNeeded = true
                    onChanged(isChecked)
                }
            }
            row.addView(sw)
            root.addView(row)
        }

        addToggleRow(R.string.shields_for_site, !setting.shieldsDisabled) { on ->
            YuePrefsClient.setSiteShieldsDisabled(ctx, host, !on)
            setting = setting.copy(shieldsDisabled = !on)
        }
        addToggleRow(R.string.site_allow_scripts, setting.blockJs == 0) { allow ->
            val blockVal = if (allow) 0 else 1
            YuePrefsClient.setSiteBlockJs(ctx, host, blockVal)
            setting = setting.copy(blockJs = blockVal)
        }
        addToggleRow(R.string.site_allow_popups, setting.allowPopups == 1) { allow ->
            val v = if (allow) 1 else 0
            YuePrefsClient.setSiteAllowPopups(ctx, host, v)
            setting = setting.copy(allowPopups = v)
        }

        fun addCycleRow(titleRes: Int, initialVal: Int, labels: List<String>, onPick: (Int) -> Unit) {
            var cur = initialVal.coerceIn(0, labels.lastIndex)
            val valTv = YueTheme.text(ctx, labels[cur], 12.5f, palette.accent, medium = true).apply {
                background = YueTheme.rounded(palette.accentSoft, 10f, ctx)
                setPadding(YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 5f), YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 5f))
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(ctx, 0, 10f, palette.isDark)
                setPadding(YueTheme.dp(ctx, 4f), YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 4f), YueTheme.dp(ctx, 10f))
                setOnClickListener {
                    cur = (cur + 1) % labels.size
                    valTv.text = labels[cur]
                    reloadNeeded = true
                    onPick(cur)
                }
            }
            row.addView(YueTheme.text(ctx, ctx.getString(titleRes), 14f, palette.textPrimary),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(valTv)
            root.addView(row)
        }

        addCycleRow(
            R.string.site_remember_desktop,
            setting.rememberDesktop,
            listOf(ctx.getString(R.string.policy_default), ctx.getString(R.string.site_mode_desktop), ctx.getString(R.string.site_mode_mobile))
        ) { YuePrefsClient.setSiteRememberDesktop(ctx, host, it) }

        addCycleRow(
            R.string.site_location_perm,
            setting.allowLocation,
            listOf(ctx.getString(R.string.ext_app_ask), ctx.getString(R.string.allow), ctx.getString(R.string.deny))
        ) { YuePrefsClient.setSiteAllowLocation(ctx, host, it) }

        addCycleRow(
            R.string.ext_app_site_policy,
            setting.allowExternalApp,
            listOf(ctx.getString(R.string.ext_app_ask), ctx.getString(R.string.ext_app_always), ctx.getString(R.string.ext_app_never))
        ) { YuePrefsClient.setSiteExternalAppPolicy(ctx, host, it) }

        root.addView(View(ctx).apply {
            setBackgroundColor(palette.divider)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = YueTheme.dp(ctx, 8f)
                bottomMargin = YueTheme.dp(ctx, 10f)
            }
        })

        // Cookie inspector row
        val cookieRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(ctx, palette.pillBg, 14f, palette.isDark)
            setPadding(YueTheme.dp(ctx, 12f), YueTheme.dp(ctx, 11f), YueTheme.dp(ctx, 12f), YueTheme.dp(ctx, 11f))
            setOnClickListener {
                showCookieEditor(ctx, palette, url, host)
                reloadNeeded = true
            }
        }
        cookieRow.addView(YueIcons.iconView(ctx, YueIcons.COOKIE, palette.accent, 19f, 28f))
        cookieRow.addView(YueTheme.text(ctx, ctx.getString(R.string.cookies_manager), 14f, palette.textPrimary, medium = true).apply {
            setPadding(YueTheme.dp(ctx, 10f), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        cookieRow.addView(YueIcons.iconView(ctx, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 16f, 22f))
        root.addView(cookieRow)

        val doneBtn = YueTheme.text(ctx, ctx.getString(R.string.done), 14f, Color.WHITE, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(ctx, palette.accent, 16f, palette.isDark)
            setPadding(0, YueTheme.dp(ctx, 11f), 0, YueTheme.dp(ctx, 11f))
            setOnClickListener {
                dlg.dismiss()
                onSiteChanged(reloadNeeded)
            }
        }
        root.addView(doneBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(ctx, 12f)
        })

        dlg.setOnCancelListener { if (reloadNeeded) onSiteChanged(true) }
        dlg.setContentView(root)
        dlg.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout((ctx.resources.displayMetrics.widthPixels * 0.90f).toInt(), android.view.WindowManager.LayoutParams.WRAP_CONTENT)
        }
        dlg.show()
    }

    private fun showCookieEditor(ctx: Context, palette: YueTheme.Palette, url: String, host: String) {
        val cm = CookieManager.getInstance()
        val raw = cm.getCookie(url) ?: ""
        val pairs = raw.split(";").mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) null else part.substring(0, idx).trim() to part.substring(idx + 1).trim()
        }.toMutableList()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(ctx, 16f), YueTheme.dp(ctx, 12f), YueTheme.dp(ctx, 16f), YueTheme.dp(ctx, 10f))
        }
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        fun rebuild() {
            list.removeAllViews()
            if (pairs.isEmpty()) {
                list.addView(YueTheme.text(ctx, ctx.getString(R.string.cookies_empty), 13.5f, palette.textSecondary).apply {
                    setPadding(0, YueTheme.dp(ctx, 12f), 0, YueTheme.dp(ctx, 12f))
                })
                return
            }
            for ((idx, kv) in pairs.withIndex()) {
                val item = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = YueTheme.ripple(ctx, palette.pillBg, 10f, palette.isDark)
                    setPadding(YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 8f), YueTheme.dp(ctx, 6f), YueTheme.dp(ctx, 8f))
                    setOnClickListener {
                        YueDialogs.showTextInput(
                            ctx = ctx,
                            title = kv.first,
                            hint = ctx.getString(R.string.cookie_val_hint),
                            initialValue = kv.second,
                            positiveText = ctx.getString(R.string.save),
                            negativeText = ctx.getString(R.string.cancel),
                            neutralText = ctx.getString(R.string.delete),
                            onNeutral = {
                                cm.setCookie(url, "${kv.first}=; Max-Age=0; path=/")
                                cm.flush()
                                pairs.removeAt(idx)
                                rebuild()
                            },
                            iconPath = YueIcons.COOKIE,
                            palette = palette
                        ) { nv ->
                            cm.setCookie(url, "${kv.first}=$nv; path=/")
                            cm.flush()
                            pairs[idx] = kv.first to nv
                            rebuild()
                        }
                    }
                }
                val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                col.addView(YueTheme.text(ctx, kv.first, 13.5f, palette.textPrimary, medium = true))
                col.addView(YueTheme.text(ctx, kv.second.take(64), 11.5f, palette.textSecondary))
                item.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                item.addView(YueIcons.iconView(ctx, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 14f, 20f))
                list.addView(item, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = YueTheme.dp(ctx, 6f)
                })
            }
        }
        rebuild()

        val scroll = ScrollView(ctx).apply {
            addView(list)
        }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(ctx, 260f)))

        YueDialogs.showStyledDialog(
            ctx = ctx,
            palette = palette,
            title = "${ctx.getString(R.string.cookies_manager)} ($host)",
            iconPath = YueIcons.COOKIE,
            body = root,
            actions = listOf(
                YueDialogs.DialogAction(ctx.getString(R.string.clear_all), YueDialogs.ActionRole.DANGER) {
                    for ((k, _) in pairs) {
                        cm.setCookie(url, "$k=; Max-Age=0; path=/")
                    }
                    cm.flush()
                },
                YueDialogs.DialogAction(ctx.getString(R.string.copy_all), YueDialogs.ActionRole.SECONDARY) {
                    val cmClip = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cmClip?.setPrimaryClip(ClipData.newPlainText(host, raw))
                    Toast.makeText(ctx, ctx.getString(R.string.link_copied), Toast.LENGTH_SHORT).show()
                },
                YueDialogs.DialogAction(ctx.getString(R.string.cookies_add), YueDialogs.ActionRole.PRIMARY) {
                    YueDialogs.showDualInput(
                        ctx = ctx,
                        title = ctx.getString(R.string.cookies_add),
                        hint1 = ctx.getString(R.string.cookie_name_hint),
                        val1 = "",
                        hint2 = ctx.getString(R.string.cookie_val_hint),
                        val2 = "",
                        positiveText = ctx.getString(R.string.save),
                        iconPath = YueIcons.COOKIE,
                        palette = palette
                    ) { kRaw, vRaw ->
                        val k = kRaw.trim()
                        val v = vRaw.trim()
                        if (k.isNotEmpty()) {
                            cm.setCookie(url, "$k=$v; path=/")
                            cm.flush()
                        }
                    }
                }
            )
        )
    }
}
