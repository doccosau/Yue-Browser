package vn.tp.yue.core

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.MediaStore
import android.view.PixelCopy
import android.webkit.WebView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import vn.tp.yue.R
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.coroutines.resume

/**
 * Web page export utilities:
 * - Print / Save as PDF via Android PrintManager
 * - Offline Web Archive (.mht) via WebView.saveWebArchive
 * - PixelCopy Screenshot (Visible Viewport + Scroll-Stitched Long Screenshot without enableSlowWholeDocumentDraw RAM bloat)
 */
object YuePageExporter {

    fun exportPdf(activity: Activity, webView: WebView, title: String) {
        val pm = activity.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val jobName = sanitizeFilename(title.ifBlank { "Yue_Page" })
        val adapter = webView.createPrintDocumentAdapter(jobName)
        pm.print(jobName, adapter, PrintAttributes.Builder().build())
    }

    fun saveOfflineMht(
        activity: Activity,
        webView: WebView,
        title: String,
        pageUrl: String = "",
        incognito: Boolean = false,
        scope: CoroutineScope? = null
    ) {
        val baseStem = sanitizeFilename(title.ifBlank { "Yue_Offline" })
        val tmpName = "${baseStem}_${System.currentTimeMillis() % 100000}.mht"
        val tmpFile = File(activity.cacheDir, tmpName)
        webView.saveWebArchive(tmpFile.absolutePath, false) { savedPath ->
            if (savedPath.isNullOrEmpty() || !File(savedPath).exists()) {
                Toast.makeText(activity, activity.getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
                return@saveWebArchive
            }
            val worker: suspend () -> Pair<android.net.Uri?, String>? = {
                withContext(Dispatchers.IO) {
                    val src = File(savedPath)
                    val exported = runCatching {
                        vn.tp.yue.downloads.DownloadCoordinator.exportCompletedPartFile(
                            activity,
                            src,
                            "$baseStem.mht",
                            "multipart/related"
                        )
                    }.getOrNull()
                    runCatching { src.delete() }
                    if (exported != null) {
                        if (!incognito) {
                            val id = vn.tp.yue.downloads.DownloadCoordinator.nextTaskId()
                            vn.tp.yue.data.YuePrefsClient.upsertDownload(
                                activity.applicationContext,
                                vn.tp.yue.data.YuePrefsClient.DownloadRecord(
                                    externalId = id,
                                    filename = exported.third,
                                    url = pageUrl.ifBlank { exported.third },
                                    localUri = exported.first.toString(),
                                    mimeType = "multipart/related",
                                    totalBytes = exported.second,
                                    downloadedBytes = exported.second,
                                    status = vn.tp.yue.downloads.DownloadCoordinator.STATUS_COMPLETED,
                                    isHls = false,
                                    refererUrl = pageUrl,
                                    partPath = ""
                                )
                            )
                        }
                        exported.first to exported.third
                    } else null
                }
            }
            if (scope != null) {
                scope.launch {
                    val res = worker()
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(
                            activity,
                            activity.getString(if (res != null) R.string.saved_mht_ok else R.string.export_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } else {
                Thread {
                    val src = File(savedPath)
                    val ok = runCatching {
                        vn.tp.yue.downloads.DownloadCoordinator.exportCompletedPartFile(
                            activity.applicationContext, src, "$baseStem.mht", "multipart/related"
                        ) != null
                    }.getOrDefault(false)
                    runCatching { src.delete() }
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            Toast.makeText(
                                activity,
                                activity.getString(if (ok) R.string.saved_mht_ok else R.string.export_failed),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }.start()
            }
        }
    }

    fun captureScreenshot(
        activity: Activity,
        webView: WebView,
        title: String,
        fullPage: Boolean,
        scope: CoroutineScope,
        onToggleFloatingChrome: (hide: Boolean) -> Unit = {}
    ) {
        scope.launch {
            val bmp = try {
                onToggleFloatingChrome(true)
                delay(40L)
                if (fullPage) captureLongBitmap(webView) else captureViewport(activity, webView)
            } finally {
                onToggleFloatingChrome(false)
            }
            if (bmp == null) {
                Toast.makeText(activity, activity.getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
                return@launch
            }
            val saved = withContext(Dispatchers.IO) { saveBitmapToGallery(activity, bmp, title) }
            bmp.recycle()
            if (saved == null) {
                Toast.makeText(activity, activity.getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
                return@launch
            }
            Toast.makeText(activity, activity.getString(R.string.saved_image_ok), Toast.LENGTH_SHORT).show()
            try {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, saved)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(Intent.createChooser(share, activity.getString(R.string.share_link)))
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun captureViewport(activity: Activity, webView: WebView): Bitmap? {
        val w = webView.width
        val h = webView.height
        if (w <= 0 || h <= 0) return null
        if (Build.VERSION.SDK_INT >= 26) {
            val loc = IntArray(2)
            webView.getLocationInWindow(loc)
            val rect = Rect(loc[0], loc[1], loc[0] + w, loc[1] + h)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val ok = suspendCancellableCoroutine<Boolean> { cont ->
                try {
                    PixelCopy.request(activity.window, rect, bmp, { result ->
                        if (cont.isActive) cont.resume(result == PixelCopy.SUCCESS)
                    }, Handler(Looper.getMainLooper()))
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(false)
                }
            }
            if (ok) return bmp
            bmp.recycle()
        }
        return runCatching {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            webView.draw(c)
            bmp
        }.getOrNull()
    }

    private suspend fun captureLongBitmap(webView: WebView): Bitmap? {
        val w = webView.width
        val h = webView.height
        if (w <= 0 || h <= 0) return null
        val origY = webView.scrollY
        @Suppress("DEPRECATION")
        val scale = webView.scale.takeIf { it > 0.05f } ?: webView.resources.displayMetrics.density
        val totalHeight = (webView.contentHeight * scale).toInt()
            .coerceIn(h, h * 6) // hard 6-screen OOM safety cap
        val stitched = runCatching { Bitmap.createBitmap(w, totalHeight, Bitmap.Config.ARGB_8888) }.getOrNull()
            ?: return captureViewport(webView.context as Activity, webView)
        val canvas = Canvas(stitched)
        var y = 0
        while (y < totalHeight) {
            val targetY = minOf(y, totalHeight - h)
            webView.scrollTo(webView.scrollX, targetY)
            delay(130L)
            val frame = captureViewport(webView.context as Activity, webView) ?: break
            val srcTop = (y - targetY).coerceIn(0, h)
            val copyH = minOf(h - srcTop, totalHeight - y)
            if (copyH > 0) {
                canvas.drawBitmap(
                    frame,
                    Rect(0, srcTop, w, srcTop + copyH),
                    Rect(0, y, w, y + copyH),
                    null
                )
            }
            frame.recycle()
            if (y + h >= totalHeight) break
            y += h
        }
        webView.scrollTo(webView.scrollX, origY)
        return stitched
    }

    private fun saveBitmapToGallery(ctx: Context, bmp: Bitmap, title: String): android.net.Uri? {
        val fileName = sanitizeFilename(title.ifBlank { "Yue_Shot" }) + "_${System.currentTimeMillis() % 100000}.png"
        return runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Yue")
                }
                val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                    ?: return@runCatching null
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
                }
                uri
            } else {
                val dir = File(ctx.filesDir, "downloads").apply { mkdirs() }
                val f = File(dir, fileName)
                FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 95, out) }
                vn.tp.yue.downloads.YueDownloadsFileProvider.uriForFile(ctx, f)
            }
        }.getOrNull()
    }

    fun addToHomeScreen(
        act: Activity,
        wv: WebView,
        rawUrl: String,
        rawTitle: String,
        palette: vn.tp.yue.ui.YueTheme.Palette,
        scope: CoroutineScope
    ) {
        if (act.isFinishing || act.isDestroyed) return
        if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) return
        val fallbackTitle = rawTitle.ifBlank {
            vn.tp.yue.nativecore.YueNative.nativeExtractHost(rawUrl).ifBlank { rawUrl }
        }
        val js = "(function(){var m=document.querySelector('link[rel=\"manifest\" i]');" +
            "var ic=document.querySelector('link[rel~=\"apple-touch-icon\" i],link[rel~=\"icon\" i],link[rel=\"shortcut icon\" i]');" +
            "return JSON.stringify({title:document.title||'',manifest:m?m.href:'',icon:ic?ic.href:''});})()"
        wv.evaluateJavascript(js) { res ->
            var pageTitle = fallbackTitle
            var manifestUrl = ""
            var iconUrl = ""
            try {
                val cleanJson = res?.trim()?.let {
                    if (it.startsWith("\"") && it.endsWith("\"")) {
                        org.json.JSONTokener(it).nextValue() as? String
                    } else it
                }
                if (!cleanJson.isNullOrBlank() && cleanJson != "null") {
                    val obj = org.json.JSONObject(cleanJson)
                    pageTitle = obj.optString("title", "").ifBlank { fallbackTitle }
                    manifestUrl = obj.optString("manifest", "")
                    iconUrl = obj.optString("icon", "")
                }
            } catch (_: Exception) {
            }

            vn.tp.yue.ui.YueDialogs.showTextInput(
                ctx = act,
                title = act.getString(vn.tp.yue.R.string.add_to_home_screen),
                hint = pageTitle,
                initialValue = pageTitle,
                message = act.getString(vn.tp.yue.R.string.add_to_home_screen_desc),
                positiveText = act.getString(vn.tp.yue.R.string.add),
                negativeText = act.getString(vn.tp.yue.R.string.cancel),
                iconPath = vn.tp.yue.ui.YueIcons.PLUS,
                palette = palette
            ) { enteredLabel ->
                val label = enteredLabel.trim().ifBlank { pageTitle }
                scope.launch(Dispatchers.IO) {
                    var resolvedIconUrl = iconUrl
                    if (manifestUrl.startsWith("http://") || manifestUrl.startsWith("https://")) {
                        runCatching {
                            val conn = (java.net.URL(manifestUrl).openConnection() as java.net.HttpURLConnection).apply {
                                connectTimeout = 6000
                                readTimeout = 6000
                                instanceFollowRedirects = true
                            }
                            if (conn.responseCode in 200..299) {
                                val text = conn.inputStream.bufferedReader().use { it.readText().take(262_144) }
                                val mObj = org.json.JSONObject(text)
                                val icons = mObj.optJSONArray("icons")
                                if (icons != null && icons.length() > 0) {
                                    var bestSrc = ""
                                    var bestSize = 0
                                    for (i in 0 until icons.length()) {
                                        val item = icons.optJSONObject(i) ?: continue
                                        val src = item.optString("src", "")
                                        val sz = item.optString("sizes", "").substringBefore("x").toIntOrNull() ?: 0
                                        if (src.isNotBlank() && sz >= bestSize) {
                                            bestSize = sz
                                            bestSrc = src
                                        }
                                    }
                                    if (bestSrc.isNotBlank()) {
                                        resolvedIconUrl = java.net.URL(java.net.URL(manifestUrl), bestSrc).toString()
                                    }
                                }
                            }
                            conn.disconnect()
                        }
                    }
                    var bmp: Bitmap? = null
                    if (resolvedIconUrl.startsWith("http://") || resolvedIconUrl.startsWith("https://")) {
                        bmp = runCatching {
                            val conn = (java.net.URL(resolvedIconUrl).openConnection() as java.net.HttpURLConnection).apply {
                                connectTimeout = 6000
                                readTimeout = 6000
                                instanceFollowRedirects = true
                            }
                            val raw = if (conn.responseCode in 200..299) {
                                android.graphics.BitmapFactory.decodeStream(conn.inputStream)
                            } else null
                            conn.disconnect()
                            raw?.let { Bitmap.createScaledBitmap(it, 192, 192, true) }
                        }.getOrNull()
                    }
                    val finalBmp = bmp ?: createShortcutMonogram(label, palette.accent)
                    withContext(Dispatchers.Main) {
                        pinHomeShortcut(act, rawUrl, label, finalBmp)
                    }
                }
            }
        }
    }

    private fun createShortcutMonogram(label: String, accentColor: Int): Bitmap {
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
        c.drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), 44f, 44f, bgPaint)
        val txtPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 84f
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val ch = label.trim().take(1).uppercase().ifEmpty { "Y" }
        val y = size / 2f - (txtPaint.descent() + txtPaint.ascent()) / 2f
        c.drawText(ch, size / 2f, y, txtPaint)
        return bmp
    }

    @Suppress("DEPRECATION")
    private fun pinHomeShortcut(act: Activity, url: String, label: String, iconBmp: Bitmap) {
        if (act.isFinishing || act.isDestroyed) return
        val launchIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).apply {
            setPackage(act.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val sm = act.getSystemService(android.content.pm.ShortcutManager::class.java)
            if (sm != null && sm.isRequestPinShortcutSupported) {
                val id = "yue_pin_${url.hashCode()}"
                val info = android.content.pm.ShortcutInfo.Builder(act, id)
                    .setShortLabel(label.take(24))
                    .setLongLabel(label.take(48))
                    .setIcon(android.graphics.drawable.Icon.createWithBitmap(iconBmp))
                    .setIntent(launchIntent)
                    .build()
                sm.requestPinShortcut(info, null)
                Toast.makeText(act, act.getString(vn.tp.yue.R.string.add_to_home_screen_done), Toast.LENGTH_SHORT).show()
                return
            }
            Toast.makeText(act, act.getString(vn.tp.yue.R.string.add_to_home_screen_unsupported), Toast.LENGTH_SHORT).show()
        } else {
            val addIntent = Intent("com.android.launcher.action.INSTALL_SHORTCUT").apply {
                putExtra(Intent.EXTRA_SHORTCUT_INTENT, launchIntent)
                putExtra(Intent.EXTRA_SHORTCUT_NAME, label.take(24))
                putExtra(Intent.EXTRA_SHORTCUT_ICON, iconBmp)
            }
            act.sendBroadcast(addIntent)
            Toast.makeText(act, act.getString(vn.tp.yue.R.string.add_to_home_screen_done), Toast.LENGTH_SHORT).show()
        }
    }

    private fun sanitizeFilename(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").trim().take(48).ifEmpty { "Yue_Page" }
}
