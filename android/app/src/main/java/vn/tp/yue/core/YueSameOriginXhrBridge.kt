package vn.tp.yue.core

import android.content.Context
import android.net.http.SslCertificate
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Same-origin asynchronous XHR bridge over `WebMessageListener`.
 * Sends text/JSON same-origin XHRs via Android's HTTP stack with WebView cookies, preserving only
 * page-specified `X-Requested-With` (omitting `Android WebView` client hints / package headers),
 * writing `Set-Cookie` back to `CookieManager`, and pinning only the exact bypassed certificate.
 */
class YueSameOriginXhrBridge(
    private val context: Context,
    private val isIncognito: Boolean
) {
    private val executor = Executors.newCachedThreadPool()
    private val bridgeJs: String by lazy {
        try {
            context.assets.open("js/xhr_bridge.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
    }

    fun attachToWebView(wv: WebView, tab: TabManager.BrowserTab) {
        if (bridgeJs.isEmpty()) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            return
        }
        WebViewCompat.addWebMessageListener(
            wv,
            "__yueXhrChannel",
            setOf("*")
        ) { view, message, sourceOrigin, isMainFrame, _ ->
            val raw = message.data ?: return@addWebMessageListener
            // Replies are delivered to the top document only, so sub-frames are never served.
            if (!isMainFrame) return@addWebMessageListener
            val origin = normalizeOrigin(sourceOrigin.toString()) ?: return@addWebMessageListener
            handleXhrRequest(view, tab, raw, origin)
        }
        WebViewCompat.addDocumentStartJavaScript(wv, bridgeJs, setOf("*"))
    }

    private fun handleXhrRequest(wv: WebView, tab: TabManager.BrowserTab, raw: String, sourceOrigin: String) {
        val req = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return
        }
        val id = req.optInt("id", -1)
        val reqUrl = req.optString("url", "")
        val method = req.optString("method", "GET").uppercase()
        val claimedPageUrl = req.optString("pageUrl", "")
        // The page-supplied URL is only trusted for the Referer when it matches the verified origin.
        val pageUrl = if (normalizeOrigin(claimedPageUrl) == sourceOrigin) claimedPageUrl else "$sourceOrigin/"
        val body = if (req.isNull("body")) null else req.optString("body", "")
        val headersObj = req.optJSONObject("headers")
        if (id < 0 || reqUrl.isEmpty()) return

        val ua = try {
            wv.settings.userAgentString
        } catch (_: Exception) {
            UserAgentManager.resolveFor(context, reqUrl, tab.desktopMode)
        }

        executor.execute {
            val resultJson = if (normalizeOrigin(reqUrl) != sourceOrigin) {
                // Cross-origin: hand the request back to WebView's own XHR (normal CORS rules apply).
                FALLBACK_JSON
            } else {
                executeHttp(reqUrl, method, sourceOrigin, pageUrl, ua, headersObj, body)
            }
            wv.post {
                val escaped = JSONObject.quote(resultJson)
                wv.evaluateJavascript(
                    "if(window.__yueXhrResolve){window.__yueXhrResolve($id,$escaped);}",
                    null
                )
            }
        }
    }

    private fun executeHttp(
        startUrl: String,
        startMethod: String,
        sourceOrigin: String,
        pageUrl: String,
        userAgent: String,
        headersObj: JSONObject?,
        body: String?
    ): String {
        val out = JSONObject()
        var reqUrl = startUrl
        var method = startMethod
        var sendBody = body
        var hops = 0
        while (true) {
            var conn: HttpURLConnection? = null
            try {
                val url = URL(reqUrl)
                val host = (url.host ?: "").lowercase()
                conn = (url.openConnection() as HttpURLConnection).apply {
                    // Redirects are followed manually so cookies never travel to another origin.
                    instanceFollowRedirects = false
                    connectTimeout = 12_000
                    readTimeout = 20_000
                    requestMethod = method
                    useCaches = true
                }

                if (conn is HttpsURLConnection) {
                    val pinnedFp = bypassedCertFingerprints[host]
                    if (pinnedFp != null) {
                        applyPinnedSsl(conn, pinnedFp)
                    }
                }

                var hasUa = false
                var hasReferer = false
                var hasOrigin = false
                if (headersObj != null) {
                    val keys = headersObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = headersObj.optString(k, "")
                        if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
                        if (k.equals("Referer", ignoreCase = true)) hasReferer = true
                        if (k.equals("Origin", ignoreCase = true)) hasOrigin = true
                        // Only forward X-Requested-With if the page itself explicitly set it
                        if (!k.equals("Cookie", ignoreCase = true) && !k.equals("Host", ignoreCase = true)) {
                            conn.setRequestProperty(k, v)
                        }
                    }
                }
                if (!hasUa && userAgent.isNotEmpty()) {
                    conn.setRequestProperty("User-Agent", userAgent)
                }
                if (!hasReferer && pageUrl.startsWith("http")) {
                    conn.setRequestProperty("Referer", pageUrl)
                }
                if (!hasOrigin) {
                    conn.setRequestProperty("Origin", sourceOrigin)
                }

                val cookiePolicy = YuePrefsClient.getInt(context, YuePrefsClient.KEY_COOKIES_POLICY, 1)
                val cookieMgr = CookieManager.getInstance()
                if (cookiePolicy != 2) {
                    val cookies = cookieMgr.getCookie(reqUrl)
                    if (!cookies.isNullOrEmpty()) {
                        conn.setRequestProperty("Cookie", cookies)
                    }
                }

                if (method != "GET" && method != "HEAD" && sendBody != null) {
                    conn.doOutput = true
                    val bytes = sendBody.toByteArray(Charsets.UTF_8)
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                }

                val code = conn.responseCode
                val statusText = conn.responseMessage ?: ""

                if (code in 300..399 && code != 304) {
                    val location = conn.getHeaderField("Location")
                    val next = location?.let { runCatching { URL(URL(reqUrl), it).toString() }.getOrNull() }
                    // Store cookies set on the redirect response before moving on.
                    if (cookiePolicy != 2) {
                        conn.headerFields["Set-Cookie"]?.forEach { sc -> if (!sc.isNullOrEmpty()) cookieMgr.setCookie(reqUrl, sc) }
                    }
                    if (next == null || hops >= MAX_REDIRECTS || normalizeOrigin(next) != sourceOrigin) {
                        // Replaying is only safe for idempotent requests; others fail like a blocked CORS redirect.
                        return if (startMethod == "GET" || startMethod == "HEAD") FALLBACK_JSON else NETWORK_ERROR_JSON
                    }
                    hops++
                    if (code == 303 || ((code == 301 || code == 302) && method == "POST")) {
                        method = "GET"
                        sendBody = null
                    }
                    reqUrl = next
                    continue
                }

                val respHeaders = JSONArray()
                val headerFields = conn.headerFields
                for ((k, values) in headerFields) {
                    if (k == null || values == null) continue
                    if (k.equals("Set-Cookie", ignoreCase = true) && cookiePolicy != 2) {
                        for (sc in values) {
                            if (!sc.isNullOrEmpty()) {
                                cookieMgr.setCookie(reqUrl, sc)
                            }
                        }
                    } else {
                        for (v in values) {
                            respHeaders.put(JSONArray().put(k).put(v ?: ""))
                        }
                    }
                }
                if (cookiePolicy != 2) {
                    cookieMgr.flush()
                }

                val stream = if (code >= 400) conn.errorStream else conn.inputStream
                val respText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""

                out.put("ok", true)
                out.put("status", code)
                out.put("statusText", statusText)
                out.put("responseURL", conn.url?.toString() ?: reqUrl)
                out.put("responseText", respText)
                out.put("headers", respHeaders)
            } catch (_: Throwable) {
                return FALLBACK_JSON
            } finally {
                conn?.disconnect()
            }
            return out.toString()
        }
    }

    private fun applyPinnedSsl(conn: HttpsURLConnection, expectedSha256: ByteArray) {
        val defaultTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(null as KeyStore?)
        }
        val sysTm = defaultTmf.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
        val pinnedTm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain.isNullOrEmpty()) throw java.security.cert.CertificateException("Empty cert chain")
                try {
                    sysTm?.checkServerTrusted(chain, authType)
                    return
                } catch (_: Throwable) {
                }
                val leafFp = sha256(chain[0].encoded)
                if (!MessageDigest.isEqual(leafFp, expectedSha256)) {
                    throw java.security.cert.CertificateException("Certificate does not match user-accepted cert")
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = sysTm?.acceptedIssuers ?: emptyArray()
        }
        val sslCtx = SSLContext.getInstance("TLS")
        sslCtx.init(null, arrayOf(pinnedTm), null)
        conn.sslSocketFactory = sslCtx.socketFactory
        conn.hostnameVerifier = HostnameVerifier { _, session ->
            val peerCerts = try { session.peerCertificates } catch (_: Throwable) { null }
            val leaf = peerCerts?.firstOrNull() as? X509Certificate
            if (leaf != null && MessageDigest.isEqual(sha256(leaf.encoded), expectedSha256)) {
                true
            } else {
                HttpsURLConnection.getDefaultHostnameVerifier().verify(conn.url.host, session)
            }
        }
    }

    companion object {
        private const val MAX_REDIRECTS = 5
        private const val FALLBACK_JSON = "{\"ok\":false,\"fallback\":true}"
        private const val NETWORK_ERROR_JSON = "{\"ok\":false,\"networkError\":true}"

        /** `scheme://host[:port]` for http(s) URLs, with default ports dropped; null for anything else. */
        fun normalizeOrigin(raw: String): String? {
            val u = try { URL(raw) } catch (_: Exception) { return null }
            val scheme = u.protocol?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = u.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            val port = if (u.port == -1 || u.port == u.defaultPort) "" else ":${u.port}"
            return "$scheme://$host$port"
        }

        private val bypassedCertFingerprints = ConcurrentHashMap<String, ByteArray>()

        fun trustBypassedCertificate(host: String, cert: SslCertificate?) {
            val cleanHost = YueNative.nativeExtractHost("https://$host/").ifEmpty { host.lowercase() }
            val x509 = extractX509(cert) ?: return
            bypassedCertFingerprints[cleanHost.lowercase()] = sha256(x509.encoded)
        }

        private fun extractX509(cert: SslCertificate?): X509Certificate? {
            cert ?: return null
            if (Build.VERSION.SDK_INT >= 29) {
                return cert.x509Certificate
            }
            return try {
                val bytes = SslCertificate.saveState(cert).getByteArray("x509-certificate") ?: return null
                CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(bytes)) as? X509Certificate
            } catch (_: Throwable) {
                null
            }
        }

        private fun sha256(bytes: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(bytes)
    }
}
