package vn.tp.yue.core

import android.content.Context
import org.json.JSONArray
import vn.tp.yue.data.YuePrefsClient
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Lightweight Chrome-style in-place WebView DOM translator backed by Google Translate GTX endpoint.
 * Zero Play Services / MLKit bloat; strips cookies and falls back cleanly on network errors.
 */
object YueTranslator {
    data class LangOption(val code: String, val label: String)

    val LANGUAGES = listOf(
        LangOption("vi", "Tiếng Việt"),
        LangOption("en", "English"),
        LangOption("zh-CN", "Chinese (zh-CN)"),
        LangOption("ja", "Japanese (ja)"),
        LangOption("ko", "Korean (ko)"),
        LangOption("fr", "Français"),
        LangOption("de", "Deutsch"),
        LangOption("es", "Español"),
        LangOption("ru", "Русский"),
        LangOption("th", "Thai (th)")
    )

    private val MARKER_RE = Regex("""^\[(\d+)]\s*(.*)$""")

    fun defaultTargetLang(ctx: Context): String {
        val saved = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_TRANSLATE_LANG, "")
        if (saved.isNotEmpty() && LANGUAGES.any { it.code == saved }) return saved
        val appLang = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_LANGUAGE, "system")
        return when {
            appLang == "vi" -> "vi"
            appLang == "en" -> "en"
            ctx.resources.configuration.locales[0]?.language == "vi" -> "vi"
            else -> "en"
        }
    }

    fun labelFor(code: String): String =
        LANGUAGES.firstOrNull { it.code == code }?.label ?: code.uppercase()

    /**
     * Translates a list of `(nodeIndex, rawText)` pairs into `targetLang` on a worker thread.
     * Preserves leading/trailing whitespace of each DOM text node so layout typography stays intact.
     */
    fun translateBatch(items: List<Pair<Int, String>>, targetLang: String): List<Pair<Int, String>> {
        if (items.isEmpty()) return emptyList()
        val payload = buildString(items.size * 48) {
            for (pos in items.indices) {
                if (pos > 0) append('\n')
                val sanitized = items[pos].second.replace('\n', ' ').replace('\r', ' ').trim()
                append('[').append(pos).append("] ").append(sanitized)
            }
        }
        val query = URLEncoder.encode(payload, "UTF-8")
        val endpoint = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=${URLEncoder.encode(targetLang, "UTF-8")}&dt=t&q=$query"

        var conn: HttpURLConnection? = null
        val respText = try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7_000
                readTimeout = 10_000
                requestMethod = "GET"
                useCaches = false
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            if (conn.responseCode != 200) return emptyList()
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            return emptyList()
        } finally {
            conn?.disconnect()
        }

        val combined = try {
            val root = JSONArray(respText)
            val segs = root.optJSONArray(0) ?: return emptyList()
            buildString {
                for (i in 0 until segs.length()) {
                    val seg = segs.optJSONArray(i) ?: continue
                    val part = seg.optString(0)
                    if (part.isNotEmpty()) append(part)
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }

        val parsedByPos = HashMap<Int, String>(items.size)
        var curPos = -1
        val curBuf = StringBuilder()
        for (line in combined.lines()) {
            val m = MARKER_RE.matchEntire(line.trim())
            if (m != null) {
                if (curPos >= 0 && curBuf.isNotEmpty()) {
                    parsedByPos[curPos] = curBuf.toString().trim()
                }
                curPos = m.groupValues[1].toIntOrNull() ?: -1
                curBuf.setLength(0)
                curBuf.append(m.groupValues[2])
            } else if (curPos >= 0) {
                if (curBuf.isNotEmpty()) curBuf.append(' ')
                curBuf.append(line.trim())
            }
        }
        if (curPos >= 0 && curBuf.isNotEmpty()) {
            parsedByPos[curPos] = curBuf.toString().trim()
        }

        val out = ArrayList<Pair<Int, String>>(items.size)
        for (pos in items.indices) {
            val (nodeIdx, orig) = items[pos]
            val tr = parsedByPos[pos] ?: continue
            val lead = orig.takeWhile { it.isWhitespace() }
            val trail = orig.takeLastWhile { it.isWhitespace() }
            out.add(nodeIdx to "$lead$tr$trail")
        }
        return out
    }
}
