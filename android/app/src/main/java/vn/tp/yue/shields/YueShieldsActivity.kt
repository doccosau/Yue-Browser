package vn.tp.yue.shields

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueIllustrations
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme

/**
 * Fullscreen Adblock Shields Manager:
 * - Global toggles (Shields, Aggressive, Cookie Notices, Clean URLs)
 * - Built-in filter list catalog covering ALL Via + Velo + Brave lists (1-tap toggle)
 * - Add Custom Filter List URL subscriptions (strict HTTPS + SSRF check)
 * - Manual Custom Rules Editor with live Rust rule count + Import/Export `.txt` via SAF
 */
class YueShieldsActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var palette: YueTheme.Palette
    private lateinit var bodyCol: LinearLayout

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)

        val canvasBg = YueTheme.settingsCanvas(palette)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvasBg)
        }
        WindowInsetsControllerCompat.applySystemInsets(root, applyTop = true, applyBottom = true)

        val syncPill = YueTheme.text(this, getString(R.string.shields_update_now), 12.5f, palette.accent, medium = true).apply {
            background = YueTheme.ripple(this@YueShieldsActivity, palette.accentSoft, 16f, palette.isDark)
            setPadding(YueTheme.dp(this@YueShieldsActivity, 12f), YueTheme.dp(this@YueShieldsActivity, 8f),
                YueTheme.dp(this@YueShieldsActivity, 12f), YueTheme.dp(this@YueShieldsActivity, 8f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { triggerSyncNow() }
        }
        root.addView(YueTheme.buildPageHeader(this, palette, getString(R.string.shields), { finish() }, listOf(syncPill)))

        bodyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YueShieldsActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YueShieldsActivity, 4f), hPad, YueTheme.dp(this@YueShieldsActivity, 24f))
        }
        root.addView(YueTheme.createScrollView(this, bodyCol, maxWidthDp = 680f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        renderBody()
    }

    override fun onResume() {
        super.onResume()
        val live = YueTheme.resolve(this, false)
        if (live != palette) {
            recreate()
            return
        }
        YueTheme.applySystemBars(this, palette)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val live = YueTheme.resolve(this, false, newConfig.uiMode)
        if (live != palette) recreate()
    }

    private fun renderBody() {
        bodyCol.removeAllViews()

        val bannerCard = LinearLayout(this).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueShieldsActivity)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueShieldsActivity, 10f)
            }
            addView(View(this@YueShieldsActivity).apply {
                background = YueIllustrations.heroIllustration(this@YueShieldsActivity, YueIllustrations.HeroType.SHIELDS, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this@YueShieldsActivity, 104f)))
        }
        bodyCol.addView(bannerCard)

        val blocked = YuePrefsClient.getLong(this, YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED, 0L)
        // MagicOS 11 Hero Telemetry Card for Shields
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueShieldsActivity)
            setPadding(YueTheme.dp(this@YueShieldsActivity, 16f), YueTheme.dp(this@YueShieldsActivity, 16f),
                YueTheme.dp(this@YueShieldsActivity, 16f), YueTheme.dp(this@YueShieldsActivity, 16f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueShieldsActivity, 12f)
            }
            addView(ImageView(this@YueShieldsActivity).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(this@YueShieldsActivity, YueIcons.SHIELD, palette.accent, 24f))
                background = YueTheme.rounded(palette.accentSoft, 14f, this@YueShieldsActivity)
            }, LinearLayout.LayoutParams(YueTheme.dp(this@YueShieldsActivity, 46f), YueTheme.dp(this@YueShieldsActivity, 46f)))
            val info = LinearLayout(this@YueShieldsActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(this@YueShieldsActivity, 14f), 0, 0, 0)
                addView(YueTheme.text(this@YueShieldsActivity, getString(R.string.shields_summary_blocked, blocked), 20f, palette.accent, medium = true))
                addView(YueTheme.text(this@YueShieldsActivity, getString(R.string.shields), 12f, palette.textSecondary))
            }
            addView(info)
        }
        bodyCol.addView(heroCard)

        val togglesCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueShieldsActivity)
            clipToOutline = true
            setPadding(YueTheme.dp(this@YueShieldsActivity, 16f), YueTheme.dp(this@YueShieldsActivity, 4f),
                YueTheme.dp(this@YueShieldsActivity, 16f), YueTheme.dp(this@YueShieldsActivity, 4f))
        }
        addToggleTo(togglesCard, getString(R.string.shields), YuePrefsClient.getBool(this, YuePrefsClient.KEY_SHIELDS_ENABLED, true)) {
            YuePrefsClient.putBool(this, YuePrefsClient.KEY_SHIELDS_ENABLED, it)
            ShieldsManager.invalidateCaches(this)
            YuePrefsClient.bumpShieldsGeneration(this)
        }
        addToggleTo(togglesCard, getString(R.string.shields_aggressive), YuePrefsClient.getBool(this, YuePrefsClient.KEY_SHIELDS_AGGRESSIVE, false)) { checked ->
            YuePrefsClient.putBool(this, YuePrefsClient.KEY_SHIELDS_AGGRESSIVE, checked)
            ShieldsManager.invalidateCaches(this)
            val subs = YuePrefsClient.loadSubscriptions(this)
            for (s in subs) {
                if (s.url.contains("easyprivacy") || s.url.contains("filters/3.txt") || s.url.contains("annoyances")) {
                    YuePrefsClient.toggleSubscription(this, s.id, checked)
                }
            }
            scope.launch(Dispatchers.IO) { ShieldsManager.rebuildFromAllSourcesSync(this@YueShieldsActivity) }
            renderBody()
        }
        addToggleTo(togglesCard, getString(R.string.shields_cookie_notices), YuePrefsClient.getBool(this, YuePrefsClient.KEY_SHIELDS_COOKIE_BLOCK, true)) { checked ->
            YuePrefsClient.putBool(this, YuePrefsClient.KEY_SHIELDS_COOKIE_BLOCK, checked)
            val subs = YuePrefsClient.loadSubscriptions(this)
            for (s in subs) {
                if (s.url.contains("cookiemonster") || s.name.contains("Cookie", ignoreCase = true)) {
                    YuePrefsClient.toggleSubscription(this, s.id, checked)
                }
            }
            scope.launch(Dispatchers.IO) { ShieldsManager.rebuildFromAllSourcesSync(this@YueShieldsActivity) }
            renderBody()
        }
        addToggleTo(togglesCard, getString(R.string.shields_clean_urls), YuePrefsClient.getBool(this, YuePrefsClient.KEY_SHIELDS_CLEAN_URLS, true)) {
            YuePrefsClient.putBool(this, YuePrefsClient.KEY_SHIELDS_CLEAN_URLS, it)
        }
        bodyCol.addView(togglesCard)

        // Custom Filter List Subscriptions section
        val subHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, YueTheme.dp(this@YueShieldsActivity, 18f), 0, YueTheme.dp(this@YueShieldsActivity, 8f))
        }
        subHeader.addView(YueTheme.text(this, getString(R.string.shields_custom_lists), 15f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        subHeader.addView(YueTheme.text(this, "+ ${getString(R.string.add)}", 12.5f, palette.accent, medium = true).apply {
            background = YueTheme.ripple(this@YueShieldsActivity, palette.accentSoft, 14f, palette.isDark)
            setPadding(YueTheme.dp(this@YueShieldsActivity, 10f), YueTheme.dp(this@YueShieldsActivity, 6f),
                YueTheme.dp(this@YueShieldsActivity, 10f), YueTheme.dp(this@YueShieldsActivity, 6f))
            setOnClickListener { showAddSubscriptionDialog() }
        })
        bodyCol.addView(subHeader)

        val subs = YuePrefsClient.loadSubscriptions(this)
        for (sub in subs) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueShieldsActivity)
                clipToOutline = true
                setPadding(YueTheme.dp(this@YueShieldsActivity, 14f), YueTheme.dp(this@YueShieldsActivity, 11f),
                    YueTheme.dp(this@YueShieldsActivity, 12f), YueTheme.dp(this@YueShieldsActivity, 11f))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = YueTheme.dp(this@YueShieldsActivity, 8f)
                }
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(YueTheme.text(this@YueShieldsActivity, sub.name, 13.5f, palette.textPrimary, medium = true))
                val metaText = if (sub.ruleCount > 0) getString(R.string.shields_sub_meta, sub.ruleCount, YueNative.nativeExtractHost(sub.url)) else sub.url
                addView(YueTheme.text(this@YueShieldsActivity, metaText, 11.5f, palette.textSecondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (!sub.builtin) {
                row.addView(ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    contentDescription = getString(R.string.delete)
                    setImageDrawable(YueIcons.stroke(this@YueShieldsActivity, YueIcons.TRASH, palette.danger, 18f))
                    background = YueTheme.ripple(this@YueShieldsActivity, android.graphics.Color.TRANSPARENT, 22f, palette.isDark)
                    layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueShieldsActivity, 44f), YueTheme.dp(this@YueShieldsActivity, 44f))
                    setOnClickListener {
                        YuePrefsClient.deleteSubscription(this@YueShieldsActivity, sub.id)
                        ShieldsManager.deleteSubscriptionFile(this@YueShieldsActivity, sub.id)
                        scope.launch(Dispatchers.IO) { ShieldsManager.rebuildFromAllSourcesSync(this@YueShieldsActivity) }
                        renderBody()
                    }
                })
            }
            row.addView(Switch(this).apply {
                isChecked = sub.enabled
                YueTheme.tintSwitch(this, palette)
                setOnCheckedChangeListener { _, checked ->
                    YuePrefsClient.toggleSubscription(this@YueShieldsActivity, sub.id, checked)
                    scope.launch(Dispatchers.IO) { ShieldsManager.rebuildFromAllSourcesSync(this@YueShieldsActivity) }
                }
            })
            bodyCol.addView(row)
        }

        // Manual Custom Rules Editor + Import/Export `.txt`
        val rulesHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, YueTheme.dp(this@YueShieldsActivity, 18f), 0, YueTheme.dp(this@YueShieldsActivity, 8f))
        }
        rulesHeader.addView(YueTheme.text(this, getString(R.string.shields_custom_rules), 15f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rulesHeader.addView(smallChip(getString(R.string.shields_import_txt)) { importTxtViaSaf() })
        rulesHeader.addView(View(this), LinearLayout.LayoutParams(YueTheme.dp(this, 6f), 1))
        rulesHeader.addView(smallChip(getString(R.string.shields_export_txt)) { exportTxtViaSaf() })
        bodyCol.addView(rulesHeader)

        val rulesEt = YueDialogs.styledEditText(
            ctx = this,
            palette = palette,
            hint = "||ads.example.com^\nexample.com##.popup-banner",
            initialValue = ShieldsManager.readCustomRules(this),
            singleLine = false,
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        ).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 14f, this@YueShieldsActivity, palette.divider, 1f)
            minLines = 5
            gravity = Gravity.TOP or Gravity.START
            textSize = 12.5f
        }
        bodyCol.addView(rulesEt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val saveBtn = YueTheme.text(this, getString(R.string.save), 14f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueShieldsActivity, palette.accentSoft, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(this@YueShieldsActivity, 12f), 0, YueTheme.dp(this@YueShieldsActivity, 12f))
            setOnClickListener {
                val txt = rulesEt.text?.toString() ?: ""
                scope.launch {
                    val count = ShieldsManager.saveCustomRulesAndRebuild(this@YueShieldsActivity, txt)
                    Toast.makeText(this@YueShieldsActivity, "${getString(R.string.save)} ($count)", Toast.LENGTH_SHORT).show()
                }
            }
        }
        bodyCol.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(this@YueShieldsActivity, 10f)
        })
    }

    private fun smallChip(label: String, click: () -> Unit): View {
        return YueTheme.text(this, label, 12f, palette.textPrimary, medium = true).apply {
            background = YueTheme.ripple(this@YueShieldsActivity, palette.pillBg, 12f, palette.isDark)
            setPadding(YueTheme.dp(this@YueShieldsActivity, 10f), YueTheme.dp(this@YueShieldsActivity, 5f),
                YueTheme.dp(this@YueShieldsActivity, 10f), YueTheme.dp(this@YueShieldsActivity, 5f))
            setOnClickListener { click() }
        }
    }

    private fun addToggleTo(card: LinearLayout, title: String, checked: Boolean, onChanged: (Boolean) -> Unit) {
        if (card.childCount > 0) {
            card.addView(View(this).apply {
                setBackgroundColor(palette.divider)
                alpha = 0.55f
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            })
        }
        lateinit var sw: Switch
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(this@YueShieldsActivity, android.graphics.Color.TRANSPARENT, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(this@YueShieldsActivity, 10f), 0, YueTheme.dp(this@YueShieldsActivity, 10f))
            addView(YueTheme.text(this@YueShieldsActivity, title, 14.5f, palette.textPrimary, medium = true),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            sw = Switch(this@YueShieldsActivity).apply {
                isChecked = checked
                YueTheme.tintSwitch(this, palette)
                setOnCheckedChangeListener { _, isChecked -> onChanged(isChecked) }
            }
            addView(sw)
            setOnClickListener { sw.toggle() }
        }
        card.addView(row)
    }

    private fun showAddSubscriptionDialog() {
        YueDialogs.showDualInput(
            ctx = this,
            title = getString(R.string.shields_add_list_url),
            hint1 = getString(R.string.shortcut_title),
            val1 = "",
            hint2 = "https://.../filters.txt",
            val2 = "",
            positiveText = getString(R.string.add),
            iconPath = YueIcons.SHIELD,
            palette = palette
        ) { rawName, rawUrl ->
            val n = rawName.trim()
            val u = rawUrl.trim()
            if (u.startsWith("https://") && !YueNative.nativeIsLoopbackOrPrivate(u)) {
                YuePrefsClient.upsertSubscription(this, n.ifBlank { YueNative.nativeExtractHost(u) }, u, true)
                renderBody()
                triggerSyncNow()
            } else {
                Toast.makeText(this, getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun triggerSyncNow() {
        Toast.makeText(this, getString(R.string.shields_update_now), Toast.LENGTH_SHORT).show()
        scope.launch {
            val (sources, total) = ShieldsManager.updateAllSubscriptionsAndRebuild(this@YueShieldsActivity)
            if (!isFinishing && !isDestroyed) {
                Toast.makeText(this@YueShieldsActivity, getString(R.string.shields_sync_done, sources, total), Toast.LENGTH_SHORT).show()
                renderBody()
            }
        }
    }

    private fun importTxtViaSaf() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/*"
        }
        startActivityForResult(i, REQ_IMPORT)
    }

    private fun exportTxtViaSaf() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, "yue_custom_rules.txt")
        }
        startActivityForResult(i, REQ_EXPORT)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        when (requestCode) {
            REQ_IMPORT -> {
                val txt = try {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(2 * 1024 * 1024) }
                } catch (_: Exception) { null } ?: return
                scope.launch {
                    val merged = ShieldsManager.readCustomRules(this@YueShieldsActivity) + "\n" + txt
                    ShieldsManager.saveCustomRulesAndRebuild(this@YueShieldsActivity, merged)
                    renderBody()
                }
            }
            REQ_EXPORT -> {
                try {
                    contentResolver.openOutputStream(uri)?.use {
                        it.write(ShieldsManager.readCustomRules(this).toByteArray(Charsets.UTF_8))
                    }
                    Toast.makeText(this, getString(R.string.save), Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val REQ_IMPORT = 4601
        private const val REQ_EXPORT = 4602
    }
}
