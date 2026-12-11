package vn.tp.yue.dns

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import vn.tp.yue.YueApp
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import java.net.Inet6Address
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dual-stack IPv4 + conditional IPv6 Split-Tunnel Secure DNS VPN backed by Rust `libyue_core.so`:
 * - Routes ONLY virtual DNS endpoints (`10.215.173.2/32`, plus `fd00:7975:65::2/128` when active network has IPv6)
 * - Tracks the active physical Network via `setUnderlyingNetworks` (never hijacks general traffic)
 * - Leaves UID range unrestricted so Android `netd` & `NetworkMonitor` can reach virtual DNS cleanly without triggering "Private DNS cannot access network"
 * - Uses `stopService()` cleanly when Yue leaves foreground (Android 12-15 compliant)
 */
class YueDnsVpnService : VpnService() {

    private var tunPfd: ParcelFileDescriptor? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var captivePaused: Boolean = false

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP ||
            !YuePrefsClient.getBool(this, YuePrefsClient.KEY_DNS_ENABLED, false) ||
            !YueApp.isAnyProcessForeground(applicationContext)
        ) {
            disconnectNow()
            return START_NOT_STICKY
        }
        startTunnel()
        return START_NOT_STICKY
    }

    private fun startTunnel() {
        teardown()
        val provider = YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        val customUrl = YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_CUSTOM_URL, "")
        val physNet = findActivePhysicalNetwork(this)
        if (physNet != null && isCaptivePortalNetwork(this, physNet)) {
            captivePaused = true
            registerNetworkCallback()
            return
        }
        captivePaused = false
        val hasIpv6 = hasGlobalIpv6(this, physNet)

        val pfd = establishTunnel(provider, physNet, dualStack = hasIpv6)
            ?: (if (hasIpv6) establishTunnel(provider, physNet, dualStack = false) else null)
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

    private fun establishTunnel(provider: String, physNet: Network?, dualStack: Boolean): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession("Yue Secure DNS ($provider)")
            .setMtu(4096)
            .addAddress("10.215.173.1", 30)
            .addDnsServer("10.215.173.2")
            .addRoute("10.215.173.2", 32)
            .setBlocking(true)
        if (Build.VERSION.SDK_INT >= 22 && physNet != null) {
            builder.setUnderlyingNetworks(arrayOf(physNet))
        }
        if (Build.VERSION.SDK_INT >= 29) {
            builder.setMetered(false)
        }
        if (dualStack) {
            builder
                .addAddress("fd00:7975:65::1", 126)
                .addDnsServer("fd00:7975:65::2")
                .addRoute("fd00:7975:65::2", 128)
        }
        return try {
            builder.establish()
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        unregisterNetworkCallback()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (isVpnTransport(cm, network)) return
                if (isCaptivePortalNetwork(this@YueDnsVpnService, network)) {
                    captivePaused = true
                    teardown(keepNetworkWatch = true)
                    return
                }
                if (captivePaused) {
                    captivePaused = false
                    startTunnel()
                    return
                }
                if (Build.VERSION.SDK_INT >= 22) {
                    try {
                        setUnderlyingNetworks(arrayOf(network))
                    } catch (_: Exception) {
                    }
                }
                YueNative.nativeDnsNotifyNetworkChanged()
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
                val isPortal = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
                if (isPortal) {
                    captivePaused = true
                    teardown(keepNetworkWatch = true)
                    return
                }
                if (captivePaused && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    captivePaused = false
                    startTunnel()
                    return
                }
                if (Build.VERSION.SDK_INT >= 22) {
                    try {
                        setUnderlyingNetworks(arrayOf(network))
                    } catch (_: Exception) {
                    }
                }
            }

            override fun onLost(network: Network) {
                if (isVpnTransport(cm, network)) return
                val next = findActivePhysicalNetwork(this@YueDnsVpnService)
                if (Build.VERSION.SDK_INT >= 22) {
                    try {
                        setUnderlyingNetworks(next?.let { arrayOf(it) })
                    } catch (_: Exception) {
                    }
                }
                YueNative.nativeDnsNotifyNetworkChanged()
            }
        }
        networkCallback = cb
        try {
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, cb)
        } catch (_: RuntimeException) {
        }
    }

    private fun isVpnTransport(cm: ConnectivityManager, network: Network): Boolean {
        return try {
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        } catch (_: Exception) {
            false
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

    @Synchronized
    private fun teardown(keepNetworkWatch: Boolean = false) {
        RUNNING.set(false)
        if (!keepNetworkWatch) {
            unregisterNetworkCallback()
        }
        if (Build.VERSION.SDK_INT >= 22) {
            try {
                setUnderlyingNetworks(null)
            } catch (_: Exception) {
            }
        }
        YueNative.nativeDnsStopTunnel()
        try {
            tunPfd?.close()
        } catch (_: Exception) {
        }
        tunPfd = null
    }

    fun disconnectNow() {
        teardown()
        stopSelf()
    }

    override fun onRevoke() {
        YuePrefsClient.putBool(this, YuePrefsClient.KEY_DNS_ENABLED, false)
        disconnectNow()
        super.onRevoke()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        disconnectNow()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        teardown()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "vn.tp.yue.dns.ACTION_STOP"
        val RUNNING = AtomicBoolean(false)

        @Volatile
        private var activeInstance: YueDnsVpnService? = null

        fun findActivePhysicalNetwork(ctx: Context): Network? {
            val cm = ctx.getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
            val active = if (Build.VERSION.SDK_INT >= 23) cm.activeNetwork else null
            if (active != null) {
                val caps = cm.getNetworkCapabilities(active)
                if (caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
                ) {
                    return active
                }
            }
            @Suppress("DEPRECATION")
            return cm.allNetworks.firstOrNull { net ->
                val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
            } ?: cm.allNetworks.firstOrNull { net ->
                val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        }

        fun isCaptivePortalNetwork(ctx: Context, network: Network): Boolean {
            val cm = ctx.getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            return try {
                cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
            } catch (_: Exception) {
                false
            }
        }

        private fun hasGlobalIpv6(ctx: Context, network: Network?): Boolean {
            if (network == null) return false
            val cm = ctx.getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val lp = try {
                cm.getLinkProperties(network)
            } catch (_: Exception) {
                null
            } ?: return false
            return lp.linkAddresses.any { la ->
                val addr = la.address
                addr is Inet6Address && !addr.isLinkLocalAddress && !addr.isLoopbackAddress
            }
        }

        fun getStrictPrivateDnsHost(ctx: Context): String? {
            if (Build.VERSION.SDK_INT < 28) return null
            val cm = ctx.getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
            val net = findActivePhysicalNetwork(ctx) ?: return null
            val lp = try {
                cm.getLinkProperties(net)
            } catch (_: Exception) {
                null
            } ?: return null
            return if (lp.isPrivateDnsActive && !lp.privateDnsServerName.isNullOrEmpty()) {
                lp.privateDnsServerName
            } else {
                null
            }
        }

        fun isPermissionGranted(ctx: Context): Boolean = try {
            prepare(ctx) == null
        } catch (_: RuntimeException) {
            false
        }

        fun ensureStartedIfForeground(ctx: Context) {
            if (!YueApp.isAnyProcessForeground(ctx)) return
            if (!YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_DNS_ENABLED, false)) return
            if (!isPermissionGranted(ctx)) return
            try {
                ctx.startService(Intent(ctx, YueDnsVpnService::class.java))
            } catch (_: RuntimeException) {
            }
        }

        /**
         * Immediately tears down the VPN interface (`tun0`) even when Android's `system_server`
         * holds an active `BIND_VPN_SERVICE` binding (`stopService` alone does not trigger `onDestroy`).
         */
        fun stopCleanly(ctx: Context) {
            activeInstance?.disconnectNow()
            if (YueApp.isAnyProcessForeground(ctx)) {
                try {
                    ctx.startService(Intent(ctx, YueDnsVpnService::class.java).setAction(ACTION_STOP))
                } catch (_: RuntimeException) {
                }
            }
            try {
                ctx.stopService(Intent(ctx, YueDnsVpnService::class.java))
            } catch (_: RuntimeException) {
            }
        }
    }
}
