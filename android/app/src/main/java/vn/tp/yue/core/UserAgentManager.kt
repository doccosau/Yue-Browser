package vn.tp.yue.core

import android.content.Context
import android.webkit.WebSettings
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative

/**
 * Via-style User-Agent manager supporting Global presets, Custom UA strings,
 * and Per-Site overrides stored in SQLite (synchronized across `:incognito`).
 */
object UserAgentManager {
    const val PRESET_DEFAULT = "default"
    const val PRESET_DESKTOP = "desktop"
    const val PRESET_IPHONE = "iphone"
    const val PRESET_ANDROID_RAW = "android"
    const val PRESET_CUSTOM = "custom"

    const val UA_DESKTOP =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36"
    const val UA_IPHONE =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1"

    @Volatile
    private var cachedCleanMobileUa: String? = null

    @Volatile
    var incognitoPreset: String? = null

    @Volatile
    var incognitoCustomUa: String? = null

    fun cleanMobileUserAgent(ctx: Context): String {
        cachedCleanMobileUa?.let { return it }
        val raw = try {
            WebSettings.getDefaultUserAgent(ctx)
        } catch (_: RuntimeException) {
            "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
        }
        var clean = raw
            .replace(Regex(";\\s*wv\\b"), "")
            .replace(Regex("Version/\\d+\\.\\d+\\s*"), "")
            .replace("  ", " ")
            .trim()
        if (!clean.contains("Mobile", ignoreCase = true) && clean.contains("Safari/")) {
            clean = clean.replace("Safari/", "Mobile Safari/")
        }
        cachedCleanMobileUa = clean
        return clean
    }

    fun rawAndroidUserAgent(ctx: Context): String = try {
        WebSettings.getDefaultUserAgent(ctx)
    } catch (_: RuntimeException) {
        cleanMobileUserAgent(ctx)
    }

    /**
     * Resolves the effective User-Agent string for a tab + target URL:
     * 1. Tab desktop-mode override -> Desktop UA
     * 2. Per-site UA override (from SQLite `site_settings`)
     * 3. Global UA preset / custom UA
     */
    fun resolveFor(ctx: Context, url: String, tabDesktopMode: Boolean): String {
        if (tabDesktopMode) return UA_DESKTOP
        val host = YueNative.nativeExtractHost(url)
        if (host.isNotEmpty()) {
            val siteUa = YuePrefsClient.getSiteSetting(ctx, host).customUa.trim()
            if (siteUa.isNotEmpty()) {
                return resolvePresetOrLiteral(ctx, siteUa)
            }
        }
        val globalPreset = if (vn.tp.yue.YueApp.isIncognitoProcess && !incognitoPreset.isNullOrEmpty()) {
            incognitoPreset!!
        } else {
            YuePrefsClient.getString(ctx, YuePrefsClient.KEY_UA_PRESET, PRESET_DEFAULT)
        }
        if (globalPreset == PRESET_CUSTOM) {
            val custom = if (vn.tp.yue.YueApp.isIncognitoProcess && !incognitoCustomUa.isNullOrEmpty()) {
                incognitoCustomUa!!.trim()
            } else {
                YuePrefsClient.getString(ctx, YuePrefsClient.KEY_UA_CUSTOM, "").trim()
            }
            if (custom.isNotEmpty()) return custom
        }
        return resolvePresetOrLiteral(ctx, globalPreset)
    }

    private fun resolvePresetOrLiteral(ctx: Context, value: String): String = when (value) {
        PRESET_DEFAULT, "" -> cleanMobileUserAgent(ctx)
        PRESET_DESKTOP -> UA_DESKTOP
        PRESET_IPHONE -> UA_IPHONE
        PRESET_ANDROID_RAW -> rawAndroidUserAgent(ctx)
        else -> value
    }
}
