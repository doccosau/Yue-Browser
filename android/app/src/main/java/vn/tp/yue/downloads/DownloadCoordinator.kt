package vn.tp.yue.downloads

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.widget.Toast
import vn.tp.yue.R
import vn.tp.yue.core.UserAgentManager
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Chromium/Via-grade Download Coordinator:
 * - Dispatches HTTP/HTTPS & HLS downloads directly into `YueDownloadService` (DATA_SYNC ForegroundService)
 * - Decodes & exports `data:` and streamed `blob:` URLs cleanly into MediaStore.Downloads / FileProvider
 * - Supports RFC 5987 UTF-8 filenames, smart extension correction, fast remote HEAD metadata probe, Pause/Resume/Retry
 */
object DownloadCoordinator {

    const val STATUS_RUNNING = 0
    const val STATUS_COMPLETED = 1
    const val STATUS_FAILED = 2
    const val STATUS_PAUSED = 3
    const val STATUS_QUEUED = 4

    data class LiveProgress(
        val percent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speedBps: Long,
        val status: Int,
        val filename: String = "",
        val mimeType: String = ""
    )

    data class RemoteProbeMeta(
        val filename: String,
        val mimeType: String,
        val totalBytes: Long
    )

    private val seq = AtomicLong(System.currentTimeMillis() * 100L)
    val activeProgress = ConcurrentHashMap<Long, LiveProgress>()
    private val incognitoRecords = ConcurrentHashMap<Long, YuePrefsClient.DownloadRecord>()
    private val blobExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    private data class BlobTransfer(
        val file: File,
        var out: FileOutputStream?,
        val filename: String,
        val mimeType: String,
        val pageUrl: String,
        var failed: Boolean = false
    )
    private val activeBlobs = ConcurrentHashMap<String, BlobTransfer>()

    fun recordOrUpsert(ctx: Context, rec: YuePrefsClient.DownloadRecord, incognito: Boolean) {
        if (incognito) {
            incognitoRecords[rec.externalId] = rec
        } else {
            YuePrefsClient.upsertDownload(ctx, rec)
        }
    }

    fun deleteRecord(ctx: Context, taskId: Long) {
        incognitoRecords.remove(taskId)
        YuePrefsClient.deleteDownload(ctx, taskId)
    }

    fun findRecordById(ctx: Context, taskId: Long): YuePrefsClient.DownloadRecord? =
        incognitoRecords[taskId] ?: YuePrefsClient.loadDownloads(ctx).firstOrNull { it.externalId == taskId }

    fun nextTaskId(): Long = seq.incrementAndGet()

    fun partDir(ctx: Context): File = File(ctx.applicationContext.filesDir, "dl_part").apply { mkdirs() }

    fun updateLiveProgress(taskId: Long, progress: LiveProgress) {
        activeProgress[taskId] = progress
    }

    fun removeLiveProgress(taskId: Long) {
        activeProgress.remove(taskId)
    }

    fun startDirectDownload(
        ctx: Context,
        url: String,
        filename: String,
        refererUrl: String,
        mimeType: String,
        incognito: Boolean
    ) {
        if (url.startsWith("data:", ignoreCase = true)) {
            saveDataUriDownload(ctx, url, filename, refererUrl, incognito)
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            Toast.makeText(ctx, ctx.getString(R.string.download_failed), Toast.LENGTH_SHORT).show()
            return
        }
        val appCtx = ctx.applicationContext
        val taskId = nextTaskId()
        val safeName = sanitizeFileName(filename.ifBlank { resolveSmartFileName(url, "", mimeType, "") })
        val partFile = File(partDir(appCtx), "dl_$taskId.part")
        val cleanMime = mimeType.substringBefore(';').trim()
            .takeIf { it.isNotEmpty() && it != "*/*" }
            ?: guessMimeFromName(safeName)

        recordOrUpsert(
            appCtx,
            YuePrefsClient.DownloadRecord(
                externalId = taskId,
                filename = safeName,
                url = url,
                localUri = "",
                mimeType = cleanMime,
                totalBytes = 0L,
                downloadedBytes = 0L,
                status = STATUS_QUEUED,
                isHls = false,
                refererUrl = refererUrl,
                partPath = partFile.absolutePath
            ),
            incognito
        )
        launchServiceIntent(
            appCtx,
            Intent(appCtx, YueDownloadService::class.java).apply {
                action = YueDownloadService.ACTION_START
                putExtra(YueDownloadService.EXTRA_TASK_ID, taskId)
                putExtra(YueDownloadService.EXTRA_URL, url)
                putExtra(YueDownloadService.EXTRA_FILENAME, safeName)
                putExtra(YueDownloadService.EXTRA_REFERER, refererUrl)
                putExtra(YueDownloadService.EXTRA_MIME, cleanMime)
                putExtra(YueDownloadService.EXTRA_INCOGNITO, incognito)
                putExtra(YueDownloadService.EXTRA_IS_HLS, false)
                putExtra(YueDownloadService.EXTRA_PART_PATH, partFile.absolutePath)
            }
        )
        Toast.makeText(ctx, ctx.getString(R.string.download_started), Toast.LENGTH_SHORT).show()
    }

    fun startHlsDownload(
        ctx: Context,
        playlistUrl: String,
        suggestedName: String,
        refererUrl: String,
        incognito: Boolean,
        extraAudioUrl: String = "",
        audioOnly: Boolean = false
    ) {
        val appCtx = ctx.applicationContext
        val taskId = -nextTaskId()
        val baseName = sanitizeFileName(suggestedName)
            .substringBeforeLast('.')
            .ifBlank { "yue_video_${System.currentTimeMillis()}" }
        val finalName = if (audioOnly) "$baseName.m4a" else "$baseName.mp4"
        val outMime = if (audioOnly) "audio/mp4" else "video/mp4"

        recordOrUpsert(
            appCtx,
            YuePrefsClient.DownloadRecord(
                externalId = taskId,
                filename = finalName,
                url = playlistUrl,
                localUri = "",
                mimeType = outMime,
                totalBytes = 0L,
                downloadedBytes = 0L,
                status = STATUS_QUEUED,
                isHls = true,
                refererUrl = refererUrl,
                partPath = ""
            ),
            incognito
        )
        launchServiceIntent(
            appCtx,
            Intent(appCtx, YueDownloadService::class.java).apply {
                action = YueDownloadService.ACTION_START
                putExtra(YueDownloadService.EXTRA_TASK_ID, taskId)
                putExtra(YueDownloadService.EXTRA_URL, playlistUrl)
                putExtra(YueDownloadService.EXTRA_FILENAME, finalName)
                putExtra(YueDownloadService.EXTRA_REFERER, refererUrl)
                putExtra(YueDownloadService.EXTRA_MIME, outMime)
                putExtra(YueDownloadService.EXTRA_INCOGNITO, incognito)
                putExtra(YueDownloadService.EXTRA_IS_HLS, true)
                putExtra(YueDownloadService.EXTRA_AUDIO_URL, extraAudioUrl)
                putExtra(YueDownloadService.EXTRA_AUDIO_ONLY, audioOnly)
            }
        )
        Toast.makeText(ctx, ctx.getString(R.string.download_started), Toast.LENGTH_SHORT).show()
    }

    fun pauseAll(ctx: Context) {
        val appCtx = ctx.applicationContext
        if (YueDownloadService.isRunning) {
            runCatching {
                appCtx.startService(Intent(appCtx, YueDownloadService::class.java).apply {
                    action = YueDownloadService.ACTION_PAUSE_ALL
                })
            }
        }
    }

    fun clearCompleted(ctx: Context) {
        val appCtx = ctx.applicationContext
        val rows = YuePrefsClient.loadDownloads(appCtx)
        for (r in rows) {
            if (r.status == STATUS_COMPLETED) {
                YuePrefsClient.deleteDownload(appCtx, r.externalId)
            }
        }
        incognitoRecords.entries.removeIf { it.value.status == STATUS_COMPLETED }
    }

    fun pauseDownload(ctx: Context, rec: YuePrefsClient.DownloadRecord) {
        val appCtx = ctx.applicationContext
        if (YueDownloadService.isRunning) {
            appCtx.startService(
                Intent(appCtx, YueDownloadService::class.java).apply {
                    action = YueDownloadService.ACTION_PAUSE
                    putExtra(YueDownloadService.EXTRA_TASK_ID, rec.externalId)
                }
            )
        } else {
            recordOrUpsert(appCtx, rec.copy(status = STATUS_PAUSED), incognitoRecords.containsKey(rec.externalId))
        }
    }

    fun resumeOrRetryDownload(ctx: Context, rec: YuePrefsClient.DownloadRecord, incognito: Boolean = false) {
        val appCtx = ctx.applicationContext
        val effectiveIncognito = incognito || incognitoRecords.containsKey(rec.externalId)
        if (rec.isHls) {
            deleteRecord(appCtx, rec.externalId)
            startHlsDownload(
                appCtx, rec.url, rec.filename, rec.refererUrl, effectiveIncognito,
                extraAudioUrl = "", audioOnly = rec.mimeType.startsWith("audio/")
            )
            return
        }
        val partFile = File(rec.partPath.ifEmpty { File(partDir(appCtx), "dl_${rec.externalId}.part").absolutePath })
        recordOrUpsert(appCtx, rec.copy(status = STATUS_QUEUED, partPath = partFile.absolutePath), effectiveIncognito)
        launchServiceIntent(
            appCtx,
            Intent(appCtx, YueDownloadService::class.java).apply {
                action = YueDownloadService.ACTION_START
                putExtra(YueDownloadService.EXTRA_TASK_ID, rec.externalId)
                putExtra(YueDownloadService.EXTRA_URL, rec.url)
                putExtra(YueDownloadService.EXTRA_FILENAME, rec.filename)
                putExtra(YueDownloadService.EXTRA_REFERER, rec.refererUrl)
                putExtra(YueDownloadService.EXTRA_MIME, rec.mimeType)
                putExtra(YueDownloadService.EXTRA_INCOGNITO, effectiveIncognito)
                putExtra(YueDownloadService.EXTRA_IS_HLS, false)
                putExtra(YueDownloadService.EXTRA_PART_PATH, partFile.absolutePath)
            }
        )
    }

    fun cancelAndDelete(ctx: Context, rec: YuePrefsClient.DownloadRecord) {
        val appCtx = ctx.applicationContext
        if (rec.externalId in 1L..999_999_999L && !rec.isHls) {
            val dm = appCtx.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            try { dm?.remove(rec.externalId) } catch (_: RuntimeException) {}
        }
        if (rec.isHls && rec.externalId < 0L) {
            YueNative.nativeHlsCancel(rec.externalId)
        }
        if (YueDownloadService.isRunning) {
            try {
                appCtx.startService(
                    Intent(appCtx, YueDownloadService::class.java).apply {
                        action = YueDownloadService.ACTION_CANCEL
                        putExtra(YueDownloadService.EXTRA_TASK_ID, rec.externalId)
                        putExtra(YueDownloadService.EXTRA_PART_PATH, rec.partPath)
                    }
                )
            } catch (_: RuntimeException) {
            }
        }
        if (rec.partPath.isNotEmpty()) {
            val pf = File(rec.partPath)
            runCatching { pf.delete() }
            pf.parentFile?.let { dir -> runCatching { File(dir, "${pf.name}.meta").delete() } }
        }
        removeLiveProgress(rec.externalId)
        deleteRecord(appCtx, rec.externalId)
    }

    fun saveDataUriDownload(ctx: Context, dataUri: String, suggestedName: String, refererUrl: String, incognito: Boolean = false) {
        val appCtx = ctx.applicationContext
        Thread {
            try {
                val comma = dataUri.indexOf(',')
                if (comma < 5) throw IllegalArgumentException("Invalid data URI")
                val meta = dataUri.substring(5, comma)
                val payload = dataUri.substring(comma + 1)
                val isBase64 = meta.endsWith(";base64", ignoreCase = true)
                val mime = meta.substringBefore(';').ifBlank { "application/octet-stream" }
                val bytes = if (isBase64) {
                    android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
                } else {
                    URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8").toByteArray(Charsets.UTF_8)
                }
                val baseName = sanitizeFileName(
                    suggestedName.ifBlank { resolveSmartFileName("https://local.data/file", "", mime, "") }
                )
                val tmp = File(partDir(appCtx), "data_${System.currentTimeMillis()}.tmp")
                FileOutputStream(tmp).use { it.write(bytes) }
                val exported = exportCompletedPartFile(appCtx, tmp, baseName, mime)
                runCatching { tmp.delete() }
                if (exported != null) {
                    val id = nextTaskId()
                    if (!incognito) {
                        YuePrefsClient.upsertDownload(
                            appCtx,
                            YuePrefsClient.DownloadRecord(
                                id, exported.third, "data://", exported.first.toString(), mime,
                                exported.second, exported.second, STATUS_COMPLETED, false, refererUrl, ""
                            )
                        )
                    }
                    postCompletedNotification(appCtx, id, exported.third, exported.first, mime)
                } else {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        Toast.makeText(appCtx, appCtx.getString(R.string.download_failed), Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Exception) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(appCtx, appCtx.getString(R.string.download_failed), Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
        Toast.makeText(ctx, ctx.getString(R.string.download_started), Toast.LENGTH_SHORT).show()
    }

    fun handleBlobChunk(
        ctx: Context,
        transferId: String,
        filename: String,
        mimeType: String,
        pageUrl: String,
        base64Chunk: String,
        isDone: Boolean,
        isError: Boolean,
        incognito: Boolean = false
    ) {
        val appCtx = ctx.applicationContext
        val notifyFail = {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(appCtx, appCtx.getString(R.string.download_failed), Toast.LENGTH_SHORT).show()
            }
        }
        blobExecutor.execute {
            if (isError) {
                activeBlobs.remove(transferId)?.let { t ->
                    runCatching { t.out?.close() }
                    runCatching { t.file.delete() }
                }
                notifyFail()
                return@execute
            }
            val transfer = activeBlobs.getOrPut(transferId) {
                val safeName = sanitizeFileName(filename.ifBlank { resolveSmartFileName("https://local.blob/file", "", mimeType, "") })
                val tmp = File(partDir(appCtx), "blob_${transferId.replace(Regex("[^A-Za-z0-9_-]"), "_")}.tmp")
                val fos = runCatching { FileOutputStream(tmp, false) }.getOrNull()
                BlobTransfer(tmp, fos, safeName, mimeType.ifBlank { guessMimeFromName(safeName) }, pageUrl, fos == null)
            }
            if (transfer.failed) {
                if (isDone) {
                    activeBlobs.remove(transferId)
                    runCatching { transfer.file.delete() }
                    notifyFail()
                }
                return@execute
            }
            if (base64Chunk.isNotEmpty()) {
                try {
                    val bytes = android.util.Base64.decode(base64Chunk, android.util.Base64.DEFAULT)
                    transfer.out?.write(bytes)
                } catch (_: Exception) {
                    transfer.failed = true
                    activeBlobs.remove(transferId)
                    runCatching { transfer.out?.close() }
                    runCatching { transfer.file.delete() }
                    notifyFail()
                    return@execute
                }
            }
            if (isDone) {
                activeBlobs.remove(transferId)
                try {
                    transfer.out?.flush()
                    transfer.out?.close()
                    val exported = exportCompletedPartFile(appCtx, transfer.file, transfer.filename, transfer.mimeType)
                    runCatching { transfer.file.delete() }
                    if (exported != null) {
                        val id = nextTaskId()
                        if (!incognito) {
                            YuePrefsClient.upsertDownload(
                                appCtx,
                                YuePrefsClient.DownloadRecord(
                                    id, exported.third, transfer.pageUrl, exported.first.toString(), transfer.mimeType,
                                    exported.second, exported.second, STATUS_COMPLETED, false, transfer.pageUrl, ""
                                )
                            )
                        }
                        postCompletedNotification(appCtx, id, exported.third, exported.first, transfer.mimeType)
                    } else {
                        notifyFail()
                    }
                } catch (_: Exception) {
                    runCatching { transfer.out?.close() }
                    runCatching { transfer.file.delete() }
                    notifyFail()
                }
            }
        }
    }

    /** Copies finished `.part` into public `MediaStore.Downloads` (API 29+) or `filesDir/downloads` with collision-free naming. */
    fun exportCompletedPartFile(ctx: Context, srcPart: File, rawFilename: String, mimeType: String): Triple<Uri, Long, String>? {
        val cleanName = sanitizeFileName(rawFilename)
        val dot = cleanName.lastIndexOf('.')
        val stem = if (dot > 0) cleanName.substring(0, dot) else cleanName
        val ext = if (dot > 0) cleanName.substring(dot) else ""
        val mime = mimeType.ifBlank { guessMimeFromName(cleanName) }

        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = ctx.contentResolver
            val candidateName = resolveAvailableDownloadsName(ctx, stem, ext)
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, candidateName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return null
            var written = 0L
            return try {
                val os = resolver.openOutputStream(uri) ?: run {
                    runCatching { resolver.delete(uri, null, null) }
                    return null
                }
                os.use { out ->
                    FileInputStream(srcPart).use { input ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            written += n
                        }
                        out.flush()
                    }
                }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                Triple(uri, written, candidateName)
            } catch (_: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                null
            }
        } else {
            val dir = File(ctx.filesDir, "downloads").apply { mkdirs() }
            var target = File(dir, cleanName)
            var idx = 1
            while (target.exists()) {
                target = File(dir, "$stem ($idx)$ext")
                idx++
            }
            FileInputStream(srcPart).use { input ->
                FileOutputStream(target).use { out ->
                    input.copyTo(out, 16 * 1024)
                }
            }
            return Triple(YueDownloadsFileProvider.uriForFile(ctx, target), target.length(), target.name)
        }
    }

    private fun resolveAvailableDownloadsName(ctx: Context, stem: String, ext: String): String {
        if (Build.VERSION.SDK_INT < 29) return "$stem$ext"
        var candidate = "$stem$ext"
        var idx = 1
        while (idx <= 99) {
            val exists = try {
                ctx.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                    "${MediaStore.Downloads.DISPLAY_NAME} = ?",
                    arrayOf(candidate),
                    null
                )?.use { it.moveToFirst() } ?: false
            } catch (_: Exception) {
                false
            }
            if (!exists) return candidate
            candidate = "$stem ($idx)$ext"
            idx++
        }
        return "${stem}_${System.currentTimeMillis()}$ext"
    }

    fun probeRemoteMetaQuick(ctx: Context, url: String, referer: String, incognito: Boolean): RemoteProbeMeta? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        var conn: HttpURLConnection? = null
        return try {
            var current = url
            var hops = 0
            while (hops < 5) {
                if (!current.startsWith("http://") && !current.startsWith("https://")) return null
                conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "HEAD"
                    connectTimeout = 1300
                    readTimeout = 1300
                    setRequestProperty("User-Agent", UserAgentManager.cleanMobileUserAgent(ctx))
                    if (referer.isNotEmpty()) setRequestProperty("Referer", referer)
                    if (!incognito && current.startsWith("https://") &&
                        YueNative.nativeExtractOrigin(current) == YueNative.nativeExtractOrigin(referer)
                    ) {
                        CookieManager.getInstance().getCookie(current)?.takeIf { it.isNotEmpty() }?.let {
                            setRequestProperty("Cookie", it)
                        }
                    }
                }
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location").orEmpty()
                    conn.disconnect()
                    conn = null
                    if (loc.isEmpty()) return null
                    current = URL(URL(current), loc).toString()
                    hops++
                    continue
                }
                if (code !in 200..299) return null
                val len = if (Build.VERSION.SDK_INT >= 24) conn.contentLengthLong else conn.contentLength.toLong()
                val mime = conn.contentType?.substringBefore(';')?.trim().orEmpty()
                val cd = conn.getHeaderField("Content-Disposition").orEmpty()
                val name = resolveSmartFileName(current, cd, mime, "")
                return RemoteProbeMeta(name, mime, len.coerceAtLeast(0L))
            }
            null
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun resolveSmartFileName(url: String, contentDisposition: String, mimeType: String, preferred: String): String {
        val rfcName = parseRfc5987FileName(contentDisposition)
        val raw = when {
            preferred.isNotBlank() -> preferred
            rfcName.isNotBlank() -> rfcName
            else -> URLUtil.guessFileName(url, contentDisposition, mimeType)
        }
        var clean = sanitizeFileName(raw)
        val cleanMime = mimeType.substringBefore(';').trim().lowercase()
        val extFromMime = MimeTypeMap.getSingleton().getExtensionFromMimeType(cleanMime)
        if ((clean.endsWith(".bin", ignoreCase = true) || !clean.contains('.')) &&
            !extFromMime.isNullOrBlank() && extFromMime != "bin"
        ) {
            val base = clean.substringBeforeLast('.')
            clean = "$base.$extFromMime"
        }
        return clean.ifBlank { "yue_download" }
    }

    private fun parseRfc5987FileName(cd: String): String {
        if (cd.isEmpty()) return ""
        val starMatch = Regex("filename\\*\\s*=\\s*UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(cd)
        if (starMatch != null) {
            return runCatching { URLDecoder.decode(starMatch.groupValues[1].trim('"', ' '), "UTF-8") }.getOrDefault("")
        }
        val stdMatch = Regex("filename\\s*=\\s*\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(cd)
        return stdMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    fun sanitizeFileName(name: String): String =
        name.trim()
            .replace(Regex("[/\\\\:*?\"<>|\\x00-\\x1F]"), "_")
            .take(140)
            .ifBlank { "yue_download" }

    fun guessMimeFromName(filename: String): String {
        val ext = filename.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "apk" -> "application/vnd.android.package-archive"
            "pdf" -> "application/pdf"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "zip" -> "application/zip"
            "txt" -> "text/plain"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        return when {
            bytes >= 1024L * 1024L * 1024L -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
            bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }

    fun formatSpeed(bps: Long): String = "${formatSize(bps)}/s"

    fun formatEta(totalBytes: Long, downloadedBytes: Long, speedBps: Long): String {
        if (totalBytes <= 0L || speedBps <= 0L || downloadedBytes >= totalBytes) return ""
        val sec = ((totalBytes - downloadedBytes) / speedBps).coerceAtLeast(1L)
        return when {
            sec < 60L -> "${sec}s"
            sec < 3600L -> "${sec / 60L}m ${sec % 60L}s"
            else -> "${sec / 3600L}h ${(sec % 3600L) / 60L}m"
        }
    }

    fun postCompletedNotification(ctx: Context, taskId: Long, filename: String, fileUri: Uri, mime: String) {
        val appCtx = ctx.applicationContext
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(
                    "yue_downloads_done",
                    appCtx.getString(R.string.download_notif_complete),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { setShowBadge(true) }
            )
        }
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(fileUri, mime.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val pi = PendingIntent.getActivity(
            appCtx,
            (taskId and 0x7FFF).toInt() + 200,
            viewIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(appCtx, "yue_downloads_done")
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(appCtx)
        }
        val notif = builder
            .setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(filename)
            .setContentText(appCtx.getString(R.string.download_notif_complete))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(9200 + ((taskId and 0x3FFF).toInt()), notif)
        } catch (_: RuntimeException) {
        }
    }

    private fun launchServiceIntent(appCtx: Context, intent: Intent) {
        try {
            if (!YueDownloadService.isRunning && Build.VERSION.SDK_INT >= 26) {
                appCtx.startForegroundService(intent)
            } else {
                appCtx.startService(intent)
            }
        } catch (_: RuntimeException) {
            try { appCtx.startService(intent) } catch (_: RuntimeException) {}
        }
    }
}
