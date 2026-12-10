package vn.tp.yue.dns

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.VpnService
import android.os.ParcelFileDescriptor
import vn.tp.yue.YueApp
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dual-stack IPv4 + IPv6 Per-App Split-Tunnel Secure DNS VPN backed by Rust `libyue_core.so`:
 * - Routes ONLY virtual DNS endpoints (`10.215.173.2/32` and `fd00:7975:65::2/128`) for `vn.tp.yue`
 * - Uses `stopService()` (NEVER background `startService(ACTION_STOP)`) for Android 12-15 compliance
 * - Flushes Rust TLS pool automatically on Wi-Fi <-> Cellular transitions via NetworkCallback
 */
class YueDnsVpnService : VpnService() {

    private var tunPfd: ParcelFileDescriptor? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!YuePrefsClient.getBool(this, YuePrefsClient.KEY_DNS_ENABLED, false) || !YueApp.isAnyProcessForeground()) {
            teardown()
            stopSelf()
            return START_NOT_STICKY
        }
        startTunnel()
        return START_NOT_STICKY
    }

    private fun startTunnel() {
        teardown()
        val provider = YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        val customUrl = YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_CUSTOM_URL, "")

        val pfd = establishTunnel(provider, dualStack = true)
            ?: establishTunnel(provider, dualStack = false)
            ?: run {
                stopSelf()
                return
            }

        tunPfd = pfd
        val started = YueNative.nativeDnsStartTunnel(pfd.fd, provider, customUrl, this)
        if (!started) {
            teardown()
            stopSelf()
            return
        }
        RUNNING.set(true)
        registerNetworkCallback()
    }

    private fun establishTunnel(provider: String, dualStack: Boolean): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession("Yue Secure DNS ($provider)")
            .setMtu(4096)
            .addAddress("10.215.173.1", 30)
            .addDnsServer("10.215.173.2")
            .addRoute("10.215.173.2", 32)
            .setBlocking(true)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            builder.setMetered(false)
        }
        if (dualStack) {
            builder
                .addAddress("fd00:7975:65::1", 126)
                .addDnsServer("fd00:7975:65::2")
                .addRoute("fd00:7975:65::2", 128)
        }
        try {
            builder.addAllowedApplication(packageName)
        } catch (_: Exception) {
        }
        return try {
            builder.establish()
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                YueNative.nativeDnsNotifyNetworkChanged()
            }
            override fun onLost(network: Network) {
                YueNative.nativeDnsNotifyNetworkChanged()
            }
        }
        networkCallback = cb
        try {
            cm.registerDefaultNetworkCallback(cb)
        } catch (_: RuntimeException) {
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            cm.unregisterNetworkCallback(cb)
        } catch (_: RuntimeException) {
        }
    }

    private fun teardown() {
        RUNNING.set(false)
        unregisterNetworkCallback()
        YueNative.nativeDnsStopTunnel()
        try {
            tunPfd?.close()
        } catch (_: Exception) {
        }
        tunPfd = null
    }

    override fun onRevoke() {
        teardown()
        stopSelf()
        super.onRevoke()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        teardown()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    companion object {
        val RUNNING = AtomicBoolean(false)

        fun isPermissionGranted(ctx: Context): Boolean = try {
            prepare(ctx) == null
        } catch (_: RuntimeException) {
            false
        }

        fun ensureStartedIfForeground(ctx: Context) {
            if (!YueApp.isAnyProcessForeground()) return
            if (!YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_DNS_ENABLED, false)) return
            if (!isPermissionGranted(ctx)) return
            try {
                ctx.startService(Intent(ctx, YueDnsVpnService::class.java))
            } catch (_: RuntimeException) {
            }
        }

        /** Uses `ctx.stopService()` — 100% exempt from Android 12-15 background start restrictions! */
        fun stopCleanly(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, YueDnsVpnService::class.java))
            } catch (_: RuntimeException) {
            }
        }
    }
}
