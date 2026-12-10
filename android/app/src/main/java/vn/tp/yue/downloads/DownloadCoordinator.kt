package vn.tp.yue.downloads

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.webkit.CookieManager
import android.widget.Toast
import vn.tp.yue.R
import vn.tp.yue.core.UserAgentManager
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Unified Download Coordinator:
 * - Standard files -> Android DownloadManager (same-origin cookie guard)
 * - HLS `.m3u8` streams -> Rust `nativeHlsDownloadToFd` streaming AES-128 decrypt directly into
 *   MediaStore.Downloads (`IS_PENDING=1` -> `0`) on API 29+ or `YueDownloadsFileProvider` on API 24-28
 * - Persists records via `YueDataProvider` (synchronized across main and `:incognito` processes!)
 */
object DownloadCoordinator {

    private val hlsSeq = AtomicLong(-System.currentTimeMillis())
    val activeHlsProgress = ConcurrentHashMap<Long, Pair<Int, Long>>() // taskId -> (percent, bytes)

    fun startDirectDownload(
        ctx: Context,
        url: String,
        filename: String,
        refererUrl: String,
        mimeType: String,
        incognito: Boolean
    ) {
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return
        val safeName = filename.ifBlank { "yue_download" }.replace(Regex("[/\\\\:*?\"<>|]"), "_")
        val req = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(safeName)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            if (Build.VERSION.SDK_INT >= 29) {
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeName)
            } else {
                setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_DOWNLOADS, safeName)
            }
            addRequestHeader("User-Agent", UserAgentManager.cleanMobileUserAgent(ctx))
            if (refererUrl.isNotEmpty()) addRequestHeader("Referer", refererUrl)
            // Same-origin HTTPS-only cookie guard
            if (!incognito && url.startsWith("https://") &&
                YueNative.nativeExtractOrigin(url) == YueNative.nativeExtractOrigin(refererUrl)
            ) {
                CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotEmpty() }?.let {
                    addRequestHeader("Cookie", it)
                }
            }
        }
        val id = try {
            dm.enqueue(req)
        } catch (_: RuntimeException) {
            Toast.makeText(ctx, ctx.getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
            return
        }
        YuePrefsClient.upsertDownload(
            ctx,
            YuePrefsClient.DownloadRecord(
                externalId = id,
                filename = safeName,
                url = url,
                localUri = "",
                mimeType = mimeType,
                totalBytes = 0L,
                downloadedBytes = 0L,
                status = 0,
                isHls = false
            )
        )
        Toast.makeText(ctx, ctx.getString(R.string.download_started), Toast.LENGTH_SHORT).show()
    }

    fun startHlsDownload(
        ctx: Context,
        playlistUrl: String,
        suggestedName: String,
        refererUrl: String,
        incognito: Boolean
    ) {
        val appCtx = ctx.applicationContext
        val taskId = hlsSeq.decrementAndGet()
        val baseName = suggestedName
            .substringBeforeLast('.')
            .replace(Regex("[/\\\\:*?\"<>|]"), "_")
            .ifBlank { "yue_video_${System.currentTimeMillis()}" }
        val initialFileName = "$baseName.mp4"

        val cookie = if (!incognito && playlistUrl.startsWith("https://")) {
            CookieManager.getInstance().getCookie(refererUrl) ?: ""
        } else ""
        val ua = UserAgentManager.cleanMobileUserAgent(appCtx)

        activeHlsProgress[taskId] = 0 to 0L
        YuePrefsClient.upsertDownload(
            appCtx,
            YuePrefsClient.DownloadRecord(
                externalId = taskId,
                filename = initialFileName,
                url = playlistUrl,
                localUri = "",
                mimeType = "video/mp4",
                totalBytes = 0L,
                downloadedBytes = 0L,
                status = 0,
                isHls = true
            )
        )
        Toast.makeText(ctx, ctx.getString(R.string.download_started), Toast.LENGTH_SHORT).show()

        Thread({
            var mediaUri: Uri? = null
            var fallbackFile: File? = null
            var pfd: ParcelFileDescriptor? = null
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, initialFileName)
                        put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    mediaUri = appCtx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    pfd = mediaUri?.let { appCtx.contentResolver.openFileDescriptor(it, "rw") }
                } else {
                    val dir = File(appCtx.filesDir, "downloads").apply { mkdirs() }
                    var target = File(dir, initialFileName)
                    var suffix = 1
                    while (target.exists()) {
                        target = File(dir, "${baseName}_${suffix++}.mp4")
                    }
                    target.createNewFile()
                    fallbackFile = target
                    pfd = ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_WRITE)
                }

                val activePfd = pfd ?: throw IllegalStateException("Cannot create output file")
                val resultStr = YueNative.nativeHlsDownloadToFd(
                    taskId,
                    playlistUrl,
                    refererUrl,
                    cookie,
                    ua,
                    activePfd.fd,
                    object : YueNative.HlsProgressCallback {
                        override fun onProgress(percent: Int, bytesWritten: Long) {
                            activeHlsProgress[taskId] = percent to bytesWritten
                        }
                    }
                )
                activePfd.close()
                pfd = null

                if (resultStr.startsWith("OK\t")) {
                    val parts = resultStr.split('\t')
                    val totalBytes = parts.getOrNull(1)?.toLongOrNull() ?: 0L
                    val isFmp4 = parts.getOrNull(2) == "1"
                    val finalMime = if (isFmp4) "video/mp4" else "video/mp2t"
                    val finalUriStr = if (Build.VERSION.SDK_INT >= 29 && mediaUri != null) {
                        val doneCv = ContentValues().apply {
                            put(MediaStore.Downloads.IS_PENDING, 0)
                            put(MediaStore.Downloads.MIME_TYPE, finalMime)
                        }
                        appCtx.contentResolver.update(mediaUri, doneCv, null, null)
                        mediaUri.toString()
                    } else if (fallbackFile != null) {
                        YueDownloadsFileProvider.uriForFile(appCtx, fallbackFile).toString()
                    } else ""

                    YuePrefsClient.upsertDownload(
                        appCtx,
                        YuePrefsClient.DownloadRecord(
                            externalId = taskId,
                            filename = fallbackFile?.name ?: initialFileName,
                            url = playlistUrl,
                            localUri = finalUriStr,
                            mimeType = finalMime,
                            totalBytes = totalBytes,
                            downloadedBytes = totalBytes,
                            status = 1,
                            isHls = true
                        )
                    )
                } else {
                    cleanupPendingOutput(appCtx, mediaUri, fallbackFile)
                    YuePrefsClient.upsertDownload(
                        appCtx,
                        YuePrefsClient.DownloadRecord(
                            externalId = taskId,
                            filename = initialFileName,
                            url = playlistUrl,
                            localUri = "",
                            mimeType = "video/mp4",
                            totalBytes = 0L,
                            downloadedBytes = 0L,
                            status = 2,
                            isHls = true
                        )
                    )
                }
            } catch (_: Exception) {
                try { pfd?.close() } catch (_: Exception) {}
                cleanupPendingOutput(appCtx, mediaUri, fallbackFile)
                YuePrefsClient.upsertDownload(
                    appCtx,
                    YuePrefsClient.DownloadRecord(
                        externalId = taskId,
                        filename = initialFileName,
                        url = playlistUrl,
                        localUri = "",
                        mimeType = "video/mp4",
                        totalBytes = 0L,
                        downloadedBytes = 0L,
                        status = 2,
                        isHls = true
                    )
                )
            } finally {
                activeHlsProgress.remove(taskId)
            }
        }, "YueHlsWorker-$taskId").apply {
            isDaemon = true
            start()
        }
    }

    fun cancelAndDelete(ctx: Context, rec: YuePrefsClient.DownloadRecord) {
        if (rec.isHls && rec.externalId < 0L) {
            YueNative.nativeHlsCancel(rec.externalId)
            activeHlsProgress.remove(rec.externalId)
        } else if (rec.externalId > 0L) {
            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            try { dm?.remove(rec.externalId) } catch (_: RuntimeException) {}
        }
        YuePrefsClient.deleteDownload(ctx, rec.externalId)
    }

    private fun cleanupPendingOutput(ctx: Context, mediaUri: Uri?, fallbackFile: File?) {
        if (mediaUri != null) {
            try { ctx.contentResolver.delete(mediaUri, null, null) } catch (_: RuntimeException) {}
        }
        fallbackFile?.delete()
    }
}
