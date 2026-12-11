package vn.tp.yue.dns

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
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
 * Secure DNS (DoH/DoT IPv4+IPv6) Settings Activity.
 */
class YueSecureDnsActivity : Activity() {

    private lateinit var palette: YueTheme.Palette
    private lateinit var enableSwitch: Switch
    private lateinit var customUrlEt: EditText
    private lateinit var privateDnsBanner: LinearLayout
    private lateinit var privateDnsTitleTv: android.widget.TextView
    private var syncingSwitch: Boolean = false

    private val providers = listOf(
        "auto" to "Cloudflare (1.1.1.1)",
        "google" to "Google (8.8.8.8)",
        "adguard" to "AdGuard DNS",
        "quad9" to "Quad9 (9.9.9.9)",
        "opendns" to "OpenDNS",
        "cleanbrowsing" to "CleanBrowsing",
        "custom" to "Custom"
    )

    private fun isValidCustomDohUrl(raw: String): Boolean {
        val u = raw.trim()
        if (!u.startsWith("https://") || YueNative.nativeIsLoopbackOrPrivate(u)) return false
        return try {
            val parsed = java.net.URI(u)
            !parsed.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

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

        root.addView(YueTheme.buildPageHeader(this, palette, getString(R.string.secure_dns), { finish() }))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YueSecureDnsActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YueSecureDnsActivity, 4f), hPad, YueTheme.dp(this@YueSecureDnsActivity, 24f))
        }

        val bannerCard = LinearLayout(this).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueSecureDnsActivity)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueSecureDnsActivity, 10f)
            }
            addView(View(this@YueSecureDnsActivity).apply {
                background = YueIllustrations.heroIllustration(this@YueSecureDnsActivity, YueIllustrations.HeroType.DNS, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this@YueSecureDnsActivity, 104f)))
        }
        body.addView(bannerCard)

        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueSecureDnsActivity)
            clipToOutline = true
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 16f), YueTheme.dp(this@YueSecureDnsActivity, 13f),
                YueTheme.dp(this@YueSecureDnsActivity, 14f), YueTheme.dp(this@YueSecureDnsActivity, 13f))
        }
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(YueTheme.text(this@YueSecureDnsActivity, getString(R.string.secure_dns), 15f, palette.textPrimary, medium = true))
            addView(YueTheme.text(this@YueSecureDnsActivity, getString(R.string.dns_foreground_note), 12f, palette.textSecondary))
        }
        toggleRow.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        enableSwitch = Switch(this).apply {
            isChecked = YuePrefsClient.getBool(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_ENABLED, false)
            YueTheme.tintSwitch(this, palette)
            setOnCheckedChangeListener { _, checked -> onToggleDns(checked) }
        }
        toggleRow.addView(enableSwitch)
        toggleRow.setOnClickListener { enableSwitch.toggle() }
        body.addView(toggleRow)

        statusTv = YueTheme.text(this, "", 12.5f, palette.textSecondary).apply {
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 6f), YueTheme.dp(this@YueSecureDnsActivity, 10f), 0, 0)
        }
        body.addView(statusTv)

        privateDnsBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.withAlpha(palette.danger, if (palette.isDark) 34 else 20), 14f, this@YueSecureDnsActivity, YueTheme.withAlpha(palette.danger, 120), 1f)
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 14f), YueTheme.dp(this@YueSecureDnsActivity, 12f),
                YueTheme.dp(this@YueSecureDnsActivity, 14f), YueTheme.dp(this@YueSecureDnsActivity, 12f))
            visibility = View.GONE
        }
        privateDnsTitleTv = YueTheme.text(this, "", 13f, palette.danger, medium = true)
        privateDnsBanner.addView(privateDnsTitleTv)
        privateDnsBanner.addView(YueTheme.text(this, getString(R.string.dns_private_conflict_desc), 12f, palette.textSecondary).apply {
            setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 4f), 0, YueTheme.dp(this@YueSecureDnsActivity, 10f))
        })
        privateDnsBanner.addView(YueTheme.text(this, getString(R.string.dns_open_system_settings), 12.5f, palette.danger, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueSecureDnsActivity, YueTheme.withAlpha(palette.danger, if (palette.isDark) 52 else 28), 10f, palette.isDark)
            setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 8f), 0, YueTheme.dp(this@YueSecureDnsActivity, 8f))
            setOnClickListener { openSystemPrivateDnsSettings() }
        })
        body.addView(privateDnsBanner, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(this@YueSecureDnsActivity, 10f)
        })
        val testBtn = YueTheme.text(this, getString(R.string.dns_test), 13.5f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueSecureDnsActivity, palette.accentSoft, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 10f), 0, YueTheme.dp(this@YueSecureDnsActivity, 10f))
            setOnClickListener { runProviderTest() }
        }
        body.addView(testBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(this@YueSecureDnsActivity, 10f)
        })

        var curProvider = YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        val providersCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueSecureDnsActivity)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(this@YueSecureDnsActivity, 12f)
                bottomMargin = YueTheme.dp(this@YueSecureDnsActivity, 12f)
            }
        }
        lateinit var rebuildProviders: () -> Unit
        rebuildProviders = {
            providersCard.removeAllViews()
            providers.forEachIndexed { idx, (key, label) ->
                if (idx > 0) {
                    providersCard.addView(View(this).apply {
                        setBackgroundColor(palette.divider)
                        alpha = 0.5f
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                            marginStart = YueTheme.dp(this@YueSecureDnsActivity, 16f)
                            marginEnd = YueTheme.dp(this@YueSecureDnsActivity, 16f)
                        }
                    })
                }
                val selected = key == curProvider
                val displayLabel = if (key == "custom") getString(R.string.dns_custom_url) else label
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = YueTheme.ripple(this@YueSecureDnsActivity, android.graphics.Color.TRANSPARENT, 0f, palette.isDark)
                    setPadding(
                        YueTheme.dp(this@YueSecureDnsActivity, 16f),
                        YueTheme.dp(this@YueSecureDnsActivity, 13f),
                        YueTheme.dp(this@YueSecureDnsActivity, 16f),
                        YueTheme.dp(this@YueSecureDnsActivity, 13f)
                    )
                    addView(
                        YueTheme.text(
                            this@YueSecureDnsActivity,
                            displayLabel,
                            14.5f,
                            if (selected) palette.accent else palette.textPrimary,
                            medium = selected
                        ),
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    )
                    if (selected) {
                        addView(YueIcons.iconView(this@YueSecureDnsActivity, YueIcons.CHECK, palette.accent, 19f, 24f))
                    }
                    setOnClickListener {
                        curProvider = key
                        YuePrefsClient.putString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_PROVIDER, key)
                        customUrlEt.visibility = if (key == "custom") View.VISIBLE else View.GONE
                        if (key == "custom") {
                            val curCustom = customUrlEt.text?.toString()?.trim().orEmpty()
                            if (isValidCustomDohUrl(curCustom)) {
                                YuePrefsClient.putString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_CUSTOM_URL, curCustom)
                            }
                        }
                        rebuildProviders()
                        if (enableSwitch.isChecked) YueDnsVpnService.ensureStartedIfForeground(this@YueSecureDnsActivity)
                    }
                }
                providersCard.addView(row)
            }
        }
        rebuildProviders()
        body.addView(providersCard)

        customUrlEt = YueDialogs.styledEditText(
            ctx = this,
            palette = palette,
            hint = getString(R.string.dns_custom_url),
            initialValue = YuePrefsClient.getString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_CUSTOM_URL, "https://doh.familyshield.opendns.com/dns-query"),
            singleLine = true,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        ).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 14f, this@YueSecureDnsActivity, palette.divider, 1f)
            visibility = if (curProvider == "custom") View.VISIBLE else View.GONE
        }
        body.addView(customUrlEt)

        val saveBtn = YueTheme.text(this, getString(R.string.save), 14f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueSecureDnsActivity, palette.accentSoft, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 12f), 0, YueTheme.dp(this@YueSecureDnsActivity, 12f))
            setOnClickListener {
                val chosen = YuePrefsClient.getString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
                val u = customUrlEt.text?.toString()?.trim().orEmpty()
                if (chosen == "custom" && !isValidCustomDohUrl(u)) {
                    Toast.makeText(this@YueSecureDnsActivity, getString(R.string.dns_test_fail), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (u.isNotEmpty()) {
                    YuePrefsClient.putString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_CUSTOM_URL, u)
                }
                if (enableSwitch.isChecked) YueDnsVpnService.ensureStartedIfForeground(this@YueSecureDnsActivity)
                Toast.makeText(this@YueSecureDnsActivity, getString(R.string.save), Toast.LENGTH_SHORT).show()
            }
        }
        body.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(this@YueSecureDnsActivity, 12f)
        })

        root.addView(YueTheme.createScrollView(this, body, maxWidthDp = 680f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val live = YueTheme.resolve(this, false, newConfig.uiMode)
        if (live != palette) recreate()
    }

    private fun onToggleDns(enabled: Boolean) {
        if (syncingSwitch) return
        if (!enabled) {
            YuePrefsClient.putBool(this, YuePrefsClient.KEY_DNS_ENABLED, false)
            YueDnsVpnService.stopCleanly(this)
            refreshStatusSoon()
            return
        }
        val provider = YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        if (provider == "custom") {
            val u = customUrlEt.text?.toString()?.trim().orEmpty()
            if (!isValidCustomDohUrl(u)) {
                syncingSwitch = true
                enableSwitch.isChecked = false
                syncingSwitch = false
                Toast.makeText(this, getString(R.string.dns_test_fail), Toast.LENGTH_SHORT).show()
                return
            }
            YuePrefsClient.putString(this, YuePrefsClient.KEY_DNS_CUSTOM_URL, u)
        }
        val strictHost = YueDnsVpnService.getStrictPrivateDnsHost(this)
        if (strictHost != null) {
            YueDialogs.showConfirm(
                ctx = this,
                title = getString(R.string.dns_private_conflict_title, strictHost),
                message = getString(R.string.dns_private_conflict_desc),
                positiveText = getString(R.string.dns_open_system_settings),
                negativeText = getString(R.string.dns_enable_anyway),
                iconPath = YueIcons.DNS,
                palette = palette,
                onPositive = {
                    enableSwitch.isChecked = false
                    openSystemPrivateDnsSettings()
                },
                onNegative = {
                    proceedEnableDnsVpn()
                },
                onCancel = {
                    enableSwitch.isChecked = false
                }
            )
            return
        }
        proceedEnableDnsVpn()
    }

    private fun proceedEnableDnsVpn() {
        val consent = try { VpnService.prepare(this) } catch (_: RuntimeException) { null }
        if (consent != null) {
            startActivityForResult(consent, REQ_VPN_CONSENT)
        } else {
            YuePrefsClient.putBool(this, YuePrefsClient.KEY_DNS_ENABLED, true)
            YueDnsVpnService.ensureStartedIfForeground(this)
            refreshStatusSoon()
        }
    }

    private fun openSystemPrivateDnsSettings() {
        for (action in listOf("android.settings.PRIVATE_DNS_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS)) {
            try {
                startActivity(Intent(action))
                return
            } catch (_: Exception) {
            }
        }
    }

    private lateinit var statusTv: android.widget.TextView
    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val statusTicker = object : Runnable {
        override fun run() {
            renderStatus()
            uiHandler.postDelayed(this, 1500L)
        }
    }

    override fun onResume() {
        super.onResume()
        val live = YueTheme.resolve(this, false)
        if (live != palette) {
            recreate()
            return
        }
        YueTheme.applySystemBars(this, palette)
        uiHandler.post(statusTicker)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(statusTicker)
        super.onPause()
    }

    private fun refreshStatusSoon() {
        renderStatus()
        uiHandler.postDelayed({ renderStatus() }, 200L)
        uiHandler.postDelayed({ renderStatus() }, 700L)
    }

    private fun renderStatus() {
        if (!::statusTv.isInitialized) return
        val enabled = YuePrefsClient.getBool(this, YuePrefsClient.KEY_DNS_ENABLED, false)
        if (::enableSwitch.isInitialized && enableSwitch.isChecked != enabled) {
            syncingSwitch = true
            enableSwitch.isChecked = enabled
            syncingSwitch = false
        }
        val running = YueDnsVpnService.RUNNING.get() && YueNative.nativeDnsIsTunnelRunning()
        if (YueDnsVpnService.RUNNING.get() && !running) {
            YueDnsVpnService.RUNNING.set(false)
        }
        val stats = try { YueNative.nativeDnsGetStats().split('\t') } catch (_: Throwable) { listOf("0", "0") }
        val ok = stats.getOrNull(0) ?: "0"
        val fail = stats.getOrNull(1) ?: "0"
        statusTv.text = when {
            !enabled -> getString(R.string.dns_status_off)
            running -> getString(R.string.dns_status_running, ok, fail)
            else -> getString(R.string.dns_status_failed)
        }
        statusTv.setTextColor(if (enabled && !running) palette.danger else palette.textSecondary)

        if (::privateDnsBanner.isInitialized) {
            val strictHost = YueDnsVpnService.getStrictPrivateDnsHost(this)
            if (strictHost != null) {
                privateDnsTitleTv.text = getString(R.string.dns_private_conflict_title, strictHost)
                privateDnsBanner.visibility = View.VISIBLE
            } else {
                privateDnsBanner.visibility = View.GONE
            }
        }
    }

    private fun runProviderTest() {
        val provider = YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        val custom = customUrlEt.text?.toString()?.trim() ?: ""
        Toast.makeText(this, getString(R.string.dns_testing), Toast.LENGTH_SHORT).show()
        Thread {
            val res = try { YueNative.nativeDnsTestProvider(provider, custom) } catch (_: Throwable) { "ERR" }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val msg = if (res.startsWith("OK\t")) {
                    getString(R.string.dns_test_ok, res.substringAfter('\t'))
                } else {
                    getString(R.string.dns_test_fail)
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VPN_CONSENT) {
            if (resultCode == RESULT_OK) {
                YuePrefsClient.putBool(this, YuePrefsClient.KEY_DNS_ENABLED, true)
                YueDnsVpnService.ensureStartedIfForeground(this)
                refreshStatusSoon()
            } else {
                YuePrefsClient.putBool(this, YuePrefsClient.KEY_DNS_ENABLED, false)
                enableSwitch.isChecked = false
            }
        }
    }

    companion object {
        private const val REQ_VPN_CONSENT = 4701
    }
}
