package vn.tp.yue.media

import android.net.Uri
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.downloads.DownloadCoordinator

/**
 * Direct watermark-free Xiaohongshu (XHS / RedNote) note extractor (0 KB APK bloat).
 * Reads `window.__INITIAL_STATE__.note.noteDetailMap` in the current tab to pull clean
 * `xhscdn.com` video streams and original album images without platform download watermarks.
 * Note: logos baked into video frames by the creator cannot be removed.
 */
object XhsExtractor {

    data class XhsVideo(
        val url: String,
        val badge: String,
        val width: Int,
        val height: Int,
        val durationSec: Double,
        val codec: String,
        val isOriginal: Boolean = false
    )

    data class XhsImage(
        val url: String,
        val index: Int,
        val width: Int,
        val height: Int
    )

    data class XhsNoteResult(
        val noteId: String,
        val title: String,
        val coverUrl: String,
        val videos: List<XhsVideo>,
        val images: List<XhsImage>
    )

    private val NOTE_ID_RX = Regex("^[a-fA-F0-9]{16,32}$")
    private val XHS_VIDEO_MIRRORS = listOf(
        "sns-video-bd.xhscdn.com",
        "sns-video-hw.xhscdn.com",
        "sns-video-al.xhscdn.com",
        "sns-video-qc.xhscdn.com",
        "sns-video-default.rednotecdn.com"
    )
    private val XHS_VIDEO_HOST_RX = Regex("^https://(sns-video-[a-z0-9-]+\\.(?:xhscdn|rednotecdn)\\.com|sns-v\\d+\\.rednotecdn\\.com)(/[^?#]+)$", RegexOption.IGNORE_CASE)

    /**
     * Returns ordered mirror URLs for an unsigned XHS `originVideoKey` link (`sns-video-*.xhscdn.com/...`),
     * starting with [url] itself. Signed URLs (containing query parameters) or non-XHS URLs return just `[url]`.
     */
    fun originMirrorUrls(url: String): List<String> {
        val m = XHS_VIDEO_HOST_RX.matchEntire(url.trim()) ?: return listOf(url)
        val curHost = m.groupValues[1].lowercase()
        val path = m.groupValues[2]
        val out = ArrayList<String>(XHS_VIDEO_MIRRORS.size + 1)
        out += url.trim()
        for (h in XHS_VIDEO_MIRRORS) {
            if (h != curHost) out += "https://$h$path"
        }
        return out
    }

    fun isXhsHost(url: String): Boolean {
        val host = runCatching { Uri.parse(url).host?.lowercase().orEmpty() }.getOrDefault("")
        return host == "xiaohongshu.com" || host.endsWith(".xiaohongshu.com") ||
            host == "xhslink.com" || host.endsWith(".xhslink.com") ||
            host == "rednote.com" || host.endsWith(".rednote.com") ||
            host == "rednote.io" || host.endsWith(".rednote.io")
    }

    fun extractNoteId(pageUrl: String): String? {
        val uri = runCatching { Uri.parse(pageUrl) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        if (!isXhsHost(pageUrl) || host.contains("xhslink.com")) return null
        val segs = uri.pathSegments
        if (segs.size >= 2 && segs[0] == "explore") {
            return segs[1].takeIf { NOTE_ID_RX.matches(it) }
        }
        if (segs.size >= 3 && segs[0] == "discovery" && segs[1] == "item") {
            return segs[2].takeIf { NOTE_ID_RX.matches(it) }
        }
        if (segs.size >= 4 && segs[0] == "user" && segs[1] == "profile") {
            return segs[3].takeIf { NOTE_ID_RX.matches(it) }
        }
        return null
    }

    fun probeWebView(tabId: Int, webView: WebView?, pageUrl: String, registry: MediaSnifferRegistry) {
        if (webView == null || !isXhsHost(pageUrl)) return
        val noteId = extractNoteId(pageUrl).orEmpty()
        // Do NOT wrap in YuePageGuard.wrap(): that helper discards the inner function's return value,
        // causing evaluateJavascript() to always receive "null". Check _cf_chl_opt inline instead.
        val js = """
            (function(){
              try {
                if (window._cf_chl_opt) return "";
                var st = window.__INITIAL_STATE__;
                if (!st) return JSON.stringify({ diag: "no_state" });
                var n = null;
                var src = "none";
                // Desktop web structure: st.note.noteDetailMap[noteId].note
                if (st.note && st.note.noteDetailMap) {
                  var map = st.note.noteDetailMap;
                  var want = "$noteId" || (st.note.firstNoteId && st.note.firstNoteId._value) || st.note.firstNoteId || "";
                  var entry = (want && map[want]) ? map[want] : null;
                  if (!entry) {
                    var keys = Object.keys(map);
                    for (var i = 0; i < keys.length; i++) {
                      if (map[keys[i]] && map[keys[i]].note) { entry = map[keys[i]]; break; }
                    }
                  }
                  if (entry && entry.note) { n = entry.note; src = "desktop"; }
                }
                // Mobile web structure: st.noteData.data.noteData
                if (!n && st.noteData && st.noteData.data && st.noteData.data.noteData) {
                  n = st.noteData.data.noteData;
                  src = "mobile";
                }
                if (!n && st.note && st.note.note) {
                  n = st.note.note;
                  src = "note_direct";
                }
                if (!n) {
                  return JSON.stringify({ diag: "no_note", topKeys: Object.keys(st).slice(0, 12) });
                }
                var out = {
                  src: src,
                  noteId: String(n.noteId || "$noteId" || ""),
                  title: String(n.title || ""),
                  desc: String(n.desc || ""),
                  type: String(n.type || ""),
                  imageList: [],
                  video: null
                };
                if (Array.isArray(n.imageList)) {
                  out.imageList = n.imageList.slice(0, 30).map(function(im){
                    return {
                      urlDefault: String(im.urlDefault || im.url || ""),
                      urlPre: String(im.urlPre || ""),
                      width: Number(im.width || 0),
                      height: Number(im.height || 0),
                      infoList: Array.isArray(im.infoList) ? im.infoList.map(function(x){
                        return { imageScene: String(x.imageScene || ""), url: String(x.url || "") };
                      }) : []
                    };
                  });
                }
                if (n.video) {
                  var origKey = String((n.video.consumer && n.video.consumer.originVideoKey) || n.video.originVideoKey || "");
                  var sm = (n.video.media && n.video.media.stream) ? n.video.media.stream : null;
                  var pick = function(arr){
                    if (!Array.isArray(arr)) return [];
                    return arr.slice(0, 6).map(function(v){
                      return {
                        masterUrl: String(v.masterUrl || ""),
                        backupUrls: Array.isArray(v.backupUrls) ? v.backupUrls.slice(0, 2).map(String) : [],
                        width: Number(v.width || 0),
                        height: Number(v.height || 0),
                        duration: Number(v.duration || 0),
                        videoCodec: String(v.videoCodec || ""),
                        size: Number(v.size || 0)
                      };
                    });
                  };
                  out.video = {
                    originVideoKey: origKey,
                    duration: Number((n.video.capa && n.video.capa.duration) || (n.video.media && n.video.media.video && n.video.media.video.duration) || 0),
                    h264: sm ? pick(sm.h264) : [],
                    h265: sm ? pick(sm.h265) : [],
                    av1: sm ? pick(sm.av1) : []
                  };
                }
                return JSON.stringify(out);
              } catch (e) {
                return JSON.stringify({ diag: "err:" + (e && e.message ? e.message : String(e)) });
              }
            })();
            """.trimIndent()
        webView.evaluateJavascript(js) { raw ->
            val decoded = decodeEvaluateJsString(raw) ?: return@evaluateJavascript
            if (decoded.isBlank()) return@evaluateJavascript
            val obj = runCatching { JSONObject(decoded) }.getOrNull()
            if (obj != null && obj.has("diag")) return@evaluateJavascript
            val parsed = parseExtractedJson(decoded, pageUrl) ?: return@evaluateJavascript
            recordIntoRegistry(tabId, pageUrl, parsed, registry)
        }
    }

    /** Decodes the JSON-quoted string returned by Android WebView.evaluateJavascript. */
    internal fun decodeEvaluateJsString(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching {
            val wrapped = JSONArray("[$raw]")
            wrapped.optString(0, "")
        }.getOrNull()
    }

    internal fun parseExtractedJson(jsonStr: String, pageUrl: String): XhsNoteResult? {
        val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return null
        val note = when {
            obj.has("note") && obj.optJSONObject("note") != null -> obj.optJSONObject("note")!!
            obj.optJSONObject("noteData")?.optJSONObject("data")?.optJSONObject("noteData") != null ->
                obj.optJSONObject("noteData")!!.optJSONObject("data")!!.optJSONObject("noteData")!!
            obj.has("noteDetailMap") -> {
                val map = obj.optJSONObject("noteDetailMap") ?: return null
                val want = extractNoteId(pageUrl)
                val entry = (if (want != null) map.optJSONObject(want) else null)
                    ?: map.keys().asSequence().mapNotNull { map.optJSONObject(it) }.firstOrNull()
                    ?: return null
                entry.optJSONObject("note") ?: entry
            }
            else -> obj
        }
        val noteId = note.optString("noteId", "").ifBlank { extractNoteId(pageUrl).orEmpty() }
        val rawTitle = note.optString("title", "").trim()
        val rawDesc = note.optString("desc", "").trim().lineSequence().firstOrNull().orEmpty().trim()
        val title = rawTitle.ifBlank { rawDesc }.take(90)

        val images = ArrayList<XhsImage>()
        val imgArr = note.optJSONArray("imageList")
        if (imgArr != null) {
            for (i in 0 until imgArr.length()) {
                val im = imgArr.optJSONObject(i) ?: continue
                val cleanUrl = pickBestImageUrl(im)
                if (cleanUrl.isNotEmpty()) {
                    images.add(
                        XhsImage(
                            url = cleanUrl,
                            index = i + 1,
                            width = im.optInt("width", 0),
                            height = im.optInt("height", 0)
                        )
                    )
                }
            }
        }
        val coverUrl = images.firstOrNull()?.url.orEmpty()

        val videos = ArrayList<XhsVideo>()
        val videoObj = note.optJSONObject("video")
        if (videoObj != null) {
            val streamObj = videoObj.optJSONObject("media")?.optJSONObject("stream") ?: videoObj
            val capaDur = videoObj.optDouble("duration", 0.0)
                .takeIf { it > 0.0 }
                ?: videoObj.optJSONObject("capa")?.optDouble("duration", 0.0)
                ?: 0.0

            // Watermark-free original uploaded video key (`consumer.originVideoKey`) on XHS CDN.
            val originKey = videoObj.optString("originVideoKey", "").ifBlank {
                videoObj.optJSONObject("consumer")?.optString("originVideoKey", "").orEmpty()
            }.trim().trimStart('/')
            if (originKey.isNotEmpty() && !originKey.contains("..")) {
                val origUrl = if (originKey.startsWith("http://") || originKey.startsWith("https://")) {
                    normalizeHttps(originKey)
                } else {
                    val isRedNote = pageUrl.contains("rednote.", ignoreCase = true)
                    val host = if (isRedNote) "sns-video-default.rednotecdn.com" else "sns-video-bd.xhscdn.com"
                    "https://$host/$originKey"
                }
                if (origUrl.isNotEmpty()) {
                    videos.add(
                        XhsVideo(
                            url = origUrl,
                            badge = "ORIG",
                            width = 0,
                            height = 0,
                            durationSec = capaDur,
                            codec = "orig",
                            isOriginal = true
                        )
                    )
                }
            }

            val codecBuckets = listOf(
                Triple("h264", "MP4", 96),
                Triple("h265", "HEVC", 94),
                Triple("av1", "AV1", 92)
            )
            for ((key, badge, _) in codecBuckets) {
                val arr = streamObj.optJSONArray(key) ?: continue
                val best = pickBestVideoStream(arr, badge, key, capaDur)
                if (best != null) videos.add(best)
            }
        }

        if (videos.isEmpty() && images.isEmpty()) return null
        return XhsNoteResult(
            noteId = noteId,
            title = title,
            coverUrl = coverUrl,
            videos = videos,
            images = images
        )
    }

    private fun normalizeHttps(raw: String): String {
        val s = raw.trim()
        return when {
            s.startsWith("https://") -> s
            s.startsWith("http://") -> "https://" + s.removePrefix("http://")
            s.startsWith("//") -> "https:$s"
            else -> ""
        }
    }

    private fun pickBestImageUrl(im: JSONObject): String {
        val infoList = im.optJSONArray("infoList")
        if (infoList != null) {
            var fallback = ""
            for (i in 0 until infoList.length()) {
                val entry = infoList.optJSONObject(i) ?: continue
                val scene = entry.optString("imageScene", "").uppercase()
                val url = normalizeHttps(entry.optString("url", ""))
                if (url.isEmpty()) continue
                if (scene == "WB_DFT" || scene == "CRD_PRV_WEBP") {
                    if (scene == "WB_DFT") return url
                }
                if (fallback.isEmpty() && !scene.contains("WM")) fallback = url
            }
            if (fallback.isNotEmpty()) return fallback
        }
        val def = normalizeHttps(im.optString("urlDefault", ""))
        if (def.isNotEmpty()) return def
        return normalizeHttps(im.optString("urlPre", ""))
    }

    private fun pickBestVideoStream(arr: JSONArray, badge: String, codec: String, fallbackDurSec: Double): XhsVideo? {
        var best: XhsVideo? = null
        var bestScore = -1L
        for (i in 0 until arr.length()) {
            val v = arr.optJSONObject(i) ?: continue
            var url = normalizeHttps(v.optString("masterUrl", ""))
            if (url.isEmpty()) {
                val backups = v.optJSONArray("backupUrls")
                if (backups != null) {
                    for (j in 0 until backups.length()) {
                        val b = normalizeHttps(backups.optString(j, ""))
                        if (b.isNotEmpty()) { url = b; break }
                    }
                }
            }
            if (url.isEmpty()) continue
            val w = v.optInt("width", 0)
            val h = v.optInt("height", 0)
            val size = v.optLong("size", 0L)
            val rawDur = v.optDouble("duration", 0.0)
            val durSec = when {
                fallbackDurSec > 0.0 -> fallbackDurSec
                rawDur > 1000.0 -> rawDur / 1000.0
                rawDur > 0.0 -> rawDur
                else -> 0.0
            }
            val score = (minOf(w, h).toLong().coerceAtLeast(0L) * 1_000_000_000L) + size
            if (score > bestScore) {
                bestScore = score
                best = XhsVideo(url = url, badge = badge, width = w, height = h, durationSec = durSec, codec = codec)
            }
        }
        return best
    }

    private fun recordIntoRegistry(
        tabId: Int,
        pageUrl: String,
        note: XhsNoteResult,
        registry: MediaSnifferRegistry
    ) {
        if (note.coverUrl.isNotEmpty() || note.title.isNotEmpty()) {
            registry.setPageMeta(tabId, note.coverUrl, note.title)
        }
        val baseTitle = DownloadCoordinator.sanitizeFileName(
            note.title.ifBlank { "xhs_${note.noteId.ifBlank { "note" }}" }.take(80)
        )
        // Prefer watermark-free original (`originVideoKey`), then H.264 MP4, then HEVC/AV1.
        for ((idx, v) in note.videos.withIndex()) {
            val priority = if (v.isOriginal) 100 else (96 - idx * 2).coerceAtLeast(90)
            val suffix = if (v.isOriginal) "" else if (idx == 0) "" else "_${v.codec}"
            registry.recordExtracted(
                tabId = tabId,
                item = MediaSnifferRegistry.MediaItem(
                    url = v.url,
                    category = 1,
                    badge = if (v.isOriginal) "NO WM" else if (v.height >= 720 && v.badge == "MP4") "HD" else v.badge,
                    priority = priority,
                    filename = "$baseTitle$suffix.mp4",
                    pageUrl = pageUrl,
                    isHls = false,
                    thumbUrl = note.coverUrl,
                    title = note.title,
                    width = v.width,
                    height = v.height,
                    durationSec = v.durationSec,
                    contentType = "video/mp4"
                )
            )
        }
        // Only expose album images as gallery downloads when there is more than a video cover,
        // or when the note is an image note.
        if (note.videos.isEmpty() || note.images.size > 1) {
            for (img in note.images) {
                val num = img.index.toString().padStart(2, '0')
                val (imgExt, imgMime) = when {
                    img.url.endsWith(".webp", true) ||
                        (img.url.contains("webp", true) && (img.url.contains("!nd_") || img.url.contains("format/webp", true))) -> ".webp" to "image/webp"
                    img.url.endsWith(".avif", true) ||
                        (img.url.contains("avif", true) && (img.url.contains("!nd_") || img.url.contains("format/avif", true))) -> ".avif" to "image/avif"
                    img.url.endsWith(".png", true) || img.url.contains("format/png", true) -> ".png" to "image/png"
                    else -> ".jpg" to "image/jpeg"
                }
                registry.recordExtracted(
                    tabId = tabId,
                    item = MediaSnifferRegistry.MediaItem(
                        url = img.url,
                        category = 3,
                        badge = "IMG",
                        priority = 80,
                        filename = "${baseTitle}_$num$imgExt",
                        pageUrl = pageUrl,
                        isHls = false,
                        thumbUrl = img.url,
                        title = "${note.title.ifBlank { baseTitle }} ($num)",
                        width = img.width,
                        height = img.height,
                        contentType = imgMime
                    )
                )
            }
        }
    }
}
