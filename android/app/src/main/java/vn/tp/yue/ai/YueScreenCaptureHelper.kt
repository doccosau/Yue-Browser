package vn.tp.yue.ai

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.view.PixelCopy
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Banking-app-safe screenshot utilities:
 * - Captures Yue Browser window via PixelCopy (zero extra permissions).
 * - Saves captured JPEGs into Pictures/Yue via MediaStore (API 29+) or app external pictures.
 * - Encodes cached JPEGs to Base64 without deleting them so users can save and translate together.
 */
object YueScreenCaptureHelper {

    fun captureWindowToCache(activity: Activity, outFileName: String, onDone: (String) -> Unit) {
        val mainHandler = Handler(Looper.getMainLooper())
        val decor = activity.window?.decorView
        val w = decor?.width ?: 0
        val h = decor?.height ?: 0
        if (decor == null || w <= 0 || h <= 0) {
            onDone("")
            return
        }
        val bmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
        if (bmp == null) {
            onDone("")
            return
        }
        if (Build.VERSION.SDK_INT >= 26) {
            runCatching {
                PixelCopy.request(activity.window, bmp, { result ->
                    if (result == PixelCopy.SUCCESS) {
                        saveBitmapToCacheAsync(activity, bmp, outFileName, mainHandler, onDone)
                    } else {
                        bmp.recycle()
                        onDone("")
                    }
                }, mainHandler)
            }.onFailure {
                bmp.recycle()
                onDone("")
            }
        } else {
            runCatching {
                val canvas = Canvas(bmp)
                decor.draw(canvas)
                saveBitmapToCacheAsync(activity, bmp, outFileName, mainHandler, onDone)
            }.onFailure {
                bmp.recycle()
                onDone("")
            }
        }
    }

    fun saveBitmapToCacheFile(ctx: Context, bmp: Bitmap, outFileName: String, maxDim: Int = 1600, quality: Int = 86): String =
        runCatching {
            val scale = minOf(1f, maxDim.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1))
            val scaled = if (scale < 0.99f) {
                Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * scale).toInt().coerceAtLeast(1),
                    (bmp.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else bmp
            val outFile = File(ctx.cacheDir, outFileName)
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, fos)
            }
            if (scaled !== bmp) scaled.recycle()
            outFile.absolutePath
        }.getOrDefault("")

    private fun saveBitmapToCacheAsync(
        ctx: Context,
        bmp: Bitmap,
        outFileName: String,
        mainHandler: Handler,
        onDone: (String) -> Unit
    ) {
        Thread {
            val path = try {
                saveBitmapToCacheFile(ctx, bmp, outFileName)
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
            mainHandler.post { onDone(path) }
        }.start()
    }

    /** Copies a JPEG cache file into Pictures/Yue and returns (displayName, contentOrFileUri). */
    fun saveJpegFileToGallery(ctx: Context, sourcePath: String): Pair<String, String>? {
        val src = File(sourcePath)
        if (!src.isFile || src.length() == 0L) return null
        return writeGalleryJpeg(ctx, "Yue") { out ->
            src.inputStream().use { inp -> inp.copyTo(out) }
        }
    }

    /** Compresses an annotated Bitmap into Pictures/Yue and returns (displayName, contentOrFileUri). */
    fun saveBitmapToGallery(ctx: Context, bmp: Bitmap, prefix: String = "Yue_Translated"): Pair<String, String>? =
        writeGalleryJpeg(ctx, prefix) { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }

    private fun writeGalleryJpeg(ctx: Context, prefix: String, writer: (java.io.OutputStream) -> Unit): Pair<String, String>? {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val displayName = "${prefix}_$stamp.jpg"

        if (Build.VERSION.SDK_INT >= 29) {
            return runCatching {
                val resolver = ctx.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Yue")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out -> writer(out) } ?: return null
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                displayName to uri.toString()
            }.getOrNull()
        }

        return runCatching {
            val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Yue")
            dir.mkdirs()
            val dest = File(dir, displayName)
            dest.outputStream().use { out -> writer(out) }
            displayName to ""
        }.getOrNull()
    }

    fun encodeFileToBase64(path: String): String? {
        if (path.isBlank()) return null
        return runCatching {
            val f = File(path)
            if (!f.isFile || f.length() == 0L) return null
            Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
        }.getOrNull()
    }

    /** Safely decodes a `content://` shared image URI down to <= [maxDim] px into app cache (max 12 MB read). */
    fun saveSharedImageUriToCache(
        ctx: Context,
        uri: android.net.Uri,
        outFileName: String = "ayue_shared_image.jpg",
        maxDim: Int = 1600,
        quality: Int = 86
    ): String {
        if (uri.scheme != "content") return ""
        return runCatching {
            val maxBytes = 12 * 1024 * 1024
            val rawBytes = ctx.contentResolver.openInputStream(uri)?.use { inp ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) return ""
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } ?: return ""
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            val srcMax = maxOf(bounds.outWidth, bounds.outHeight)
            if (srcMax <= 0) return ""
            var sample = 1
            while (srcMax / sample > maxDim * 2) sample *= 2
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts) ?: return ""
            try {
                saveBitmapToCacheFile(ctx, bmp, outFileName, maxDim = maxDim, quality = quality)
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }.getOrDefault("")
    }
}
