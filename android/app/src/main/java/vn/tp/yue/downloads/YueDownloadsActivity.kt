package vn.tp.yue.downloads

import vn.tp.yue.ui.YueToast

import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueIllustrations
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme

/**
 * Fullscreen Downloads Manager (Yue UI style):
 * - Search bar + pill filter chips (All / Active / Media / Images / Docs & APK)
 * - Live progress, speed (KB/s - MB/s), ETA & slim accent progress bar
 * - Pause, Resume, Retry, Share, Copy URL & Delete actions
 */
class YueDownloadsActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pollJob: Job? = null
    private lateinit var palette: YueTheme.Palette
    private lateinit var chipRow: LinearLayout
    private lateinit var listCol: LinearLayout

    private var activeFilter = FILTER_ALL
    private var searchQuery = ""
    private var latestRows: List<DisplayRow> = emptyList()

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

        val pauseBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueDownloadsActivity, YueIcons.PAUSE, palette.textPrimary, 19f))
            background = YueTheme.ripple(this@YueDownloadsActivity, Color.TRANSPARENT, 22f, palette.isDark)
            contentDescription = getString(R.string.download_pause_all)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueDownloadsActivity, 44f), YueTheme.dp(this@YueDownloadsActivity, 44f))
            setOnClickListener {
                DownloadCoordinator.pauseAll(this@YueDownloadsActivity)
                YueToast.show(this@YueDownloadsActivity, getString(R.string.download_pause_all))
                startRefreshLoop()
            }
        }
        val clearBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueDownloadsActivity, YueIcons.TRASH, palette.danger, 19f))
            background = YueTheme.ripple(this@YueDownloadsActivity, Color.TRANSPARENT, 22f, palette.isDark)
            contentDescription = getString(R.string.download_clear_done)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueDownloadsActivity, 44f), YueTheme.dp(this@YueDownloadsActivity, 44f)).apply {
                marginStart = YueTheme.dp(this@YueDownloadsActivity, 4f)
            }
            setOnClickListener {
                DownloadCoordinator.clearCompleted(this@YueDownloadsActivity)
                YueToast.show(this@YueDownloadsActivity, getString(R.string.download_clear_done), YueToast.Kind.SUCCESS)
                startRefreshLoop()
            }
        }
        root.addView(YueTheme.buildPageHeader(this, palette, getString(R.string.downloads), { finish() }, listOf(pauseBtn, clearBtn)))

        val (searchWrap, _) = YueTheme.buildSearchBar(this, palette, getString(R.string.download_search_hint)) { q ->
            searchQuery = q.trim()
            renderRows(latestRows)
        }
        root.addView(searchWrap)

        // Filter Chips Strip
        chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val hp = YueTheme.dp(this@YueDownloadsActivity, 16f)
            setPadding(hp, 0, hp, YueTheme.dp(this@YueDownloadsActivity, 10f))
        }
        renderFilterChips()
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(chipRow)
        }
        root.addView(chipScroll)

        listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YueDownloadsActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YueDownloadsActivity, 2f), hPad, YueTheme.dp(this@YueDownloadsActivity, 24f))
        }
        root.addView(YueTheme.createScrollView(this, listCol, maxWidthDp = 680f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val live = YueTheme.resolve(this, false)
        if (live != palette) {
            recreate()
            return
        }
        YueTheme.applySystemBars(this, palette)
        startRefreshLoop()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val live = YueTheme.resolve(this, false, newConfig.uiMode)
        if (live != palette) recreate()
    }

    override fun onPause() {
        pollJob?.cancel()
        super.onPause()
    }

    private fun renderFilterChips() {
        chipRow.removeAllViews()
        val filters = listOf(
            FILTER_ALL to getString(R.string.download_filter_all),
            FILTER_ACTIVE to getString(R.string.download_filter_active),
            FILTER_MEDIA to getString(R.string.download_filter_media),
            FILTER_IMAGE to getString(R.string.download_filter_image),
            FILTER_DOC to getString(R.string.download_filter_doc)
        )
        filters.forEachIndexed { idx, (id, label) ->
            val selected = id == activeFilter
            val chip = YueTheme.text(this, label, 12.5f, if (selected) palette.accent else palette.textSecondary, medium = selected).apply {
                background = YueTheme.ripple(this@YueDownloadsActivity, if (selected) palette.accentSoft else palette.pillBg, 16f, palette.isDark)
                setPadding(YueTheme.dp(this@YueDownloadsActivity, 12f), YueTheme.dp(this@YueDownloadsActivity, 6f),
                    YueTheme.dp(this@YueDownloadsActivity, 12f), YueTheme.dp(this@YueDownloadsActivity, 6f))
                setOnClickListener {
                    activeFilter = id
                    renderFilterChips()
                    renderRows(latestRows)
                }
            }
            chipRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (idx < filters.lastIndex) marginEnd = YueTheme.dp(this@YueDownloadsActivity, 8f)
            })
        }
    }

    private data class ActiveRowHolder(val subTv: android.widget.TextView, val bar: android.widget.ProgressBar?)
    private val rowHolders = HashMap<Long, ActiveRowHolder>()
    private var lastRowSignature = ""

    private fun startRefreshLoop() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                val rows = withContext(Dispatchers.IO) { resolveLiveRows() }
                latestRows = rows
                val sig = rows.joinToString("|") { "${it.record.externalId}:${it.effectiveStatus}" }
                if (sig != lastRowSignature || rowHolders.isEmpty()) {
                    lastRowSignature = sig
                    renderRows(rows)
                } else {
                    for (r in rows) {
                        val h = rowHolders[r.record.externalId] ?: continue
                        val host = YueNative.nativeExtractHost(r.record.url)
                        h.subTv.text = if (host.isNotEmpty()) "${r.statusText} \u2022 $host" else r.statusText
                        h.bar?.progress = r.percent
                    }
                }
                val anyActive = rows.any {
                    it.effectiveStatus == DownloadCoordinator.STATUS_RUNNING ||
                        it.effectiveStatus == DownloadCoordinator.STATUS_QUEUED ||
                        it.effectiveStatus == DownloadCoordinator.STATUS_WAITING
                }
                if (!anyActive) break
                delay(850L)
            }
        }
    }

    /** Shows the file's own thumbnail over the type icon once it is loaded. */
    private fun bindThumb(badge: FrameLayout, rec: YuePrefsClient.DownloadRecord) {
        badge.clipToOutline = true
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val show = { b: android.graphics.Bitmap? ->
            if (b != null) {
                img.setImageBitmap(b)
                if (img.parent == null) badge.addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
        }
        when {
            rec.thumbPath.isNotEmpty() -> {
                val cached = vn.tp.yue.media.YueThumbs.cached(rec.thumbPath)
                if (cached != null) show(cached) else vn.tp.yue.media.YueThumbs.loadFile(rec.thumbPath) { if (!isDestroyed) scheduleThumbRefresh() }
            }
            rec.thumbUrl.startsWith("http") -> {
                val key = "dl:${rec.externalId}"
                val cached = vn.tp.yue.media.YueThumbs.cached(key)
                if (cached != null) show(cached) else vn.tp.yue.media.YueThumbs.loadForLink(
                    this, key, rec.thumbUrl, "", isVideo = false, referer = rec.refererUrl, incognito = false
                ) { if (it != null && !isDestroyed) scheduleThumbRefresh() }
            }
        }
    }

    private var thumbRefreshPending = false
    @Volatile private var thumbsPruned = false

    private fun scheduleThumbRefresh() {
        if (thumbRefreshPending) return
        thumbRefreshPending = true
        listCol.postDelayed({
            thumbRefreshPending = false
            if (!isFinishing && !isDestroyed) renderRows(latestRows)
        }, 250L)
    }

    private data class DisplayRow(
        val record: YuePrefsClient.DownloadRecord,
        val statusText: String,
        val openableUri: Uri?,
        val openMime: String,
        val effectiveStatus: Int,
        val percent: Int,
        val category: Int
    )

    private fun classifyCategory(mime: String, filename: String): Int {
        val m = mime.lowercase()
        val f = filename.lowercase()
        return when {
            m.startsWith("video/") || m.startsWith("audio/") ||
                f.endsWith(".mp4") || f.endsWith(".mp3") || f.endsWith(".m4a") || f.endsWith(".ts") || f.endsWith(".mkv") -> FILTER_MEDIA
            m.startsWith("image/") ||
                f.endsWith(".jpg") || f.endsWith(".jpeg") || f.endsWith(".png") || f.endsWith(".webp") || f.endsWith(".gif") -> FILTER_IMAGE
            else -> FILTER_DOC
        }
    }

    private fun iconForCategory(cat: Int): String = when (cat) {
        FILTER_MEDIA -> YueIcons.VIDEO
        FILTER_IMAGE -> YueIcons.IMAGE
        else -> YueIcons.DOWNLOAD
    }

    private fun resolveLiveRows(): List<DisplayRow> {
        val dm = getSystemService(DOWNLOAD_SERVICE) as? DownloadManager
        val records = YuePrefsClient.loadDownloads(this) + DownloadCoordinator.listIncognitoRecords()
        if (!thumbsPruned) {
            thumbsPruned = true
            runCatching { DownloadCoordinator.pruneThumbs(this, records) }
            if (!YueDownloadService.isRunning) {
                runCatching { DirectStore.pruneOrphans(this, records.mapNotNullTo(HashSet()) { r -> r.partPath.takeIf { it.isNotEmpty() } }) }
                runCatching { HlsResumeState.pruneOrphans(this, records.mapTo(HashSet()) { it.externalId }) }
            }
        }
        return records.map { rec ->
            val live = DownloadCoordinator.activeProgress[rec.externalId]
            val rawMime = (live?.mimeType?.ifBlank { rec.mimeType } ?: rec.mimeType)
            val mime = YueFileType.resolveMime(rec.filename, rawMime)
            val cat = classifyCategory(mime, rec.filename)

            when {
                live != null -> {
                    val text = when {
                        rec.isHls -> getString(R.string.download_hls_merging, live.percent) + " \u2022 " + DownloadCoordinator.formatSize(live.downloadedBytes)
                        live.status == DownloadCoordinator.STATUS_QUEUED -> getString(R.string.download_status_queued)
                        else -> {
                            val sizePart = if (live.totalBytes > 0L) {
                                "${live.percent}% \u2022 ${DownloadCoordinator.formatSize(live.downloadedBytes)} / ${DownloadCoordinator.formatSize(live.totalBytes)}"
                            } else {
                                DownloadCoordinator.formatSize(live.downloadedBytes)
                            }
                            val speed = if (live.speedBps > 0L) " \u2022 ${DownloadCoordinator.formatSpeed(live.speedBps)}" else ""
                            val eta = DownloadCoordinator.formatEta(live.totalBytes, live.downloadedBytes, live.speedBps)
                            val etaStr = if (eta.isNotEmpty()) " \u2022 $eta" else ""
                            "$sizePart$speed$etaStr"
                        }
                    }
                    DisplayRow(rec, text, null, mime, live.status, live.percent, cat)
                }
                rec.isHls || rec.externalId >= 1_000_000_000L || rec.partPath.isNotEmpty() -> {
                    // "Running" with no live task left (the app was killed mid-download): it can resume.
                    val st = if (rec.status == DownloadCoordinator.STATUS_RUNNING || rec.status == DownloadCoordinator.STATUS_QUEUED) {
                        DownloadCoordinator.STATUS_PAUSED
                    } else rec.status
                    val pct = if (rec.totalBytes > 0L) ((rec.downloadedBytes * 100L) / rec.totalBytes).toInt().coerceIn(0, 100) else 0
                    val uri = rec.localUri.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }
                    // How much is saved, so Retry/Resume clearly goes on from there.
                    val saved = when {
                        rec.downloadedBytes <= 0L -> ""
                        rec.totalBytes > 0L -> " \u2022 ${DownloadCoordinator.formatSize(rec.downloadedBytes)} / ${DownloadCoordinator.formatSize(rec.totalBytes)}"
                        else -> " \u2022 ${DownloadCoordinator.formatSize(rec.downloadedBytes)}"
                    }
                    val label = when (st) {
                        DownloadCoordinator.STATUS_COMPLETED -> {
                            val sz = DownloadCoordinator.formatSize(rec.totalBytes.coerceAtLeast(rec.downloadedBytes))
                            if (rec.totalBytes > 0L || rec.downloadedBytes > 0L) "${getString(R.string.download_completed)} \u2022 $sz" else getString(R.string.download_completed)
                        }
                        DownloadCoordinator.STATUS_PAUSED -> {
                            val base = if (rec.errorCode != 0) DownloadNetwork.reasonText(this, rec.errorCode) else getString(R.string.download_status_paused)
                            base + saved
                        }
                        DownloadCoordinator.STATUS_WAITING -> getString(
                            if (rec.errorCode == DownloadNetwork.WAIT_WIFI) R.string.download_status_wait_wifi else R.string.download_status_wait_network
                        ) + saved
                        DownloadCoordinator.STATUS_QUEUED -> getString(R.string.download_status_queued)
                        else -> (if (rec.errorCode != 0) DownloadNetwork.reasonText(this, rec.errorCode) else getString(R.string.download_failed)) + saved
                    }
                    DisplayRow(rec, label, uri, mime, st, pct, cat)
                }
                else -> {
                    // Legacy DownloadManager record compatibility
                    var statusLabel = if (rec.status == DownloadCoordinator.STATUS_FAILED) getString(R.string.download_failed) else getString(R.string.download_completed)
                    var openUri: Uri? = rec.localUri.takeIf { it.startsWith("content://") }?.let { Uri.parse(it) }
                    var openMime = mime
                    var effStatus = rec.status
                    var pct = if (rec.status == DownloadCoordinator.STATUS_COMPLETED) 100 else 0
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
                                            pct = if (tot > 0L) ((dl * 100L) / tot).toInt().coerceIn(0, 100) else 0
                                            statusLabel = "$pct% \u2022 ${DownloadCoordinator.formatSize(dl)}"
                                            effStatus = DownloadCoordinator.STATUS_RUNNING
                                        }
                                        DownloadManager.STATUS_SUCCESSFUL -> {
                                            statusLabel = "${getString(R.string.download_completed)} \u2022 ${DownloadCoordinator.formatSize(tot.coerceAtLeast(dl))}"
                                            openUri = dm.getUriForDownloadedFile(rec.externalId)
                                            effStatus = DownloadCoordinator.STATUS_COMPLETED
                                            pct = 100
                                        }
                                        DownloadManager.STATUS_FAILED -> {
                                            statusLabel = getString(R.string.download_failed)
                                            effStatus = DownloadCoordinator.STATUS_FAILED
                                        }
                                    }
                                }
                            }
                        } catch (_: RuntimeException) {
                        }
                    }
                    DisplayRow(rec, statusLabel, openUri, openMime, effStatus, pct, cat)
                }
            }
        }
    }

    private fun renderRows(allRows: List<DisplayRow>) {
        listCol.removeAllViews()
        rowHolders.clear()
        val q = searchQuery.lowercase()
        val filtered = allRows.filter { row ->
            val matchFilter = when (activeFilter) {
                FILTER_ACTIVE -> row.effectiveStatus == DownloadCoordinator.STATUS_RUNNING ||
                    row.effectiveStatus == DownloadCoordinator.STATUS_PAUSED ||
                    row.effectiveStatus == DownloadCoordinator.STATUS_QUEUED ||
                    row.effectiveStatus == DownloadCoordinator.STATUS_WAITING
                FILTER_MEDIA, FILTER_IMAGE, FILTER_DOC -> row.category == activeFilter
                else -> true
            }
            val matchSearch = q.isEmpty() ||
                row.record.filename.lowercase().contains(q) ||
                row.record.url.lowercase().contains(q)
            matchFilter && matchSearch
        }

        if (filtered.isEmpty()) {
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
                background = YueIllustrations.heroIllustration(
                    this@YueDownloadsActivity,
                    YueIllustrations.HeroType.DOWNLOADS,
                    palette
                )
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this, 100f)))
            val emptyMsg = if (searchQuery.isNotBlank()) getString(R.string.search_no_results) else getString(R.string.downloads_empty)
            emptyCard.addView(YueTheme.text(this, emptyMsg, 14f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(this@YueDownloadsActivity, 10f), 0, 0)
            })
            listCol.addView(emptyCard)
            return
        }

        for (row in filtered) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = YueTheme.ripple(this@YueDownloadsActivity, YueTheme.settingsCard(palette), 20f, palette.isDark)
                clipToOutline = true
                setPadding(YueTheme.dp(this@YueDownloadsActivity, 14f), YueTheme.dp(this@YueDownloadsActivity, 12f),
                    YueTheme.dp(this@YueDownloadsActivity, 8f), YueTheme.dp(this@YueDownloadsActivity, 12f))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = YueTheme.dp(this@YueDownloadsActivity, 8f)
                }
            }
            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val badgeBg = if (row.effectiveStatus == DownloadCoordinator.STATUS_FAILED) YueTheme.withAlpha(palette.danger, 26) else palette.accentSoft
            val badgeTint = if (row.effectiveStatus == DownloadCoordinator.STATUS_FAILED) palette.danger else palette.accent
            val iconBadge = FrameLayout(this).apply {
                background = YueTheme.rounded(badgeBg, 12f, this@YueDownloadsActivity)
                addView(YueIcons.iconView(this@YueDownloadsActivity, iconForCategory(row.category), badgeTint, 18f, 38f),
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
            bindThumb(iconBadge, row.record)
            topRow.addView(iconBadge, LinearLayout.LayoutParams(YueTheme.dp(this, 44f), YueTheme.dp(this, 44f)))

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(this@YueDownloadsActivity, 12f), 0, YueTheme.dp(this@YueDownloadsActivity, 4f), 0)
            }
            info.addView(YueTheme.text(this, row.record.filename, 14f, palette.textPrimary, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            })
            val host = YueNative.nativeExtractHost(row.record.url)
            val subText = if (host.isNotEmpty()) "${row.statusText} \u2022 $host" else row.statusText
            val subColor = if (row.effectiveStatus == DownloadCoordinator.STATUS_FAILED) palette.danger else palette.textSecondary
            val subTv = YueTheme.text(this, subText, 12f, subColor).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            info.addView(subTv)
            if (row.effectiveStatus == DownloadCoordinator.STATUS_RUNNING ||
                row.effectiveStatus == DownloadCoordinator.STATUS_QUEUED ||
                row.effectiveStatus == DownloadCoordinator.STATUS_WAITING
            ) {
                rowHolders[row.record.externalId] = ActiveRowHolder(subTv, null)
            }
            topRow.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            // Primary contextual action button (Pause / Resume / Retry / Share)
            val primaryBtnIcon = when (row.effectiveStatus) {
                DownloadCoordinator.STATUS_RUNNING -> YueIcons.PAUSE
                DownloadCoordinator.STATUS_QUEUED -> YueIcons.CLOSE
                DownloadCoordinator.STATUS_WAITING -> YueIcons.PAUSE
                DownloadCoordinator.STATUS_PAUSED -> YueIcons.PLAY
                DownloadCoordinator.STATUS_FAILED ->
                    if (needsNewLink(row.record)) YueIcons.EXTERNAL else YueIcons.RELOAD
                DownloadCoordinator.STATUS_COMPLETED -> if (row.openableUri != null) YueIcons.SHARE else null
                else -> null
            }
            if (primaryBtnIcon != null) {
                val primaryDesc = when (row.effectiveStatus) {
                    DownloadCoordinator.STATUS_RUNNING -> getString(R.string.download_action_pause)
                    DownloadCoordinator.STATUS_QUEUED -> getString(R.string.cancel)
                    DownloadCoordinator.STATUS_WAITING -> getString(R.string.download_action_pause)
                    DownloadCoordinator.STATUS_PAUSED -> getString(R.string.download_action_resume)
                    DownloadCoordinator.STATUS_FAILED ->
                        getString(if (needsNewLink(row.record)) R.string.download_action_refresh_link else R.string.download_action_retry)
                    else -> getString(R.string.download_action_share)
                }
                topRow.addView(ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    contentDescription = primaryDesc
                    setImageDrawable(YueIcons.stroke(this@YueDownloadsActivity, primaryBtnIcon, palette.accent, 18f))
                    background = YueTheme.ripple(this@YueDownloadsActivity, Color.TRANSPARENT, 22f, palette.isDark)
                    layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueDownloadsActivity, 44f), YueTheme.dp(this@YueDownloadsActivity, 44f))
                    setOnClickListener {
                        when (row.effectiveStatus) {
                            DownloadCoordinator.STATUS_RUNNING -> DownloadCoordinator.pauseDownload(this@YueDownloadsActivity, row.record)
                            DownloadCoordinator.STATUS_QUEUED -> DownloadCoordinator.cancelAndDelete(this@YueDownloadsActivity, row.record)
                            DownloadCoordinator.STATUS_WAITING -> DownloadCoordinator.pauseDownload(this@YueDownloadsActivity, row.record)
                            DownloadCoordinator.STATUS_PAUSED, DownloadCoordinator.STATUS_FAILED -> {
                                if (row.effectiveStatus == DownloadCoordinator.STATUS_FAILED && needsNewLink(row.record)) {
                                    LinkRefresher.start(this@YueDownloadsActivity, row.record)
                                } else {
                                    DownloadCoordinator.resumeOrRetryDownload(this@YueDownloadsActivity, row.record)
                                }
                            }
                            DownloadCoordinator.STATUS_COMPLETED -> shareDownloadedItem(row)
                        }
                        startRefreshLoop()
                    }
                })
            }

            topRow.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = getString(R.string.menu_expand_more)
                setImageDrawable(YueIcons.stroke(this@YueDownloadsActivity, YueIcons.MORE_VERT, palette.textSecondary, 18f))
                background = YueTheme.ripple(this@YueDownloadsActivity, Color.TRANSPARENT, 22f, palette.isDark)
                layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueDownloadsActivity, 44f), YueTheme.dp(this@YueDownloadsActivity, 44f))
                setOnClickListener { showRowMenu(row) }
            })
            card.addView(topRow)

            if (row.effectiveStatus == DownloadCoordinator.STATUS_RUNNING ||
                row.effectiveStatus == DownloadCoordinator.STATUS_PAUSED ||
                row.effectiveStatus == DownloadCoordinator.STATUS_QUEUED ||
                row.effectiveStatus == DownloadCoordinator.STATUS_WAITING ||
                (row.effectiveStatus == DownloadCoordinator.STATUS_FAILED && row.percent > 0)
            ) {
                val track = FrameLayout(this).apply {
                    background = YueTheme.rounded(palette.pillBg, 2f, this@YueDownloadsActivity)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this@YueDownloadsActivity, 3f)).apply {
                        topMargin = YueTheme.dp(this@YueDownloadsActivity, 9f)
                        marginEnd = YueTheme.dp(this@YueDownloadsActivity, 6f)
                    }
                }
                val barWidth = (resources.displayMetrics.widthPixels - YueTheme.dp(this, 60f)).coerceAtLeast(100)
                val fillWidth = if (row.percent > 0) ((barWidth * row.percent) / 100).coerceAtLeast(YueTheme.dp(this, 6f)) else 0
                if (fillWidth > 0) {
                    track.addView(View(this).apply {
                        background = YueTheme.rounded(
                            if (row.effectiveStatus == DownloadCoordinator.STATUS_PAUSED) palette.textSecondary else palette.accent,
                            2f, this@YueDownloadsActivity
                        )
                    }, FrameLayout.LayoutParams(fillWidth, FrameLayout.LayoutParams.MATCH_PARENT))
                }
                card.addView(track)
            }

            card.setOnClickListener {
                when (row.effectiveStatus) {
                    DownloadCoordinator.STATUS_COMPLETED -> openDownloadedItem(row)
                    DownloadCoordinator.STATUS_PAUSED, DownloadCoordinator.STATUS_FAILED -> {
                        DownloadCoordinator.resumeOrRetryDownload(this@YueDownloadsActivity, row.record)
                        startRefreshLoop()
                    }
                    else -> showRowMenu(row)
                }
            }
            listCol.addView(card)
        }
    }

    /** An expired link cannot be retried as is: the primary action fetches a new one instead. */
    private fun needsNewLink(rec: YuePrefsClient.DownloadRecord): Boolean =
        DownloadNetwork.base(rec.errorCode) == DownloadNetwork.ERR_LINK_EXPIRED &&
            LinkRefresher.canRefresh(rec.copy(status = DownloadCoordinator.STATUS_FAILED))

    private fun showRowMenu(row: DisplayRow) {
        val items = mutableListOf<YueDialogs.MenuItem>()
        if (row.effectiveStatus == DownloadCoordinator.STATUS_COMPLETED && row.openableUri != null) {
            val uri = row.openableUri
            val fname = row.record.filename
            if (fname.endsWith(".webm", ignoreCase = true)) {
                items += YueDialogs.MenuItem(getString(R.string.download_action_remux_opus), YueIcons.AUDIO) {
                    vn.tp.yue.media.AudioConvertRunner.remuxOpusFromUri(this, uri, fname, false) {
                        startRefreshLoop()
                    }
                }
            }
            if (vn.tp.yue.media.MediaAudioTool.canExtractM4a(fname)) {
                items += YueDialogs.MenuItem(getString(R.string.download_action_extract_m4a), YueIcons.AUDIO) {
                    vn.tp.yue.media.AudioConvertRunner.extractM4aFromUri(this, uri, fname, false) {
                        startRefreshLoop()
                    }
                }
            }
            if (vn.tp.yue.media.MediaAudioTool.canConvertToMp3(fname)) {
                items += YueDialogs.MenuItem(getString(R.string.download_action_convert_mp3), YueIcons.AUDIO) {
                    vn.tp.yue.media.AudioConvertRunner.convertToMp3FromUri(this, uri, fname, incognito = false) {
                        startRefreshLoop()
                    }
                }
            }
            items += YueDialogs.MenuItem(getString(R.string.download_action_share), YueIcons.SHARE) {
                shareDownloadedItem(row)
            }
        }
        if (row.effectiveStatus == DownloadCoordinator.STATUS_RUNNING) {
            items += YueDialogs.MenuItem(getString(R.string.download_action_pause), YueIcons.PAUSE) {
                DownloadCoordinator.pauseDownload(this, row.record)
                startRefreshLoop()
            }
        }
        if (row.effectiveStatus == DownloadCoordinator.STATUS_PAUSED || row.effectiveStatus == DownloadCoordinator.STATUS_FAILED) {
            val label = getString(if (row.effectiveStatus == DownloadCoordinator.STATUS_FAILED) R.string.download_action_retry else R.string.download_action_resume)
            items += YueDialogs.MenuItem(label, YueIcons.PLAY) {
                DownloadCoordinator.resumeOrRetryDownload(this, row.record)
                startRefreshLoop()
            }
        }
        if (LinkRefresher.canRefresh(row.record.copy(status = row.effectiveStatus))) {
            items += YueDialogs.MenuItem(getString(R.string.download_action_refresh_link), YueIcons.EXTERNAL) {
                LinkRefresher.start(this, row.record)
            }
        }
        if (row.record.url.startsWith("http://") || row.record.url.startsWith("https://")) {
            items += YueDialogs.MenuItem(getString(R.string.download_action_copy_url), YueIcons.COPY) {
                val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("url", row.record.url))
                YueToast.show(this, getString(R.string.link_copied), YueToast.Kind.SUCCESS)
            }
        }
        items += YueDialogs.MenuItem(getString(R.string.delete), YueIcons.TRASH, danger = true) {
            DownloadCoordinator.cancelAndDelete(this, row.record)
            startRefreshLoop()
        }
        YueDialogs.showActionMenu(
            ctx = this,
            title = row.record.filename,
            iconPath = iconForCategory(row.category),
            palette = palette,
            items = items
        )
    }

    private fun shareDownloadedItem(row: DisplayRow) {
        val uri = row.openableUri ?: return
        val share = Intent(Intent.ACTION_SEND).apply {
            type = row.openMime.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(share, row.record.filename))
        } catch (_: ActivityNotFoundException) {
        }
    }

    private fun openDownloadedItem(row: DisplayRow) {
        val uri = row.openableUri
        if (uri != null) {
            val i = DownloadCoordinator.buildOpenDownloadedIntent(this, row.record.filename, uri, row.openMime)
            try {
                startActivity(i)
                return
            } catch (_: Throwable) {
                if (i.component != null) {
                    val fallback = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, row.openMime)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    try {
                        startActivity(fallback)
                        return
                    } catch (_: ActivityNotFoundException) {
                    }
                }
            }
        }
        try {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        } catch (_: Exception) {
            YueToast.show(this, getString(R.string.download_open_failed), YueToast.Kind.ERROR)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val FILTER_ALL = 0
        private const val FILTER_ACTIVE = 1
        private const val FILTER_MEDIA = 2
        private const val FILTER_IMAGE = 3
        private const val FILTER_DOC = 4
    }
}
