package vn.tp.yue.ecosystem

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class EcoOtaInfo(
    val isUpdateAvailable: Boolean,
    val latestVersionName: String,
    val latestVersionCode: Int,
    val downloadUrl: String
)

object EcosystemOtaChecker {

    private const val PRIMARY_OTA_ENDPOINT = "https://tppi.nhacquan.io.vn/api/ota/check"

    suspend fun checkAppUpdate(
        appKey: String,
        packageName: String,
        currentVersionCode: Int,
        userAgentPrefix: String
    ): EcoOtaInfo? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
            val urlString = "$PRIMARY_OTA_ENDPOINT?app=${URLEncoder.encode(appKey, "UTF-8")}" +
                "&package=${URLEncoder.encode(packageName, "UTF-8")}" +
                "&version=$currentVersionCode&channel=stable&abi=${URLEncoder.encode(abi, "UTF-8")}"
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "$userAgentPrefix ($abi)")
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
            val text = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            val json = JSONObject(text)
            val latestCode = json.optInt("latest_version_code", currentVersionCode)
            val latestName = json.optString("latest_version_name", "")
            val downloadUrlArm64 = json.optString("download_url_arm64", "")
            val downloadUrl = downloadUrlArm64.ifBlank { json.optString("download_url", "") }
            if (latestName.isBlank()) return@withContext null
            EcoOtaInfo(
                isUpdateAvailable = latestCode > currentVersionCode,
                latestVersionName = latestName,
                latestVersionCode = latestCode,
                downloadUrl = downloadUrl
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}
