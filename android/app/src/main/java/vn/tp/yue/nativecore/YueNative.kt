package vn.tp.yue.nativecore

import android.util.Log

/**
 * Thin JNI facade into `libyue_core.so` (single Rust native library).
 */
object YueNative {
    private const val TAG = "YueNative"

    @Volatile
    private var loaded = false

    @JvmStatic
    fun ensureLoaded(): Boolean {
        if (loaded) return true
        synchronized(this) {
            if (loaded) return true
            return try {
                System.loadLibrary("yue_core")
                loaded = true
                true
            } catch (t: UnsatisfiedLinkError) {
                Log.e(TAG, "Failed to load libyue_core.so", t)
                false
            }
        }
    }

    init {
        ensureLoaded()
    }

    @JvmStatic external fun nativeCoreVersion(): String
    @JvmStatic external fun nativeClassifyInput(raw: String, searchTemplate: String): String
    @JvmStatic external fun nativeExtractHost(raw: String): String
    @JvmStatic external fun nativeExtractOrigin(raw: String): String
    @JvmStatic external fun nativeIsLoopbackOrPrivate(raw: String): Boolean
    @JvmStatic external fun nativeStripTrackingParams(raw: String): String
    @JvmStatic external fun nativeExtractIntentFallbackUrl(intentUri: String): String
    @JvmStatic external fun nativeSanitizeQrPayload(raw: String): String
    @JvmStatic external fun nativeFormatDisplayHost(raw: String): String
    @JvmStatic external fun nativeDecodeQrLuma(luma: ByteArray, width: Int, height: Int, rowStride: Int): String
    @JvmStatic external fun nativeClassifyMediaResource(
        url: String,
        secFetchDest: String,
        acceptHeader: String,
        contentType: String,
        confirmedHls: Boolean
    ): String

    @JvmStatic external fun nativeAdblockLoadSnapshot(data: ByteArray): Boolean
    @JvmStatic external fun nativeAdblockCompileRules(rulesText: String): Int
    @JvmStatic external fun nativeAdblockCompileCustomRules(rulesText: String): Int
    @JvmStatic external fun nativeAdblockCompileFilterSets(trustedText: String, untrustedText: String): Int
    @JvmStatic external fun nativeAdblockSerializeSnapshot(): ByteArray
    @JvmStatic external fun nativeAdblockCheckRequest(url: String, sourceUrl: String, requestType: String): String
    @JvmStatic external fun nativeAdblockGetCosmeticCss(pageUrl: String): String
    @JvmStatic external fun nativeAdblockGetScriptlets(pageUrl: String): String
    @JvmStatic external fun nativeAdblockGetCosmeticBundle(pageUrl: String): String
    @JvmStatic external fun nativeAdblockCountValidRules(rulesText: String): Int

    @JvmStatic external fun nativeDnsStartTunnel(
        tunFd: Int,
        provider: String,
        customUrl: String,
        vpnService: Any
    ): Boolean
    @JvmStatic external fun nativeDnsStopTunnel()
    @JvmStatic external fun nativeDnsNotifyNetworkChanged()
    @JvmStatic external fun nativeDnsGetStats(): String
    @JvmStatic external fun nativeDnsTestProvider(provider: String, customUrl: String): String

    interface HlsProgressCallback {
        fun onProgress(percent: Int, bytesWritten: Long)
    }

    @JvmStatic external fun nativeHlsDownloadToFd(
        taskId: Long,
        playlistUrl: String,
        refererUrl: String,
        cookie: String,
        userAgent: String,
        outFd: Int,
        progressCallback: HlsProgressCallback?
    ): String
    @JvmStatic external fun nativeHlsCancel(taskId: Long)
    @JvmStatic external fun nativeUserscriptParseMeta(scriptText: String): String
    @JvmStatic external fun nativeUserscriptMatchUrl(
        url: String,
        matchLines: String,
        includeLines: String,
        excludeLines: String
    ): Boolean

    data class SanitizedQr(val isUrl: Boolean, val value: String)

    data class SniffedMediaMeta(
        val category: Int, // 1=VIDEO, 2=AUDIO, 3=IMAGE, 4=OTHER
        val badge: String,
        val priority: Int,
        val filename: String
    )

    data class UserscriptMeta(
        val name: String,
        val version: String,
        val description: String,
        val runAtStart: Boolean,
        val matches: String,
        val includes: String,
        val excludes: String
    )

    fun parseUserscriptMeta(code: String): UserscriptMeta? {
        val raw = nativeUserscriptParseMeta(code)
        if (raw.isEmpty()) return null
        val p = raw.split('\t')
        if (p.size < 7) return null
        return UserscriptMeta(
            name = p[0].ifBlank { "Script" },
            version = p[1].ifBlank { "1.0" },
            description = p[2],
            runAtStart = p[3] == "1",
            matches = p[4],
            includes = p[5],
            excludes = p[6]
        )
    }

    fun parseQrPayload(raw: String): SanitizedQr {
        val res = nativeSanitizeQrPayload(raw)
        val nl = res.indexOf('\n')
        if (nl < 0) return SanitizedQr(false, raw.trim())
        return SanitizedQr(res.substring(0, nl) == "URL", res.substring(nl + 1))
    }

    fun classifyMedia(
        url: String,
        secFetchDest: String = "",
        acceptHeader: String = "",
        contentType: String = "",
        confirmedHls: Boolean = false
    ): SniffedMediaMeta? {
        val tsv = nativeClassifyMediaResource(url, secFetchDest, acceptHeader, contentType, confirmedHls)
        if (tsv.isEmpty()) return null
        val p = tsv.split('\t')
        if (p.size < 4) return null
        return SniffedMediaMeta(
            category = p[0].toIntOrNull() ?: return null,
            badge = p[1],
            priority = p[2].toIntOrNull() ?: 1,
            filename = p[3]
        )
    }
}
