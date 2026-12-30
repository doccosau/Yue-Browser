package vn.tp.yue.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class TranslatedBlock(
    val ymin: Int,
    val xmin: Int,
    val ymax: Int,
    val xmax: Int,
    val src: String,
    val text: String
)

data class ScreenTranslateResult(
    val blocks: List<TranslatedBlock>,
    val summary: String = ""
)

/**
 * Vision AI visual screen translator: extracts bounding boxes (0..1000 normalized)
 * paired with concise, idiomatic target-language translations so the UI can paint
 * translated text directly over the original screen regions like Google Lens / YOYO.
 */
object YueScreenTranslator {

    private const val MAX_BLOCKS = 60

    val TARGET_LANGUAGES: List<Pair<String, String>> = listOf(
        "vi" to "Vietnamese",
        "en" to "English",
        "zh-CN" to "Simplified Chinese",
        "zh-TW" to "Traditional Chinese",
        "ja" to "Japanese",
        "ko" to "Korean",
        "fr" to "French",
        "de" to "German",
        "es" to "Spanish",
        "ru" to "Russian",
        "th" to "Thai",
        "id" to "Indonesian"
    )

    fun targetLanguageName(code: String): String =
        TARGET_LANGUAGES.firstOrNull { it.first.equals(code, ignoreCase = true) }?.second
            ?: if (code.equals("vi", ignoreCase = true)) "Vietnamese" else "English"

    suspend fun translateScreenshot(
        ctx: Context,
        imageBase64: String,
        targetLangCode: String
    ): ScreenTranslateResult {
        val targetLang = targetLanguageName(targetLangCode)
        val systemPrompt = buildString {
            append("You are an ultra-accurate visual mobile screen translator engine. ")
            append("Inspect the attached phone screenshot and localize every visible foreign/non-")
            append(targetLang)
            append(" UI label, heading, button, tab, menu item, toast, badge, and text paragraph into natural, concise ")
            append(targetLang)
            append(".\n")
            append("Output ONLY raw valid JSON (no markdown fences, no prose, no explanations) using this exact schema:\n")
            append("{\"blocks\":[{\"box\":[ymin,xmin,ymax,xmax],\"src\":\"original text\",\"t\":\"concise ")
            append(targetLang)
            append(" translation\"}]}\n")
            append("Rules:\n")
            append("1. Coordinates in box are integer percentages scaled 0 to 1000 relative to image height/width: [ymin, xmin, ymax, xmax] with 0 <= ymin < ymax <= 1000 and 0 <= xmin < xmax <= 1000.\n")
            append("2. Fit the bounding box tightly around the visible text block.\n")
            append("3. Group multi-line sentences belonging to the same paragraph, chat bubble, card, or menu description into ONE bounding box.\n")
            append("4. Keep button, tab, and badge translations short and idiomatic so they fit inside the original button width.\n")
            append("5. Skip pure numbers, clock/battery status bar icons at the very top edge, and text already in ")
            append(targetLang)
            append(".\n")
            append("6. Order blocks top-to-bottom, left-to-right. Maximum $MAX_BLOCKS blocks.")
        }
        val userPrompt = "Locate and translate all foreign text blocks on this screenshot into $targetLang as raw JSON."
        val raw = YueAiClient.streamAgentChat(
            ctx = ctx,
            prompt = userPrompt,
            history = emptyList(),
            systemPrompt = systemPrompt,
            imageBase64 = imageBase64,
            enableTools = false,
            forcedEffort = AiEffort.DEEP,
            callbacks = YueAiClient.StreamCallbacks(onDelta = {})
        )
        return parseBlocks(raw)
    }

    internal fun parseBlocks(raw: String): ScreenTranslateResult {
        val cleaned = stripCodeFences(raw.trim())
        if (cleaned.isEmpty()) return ScreenTranslateResult(emptyList(), "")

        val parsed = ArrayList<TranslatedBlock>(MAX_BLOCKS)
        val array = extractBlocksArray(cleaned)
        if (array != null) {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                addDedupBlock(parsed, parseOneBlock(obj) ?: continue)
                if (parsed.size >= MAX_BLOCKS) break
            }
            if (parsed.isNotEmpty()) {
                parsed.sortWith(compareBy<TranslatedBlock> { it.ymin }.thenBy { it.xmin })
                return ScreenTranslateResult(parsed)
            }
            // JSON parsed cleanly as an empty blocks list (e.g. {"blocks":[]}): treat as no foreign text.
            return ScreenTranslateResult(emptyList(), "")
        }

        // Salvage complete {"box":...,"t":...} objects from truncated JSON instead of showing broken JSON text.
        val salvaged = salvageTruncatedObjects(cleaned)
        if (salvaged.isNotEmpty()) {
            salvaged.sortWith(compareBy<TranslatedBlock> { it.ymin }.thenBy { it.xmin })
            return ScreenTranslateResult(salvaged)
        }

        // Never dump raw malformed JSON into the user-facing summary card.
        if (looksLikeRawJson(cleaned)) {
            return ScreenTranslateResult(emptyList(), summary = "")
        }
        return ScreenTranslateResult(emptyList(), summary = raw.trim())
    }

    private fun addDedupBlock(parsed: MutableList<TranslatedBlock>, block: TranslatedBlock) {
        if (parsed.none { iou(it, block) > 0.45f || containment(it, block) > 0.80f }) {
            parsed.add(block)
        }
    }

    private fun salvageTruncatedObjects(cleaned: String): MutableList<TranslatedBlock> {
        val out = ArrayList<TranslatedBlock>(MAX_BLOCKS)
        var i = 0
        while (i < cleaned.length && out.size < MAX_BLOCKS) {
            val start = cleaned.indexOf('{', i)
            if (start < 0) break
            var depth = 0
            var inStr = false
            var esc = false
            var end = -1
            for (j in start until cleaned.length) {
                val c = cleaned[j]
                if (esc) { esc = false; continue }
                if (inStr) {
                    if (c == '\\') esc = true
                    else if (c == '"') inStr = false
                    continue
                }
                when (c) {
                    '"' -> inStr = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) { end = j; break }
                    }
                }
            }
            if (end < 0) {
                // Outer wrapper object (e.g. `{"blocks":[...`) may be unclosed; step inside to salvage complete child blocks.
                i = start + 1
                continue
            }
            val slice = cleaned.substring(start, end + 1)
            if (slice.contains("\"box\"") || slice.contains("\"box_2d\"")) {
                runCatching { JSONObject(slice) }.getOrNull()?.let { obj ->
                    parseOneBlock(obj)?.let { addDedupBlock(out, it) }
                }
            }
            i = if (slice.contains("\"blocks\"") || slice.contains("\"items\"") || slice.contains("\"regions\"")) start + 1 else end + 1
        }
        return out
    }

    private fun looksLikeRawJson(s: String): Boolean {
        val t = s.trim()
        return (t.startsWith("{") && (t.contains("\"blocks\"") || t.contains("\"box\""))) ||
            (t.startsWith("[") && t.contains("\"box\""))
    }

    private fun containment(a: TranslatedBlock, b: TranslatedBlock): Float {
        val interY = (minOf(a.ymax, b.ymax) - maxOf(a.ymin, b.ymin)).coerceAtLeast(0)
        val interX = (minOf(a.xmax, b.xmax) - maxOf(a.xmin, b.xmin)).coerceAtLeast(0)
        val interArea = interX.toFloat() * interY.toFloat()
        if (interArea <= 0f) return 0f
        val areaA = (a.xmax - a.xmin).toFloat() * (a.ymax - a.ymin).toFloat()
        val areaB = (b.xmax - b.xmin).toFloat() * (b.ymax - b.ymin).toFloat()
        val smaller = minOf(areaA, areaB).coerceAtLeast(1f)
        return interArea / smaller
    }

    private fun stripCodeFences(s: String): String {
        var cur = s
        if (cur.startsWith("```")) {
            val nl = cur.indexOf('\n')
            cur = if (nl > 0) cur.substring(nl + 1) else cur.removePrefix("```")
        }
        if (cur.endsWith("```")) {
            cur = cur.substring(0, cur.length - 3)
        }
        return cur.trim()
    }

    private fun extractBlocksArray(cleaned: String): JSONArray? {
        runCatching {
            val objStart = cleaned.indexOf('{')
            val arrStart = cleaned.indexOf('[')
            if (objStart >= 0 && (arrStart < 0 || objStart < arrStart)) {
                val objEnd = cleaned.lastIndexOf('}')
                if (objEnd > objStart) {
                    val obj = JSONObject(cleaned.substring(objStart, objEnd + 1))
                    obj.optJSONArray("blocks")?.let { return it }
                    obj.optJSONArray("items")?.let { return it }
                    obj.optJSONArray("regions")?.let { return it }
                }
            }
            if (arrStart >= 0) {
                val arrEnd = cleaned.lastIndexOf(']')
                if (arrEnd > arrStart) {
                    return JSONArray(cleaned.substring(arrStart, arrEnd + 1))
                }
            }
        }
        return null
    }

    private fun parseOneBlock(obj: JSONObject): TranslatedBlock? {
        val arr = obj.optJSONArray("box") ?: obj.optJSONArray("box_2d") ?: return null
        if (arr.length() < 4) return null
        val ymin = arr.optDouble(0, -1.0).toInt().coerceIn(0, 1000)
        val xmin = arr.optDouble(1, -1.0).toInt().coerceIn(0, 1000)
        val ymax = arr.optDouble(2, -1.0).toInt().coerceIn(0, 1000)
        val xmax = arr.optDouble(3, -1.0).toInt().coerceIn(0, 1000)
        if (ymax <= ymin || xmax <= xmin) return null

        val translated = (
            obj.optString("t").ifBlank { null }
                ?: obj.optString("text").ifBlank { null }
                ?: obj.optString("vi").ifBlank { null }
                ?: obj.optString("translation").ifBlank { null }
            )?.trim().orEmpty()
        if (translated.isEmpty()) return null

        val src = (
            obj.optString("src").ifBlank { null }
                ?: obj.optString("original").ifBlank { null }
            )?.trim().orEmpty()

        return TranslatedBlock(ymin, xmin, ymax, xmax, src, translated)
    }

    private fun iou(a: TranslatedBlock, b: TranslatedBlock): Float {
        val interY = (minOf(a.ymax, b.ymax) - maxOf(a.ymin, b.ymin)).coerceAtLeast(0)
        val interX = (minOf(a.xmax, b.xmax) - maxOf(a.xmin, b.xmin)).coerceAtLeast(0)
        val interArea = interX.toFloat() * interY.toFloat()
        if (interArea <= 0f) return 0f
        val areaA = (a.xmax - a.xmin).toFloat() * (a.ymax - a.ymin).toFloat()
        val areaB = (b.xmax - b.xmin).toFloat() * (b.ymax - b.ymin).toFloat()
        val union = areaA + areaB - interArea
        return if (union <= 0f) 0f else interArea / union
    }
}
