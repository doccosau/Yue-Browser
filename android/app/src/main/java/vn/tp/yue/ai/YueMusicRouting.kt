package vn.tp.yue.ai

import java.text.Normalizer
import java.util.Locale

/**
 * Decides where a music request goes. Nhạc Quán's own catalog is always the default; Chiếu Âm
 * (YouTube) is used only when the user names it or asks for a video. The model's choice is
 * checked against the user's words here, because a prompt rule alone was not followed reliably.
 */
object YueMusicRouting {

    private const val LB = "(?<![\\p{L}\\p{N}])"
    private const val RB = "(?![\\p{L}\\p{N}])"
    private val CHIEU_AM = Regex("$LB(?:chieu am|chieu anh|youtube|yt|mv|video|clip)$RB")
    private val VIDEO = Regex("$LB(?:mv|video|clip|xem)$RB")
    private val CATALOG = Regex("$LB(?:kho nhac quan|kho nhac|trong kho|thinh am)$RB")
    /** Matched with accents kept: without them "đừng" (don't) and "dùng" (use) look the same. */
    private val REFUSES_CHIEU_AM = Regex("$LB(?:không|đừng|khong)\\s+(?:phải\\s+|mở\\s+|dùng\\s+|tìm\\s+|qua\\s+|lấy\\s+|ở\\s+|bên\\s+|trên\\s+|bằng\\s+|cần\\s+){0,3}(?:chiếu âm|chiếu ảnh|chieu am|chieu anh|youtube|mv|video)$RB")
    private val FOLLOW_UP = Regex("$LB(?:bai khac|ban khac|bai nua|doi bai|tim lai|ban live|ban cover|bai do|cai khac|bai thu \\d+|bai so \\d+)$RB")

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace('đ', 'd')
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun explicit(text: String): Boolean? {
        val t = normalize(text)
        return when {
            REFUSES_CHIEU_AM.containsMatchIn(text.lowercase(Locale.ROOT)) || CATALOG.containsMatchIn(t) -> false
            CHIEU_AM.containsMatchIn(t) -> true
            else -> null
        }
    }

    /** True when this request should use Chiếu Âm. "Tìm bản khác" keeps the source of the previous request. */
    fun wantsChieuAm(userText: String, previousUser: String = ""): Boolean =
        explicit(userText)
            ?: (userText.length <= 45 && FOLLOW_UP.containsMatchIn(normalize(userText)) && explicit(previousUser) == true)

    fun wantsVideo(userText: String): Boolean = VIDEO.containsMatchIn(normalize(userText))

    // region questions waiting for the user's own yes

    sealed class Pending {
        data class SearchChieuAm(val query: String) : Pending()
        data class DeletePlaylist(val id: String, val name: String) : Pending()
        data object ClearRadioBlocked : Pending()
    }

    private const val PENDING_MS = 3 * 60_000L

    @Volatile
    private var pending: Pair<Pending, Long>? = null

    fun ask(p: Pending, now: Long = System.currentTimeMillis()) {
        pending = p to now
    }

    /** Returns the open question once; any new message closes it, so a later "ừ" cannot trigger it. */
    fun takePending(now: Long = System.currentTimeMillis()): Pending? {
        val p = pending
        pending = null
        return p?.takeIf { now - it.second <= PENDING_MS }?.first
    }

    private val YES = Regex("^(?:da |vang |u |um |uh |oke |ok )?(?:u|um|uh|uhm|co|ok|oke|okay|duoc|dong y|vang|da|dung roi|chac chan|chac|yes|xac nhan|lam di|tim di|tim luon|mo di|mo luon|phat di|xoa di|xoa luon|tim giup|tim ben chieu am|chieu am di)(?: (?:em|di|nha|nhe|luon|roi|a|xoa|xoa di|tim di|do|giup|giup anh|anh))*[.!]*$")
    private val NO = Regex("^(?:khong|thoi|huy|khoi|no|cancel)(?: (?:em|can|nha|nhe|di|xoa|tim|dau|a|khoi|roi))*[.!]*$")

    fun isYes(text: String): Boolean = YES.matches(normalize(text))
    fun isNo(text: String): Boolean = NO.matches(normalize(text)) || text.trim().lowercase(Locale.ROOT).startsWith("đừng")

    // endregion
}
