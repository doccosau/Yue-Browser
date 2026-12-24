package vn.tp.yue.core

import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import java.util.concurrent.Executors
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative

/**
 * Opens sites the network operator blocks.
 *
 * Only the sites found to be blocked go through a proxy on this device (`net_bypass.rs`), which looks up
 * the real address over DNS-over-HTTPS and splits the TLS greeting. Pages stay encrypted end to end and
 * every other site connects directly. Nothing is turned on before the person agrees once.
 */
object YueNetBypass {
    const val STATE_ASK = 0
    const val STATE_ON = 1
    const val STATE_OFF = 2

    private const val MAX_HOSTS = 200
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val worker = Executors.newFixedThreadPool(2) { r -> Thread(r, "YueNetBypass").apply { isDaemon = true } }

    /** ".site.com" covers the site and everything below it, "cdn.net" only that host. */
    private val hosts = LinkedHashSet<String>()
    private val pending = HashSet<String>()

    @Volatile
    private var port = 0
    private var applied = ""
    private var remember = true

    fun state(ctx: Context): Int = YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_ISP_BYPASS, STATE_ASK)

    fun setState(ctx: Context, value: Int) {
        YuePrefsClient.putInt(ctx, YuePrefsClient.KEY_ISP_BYPASS, value)
        sync(ctx)
    }

    /** The WebView can send chosen sites through a proxy (Android System WebView from 2022 on). */
    fun isSupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE_REVERSE_BYPASS)

    /** Brings the proxy in line with the settings. Cheap when nothing changed. Incognito keeps its own sites in memory. */
    fun sync(ctx: Context, incognito: Boolean = !remember, onReady: (() -> Unit)? = null) {
        remember = !incognito
        val on = state(ctx) == STATE_ON
        val list = synchronized(hosts) {
            hosts += YuePrefsClient.getString(ctx, YuePrefsClient.KEY_ISP_BYPASS_HOSTS, "").split('\n').filter { it.isNotBlank() }
            if (on) hosts.toList() else emptyList()
        }
        val provider = if (YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_DNS_ENABLED, false)) {
            YuePrefsClient.getString(ctx, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        } else "auto"
        val custom = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_DNS_CUSTOM_URL, "")
        val key = if (list.isEmpty()) "" else provider + '\n' + custom + '\n' + list.joinToString("\n")
        if (key == applied || (key.isNotEmpty() && !isSupported())) {
            onReady?.invoke()
            return
        }
        applied = key
        val done = Runnable { onReady?.invoke() }
        runCatching {
            if (list.isEmpty()) {
                port = 0
                if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                    ProxyController.getInstance().clearProxyOverride({ main.post(it) }, done)
                } else done.run()
                return
            }
            val p = YueNative.nativeBypassStart(provider, custom, list.joinToString("\n"))
            if (p <= 0) error("no port")
            val config = ProxyConfig.Builder().addProxyRule("http://127.0.0.1:$p").setReverseBypassEnabled(true)
            for (h in list) {
                config.addBypassRule(h.removePrefix("."))
                if (h.startsWith(".")) config.addBypassRule("*$h")
            }
            ProxyController.getInstance().setProxyOverride(config.build(), { main.post(it) }, done)
            port = p
        }.onFailure {
            applied = ""
            port = 0
            done.run()
        }
    }

    fun covers(host: String): Boolean = synchronized(hosts) { matches(host, hosts) }

    internal fun matches(host: String, set: Set<String>): Boolean {
        val h = host.lowercase()
        if (h.isEmpty()) return false
        if (h in set || ".$h" in set) return true
        var i = h.indexOf('.')
        while (i >= 0) {
            if (h.substring(i) in set) return true
            i = h.indexOf('.', i + 1)
        }
        return false
    }

    /** Remembers [host] as blocked; [wholeSite] for the page itself, false for a host the page loads from. */
    fun add(ctx: Context, host: String, wholeSite: Boolean, onReady: () -> Unit) {
        val entry = if (wholeSite) "." + YuePlayerGuard.siteOf(host) else host.lowercase()
        val saved = synchronized(hosts) {
            hosts += entry
            while (hosts.size > MAX_HOSTS) hosts.remove(hosts.first())
            hosts.joinToString("\n")
        }
        if (remember) YuePrefsClient.putString(ctx, YuePrefsClient.KEY_ISP_BYPASS_HOSTS, saved)
        sync(ctx, onReady = onReady)
    }

    fun rememberedSites(ctx: Context): List<String> =
        YuePrefsClient.getString(ctx, YuePrefsClient.KEY_ISP_BYPASS_HOSTS, "").split('\n').filter { it.isNotBlank() }

    /** Removes a single remembered site/host entry and updates the active proxy override. */
    fun remove(ctx: Context, entry: String) {
        val target = entry.trim().lowercase()
        val saved = synchronized(hosts) {
            hosts.remove(target)
            hosts.joinToString("\n")
        }
        if (remember) YuePrefsClient.putString(ctx, YuePrefsClient.KEY_ISP_BYPASS_HOSTS, saved)
        main.post { sync(ctx) }
    }

    /** Normalizes a user-typed domain or URL into a clean public hostname, or null if invalid. */
    internal fun normalizeManualHost(raw: String): String? {
        var s = raw.trim().lowercase()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        val schemeIdx = s.indexOf("://")
        if (schemeIdx >= 0) s = s.substring(schemeIdx + 3)
        s = s.substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        if (s.startsWith("[") || s.contains(':')) {
            val hostPart = if (s.startsWith("[")) return null else s.substringBefore(':')
            s = hostPart
        }
        s = s.removePrefix("*.").removePrefix(".").trimEnd('.')
        if (s.isEmpty() || '.' !in s || s == "localhost") return null
        if (s.all { it.isDigit() || it == '.' }) return null
        val labelRe = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")
        if (s.split('.').any { !labelRe.matches(it) }) return null
        return s
    }

    fun forgetSites(ctx: Context) {
        synchronized(hosts) { hosts.clear() }
        YuePrefsClient.putString(ctx, YuePrefsClient.KEY_ISP_BYPASS_HOSTS, "")
        main.post { sync(ctx) }
    }

    /** A failure that a block could explain, on a name that can be blocked, while there is a network. */
    fun worthChecking(ctx: Context, host: String, errorCode: Int): Boolean {
        if (host.isEmpty() || '.' !in host || state(ctx) == STATE_OFF) return false
        if (errorCode !in CONNECT_ERRORS || YueNative.nativeIsLoopbackOrPrivate("https://$host/")) return false
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return cm.activeNetwork != null
    }

    /** Whether the operator blocks [host], answered on the main thread. False while the same check is running. */
    fun check(host: String, onResult: (blocked: Boolean, byDns: Boolean) -> Unit): Boolean {
        if (!synchronized(pending) { pending.add(host) }) return false
        worker.execute {
            val verdict = runCatching { YueNative.nativeBypassDiagnose(host) }.getOrDefault("DOWN")
            synchronized(pending) { pending.remove(host) }
            main.post { onResult(verdict == "DNS" || verdict == "NAME", verdict == "DNS") }
        }
        return true
    }

    /** [URL.openConnection] for the app's own requests, so downloads from a blocked site work as well. */
    fun open(url: URL): URLConnection {
        val p = port
        return if (p > 0 && covers(url.host.orEmpty())) {
            url.openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", p)))
        } else url.openConnection()
    }

    private val CONNECT_ERRORS = setOf(
        android.webkit.WebViewClient.ERROR_UNKNOWN,
        android.webkit.WebViewClient.ERROR_HOST_LOOKUP,
        android.webkit.WebViewClient.ERROR_CONNECT,
        android.webkit.WebViewClient.ERROR_IO,
        android.webkit.WebViewClient.ERROR_TIMEOUT,
        android.webkit.WebViewClient.ERROR_FAILED_SSL_HANDSHAKE
    )
}
