package vn.tp.yue.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/**
 * Lightweight, bank-safe 0-token macro store backed by SharedPreferences JSON
 * (no DB migration, no Accessibility or extra permissions).
 */
object YueAgentMacros {
    private const val PREFS_NAME = "yue_ai_macros"
    private const val KEY_CUSTOM_MACROS = "custom_macros_json"
    private const val MAX_CUSTOM_MACROS = 24
    private const val MAX_STEPS_PER_MACRO = 6

    data class Macro(
        val id: String,
        val name: String,
        val steps: List<String>,
        val builtin: Boolean = false
    )

    val BUILTIN_MACROS: List<Macro> = listOf(
        Macro(
            id = "builtin_sleep",
            name = "đi ngủ",
            steps = listOf("tắt đèn pin", "tắt tiếng chuông", "đặt âm lượng nhạc 20%"),
            builtin = true
        ),
        Macro(
            id = "builtin_work",
            name = "làm việc",
            steps = listOf("tắt đèn pin", "đặt âm lượng chuông 50%", "tắt tiếng nhạc"),
            builtin = true
        ),
        Macro(
            id = "builtin_saver",
            name = "tiết kiệm pin",
            steps = listOf("tắt đèn pin", "đặt âm lượng nhạc 30%", "mở cài đặt pin"),
            builtin = true
        )
    )

    private val CREATE_RE = Regex("(?i)^(?:tạo|tao|lưu|luu|thêm|them|create|save)\\s+macro\\s+([^:]{1,40})\\s*:\\s*(.+)$")
    private val DELETE_RE = Regex("(?i)^(?:xóa|xoa|bỏ|bo|delete|remove)\\s+macro\\s+(.{1,40})$")
    private val LIST_RE = Regex("(?i)^(?:xem|hiện|hien|danh sách|danh sach|list|show)\\s+(?:các\\s+|cac\\s+)?macro\\s*$")
    private val RUN_RE = Regex("(?i)^(?:(?:chạy|chay|bật|bat|kích hoạt|kich hoat|run)\\s+)?macro\\s+(.{1,40})$")

    sealed class MacroCommand {
        data class Create(val name: String, val steps: List<String>) : MacroCommand()
        data class Delete(val name: String) : MacroCommand()
        data object ListAll : MacroCommand()
        data class Run(val name: String) : MacroCommand()
    }

    internal fun parseCommand(raw: String): MacroCommand? {
        val text = raw.trim()
        CREATE_RE.matchEntire(text)?.let { m ->
            val name = m.groupValues[1].trim()
            val steps = parseSteps(m.groupValues[2])
            if (name.isNotEmpty() && steps.isNotEmpty()) {
                return MacroCommand.Create(name, steps)
            }
        }
        DELETE_RE.matchEntire(text)?.let { m ->
            val name = m.groupValues[1].trim()
            if (name.isNotEmpty()) return MacroCommand.Delete(name)
        }
        if (LIST_RE.matches(text)) return MacroCommand.ListAll
        RUN_RE.matchEntire(text)?.let { m ->
            val name = m.groupValues[1].trim()
            if (name.isNotEmpty()) return MacroCommand.Run(name)
        }
        return null
    }

    internal fun parseSteps(rawSteps: String): List<String> =
        rawSteps.split(Regex("\\s*(?:,|;|\\brồi\\b|\\broi\\b|\\bsau đó\\b|\\bsau do\\b)\\s*"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_STEPS_PER_MACRO)

    internal fun normalizeKey(s: String): String {
        val decomposed = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace('đ', 'd')
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun listCustom(ctx: Context): List<Macro> {
        val raw = prefs(ctx).getString(KEY_CUSTOM_MACROS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    val stepsArr = o.optJSONArray("steps") ?: continue
                    val steps = buildList {
                        for (j in 0 until stepsArr.length()) {
                            val s = stepsArr.optString(j).trim()
                            if (s.isNotEmpty()) add(s)
                        }
                    }
                    if (name.isNotEmpty() && steps.isNotEmpty()) {
                        add(Macro(id = o.optString("id", normalizeKey(name)), name = name, steps = steps, builtin = false))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun listAll(ctx: Context): List<Macro> = listCustom(ctx) + BUILTIN_MACROS

    fun find(ctx: Context, rawName: String): Macro? {
        val key = normalizeKey(rawName)
        if (key.isEmpty()) return null
        return listAll(ctx).firstOrNull { normalizeKey(it.name) == key }
    }

    fun saveCustom(ctx: Context, name: String, steps: List<String>): Macro {
        val cleanName = name.trim().take(40)
        val cleanSteps = steps.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_STEPS_PER_MACRO)
        val key = normalizeKey(cleanName)
        val existing = listCustom(ctx).filterNot { normalizeKey(it.name) == key }
        val created = Macro(id = "custom_$key", name = cleanName, steps = cleanSteps, builtin = false)
        val updated = (listOf(created) + existing).take(MAX_CUSTOM_MACROS)
        writeCustom(ctx, updated)
        return created
    }

    fun deleteCustom(ctx: Context, rawName: String): Boolean {
        val key = normalizeKey(rawName)
        val cur = listCustom(ctx)
        val next = cur.filterNot { normalizeKey(it.name) == key }
        if (next.size == cur.size) return false
        writeCustom(ctx, next)
        return true
    }

    private fun writeCustom(ctx: Context, list: List<Macro>) {
        val arr = JSONArray()
        for (m in list) {
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("name", m.name)
                    .put("steps", JSONArray(m.steps))
            )
        }
        prefs(ctx).edit().putString(KEY_CUSTOM_MACROS, arr.toString()).apply()
    }
}
