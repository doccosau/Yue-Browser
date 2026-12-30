package vn.tp.yue.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * Structured assistant skills inspired by Google Circle to Search / Gemini Overlay,
 * Samsung Galaxy AI (Writing Assist, Smart Select), and OPPO ColorOS AI (Summary, OCR, Actions).
 * Pure Kotlin so prompt templates and Smart Action parsers are 100% JVM unit-testable.
 */
object YueAiQuickSkills {

    enum class ActionKind { CALENDAR, DIAL, SMS, EMAIL, MAP, COPY, REMINDER }

    data class SmartAction(
        val kind: ActionKind,
        val label: String,
        val value: String,
        val extra: String = ""
    )

    fun ocrPrompt(vi: Boolean, asCsv: Boolean = false): String = when {
        asCsv && vi ->
            "Trích xuất toàn bộ bảng biểu hoặc dữ liệu dạng cột trong ảnh sang định dạng CSV sạch (chỉ trả về nội dung CSV, không giải thích dài)."
        asCsv ->
            "Extract all tables or columnar data in this image into clean CSV format (return CSV only, no extra commentary)."
        vi ->
            "Trích xuất nguyên văn toàn bộ chữ xuất hiện trong ảnh (giữ đúng dòng, xuống đoạn và thứ tự đọc). Không giải thích thêm."
        else ->
            "Transcribe all visible text in this image verbatim, preserving line breaks and reading order. Do not add commentary."
    }

    fun solvePrompt(vi: Boolean): String = if (vi) {
        "Đọc kỹ đề bài / công thức trong ảnh và giải từng bước rõ ràng, dễ hiểu, chốt đáp án cuối cùng ngắn gọn."
    } else {
        "Read the problem or equation in the image carefully, solve it step by step clearly, and state the final answer concisely."
    }

    fun findAndComparePrompt(vi: Boolean): String = if (vi) {
        "Nhận diện chính xác sản phẩm, vật thể, địa danh hoặc nội dung trong vùng ảnh này. Sau đó dùng công cụ web_search để tìm thông tin chính, giá tham khảo tại Việt Nam (nếu là sản phẩm) và tóm tắt ngắn gọn."
    } else {
        "Identify the exact product, object, landmark, or subject in this image. Then use web_search to look up key details and typical prices if it is a product, and summarize concisely."
    }

    fun safetyCheckPrompt(vi: Boolean): String = if (vi) {
        "Phân tích ảnh chụp này (tin nhắn, hóa đơn, email hoặc ảnh nghi chỉnh sửa) để chỉ ra các dấu hiệu lừa đảo, giả mạo hoặc bất thường (nếu có). Nêu rõ kết luận chỉ mang tính tham khảo."
    } else {
        "Analyze this screenshot (message, receipt, email, or photo) for potential scam, spoofing, or manipulation signs if any. Clearly state that this assessment is for reference only."
    }

    fun rewritePrompt(tone: String, text: String, vi: Boolean): String {
        val cleanTone = tone.trim().lowercase()
        val instr = when (cleanTone) {
            "polite" -> if (vi) "Viết lại đoạn văn sau theo giọng lịch sự, nhã nhặn (chỉ trả về bản viết lại):"
                else "Rewrite the following text in a polite, courteous tone (return the rewritten text only):"
            "professional" -> if (vi) "Viết lại đoạn văn sau theo văn phong chuyên nghiệp, trang trọng (chỉ trả về bản viết lại):"
                else "Rewrite the following text in a professional, formal tone (return the rewritten text only):"
            "friendly" -> if (vi) "Viết lại đoạn văn sau theo giọng thân thiện, tự nhiên (chỉ trả về bản viết lại):"
                else "Rewrite the following text in a friendly, natural tone (return the rewritten text only):"
            "concise" -> if (vi) "Rút gọn đoạn văn sau thật súc tích nhưng giữ đủ ý chính:"
                else "Make the following text concise while preserving all key points:"
            "grammar" -> if (vi) "Sửa lỗi chính tả, ngữ pháp và dấu câu cho đoạn văn sau (chỉ trả về bản đã sửa):"
                else "Fix spelling, grammar, and punctuation in the following text (return the corrected text only):"
            "reply" -> if (vi) "Gợi ý 3 câu trả lời ngắn gọn, tự nhiên cho tin nhắn / email sau:"
                else "Suggest 3 short, natural replies to the following message or email:"
            "explain" -> if (vi) "Giải thích rõ ràng, dễ hiểu đoạn nội dung sau:"
                else "Explain the following text clearly and simply:"
            "summary" -> if (vi) "Tóm tắt đoạn nội dung sau thành 3-5 gạch đầu dòng ngắn gọn và nêu việc cần làm (nếu có):"
                else "Summarize the following text into 3-5 concise bullets and list any action items:"
            "flashcard" -> if (vi) "Tạo 5 cặp Hỏi - Đáp (flashcard) ôn tập ngắn gọn từ nội dung sau:"
                else "Create 5 concise Q&A study flashcards from the following content:"
            "translate_vi" -> "Dịch đoạn nội dung sau sang tiếng Việt tự nhiên (chỉ trả về bản dịch):"
            "translate_en" -> "Translate the following text into natural English (return the translation only):"
            else -> if (vi) "Hỗ trợ xử lý đoạn nội dung sau:" else "Help with the following text:"
        }
        return "$instr\n\n$text"
    }

    fun smartActionsPrompt(vi: Boolean): String = if (vi) {
        "Đọc nội dung/ảnh và trích xuất các thông tin hành động hữu ích (lịch hẹn, SĐT, email, địa chỉ, mã vận đơn/STK, nhắc việc) thành JSON thuần:\n" +
            "{\"actions\":[{\"kind\":\"calendar|dial|sms|email|map|copy|reminder\",\"label\":\"Nhãn ngắn\",\"value\":\"dữ liệu chính\",\"extra\":\"chi tiết phụ hoặc thời gian ISO\"}]}\n" +
            "Nếu không có gì phù hợp, trả về {\"actions\":[]}. Không thêm giải thích ngoài JSON."
    } else {
        "Extract actionable items (events, phone numbers, emails, addresses, tracking/account codes, reminders) from the image/text as raw JSON:\n" +
            "{\"actions\":[{\"kind\":\"calendar|dial|sms|email|map|copy|reminder\",\"label\":\"Short label\",\"value\":\"primary value\",\"extra\":\"optional detail or ISO time\"}]}\n" +
            "Return {\"actions\":[]} if none apply. Output raw JSON only."
    }

    /** Parses Smart Actions JSON (tolerates markdown code fences and ignores unknown/empty entries). */
    fun parseSmartActions(raw: String): List<SmartAction> {
        var cleaned = raw.trim()
        if (cleaned.startsWith("```")) {
            val nl = cleaned.indexOf('\n')
            cleaned = if (nl > 0) cleaned.substring(nl + 1) else cleaned.removePrefix("```")
        }
        if (cleaned.endsWith("```")) cleaned = cleaned.substring(0, cleaned.length - 3)
        cleaned = cleaned.trim()
        val arr: JSONArray = runCatching {
            val oStart = cleaned.indexOf('{')
            val aStart = cleaned.indexOf('[')
            when {
                oStart >= 0 && (aStart < 0 || oStart < aStart) -> {
                    val oEnd = cleaned.lastIndexOf('}')
                    if (oEnd > oStart) JSONObject(cleaned.substring(oStart, oEnd + 1)).optJSONArray("actions") else null
                }
                aStart >= 0 -> {
                    val aEnd = cleaned.lastIndexOf(']')
                    if (aEnd > aStart) JSONArray(cleaned.substring(aStart, aEnd + 1)) else null
                }
                else -> null
            }
        }.getOrNull() ?: return emptyList()

        val out = ArrayList<SmartAction>(arr.length().coerceAtMost(12))
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val kind = when (o.optString("kind").trim().lowercase()) {
                "calendar", "event" -> ActionKind.CALENDAR
                "dial", "call", "phone", "tel" -> ActionKind.DIAL
                "sms", "message" -> ActionKind.SMS
                "email", "mail" -> ActionKind.EMAIL
                "map", "location", "address" -> ActionKind.MAP
                "reminder", "remind" -> ActionKind.REMINDER
                "copy", "code", "text" -> ActionKind.COPY
                else -> continue
            }
            val value = o.optString("value").trim()
            if (value.isEmpty()) continue
            val label = o.optString("label").trim().ifBlank { value.take(28) }
            val extra = o.optString("extra").trim()
            out.add(SmartAction(kind, label.take(40), value.take(300), extra.take(200)))
            if (out.size >= 12) break
        }
        return out
    }
}
