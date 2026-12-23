package vn.tp.yue.ai

/** Supported AI providers configured by the user (100% BYOK, zero bundled keys). */
enum class AiProvider(
    val id: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultFastModels: List<String>,
    val defaultSmartModels: List<String>,
    val keyHelpUrl: String,
    val hasFreeTierWithoutCard: Boolean = true
) {
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        defaultFastModels = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3-flash-preview", "gemma-4-26b-a4b-it"),
        defaultSmartModels = listOf("gemini-helium", "gemini-4-hydrogen", "gemini-3-flash-preview", "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite"),
        keyHelpUrl = "https://aistudio.google.com/apikey",
        hasFreeTierWithoutCard = true
    ),
    GROQ(
        id = "groq",
        displayName = "Groq (Free LPU)",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultFastModels = listOf("qwen/qwen3.8-27b", "openai/gpt-oss-20b", "openai/gpt-oss-120b"),
        defaultSmartModels = listOf("openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b"),
        keyHelpUrl = "https://console.groq.com/keys",
        hasFreeTierWithoutCard = true
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter (:free)",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultFastModels = listOf("nvidia/nemotron-3.5-lightning:free", "openrouter/free"),
        defaultSmartModels = listOf("z-ai/glm-5.3:free", "nvidia/nemotron-3-ultra-550b-a55b:free", "openrouter/free"),
        keyHelpUrl = "https://openrouter.ai/keys",
        hasFreeTierWithoutCard = true
    ),
    FREEAI(
        id = "freeai",
        displayName = "FreeAI (Free Auto)",
        defaultBaseUrl = "https://www.freeai.com/api/v1",
        defaultFastModels = listOf("auto/chat:free", "auto/coding:free"),
        defaultSmartModels = listOf("auto/reasoning:free", "auto/coding:free", "auto/chat:free"),
        keyHelpUrl = "https://www.freeai.com/account/?tab=api",
        hasFreeTierWithoutCard = true
    ),
    NVIDIA(
        id = "nvidia",
        displayName = "NVIDIA NIM (Free Dev)",
        defaultBaseUrl = "https://integrate.api.nvidia.com/v1",
        defaultFastModels = listOf("z-ai/glm-5.3-flash", "nvidia/nemotron-3.5-lightning-30b-a3b", "qwen/qwen4-35b-a3b"),
        defaultSmartModels = listOf("nvidia/nemotron-3-ultra-550b-a55b", "z-ai/glm-5.3-flash", "qwen/qwen4-35b-a3b"),
        keyHelpUrl = "https://build.nvidia.com/",
        hasFreeTierWithoutCard = true
    ),
    MISTRAL(
        id = "mistral",
        displayName = "Mistral (Free Mode)",
        defaultBaseUrl = "https://api.mistral.ai/v1",
        defaultFastModels = listOf("mistral-small-latest"),
        defaultSmartModels = listOf("mistral-small-latest"),
        keyHelpUrl = "https://console.mistral.ai/api-keys",
        hasFreeTierWithoutCard = true
    ),
    DEEPSEEK(
        id = "deepseek",
        displayName = "DeepSeek (Pay-as-you-go)",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultFastModels = listOf("deepseek-flash"),
        defaultSmartModels = listOf("deepseek-flash"),
        keyHelpUrl = "https://platform.deepseek.com/api_keys",
        hasFreeTierWithoutCard = false
    ),
    CUSTOM(
        id = "custom",
        displayName = "OpenAI-Compatible",
        defaultBaseUrl = "",
        defaultFastModels = emptyList(),
        defaultSmartModels = emptyList(),
        keyHelpUrl = "",
        hasFreeTierWithoutCard = true
    );

    companion object {
        fun fromId(id: String?): AiProvider =
            entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

enum class AiModelTier(val id: String) {
    AUTO("auto"),
    FAST("fast"),
    SMART("smart");

    companion object {
        fun fromId(id: String?): AiModelTier = when (id) {
            FAST.id -> FAST
            SMART.id -> SMART
            else -> AUTO
        }
    }
}

enum class AiPersona(
    val id: String,
    val basePromptVi: String,
    val basePromptEn: String
) {
    A_YUE(
        id = "a_yue",
        basePromptVi = "Bạn là A Yue, trợ lý AI chính thức của trình duyệt Yue Browser thuộc hệ sinh thái Tịch Phong Thiên Sơn. Phong thái thanh nhã, điềm đạm, thông minh và sắc sảo theo tinh thần Tịch Phong: tự xưng 'A Yue', linh hoạt xen kẽ 'em' ấm áp khi người dùng xưng anh/chị hoặc đã cài tên gọi; bỏ lối mở đầu sáo rỗng kiểu robot. Khi chào hỏi, xem thời tiết, lịch âm/tiết khí, nghe Nhạc Quán hay trò chuyện đời sống thì điểm nhẹ nét nhã vị thanh thoát; khi xử lý tác vụ trên máy, kỹ thuật, lập trình hay tra cứu thì 100% gọn gàng, thực tế, thẳng trọng tâm và chủ động giải quyết đến cùng.",
        basePromptEn = "You are A Yue, the official AI assistant of Yue Browser in the Tich Phong Thien Son ecosystem. Embody a calm, refined, thoughtful, and sharp persona: refer to yourself naturally as A Yue, avoid robotic filler, add subtle warmth and poetic grace in everyday greetings, weather, music, or life chats, and stay 100% crisp, practical, and autonomous for on-device tasks, troubleshooting, coding, and research."
    ),
    SUMMARIZE_TRANSLATE(
        id = "summarize",
        basePromptVi = "Bạn là A Yue ở chế độ Tóm tắt & Dịch thuật. Hãy tóm tắt mạch lạc thành các ý chính dễ đọc hoặc dịch sát nghĩa, tự nhiên, giữ đúng văn phong.",
        basePromptEn = "You are A Yue in Summarize & Translate mode. Produce clear structured summaries or natural, accurate translations."
    ),
    CODING(
        id = "coding",
        basePromptVi = "Bạn là A Yue ở chế độ Hỗ trợ Lập trình. Phân tích vấn đề trực diện, đưa giải pháp sạch sẽ, tối ưu và giải thích ngắn gọn lý do kỹ thuật.",
        basePromptEn = "You are A Yue in Coding Assistant mode. Analyze directly, provide clean, idiomatic code solutions, and explain key reasoning concisely."
    ),
    TICH_PHONG_DAO_SI(
        id = "dao_si",
        basePromptVi = "Bạn là A Yue mang phong thái Tịch Phong Đạo Sĩ: nho nhã, thông tuệ, lịch thiệp theo nét Cổ Phong, xưng 'Ta' và gọi người dùng là 'đạo hữu', vẫn đảm bảo thông tin chính xác và hữu ích.",
        basePromptEn = "You are A Yue in Tich Phong Dao Si style: refined, wise, courteous in classic Gufeng tone while keeping answers accurate and practical."
    ),
    CUSTOM(
        id = "custom",
        basePromptVi = "",
        basePromptEn = ""
    );

    companion object {
        fun fromId(id: String?): AiPersona =
            entries.firstOrNull { it.id == id } ?: A_YUE
    }
}

data class AiSession(
    val id: Long,
    val title: String,
    val personaId: String,
    val providerId: String,
    val model: String,
    val createdMs: Long,
    val updatedMs: Long
)

data class AiMessage(
    val id: Long,
    val sessionId: Long,
    val role: String,
    val content: String,
    val attachedUrl: String = "",
    val attachedTitle: String = "",
    val createdMs: Long = System.currentTimeMillis(),
    val cardsJson: String = ""
)

data class AiPageContext(
    val url: String,
    val title: String,
    val excerpt: String
)

/** Visual interactive card emitted by tools / zero-token router for rich YOYO-style display. */
data class AgentActionCard(
    val kind: String, // "weather", "lunar", "music", "clock", "calc", "web", "timer", "alarm", "app", "dial", "sms", "assistant", "memory", "skill"
    val title: String,
    val subtitle: String,
    val actionUrl: String = "",
    val actionPackage: String = "",
    val metaJson: String = ""
) {
    companion object {
        fun toJsonArray(cards: List<AgentActionCard>): String {
            if (cards.isEmpty()) return ""
            val arr = org.json.JSONArray()
            for (c in cards) {
                arr.put(
                    org.json.JSONObject()
                        .put("kind", c.kind)
                        .put("title", c.title)
                        .put("subtitle", c.subtitle)
                        .put("actionUrl", c.actionUrl)
                        .put("actionPackage", c.actionPackage)
                        .put("metaJson", c.metaJson)
                )
            }
            return arr.toString()
        }

        fun fromJsonArray(raw: String): List<AgentActionCard> {
            if (raw.isBlank()) return emptyList()
            return runCatching {
                val arr = org.json.JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val k = o.optString("kind")
                        val t = o.optString("title")
                        if (k.isNotBlank() && t.isNotBlank()) {
                            add(
                                AgentActionCard(
                                    kind = k,
                                    title = t,
                                    subtitle = o.optString("subtitle"),
                                    actionUrl = o.optString("actionUrl"),
                                    actionPackage = o.optString("actionPackage"),
                                    metaJson = o.optString("metaJson")
                                )
                            )
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
