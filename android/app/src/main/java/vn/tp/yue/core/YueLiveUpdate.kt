package vn.tp.yue.core

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import vn.tp.yue.data.YuePrefsClient

/**
 * Android 16+ "Live Updates" (promoted ongoing notifications).
 *
 * This is the one public, vendor-neutral path onto the status-bar islands of current Android skins:
 * Pixel status chip, Samsung Now Bar (One UI 8+), OPPO / OnePlus / realme Fluid Cloud (ColorOS 16+),
 * vivo / iQOO Origin Island (OriginOS 6+), Xiaomi / Redmi / POCO Super Island (HyperOS 3.1+),
 * Honor Magic Capsule (MagicOS 10+), Motorola, Nothing and others that ship Android 16 or newer.
 *
 * The app compiles against API 35, so the API 36 pieces are reached through their stable public
 * contract: the `android.requestPromotedOngoing` extra (public constant since API 37) and
 * `Builder.setShortCriticalText` (public since API 36), invoked reflectively only on API 36+.
 * Older Android versions ignore the extra, so callers never need to branch.
 *
 * Media playback and Yue Voice reading go through MediaSession instead, which every vendor's
 * music capsule already understands on any Android version.
 */
object YueLiveUpdate {

    private const val API_BAKLAVA = 36
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    private const val ACTION_PROMOTION_SETTINGS = "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS"

    /** Whether this Android version has Live Updates at all. */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= API_BAKLAVA

    /** The user's in-app switch (Settings > Media > Status bar island). */
    fun isEnabled(ctx: Context): Boolean = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_LIVE_UPDATES, true)

    /**
     * Asks the system to promote [builder]'s notification to a Live Update with [chipText] as the
     * short status-bar chip (keep it to a few characters, e.g. "45%"). The notification must be
     * ongoing, have a title, and must not be colorized or use a custom view.
     */
    fun promote(ctx: Context, builder: Notification.Builder, chipText: String?) {
        if (!isSupported() || !isEnabled(ctx)) return
        builder.addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        if (!chipText.isNullOrBlank()) {
            try {
                Notification.Builder::class.java
                    .getMethod("setShortCriticalText", String::class.java)
                    .invoke(builder, chipText)
            } catch (_: ReflectiveOperationException) {
            } catch (_: RuntimeException) {
            }
        }
    }

    /**
     * System-level answer: true when the user (or the vendor default) allows this app's Live Updates.
     * Null when the platform has no Live Updates.
     */
    fun systemAllows(ctx: Context): Boolean? {
        if (!isSupported()) return null
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return null
        return try {
            NotificationManager::class.java.getMethod("canPostPromotedNotifications").invoke(nm) as? Boolean
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    /** Opens the system page where the user allows Live Updates for Yue (falls back to app notification settings). */
    fun openSystemSettings(ctx: Context) {
        val pkg = ctx.packageName
        val candidates = buildList {
            if (isSupported()) add(Intent(ACTION_PROMOTION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg))
            add(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg))
        }
        for (intent in candidates) {
            try {
                ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: RuntimeException) {
            }
        }
    }
}
