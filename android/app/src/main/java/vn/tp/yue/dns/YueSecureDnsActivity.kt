package vn.tp.yue.dns

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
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

    private val providers = listOf(
        "auto" to "Cloudflare (1.1.1.1)",
        "google" to "Google (8.8.8.8)",
        "adguard" to "AdGuard DNS",
        "quad9" to "Quad9 (9.9.9.9)",
        "opendns" to "OpenDNS",
        "cleanbrowsing" to "CleanBrowsing",
        "custom" to "Custom"
    )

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

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(canvasBg)
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 8f), YueTheme.dp(this@YueSecureDnsActivity, 8f),
                YueTheme.dp(this@YueSecureDnsActivity, 14f), YueTheme.dp(this@YueSecureDnsActivity, 8f))
        }
        topBar.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueSecureDnsActivity, YueIcons.BACK, palette.textPrimary, 20f))
            background = YueTheme.ripple(this@YueSecureDnsActivity, 0, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueSecureDnsActivity, 44f), YueTheme.dp(this@YueSecureDnsActivity, 44f))
            setOnClickListener { finish() }
        })
        topBar.addView(YueTheme.text(this, getString(R.string.secure_dns), 18f, palette.textPrimary, medium = true).apply {
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 8f), 0, 0, 0)
        })
        root.addView(topBar)
        root.addView(View(this).apply {
            setBackgroundColor(palette.divider)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        })

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = YueTheme.dp(this@YueSecureDnsActivity, 16f)
            setPadding(p, p, p, p)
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
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 18f, this@YueSecureDnsActivity)
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 14f), YueTheme.dp(this@YueSecureDnsActivity, 12f),
                YueTheme.dp(this@YueSecureDnsActivity, 14f), YueTheme.dp(this@YueSecureDnsActivity, 12f))
        }
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(YueTheme.text(this@YueSecureDnsActivity, getString(R.string.secure_dns), 15f, palette.textPrimary, medium = true))
            addView(YueTheme.text(this@YueSecureDnsActivity, getString(R.string.dns_foreground_note), 12f, palette.textSecondary))
        }
        toggleRow.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        enableSwitch = Switch(this).apply {
            isChecked = YuePrefsClient.getBool(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_ENABLED, false)
            setOnCheckedChangeListener { _, checked -> onToggleDns(checked) }
        }
        toggleRow.addView(enableSwitch)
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

        val curProvider = YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        val rg = RadioGroup(this).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueSecureDnsActivity)
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 12f), YueTheme.dp(this@YueSecureDnsActivity, 8f),
                YueTheme.dp(this@YueSecureDnsActivity, 12f), YueTheme.dp(this@YueSecureDnsActivity, 8f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(this@YueSecureDnsActivity, 12f)
                bottomMargin = YueTheme.dp(this@YueSecureDnsActivity, 12f)
            }
        }
        providers.forEachIndexed { idx, (key, label) ->
            val displayLabel = if (key == "custom") getString(R.string.dns_custom_url) else label
            val rb = RadioButton(this).apply {
                id = 5000 + idx
                text = displayLabel
                setTextColor(palette.textPrimary)
                isChecked = key == curProvider
                setPadding(YueTheme.dp(this@YueSecureDnsActivity, 8f), YueTheme.dp(this@YueSecureDnsActivity, 10f),
                    YueTheme.dp(this@YueSecureDnsActivity, 8f), YueTheme.dp(this@YueSecureDnsActivity, 10f))
            }
            rg.addView(rb)
        }
        rg.setOnCheckedChangeListener { _, checkedId ->
            val idx = checkedId - 5000
            if (idx in providers.indices) {
                val key = providers[idx].first
                YuePrefsClient.putString(this, YuePrefsClient.KEY_DNS_PROVIDER, key)
                customUrlEt.visibility = if (key == "custom") View.VISIBLE else View.GONE
                if (enableSwitch.isChecked) YueDnsVpnService.ensureStartedIfForeground(this)
            }
        }
        body.addView(rg)

        customUrlEt = EditText(this).apply {
            hint = getString(R.string.dns_custom_url)
            setText(YuePrefsClient.getString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_CUSTOM_URL, "https://doh.familyshield.opendns.com/dns-query"))
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            background = YueTheme.rounded(palette.surface, 12f, this@YueSecureDnsActivity, palette.divider, 1f)
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 12f), YueTheme.dp(this@YueSecureDnsActivity, 10f),
                YueTheme.dp(this@YueSecureDnsActivity, 12f), YueTheme.dp(this@YueSecureDnsActivity, 10f))
            isSingleLine = true
            visibility = if (curProvider == "custom") View.VISIBLE else View.GONE
        }
        body.addView(customUrlEt)

        val saveBtn = YueTheme.text(this, getString(R.string.save), 14f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueSecureDnsActivity, palette.accentSoft, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 12f), 0, YueTheme.dp(this@YueSecureDnsActivity, 12f))
            setOnClickListener {
                YuePrefsClient.putString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_CUSTOM_URL, customUrlEt.text?.toString()?.trim() ?: "")
                if (enableSwitch.isChecked) YueDnsVpnService.ensureStartedIfForeground(this@YueSecureDnsActivity)
                Toast.makeText(this@YueSecureDnsActivity, getString(R.string.save), Toast.LENGTH_SHORT).show()
            }
        }
        body.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(this@YueSecureDnsActivity, 12f)
        })

        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun onToggleDns(enabled: Boolean) {
        if (!enabled) {
            YuePrefsClient.putBool(this, YuePrefsClient.KEY_DNS_ENABLED, false)
            YueDnsVpnService.stopCleanly(this)
            refreshStatusSoon()
            return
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
        val running = YueDnsVpnService.RUNNING.get()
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
