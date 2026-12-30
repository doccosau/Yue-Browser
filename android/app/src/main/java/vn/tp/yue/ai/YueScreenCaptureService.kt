package vn.tp.yue.ai

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import vn.tp.yue.R

/**
 * One-shot foreground service used only when capturing another app via user-approved MediaProjection.
 * Grabs a single frame cleanly, releases all projection resources immediately, and exits.
 */
class YueScreenCaptureService : Service() {

    private var thread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureWidth: Int = 0
    private var captureHeight: Int = 0
    private var keepAlive: Boolean = false
    @Volatile
    private var waitingForFrame: Boolean = false
    @Volatile
    private var pendingCallback: ((String?) -> Unit)? = null
    private var frameSeq: Int = 0
    private val idleShutdownTask = Runnable { teardown() }
    private var frameTimeoutTask: Runnable? = null
    @Volatile
    private var finished = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()
        keepAlive = intent?.getBooleanExtra(EXTRA_KEEP_ALIVE, false) == true
        val delayMs = (intent?.getLongExtra(EXTRA_DELAY_MS, 420L) ?: 420L).coerceIn(200L, 6000L)
        val resultCode = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_DATA)
        }
        if (resultCode != Activity.RESULT_OK || data == null) {
            finishWith(null)
            return START_NOT_STICKY
        }

        // Teardown any previous session cleanly so activeInstance never leaks or overlaps.
        val prev = activeInstance
        if (prev != null && prev !== this) prev.teardown()
        if (keepAlive) activeInstance = this
        val t = HandlerThread("YueScreenCap").apply { start() }
        thread = t
        val h = Handler(t.looper)
        bgHandler = h
        if (keepAlive) {
            h.postDelayed(idleShutdownTask, IDLE_TTL_MS)
        } else {
            h.postDelayed({ finishWith(null) }, 6000L)
        }
        h.postDelayed({ captureSingleFrame(resultCode, data, h) }, delayMs)
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.ai_screenshot_notif_title), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                }
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notif = builder
            .setContentTitle(getString(R.string.ai_screenshot_notif_title))
            .setSmallIcon(R.drawable.ic_stat_yue)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    @SuppressLint("WrongConstant")
    private fun captureSingleFrame(resultCode: Int, data: Intent, bg: Handler) {
        if (finished) return
        runCatching {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val proj = mgr.getMediaProjection(resultCode, data) ?: run {
                finishWith(null)
                return
            }
            projection = proj
            if (Build.VERSION.SDK_INT >= 34) {
                proj.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        if (!finished) finishWith(null)
                    }
                }, bg)
            }

            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            val density = metrics.densityDpi.coerceAtLeast(160)
            captureWidth = width
            captureHeight = height

            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            waitingForFrame = true
            pendingCallback = { path ->
                val cb = onResult
                onResult = null
                cb?.invoke(path)
            }
            scheduleFrameTimeout(bg, 2500L)

            reader.setOnImageAvailableListener({ r ->
                if (finished) return@setOnImageAvailableListener
                val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                if (!waitingForFrame) {
                    img.close()
                    return@setOnImageAvailableListener
                }
                consumeAndDeliverImage(img)
            }, bg)

            virtualDisplay = proj.createVirtualDisplay(
                "YueSingleShot",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                bg
            )
        }.onFailure {
            finishWith(null)
        }
    }

    private fun consumeAndDeliverImage(img: android.media.Image) {
        waitingForFrame = false
        frameTimeoutTask?.let { bgHandler?.removeCallbacks(it) }
        frameTimeoutTask = null
        val width = captureWidth.coerceAtLeast(1)
        val height = captureHeight.coerceAtLeast(1)
        var rawBmp: Bitmap? = null
        var cropped: Bitmap? = null
        val path = try {
            val plane = img.planes[0]
            val rowPadding = plane.rowStride - plane.pixelStride * width
            val bmpWidth = width + rowPadding / plane.pixelStride
            rawBmp = Bitmap.createBitmap(bmpWidth, height, Bitmap.Config.ARGB_8888)
            rawBmp.copyPixelsFromBuffer(plane.buffer)
            cropped = if (bmpWidth != width) Bitmap.createBitmap(rawBmp, 0, 0, width, height) else rawBmp
            val name = "ayue_proj_screen_${System.currentTimeMillis()}_${++frameSeq}.jpg"
            YueScreenCaptureHelper.saveBitmapToCacheFile(this, cropped, name)
        } finally {
            img.close()
            if (cropped != null && cropped !== rawBmp && !cropped.isRecycled) cropped.recycle()
            if (rawBmp != null && !rawBmp.isRecycled) rawBmp.recycle()
        }
        val cleanPath = path.ifBlank { null }
        val cb = pendingCallback
        pendingCallback = null
        if (keepAlive) {
            Handler(Looper.getMainLooper()).post { cb?.invoke(cleanPath) }
        } else {
            finishWith(cleanPath, cb)
        }
    }

    private fun scheduleFrameTimeout(bg: Handler, timeoutMs: Long) {
        frameTimeoutTask?.let { bg.removeCallbacks(it) }
        val task = Runnable {
            frameTimeoutTask = null
            if (!finished && waitingForFrame) {
                waitingForFrame = false
                val cb = pendingCallback
                pendingCallback = null
                if (keepAlive) {
                    Handler(Looper.getMainLooper()).post { cb?.invoke(null) }
                } else {
                    finishWith(null, cb)
                }
            }
        }
        frameTimeoutTask = task
        bg.postDelayed(task, timeoutMs)
    }

    private fun requestNextFrameInternal(delayMs: Long, cb: (String?) -> Unit): Boolean {
        val bg = bgHandler ?: return false
        val proj = projection ?: return false
        if (finished || imageReader == null || virtualDisplay == null) return false
        bg.removeCallbacks(idleShutdownTask)
        bg.postDelayed(idleShutdownTask, IDLE_TTL_MS)
        bg.postDelayed({
            if (finished) {
                Handler(Looper.getMainLooper()).post { cb(null) }
                return@postDelayed
            }
            // Refresh dimensions if the user rotated or unfolded the device between scroll frames.
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val newW = metrics.widthPixels.coerceAtLeast(1)
            val newH = metrics.heightPixels.coerceAtLeast(1)
            val newDpi = metrics.densityDpi.coerceAtLeast(160)
            if (newW != captureWidth || newH != captureHeight) {
                captureWidth = newW
                captureHeight = newH
                runCatching { virtualDisplay?.release() }
                runCatching { imageReader?.close() }
                val newReader = ImageReader.newInstance(newW, newH, PixelFormat.RGBA_8888, 2)
                imageReader = newReader
                newReader.setOnImageAvailableListener({ r ->
                    if (finished) return@setOnImageAvailableListener
                    val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                    if (!waitingForFrame) {
                        img.close()
                        return@setOnImageAvailableListener
                    }
                    consumeAndDeliverImage(img)
                }, bg)
                virtualDisplay = proj.createVirtualDisplay(
                    "YueSingleShot",
                    newW,
                    newH,
                    newDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    newReader.surface,
                    null,
                    bg
                )
            }
            val reader = imageReader ?: run {
                Handler(Looper.getMainLooper()).post { cb(null) }
                return@postDelayed
            }
            pendingCallback = cb
            waitingForFrame = true
            scheduleFrameTimeout(bg, 2200L)
            // First try the newest frame already buffered after scrolling; wait briefly before re-attaching surface so we avoid stale/torn frames.
            val latest = runCatching { reader.acquireLatestImage() }.getOrNull()
            if (latest != null) {
                consumeAndDeliverImage(latest)
            } else {
                bg.postDelayed({
                    if (!finished && waitingForFrame && imageReader === reader) {
                        val delayed = runCatching { reader.acquireLatestImage() }.getOrNull()
                        if (delayed != null) {
                            consumeAndDeliverImage(delayed)
                        } else {
                            runCatching {
                                virtualDisplay?.surface = null
                                virtualDisplay?.surface = reader.surface
                            }
                        }
                    }
                }, 180L)
            }
        }, delayMs.coerceIn(200L, 6000L))
        return true
    }

    private fun finishWith(path: String?, overrideCb: ((String?) -> Unit)? = null) {
        if (finished) return
        finished = true
        val cb = overrideCb ?: pendingCallback ?: onResult
        pendingCallback = null
        onResult = null
        teardownResources()
        Handler(Looper.getMainLooper()).post { cb?.invoke(path) }
    }

    private fun teardown() {
        if (finished) return
        finished = true
        pendingCallback = null
        teardownResources()
    }

    private fun teardownResources() {
        if (activeInstance === this) activeInstance = null
        waitingForFrame = false
        frameTimeoutTask = null
        runCatching { bgHandler?.removeCallbacksAndMessages(null) }
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { projection?.stop() }
        projection = null
        runCatching { thread?.quitSafely() }
        thread = null
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "yue_screen_cap"
        private const val NOTIF_ID = 9411
        private const val IDLE_TTL_MS = 180_000L
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val EXTRA_KEEP_ALIVE = "keep_alive"
        private const val EXTRA_DELAY_MS = "delay_ms"

        @Volatile
        private var activeInstance: YueScreenCaptureService? = null

        @Volatile
        var onResult: ((String?) -> Unit)? = null

        fun hasActiveSession(): Boolean =
            activeInstance?.let { !it.finished && it.projection != null && it.imageReader != null } == true

        fun captureNextFrame(delayMs: Long = 2500L, onCaptured: (String?) -> Unit): Boolean {
            val inst = activeInstance ?: return false
            return inst.requestNextFrameInternal(delayMs, onCaptured)
        }

        fun stopSession(ctx: Context) {
            activeInstance?.teardown()
            runCatching { ctx.stopService(Intent(ctx, YueScreenCaptureService::class.java)) }
        }

        fun startCapture(
            ctx: Context,
            resultCode: Int,
            data: Intent,
            keepAlive: Boolean = false,
            delayMs: Long = 320L
        ) {
            val intent = Intent(ctx, YueScreenCaptureService::class.java).apply {
                putExtra(EXTRA_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
                putExtra(EXTRA_KEEP_ALIVE, keepAlive)
                putExtra(EXTRA_DELAY_MS, delayMs)
            }
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }
    }
}
