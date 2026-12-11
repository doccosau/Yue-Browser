package vn.tp.yue.ota

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.downloads.YueDownloadsFileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Hardened GitHub Releases OTA Engine (`doccosau/Yue-Browser`) designed for zero-telemetry
 * self-hosted upgrades, ready for drop-in migration to a private Tich Phong OTA endpoint later.
 *
 * Security invariants:
 * - HTTPS-only allowlisted download hosts (`github.com`, `*.githubusercontent.com`).
 * - Strict Semantic Version comparison + non-downgrade `versionCode` check.
 * - Optional SHA-256 verification (GitHub Release asset `digest` / `SHA256SUMS.txt`).
 * - Mandatory APK packageId (`vn.tp.yue`) & signing certificate SHA-256 pinning BEFORE launch.
 */
object YueOtaUpdater {
    const val GITHUB_OWNER_REPO = "doccosau/Yue-Browser"
    const val RELEASE_LATEST_API = "https://api.github.com/repos/$GITHUB_OWNER_REPO/releases/latest"
    const val RELEASES_WEB_URL = "https://github.com/$GITHUB_OWNER_REPO/releases"
    private const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    @Volatile
    private var isDownloading = false

    @Volatile
    private var cancelDownloadRequested = false

    data class ReleaseInfo(
        val tagName: String,
        val version: String,
        val title: String,
        val changelog: String,
        val apkName: String,
        val apkUrl: String,
        val apkSizeBytes: Long,
        val expectedSha256: String?,
        val htmlUrl: String
    )

    sealed class CheckOutcome {
        data class UpdateAvailable(val release: ReleaseInfo) : CheckOutcome()
        data class UpToDate(val currentVersion: String) : CheckOutcome()
        data class Error(val message: String) : CheckOutcome()
    }

    fun checkSilentlyIfDue(activity: Activity, scope: CoroutineScope) {
        if (!YuePrefsClient.getBool(activity, YuePrefsClient.KEY_OTA_AUTO_CHECK, true)) return
        val now = System.currentTimeMillis()
        val last = YuePrefsClient.getLong(activity, YuePrefsClient.KEY_OTA_LAST_CHECK_MS, 0L)
        if (now - last < AUTO_CHECK_INTERVAL_MS) return

        val appCtx = activity.applicationContext
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { checkLatestRelease(appCtx) }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (outcome is CheckOutcome.UpdateAvailable) {
                val ignored = YuePrefsClient.getString(appCtx, YuePrefsClient.KEY_OTA_IGNORED_TAG, "")
                if (ignored != outcome.release.tagName) {
                    showUpdateDialog(activity, scope, outcome.release)
                }
            }
        }
    }

    fun checkInteractively(activity: Activity, scope: CoroutineScope, onDone: (() -> Unit)? = null) {
        Toast.makeText(activity, activity.getString(R.string.ota_checking), Toast.LENGTH_SHORT).show()
        val appCtx = activity.applicationContext
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { checkLatestRelease(appCtx) }
            onDone?.invoke()
            if (activity.isFinishing || activity.isDestroyed) return@launch
            when (outcome) {
                is CheckOutcome.UpdateAvailable -> showUpdateDialog(activity, scope, outcome.release)
                is CheckOutcome.UpToDate -> {
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.ota_up_to_date, outcome.currentVersion),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is CheckOutcome.Error -> {
                    vn.tp.yue.ui.YueDialogs.showConfirm(
                        ctx = activity,
                        title = activity.getString(R.string.ota_title),
                        message = activity.getString(R.string.ota_check_failed, outcome.message),
                        positiveText = activity.getString(R.string.ok),
                        iconPath = vn.tp.yue.ui.YueIcons.WARN,
                        danger = true,
                        palette = vn.tp.yue.ui.YueTheme.resolve(activity, false)
                    )
                }
            }
        }
    }

    fun checkLatestRelease(ctx: Context): CheckOutcome {
        val currentVersion = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }

        val jsonText = fetchTextSafe(RELEASE_LATEST_API, accept = "application/vnd.github+json")
            ?: return CheckOutcome.Error(ctx.getString(R.string.ota_network_error))

        YuePrefsClient.putLong(ctx, YuePrefsClient.KEY_OTA_LAST_CHECK_MS, System.currentTimeMillis())

        val root = try {
            JSONObject(jsonText)
        } catch (_: Exception) {
            return CheckOutcome.Error(ctx.getString(R.string.ota_err_invalid_json))
        }
        if (root.optBoolean("draft", false)) return CheckOutcome.UpToDate(currentVersion)

        val tag = root.optString("tag_name", "").trim()
        val remoteVer = normalizeVersion(tag)
        if (remoteVer.isEmpty() || compareSemver(remoteVer, normalizeVersion(currentVersion)) <= 0) {
            return CheckOutcome.UpToDate(currentVersion)
        }

        val assets = root.optJSONArray("assets") ?: JSONArray()
        val apkAsset = pickBestApkAsset(assets)
            ?: return CheckOutcome.Error(ctx.getString(R.string.ota_no_apk_asset))

        val apkUrl = apkAsset.optString("browser_download_url", "")
        if (!isAllowedDownloadUrl(apkUrl)) {
            return CheckOutcome.Error(ctx.getString(R.string.ota_err_untrusted_host))
        }

        val apkName = apkAsset.optString("name", "Yue-$remoteVer.apk")
        val bodyText = root.optString("body", "").trim()
        var sha256 = parseAssetDigest(apkAsset)
        if (sha256 == null) {
            sha256 = resolveSha256FromSumsAsset(assets, apkName) ?: extractSha256FromText(bodyText)
        }

        return CheckOutcome.UpdateAvailable(
            ReleaseInfo(
                tagName = tag,
                version = remoteVer,
                title = root.optString("name", "").ifBlank { "Yue Browser v$remoteVer" },
                changelog = bodyText.ifBlank { ctx.getString(R.string.ota_changelog_empty) }.take(1400),
                apkName = apkName,
                apkUrl = apkUrl,
                apkSizeBytes = apkAsset.optLong("size", 0L),
                expectedSha256 = sha256,
                htmlUrl = root.optString("html_url", RELEASES_WEB_URL)
            )
        )
    }

    private fun pickBestApkAsset(assets: JSONArray): JSONObject? {
        val deviceAbis = Build.SUPPORTED_ABIS.map { it.lowercase() }
        val apks = mutableListOf<JSONObject>()
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "").lowercase()
            if (name.endsWith(".apk") && !name.contains("debug")) {
                apks.add(a)
            }
        }
        if (apks.isEmpty()) return null
        for (abi in deviceAbis) {
            apks.firstOrNull { it.optString("name", "").lowercase().contains(abi) }?.let { return it }
        }
        return apks.firstOrNull {
            val n = it.optString("name", "").lowercase()
            !n.contains("x86") && !n.contains("armeabi")
        } ?: apks.first()
    }

    private fun parseAssetDigest(asset: JSONObject): String? {
        val digest = asset.optString("digest", "").trim().lowercase()
        if (digest.startsWith("sha256:")) {
            val hex = digest.removePrefix("sha256:").trim()
            if (hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' }) return hex
        }
        return null
    }

    private fun resolveSha256FromSumsAsset(assets: JSONArray, apkName: String): String? {
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "").lowercase()
            if (name == "sha256sums.txt" || name == "sha256sums") {
                val u = a.optString("browser_download_url", "")
                if (!isAllowedDownloadUrl(u)) continue
                val text = fetchTextSafe(u, accept = "text/plain") ?: continue
                for (line in text.lines()) {
                    val parts = line.trim().split(Regex("\\s+"))
                    if (parts.size >= 2) {
                        val hex = parts[0].lowercase()
                        val fileRef = parts.last().removePrefix("*")
                        if (hex.length == 64 && fileRef.equals(apkName, ignoreCase = true)) {
                            return hex
                        }
                    }
                }
            }
        }
        return null
    }

    private fun extractSha256FromText(text: String): String? {
        val m = Regex("""(?i)sha256[:\s]+([0-9a-f]{64})""").find(text) ?: return null
        return m.groupValues[1].lowercase()
    }

    private fun cleanChangelog(raw: String): String {
        val out = StringBuilder()
        for (rawLine in raw.lines()) {
            var line = rawLine.trim()
            if (line.isEmpty()) {
                if (out.isNotEmpty() && !out.endsWith("\n\n")) out.append('\n')
                continue
            }
            line = line.replace(Regex("""^#{1,6}\s*"""), "")
                .replace("**", "")
                .replace("__", "")
            line = when {
                line.startsWith("- ") -> "\u2022 ${line.drop(2)}"
                line.startsWith("* ") -> "\u2022 ${line.drop(2)}"
                else -> line
            }
            out.appendLine(line)
        }
        return out.toString().trim()
    }

    private fun showUpdateDialog(activity: Activity, scope: CoroutineScope, release: ReleaseInfo) {
        if (activity.isFinishing || activity.isDestroyed) return
        val pal = vn.tp.yue.ui.YueTheme.resolve(activity, false)
        val curVer = try {
            activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
        val sizeStr = if (release.apkSizeBytes > 0) {
            String.format(java.util.Locale.US, "%.2f MB", release.apkSizeBytes / (1024.0 * 1024.0))
        } else "~5.7 MB"

        val bodyCol = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        val verCard = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            background = vn.tp.yue.ui.YueTheme.rounded(pal.pillBg, 14f, activity)
            setPadding(
                vn.tp.yue.ui.YueTheme.dp(activity, 12f),
                vn.tp.yue.ui.YueTheme.dp(activity, 10f),
                vn.tp.yue.ui.YueTheme.dp(activity, 12f),
                vn.tp.yue.ui.YueTheme.dp(activity, 10f)
            )
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = vn.tp.yue.ui.YueTheme.dp(activity, 10f) }
        }
        val verCol = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        verCol.addView(vn.tp.yue.ui.YueTheme.text(activity, release.title, 14f, pal.textPrimary, medium = true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        verCol.addView(
            vn.tp.yue.ui.YueTheme.text(
                activity,
                activity.getString(R.string.ota_version_badge, "v$curVer", release.tagName),
                12f,
                pal.accent,
                medium = true
            ).apply {
                setPadding(0, vn.tp.yue.ui.YueTheme.dp(activity, 2f), 0, 0)
            }
        )
        verCard.addView(
            verCol,
            android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        verCard.addView(
            vn.tp.yue.ui.YueTheme.text(activity, sizeStr, 11.5f, pal.accent, medium = true).apply {
                background = vn.tp.yue.ui.YueTheme.rounded(pal.accentSoft, 10f, activity)
                setPadding(
                    vn.tp.yue.ui.YueTheme.dp(activity, 9f),
                    vn.tp.yue.ui.YueTheme.dp(activity, 4f),
                    vn.tp.yue.ui.YueTheme.dp(activity, 9f),
                    vn.tp.yue.ui.YueTheme.dp(activity, 4f)
                )
            }
        )
        bodyCol.addView(verCard)

        val logScroll = vn.tp.yue.ui.YueTheme.createScrollView(
            activity,
            vn.tp.yue.ui.YueTheme.text(activity, cleanChangelog(release.changelog), 13f, pal.textSecondary).apply {
                setLineSpacing(vn.tp.yue.ui.YueTheme.dpF(activity, 3f), 1f)
            }
        )
        val maxLogH = (activity.resources.displayMetrics.heightPixels * 0.30f)
            .toInt()
            .coerceAtLeast(vn.tp.yue.ui.YueTheme.dp(activity, 130f))
        bodyCol.addView(
            logScroll,
            android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        logScroll.post {
            if (logScroll.height > maxLogH) {
                logScroll.layoutParams = (logScroll.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
                    height = maxLogH
                }
            }
        }

        vn.tp.yue.ui.YueDialogs.showStyledDialog(
            ctx = activity,
            palette = pal,
            title = activity.getString(R.string.ota_update_available),
            iconPath = vn.tp.yue.ui.YueIcons.DOWNLOAD,
            body = bodyCol,
            actions = listOf(
                vn.tp.yue.ui.YueDialogs.DialogAction(
                    activity.getString(R.string.ota_download_install),
                    vn.tp.yue.ui.YueDialogs.ActionRole.PRIMARY
                ) { downloadAndInstallWithUi(activity, scope, release) },
                vn.tp.yue.ui.YueDialogs.DialogAction(
                    activity.getString(R.string.ota_skip_version),
                    vn.tp.yue.ui.YueDialogs.ActionRole.SECONDARY
                ) { YuePrefsClient.putString(activity, YuePrefsClient.KEY_OTA_IGNORED_TAG, release.tagName) },
                vn.tp.yue.ui.YueDialogs.DialogAction(
                    activity.getString(R.string.ota_later),
                    vn.tp.yue.ui.YueDialogs.ActionRole.SECONDARY
                )
            )
        )
    }

    private fun downloadAndInstallWithUi(activity: Activity, scope: CoroutineScope, release: ReleaseInfo) {
        if (isDownloading) return
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            vn.tp.yue.ui.YueDialogs.showConfirm(
                ctx = activity,
                title = activity.getString(R.string.ota_permission_title),
                message = activity.getString(R.string.ota_permission_body),
                positiveText = activity.getString(R.string.settings),
                negativeText = activity.getString(R.string.cancel),
                iconPath = vn.tp.yue.ui.YueIcons.SHIELD,
                palette = vn.tp.yue.ui.YueTheme.resolve(activity, false),
                onPositive = {
                    try {
                        activity.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:${activity.packageName}")
                            )
                        )
                    } catch (_: Exception) {
                    }
                }
            )
            return
        }

        isDownloading = true
        cancelDownloadRequested = false
        val progress = vn.tp.yue.ui.YueDialogs.showProgress(
            activity,
            activity.getString(R.string.ota_downloading, release.version),
            cancelText = activity.getString(R.string.cancel),
            onCancel = { cancelDownloadRequested = true }
        )

        val appCtx = activity.applicationContext
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    downloadAndVerifyApk(appCtx, release) { pct ->
                        activity.runOnUiThread {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                progress.update(pct)
                            }
                        }
                    }
                }
                if (!activity.isFinishing && !activity.isDestroyed) {
                    progress.dismiss()
                }
                result.onSuccess { apkFile ->
                    installVerifiedApk(activity, apkFile)
                }.onFailure { err ->
                    if (!cancelDownloadRequested && !activity.isFinishing && !activity.isDestroyed) {
                        vn.tp.yue.ui.YueDialogs.showConfirm(
                            ctx = activity,
                            title = activity.getString(R.string.ota_title),
                            message = activity.getString(R.string.ota_verify_failed, err.message ?: activity.getString(R.string.error_page_title)),
                            positiveText = activity.getString(R.string.ok),
                            iconPath = vn.tp.yue.ui.YueIcons.WARN,
                            danger = true,
                            palette = vn.tp.yue.ui.YueTheme.resolve(activity, false)
                        )
                    }
                }
            } finally {
                isDownloading = false
            }
        }
    }

    private fun downloadAndVerifyApk(
        ctx: Context,
        release: ReleaseInfo,
        onProgress: (Int) -> Unit
    ): Result<File> {
        val otaDir = File(ctx.filesDir, "ota").apply { mkdirs() }
        // Clean old OTA APKs
        otaDir.listFiles()?.forEach { it.delete() }

        val finalFile = File(otaDir, "Yue-${release.version}.apk")
        val tmpFile = File(otaDir, "Yue-update.apk.tmp")

        var conn: HttpURLConnection? = null
        try {
            var curUrl = release.apkUrl
            for (hop in 0..5) {
                if (!isAllowedDownloadUrl(curUrl)) {
                    return Result.failure(SecurityException(ctx.getString(R.string.ota_err_untrusted_host)))
                }
                val c = (URL(curUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 25_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "YueBrowser-OTA/1.0")
                }
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: return Result.failure(Exception(ctx.getString(R.string.ota_err_redirect_location)))
                    c.disconnect()
                    curUrl = URL(URL(curUrl), loc).toString()
                    continue
                }
                conn = c
                break
            }
            val activeConn = conn ?: return Result.failure(Exception(ctx.getString(R.string.ota_err_too_many_redirects)))
            if (activeConn.responseCode != 200) {
                return Result.failure(Exception("HTTP ${activeConn.responseCode}"))
            }
            val total = activeConn.contentLengthLong.coerceAtLeast(release.apkSizeBytes)
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            activeConn.inputStream.use { inp ->
                FileOutputStream(tmpFile).use { fos ->
                    val buf = ByteArray(32_768)
                    while (true) {
                        if (cancelDownloadRequested) {
                            return Result.failure(java.util.concurrent.CancellationException("Cancelled"))
                        }
                        val n = inp.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        written += n
                        if (written > 25 * 1024 * 1024) {
                            return Result.failure(SecurityException(ctx.getString(R.string.ota_err_size_limit)))
                        }
                        if (total > 0) onProgress(((written * 100) / total).toInt())
                    }
                    fos.fd.sync()
                }
            }

            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (release.expectedSha256 != null && !actualSha.equals(release.expectedSha256, ignoreCase = true)) {
                tmpFile.delete()
                return Result.failure(SecurityException(ctx.getString(R.string.ota_err_checksum)))
            }

            if (!tmpFile.renameTo(finalFile)) {
                finalFile.delete()
                if (!tmpFile.renameTo(finalFile)) {
                    tmpFile.delete()
                    return Result.failure(Exception(ctx.getString(R.string.ota_err_stage_failed)))
                }
            }

            verifyApkPackageAndSignature(ctx, finalFile)?.let { reason ->
                finalFile.delete()
                return Result.failure(SecurityException(reason))
            }

            return Result.success(finalFile)
        } catch (e: Exception) {
            tmpFile.delete()
            return Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyApkPackageAndSignature(ctx: Context, apkFile: File): String? {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val archiveInfo: PackageInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: return ctx.getString(R.string.ota_err_corrupt_apk)
        if (archiveInfo.packageName != ctx.packageName) {
            return ctx.getString(R.string.ota_err_pkg_mismatch, archiveInfo.packageName ?: "")
        }
        val installedInfo = try {
            pm.getPackageInfo(ctx.packageName, flags)
        } catch (_: Exception) {
            return ctx.getString(R.string.ota_err_pkg_lookup)
        }
        val archiveVc = if (Build.VERSION.SDK_INT >= 28) archiveInfo.longVersionCode else archiveInfo.versionCode.toLong()
        val installedVc = if (Build.VERSION.SDK_INT >= 28) installedInfo.longVersionCode else installedInfo.versionCode.toLong()
        if (archiveVc < installedVc) {
            return ctx.getString(R.string.ota_err_downgrade, archiveVc, installedVc)
        }

        val installedCerts = extractCertHashes(installedInfo)
        val archiveCerts = extractCertHashes(archiveInfo)
        if (installedCerts.isEmpty() || archiveCerts.isEmpty() || installedCerts.intersect(archiveCerts).isEmpty()) {
            return ctx.getString(R.string.ota_err_cert_mismatch)
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun extractCertHashes(pi: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            pi.signingInfo?.apkContentsSigners ?: pi.signingInfo?.signingCertificateHistory
        } else {
            pi.signatures
        } ?: return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            md.reset()
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private fun installVerifiedApk(activity: Activity, apkFile: File) {
        val uri = YueDownloadsFileProvider.uriForOtaFile(apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            activity.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(activity, e.message ?: activity.getString(R.string.ota_installer_unavailable), Toast.LENGTH_LONG).show()
        }
    }

    private fun fetchTextSafe(urlStr: String, accept: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", "YueBrowser-OTA/1.0")
            }
            if (conn.responseCode != 200) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().take(256 * 1024) }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun isAllowedDownloadUrl(url: String): Boolean {
        val uri = try { Uri.parse(url) } catch (_: Exception) { return false }
        if (!"https".equals(uri.scheme, ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        return host == "github.com" ||
            host.endsWith(".github.com") ||
            host == "githubusercontent.com" ||
            host.endsWith(".githubusercontent.com")
    }

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    fun compareSemver(a: String, b: String): Int {
        val (coreA, preA) = splitSemver(normalizeVersion(a))
        val (coreB, preB) = splitSemver(normalizeVersion(b))
        val pa = coreA.split('.').map { it.toIntOrNull() ?: 0 }
        val pb = coreB.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return when {
            preA == preB -> 0
            preA.isEmpty() -> 1
            preB.isEmpty() -> -1
            else -> preA.compareTo(preB, ignoreCase = true)
        }
    }

    private fun splitSemver(v: String): Pair<String, String> {
        val cleaned = v.substringBefore('+')
        val dash = cleaned.indexOf('-')
        return if (dash < 0) cleaned to "" else cleaned.substring(0, dash) to cleaned.substring(dash + 1)
    }
}
