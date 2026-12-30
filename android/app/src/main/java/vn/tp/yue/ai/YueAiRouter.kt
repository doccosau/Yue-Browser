package vn.tp.yue.ai

/** How much reasoning a turn deserves. AUTO picks it per question; FAST/SMART settings pin it. */
enum class AiEffort { QUICK, BALANCED, DEEP }

data class AiRoute(val provider: AiProvider, val key: String, val model: String)

/**
 * Pure routing policy (no Android, no network): question -> effort -> ordered routes,
 * plus the per-model request knobs that keep replies fast.
 */
object YueAiRouter {
    private val DEEP_RE = Regex(
        "(?i)(?<![\\p{L}])(code|lập trình|lap trinh|kotlin|python|rust|java|javascript|typescript|sql|regex|debug|stack ?trace|exception|thuật toán|thuat toan|kiến trúc|kien truc|architecture|so sánh|so sanh|compare|phân tích|phan tich|analy[sz]e|chiến lược|chien luoc|kế hoạch|ke hoach|lộ trình|lo trinh|viết bài|viet bai|viết luận|essay|chứng minh|chung minh|giải bài|giai bai|giải phương trình|suy luận|tối ưu|toi uu|giải thích sâu|giai thich sau|chi tiết|chi tiet|nghiên cứu|nghien cuu)(?![\\p{L}])"
    )
    private val BALANCED_RE = Regex(
        "(?i)(?<![\\p{L}])(dịch|dich|translate|tóm tắt|tom tat|summari[sz]e|ý chính|y chinh|viết lại|viet lai|soạn|soan|viết mail|viết email|giải thích|giai thich|explain|tại sao|tai sao|vì sao|vi sao|why|lỗi|error|crash|changelog|đánh giá|danh gia|tư vấn|tu van|nên mua|nen mua|gợi ý|goi y)(?![\\p{L}])"
    )
    private val HAN_KANA_HANGUL = Regex("[\\u4E00-\\u9FFF\\u3040-\\u30FF\\uAC00-\\uD7AF]")

    fun effortFor(tier: AiModelTier, prompt: String, previousUserPrompt: String, hasImage: Boolean, hasPage: Boolean): AiEffort {
        if (tier == AiModelTier.SMART) return AiEffort.DEEP
        val p = prompt.trim()
        val auto = when {
            DEEP_RE.containsMatchIn(p) || p.length >= 420 -> AiEffort.DEEP
            hasImage || hasPage || p.length >= 100 || BALANCED_RE.containsMatchIn(p) ||
                HAN_KANA_HANGUL.containsMatchIn(p) || p.count { it == '?' || it == '\n' } >= 2 -> AiEffort.BALANCED
            // "Viết tiếp đi", "sửa đoạn trên" inherit the effort of the question they follow.
            p.length < 45 && previousUserPrompt.isNotBlank() && DEEP_RE.containsMatchIn(previousUserPrompt) &&
                FOLLOW_UP_RE.containsMatchIn(p) -> AiEffort.DEEP
            else -> AiEffort.QUICK
        }
        // The Fast setting still answers long inputs properly, but never spends the scarce strong models.
        return if (tier == AiModelTier.FAST && auto == AiEffort.DEEP) AiEffort.BALANCED else auto
    }

    private val FOLLOW_UP_RE = Regex("(?i)(tiếp|tiep|đoạn trên|doan tren|ở trên|o tren|sửa|sua|thêm|them|continue|bản đó|cái đó|cai do|rút gọn|rut gon)")

    /** Services the pool may use on its own. Paid services only run when the user picks them as primary. */
    private val FREE_ORDER = listOf(
        AiProvider.GEMINI, AiProvider.GROQ, AiProvider.FREEAI, AiProvider.MISTRAL, AiProvider.OPENROUTER, AiProvider.NVIDIA
    )

    fun poolOrder(primary: AiProvider, failover: Boolean, hasKey: (AiProvider) -> Boolean): List<AiProvider> {
        val out = ArrayList<AiProvider>()
        if (hasKey(primary)) out.add(primary)
        if (failover) for (p in FREE_ORDER) if (p != primary && hasKey(p)) out.add(p)
        return out
    }

    fun isFreeModel(provider: AiProvider, model: String): Boolean = when (provider) {
        AiProvider.OPENROUTER -> model == "openrouter/free" || model.endsWith(":free")
        AiProvider.FREEAI -> model.endsWith(":free") || model.startsWith("auto/")
        else -> true
    }

    fun isLite(model: String): Boolean =
        model.contains("lite") || model.contains("-20b") || model.contains("lightning")

    fun supportsVision(provider: AiProvider, model: String): Boolean = when (provider) {
        AiProvider.GEMINI, AiProvider.CUSTOM -> true
        AiProvider.DEEPSEEK -> false
        AiProvider.GROQ -> model.contains("qwen3.8")
        AiProvider.MISTRAL -> model.contains("small") || model.contains("medium")
        AiProvider.OPENROUTER -> model == "openrouter/free" || model.contains("gemma-4") || model.contains("-vl") || model.contains("omni")
        AiProvider.FREEAI -> model == "auto/chat:free" || model == "auto"
        AiProvider.NVIDIA -> model.contains("-vl") || model.contains("omni")
    }

    /** Total prompt size the service accepts on its free tier. Groq allows only 8K tokens per minute. */
    fun promptCharBudget(provider: AiProvider): Int = if (provider == AiProvider.GROQ) 14_000 else 90_000

    fun historyCharBudget(provider: AiProvider, effort: AiEffort, conserve: Boolean): Int {
        val base = when (effort) {
            AiEffort.QUICK -> 8_000
            AiEffort.BALANCED -> 14_000
            AiEffort.DEEP -> 30_000
        }
        val capped = if (provider == AiProvider.GROQ) minOf(base, 5_000) else base
        return if (conserve) capped / 2 else capped
    }

    /** Includes thinking tokens, so deeper effort needs a larger cap to avoid cut-off answers. */
    fun maxOutputTokens(provider: AiProvider, effort: AiEffort): Int = when {
        provider == AiProvider.GROQ -> if (effort == AiEffort.QUICK) 1_200 else 2_400
        effort == AiEffort.QUICK -> 2_048
        effort == AiEffort.BALANCED -> 4_096
        else -> 8_192
    }

    fun geminiThinkingLevel(model: String, effort: AiEffort, pinnedSmart: Boolean): String? = when {
        model.startsWith("gemma") -> null
        model.contains("flash-lite") -> when (effort) {
            AiEffort.QUICK -> "minimal"
            AiEffort.BALANCED -> "low"
            AiEffort.DEEP -> "medium"
        }
        model.startsWith("gemini-3") || model.startsWith("gemini-4") || model.startsWith("gemini-helium") ->
            if (effort == AiEffort.DEEP && pinnedSmart) "medium" else "low"
        else -> null
    }

    fun groqReasoningEffort(model: String, effort: AiEffort): String? = when {
        model.contains("gpt-oss") -> if (effort == AiEffort.DEEP) "medium" else "low"
        model.contains("qwen3.8") -> if (effort == AiEffort.DEEP) "low" else "none"
        else -> null
    }

    /** FreeAI supports `reasoning_effort` (`low`/`medium`/`high`) on `auto/reasoning:free`. */
    fun freeAiReasoningEffort(model: String, effort: AiEffort): String? {
        if (!model.contains("reasoning", ignoreCase = true)) return null
        return when (effort) {
            AiEffort.QUICK -> "low"
            AiEffort.BALANCED -> "medium"
            AiEffort.DEEP -> "high"
        }
    }

    fun readTimeoutMs(effort: AiEffort): Int = when (effort) {
        AiEffort.QUICK -> 18_000
        AiEffort.BALANCED -> 28_000
        AiEffort.DEEP -> 55_000
    }

    /**
     * How long to wait for the first streamed event before trying another model. Free strong models
     * answer in about 2s when healthy but can queue for a minute under load.
     */
    fun firstEventTimeoutMs(route: AiRoute, effort: AiEffort, pinnedSmart: Boolean, promptChars: Int): Long {
        val base = when {
            route.provider == AiProvider.OPENROUTER || route.provider == AiProvider.NVIDIA || route.provider == AiProvider.FREEAI -> 14_000L
            effort == AiEffort.DEEP && pinnedSmart -> 18_000L
            effort == AiEffort.DEEP && isLite(route.model) -> 12_000L
            else -> 7_000L
        }
        return base + promptChars / 10_000 * 500L
    }

    /**
     * Newest messages first until the budget is used. The latest exchange keeps far more text than
     * older ones so "sửa đoạn trên" sees the whole passage.
     */
    fun selectHistory(history: List<AiMessage>, charBudget: Int): Pair<List<AiMessage>, List<AiMessage>> {
        val usable = history.filter { (it.role == "user" || it.role == "assistant") && it.content.isNotBlank() }
        val kept = ArrayList<AiMessage>()
        var left = charBudget
        for ((age, m) in usable.asReversed().withIndex()) {
            val cap = minOf(if (age < 2) charBudget * 3 / 4 else 1_500, left)
            if (left < 200 || age >= 24) break
            val text = if (m.content.length > cap) m.content.take(cap) + "..." else m.content
            kept.add(m.copy(content = text))
            left -= text.length
        }
        kept.reverse()
        // Every API expects the first turn to come from the user.
        while (kept.isNotEmpty() && kept.first().role != "user") kept.removeAt(0)
        return kept to usable.dropLast(kept.size)
    }
}

/**
 * Walks the ordered routes for one request while enforcing the retry budget:
 * at most [PRIMARY_ATTEMPTS] calls on the first service, one on each other service, [TOTAL_ATTEMPTS] overall.
 */
class AiRouteCursor(
    private val routes: List<AiRoute>,
    private val blockedUntil: (AiRoute) -> Long
) {
    private val tried = LinkedHashSet<AiRoute>()
    private val primary = routes.firstOrNull { blockedUntil(it) == 0L }?.provider

    val attempts: Int get() = tried.size

    fun hasNext(): Boolean = pick() != null

    fun next(): AiRoute? = pick()?.also { tried.add(it) }

    private fun pick(): AiRoute? {
        if (tried.size >= TOTAL_ATTEMPTS) return null
        val open = routes.filter { it !in tried && blockedUntil(it) == 0L }
        val pick = open.firstOrNull { r ->
            val used = tried.count { it.provider == r.provider }
            used < if (r.provider == primary) PRIMARY_ATTEMPTS else 1
        } ?: return null
        // Last try on the main service: jump to its high-quota lite model instead of another scarce one.
        val usedHere = tried.count { it.provider == pick.provider }
        return if (pick.provider == primary && usedHere == PRIMARY_ATTEMPTS - 1 &&
            tried.none { it.provider == primary && YueAiRouter.isLite(it.model) }
        ) {
            open.firstOrNull { it.provider == primary && YueAiRouter.isLite(it.model) } ?: pick
        } else pick
    }

    /** Earliest time any route frees up; 0 when nothing is waiting on a limit. */
    fun earliestResumeMs(): Long = routes.map(blockedUntil).filter { it > 0L }.minOrNull() ?: 0L

    companion object {
        const val PRIMARY_ATTEMPTS = 3
        const val TOTAL_ATTEMPTS = 5
    }
}

/**
 * Splits streamed text into what the user may see and hidden markup (`<think>` reasoning and
 * `<tool_call>` blocks), even when a tag arrives split across chunks.
 */
class AiDeltaGate {
    private val pending = StringBuilder()
    private var inThink = false
    val visible = StringBuilder()
    val toolMarkup = StringBuilder()

    fun feed(chunk: String): String {
        if (toolMarkup.isNotEmpty()) {
            toolMarkup.append(chunk)
            return ""
        }
        pending.append(chunk)
        return drain(final = false)
    }

    fun finish(): String = if (toolMarkup.isNotEmpty()) "" else drain(final = true)

    private fun drain(final: Boolean): String {
        val out = StringBuilder()
        while (pending.isNotEmpty()) {
            if (inThink) {
                val end = pending.indexOf(THINK_END)
                if (end < 0) {
                    if (final) pending.setLength(0) else if (pending.length > THINK_END.length) pending.delete(0, pending.length - THINK_END.length)
                    break
                }
                pending.delete(0, end + THINK_END.length)
                inThink = false
                continue
            }
            val lt = pending.indexOf("<")
            if (lt < 0) {
                out.append(pending)
                pending.setLength(0)
                break
            }
            out.append(pending, 0, lt)
            pending.delete(0, lt)
            if (pending.startsWith(THINK)) {
                pending.delete(0, THINK.length)
                inThink = true
            } else if (pending.startsWith(TOOL)) {
                toolMarkup.append(pending)
                pending.setLength(0)
            } else if (!final && (THINK.startsWith(pending) || TOOL.startsWith(pending))) {
                break
            } else {
                out.append('<')
                pending.delete(0, 1)
            }
        }
        visible.append(out)
        return out.toString()
    }

    private companion object {
        const val THINK = "<think>"
        const val THINK_END = "</think>"
        const val TOOL = "<tool_call>"
    }
}
