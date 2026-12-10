package vn.tp.yue.qr

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Ultra-lightweight Via-style QR Scanner (< 60 KiB native footprint):
 * - Proper Camera2 stream negotiation (same-aspect 1280p preview + YUV_420_888 analysis)
 * - Automatic TextureView orientation + center-crop transform matrix
 * - Continuous AF + tap-to-focus + flashlight torch + quiet-zone/inverted Rust `rqrr` passes
 * - OOM-safe downsampled gallery image scanner
 */
class YueQrScannerActivity : Activity() {

    private lateinit var previewView: TextureView
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var imageReader: ImageReader? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var previewSize: Size = Size(1280, 720)
    private var analysisSize: Size = Size(1280, 720)
    private var sensorOrientation = 90
    private var torchEnabled = false
    private val decoded = AtomicBoolean(false)
    @Volatile
    private var lastDecodeMs = 0L

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        previewView = TextureView(this).apply {
            setOnClickListener { triggerAutofocus() }
        }
        root.addView(previewView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val frameSize = YueTheme.dp(this, 240f)
        val scanBox = View(this).apply {
            background = YueTheme.rounded(Color.TRANSPARENT, 18f, this@YueQrScannerActivity, Color.WHITE, 2.5f)
        }
        root.addView(scanBox, FrameLayout.LayoutParams(frameSize, frameSize, Gravity.CENTER))

        val hintTv = YueTheme.text(this, getString(R.string.qr_hint), 14f, Color.WHITE, medium = true).apply {
            gravity = Gravity.CENTER
        }
        root.addView(hintTv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ).apply {
            topMargin = frameSize / 2 + YueTheme.dp(this@YueQrScannerActivity, 32f)
        })

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(this@YueQrScannerActivity, 12f), YueTheme.dp(this@YueQrScannerActivity, 12f),
                YueTheme.dp(this@YueQrScannerActivity, 12f), YueTheme.dp(this@YueQrScannerActivity, 12f))
        }
        val closeBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueQrScannerActivity, YueIcons.CLOSE, Color.WHITE, 22f))
            background = YueTheme.ripple(this@YueQrScannerActivity, 0x55000000, 22f, true)
            contentDescription = getString(R.string.cancel)
            setOnClickListener { finish() }
        }
        val titleTv = YueTheme.text(this, getString(R.string.qr_scanner), 17f, Color.WHITE, medium = true).apply {
            setPadding(YueTheme.dp(this@YueQrScannerActivity, 14f), 0, 0, 0)
        }
        topBar.addView(closeBtn, LinearLayout.LayoutParams(YueTheme.dp(this, 44f), YueTheme.dp(this, 44f)))
        topBar.addView(titleTv)
        WindowInsetsControllerCompat.applySystemInsets(topBar, applyTop = true, applyBottom = false)
        root.addView(topBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        ))

        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, YueTheme.dp(this@YueQrScannerActivity, 16f), 0, YueTheme.dp(this@YueQrScannerActivity, 28f))
        }
        bottomBar.addView(buildActionPill(YueIcons.FLASH, getString(R.string.qr_flash)) { toggleTorch() })
        val spacer = View(this)
        bottomBar.addView(spacer, LinearLayout.LayoutParams(YueTheme.dp(this, 24f), 1))
        bottomBar.addView(buildActionPill(YueIcons.IMAGE, getString(R.string.qr_pick_image)) { pickGalleryImage() })
        WindowInsetsControllerCompat.applySystemInsets(bottomBar, applyTop = false, applyBottom = true)
        root.addView(bottomBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ))

        setContentView(root)
    }

    private fun buildActionPill(iconPath: String, label: String, onClick: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(this@YueQrScannerActivity, 0x77202124, 24f, true)
            setPadding(
                YueTheme.dp(this@YueQrScannerActivity, 16f),
                YueTheme.dp(this@YueQrScannerActivity, 10f),
                YueTheme.dp(this@YueQrScannerActivity, 18f),
                YueTheme.dp(this@YueQrScannerActivity, 10f)
            )
            addView(ImageView(this@YueQrScannerActivity).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(this@YueQrScannerActivity, iconPath, Color.WHITE, 18f))
            }, LinearLayout.LayoutParams(YueTheme.dp(this@YueQrScannerActivity, 22f), YueTheme.dp(this@YueQrScannerActivity, 22f)))
            addView(YueTheme.text(this@YueQrScannerActivity, label, 13f, Color.WHITE, medium = true).apply {
                setPadding(YueTheme.dp(this@YueQrScannerActivity, 8f), 0, 0, 0)
            })
            setOnClickListener { onClick() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
            return
        }
        startCameraIfReady()
    }

    override fun onPause() {
        stopCamera()
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCameraIfReady()
            } else {
                Toast.makeText(this, getString(R.string.qr_camera_denied), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun startCameraIfReady() {
        if (previewView.isAvailable) {
            openCamera()
        } else {
            previewView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
                    openCamera()
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) {
                    configurePreviewTransform(w, h)
                }
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        }
    }

    private fun selectOptimalSizes(chars: CameraCharacteristics) {
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
        val yuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888) ?: emptyArray()
        val prevSizes = map.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()

        // Prefer crisp ~1280px analysis stream (much sharper QR modules than 640x480!)
        analysisSize = yuvSizes
            .filter { it.width in 900..1440 && it.height in 600..1100 }
            .minByOrNull { abs(it.width - 1280) + abs(it.height - 960) }
            ?: yuvSizes.firstOrNull { it.width >= 640 && it.height >= 480 }
            ?: Size(640, 480)

        val targetRatio = analysisSize.width.toFloat() / analysisSize.height.coerceAtLeast(1)
        previewSize = prevSizes
            .filter { it.width in 720..1920 && abs((it.width.toFloat() / it.height.coerceAtLeast(1)) - targetRatio) < 0.15f }
            .minByOrNull { abs(it.width - 1280) }
            ?: prevSizes.firstOrNull { it.width in 720..1920 }
            ?: analysisSize
    }

    private fun configurePreviewTransform(viewW: Int, viewH: Int) {
        if (viewW <= 0 || viewH <= 0) return
        val matrix = Matrix()
        val viewRect = RectF(0f, 0f, viewW.toFloat(), viewH.toFloat())
        val bufW = previewSize.width.toFloat()
        val bufH = previewSize.height.toFloat()
        val rotated = sensorOrientation == 90 || sensorOrientation == 270
        val srcW = if (rotated) bufH else bufW
        val srcH = if (rotated) bufW else bufH
        val cx = viewRect.centerX()
        val cy = viewRect.centerY()

        // Scale to center-crop fill without stretching
        val scale = maxOf(viewW / srcW, viewH / srcH)
        val sx = (srcW * scale) / viewW
        val sy = (srcH * scale) / viewH
        matrix.setScale(sx, sy, cx, cy)
        previewView.setTransform(matrix)
    }

    private fun openCamera() {
        if (cameraDevice != null) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return

        val thread = HandlerThread("YueQrCamera").also { it.start() }
        cameraThread = thread
        cameraHandler = Handler(thread.looper)

        val cm = getSystemService(CAMERA_SERVICE) as CameraManager
        val camId = try {
            cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull()
        } catch (_: CameraAccessException) {
            null
        } ?: return

        val chars = try {
            cm.getCameraCharacteristics(camId)
        } catch (_: CameraAccessException) {
            null
        } ?: return
        selectOptimalSizes(chars)
        runOnUiThread { configurePreviewTransform(previewView.width, previewView.height) }

        try {
            cm.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    createPreviewSession(camera, chars)
                }
                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }
                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                }
            }, cameraHandler)
        } catch (_: SecurityException) {
            Toast.makeText(this, getString(R.string.qr_camera_denied), Toast.LENGTH_SHORT).show()
        } catch (_: CameraAccessException) {
        }
    }

    private fun pickBestAfMode(chars: CameraCharacteristics): Int {
        val modes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: return CaptureRequest.CONTROL_AF_MODE_OFF
        return when {
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE in modes -> CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO in modes -> CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            CaptureRequest.CONTROL_AF_MODE_AUTO in modes -> CaptureRequest.CONTROL_AF_MODE_AUTO
            else -> modes.firstOrNull() ?: CaptureRequest.CONTROL_AF_MODE_OFF
        }
    }

    private fun createPreviewSession(camera: CameraDevice, chars: CameraCharacteristics) {
        val st = previewView.surfaceTexture ?: return
        st.setDefaultBufferSize(previewSize.width, previewSize.height)
        val previewSurface = Surface(st)

        val reader = ImageReader.newInstance(analysisSize.width, analysisSize.height, ImageFormat.YUV_420_888, 3)
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (!decoded.get() && now - lastDecodeMs >= 110L) {
                    lastDecodeMs = now
                    val plane = img.planes[0]
                    val buf = plane.buffer
                    buf.rewind()
                    val rowStride = plane.rowStride
                    val pixelStride = plane.pixelStride
                    val w = img.width
                    val h = img.height
                    val (luma, usedStride) = if (pixelStride == 1 && buf.remaining() >= (h - 1) * rowStride + w) {
                        val raw = ByteArray(buf.remaining())
                        buf.get(raw)
                        raw to rowStride
                    } else {
                        val raw = ByteArray(buf.remaining())
                        buf.get(raw)
                        val compact = ByteArray(w * h)
                        for (y in 0 until h) {
                            val rowBase = y * rowStride
                            for (x in 0 until w) {
                                val srcIdx = rowBase + x * pixelStride
                                if (srcIdx < raw.size) compact[y * w + x] = raw[srcIdx]
                            }
                        }
                        compact to w
                    }
                    val res = YueNative.nativeDecodeQrLuma(luma, w, h, usedStride)
                    if (res.isNotEmpty() && decoded.compareAndSet(false, true)) {
                        runOnUiThread { deliverResult(res) }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                img.close()
            }
        }, cameraHandler)
        imageReader = reader

        try {
            val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface)
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.CONTROL_AF_MODE, pickBestAfMode(chars))
            }
            previewRequestBuilder = req
            @Suppress("DEPRECATION")
            camera.createCaptureSession(
                listOf(previewSurface, reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        captureSession = session
                        try {
                            session.setRepeatingRequest(req.build(), null, cameraHandler)
                        } catch (_: CameraAccessException) {
                        }
                    }
                    override fun onConfigureFailed(session: CameraCaptureSession) {}
                },
                cameraHandler
            )
        } catch (_: CameraAccessException) {
        }
    }

    private fun triggerAutofocus() {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        try {
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
            session.capture(builder.build(), null, cameraHandler)
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            session.setRepeatingRequest(builder.build(), null, cameraHandler)
        } catch (_: CameraAccessException) {
        }
    }

    private fun toggleTorch() {
        val builder = previewRequestBuilder ?: return
        val session = captureSession ?: return
        torchEnabled = !torchEnabled
        builder.set(
            CaptureRequest.FLASH_MODE,
            if (torchEnabled) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
        )
        try {
            session.setRepeatingRequest(builder.build(), null, cameraHandler)
        } catch (_: CameraAccessException) {
        }
    }

    private fun pickGalleryImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, REQ_GALLERY)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_GALLERY && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            Thread { decodeQrFromGalleryUri(uri) }.start()
        }
    }

    private fun decodeQrFromGalleryUri(uri: Uri) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while ((bounds.outWidth / sample) > 1280 || (bounds.outHeight / sample) > 1280) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: run {
                runOnUiThread { Toast.makeText(this, getString(R.string.qr_no_code_found), Toast.LENGTH_SHORT).show() }
                return
            }
            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            bmp.recycle()
            val luma = ByteArray(w * h)
            for (i in pixels.indices) {
                val c = pixels[i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                luma[i] = ((r * 77 + g * 150 + b * 29) shr 8).toByte()
            }
            val result = YueNative.nativeDecodeQrLuma(luma, w, h, w)
            runOnUiThread {
                if (result.isNotEmpty()) {
                    deliverResult(result)
                } else {
                    Toast.makeText(this, getString(R.string.qr_no_code_found), Toast.LENGTH_SHORT).show()
                }
            }
        } catch (_: Exception) {
            runOnUiThread { Toast.makeText(this, getString(R.string.qr_no_code_found), Toast.LENGTH_SHORT).show() }
        }
    }

    private fun deliverResult(rawQr: String) {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_QR_RESULT, rawQr))
        finish()
    }

    private fun stopCamera() {
        try { captureSession?.close() } catch (_: Exception) {}
        captureSession = null
        try { cameraDevice?.close() } catch (_: Exception) {}
        cameraDevice = null
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    companion object {
        const val EXTRA_QR_RESULT = "qr_result"
        private const val REQ_CAMERA = 4101
        private const val REQ_GALLERY = 4102
    }
}
