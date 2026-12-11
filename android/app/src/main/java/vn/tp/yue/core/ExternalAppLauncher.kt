package vn.tp.yue.core

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative

/**
 * Via-style safe App Link & External Deep-Link launcher (Android 7 - Android 15 / MagicOS 11):
 * - Supports 3 user policies: Ask (default), Always, Never + per-site allowlist.
 * - Blocks ad-iframe hijacks (strict main-frame requirement); uses confirmation prompt when gesture
 *   is lost across async JS redirects (e.g. YouTube mobile's "Open App" button).
 * - Never drops valid deep-links due to Android 11+ Package Visibility (calls startActivity directly
 *   and gracefully falls back to `browser_fallback_url` only on genuine ActivityNotFoundException).
 * - Hardens `intent://` parsing (strips component/selector/URI grant flags, blocks self-targeting & file:/content:).
 */
object ExternalAppLauncher {
    const val POLICY_ASK = 0
    const val POLICY_ALWAYS = 1
    const val POLICY_NEVER = 2

    private val BLOCKED_SCHEMES = setOf("file", "content", "android-app", "javascript", "data", "blob", "yue")
    @Volatile
    private var bypassedHttpUrl: String? = null

    /**
     * Handles an `https://` or `http://` link that might belong to a native app installed on the device
     * (Shopee, YouTube, TikTok, Facebook, Zalo, MoMo, banking apps, etc.).
     */
    fun maybeHandleHttpAppLink(
        activity: Activity,
        url: String,
        sourceHost: String,
        isMainFrame: Boolean,
        hasGesture: Boolean,
        isIncognito: Boolean = false,
        onStayInBrowser: () -> Unit = {},
        onWillLaunchExternal: () -> Unit = {},
        palette: vn.tp.yue.ui.YueTheme.Palette = vn.tp.yue.ui.YueTheme.resolve(activity, isIncognito)
    ): Boolean {
        if (bypassedHttpUrl == url) {
            bypassedHttpUrl = null
            return false
        }
        if (!isMainFrame || !hasGesture) return false
        val targetHost = YueNative.nativeExtractHost(url)
        // Stay inside browser when navigating within the exact same host (unless user taps explicit Open-in-App)
        if (targetHost.isEmpty() || targetHost.equals(sourceHost, ignoreCase = true)) return false

        val policy = resolveEffectivePolicy(activity, sourceHost)
        if (policy == POLICY_NEVER) return false

        if (policy == POLICY_ALWAYS) {
            val launched = openUrlInNativeApp(activity, url)
            if (launched) onWillLaunchExternal()
            return launched
        }
        val resolved = resolveNonBrowserAppLabel(activity, url) ?: return false
        showAskPrompt(
            activity = activity,
            appName = resolved,
            sourceHost = sourceHost,
            isIncognito = isIncognito,
            palette = palette,
            onOpen = {
                if (openUrlInNativeApp(activity, url)) {
                    onWillLaunchExternal()
                } else {
                    bypassedHttpUrl = url
                    onStayInBrowser()
                }
            },
            onStay = {
                bypassedHttpUrl = url
                onStayInBrowser()
            }
        )
        return true
    }

    /**
     * Directly opens any current HTTP(S) page URL in a matching native app installed on the device
     * (e.g. jump from m.youtube.com straight into YouTube / ReVanced / Morphe, Shopee, TikTok, etc.).
     */
    fun openUrlInNativeApp(activity: Activity, url: String): Boolean {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        // 1. Prefer resolved non-browser native handler (supports ReVanced/Morphe, NewPipe, Shopee, Zalo, etc.)
        val candidates = resolveNonBrowserCandidates(activity, url)
        for (cand in candidates) {
            val pkg = cand.activityInfo?.packageName ?: continue
            val targeted = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage(pkg)
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryLaunchSafe(activity, targeted)) return true
        }
        // 2. Ask Android 11+ directly for a non-browser App Link handler
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 30) {
                addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
            }
        }
        if (tryLaunchSafe(activity, intent)) return true
        // 3. Direct package fallback for OEMs without verified App Links
        val lower = url.lowercase()
        val fallbackPkgs = when {
            lower.contains("youtube.com/") || lower.contains("youtu.be/") -> listOf(
                "com.google.android.youtube",
                "app.revanced.android.youtube",
                "app.morphe.android.youtube"
            )
            lower.contains("nhacquan.io.vn") -> listOf(
                "vn.io.nhacquan",
                "vn.io.nhacquan.debug"
            )
            lower.contains("shopee.vn/") -> listOf("com.shopee.vn")
            lower.contains("tiktok.com/") -> listOf("com.ss.android.ugc.trill", "com.zhiliaoapp.musically")
            lower.contains("zalo.me/") -> listOf("com.zing.zalo")
            lower.contains("facebook.com/") || lower.contains("fb.com/") -> listOf("com.facebook.katana")
            lower.contains("t.me/") -> listOf("org.telegram.messenger")
            else -> emptyList()
        }
        for (pkg in fallbackPkgs) {
            val directIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryLaunchSafe(activity, directIntent)) return true
        }
        return false
    }

    /**
     * Handles non-HTTP(S) deep-link schemes (`intent://`, `vnd.youtube://`, `tel:`, `mailto:`, `market://`,
     * `zalo://`, `momo://`, `shopee://`, `fb://`, banking apps, etc.).
     * Returns true because WebView cannot render external schemes.
     */
    fun handleExternalScheme(
        activity: Activity,
        uriStr: String,
        sourceHost: String,
        isMainFrame: Boolean,
        hasGesture: Boolean,
        isIncognito: Boolean = false,
        onFallbackUrl: (String) -> Unit,
        onWillLaunchExternal: () -> Unit = {},
        palette: vn.tp.yue.ui.YueTheme.Palette = vn.tp.yue.ui.YueTheme.resolve(activity, isIncognito)
    ): Boolean {
        val scheme = Uri.parse(uriStr).scheme?.lowercase() ?: return true
        if (scheme in BLOCKED_SCHEMES) return true
        // Strictly block silent background ad-iframe hijacks; allow main-frame JS redirects (e.g. YouTube Open App)
        if (!isMainFrame) return true

        val policy = resolveEffectivePolicy(activity, sourceHost)
        val fallbackUrl = if (scheme == "intent") YueNative.nativeExtractIntentFallbackUrl(uriStr) else ""

        if (policy == POLICY_NEVER) {
            if (fallbackUrl.isNotEmpty()) onFallbackUrl(fallbackUrl)
            return true
        }

        val targetIntent = if (scheme == "intent") {
            parseHardenedIntentUri(activity, uriStr)
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        if (targetIntent == null) {
            if (fallbackUrl.isNotEmpty()) onFallbackUrl(fallbackUrl)
            return true
        }

        // CRITICAL for Android 11-15 Package Visibility:
        // Never abort just because pm.resolveActivity() returns null! Many installed apps (YouTube vnd.youtube://,
        // banking apps, Zalo, Shopee, MoMo) are hidden from queryIntentActivities without QUERY_ALL_PACKAGES,
        // yet startActivity() launches them cleanly and throws ActivityNotFoundException only if truly uninstalled.
        val resolvedLabel = resolveIntentLabel(activity, targetIntent)
        val displayLabel = resolvedLabel ?: deriveFriendlyAppName(activity, targetIntent, scheme)

        val executeLaunch = {
            if (tryLaunchWithPackageFallback(activity, targetIntent)) {
                onWillLaunchExternal()
            } else if (fallbackUrl.isNotEmpty()) {
                onFallbackUrl(fallbackUrl)
            } else {
                Toast.makeText(activity, activity.getString(R.string.ext_app_not_found), Toast.LENGTH_SHORT).show()
            }
        }

        // Require explicit user confirmation whenever gesture was async/missing (prevents silent hijacks)
        if (policy == POLICY_ALWAYS && hasGesture) {
            executeLaunch()
            return true
        }

        showAskPrompt(
            activity = activity,
            appName = displayLabel,
            sourceHost = sourceHost,
            isIncognito = isIncognito,
            palette = palette,
            onOpen = executeLaunch,
            onStay = {}
        )
        return true
    }

    private fun deriveFriendlyAppName(ctx: Context, intent: Intent, scheme: String): String {
        val pkg = intent.`package`?.lowercase() ?: ""
        return when {
            pkg == "com.google.android.youtube" || scheme == "vnd.youtube" || scheme == "youtube" -> "YouTube"
            pkg == "vn.io.nhacquan" || pkg == "vn.io.nhacquan.debug" -> "Tịch Phong Nhạc Quán"
            pkg.contains("facebook") || scheme == "fb" || scheme == "fb-messenger" -> "Facebook"
            pkg.contains("zing.zalo") || scheme == "zalo" -> "Zalo"
            pkg.contains("shopee") || scheme.startsWith("shopee") -> "Shopee"
            pkg.contains("mservice.momotransfer") || scheme == "momo" -> "MoMo"
            pkg.contains("zhiliaoapp") || pkg.contains("trill") || scheme.startsWith("snssdk") || scheme == "tiktok" -> "TikTok"
            pkg.contains("telegram") || scheme == "tg" -> "Telegram"
            scheme == "market" -> "Google Play"
            scheme == "tel" -> ctx.getString(R.string.ext_app_phone)
            scheme == "mailto" -> "Email"
            pkg.isNotEmpty() -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            else -> scheme.uppercase()
        }
    }

    private fun parseHardenedIntentUri(activity: Activity, uriStr: String): Intent? {
        val parsed = try {
            Intent.parseUri(uriStr, Intent.URI_INTENT_SCHEME)
        } catch (_: Exception) {
            return null
        }
        // Strip dangerous targeting/grant fields
        parsed.component = null
        parsed.selector = null
        parsed.flags = parsed.flags and
            (Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION).inv()

        val action = parsed.action
        if (action != null && action != Intent.ACTION_VIEW) {
            return null
        }
        parsed.action = Intent.ACTION_VIEW
        parsed.addCategory(Intent.CATEGORY_BROWSABLE)
        parsed.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        if (parsed.`package` == activity.packageName) {
            return null
        }
        val dataScheme = parsed.data?.scheme?.lowercase()
        if (dataScheme != null && dataScheme in BLOCKED_SCHEMES) {
            return null
        }
        return parsed
    }

    private fun resolveEffectivePolicy(activity: Activity, sourceHost: String): Int {
        if (sourceHost.isNotEmpty()) {
            val sitePolicy = YuePrefsClient.getSiteSetting(activity, sourceHost).allowExternalApp
            if (sitePolicy == 1) return POLICY_ALWAYS
            if (sitePolicy == 2) return POLICY_NEVER
        }
        return YuePrefsClient.getInt(activity, YuePrefsClient.KEY_EXTERNAL_APP_POLICY, POLICY_ASK)
    }

    private fun resolveNonBrowserCandidates(activity: Activity, url: String): List<android.content.pm.ResolveInfo> {
        val pm = activity.packageManager
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val browserProbe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val browserPkgs = pm.queryIntentActivities(browserProbe, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }
            .toSet()
        return pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.packageName != activity.packageName && it.activityInfo.packageName !in browserPkgs }
    }

    private fun resolveNonBrowserAppLabel(activity: Activity, url: String): String? {
        val pm = activity.packageManager
        val first = resolveNonBrowserCandidates(activity, url).firstOrNull() ?: return null
        return first.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: first.activityInfo.packageName
    }

    private fun resolveIntentLabel(activity: Activity, intent: Intent): String? {
        val pm = activity.packageManager
        val info = try {
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        } catch (_: Exception) {
            null
        }
        if (info != null && info.activityInfo.packageName != activity.packageName) {
            return info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: info.activityInfo.packageName
        }
        // Fallback when intent pinned a stock package (e.g. com.google.android.youtube) that was replaced
        // by an alternative client (ReVanced / Morphe / NewPipe) handling the exact same URI!
        val data = intent.data ?: return null
        if (intent.`package` != null) {
            val dataStr = data.toString()
            val scheme = data.scheme?.lowercase()
            if (scheme == "http" || scheme == "https") {
                return resolveNonBrowserAppLabel(activity, dataStr)
            }
            val unpinned = Intent(Intent.ACTION_VIEW, data).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            val alt = try {
                pm.resolveActivity(unpinned, PackageManager.MATCH_DEFAULT_ONLY)
            } catch (_: Exception) {
                null
            }
            if (alt != null && alt.activityInfo.packageName != activity.packageName) {
                return alt.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: alt.activityInfo.packageName
            }
        }
        return null
    }

    /**
     * Launches an external deep-link intent. If the intent pinned a stock package (e.g. `com.google.android.youtube`)
     * that is not installed on the device (e.g. user runs YouTube ReVanced/Morphe), strips the pinned package
     * and hands the URI to the installed non-browser native handler cleanly.
     */
    private fun tryLaunchWithPackageFallback(activity: Activity, intent: Intent): Boolean {
        if (tryLaunchSafe(activity, intent)) return true
        val data = intent.data ?: return false
        if (intent.`package` == null) return false
        val scheme = data.scheme?.lowercase()
        if (scheme == "http" || scheme == "https") {
            return openUrlInNativeApp(activity, data.toString())
        }
        val unpinned = Intent(Intent.ACTION_VIEW, data).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryLaunchSafe(activity, unpinned)
    }

    private fun tryLaunchSafe(activity: Activity, intent: Intent): Boolean {
        return try {
            activity.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun showAskPrompt(
        activity: Activity,
        appName: String,
        sourceHost: String,
        isIncognito: Boolean = false,
        palette: vn.tp.yue.ui.YueTheme.Palette = vn.tp.yue.ui.YueTheme.resolve(activity, isIncognito),
        onOpen: () -> Unit,
        onStay: () -> Unit = {}
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val allowPersistSite = !isIncognito && sourceHost.isNotEmpty()
        vn.tp.yue.ui.YueDialogs.showConfirm(
            ctx = activity,
            title = activity.getString(R.string.external_apps),
            message = activity.getString(R.string.ext_app_prompt, appName),
            positiveText = activity.getString(R.string.open),
            negativeText = activity.getString(R.string.stay_here),
            neutralText = if (allowPersistSite) activity.getString(R.string.always_allow_site) else null,
            onNeutral = if (allowPersistSite) {
                {
                    YuePrefsClient.setSiteExternalAppPolicy(activity, sourceHost, 1)
                    onOpen()
                }
            } else null,
            iconPath = vn.tp.yue.ui.YueIcons.EXTERNAL,
            palette = palette,
            onPositive = onOpen,
            onNegative = onStay,
            onCancel = onStay
        )
    }
}
