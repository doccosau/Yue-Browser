package vn.tp.yue.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.StatFs
import android.provider.MediaStore
import android.webkit.CookieManager
import vn.tp.yue.R
import vn.tp.yue.core.UserAgentManager
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Chromium/Via-grade Background Download ForegroundService (`foregroundServiceType="dataSync"`):
 * - Multi-thread HTTP Range acceleration (1 / 4 / 8 connections) via lock-free FileChannel positional writes
 * - True Pause / Resume across both single-stream and multi-segment downloads (persisted `.part` + `.meta`)
 * - Redirect chain following (same-origin HTTPS-only cookies, scheme guard)
 * - Runs Rust HLS `.m3u8` downloads under ForegroundService protection
 * - Real-time progress notifications with Pause/Cancel & click-to-open completion notifications
 */
class YueDownloadService : Service() {

    private data class SegState(
        val start: Long,
        @Volatile var cur: Long,
        val end: Long
    )

    private class TaskControl(
        val taskId: Long,
        val url: String,
        val filename: String,
        val refererUrl: String,
        val mimeType: String,
        val incognito: Boolean,
        val isHls: Boolean,
        val partPath: String,
        val audioUrl: String = "",
        val audioOnly: Boolean = false,
        val cancelFlag: AtomicBoolean = AtomicBoolean(false),
        @Volatile var pauseRequested: Boolean = false,
        @Volatile var cancelRequested: Boolean = false
    )

    private val queueExecutor = Executors.newFixedThreadPool(3)
    private val segmentPool = Executors.newCachedThreadPool()
    private val activeTasks = ConcurrentHashMap<Long, TaskControl>()
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile
    private var lastNotifUpdateMs = 0L

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureChannels()
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Yue:DownloadService").apply {
            setReferenceCounted(false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                val filename = intent.getStringExtra(EXTRA_FILENAME).orEmpty()
                val referer = intent.getStringExtra(EXTRA_REFERER).orEmpty()
                val mime = intent.getStringExtra(EXTRA_MIME).orEmpty()
                val incognito = intent.getBooleanExtra(EXTRA_INCOGNITO, false)
                val isHls = intent.getBooleanExtra(EXTRA_IS_HLS, false)
                val partPath = intent.getStringExtra(EXTRA_PART_PATH).orEmpty()
                val audioUrl = intent.getStringExtra(EXTRA_AUDIO_URL).orEmpty()
                val audioOnly = intent.getBooleanExtra(EXTRA_AUDIO_ONLY, false)
                if (taskId != 0L && url.isNotEmpty() && !activeTasks.containsKey(taskId)) {
                    cancelTaskStateNotif(taskId)
                    val ctrl = TaskControl(taskId, url, filename, referer, mime, incognito, isHls, partPath, audioUrl, audioOnly)
                    activeTasks[taskId] = ctrl
                    acquireWakeLock()
                    DownloadCoordinator.updateLiveProgress(
                        taskId,
                        DownloadCoordinator.LiveProgress(0, 0L, 0L, 0L, DownloadCoordinator.STATUS_QUEUED, filename, mime)
                    )
                    promoteForeground(buildTaskProgressNotification(ctrl))
                    queueExecutor.execute {
                        if (isHls) executeHlsTask(ctrl) else executeHttpTask(ctrl)
                    }
                }
            }
            ACTION_PAUSE -> {
                val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
                activeTasks[taskId]?.let { ctrl ->
                    ctrl.pauseRequested = true
                    ctrl.cancelFlag.set(true)
                    if (ctrl.isHls) {
                        YueNative.nativeHlsCancel(taskId)
                        YueNative.nativeHlsCancel(taskId - 10_000_000L)
                    }
                }
            }
            ACTION_CANCEL -> {
                val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
                cancelTaskStateNotif(taskId)
                val ctrl = activeTasks[taskId]
                if (ctrl != null) {
                    ctrl.cancelRequested = true
                    ctrl.cancelFlag.set(true)
                    if (ctrl.isHls) {
                        YueNative.nativeHlsCancel(taskId)
                        YueNative.nativeHlsCancel(taskId - 10_000_000L)
                    }
                } else {
                    val partPath = intent.getStringExtra(EXTRA_PART_PATH).orEmpty().ifEmpty {
                        DownloadCoordinator.findRecordById(applicationContext, taskId)?.partPath.orEmpty()
                    }
                    if (partPath.isNotEmpty()) cleanupPartFiles(File(partPath))
                    DownloadCoordinator.deleteRecord(applicationContext, taskId)
                    DownloadCoordinator.removeLiveProgress(taskId)
                    if (activeTasks.isEmpty()) stopSelf()
                }
            }
            ACTION_PAUSE_ALL -> {
                for (ctrl in activeTasks.values) {
                    ctrl.pauseRequested = true
                    ctrl.cancelFlag.set(true)
                    if (ctrl.isHls) {
                        YueNative.nativeHlsCancel(ctrl.taskId)
                        YueNative.nativeHlsCancel(ctrl.taskId - 10_000_000L)
                    }
                }
            }
            ACTION_CANCEL_ALL -> {
                for (ctrl in activeTasks.values) {
                    ctrl.cancelRequested = true
                    ctrl.cancelFlag.set(true)
                    if (ctrl.isHls) {
                        YueNative.nativeHlsCancel(ctrl.taskId)
                        YueNative.nativeHlsCancel(ctrl.taskId - 10_000_000L)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun executeHttpTask(ctrl: TaskControl) {
        val partFile = File(ctrl.partPath.ifEmpty { File(DownloadCoordinator.partDir(this), "dl_${ctrl.taskId}.part").absolutePath })
        partFile.parentFile?.mkdirs()
        val metaFile = File(partFile.parentFile, "${partFile.name}.meta")
        val ua = UserAgentManager.cleanMobileUserAgent(applicationContext)

        var resolvedUrl = ctrl.url
        var finalName = ctrl.filename
        var finalMime = ctrl.mimeType.ifBlank { "application/octet-stream" }
        var totalBytes = 0L
        var acceptRanges = false
        var etag = ""
        var savedSegments: List<SegState>? = null

        try {
            DownloadCoordinator.updateLiveProgress(
                ctrl.taskId,
                DownloadCoordinator.LiveProgress(0, partFile.length(), 0L, 0L, DownloadCoordinator.STATUS_RUNNING, finalName, finalMime)
            )
            DownloadCoordinator.recordOrUpsert(
                applicationContext,
                YuePrefsClient.DownloadRecord(
                    ctrl.taskId, finalName, ctrl.url, "", finalMime,
                    0L, partFile.length(), DownloadCoordinator.STATUS_RUNNING, false, ctrl.refererUrl, partFile.absolutePath
                ),
                ctrl.incognito
            )
            refreshProgressNotification(force = true)

            // Restore saved resume metadata if available
            val loadedMeta = readMeta(metaFile)
            if (loadedMeta != null && partFile.exists()) {
                resolvedUrl = loadedMeta.finalUrl.ifBlank { ctrl.url }
                totalBytes = loadedMeta.totalBytes
                etag = loadedMeta.etag
                savedSegments = loadedMeta.segments
                acceptRanges = loadedMeta.segments.isNotEmpty()
            } else {
                // Probe remote metadata (redirects, size, Accept-Ranges, real filename)
                val probe = probeRemote(ctrl.url, ctrl.refererUrl, ctrl.incognito, ua)
                if (probe != null) {
                    resolvedUrl = probe.finalUrl
                    totalBytes = probe.totalBytes
                    acceptRanges = probe.acceptRanges
                    etag = probe.etag
                    if (probe.mimeType.isNotBlank() && probe.mimeType != "application/octet-stream") {
                        finalMime = probe.mimeType
                    }
                    val noExt = !finalName.contains('.') || finalName == "yue_download"
                    if (probe.suggestedName.isNotBlank() && (finalName.endsWith(".bin", ignoreCase = true) || noExt)) {
                        finalName = probe.suggestedName
                    }
                }
            }

            if (totalBytes > 0L) {
                val avail = runCatching { StatFs(partFile.parentFile!!.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
                if (avail < totalBytes + (totalBytes / 4L) + 4L * 1024L * 1024L) {
                    throw IOException(getString(R.string.download_no_space))
                }
            }

            val maxThreads = YuePrefsClient.getInt(applicationContext, YuePrefsClient.KEY_DOWNLOAD_THREADS, 4).coerceIn(1, 8)
            var activeSegs: List<SegState>? = savedSegments
            var success = false

            if (acceptRanges && totalBytes >= MULTI_THRESHOLD_BYTES && (maxThreads > 1 || savedSegments != null)) {
                val segs = savedSegments ?: buildInitialSegments(totalBytes, maxThreads)
                activeSegs = segs
                success = runMultiSegmentDownload(ctrl, resolvedUrl, finalName, finalMime, partFile, metaFile, totalBytes, etag, ua, segs)
                if (!success && !ctrl.cancelFlag.get()) {
                    // Remove sparse pre-allocated multi-segment file so single-stream fallback never mistakes zero-holes for completed data
                    cleanupPartFiles(partFile)
                }
            }

            if (!success && !ctrl.cancelFlag.get()) {
                // Clean fallback to reliable single HTTP stream (supports Range resume too)
                success = runSingleStreamDownload(ctrl, resolvedUrl, finalName, finalMime, partFile, metaFile, totalBytes, acceptRanges, etag, ua)
            }

            if (ctrl.cancelRequested) {
                cleanupPartFiles(partFile)
                DownloadCoordinator.deleteRecord(applicationContext, ctrl.taskId)
                cancelTaskProgressNotif(ctrl.taskId)
                return
            }

            if (ctrl.pauseRequested) {
                val dl = currentDownloadedBytes(partFile, activeSegs)
                DownloadCoordinator.recordOrUpsert(
                    applicationContext,
                    YuePrefsClient.DownloadRecord(
                        ctrl.taskId, finalName, ctrl.url, "", finalMime,
                        totalBytes, dl, DownloadCoordinator.STATUS_PAUSED, false, ctrl.refererUrl, partFile.absolutePath
                    ),
                    ctrl.incognito
                )
                postPausedOrFailedNotification(ctrl.taskId, finalName, totalBytes, dl, isFailed = false)
                return
            }

            if (success && partFile.exists() && (totalBytes == 0L || partFile.length() > 0L)) {
                val exported = DownloadCoordinator.exportCompletedPartFile(applicationContext, partFile, finalName, finalMime)
                if (exported != null) {
                    cleanupPartFiles(partFile)
                    val writtenBytes = exported.second
                    DownloadCoordinator.recordOrUpsert(
                        applicationContext,
                        YuePrefsClient.DownloadRecord(
                            ctrl.taskId, exported.third, ctrl.url, exported.first.toString(), finalMime,
                            writtenBytes, writtenBytes, DownloadCoordinator.STATUS_COMPLETED, false, ctrl.refererUrl, ""
                        ),
                        ctrl.incognito
                    )
                    cancelTaskProgressNotif(ctrl.taskId)
                    DownloadCoordinator.postCompletedNotification(applicationContext, ctrl.taskId, exported.third, exported.first, finalMime)
                    return
                }
            }

            DownloadCoordinator.recordOrUpsert(
                applicationContext,
                YuePrefsClient.DownloadRecord(
                    ctrl.taskId, finalName, ctrl.url, "", finalMime,
                    totalBytes, partFile.length(), DownloadCoordinator.STATUS_FAILED, false, ctrl.refererUrl, partFile.absolutePath
                ),
                ctrl.incognito
            )
            postPausedOrFailedNotification(ctrl.taskId, finalName, totalBytes, partFile.length(), isFailed = true)
        } catch (_: Exception) {
            if (!ctrl.cancelRequested && !ctrl.pauseRequested) {
                DownloadCoordinator.recordOrUpsert(
                    applicationContext,
                    YuePrefsClient.DownloadRecord(
                        ctrl.taskId, finalName, ctrl.url, "", finalMime,
                        totalBytes, partFile.length(), DownloadCoordinator.STATUS_FAILED, false, ctrl.refererUrl, partFile.absolutePath
                    ),
                    ctrl.incognito
                )
                postPausedOrFailedNotification(ctrl.taskId, finalName, totalBytes, partFile.length(), isFailed = true)
            }
        } finally {
            finishTask(ctrl.taskId)
        }
    }

    private fun runMultiSegmentDownload(
        ctrl: TaskControl,
        urlStr: String,
        filename: String,
        mime: String,
        partFile: File,
        metaFile: File,
        totalBytes: Long,
        etag: String,
        ua: String,
        segments: List<SegState>
    ): Boolean {
        return try {
            RandomAccessFile(partFile, "rw").use { raf ->
                if (raf.length() != totalBytes) raf.setLength(totalBytes)
                val channel = raf.channel
                val doneSum = AtomicLong(segments.sumOf { (it.cur - it.start).coerceAtLeast(0L) })
                val lastSpeedSampleBytes = AtomicLong(doneSum.get())
                val lastSpeedSampleMs = AtomicLong(System.currentTimeMillis())
                val lastSpeedBps = AtomicLong(0L)
                val lastMetaWriteMs = AtomicLong(0L)
                val metaLock = Any()
                val activeSegments = segments.filter { it.cur <= it.end }
                if (activeSegments.isEmpty()) return true

                val latch = CountDownLatch(activeSegments.size)
                val failures = AtomicInteger(0)

                for (seg in activeSegments) {
                    segmentPool.execute {
                        try {
                            var ok = false
                            var attempt = 0
                            while (attempt < 3 && !ok && !ctrl.cancelFlag.get()) {
                                attempt++
                                ok = downloadSegmentIntoChannel(
                                    ctrl, urlStr, ua, etag, seg, segments, channel, totalBytes,
                                    doneSum, lastSpeedSampleBytes, lastSpeedSampleMs, lastSpeedBps,
                                    lastMetaWriteMs, metaLock, metaFile, filename, mime
                                )
                                if (!ok && !ctrl.cancelFlag.get()) {
                                    try { Thread.sleep(450L * attempt) } catch (_: InterruptedException) {}
                                }
                            }
                            if (!ok && !ctrl.cancelFlag.get()) failures.incrementAndGet()
                        } finally {
                            latch.countDown()
                        }
                    }
                }
                latch.await()
                channel.force(true)
                synchronized(metaLock) { writeMeta(metaFile, urlStr, totalBytes, etag, segments) }
                failures.get() == 0 && !ctrl.cancelFlag.get() && segments.all { it.cur > it.end }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun downloadSegmentIntoChannel(
        ctrl: TaskControl,
        urlStr: String,
        ua: String,
        etag: String,
        seg: SegState,
        allSegments: List<SegState>,
        channel: FileChannel,
        totalBytes: Long,
        doneSum: AtomicLong,
        lastSpeedBytes: AtomicLong,
        lastSpeedMs: AtomicLong,
        lastSpeedBps: AtomicLong,
        lastMetaMs: AtomicLong,
        metaLock: Any,
        metaFile: File,
        filename: String,
        mime: String
    ): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            val rangeHeader = "bytes=${seg.cur}-${seg.end}"
            conn = openRedirectAware(urlStr, ctrl.refererUrl, ctrl.incognito, ua, "GET", rangeHeader, etag) ?: return false
            if (conn.responseCode != HttpURLConnection.HTTP_PARTIAL) {
                return false
            }
            val buf = ByteArray(16 * 1024)
            conn.inputStream.use { input ->
                while (!ctrl.cancelFlag.get() && seg.cur <= seg.end) {
                    val maxRead = ((seg.end - seg.cur) + 1L).coerceAtMost(buf.size.toLong()).toInt()
                    val n = input.read(buf, 0, maxRead)
                    if (n <= 0) break
                    val bb = ByteBuffer.wrap(buf, 0, n)
                    var writeOffset = seg.cur
                    synchronized(channel) {
                        while (bb.hasRemaining()) {
                            val written = channel.write(bb, writeOffset)
                            writeOffset += written
                        }
                    }
                    seg.cur += n
                    val totalDone = doneSum.addAndGet(n.toLong())
                    reportProgressTick(
                        ctrl.taskId, totalDone, totalBytes, filename, mime,
                        lastSpeedBytes, lastSpeedMs, lastSpeedBps
                    )
                    val now = System.currentTimeMillis()
                    if (now - lastMetaMs.get() >= 1_500L) {
                        synchronized(metaLock) {
                            if (now - lastMetaMs.get() >= 1_500L) {
                                lastMetaMs.set(now)
                                writeMeta(metaFile, urlStr, totalBytes, etag, allSegments)
                            }
                        }
                    }
                }
            }
            seg.cur > seg.end
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun runSingleStreamDownload(
        ctrl: TaskControl,
        urlStr: String,
        filename: String,
        mime: String,
        partFile: File,
        metaFile: File,
        knownTotal: Long,
        canResume: Boolean,
        etag: String,
        ua: String
    ): Boolean {
        if (metaFile.exists()) metaFile.delete()
        var existing = if (canResume && partFile.exists()) partFile.length() else 0L
        if (knownTotal > 0L && existing >= knownTotal) {
            return true
        }
        var conn: HttpURLConnection? = null
        return try {
            val rangeHdr = if (existing > 0L) "bytes=$existing-" else null
            conn = openRedirectAware(urlStr, ctrl.refererUrl, ctrl.incognito, ua, "GET", rangeHdr, etag) ?: return false
            val code = conn.responseCode
            if (code !in 200..299) return false
            val append = (code == HttpURLConnection.HTTP_PARTIAL && existing > 0L)
            if (!append) existing = 0L

            val contentLen = conn.contentLengthLongCompat()
            val total = when {
                append && contentLen > 0L -> existing + contentLen
                contentLen > 0L -> contentLen
                knownTotal > 0L -> knownTotal
                else -> 0L
            }
            val done = AtomicLong(existing)
            val lastSpeedBytes = AtomicLong(existing)
            val lastSpeedMs = AtomicLong(System.currentTimeMillis())
            val lastSpeedBps = AtomicLong(0L)

            val buf = ByteArray(16 * 1024)
            FileOutputStream(partFile, append).use { out ->
                conn.inputStream.use { input ->
                    while (!ctrl.cancelFlag.get()) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        val curDone = done.addAndGet(n.toLong())
                        reportProgressTick(ctrl.taskId, curDone, total, filename, mime, lastSpeedBytes, lastSpeedMs, lastSpeedBps)
                    }
                }
                out.flush()
            }
            !ctrl.cancelFlag.get() && (total <= 0L || done.get() >= total)
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun executeHlsTask(ctrl: TaskControl) {
        val partDir = DownloadCoordinator.partDir(applicationContext)
        val tmpPrimary = File(partDir, "hls_${ctrl.taskId}_v.tmp")
        val tmpAudio = if (ctrl.audioUrl.isNotEmpty() && !ctrl.audioOnly) File(partDir, "hls_${ctrl.taskId}_a.tmp") else null
        val tmpMuxed = File(partDir, "hls_${ctrl.taskId}_mux.mp4")

        val baseName = ctrl.filename.substringBeforeLast('.').ifBlank { "yue_video_${System.currentTimeMillis()}" }
        val initialExt = if (ctrl.audioOnly) "m4a" else "mp4"
        val initialName = "$baseName.$initialExt"
        val initialMime = if (ctrl.audioOnly) "audio/mp4" else "video/mp4"

        try {
            DownloadCoordinator.updateLiveProgress(
                ctrl.taskId,
                DownloadCoordinator.LiveProgress(0, 0L, 0L, 0L, DownloadCoordinator.STATUS_RUNNING, initialName, initialMime)
            )
            DownloadCoordinator.recordOrUpsert(
                applicationContext,
                YuePrefsClient.DownloadRecord(
                    ctrl.taskId, initialName, ctrl.url, "", initialMime,
                    0L, 0L, DownloadCoordinator.STATUS_RUNNING, true, ctrl.refererUrl, ""
                ),
                ctrl.incognito
            )
            refreshProgressNotification(force = true)

            val cookie = if (!ctrl.incognito && ctrl.url.startsWith("https://")) {
                CookieManager.getInstance().getCookie(ctrl.url)?.takeIf { it.isNotEmpty() }
                    ?: CookieManager.getInstance().getCookie(ctrl.refererUrl).orEmpty()
            } else ""
            val ua = UserAgentManager.cleanMobileUserAgent(applicationContext)
            val hasSepAudio = tmpAudio != null

            tmpPrimary.createNewFile()
            val primaryPfd = ParcelFileDescriptor.open(tmpPrimary, ParcelFileDescriptor.MODE_READ_WRITE)
            val resPrimary = try {
                YueNative.nativeHlsDownloadToFd(
                    ctrl.taskId,
                    ctrl.url,
                    ctrl.refererUrl,
                    cookie,
                    ua,
                    primaryPfd.fd,
                    object : YueNative.HlsProgressCallback {
                        override fun onProgress(percent: Int, bytesWritten: Long) {
                            val uiPct = if (hasSepAudio) (percent * 80) / 100 else percent
                            DownloadCoordinator.updateLiveProgress(
                                ctrl.taskId,
                                DownloadCoordinator.LiveProgress(uiPct, bytesWritten, 0L, 0L, DownloadCoordinator.STATUS_RUNNING, initialName, initialMime)
                            )
                            refreshProgressNotification(force = false)
                        }
                    }
                )
            } finally {
                runCatching { primaryPfd.close() }
            }

            if (ctrl.cancelRequested || ctrl.pauseRequested) {
                DownloadCoordinator.deleteRecord(applicationContext, ctrl.taskId)
                cancelTaskProgressNotif(ctrl.taskId)
                return
            }
            if (!resPrimary.startsWith("OK\t")) {
                DownloadCoordinator.recordOrUpsert(
                    applicationContext,
                    YuePrefsClient.DownloadRecord(
                        ctrl.taskId, initialName, ctrl.url, "", initialMime,
                        0L, 0L, DownloadCoordinator.STATUS_FAILED, true, ctrl.refererUrl, ""
                    ),
                    ctrl.incognito
                )
                postPausedOrFailedNotification(ctrl.taskId, initialName, 0L, 0L, isFailed = true)
                return
            }

            val parts = resPrimary.split('\t')
            val isFmp4 = parts.getOrNull(2) == "1"
            var audioDownloaded = false

            if (tmpAudio != null && !ctrl.cancelFlag.get()) {
                val audCookie = if (!ctrl.incognito && ctrl.audioUrl.startsWith("https://")) {
                    CookieManager.getInstance().getCookie(ctrl.audioUrl)?.takeIf { it.isNotEmpty() } ?: cookie
                } else ""
                tmpAudio.createNewFile()
                val audPfd = ParcelFileDescriptor.open(tmpAudio, ParcelFileDescriptor.MODE_READ_WRITE)
                val resAudio = try {
                    YueNative.nativeHlsDownloadToFd(
                        ctrl.taskId - 10_000_000L,
                        ctrl.audioUrl,
                        ctrl.refererUrl,
                        audCookie,
                        ua,
                        audPfd.fd,
                        object : YueNative.HlsProgressCallback {
                            override fun onProgress(percent: Int, bytesWritten: Long) {
                                val uiPct = 80 + ((percent * 18) / 100)
                                DownloadCoordinator.updateLiveProgress(
                                    ctrl.taskId,
                                    DownloadCoordinator.LiveProgress(uiPct, tmpPrimary.length() + bytesWritten, 0L, 0L, DownloadCoordinator.STATUS_RUNNING, initialName, initialMime)
                                )
                                refreshProgressNotification(force = false)
                            }
                        }
                    )
                } finally {
                    runCatching { audPfd.close() }
                }
                if (ctrl.cancelRequested || ctrl.pauseRequested) {
                    DownloadCoordinator.deleteRecord(applicationContext, ctrl.taskId)
                    cancelTaskProgressNotif(ctrl.taskId)
                    return
                }
                audioDownloaded = resAudio.startsWith("OK\t") && tmpAudio.length() > 0L
            }

            // Remux with Android's built-in MediaExtractor + MediaMuxer:
            // - Combines separate video + audio HLS tracks into 1 playable .mp4
            // - Cleanly remuxes compatible .ts streams into .mp4, or saves true .ts extension if raw TS
            val muxOk = try {
                muxHlsStreamsToMp4(tmpPrimary, if (audioDownloaded) tmpAudio else null, tmpMuxed, ctrl.audioOnly)
            } catch (_: Throwable) {
                false
            }

            val (uploadFile, finalOutName, finalOutMime) = when {
                muxOk && tmpMuxed.exists() && tmpMuxed.length() > 0L ->
                    Triple(tmpMuxed, "$baseName.${if (ctrl.audioOnly) "m4a" else "mp4"}", initialMime)
                ctrl.audioOnly ->
                    Triple(tmpPrimary, "$baseName.${if (isFmp4) "m4a" else "ts"}", if (isFmp4) "audio/mp4" else "video/mp2t")
                isFmp4 ->
                    Triple(tmpPrimary, "$baseName.mp4", "video/mp4")
                else ->
                    Triple(tmpPrimary, "$baseName.ts", "video/mp2t")
            }

            val exported = DownloadCoordinator.exportCompletedPartFile(applicationContext, uploadFile, finalOutName, finalOutMime)
            if (exported != null) {
                val (finalUri, writtenBytes, cleanName) = exported
                DownloadCoordinator.recordOrUpsert(
                    applicationContext,
                    YuePrefsClient.DownloadRecord(
                        ctrl.taskId, cleanName, ctrl.url, finalUri.toString(), finalOutMime,
                        writtenBytes, writtenBytes, DownloadCoordinator.STATUS_COMPLETED, true, ctrl.refererUrl, ""
                    ),
                    ctrl.incognito
                )
                cancelTaskProgressNotif(ctrl.taskId)
                DownloadCoordinator.postCompletedNotification(applicationContext, ctrl.taskId, cleanName, finalUri, finalOutMime)
            } else {
                DownloadCoordinator.recordOrUpsert(
                    applicationContext,
                    YuePrefsClient.DownloadRecord(
                        ctrl.taskId, initialName, ctrl.url, "", initialMime,
                        0L, 0L, DownloadCoordinator.STATUS_FAILED, true, ctrl.refererUrl, ""
                    ),
                    ctrl.incognito
                )
                postPausedOrFailedNotification(ctrl.taskId, initialName, 0L, 0L, isFailed = true)
            }
        } catch (_: Exception) {
            if (!ctrl.cancelRequested) {
                DownloadCoordinator.recordOrUpsert(
                    applicationContext,
                    YuePrefsClient.DownloadRecord(
                        ctrl.taskId, initialName, ctrl.url, "", initialMime,
                        0L, 0L, DownloadCoordinator.STATUS_FAILED, true, ctrl.refererUrl, ""
                    ),
                    ctrl.incognito
                )
                postPausedOrFailedNotification(ctrl.taskId, initialName, 0L, 0L, isFailed = true)
            }
        } finally {
            runCatching { tmpPrimary.delete() }
            runCatching { tmpAudio?.delete() }
            runCatching { tmpMuxed.delete() }
            finishTask(ctrl.taskId)
        }
    }

    private fun muxHlsStreamsToMp4(primaryFile: File, separateAudioFile: File?, outFile: File, audioOnly: Boolean): Boolean {
        val sources = ArrayList<Triple<MediaExtractor, Int, MediaFormat>>()
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxStarted = false
        try {
            if (!audioOnly) {
                val vExt = MediaExtractor().apply { setDataSource(primaryFile.absolutePath) }
                var vIdx = -1
                var aInPrimaryIdx = -1
                for (i in 0 until vExt.trackCount) {
                    val fmt = vExt.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (vIdx < 0 && mime.startsWith("video/")) {
                        vExt.selectTrack(i)
                        vIdx = muxer.addTrack(fmt)
                        sources.add(Triple(vExt, vIdx, fmt))
                    } else if (separateAudioFile == null && aInPrimaryIdx < 0 && mime.startsWith("audio/")) {
                        val aExtSame = MediaExtractor().apply {
                            setDataSource(primaryFile.absolutePath)
                            selectTrack(i)
                        }
                        aInPrimaryIdx = muxer.addTrack(fmt)
                        sources.add(Triple(aExtSame, aInPrimaryIdx, fmt))
                    }
                }
                if (vIdx < 0) {
                    runCatching { vExt.release() }
                    return false
                }
            }
            val audSrcFile = separateAudioFile ?: if (audioOnly) primaryFile else null
            if (audSrcFile != null && audSrcFile.exists()) {
                val aExt = MediaExtractor().apply { setDataSource(audSrcFile.absolutePath) }
                var addedAudio = false
                for (i in 0 until aExt.trackCount) {
                    val fmt = aExt.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        aExt.selectTrack(i)
                        val trackId = muxer.addTrack(fmt)
                        sources.add(Triple(aExt, trackId, fmt))
                        addedAudio = true
                        break
                    }
                }
                if (!addedAudio) runCatching { aExt.release() }
            }
            if (sources.isEmpty()) return false
            muxer.start()
            muxStarted = true
            val bufSize = 1024 * 1024
            val buf = ByteBuffer.allocate(bufSize)
            val info = MediaCodec.BufferInfo()
            for ((ext, outTrack, _) in sources) {
                var lastPtsUs = -1L
                while (true) {
                    buf.clear()
                    val sampleSize = ext.readSampleData(buf, 0)
                    if (sampleSize < 0) break
                    val rawPts = ext.sampleTime
                    val monoPts = if (rawPts <= lastPtsUs) lastPtsUs + 1L else rawPts
                    lastPtsUs = monoPts
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = monoPts
                    val sf = ext.sampleFlags
                    @Suppress("DEPRECATION")
                    var mf = 0
                    if ((sf and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) mf = mf or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    if ((sf and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) mf = mf or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                    info.flags = mf
                    muxer.writeSampleData(outTrack, buf, info)
                    ext.advance()
                }
            }
            return true
        } finally {
            for ((ext, _, _) in sources) runCatching { ext.release() }
            if (muxStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    private fun reportProgressTick(
        taskId: Long,
        done: Long,
        total: Long,
        filename: String,
        mime: String,
        lastSpeedBytes: AtomicLong,
        lastSpeedMs: AtomicLong,
        lastSpeedBps: AtomicLong
    ) {
        val now = System.currentTimeMillis()
        val dt = now - lastSpeedMs.get()
        if (dt >= 650L) {
            val prevBytes = lastSpeedBytes.getAndSet(done)
            lastSpeedMs.set(now)
            val delta = (done - prevBytes).coerceAtLeast(0L)
            lastSpeedBps.set((delta * 1000L) / dt.coerceAtLeast(1L))
        }
        val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
        DownloadCoordinator.updateLiveProgress(
            taskId,
            DownloadCoordinator.LiveProgress(pct, done, total, lastSpeedBps.get(), DownloadCoordinator.STATUS_RUNNING, filename, mime)
        )
        refreshProgressNotification(force = false)
    }

    private fun finishTask(taskId: Long) {
        activeTasks.remove(taskId)
        DownloadCoordinator.removeLiveProgress(taskId)
        if (activeTasks.isEmpty()) {
            releaseWakeLock()
            stopForegroundCompat()
            stopSelf()
        } else {
            refreshProgressNotification(force = true)
        }
    }

    private fun refreshProgressNotification(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotifUpdateMs < 700L) return
        lastNotifUpdateMs = now
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val tasks = activeTasks.values.toList()
        if (tasks.isEmpty()) return
        val primary = tasks.first()
        nm.cancel(taskNotifId(primary.taskId))
        nm.notify(NOTIF_PROGRESS_ID, buildTaskProgressNotification(primary))
        for (i in 1 until tasks.size) {
            val t = tasks[i]
            nm.notify(taskNotifId(t.taskId), buildTaskProgressNotification(t))
        }
    }

    private fun taskNotifId(taskId: Long): Int = NOTIF_TASK_BASE + ((taskId and 0x3FFF).toInt())

    private fun cancelTaskProgressNotif(taskId: Long) {
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(taskNotifId(taskId))
        } catch (_: RuntimeException) {
        }
    }

    private fun cancelTaskStateNotif(taskId: Long) {
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_STATE_BASE + ((taskId and 0x3FFF).toInt()))
        } catch (_: RuntimeException) {
        }
    }

    private fun buildTaskProgressNotification(ctrl: TaskControl?): Notification {
        val live = ctrl?.let { DownloadCoordinator.activeProgress[it.taskId] }
        val title = ctrl?.filename ?: getString(R.string.downloads)
        val pct = live?.percent ?: 0
        val speedText = if ((live?.speedBps ?: 0L) > 0L) " \u2022 ${DownloadCoordinator.formatSpeed(live!!.speedBps)}" else ""
        val etaText = if (live != null) {
            val eta = DownloadCoordinator.formatEta(live.totalBytes, live.downloadedBytes, live.speedBps)
            if (eta.isNotEmpty()) " \u2022 $eta" else ""
        } else ""
        val sizeText = DownloadCoordinator.formatSize(live?.downloadedBytes ?: 0L)
        val sub = when {
            live?.status == DownloadCoordinator.STATUS_QUEUED -> getString(R.string.download_status_queued)
            ctrl?.isHls == true -> getString(R.string.download_hls_merging, pct) + (if (sizeText != "0 B") " \u2022 $sizeText" else "")
            (live?.totalBytes ?: 0L) > 0L -> "$pct% \u2022 $sizeText / ${DownloadCoordinator.formatSize(live!!.totalBytes)}$speedText$etaText"
            live != null && live.downloadedBytes > 0L -> "$sizeText$speedText"
            else -> getString(R.string.download_started)
        }

        val openPi = PendingIntent.getActivity(
            this,
            51,
            Intent(this, YueDownloadsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH_PROGRESS) else @Suppress("DEPRECATION") Notification.Builder(this)
        builder.setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(title)
            .setContentText(sub)
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, pct, (live?.totalBytes ?: 0L) <= 0L && (live?.percent ?: 0) == 0)
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        // Status bar island (Live Updates): chip shows the percentage once the size is known.
        vn.tp.yue.core.YueLiveUpdate.promote(this, builder, if ((live?.totalBytes ?: 0L) > 0L) "$pct%" else null)

        val reqBase = ((ctrl?.taskId ?: 0L) and 0x1FFF).toInt() * 4
        if (ctrl != null && !ctrl.isHls) {
            val pausePi = PendingIntent.getBroadcast(
                this,
                300 + reqBase,
                Intent(this, DownloadActionReceiver::class.java).apply {
                    action = ACTION_PAUSE
                    putExtra(EXTRA_TASK_ID, ctrl.taskId)
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(Notification.Action.Builder(null, getString(R.string.download_action_pause), pausePi).build())
        }
        if (ctrl != null) {
            val cancelPi = PendingIntent.getBroadcast(
                this,
                301 + reqBase,
                Intent(this, DownloadActionReceiver::class.java).apply {
                    action = ACTION_CANCEL
                    putExtra(EXTRA_TASK_ID, ctrl.taskId)
                    putExtra(EXTRA_PART_PATH, ctrl.partPath)
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(Notification.Action.Builder(null, getString(R.string.cancel), cancelPi).build())
        }
        return builder.build()
    }

    private fun postPausedOrFailedNotification(
        taskId: Long,
        filename: String,
        totalBytes: Long,
        downloadedBytes: Long,
        isFailed: Boolean
    ) {
        cancelTaskProgressNotif(taskId)
        val pct = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
        val statusText = if (isFailed) {
            getString(R.string.download_failed)
        } else if (downloadedBytes > 0L) {
            "${getString(R.string.download_status_paused)} ($pct% \u2022 ${DownloadCoordinator.formatSize(downloadedBytes)})"
        } else {
            getString(R.string.download_status_paused)
        }
        val openPi = PendingIntent.getActivity(
            this,
            51,
            Intent(this, YueDownloadsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val reqBase = ((taskId and 0x1FFF).toInt()) * 4
        val resumePi = PendingIntent.getBroadcast(
            this,
            302 + reqBase,
            Intent(this, DownloadActionReceiver::class.java).apply {
                action = ACTION_RESUME
                putExtra(EXTRA_TASK_ID, taskId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancelPi = PendingIntent.getBroadcast(
            this,
            303 + reqBase,
            Intent(this, DownloadActionReceiver::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_TASK_ID, taskId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH_PROGRESS) else @Suppress("DEPRECATION") Notification.Builder(this)
        val notif = builder
            .setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(filename)
            .setContentText(statusText)
            .setContentIntent(openPi)
            .setOngoing(false)
            .setAutoCancel(false)
            .setProgress(100, pct, false)
            .addAction(
                Notification.Action.Builder(
                    null,
                    getString(if (isFailed) R.string.download_action_retry else R.string.download_action_resume),
                    resumePi
                ).build()
            )
            .addAction(Notification.Action.Builder(null, getString(R.string.cancel), cancelPi).build())
            .build()
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_STATE_BASE + ((taskId and 0x3FFF).toInt()), notif)
        } catch (_: RuntimeException) {
        }
    }

    private fun promoteForeground(notif: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_PROGRESS_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_PROGRESS_ID, notif)
            }
        } catch (_: RuntimeException) {
        }
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else stopForeground(true)
            val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIF_PROGRESS_ID)
        } catch (_: RuntimeException) {
        }
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CH_PROGRESS, getString(R.string.download_notif_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_COMPLETE, getString(R.string.download_notif_complete), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setShowBadge(true)
                }
            )
        }
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == false) wakeLock?.acquire(2 * 60 * 60 * 1000L)
        } catch (_: RuntimeException) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: RuntimeException) {
        }
    }

    override fun onDestroy() {
        isRunning = false
        releaseWakeLock()
        queueExecutor.shutdownNow()
        segmentPool.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private data class ProbeResult(
        val finalUrl: String,
        val totalBytes: Long,
        val acceptRanges: Boolean,
        val etag: String,
        val mimeType: String,
        val suggestedName: String
    )

    private data class LoadedMeta(
        val finalUrl: String,
        val totalBytes: Long,
        val etag: String,
        val segments: List<SegState>
    )

    private fun probeRemote(urlStr: String, referer: String, incognito: Boolean, ua: String): ProbeResult? {
        var conn = openRedirectAware(urlStr, referer, incognito, ua, "HEAD", null, "")
        if (conn == null || conn.responseCode !in 200..299) {
            conn?.disconnect()
            conn = openRedirectAware(urlStr, referer, incognito, ua, "GET", "bytes=0-0", "") ?: return null
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            val finalUrl = conn.url?.toString() ?: urlStr
            val contentRange = conn.getHeaderField("Content-Range").orEmpty()
            val totalFromRange = contentRange.substringAfterLast('/', "").toLongOrNull() ?: -1L
            val cl = conn.contentLengthLongCompat()
            val total = if (totalFromRange > 0L) totalFromRange else if (cl > 0L) cl else 0L
            val acceptRanges = code == HttpURLConnection.HTTP_PARTIAL ||
                conn.getHeaderField("Accept-Ranges").orEmpty().contains("bytes", ignoreCase = true)
            val etag = conn.getHeaderField("ETag").orEmpty().ifBlank { conn.getHeaderField("Last-Modified").orEmpty() }
            val ct = conn.contentType?.substringBefore(';')?.trim().orEmpty()
            val cd = conn.getHeaderField("Content-Disposition").orEmpty()
            val suggested = DownloadCoordinator.resolveSmartFileName(finalUrl, cd, ct, "")
            ProbeResult(finalUrl, total, acceptRanges, etag, ct, suggested)
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun openRedirectAware(
        urlStr: String,
        referer: String,
        incognito: Boolean,
        ua: String,
        method: String,
        rangeHeader: String?,
        ifRange: String
    ): HttpURLConnection? {
        var current = urlStr
        var redirects = 0
        while (redirects < 8) {
            if (!current.startsWith("https://") && !current.startsWith("http://")) return null
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = method
                connectTimeout = 15_000
                readTimeout = 25_000
                setRequestProperty("User-Agent", ua)
                if (referer.isNotEmpty()) setRequestProperty("Referer", referer)
                if (!incognito && current.startsWith("https://") &&
                    (YueNative.nativeExtractOrigin(current) == YueNative.nativeExtractOrigin(referer) ||
                        YueNative.nativeExtractOrigin(current) == YueNative.nativeExtractOrigin(urlStr))
                ) {
                    CookieManager.getInstance().getCookie(current)?.takeIf { it.isNotEmpty() }?.let {
                        setRequestProperty("Cookie", it)
                    }
                }
                if (!rangeHeader.isNullOrEmpty()) {
                    setRequestProperty("Range", rangeHeader)
                    if (ifRange.isNotEmpty()) setRequestProperty("If-Range", ifRange)
                }
            }
            val code = try { conn.responseCode } catch (_: Exception) {
                conn.disconnect()
                return null
            }
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location").orEmpty()
                conn.disconnect()
                if (loc.isEmpty()) return null
                current = URL(URL(current), loc).toString()
                redirects++
                continue
            }
            return conn
        }
        return null
    }

    private fun HttpURLConnection.contentLengthLongCompat(): Long =
        if (Build.VERSION.SDK_INT >= 24) contentLengthLong else contentLength.toLong()

    private fun buildInitialSegments(totalBytes: Long, count: Int): List<SegState> {
        val n = count.coerceIn(1, 8)
        val chunk = totalBytes / n
        val out = ArrayList<SegState>(n)
        var pos = 0L
        for (i in 0 until n) {
            val end = if (i == n - 1) totalBytes - 1L else (pos + chunk - 1L)
            out.add(SegState(pos, pos, end))
            pos = end + 1L
        }
        return out
    }

    private fun writeMeta(metaFile: File, finalUrl: String, total: Long, etag: String, segs: List<SegState>) {
        // Persist full segment table safely; ignore single-segment helper pass when caller already holds all
        val existing = if (segs.size == 1 && metaFile.exists()) readMeta(metaFile) else null
        val list = if (existing != null && existing.segments.size > 1) {
            val one = segs.first()
            existing.segments.map { if (it.start == one.start) one else it }
        } else segs
        try {
            val lines = StringBuilder()
            lines.append(total).append('\n')
                .append(etag.replace('\n', ' ')).append('\n')
                .append(finalUrl.replace('\n', ' ')).append('\n')
            for (s in list) {
                lines.append(s.start).append(',').append(s.cur).append(',').append(s.end).append('\n')
            }
            metaFile.writeText(lines.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    private fun readMeta(metaFile: File): LoadedMeta? {
        if (!metaFile.isFile) return null
        return try {
            val lines = metaFile.readLines(Charsets.UTF_8)
            if (lines.size < 4) return null
            val total = lines[0].toLongOrNull() ?: return null
            val etag = lines[1]
            val finalUrl = lines[2]
            val segs = lines.drop(3).mapNotNull { l ->
                val p = l.split(',')
                if (p.size != 3) null
                else SegState(p[0].toLong(), p[1].toLong(), p[2].toLong())
            }
            if (segs.isEmpty()) null else LoadedMeta(finalUrl, total, etag, segs)
        } catch (_: Exception) {
            null
        }
    }

    private fun currentDownloadedBytes(partFile: File, segs: List<SegState>?): Long {
        if (segs != null && segs.isNotEmpty()) {
            return segs.sumOf { (it.cur - it.start).coerceAtLeast(0L) }
        }
        return if (partFile.exists()) partFile.length() else 0L
    }

    private fun cleanupPartFiles(partFile: File) = cleanupPartFilesStatic(partFile)

    companion object {
        private const val CH_PROGRESS = "yue_downloads"
        private const val CH_COMPLETE = "yue_downloads_done"
        private const val NOTIF_PROGRESS_ID = 9101
        private const val NOTIF_TASK_BASE = 9120
        const val NOTIF_STATE_BASE = 9300
        private const val NOTIF_COMPLETE_BASE = 9200
        private const val MULTI_THRESHOLD_BYTES = 2L * 1024L * 1024L

        const val ACTION_START = "vn.tp.yue.downloads.START"
        const val ACTION_PAUSE = "vn.tp.yue.downloads.PAUSE"
        const val ACTION_RESUME = "vn.tp.yue.downloads.RESUME"
        const val ACTION_CANCEL = "vn.tp.yue.downloads.CANCEL"
        const val ACTION_PAUSE_ALL = "vn.tp.yue.downloads.PAUSE_ALL"
        const val ACTION_CANCEL_ALL = "vn.tp.yue.downloads.CANCEL_ALL"

        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_URL = "url"
        const val EXTRA_FILENAME = "filename"
        const val EXTRA_REFERER = "referer"
        const val EXTRA_MIME = "mime"
        const val EXTRA_INCOGNITO = "incognito"
        const val EXTRA_IS_HLS = "is_hls"
        const val EXTRA_PART_PATH = "part_path"
        const val EXTRA_AUDIO_URL = "audio_url"
        const val EXTRA_AUDIO_ONLY = "audio_only"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun cleanupPartFilesStatic(partFile: File) {
            runCatching { partFile.delete() }
            partFile.parentFile?.let { dir ->
                runCatching { File(dir, "${partFile.name}.meta").delete() }
            }
        }
    }
}

/** Handles notification actions safely even when YueDownloadService is stopped in the background (Android 8+). */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val taskId = intent.getLongExtra(YueDownloadService.EXTRA_TASK_ID, 0L)
        if (taskId == 0L) return
        val appCtx = context.applicationContext
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(YueDownloadService.NOTIF_STATE_BASE + ((taskId and 0x3FFF).toInt()))

        when (action) {
            YueDownloadService.ACTION_PAUSE -> {
                if (YueDownloadService.isRunning) {
                    runCatching {
                        appCtx.startService(Intent(appCtx, YueDownloadService::class.java).apply {
                            this.action = action
                            putExtra(YueDownloadService.EXTRA_TASK_ID, taskId)
                        })
                    }
                }
            }
            YueDownloadService.ACTION_RESUME -> {
                val rec = DownloadCoordinator.findRecordById(appCtx, taskId)
                if (rec != null) {
                    DownloadCoordinator.resumeOrRetryDownload(appCtx, rec)
                }
            }
            YueDownloadService.ACTION_CANCEL -> {
                if (YueDownloadService.isRunning) {
                    runCatching {
                        appCtx.startService(Intent(appCtx, YueDownloadService::class.java).apply {
                            this.action = action
                            putExtra(YueDownloadService.EXTRA_TASK_ID, taskId)
                            putExtra(YueDownloadService.EXTRA_PART_PATH, intent.getStringExtra(YueDownloadService.EXTRA_PART_PATH).orEmpty())
                        })
                    }
                } else {
                    val partPath = intent.getStringExtra(YueDownloadService.EXTRA_PART_PATH).orEmpty().ifEmpty {
                        DownloadCoordinator.findRecordById(appCtx, taskId)?.partPath.orEmpty()
                    }
                    if (partPath.isNotEmpty()) YueDownloadService.cleanupPartFilesStatic(File(partPath))
                    DownloadCoordinator.deleteRecord(appCtx, taskId)
                    DownloadCoordinator.removeLiveProgress(taskId)
                }
            }
        }
    }
}
