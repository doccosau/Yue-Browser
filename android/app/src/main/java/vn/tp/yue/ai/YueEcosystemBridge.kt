package vn.tp.yue.ai

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Signed 2-way Ecosystem Bridge between Yue Browser (A Yue) and Tich Phong Nhac Quan.
 * Uses scoped ContentResolver.call("vn.io.nhacquan.yuebridge") to query playback, control audio,
 * play songs directly, and delegate playlist/Cổ Phong AI tasks to Tri Am Dao Si silently,
 * gracefully falling back to nhacquan:// deep-links when an older app build is installed.
 */
object YueEcosystemBridge {

    private const val NHAC_QUAN_PKG = "vn.io.nhacquan"
    private const val NHAC_QUAN_AUTHORITY = "vn.io.nhacquan.yuebridge"
    private const val NHAC_QUAN_CATALOG_URL = "https://img.nhacquan.io.vn/catalog/init-v1.json"
    private val BRIDGE_URI: Uri = Uri.parse("content://$NHAC_QUAN_AUTHORITY")

    private data class CatalogSongMeta(
        val id: String,
        val title: String,
        val artist: String,
        val createdAt: Long
    )

    @Volatile
    private var cachedNewest: Pair<Long, List<CatalogSongMeta>>? = null

    data class BridgeOutcome(
        val ok: Boolean,
        val message: String,
        val rawJson: JSONObject = JSONObject(),
        val card: AgentActionCard? = null
    ) {
        /** The reply is a question for the user, so it must be read out and answered. */
        val asksUser: Boolean get() = rawJson.optBoolean("needs_user_answer", false)

        /** Music is starting: A Yue stays quiet instead of talking over it. */
        val startsMusic: Boolean
            get() = ok && !asksUser && (!rawJson.has("playState") || rawJson.optString("playState") in setOf("playing", "loading"))
    }

    fun isNhacQuanInstalled(ctx: Context): Boolean = runCatching {
        val pm = ctx.packageManager
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(NHAC_QUAN_PKG, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(NHAC_QUAN_PKG, 0)
        }
        true
    }.getOrDefault(false)

    @Volatile
    private var bridgeReadyCache: Boolean? = null

    @Volatile
    private var cachedBridgeVersion: Int = 0

    @Volatile
    private var cachedCapabilities: Set<String> = emptySet()

    fun isNhacQuanBridgeReady(ctx: Context): Boolean {
        bridgeReadyCache?.let { return it }
        val resolved = runCatching {
            val pm = ctx.packageManager
            if (Build.VERSION.SDK_INT >= 33) {
                pm.resolveContentProvider(NHAC_QUAN_AUTHORITY, PackageManager.ComponentInfoFlags.of(0L)) != null
            } else {
                @Suppress("DEPRECATION")
                pm.resolveContentProvider(NHAC_QUAN_AUTHORITY, 0) != null
            }
        }.getOrDefault(false)
        if (resolved) bridgeReadyCache = true
        return resolved
    }

    /** Pre-warms Nhạc Quán ContentProvider + caches bridgeVersion & capabilities without blocking UI. */
    fun warmup(ctx: Context) {
        if (!isNhacQuanBridgeReady(ctx)) return
        runCatching {
            val res = ctx.contentResolver.call(BRIDGE_URI, "ping", null, null) ?: return@runCatching
            val raw = res.getString("json").orEmpty()
            if (raw.isNotBlank()) {
                val obj = JSONObject(raw)
                cachedBridgeVersion = obj.optInt("bridgeVersion", 1)
                val caps = obj.optJSONArray("capabilities")
                if (caps != null) {
                    cachedCapabilities = buildSet {
                        for (i in 0 until caps.length()) add(caps.optString(i))
                    }
                }
            }
        }
    }

    fun supportsV3(ctx: Context): Boolean {
        if (cachedBridgeVersion == 0) warmup(ctx)
        return cachedBridgeVersion >= 3
    }

    fun getStatus(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "get_status", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Unavailable"), obj)
        val playing = obj.optBoolean("isPlaying")
        val title = obj.optString("title")
        val artist = obj.optString("artist")
        val songId = obj.optString("songId")
        val head = when {
            title.isNotBlank() && playing -> "Nhạc Quán đang phát \"$title\" (${artist.ifBlank { "Cổ Phong" }})."
            title.isNotBlank() -> "Nhạc Quán đang tạm dừng ở \"$title\" (${artist.ifBlank { "Cổ Phong" }})."
            else -> "Nhạc Quán hiện chưa phát bài nào."
        }
        val extra = buildList {
            val dur = obj.optLong("durationSec", 0L)
            if (title.isNotBlank() && dur > 0) add("${clock(obj.optLong("positionSec"))}/${clock(dur)}")
            obj.optString("nextTitle").takeIf { it.isNotBlank() }?.let { add("tiếp theo: \"$it\"") }
            obj.optInt("sleepTimerMinutesLeft", 0).takeIf { it > 0 }?.let { add("tắt nhạc sau $it phút") }
        }
        val msg = if (extra.isEmpty()) head else head + " " + extra.joinToString(" • ").replaceFirstChar { it.uppercase() } + "."
        val deep = if (songId.isNotBlank()) "nhacquan://song/$songId" else "nhacquan://home"
        return BridgeOutcome(
            ok = true,
            message = msg,
            rawJson = obj,
            card = AgentActionCard("app", title.ifBlank { "Tịch Phong Nhạc Quán" }, if (playing) "Đang phát • Chạm để mở" else "Nhạc Quán • Chạm để mở", actionUrl = deep, actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun controlPlayback(ctx: Context, command: String): BridgeOutcome {
        val obj = callBridge(ctx, "control", command, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Control failed"), obj)
        val title = obj.optString("title")
        val desc = when (command.lowercase()) {
            "pause", "stop" -> "Đã tạm dừng nhạc trong Nhạc Quán."
            "play", "toggle" ->
                if (obj.optString("playState") == "paused") "Đã tạm dừng nhạc trong Nhạc Quán."
                else nowPlaying(obj, "Tiếp tục phát")
            "next" -> nowPlaying(obj, "Bài tiếp theo")
            "prev", "previous" -> nowPlaying(obj, "Quay lại bài")
            "shuffle" -> nowPlaying(obj, "Phát ngẫu nhiên, bắt đầu với")
            "shuffle_on" -> "Đã bật trộn bài trong Nhạc Quán."
            "shuffle_off" -> "Đã tắt trộn bài trong Nhạc Quán."
            "repeat_one" -> "Đã bật lặp lại 1 bài trong Nhạc Quán."
            "repeat_all" -> "Đã bật lặp lại toàn bộ danh sách trong Nhạc Quán."
            "repeat_off" -> "Đã tắt chế độ lặp lại trong Nhạc Quán."
            "repeat" -> "Đã chuyển chế độ lặp lại trong Nhạc Quán."
            "restart", "replay" -> "Đã phát lại bài hát từ đầu trong Nhạc Quán."
            "shuffle_queue" -> "Đã xáo trộn hàng chờ hiện tại trong Nhạc Quán."
            "video_on" -> "Đã chuyển sang chế độ Video MV."
            "video_off" -> "Đã chuyển về phát âm thanh nền."
            "video_toggle" -> "Đã đổi chế độ Video MV / Âm thanh nền."
            else -> "Đã gửi lệnh tới Nhạc Quán."
        }
        return BridgeOutcome(
            ok = true,
            message = desc,
            rawJson = obj,
            card = AgentActionCard("app", "Nhạc Quán", title.ifBlank { desc }, actionUrl = "nhacquan://home", actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun playSong(ctx: Context, query: String): BridgeOutcome {
        val q = query.trim()
        if (q.isEmpty()) return BridgeOutcome(false, "Thiếu tên bài hát để tìm trong Nhạc Quán.")
        val obj = callBridge(ctx, "play_song", q, null)
        if (obj != null) {
            if (obj.optBoolean("notInCatalog")) {
                // Never switch to YouTube on our own: the user decides.
                YueMusicRouting.ask(YueMusicRouting.Pending.SearchChieuAm(q))
                return BridgeOutcome(
                    ok = true,
                    message = "Kho Nhạc Quán chưa có \"$q\". Có muốn tìm bên Chiếu Âm (YouTube) không?",
                    rawJson = obj.put("ok", true).put("needs_user_answer", true)
                )
            }
            if (!obj.optBoolean("ok")) {
                return BridgeOutcome(false, obj.optString("error", "Không tìm thấy bài \"$q\" trong Nhạc Quán."), obj)
            }
            val title = obj.optString("title", q)
            val artist = obj.optString("artist")
            val deep = obj.optString("deepLink", "nhacquan://home")
            return BridgeOutcome(
                ok = true,
                message = nowPlaying(obj, "Đang phát từ kho Nhạc Quán"),
                rawJson = obj,
                card = AgentActionCard("app", title, "Phát trên Nhạc Quán • $artist", actionUrl = deep, actionPackage = NHAC_QUAN_PKG)
            )
        }
        // Fallback when user has an older Nhac Quan build without YueBridgeProvider
        return fallbackOpenNhacQuan(ctx, "nhacquan://search", q)
    }

    fun askTriAm(
        ctx: Context,
        prompt: String,
        autoPlay: Boolean = true,
        savePlaylist: Boolean = false
    ): BridgeOutcome {
        val q = prompt.trim()
        if (q.isEmpty()) return BridgeOutcome(false, "Thiếu yêu cầu gửi tới Tri Âm Đạo Sĩ.")
        val extras = Bundle().apply {
            putBoolean("auto_play", autoPlay)
            putBoolean("save_playlist", savePlaylist)
        }
        val obj = callBridge(ctx, "ask_triam", q, extras)
        if (obj != null) {
            if (!obj.optBoolean("ok")) {
                return BridgeOutcome(false, obj.optString("error", "Tri Âm Đạo Sĩ tạm bận."), obj)
            }
            val reply = obj.optString("reply")
            val plName = obj.optString("playlistName")
            val plSaved = obj.optBoolean("playlistSaved")
            val songs = obj.optJSONArray("songs")
            val deep = obj.optString("deepLink", "nhacquan://triam")
            val sb = StringBuilder()
            if (reply.isNotBlank()) sb.append(reply)
            if (songs != null && songs.length() > 0) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append(if (plName.isNotBlank()) "Tuyển tập \"$plName\"" else "Danh sách Tri Âm đề xuất")
                if (plSaved) sb.append(" (Đã lưu vào Thư viện)")
                sb.append(":\n")
                for (i in 0 until songs.length()) {
                    val s = songs.optJSONObject(i) ?: continue
                    sb.append(i + 1).append(". ").append(s.optString("title"))
                    val art = s.optString("artist")
                    if (art.isNotBlank()) sb.append(" - ").append(art)
                    sb.append('\n')
                }
            }
            val cardTitle = plName.ifBlank { "Tri Âm Đạo Sĩ • Nhạc Quán" }
            val cardSub = if (songs != null && songs.length() > 0) {
                "${songs.length()} ca khúc • Chạm để mở Nhạc Quán"
            } else {
                "Phản hồi từ AI Nhạc Quán"
            }
            return BridgeOutcome(
                ok = true,
                message = sb.toString().trim(),
                rawJson = obj,
                card = AgentActionCard("assistant", cardTitle, cardSub, actionUrl = deep, actionPackage = NHAC_QUAN_PKG)
            )
        }
        return fallbackOpenNhacQuan(ctx, "nhacquan://triam?prompt=${Uri.encode(q)}", q)
    }

    fun searchAndPlayChieuAm(
        ctx: Context,
        query: String,
        autoPlay: Boolean = true,
        videoMode: Boolean = false
    ): BridgeOutcome {
        val q = query.trim()
        if (q.isEmpty()) return BridgeOutcome(false, "Thiếu từ khóa tìm kiếm trên Chiếu Âm.")
        val extras = Bundle().apply {
            putBoolean("auto_play", autoPlay)
            putBoolean("video_mode", videoMode)
            putInt("play_index", if (autoPlay) 0 else -1)
        }
        val obj = callBridge(ctx, "chieu_am_search", q, extras)
        if (obj != null) {
            if (!obj.optBoolean("ok")) {
                return BridgeOutcome(false, obj.optString("error", "Không tìm thấy \"$q\" trên Chiếu Âm."), obj)
            }
            val leadTitle = obj.optString("leadTitle", q)
            val leadArtist = obj.optString("leadArtist")
            val count = obj.optInt("count", 0)
            val tracks = obj.optJSONArray("tracks")
            val deep = obj.optString("deepLink", "nhacquan://chieu_anh")

            if (videoMode) {
                runCatching {
                    ctx.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(deep)).apply {
                            setPackage(NHAC_QUAN_PKG)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                }
            }

            val sb = StringBuilder()
            if (autoPlay) {
                sb.append("Tìm thấy $count kết quả trên Chiếu Âm (YouTube) và ")
                    .append(if (videoMode) "mở MV" else "phát ngầm")
                    .append(" \"$leadTitle\"")
                if (leadArtist.isNotBlank()) sb.append(" - ").append(leadArtist)
                sb.append('.')
            } else {
                sb.append("Tìm thấy $count kết quả trên Chiếu Âm cho \"$q\":\n")
            }
            if (tracks != null && tracks.length() > 1) {
                sb.append("\nDanh sách gợi ý:")
                for (i in 0 until minOf(5, tracks.length())) {
                    val t = tracks.optJSONObject(i) ?: continue
                    sb.append("\n").append(i + 1).append(". ").append(t.optString("title"))
                    val art = t.optString("artist")
                    if (art.isNotBlank()) sb.append(" - ").append(art)
                }
            }
            return BridgeOutcome(
                ok = true,
                message = sb.toString().trim(),
                rawJson = obj,
                card = AgentActionCard(
                    "app",
                    leadTitle.ifBlank { "Chiếu Âm • Nhạc Quán" },
                    if (videoMode) "Đang mở MV trên Chiếu Âm • $count kết quả" else "Chiếu Âm YouTube • $count kết quả",
                    actionUrl = deep,
                    actionPackage = NHAC_QUAN_PKG
                )
            )
        }
        return fallbackOpenNhacQuan(ctx, "nhacquan://chieu_anh_search", q)
    }

    fun playNewestSongs(ctx: Context, autoPlay: Boolean = true): BridgeOutcome {
        if (!isNhacQuanBridgeReady(ctx)) return notReadyOutcome(ctx)
        val newest = fetchNewestCatalogSongs()
        if (newest.isNotEmpty()) {
            val lead = newest.first()
            if (autoPlay) {
                val extras = Bundle().apply { putString("song_id", lead.id) }
                val obj = callBridge(ctx, "play_song", lead.title, extras)
                if (obj != null && obj.optBoolean("ok")) {
                    val msg = buildString {
                        append(nowPlaying(obj, "Đang phát bài mới nhất trên Nhạc Quán"))
                        if (newest.size > 1) {
                            append("\nTop bài mới phát hành:")
                            for (i in 0 until minOf(5, newest.size)) {
                                val s = newest[i]
                                append('\n').append(i + 1).append(". ").append(s.title)
                                if (s.artist.isNotBlank()) append(" - ").append(s.artist)
                            }
                        }
                    }
                    return BridgeOutcome(
                        ok = true,
                        message = msg,
                        rawJson = obj,
                        card = AgentActionCard(
                            "app",
                            lead.title,
                            "Bài mới nhất trên Nhạc Quán • ${lead.artist.ifBlank { "Cổ Phong" }}",
                            actionUrl = obj.optString("deepLink", "nhacquan://song/${lead.id}"),
                            actionPackage = NHAC_QUAN_PKG
                        )
                    )
                }
            } else {
                val sb = StringBuilder("Các bài mới nhất trên Nhạc Quán:\n")
                for (i in 0 until minOf(6, newest.size)) {
                    val s = newest[i]
                    if (i > 0) sb.append('\n')
                    sb.append(i + 1).append(". ").append(s.title)
                    if (s.artist.isNotBlank()) sb.append(" - ").append(s.artist)
                }
                val arr = JSONArray()
                for (s in newest.take(6)) {
                    arr.put(JSONObject().put("id", s.id).put("title", s.title).put("artist", s.artist))
                }
                return BridgeOutcome(
                    ok = true,
                    message = sb.toString().trim(),
                    rawJson = JSONObject().put("ok", true).put("items", arr),
                    card = AgentActionCard("app", "Bài mới nhất • Nhạc Quán", "Mở trong Tịch Phong Nhạc Quán", actionUrl = "nhacquan://explore", actionPackage = NHAC_QUAN_PKG)
                )
            }
        }
        return browseNhacQuan(ctx, "newest", "", autoPlay = autoPlay)
    }

    private fun fetchNewestCatalogSongs(): List<CatalogSongMeta> {
        val now = System.currentTimeMillis()
        cachedNewest?.let { (ts, list) ->
            if (now - ts < 5 * 60 * 1000L && list.isNotEmpty()) return list
        }
        val raw = runCatching {
            val conn = (URL(NHAC_QUAN_CATALOG_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("Accept", "application/json")
            }
            try {
                if (conn.responseCode in 200..299) conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull() ?: return emptyList()

        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val songsObj = root.optJSONObject("songs") ?: return emptyList()
        val out = ArrayList<CatalogSongMeta>()
        val keys = songsObj.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val item = songsObj.optJSONObject(id) ?: continue
            val title = item.optString("title").trim()
            if (title.isEmpty()) continue
            val artist = item.optString("artist").trim()
            val createdMs = parseCreatedAtMs(item.opt("created_at") ?: item.opt("createdAt"))
            out.add(CatalogSongMeta(id, title, artist, createdMs))
        }
        if (out.isEmpty()) return emptyList()
        val sorted = out.sortedWith(compareByDescending<CatalogSongMeta> { it.createdAt }.thenByDescending { it.id }).take(10)
        cachedNewest = now to sorted
        return sorted
    }

    private fun parseCreatedAtMs(raw: Any?): Long {
        if (raw is Number) {
            val v = raw.toLong()
            return if (v in 1L..9_999_999_999L) v * 1000L else v
        }
        val s = raw?.toString()?.trim().orEmpty()
        if (s.isEmpty()) return 0L
        s.toLongOrNull()?.let { v ->
            return if (v in 1L..9_999_999_999L) v * 1000L else v
        }
        for (fmt in listOf("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd HH:mm:ss")) {
            val parsed = runCatching {
                SimpleDateFormat(fmt, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(s)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return 0L
    }

    fun browseNhacQuan(
        ctx: Context,
        section: String,
        query: String = "",
        autoPlay: Boolean = false
    ): BridgeOutcome {
        val extras = Bundle().apply {
            putString("query", query)
            putBoolean("auto_play", autoPlay)
        }
        val obj = callBridge(ctx, "browse_library", section, extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) {
            return BridgeOutcome(false, obj.optString("error", "Không đọc được dữ liệu Nhạc Quán."), obj)
        }
        val label = obj.optString("sectionLabel", "Nhạc Quán")
        val autoTitle = obj.optString("autoPlayedTitle")
        val deep = obj.optString("deepLink", "nhacquan://library")
        val items = obj.optJSONArray("items")
        val sb = StringBuilder()
        if (autoTitle.isNotBlank()) {
            sb.append("Đã phát $label (bài đầu: \"$autoTitle\").")
        } else {
            sb.append(label).append(" (${items?.length() ?: 0} mục):")
        }
        if (items != null && items.length() > 0) {
            for (i in 0 until minOf(6, items.length())) {
                val it = items.optJSONObject(i) ?: continue
                sb.append('\n').append(i + 1).append(". ").append(it.optString("title"))
                val sub = it.optString("artist")
                if (sub.isNotBlank()) sb.append(" - ").append(sub)
            }
        }
        return BridgeOutcome(
            ok = true,
            message = sb.toString().trim(),
            rawJson = obj,
            card = AgentActionCard("app", label, "Mở trong Tịch Phong Nhạc Quán", actionUrl = deep, actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun setAudioEffect(ctx: Context, presetOrCommand: String): BridgeOutcome {
        val obj = callBridge(ctx, "set_audio_fx", presetOrCommand.trim(), null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Chỉnh âm thanh thất bại"), obj)
        val label = obj.optString("appliedLabel", "Đã cập nhật âm thanh Nhạc Quán")
        val deep = obj.optString("deepLink", "nhacquan://sound_effect")
        return BridgeOutcome(
            ok = true,
            message = label,
            rawJson = obj,
            card = AgentActionCard("app", label, "EQ & Hiệu ứng Âm thanh • Nhạc Quán", actionUrl = deep, actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun playVault(
        ctx: Context,
        source: String,
        query: String = "",
        shuffle: Boolean = false,
        autoPlay: Boolean = true
    ): BridgeOutcome {
        val extras = Bundle().apply {
            putString("query", query.trim())
            putBoolean("shuffle", shuffle)
            putBoolean("auto_play", autoPlay)
        }
        val obj = callBridge(ctx, "vault_play", source, extras)
        if (obj != null) {
            if (!obj.optBoolean("ok")) {
                return BridgeOutcome(false, obj.optString("error", "Không mở được tàng thư."), obj)
            }
            val vaultLabel = obj.optString("vaultLabel", "Tàng Thư Nhạc Quán")
            val deep = obj.optString("deepLink", "nhacquan://library")
            if (obj.optBoolean("empty", false)) {
                return BridgeOutcome(
                    ok = true,
                    message = "$vaultLabel chưa có bài nào trong bộ nhớ đệm. Chạm thẻ bên dưới để mở và quét kho nhạc ngay.",
                    rawJson = obj,
                    card = AgentActionCard("app", vaultLabel, "Chạm để mở & đồng bộ kho nhạc", actionUrl = deep, actionPackage = NHAC_QUAN_PKG)
                )
            }
            val leadTitle = obj.optString("title")
            val leadArtist = obj.optString("artist")
            val count = obj.optInt("count", 0)
            val total = obj.optInt("totalCached", count)
            val items = obj.optJSONArray("items")
            val sb = StringBuilder()
            if (autoPlay && leadTitle.isNotBlank()) {
                sb.append("Đã mở $vaultLabel (đang có $total bài) và phát \"$leadTitle\"")
                if (leadArtist.isNotBlank()) sb.append(" - ").append(leadArtist)
                sb.append('.')
            } else {
                sb.append("$vaultLabel hiện có $total bài:")
            }
            if (items != null && items.length() > 1) {
                sb.append("\nDanh sách phát:")
                for (i in 0 until minOf(5, items.length())) {
                    val t = items.optJSONObject(i) ?: continue
                    sb.append('\n').append(i + 1).append(". ").append(t.optString("title"))
                    val art = t.optString("artist")
                    if (art.isNotBlank()) sb.append(" - ").append(art)
                }
            }
            return BridgeOutcome(
                ok = true,
                message = sb.toString().trim(),
                rawJson = obj,
                card = AgentActionCard("app", leadTitle.ifBlank { vaultLabel }, "$vaultLabel • $total bài", actionUrl = deep, actionPackage = NHAC_QUAN_PKG)
            )
        }
        val fallbackDeep = when {
            source.contains("telegram", ignoreCase = true) -> "nhacquan://telegram_vault"
            source.contains("local", ignoreCase = true) -> "nhacquan://local_music"
            else -> "nhacquan://google_drive_vault"
        }
        return fallbackOpenNhacQuan(ctx, fallbackDeep, query)
    }

    /** [favorite] null flips the heart; true/false sets it, so "thả tim" never removes one. */
    fun setFavorite(ctx: Context, favorite: Boolean?, song: String = ""): BridgeOutcome {
        val extras = Bundle().apply { putBoolean("favorite", favorite ?: true) }
        val obj = (if (favorite == null) callBridge(ctx, "toggle_favorite", null, null) else callBridge(ctx, "set_favorite", song, extras))
            ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Không thể thả tim bài hát."), obj)
        val title = obj.optString("title", "bài hát hiện tại")
        val isFav = obj.optBoolean("isFavorite", true)
        val deep = obj.optString("deepLink", "nhacquan://favorites")
        val msg = when {
            !obj.optBoolean("changed", true) -> if (isFav) "\"$title\" đã có sẵn trong Yêu thích rồi." else "\"$title\" vốn không nằm trong Yêu thích."
            isFav -> "Đã thêm \"$title\" vào Yêu thích trên Nhạc Quán."
            else -> "Đã bỏ \"$title\" khỏi Yêu thích trên Nhạc Quán."
        }
        return BridgeOutcome(
            ok = true,
            message = msg,
            rawJson = obj,
            card = AgentActionCard("app", title, if (isFav) "Đã thả tim • Yêu thích" else "Đã bỏ thích", actionUrl = deep, actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun seekPlayback(ctx: Context, deltaMs: Long): BridgeOutcome {
        val extras = Bundle().apply { putLong("delta_ms", deltaMs) }
        val obj = callBridge(ctx, "seek_offset", deltaMs.toString(), extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Không tua được bài hát."), obj)
        val sec = obj.optInt("deltaSeconds", (deltaMs / 1000L).toInt())
        val msg = if (sec >= 0) "Đã tua thêm ${sec} giây trong Nhạc Quán." else "Đã lùi lại ${-sec} giây trong Nhạc Quán."
        return BridgeOutcome(
            ok = true,
            message = msg,
            rawJson = obj,
            card = AgentActionCard("app", "Nhạc Quán", msg, actionUrl = "nhacquan://home", actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun setSleepTimer(ctx: Context, minutes: Int, cancel: Boolean = false, endOfTrack: Boolean = false): BridgeOutcome {
        val extras = Bundle().apply {
            putInt("minutes", if (cancel) 0 else minutes)
            putBoolean("end_of_track", endOfTrack && !cancel)
        }
        val arg = if (cancel) "cancel" else minutes.toString()
        val obj = callBridge(ctx, "sleep_timer", arg, extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Không đặt được hẹn giờ tắt nhạc."), obj)
        val isCancelled = obj.optBoolean("cancelled", false)
        val activeMin = obj.optInt("minutes", minutes)
        val msg = when {
            isCancelled -> if (obj.optBoolean("hadTimer", true)) "Đã hủy hẹn giờ tắt nhạc trên Nhạc Quán." else "Nhạc Quán hiện không có hẹn giờ tắt nhạc nào."
            obj.optBoolean("endOfTrack") -> "Nhạc sẽ tắt khi hết bài này."
            else -> "Đã hẹn giờ tắt nhạc êm ái sau $activeMin phút trên Nhạc Quán."
        }
        return BridgeOutcome(
            ok = true,
            message = msg,
            rawJson = obj,
            card = AgentActionCard("timer", if (isCancelled) "Đã hủy hẹn giờ nhạc" else "Tắt nhạc sau $activeMin phút", "Tịch Phong Nhạc Quán", actionUrl = "nhacquan://home", actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun manageQueue(ctx: Context, oneBasedIndex: Int = -1): BridgeOutcome {
        val zeroIdx = if (oneBasedIndex >= 1) oneBasedIndex - 1 else -1
        val extras = Bundle().apply { putInt("index", zeroIdx) }
        val obj = callBridge(ctx, "queue", null, extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Hàng chờ đang trống."), obj)
        val deep = obj.optString("deepLink", "nhacquan://queue")
        if (obj.optBoolean("jumped", false)) {
            val t = obj.optString("title")
            val art = obj.optString("artist")
            return BridgeOutcome(
                ok = true,
                message = "Đã chuyển tới bài số $oneBasedIndex trong hàng chờ: \"$t\" ($art).",
                rawJson = obj,
                card = AgentActionCard("app", t, "Hàng chờ • Nhạc Quán", actionUrl = deep, actionPackage = NHAC_QUAN_PKG)
            )
        }
        val total = obj.optInt("total", 0)
        val cur = obj.optInt("currentIndex", 0) + 1
        val items = obj.optJSONArray("items")
        val sb = StringBuilder("Hàng chờ Nhạc Quán đang có $total bài (đang ở bài $cur):")
        if (items != null) {
            for (i in 0 until items.length()) {
                val it = items.optJSONObject(i) ?: continue
                val mark = if (it.optBoolean("current")) " [Đang chọn]" else ""
                sb.append('\n').append(it.optInt("index")).append(". ").append(it.optString("title")).append(mark)
            }
        }
        return BridgeOutcome(
            ok = true,
            message = sb.toString().trim(),
            rawJson = obj,
            card = AgentActionCard("app", "Hàng chờ ($total bài)", "Mở danh sách phát", actionUrl = deep, actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun openNhacQuanScreen(ctx: Context, destination: String): BridgeOutcome {
        if (!isNhacQuanInstalled(ctx)) return notReadyOutcome(ctx)
        val obj = callBridge(ctx, "navigate", destination, null)
        if (obj != null && !obj.optBoolean("ok")) {
            return BridgeOutcome(false, obj.optString("error", "Không tìm thấy màn hình này trong Nhạc Quán."), obj)
        }
        val deep = obj?.optString("deepLink").takeIf { !it.isNullOrBlank() } ?: "nhacquan://home"
        val title = obj?.optString("title").takeIf { !it.isNullOrBlank() } ?: "Tịch Phong Nhạc Quán"
        return runCatching {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(deep)).apply {
                    setPackage(NHAC_QUAN_PKG)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            BridgeOutcome(
                ok = true,
                message = "Đã mở $title trên Tịch Phong Nhạc Quán.",
                rawJson = obj ?: JSONObject().put("ok", true).put("deepLink", deep),
                card = AgentActionCard("app", title, "Đã chuyển màn hình Nhạc Quán", actionUrl = deep, actionPackage = NHAC_QUAN_PKG)
            )
        }.getOrElse { notReadyOutcome(ctx) }
    }

    /** op: add, play_next, remove, clear, dedupe, move. */
    fun editQueue(
        ctx: Context,
        op: String,
        song: String = "",
        oneBasedIndex: Int = -1,
        oneBasedToIndex: Int = -1
    ): BridgeOutcome {
        val extras = Bundle().apply {
            putString("op", op)
            putString("song", song.trim())
            putInt("index", if (oneBasedIndex >= 1) oneBasedIndex - 1 else -1)
            putInt("to_index", if (oneBasedToIndex >= 1) oneBasedToIndex - 1 else -1)
        }
        return simple(ctx, "queue", null, extras, "Hàng chờ Nhạc Quán")
    }

    /** op: list, show, play, create, add, remove, rename, delete. Deleting always waits for the user's own "yes". */
    fun playlist(ctx: Context, op: String, name: String, song: String = "", newName: String = ""): BridgeOutcome {
        val extras = Bundle().apply {
            putString("name", name.trim())
            putString("song", song.trim())
            putString("new_name", newName.trim())
        }
        val out = simple(ctx, "playlist", op, extras, "Playlist Nhạc Quán")
        if (!out.rawJson.optBoolean("needsConfirm")) return out
        val plName = out.rawJson.optString("playlistName")
        YueMusicRouting.ask(YueMusicRouting.Pending.DeletePlaylist(out.rawJson.optString("playlistId"), plName))
        return BridgeOutcome(
            ok = true,
            message = "Xóa hẳn playlist \"$plName\" (${out.rawJson.optInt("songCount")} bài)? Không khôi phục được. Trả lời \"đồng ý\" để xóa.",
            rawJson = out.rawJson.put("ok", true).put("needs_user_answer", true)
        )
    }

    /** Only reached from the user's own confirmation in [YueLocalActionRouter], never from a model's tool call. */
    fun deletePlaylistConfirmed(ctx: Context, id: String, name: String): BridgeOutcome {
        val extras = Bundle().apply {
            putString("playlist_id", id)
            putString("name", name)
            putBoolean("confirm", true)
        }
        return simple(ctx, "playlist", "delete", extras, "Playlist Nhạc Quán")
    }

    /** option: volume, speed, crossfade, seek_to. */
    fun playerOption(ctx: Context, option: String, value: String): BridgeOutcome =
        simple(ctx, "player_option", option, Bundle().apply { putString("value", value) }, "Nhạc Quán")

    fun lyrics(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "lyrics", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Chưa lấy được lời bài hát."), obj)
        val lines = obj.optJSONArray("lines")
        val sb = StringBuilder("Lời bài \"${obj.optString("title")}\":\n")
        for (i in 0 until (lines?.length() ?: 0)) {
            val l = lines?.optJSONObject(i) ?: continue
            sb.append('\n').append(l.optString("text"))
            l.optString("vi").takeIf { it.isNotBlank() && it != l.optString("text") }?.let { sb.append("\n").append(it) }
        }
        return BridgeOutcome(
            true, sb.toString().trim(), obj,
            AgentActionCard("app", obj.optString("title"), "Lời bài hát • Nhạc Quán", actionUrl = obj.optString("deepLink", "nhacquan://home"), actionPackage = NHAC_QUAN_PKG)
        )
    }

    // --- v3: Personal Radio ---

    fun radio(
        ctx: Context,
        op: String,
        query: String = "",
        scene: String = "",
        stationId: String = "",
        familiarity: String = "",
        tempo: String = "",
        atmosphere: String = "",
        song: String = "",
        artist: String = ""
    ): BridgeOutcome {
        val cleanOp = op.trim().lowercase(Locale.ROOT).ifBlank { "list" }
        val extras = Bundle().apply {
            putString("station_id", stationId.trim())
            putString("query", query.trim())
            putString("scene", scene.trim())
            putString("familiarity", familiarity.trim())
            putString("tempo", tempo.trim())
            putString("atmosphere", atmosphere.trim())
            putString("song", song.trim())
            putString("artist", artist.trim())
        }
        val obj = callBridge(ctx, "radio", cleanOp, extras) ?: return notReadyOutcome(ctx)
        if (obj.optBoolean("needsConfirm")) {
            YueMusicRouting.ask(YueMusicRouting.Pending.ClearRadioBlocked)
            return BridgeOutcome(
                ok = true,
                message = "Bỏ ẩn toàn bộ bài hát và nghệ sĩ trên Đài Nhạc Quán? Trả lời \"đồng ý\" để thực hiện.",
                rawJson = obj.put("ok", true).put("needs_user_answer", true)
            )
        }
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Không điều khiển được đài nhạc."), obj)
        val msg = when (cleanOp) {
            "list", "status" -> {
                val stations = obj.optJSONArray("stations")
                buildString {
                    if (obj.optBoolean("isActive")) {
                        append("Đang phát đài \"${obj.optString("activeStation")}\" (${obj.optString("sceneLabel")}).\n")
                    }
                    append("Các đài Nhạc Quán:")
                    for (i in 0 until (stations?.length() ?: 0)) {
                        val st = stations?.optJSONObject(i) ?: continue
                        append("\n${i + 1}. ${st.optString("title")} — ${st.optString("subtitle")}")
                    }
                }
            }
            else -> obj.optString("message", "Đã cập nhật Đài Nhạc Quán.")
        }
        return BridgeOutcome(
            ok = true,
            message = msg,
            rawJson = obj,
            card = AgentActionCard("app", obj.optString("stationTitle").ifBlank { "Đài Nhạc Quán" }, obj.optString("sceneLabel").ifBlank { "Radio cá nhân" }, actionUrl = obj.optString("deepLink", "nhacquan://explore"), actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun clearRadioBlockedConfirmed(ctx: Context): BridgeOutcome =
        simple(ctx, "radio", "clear_blocked", Bundle().apply { putBoolean("confirm", true) }, "Đài Nhạc Quán")

    // --- v3: SoundCloud Mini App ---

    fun soundcloud(
        ctx: Context,
        op: String,
        query: String = "",
        kind: String = "tracks",
        trackId: Long = 0L,
        userId: Long = 0L,
        playlistId: Long = 0L,
        autoPlay: Boolean = true,
        playIndex: Int = 0,
        value: Boolean? = null
    ): BridgeOutcome {
        val cleanOp = op.trim().lowercase(Locale.ROOT).ifBlank { "search" }
        val extras = Bundle().apply {
            putString("query", query.trim())
            putString("kind", kind.trim())
            if (trackId > 0L) putLong("track_id", trackId)
            if (userId > 0L) putLong("user_id", userId)
            if (playlistId > 0L) putLong("playlist_id", playlistId)
            putBoolean("auto_play", autoPlay)
            putInt("play_index", playIndex)
            if (value != null) putBoolean("value", value)
        }
        val obj = callBridge(ctx, "soundcloud", cleanOp, extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Không thực hiện được lệnh SoundCloud."), obj)
        val msg = obj.optString("message").takeIf { it.isNotBlank() } ?: run {
            val played = obj.optString("autoPlayedTitle").ifBlank { obj.optString("title") }
            val cnt = obj.optInt("count", 0)
            if (autoPlay && played.isNotBlank()) nowPlaying(obj.put("title", played), "SoundCloud")
            else "Tìm thấy $cnt mục trên SoundCloud."
        }
        return BridgeOutcome(
            ok = true,
            message = msg,
            rawJson = obj,
            card = AgentActionCard("app", obj.optString("title").ifBlank { "SoundCloud" }, "Mini App • Nhạc Quán", actionUrl = obj.optString("deepLink", "nhacquan://soundcloud"), actionPackage = NHAC_QUAN_PKG)
        )
    }

    // --- v3: Deep Collection Playback ---

    fun playArtist(ctx: Context, name: String, shuffle: Boolean = false): BridgeOutcome =
        simple(ctx, "play_artist", name.trim(), Bundle().apply { putBoolean("shuffle", shuffle) }, "Nghệ sĩ Nhạc Quán")

    fun playAlbum(ctx: Context, name: String, shuffle: Boolean = false): BridgeOutcome =
        simple(ctx, "play_album", name.trim(), Bundle().apply { putBoolean("shuffle", shuffle) }, "Đĩa nhạc Cổ Phong")

    fun playShow(ctx: Context, name: String, shuffle: Boolean = false): BridgeOutcome =
        simple(ctx, "play_show", name.trim(), Bundle().apply { putBoolean("shuffle", shuffle) }, "Show / OST")

    fun playChannel(ctx: Context, channel: String): BridgeOutcome =
        simple(ctx, "play_channel", channel.trim(), null, "Đài Nhạc Quán")

    // --- v3: Ecosystem, Readout, Download & Settings ---

    fun audioInfo(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "audio_info", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Chưa đọc được thông số âm thanh."), obj)
        val msg = "Đang phát: ${obj.optString("badge")} ${obj.optString("codec")} ${obj.optString("sampleRate")} • ${obj.optString("bitrate")} (${obj.optString("bitDepth")}). Ngõ ra: ${obj.optString("outputRoute")}. EQ: ${obj.optString("eq")}. Cảnh âm: ${obj.optString("soundScene")}, chuẩn hóa ${obj.optDouble("targetLufs").toInt()} LUFS."
        return BridgeOutcome(
            ok = true,
            message = msg,
            rawJson = obj,
            card = AgentActionCard("app", obj.optString("codec").ifBlank { "Chất lượng âm thanh" }, "${obj.optString("sampleRate")} • ${obj.optString("bitrate")}", actionUrl = "nhacquan://sound_effect", actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun downloadTrack(ctx: Context, kind: String = "song", query: String = ""): BridgeOutcome =
        simple(ctx, "download_track", kind.trim(), Bundle().apply { putString("query", query.trim()) }, "Tải ngoại tuyến")

    fun meditation(ctx: Context, op: String, id: String = "", volume: Float = -1f): BridgeOutcome {
        val extras = Bundle().apply {
            putString("id", id.trim())
            if (volume >= 0f) putFloat("volume", volume)
        }
        val obj = callBridge(ctx, "meditation", op.trim().ifBlank { "status" }, extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Không điều khiển được Tọa Thiền."), obj)
        val msg = obj.optString("message").takeIf { it.isNotBlank() } ?: run {
            if (obj.optBoolean("isActive")) "Đang bật âm thanh thiên nhiên tại Linh Đài Tọa Thiền."
            else "Chưa bật âm thanh thiên nhiên nào."
        }
        return BridgeOutcome(
            ok = true,
            message = msg,
            rawJson = obj,
            card = AgentActionCard("app", "Linh Đài Tọa Thiền", msg.take(48), actionUrl = "nhacquan://meditation", actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun iptv(ctx: Context, op: String, query: String = ""): BridgeOutcome {
        val obj = callBridge(ctx, "iptv", op.trim().ifBlank { "list" }, Bundle().apply { putString("query", query.trim()) })
            ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Không mở được kênh IPTV."), obj)
        val msg = obj.optString("message").takeIf { it.isNotBlank() } ?: "Tìm thấy ${obj.optInt("count", 0)} kênh IPTV đã lưu."
        return BridgeOutcome(
            ok = true,
            message = msg,
            rawJson = obj,
            card = AgentActionCard("app", "Truyền Hình & IPTV", msg.take(48), actionUrl = "nhacquan://offline_iptv", actionPackage = NHAC_QUAN_PKG)
        )
    }

    fun connect(ctx: Context, op: String, deviceId: String = ""): BridgeOutcome {
        val obj = callBridge(ctx, "connect", op.trim().ifBlank { "status" }, Bundle().apply { putString("device_id", deviceId.trim()) })
            ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Không kết nối được NQ Connect."), obj)
        val msg = obj.optString("message").takeIf { it.isNotBlank() } ?: run {
            val cnt = obj.optInt("count", 0)
            val active = obj.optString("activeDevice")
            if (cnt == 0) "Hiện chưa có thiết bị NQ Connect nào đang trực tuyến."
            else "Có $cnt thiết bị đang kết nối" + (if (active.isNotBlank()) " (đang phát: $active)." else ".")
        }
        return BridgeOutcome(true, msg, obj, AgentActionCard("app", "NQ Connect", msg.take(48), actionUrl = "nhacquan://home", actionPackage = NHAC_QUAN_PKG))
    }

    fun appSetting(ctx: Context, key: String, value: String): BridgeOutcome =
        simple(ctx, "app_setting", key.trim(), Bundle().apply { putString("value", value.trim()) }, "Cài đặt Nhạc Quán")

    fun companionInfo(ctx: Context, kind: String = "profile"): BridgeOutcome {
        val obj = callBridge(ctx, "companion_info", kind.trim().ifBlank { "profile" }, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Chưa lấy được thông tin."), obj)
        val msg = if (kind.equals("tarot", ignoreCase = true) && obj.optString("title").isNotBlank()) {
            "Quẻ nhạc hôm nay: \"${obj.optString("title")}\" (${obj.optString("artist")}). ${obj.optString("fortune")}"
        } else {
            "Cảnh giới hiện tại: ${obj.optString("realm")} (${obj.optString("world")}) • ${obj.optLong("tuVi")} Tu Vi • ${obj.optInt("currency")} Linh Thạch."
        }
        return BridgeOutcome(true, msg, obj, AgentActionCard("app", "Hồ Sơ Nhạc Quán", msg.take(48), actionUrl = obj.optString("deepLink", "nhacquan://profile"), actionPackage = NHAC_QUAN_PKG))
    }

    /** For bridge methods that already return a sentence for the user. */
    private fun simple(ctx: Context, method: String, arg: String?, extras: Bundle?, label: String): BridgeOutcome {
        val obj = callBridge(ctx, method, arg, extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return BridgeOutcome(false, obj.optString("error", "Nhạc Quán chưa làm được lệnh này."), obj)
        val msg = obj.optString("message", "Đã gửi lệnh tới Nhạc Quán.")
        return BridgeOutcome(
            true, msg, obj,
            AgentActionCard("app", obj.optString("playlistName").ifBlank { obj.optString("title") }.ifBlank { label }, label, actionUrl = obj.optString("deepLink", "nhacquan://home"), actionPackage = NHAC_QUAN_PKG)
        )
    }

    private fun nowPlaying(obj: JSONObject, lead: String): String {
        val song = "\"${obj.optString("title")}\"" + obj.optString("artist").let { if (it.isBlank()) "" else " - $it" }
        return when (obj.optString("playState")) {
            "loading" -> "$lead $song, nhạc đang tải."
            "not_started" -> "Đã chọn $song nhưng Nhạc Quán chưa phát được. Kiểm tra mạng hoặc thử bài khác nhé."
            else -> "$lead: $song."
        }
    }

    private fun clock(sec: Long) = "%d:%02d".format(sec / 60, sec % 60)

    private fun callBridge(ctx: Context, method: String, arg: String?, extras: Bundle?): JSONObject? {
        if (!isNhacQuanBridgeReady(ctx)) return null
        return runCatching {
            val res = ctx.contentResolver.call(BRIDGE_URI, method, arg, extras) ?: return@runCatching null
            val raw = res.getString("json").orEmpty()
            if (raw.isBlank()) return@runCatching null
            JSONObject(raw).also {
                if (it.optString("error").startsWith("Unknown method")) {
                    it.put("error", "Cần cập nhật Nhạc Quán lên bản mới để dùng lệnh này.")
                }
            }
        }.getOrNull()
    }

    private fun fallbackOpenNhacQuan(ctx: Context, deepLink: String, query: String): BridgeOutcome {
        if (!isNhacQuanInstalled(ctx)) return notReadyOutcome(ctx)
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLink)).apply {
                setPackage(NHAC_QUAN_PKG)
                putExtra(SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            BridgeOutcome(
                ok = true,
                message = "Đã mở Tịch Phong Nhạc Quán với yêu cầu \"$query\".",
                card = AgentActionCard("app", "Tịch Phong Nhạc Quán", query, actionUrl = deepLink, actionPackage = NHAC_QUAN_PKG)
            )
        }.getOrElse { notReadyOutcome(ctx) }
    }

    private fun notReadyOutcome(ctx: Context): BridgeOutcome =
        if (!isNhacQuanInstalled(ctx)) {
            BridgeOutcome(false, "Thiết bị chưa cài đặt Tịch Phong Nhạc Quán.")
        } else {
            BridgeOutcome(false, "Cần cập nhật Nhạc Quán lên bản có YueBridge để chạy ngầm trực tiếp.")
        }
}
