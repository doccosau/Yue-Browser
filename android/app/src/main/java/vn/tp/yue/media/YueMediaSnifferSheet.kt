package vn.tp.yue.media

import vn.tp.yue.ui.YueToast

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueIllustrations
import vn.tp.yue.ui.YueTheme

/**
 * Via-style Multi-Media Sniffer Bottom Sheet:
 * Category tabs (All | Video | Audio | Images | Other) + 1-tap Play, Download, Copy, External App.
 */
object YueMediaSnifferSheet {

    interface Callbacks {
        fun onPlay(item: MediaSnifferRegistry.MediaItem)
        fun onDownload(item: MediaSnifferRegistry.MediaItem)
        fun onDownloadAudioOnly(item: MediaSnifferRegistry.MediaItem) {}
        fun onDownloadMp3(item: MediaSnifferRegistry.MediaItem) {}
        fun onCopy(item: MediaSnifferRegistry.MediaItem)
        fun onOpenExternal(item: MediaSnifferRegistry.MediaItem)
        fun onClearAll()
    }

    fun show(
        act: Activity,
        palette: YueTheme.Palette,
        registry: MediaSnifferRegistry,
        tabId: Int,
        callbacks: Callbacks,
        incognito: Boolean = false,
        nowPlayingSec: Double = 0.0
    ) {
        if (act.isFinishing || act.isDestroyed) return
        val bodyCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val tabRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, YueTheme.dp(act, 10f))
        }
        val listCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        var activeFilter = 0
        var dialogRef: Dialog? = null

        val filters = listOf(
            0 to act.getString(R.string.media_tab_all),
            1 to act.getString(R.string.media_tab_video),
            2 to act.getString(R.string.media_tab_audio),
            3 to act.getString(R.string.media_tab_image),
            4 to act.getString(R.string.media_tab_other)
        )

        lateinit var renderContent: () -> Unit
        // Thumbnails and sizes arrive one by one: redraw once for a burst of them.
        var renderPending = false
        val scheduleRender: () -> Unit = {
            if (!renderPending) {
                renderPending = true
                listCol.postDelayed({
                    renderPending = false
                    if (dialogRef?.isShowing == true && !act.isFinishing && !act.isDestroyed) renderContent()
                }, 300L)
            }
        }
        val probeMap = java.util.concurrent.ConcurrentHashMap<String, YueMediaProbe.Info>()
        val probedUrls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        var coveredByMaster: Set<String> = emptySet()
        var activeProbeStarted = false
        val startProbeIfNeeded: (List<MediaSnifferRegistry.MediaItem>) -> Unit = { allItems ->
            if (!activeProbeStarted && allItems.isNotEmpty()) {
                activeProbeStarted = true
                val toProbe = allItems.filter { (it.category == 1 || it.category == 2) && it.audioUrl.isEmpty() }.take(24)
                if (toProbe.isNotEmpty()) {
                    for (tp in toProbe) probedUrls.add(tp.url)
                    val ua = vn.tp.yue.core.UserAgentManager.cleanMobileUserAgent(act)
                    Thread({
                        val infos = YueMediaProbe.look(
                            toProbe.map { it.url },
                            { u -> vn.tp.yue.media.SniffRules.refererHeader(toProbe.firstOrNull { it.url == u }?.pageUrl.orEmpty()) },
                            ua,
                            incognito
                        )
                        val cov = HashSet<String>()
                        for (inf in infos) {
                            probeMap[inf.url] = inf
                            synchronized(inf.parts) { cov.addAll(inf.parts) }
                        }
                        coveredByMaster = cov
                        act.runOnUiThread {
                            if (dialogRef?.isShowing == true && !act.isFinishing && !act.isDestroyed) {
                                scheduleRender()
                            }
                        }
                    }, "YueSnifferProbe").start()
                }
            }
        }
        renderContent = {
            tabRow.removeAllViews()
            for ((code, label) in filters) {
                val sel = code == activeFilter
                val chip = YueTheme.text(act, label, 12f, if (sel) palette.accent else palette.textSecondary, medium = sel).apply {
                    background = YueTheme.ripple(act, if (sel) palette.accentSoft else palette.pillBg, 14f, palette.isDark)
                    setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 6f), YueTheme.dp(act, 10f), YueTheme.dp(act, 6f))
                    setOnClickListener {
                        activeFilter = code
                        renderContent()
                    }
                }
                tabRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = YueTheme.dp(act, 6f)
                })
            }

            listCol.removeAllViews()
            val page = registry.pageMetaFor(tabId)
            val rawItems = registry.listForTab(tabId, activeFilter)
            startProbeIfNeeded(rawItems)
            // Hide non-media links, dead 404/403/410 links, and child variants covered by a master playlist.
            val items = rawItems.filter {
                YueThumbs.info(it.url)?.isNotMedia != true &&
                    probeMap[it.url]?.dead != true &&
                    it.url !in coveredByMaster
            }
            val groups = groupVariants(items, probeMap, nowPlayingSec)
            if (groups.isEmpty()) {
                listCol.addView(View(act).apply {
                    background = YueIllustrations.heroIllustration(act, YueIllustrations.HeroType.MEDIA, palette)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(act, 92f)))
                val ytErr = YouTubeExtractor.lastErrorForTab(tabId)
                val emptyText = if (ytErr.isNotBlank()) {
                    act.getString(R.string.media_yt_error_hint, ytErr.take(140))
                } else {
                    act.getString(R.string.media_sniffer_empty)
                }
                listCol.addView(YueTheme.text(act, emptyText, 13.5f, palette.textSecondary).apply {
                    gravity = Gravity.CENTER
                    setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 8f), YueTheme.dp(act, 16f), YueTheme.dp(act, 14f))
                })
            } else {
                val d = dialogRef
                for (g in groups) {
                    listCol.addView(buildItemRow(act, palette, g, page, d, callbacks, incognito, probeMap, probedUrls, scheduleRender))
                }
            }
        }

        bodyCol.addView(HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(tabRow)
        })
        val scrollWrap = YueTheme.createScrollView(act, listCol)
        bodyCol.addView(scrollWrap, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        dialogRef = YueDialogs.showStyledDialog(
            ctx = act,
            palette = palette,
            title = act.getString(R.string.media_sniffer),
            iconPath = YueIcons.VIDEO,
            asBottomSheet = true,
            body = bodyCol,
            actions = listOf(
                YueDialogs.DialogAction(act.getString(R.string.media_clear), YueDialogs.ActionRole.DANGER) {
                    callbacks.onClearAll()
                },
                YueDialogs.DialogAction(act.getString(R.string.close), YueDialogs.ActionRole.SECONDARY)
            )
        )
        val clampSnifferHeight = {
            val maxH = (act.resources.displayMetrics.heightPixels * 0.44f).toInt().coerceAtLeast(YueTheme.dp(act, 180f))
            val lp = scrollWrap.layoutParams as? LinearLayout.LayoutParams
            if (lp != null && scrollWrap.height > maxH && lp.height != maxH) {
                scrollWrap.layoutParams = lp.apply { height = maxH }
            }
        }
        renderContent()
        scrollWrap.post(clampSnifferHeight)
        listCol.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> clampSnifferHeight() }

        val dlg = dialogRef ?: return
        registry.onChangedListener = { changedTabId ->
            if (changedTabId == tabId) {
                act.runOnUiThread {
                    if (dlg.isShowing && !act.isFinishing && !act.isDestroyed) {
                        scheduleRender()
                    }
                }
            }
        }
        dlg.setOnDismissListener { registry.onChangedListener = null }
    }

    /** Copies of one video in several qualities share their length; duration matching now-playing ranks first. */
    private fun groupVariants(
        items: List<MediaSnifferRegistry.MediaItem>,
        probeMap: Map<String, YueMediaProbe.Info> = emptyMap(),
        nowPlayingSec: Double = 0.0
    ): List<List<MediaSnifferRegistry.MediaItem>> {
        val out = LinkedHashMap<String, MutableList<MediaSnifferRegistry.MediaItem>>()
        for (it in items) {
            val dur = durationSec(it, probeMap)
            val key = if (it.category == 1 && !it.isHls && dur >= 1.0) "d:${Math.round(dur)}" else "u:${it.url}"
            out.getOrPut(key) { mutableListOf() }.add(it)
        }
        val groups = out.values.map { g ->
            g.sortedWith(
                compareByDescending<MediaSnifferRegistry.MediaItem> { if (it.priority >= 95) it.priority else 0 }
                    .thenByDescending { height(it, probeMap) }
                    .thenByDescending { size(it, probeMap) }
            )
                .distinctBy { v ->
                    val h = height(v, probeMap)
                    val s = size(v, probeMap)
                    when {
                        s > 0L -> "$h:$s"
                        h > 0 && v.category == 1 -> "$h:${v.badge}:${v.bitrateKbps}"
                        else -> v.url
                    }
                }
        }
        if (nowPlayingSec <= 0.0) return groups
        return groups.sortedByDescending { g ->
            val top = g.first()
            val d = durationSec(top, probeMap)
            if (d > 0.0 && kotlin.math.abs(d - nowPlayingSec) < 5.0) 1e18 + size(top, probeMap).coerceAtLeast(0L)
            else size(top, probeMap).coerceAtLeast(0L).toDouble()
        }
    }

    private fun durationSec(it: MediaSnifferRegistry.MediaItem, probeMap: Map<String, YueMediaProbe.Info> = emptyMap()): Double =
        when {
            it.durationSec > 0 -> it.durationSec
            (probeMap[it.url]?.seconds ?: 0.0) > 0.0 -> probeMap[it.url]!!.seconds
            else -> (YueThumbs.info(it.url)?.durationMs ?: 0L) / 1000.0
        }

    private fun height(it: MediaSnifferRegistry.MediaItem, probeMap: Map<String, YueMediaProbe.Info> = emptyMap()): Int {
        val i = YueThumbs.info(it.url)
        val p = probeMap[it.url]
        val w = if (it.width > 0) it.width else i?.width ?: 0
        val h = if (it.height > 0) it.height else i?.height ?: (p?.height ?: 0)
        return minOf(w, h).takeIf { it > 0 } ?: h
    }

    private fun size(it: MediaSnifferRegistry.MediaItem, probeMap: Map<String, YueMediaProbe.Info> = emptyMap()): Long =
        YueThumbs.info(it.url)?.sizeBytes?.takeIf { s -> s > 0L } ?: probeMap[it.url]?.bytes ?: -1L

    private fun formatDuration(sec: Double): String {
        val t = sec.toLong()
        return if (t >= 3600) String.format("%d:%02d:%02d", t / 3600, (t % 3600) / 60, t % 60) else String.format("%d:%02d", t / 60, t % 60)
    }

    /** "1080p • 3:21 • 45.2 MB" or "OPUS • 160 kbps • 3:21 • 4.2 MB" from whatever is known so far. */
    private fun detailLine(item: MediaSnifferRegistry.MediaItem, probeMap: Map<String, YueMediaProbe.Info> = emptyMap()): String {
        val parts = mutableListOf(item.badge)
        height(item, probeMap).takeIf { it > 0 }?.let { h ->
            parts += when {
                h >= 4320 -> "8K (${h}p)"
                h >= 2880 -> "5K (${h}p)"
                h >= 2160 -> "4K (${h}p)"
                h >= 1440 -> "2K (${h}p)"
                else -> "${h}p"
            }
        }
        item.bitrateKbps.takeIf { it > 0 }?.let { parts += "$it kbps" }
        durationSec(item, probeMap).takeIf { it >= 1.0 }?.let { parts += formatDuration(it) }
        size(item, probeMap).takeIf { it > 0 }?.let { parts += vn.tp.yue.downloads.DownloadCoordinator.formatSize(it) }
        parts += YueNative.nativeExtractHost(item.url)
        return parts.filter { it.isNotBlank() }.joinToString(" \u2022 ")
    }

    /** File name from the video's title when there is one, keeping the link's extension. */
    private fun niceName(item: MediaSnifferRegistry.MediaItem, page: MediaSnifferRegistry.PageMeta?): String {
        val title = item.title.ifBlank { if (item.category == 1 || item.category == 2) page?.title.orEmpty() else "" }.trim()
        if (title.isEmpty()) return item.filename
        // A stream (HLS/DASH) is saved as one MP4/M4A file, not as its playlist.
        val ext = item.filename.substringAfterLast('.', "").lowercase().takeIf { it.length in 2..5 && it != "m3u8" && it != "mpd" }
            ?: when {
                item.category == 2 && item.badge == "OPUS" -> "opus"
                item.category == 2 && item.badge == "MP3" -> "mp3"
                item.category == 2 -> "m4a"
                else -> "mp4"
            }
        return vn.tp.yue.downloads.DownloadCoordinator.sanitizeFileName("${title.take(90)}.$ext")
    }

    private fun buildItemRow(
        act: Activity,
        palette: YueTheme.Palette,
        group: List<MediaSnifferRegistry.MediaItem>,
        page: MediaSnifferRegistry.PageMeta?,
        dialog: Dialog?,
        callbacks: Callbacks,
        incognito: Boolean,
        probeMap: Map<String, YueMediaProbe.Info>,
        probedUrls: Set<String>,
        onInfo: () -> Unit
    ): LinearLayout {
        val item = group.first()
        val cover = when {
            item.category == 3 -> item.url
            item.thumbUrl.isNotBlank() -> item.thumbUrl
            item.category == 1 || item.category == 2 -> page?.thumbUrl.orEmpty()
            else -> ""
        }
        val name = niceName(item, page)
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.bg, 14f, act, palette.divider, 1f)
            setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 10f), YueTheme.dp(act, 12f), YueTheme.dp(act, 10f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(act, 8f)
            }
        }
        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // Thumbnail: the original cover, else a frame from the video, else the type icon.
        val wide = item.category == 1
        val thumbW = YueTheme.dp(act, if (wide) 96f else 54f)
        val thumbH = YueTheme.dp(act, 54f)
        val thumb = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            background = YueTheme.rounded(palette.accentSoft, 10f, act)
            clipToOutline = true
            val icon = when (item.category) {
                1 -> YueIcons.VIDEO
                2 -> YueIcons.AUDIO
                3 -> YueIcons.IMAGE
                else -> YueIcons.DOWNLOAD
            }
            setImageDrawable(YueIcons.stroke(act, icon, palette.accent, 20f))
            tag = item.url
        }
        val showBitmap = { b: android.graphics.Bitmap? ->
            if (b != null && thumb.tag == item.url) {
                thumb.scaleType = ImageView.ScaleType.CENTER_CROP
                thumb.setImageBitmap(b)
            }
        }
        YueThumbs.cached(item.url)?.let(showBitmap) ?: YueThumbs.loadForLink(
            act, item.url, cover, item.url,
            isVideo = wide && !item.isHls && item.badge != "DASH",
            referer = item.pageUrl, incognito = incognito
        ) { showBitmap(it) }
        val alreadyProbed = item.url in probedUrls
        if ((item.category == 1 || item.category == 2) && !item.isHls && !alreadyProbed && YueThumbs.info(item.url) == null) {
            YueThumbs.probe(act, item.url, item.pageUrl, incognito, isVideo = wide && item.badge != "DASH") { onInfo() }
        }
        top.addView(thumb, LinearLayout.LayoutParams(thumbW, thumbH))

        val titleCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 10f), 0, 0, 0)
            addView(YueTheme.text(act, name, 13.5f, palette.textPrimary, medium = true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(YueTheme.text(act, detailLine(item, probeMap), 11.5f, palette.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (group.size > 1) {
                addView(YueTheme.text(act, act.getString(R.string.media_more_qualities, group.size), 11f, palette.accent, medium = true).apply {
                    setPadding(0, YueTheme.dp(act, 2f), 0, 0)
                })
            }
        }
        top.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(top)

        val btnRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, YueTheme.dp(act, 8f), 0, 0)
        }
        fun smallBtn(icon: String, label: String, primary: Boolean, click: () -> Unit): LinearLayout {
            return LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = YueTheme.ripple(act, if (primary) palette.accentSoft else palette.pillBg, 12f, palette.isDark)
                setPadding(YueTheme.dp(act, 8f), YueTheme.dp(act, 6f), YueTheme.dp(act, 8f), YueTheme.dp(act, 6f))
                val c = if (primary) palette.accent else palette.textPrimary
                addView(ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(act, icon, c, 14f))
                }, LinearLayout.LayoutParams(YueTheme.dp(act, 16f), YueTheme.dp(act, 16f)))
                addView(YueTheme.text(act, label, 11.5f, c, medium = primary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(YueTheme.dp(act, 4f), 0, 0, 0)
                })
                setOnClickListener {
                    dialog?.dismiss()
                    click()
                }
            }
        }
        // The chosen copy, using any verified CDN mirror, named after the video with its cover.
        fun prepared(v: MediaSnifferRegistry.MediaItem): MediaSnifferRegistry.MediaItem {
            val resolved = probeMap[v.url]?.resolvedUrl.orEmpty().ifBlank { v.url }
            return v.copy(url = resolved, filename = niceName(v, page), thumbUrl = cover)
        }
        fun download(v: MediaSnifferRegistry.MediaItem) {
            if (v.badge == "DASH" && !vn.tp.yue.downloads.YueDash.isMpdUrl(v.url)) {
                YueDialogs.showConfirm(
                    ctx = act,
                    title = name,
                    message = act.getString(R.string.media_dash_download_only),
                    positiveText = act.getString(R.string.media_download),
                    negativeText = act.getString(R.string.cancel),
                    iconPath = YueIcons.WARN,
                    palette = palette,
                    onPositive = { callbacks.onDownload(prepared(v)) }
                )
            } else {
                callbacks.onDownload(prepared(v))
            }
        }
        // A video with a separate audio track would play silent: offer it for download only.
        if ((item.category == 1 || item.category == 2) && item.audioUrl.isEmpty()) {
            btnRow.addView(smallBtn(YueIcons.PLAY, act.getString(R.string.media_play), false) {
                if (item.badge == "DASH") {
                    YueToast.show(act, act.getString(R.string.media_dash_download_only))
                } else {
                    callbacks.onPlay(prepared(item))
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
        }
        val dlBtn = smallBtn(YueIcons.DOWNLOAD, act.getString(R.string.media_download), true) {
            download(item)
        }
        val hasExtraAudioOpts = item.isHls || item.audioUrl.isNotEmpty() || item.category == 1 ||
            (item.category == 2 && item.badge != "MP3")
        if (group.size > 1 || hasExtraAudioOpts) {
            dlBtn.setOnLongClickListener {
                val menuItems = mutableListOf<YueDialogs.MenuItem>()
                for (v in group) {
                    val h = height(v, probeMap)
                    val codec = probeMap[v.url]?.codec?.trim().orEmpty().takeIf { it.length in 3..5 && it.all { c -> c.isLetterOrDigit() } }?.uppercase()
                    val label = listOfNotNull(
                        if (h > 0) "${h}p" else v.badge,
                        codec,
                        v.bitrateKbps.takeIf { it > 0 }?.let { "$it kbps" },
                        size(v, probeMap).takeIf { it > 0 }?.let { vn.tp.yue.downloads.DownloadCoordinator.formatSize(it) }
                    ).joinToString(" \u2022 ")
                    menuItems += YueDialogs.MenuItem(label, YueIcons.DOWNLOAD) {
                        dialog?.dismiss()
                        download(v)
                    }
                }
                if (item.isHls || item.audioUrl.isNotEmpty()) {
                    menuItems += YueDialogs.MenuItem(act.getString(R.string.media_audio_only_m4a), YueIcons.AUDIO) {
                        dialog?.dismiss()
                        callbacks.onDownloadAudioOnly(prepared(item))
                    }
                }
                if (item.isHls || item.audioUrl.isNotEmpty() || item.category == 1 || (item.category == 2 && item.badge != "MP3")) {
                    menuItems += YueDialogs.MenuItem(act.getString(R.string.media_download_mp3), YueIcons.AUDIO) {
                        dialog?.dismiss()
                        callbacks.onDownloadMp3(prepared(item))
                    }
                }
                YueDialogs.showActionMenu(
                    ctx = act,
                    title = if (group.size > 1) act.getString(R.string.media_pick_quality) else act.getString(R.string.media_download_options),
                    iconPath = if (item.category == 2) YueIcons.AUDIO else YueIcons.VIDEO,
                    palette = palette,
                    items = menuItems
                )
                true
            }
        }
        btnRow.addView(dlBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
        btnRow.addView(smallBtn(YueIcons.COPY, act.getString(R.string.copy), false) { callbacks.onCopy(prepared(item)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
        btnRow.addView(smallBtn(YueIcons.EXTERNAL, act.getString(R.string.media_external), false) { callbacks.onOpenExternal(prepared(item)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(btnRow)
        return card
    }
}
