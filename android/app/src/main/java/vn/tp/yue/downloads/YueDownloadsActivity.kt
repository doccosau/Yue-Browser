package vn.tp.yue.downloads

import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme

/**
 * Fullscreen Downloads Manager:
 * - Reads synchronized records from YueDataProvider on Dispatchers.IO (never blocks UI thread!)
 * - Shows live % progress for both DownloadManager & Rust HLS streams
 * - Tap opens file cleanly via `content://` URI (including YueDownloadsFileProvider on API 24-28)
 * - Delete button actively cancels running downloads
 */
class YueDownloadsActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pollJob: Job? = null
    private lateinit var palette: YueTheme.Palette
    private lateinit var listCol: LinearLayout

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)

        val canvasBg = YueTheme.settingsCanvas(palette)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvasBg)
        }
        WindowInsetsControllerCompat.applySystemInsets(root, applyTop = true, applyBottom = true)

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(canvasBg)
            setPadding(YueTheme.dp(this@YueDownloadsActivity, 8f), YueTheme.dp(this@YueDownloadsActivity, 8f),
                YueTheme.dp(this@YueDownloadsActivity, 14f), YueTheme.dp(this@YueDownloadsActivity, 8f))
        }
        topBar.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueDownloadsActivity, YueIcons.BACK, palette.textPrimary, 20f))
            background = YueTheme.ripple(this@YueDownloadsActivity, 0, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueDownloadsActivity, 44f), YueTheme.dp(this@YueDownloadsActivity, 44f))
            setOnClickListener { finish() }
        })
        topBar.addView(YueTheme.text(this, getString(R.string.downloads), 18f, palette.textPrimary, medium = true).apply {
            setPadding(YueTheme.dp(this@YueDownloadsActivity, 8f), 0, 0, 0)
        })
        root.addView(topBar)
        root.addView(View(this).apply {
            setBackgroundColor(palette.divider)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        })

        listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = YueTheme.dp(this@YueDownloadsActivity, 12f)
            setPadding(p, p, p, p)
        }
        root.addView(ScrollView(this).apply { addView(listCol) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        startRefreshLoop()
    }

    override fun onPause() {
        pollJob?.cancel()
        super.onPause()
    }

    private fun startRefreshLoop() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                val rows = withContext(Dispatchers.IO) { resolveLiveRows() }
                renderRows(rows)
                val anyRunning = rows.any { it.running }
                if (!anyRunning) break
                delay(1500L)
            }
        }
    }

    private data class DisplayRow(
        val record: YuePrefsClient.DownloadRecord,
        val statusText: String,
        val openableUri: Uri?,
        val openMime: String,
        val running: Boolean
    )

    private fun resolveLiveRows(): List<DisplayRow> {
        val dm = getSystemService(DOWNLOAD_SERVICE) as? DownloadManager
        val records = YuePrefsClient.loadDownloads(this)
        return records.map { rec ->
            if (rec.isHls) {
                val live = DownloadCoordinator.activeHlsProgress[rec.externalId]
                when {
                    live != null -> DisplayRow(
                        rec,
                        getString(R.string.download_hls_merging, live.first) + " · " + formatSize(live.second),
                        null,
                        rec.mimeType,
                        running = true
                    )
                    rec.status == 1 && rec.localUri.isNotEmpty() -> DisplayRow(
                        rec,
                        "${getString(R.string.download_completed)} · ${formatSize(rec.totalBytes)}",
                        Uri.parse(rec.localUri),
                        rec.mimeType.ifBlank { "video/mp4" },
                        running = false
                    )
                    else -> DisplayRow(rec, getString(R.string.download_failed), null, rec.mimeType, running = false)
                }
            } else {
                var statusLabel = getString(R.string.download_completed)
                var openUri: Uri? = rec.localUri.takeIf { it.startsWith("content://") }?.let { Uri.parse(it) }
                var openMime = rec.mimeType.ifBlank { "*/*" }
                var running = false
                if (dm != null && rec.externalId > 0L) {
                    try {
                        dm.query(DownloadManager.Query().setFilterById(rec.externalId))?.use { c ->
                            if (c.moveToFirst()) {
                                val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                                val dl = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                                val tot = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                                val m = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE))
                                if (!m.isNullOrBlank()) openMime = m
                                when (st) {
                                    DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PENDING -> {
                                        val pct = if (tot > 0) ((dl * 100) / tot).toInt() else 0
                                        statusLabel = "$pct% · ${formatSize(dl)}"
                                        running = true
                                    }
                                    DownloadManager.STATUS_SUCCESSFUL -> {
                                        statusLabel = "${getString(R.string.download_completed)} · ${formatSize(tot.coerceAtLeast(dl))}"
                                        openUri = dm.getUriForDownloadedFile(rec.externalId)
                                    }
                                    DownloadManager.STATUS_FAILED -> statusLabel = getString(R.string.download_failed)
                                }
                            }
                        }
                    } catch (_: RuntimeException) {
                    }
                }
                DisplayRow(rec, statusLabel, openUri, openMime, running)
            }
        }
    }

    private fun renderRows(rows: List<DisplayRow>) {
        listCol.removeAllViews()
        if (rows.isEmpty()) {
            val emptyCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueDownloadsActivity)
                setPadding(
                    YueTheme.dp(this@YueDownloadsActivity, 20f),
                    YueTheme.dp(this@YueDownloadsActivity, 22f),
                    YueTheme.dp(this@YueDownloadsActivity, 20f),
                    YueTheme.dp(this@YueDownloadsActivity, 26f)
                )
            }
            emptyCard.addView(View(this).apply {
                background = vn.tp.yue.ui.YueIllustrations.heroIllustration(
                    this@YueDownloadsActivity,
                    vn.tp.yue.ui.YueIllustrations.HeroType.DOWNLOADS,
                    palette
                )
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this, 100f)))
            emptyCard.addView(YueTheme.text(this, getString(R.string.downloads_empty), 14f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(this@YueDownloadsActivity, 10f), 0, 0)
            })
            listCol.addView(emptyCard)
            return
        }
        for (row in rows) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(this@YueDownloadsActivity, YueTheme.settingsCard(palette), 18f, palette.isDark)
                setPadding(YueTheme.dp(this@YueDownloadsActivity, 14f), YueTheme.dp(this@YueDownloadsActivity, 12f),
                    YueTheme.dp(this@YueDownloadsActivity, 10f), YueTheme.dp(this@YueDownloadsActivity, 12f))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = YueTheme.dp(this@YueDownloadsActivity, 8f)
                }
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(YueTheme.text(this@YueDownloadsActivity, row.record.filename, 14f, palette.textPrimary, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                })
                addView(YueTheme.text(this@YueDownloadsActivity, "${row.statusText} · ${YueNative.nativeExtractHost(row.record.url)}", 12f, palette.textSecondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            card.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(this@YueDownloadsActivity, YueIcons.TRASH, palette.danger, 18f))
                layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueDownloadsActivity, 40f), YueTheme.dp(this@YueDownloadsActivity, 40f))
                setOnClickListener {
                    DownloadCoordinator.cancelAndDelete(this@YueDownloadsActivity, row.record)
                    startRefreshLoop()
                }
            })
            card.setOnClickListener { openDownloadedItem(row) }
            listCol.addView(card)
        }
    }

    private fun openDownloadedItem(row: DisplayRow) {
        val uri = row.openableUri
        if (uri != null) {
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, row.openMime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                startActivity(i)
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
        try {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.downloads_empty), Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        return when {
            bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
