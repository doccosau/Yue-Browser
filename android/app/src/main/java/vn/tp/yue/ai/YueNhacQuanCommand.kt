package vn.tp.yue.ai

import java.text.Normalizer

/**
 * Nhạc Quán commands understood without any model request (no quota, instant). Pure parsing; the
 * action names are the ones `nhacquan_bridge` accepts, so both paths share one dispatcher.
 */
data class YueNhacQuanCommand(
    val action: String,
    val query: String = "",
    val playlist: String = "",
    val newName: String = "",
    val endOfTrack: Boolean = false,
    val videoMode: Boolean = false
) {
    companion object {
        private const val PL = "(?:playlist|danh sách phát|danh sach phat)"
        private const val QUEUE = "(?:hàng chờ|hang cho|hàng đợi|hang doi|queue|danh sách chờ)"
        private const val SONG = "(?:bài hát\\s+|bài\\s+|bai hat\\s+|bai\\s+|ca khúc\\s+|ca khuc\\s+)"
        private const val PLAY = "(?:mở|mo|phát|phat|nghe|bật|bat|chơi|play)"

        /**
         * Accents removed one character for one character, so a match on the folded text can be cut
         * out of the original. Patterns are folded too: "tắt nhạc" and "tat nhac" are the same.
         */
        internal fun fold(s: String): String = buildString(s.length) {
            for (c in s) append(
                when {
                    c == 'đ' || c == 'Đ' -> 'd'
                    c.code < 128 -> c
                    else -> Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0]
                }
            )
        }

        private fun foldedRegex(s: String) = Regex(fold(s))
        private fun String.cut(r: Regex): String = r.find(fold(this))?.let { removeRange(it.range) } ?: this
        private fun re(s: String) = Regex("(?i)^${fold(s)}$")

        private val APP_SUFFIX = foldedRegex("(?i)\\s+(?:trên|bên|trong|ở|của|tren|ben|o)\\s+(?:app\\s+)?(?:tịch phong\\s+)?(?:nhạc quán|nhac quan)$")
        private val POLITE_PREFIX = foldedRegex("(?i)^(?:em\\s+(?:ơi\\s*,?\\s*)?|a yue\\s*,?\\s*|yue\\s+ơi\\s*,?\\s*)?(?:(?:hãy|giúp|giùm|hộ)\\s+(?:anh\\s+|chị\\s+|mình\\s+|tôi\\s+)?)?")
        private val POLITE_SUFFIX = foldedRegex("(?i)(?:\\s+(?:giúp|giùm|hộ|cho)\\s+(?:anh|chị|mình|tôi|em))?(?:\\s+(?:đi|nha|nhé|nào|với|em|luôn|ạ))*\\s*[.!?]*$")

        private val CHIEU_AM_SUFFIX = re("(?:$PLAY|xem|tìm|tim|search)\\s+(?:mv\\s+|video\\s+|clip\\s+|nhạc\\s+|$SONG)?(.+?)\\s+(?:trên|bên|ở|qua|từ|trong|bằng|tren|ben|qua|tu)\\s+(?:chiếu âm|chieu am|chiếu ảnh|chieu anh)")
        private val RADIO_FROM_THIS = re("(?:mở|mo|bật|bat|phát|phat)\\s+(?:đài|dai|radio)\\s+(?:từ|tu|theo)\\s+$SONG?(?:này|nay|đang phát|dang phat|đang nghe|dang nghe)")
        private val RADIO_DISLIKE = re("(?:không thích|khong thich|dislike|ẩn|an)\\s+$SONG?(?:này|nay|đang phát|dang phat)(?:\\s+(?:khỏi|khoi)\\s+(?:đài|dai|radio))?")
        private val RADIO_UNDO = re("(?:hoàn tác|hoan tac|khôi phục|khoi phuc)\\s+(?:lần\\s+)?(?:không thích|khong thich|bài vừa ẩn|bai vua an)")
        private val RADIO_START = re("(?:mở|mo|bật|bat|phát|phat)\\s+(?:đài|dai|radio)\\s+(.{2,50})")
        private val QUEUE_SHUFFLE = re("(?:xáo trộn|xao tron|trộn lại|tron lai)\\s+$QUEUE(?:\\s+hiện tại)?")
        private val QUEUE_DEDUPE = re("(?:lọc|loc|xóa|xoá|xoa|bỏ|bo)\\s+(?:bài\\s+|bai\\s+)?trùng(?:\\s+lặp)?\\s+(?:trong\\s+)?$QUEUE")
        private val RESTART = re("(?:phát lại|phat lai|nghe lại|nghe lai|replay|restart)(?:\\s+$SONG?(?:này|nay|từ đầu|tu dau))?")
        private val AUDIO_INFO = re("(?:xem\\s+)?(?:chất lượng|chat luong|thông số|thong so)\\s+(?:âm thanh|am thanh|nhạc|nhac)(?:\\s+(?:đang phát|dang phat|hiện tại))?")
        private val DOWNLOAD_CURRENT = re("(?:tải|tai|lưu offline|luu offline)\\s+$SONG?(?:này|nay|đang phát|dang phat)")
        private val MEDITATION_STOP = re("(?:tắt|tat|dừng|dung)\\s+(?:toàn bộ\\s+)?(?:âm thanh\\s+)?(?:thiên nhiên|thiền|toa thien|tọa thiền)")
        private val OPEN_SC = re("(?:mở|mo|vào|vao)\\s+(?:mini app\\s+)?(?:soundcloud|sound cloud|sc)")
        private val QUEUE_ADD = re("(?:thêm|them|cho)\\s+$SONG?(.+?)\\s+(?:vào|vao)\\s+(?:cuối\\s+)?$QUEUE")
        private val QUEUE_NEXT = re("(?:$PLAY|cho|thêm|them)\\s+$SONG?(.+?)\\s+(?:tiếp theo|tiep theo|kế tiếp|ke tiep|ngay sau bài này|sau bài này|sau bai nay)")
        private val QUEUE_REMOVE = re("(?:xóa|xoá|xoa|bỏ|bo|gỡ)\\s+$SONG?(.+?)\\s+(?:khỏi|khoi|ra khỏi|trong)\\s+$QUEUE")
        private val QUEUE_CLEAR = re("(?:xóa|xoá|xoa|dọn|don)\\s+(?:hết\\s+|sạch\\s+|toàn bộ\\s+)?$QUEUE")
        private val QUEUE_VIEW = re("(?:(?:xem|mở|mo|hiện|hien|liệt kê)\\s+)?(?:danh sách\\s+)?$QUEUE(?:\\s+(?:có gì|có bài gì|còn bài gì))?")
        private val PL_RENAME = re("(?:đổi tên|doi ten)\\s+$PL\\s+(.+?)\\s+(?:thành|thanh|sang)\\s+(.+)")
        private val PL_ADD = re("(?:thêm|them|lưu|luu|cho)\\s+$SONG?(.+?)\\s+(?:vào|vao)\\s+$PL\\s+(.+)")
        private val PL_REMOVE = re("(?:xóa|xoá|xoa|bỏ|bo|gỡ)\\s+$SONG?(.+?)\\s+(?:khỏi|khoi|ra khỏi)\\s+$PL\\s+(.+)")
        private val PL_DELETE = re("(?:xóa|xoá|xoa)\\s+$PL\\s+(.+)")
        private val PL_CREATE = re("(?:tạo|tao|lập|lap)\\s+(?:1\\s+|một\\s+)?$PL\\s+(?:mới\\s+|trống\\s+|rỗng\\s+)?(?:tên là|tên|ten la|ten|có tên)\\s+(.+)")
        private val PL_LIST = re("(?:xem|mở|mo|liệt kê|có)\\s+(?:các\\s+|những\\s+|danh sách\\s+)?playlist(?:\\s+(?:của\\s+)?(?:anh|chị|em|tôi|mình|toi|minh))?(?:\\s+nào)?")
        private val PL_PLAY = re("$PLAY\\s+$PL\\s+(.+)")
        private val VOLUME = re("(?:(tăng|tang|giảm|giam|chỉnh|chinh|đặt|dat|để|de|cho)\\s+)?(?:âm lượng|am luong|tiếng|volume)\\s+(?:nhạc|nhac)(?:\\s+(?:lên|len|xuống|xuong|còn|con|đến|den|tới|toi|ở mức|mức|thêm))*(?:\\s*(\\d{1,3})\\s*(?:%|phần trăm)?)?")
        private val SPEED = re("(?:(?:chỉnh|đặt|phát|để|tăng|giảm|chinh|dat|phat)\\s+)?(?:với\\s+)?(?:tốc độ|toc do)(?:\\s+(?:phát|nhạc|phát nhạc|phat|nhac))?(?:\\s+(?:lên|xuống|còn|là|thành))?\\s+(\\d(?:[.,]\\d{1,2})?)\\s*(?:x|lần)?")
        private val SPEED_NORMAL = re("(?:(?:chỉnh|đặt|phát|để|về)\\s+)*(?:tốc độ|toc do)(?:\\s+(?:phát|nhạc))?\\s+(?:bình thường|binh thuong|mặc định|thường)")
        private val CROSSFADE = re("(?:(bật|bat|tắt|tat)\\s+)(?:crossfade|chuyển bài mượt|chuyen bai muot|nối bài mượt)(?:\\s+(\\d{1,2})\\s*(?:giây|s)?)?")
        private val SLEEP_END = re("(?:hẹn\\s+)?(?:tắt|tat|dừng|dung)\\s+(?:nhạc|nhac)?\\s*(?:khi|sau khi|lúc)?\\s*(?:hết|het|phát xong|xong)\\s+(?:bài|bai)(?:\\s+(?:này|nay|hát này))?")
        private val SLEEP_MINUTES = re("(?:đặt\\s+|hẹn\\s+)?(?:hẹn\\s+)?(?:giờ\\s+)?(?:tắt|dừng)\\s+nhạc\\s+(?:sau|trong)?\\s*(\\d{1,3})\\s*(phút|p|m|min|tiếng|giờ)(?:\\s+nữa)?")
        private val SLEEP_CANCEL = re("(?:hủy|huỷ|bỏ|tắt)\\s+(?:cái\\s+)?hẹn\\s+(?:giờ\\s+)?(?:tắt\\s+)?nhạc")
        // Never a bare "dừng": without accents it reads the same as "đúng".
        private val PAUSE = re("(?:tạm\\s+dừng|dừng|ngưng|tắt|pause|tạm\\s+ngưng)\\s+(?:nhạc|bài\\s+này|bài\\s+hát)|tạm\\s+dừng")
        private val NEXT = re("(?:bài\\s+tiếp(?:\\s+theo)?|bài\\s+kế(?:\\s+tiếp)?|(?:qua|chuyển|next)\\s+bài(?:\\s+(?:khác|tiếp|tiếp theo|kế))?)")
        private val PREV = re("(?:(?:về|quay lại|phát lại|lùi)\\s+)?bài\\s+trước(?:\\s+đó)?")
        private val STATUS = re("(?:(?:đang\\s+(?:phát|nghe|mở)\\s+bài\\s+gì|bài\\s+gì\\s+đang\\s+(?:phát|mở)|bài\\s+(?:này|đang phát)\\s+(?:là\\s+bài\\s+gì|tên\\s+gì|tên\\s+là\\s+gì|của\\s+ai)))(?:\\s+(?:vậy|thế|đó|ta))?\\??")
        private val SEEK_TO = re("(?:tua|nhảy|chuyển)\\s+(?:tới|đến|toi|den)\\s+(?:đoạn\\s+|phút\\s+(?:thứ\\s+)?)?(?:(\\d{1,2})\\s*:\\s*(\\d{2})|(\\d{1,2})\\s*(?:phút|phut)(?:\\s*(\\d{1,2})\\s*(?:giây|giay)?)?)")
        private val LYRICS = re("(?:(?:xem|cho xem|mở|đọc|lấy|hiện)\\s+)?(?:lời|loi|lyrics?)\\s+(?:bài hát|bài nhạc|bài|bai hat|bai)(?:\\s+(?:này|nay|đang phát|đang nghe|hiện tại))?")
        private val UNLIKE = re("(?:bỏ|bo|hủy|huy)\\s+(?:thích|thich|tim|yêu thích|yeu thich|like)(?:\\s+(?:bài|bai)(?:\\s+hát)?\\s+(?:này|nay))?")
        private val LIKE = re("(?:thả tim|tha tim|thích|thich|like|lưu|luu)\\s+(?:cho\\s+)?(?:bài|bai)(?:\\s+(?:hát|nhạc))?\\s+(?:này|nay)(?:\\s+vào yêu thích)?|(?:thả tim|tha tim)")
        private val SHUFFLE = re("(bật|bat|tắt|tat)\\s+(?:chế độ\\s+)?(?:trộn bài|tron bai|xáo trộn|xao tron|phát ngẫu nhiên|shuffle)")
        private val BASS = re("(?:(?:chỉnh|đặt|tăng|giảm|để|chinh|dat|tang|giam)\\s+)?(?:bass|âm trầm|am tram)\\s+(?:lên\\s+|xuống\\s+|mức\\s+|còn\\s+|ở mức\\s+)?(\\d{1,3})\\s*(?:%|phần trăm)?")
        private val FX = re("((?:bật|bat|tắt|tat|đặt lại|dat lai|reset)\\s+(?:chế độ\\s+|bộ\\s+|toàn bộ\\s+|tất cả\\s+|hết\\s+)?(?:432\\s*hz|432|auto eq|eq tự động|hài âm trầm|chuẩn hóa âm lượng|chuẩn hoá âm lượng|cân bằng âm lượng|âm lượng thích ứng|crossfeed(?:\\s+\\S+)?|limiter|chống vỡ tiếng|hiệu ứng(?:\\s+âm thanh)?|bypass))")
        private val NEWEST_PLAY = re("$PLAY\\s+(?:cho\\s+(?:anh|chị|em|mình|tôi)\\s+)?(?:nghe\\s+)?(?:(?:những|các|mấy|1|một)\\s+)?(?:bài hát|bài nhạc|bài|ca khúc|nhạc)\\s+(?:mới nhất|vừa ra|mới ra(?:\\s+mắt)?|mới phát hành|mới lên|mới đăng)")
        private val NEWEST_VIEW = re("(?:xem|liệt kê|hiện|có)\\s+(?:(?:những|các|mấy)\\s+)?(?:bài hát|bài nhạc|bài|ca khúc|nhạc)\\s+(?:mới nhất|vừa ra|mới ra(?:\\s+mắt)?|mới phát hành|mới lên|mới đăng)(?:\\s+nào)?")
        private val SONG_PLAY = re("$PLAY\\s+(?:cho\\s+(?:anh|chị|em|mình|tôi)\\s+)?(?:nghe\\s+)?(?:1\\s+|một\\s+)?$SONG(.{2,80})")
        private val MUSIC_PLAY = re("(?:phát nhạc|phat nhac|nghe nhạc|nghe nhac|play song|play music)\\s+(.{2,70})")

        /** "Mở bài báo này", "bài tiếp", "bài số 3", "bài mới nhất" are not song titles. */
        private val NOT_A_TITLE = Regex("(?i)^(?:(?:báo|bao|viết|viet|đăng|tập|tap|giảng|giang|học|văn|thơ|post|này|nay|đó|khác|khac|tiếp|tiep|trước|truoc|kế|sau|nào|gì|thứ|số|so|yêu thích|hát|mới nhất|moi nhat|mới ra|moi ra|mới phát hành|moi phat hanh|vừa ra|vua ra|mới đăng|moi dang)(?:\\s.*)?|\\d+)$")
        private val OTHER_APP = Regex("(?i)\\b(?:spotify|zing|nhaccuatui|soundcloud|apple music|youtube|yt music|tiktok|drive|telegram|trên máy)\\b")

        /** "Thêm bài này": the pattern drops "bài", and "này" alone would match songs whose title ends with it. */
        private val THIS_SONG = Regex("(?i)^(?:(?:hát\\s+)?(?:này|nay)|(?:đang\\s+)(?:phát|nghe)|hiện tại|đó)$")
        private fun songOf(s: String) = if (THIS_SONG.matches(s)) "bài này" else s

        private fun speedOf(s: String) = s.replace(',', '.')

        fun parse(raw: String): YueNhacQuanCommand? {
            val text = Normalizer.normalize(raw.trim(), Normalizer.Form.NFC).replace(Regex("\\s+"), " ")
            if (text.length !in 3..160) return null
            val input = text.cut(POLITE_SUFFIX).cut(POLITE_PREFIX).cut(APP_SUFFIX).trim()
            val folded = fold(input)
            fun m(r: Regex) = r.matchEntire(folded)?.groups?.map { g ->
                g?.let { input.substring(it.range) }.orEmpty().trim().trim('"', '“', '”')
            }

            m(CHIEU_AM_SUFFIX)?.let { return YueNhacQuanCommand("chieu_am_search", it[1], videoMode = YueMusicRouting.wantsVideo(input)) }
            m(RADIO_UNDO)?.let { return YueNhacQuanCommand("radio_undo_dislike") }
            m(RADIO_DISLIKE)?.let { return YueNhacQuanCommand("radio_dislike") }
            m(RADIO_FROM_THIS)?.let { return YueNhacQuanCommand("radio_track") }
            m(RADIO_START)?.let { return YueNhacQuanCommand("radio_start", it[1]) }
            m(QUEUE_SHUFFLE)?.let { return YueNhacQuanCommand("control", "shuffle_queue") }
            m(QUEUE_DEDUPE)?.let { return YueNhacQuanCommand("queue_dedupe") }
            m(RESTART)?.let { return YueNhacQuanCommand("control", "restart") }
            m(AUDIO_INFO)?.let { return YueNhacQuanCommand("audio_info") }
            m(DOWNLOAD_CURRENT)?.let { return YueNhacQuanCommand("download_song") }
            m(MEDITATION_STOP)?.let { return YueNhacQuanCommand("meditation_stop") }
            m(OPEN_SC)?.let { return YueNhacQuanCommand("navigate", "soundcloud") }
            m(PL_RENAME)?.let { return YueNhacQuanCommand("playlist_rename", playlist = it[1], newName = it[2]) }
            m(PL_ADD)?.let { return YueNhacQuanCommand("playlist_add", songOf(it[1]), playlist = it[2]) }
            m(PL_REMOVE)?.let { return YueNhacQuanCommand("playlist_remove", songOf(it[1]), playlist = it[2]) }
            m(QUEUE_VIEW)?.let { return YueNhacQuanCommand("queue") }
            m(QUEUE_CLEAR)?.let { return YueNhacQuanCommand("queue_clear") }
            m(QUEUE_ADD)?.let { return YueNhacQuanCommand("queue_add", songOf(it[1])) }
            m(QUEUE_REMOVE)?.let { return YueNhacQuanCommand("queue_remove", songOf(it[1])) }
            m(PL_DELETE)?.let { return YueNhacQuanCommand("playlist_delete", playlist = it[1]) }
            m(PL_CREATE)?.let { return YueNhacQuanCommand("playlist_create", playlist = it[1]) }
            m(PL_LIST)?.let { return YueNhacQuanCommand("playlist_list") }
            m(PL_PLAY)?.let { return YueNhacQuanCommand("playlist_play", playlist = it[1]) }
            m(VOLUME)?.let {
                val verb = YueMusicRouting.normalize(it[1])
                val absolute = Regex("(?i)(?:con|den|toi|muc)\\s*\\d").containsMatchIn(folded)
                val dir = when {
                    absolute && it[2].isNotEmpty() -> ""
                    verb == "tang" -> "tăng "
                    verb == "giam" -> "giảm "
                    else -> ""
                }
                if (dir.isEmpty() && it[2].isEmpty()) return null
                return YueNhacQuanCommand("volume", (dir + it[2]).trim())
            }
            m(SPEED_NORMAL)?.let { return YueNhacQuanCommand("speed", "1") }
            m(SPEED)?.let { return YueNhacQuanCommand("speed", speedOf(it[1])) }
            m(CROSSFADE)?.let {
                val off = YueMusicRouting.normalize(it[1]) == "tat"
                return YueNhacQuanCommand("crossfade", if (off) "off" else it[2].ifEmpty { "3" })
            }
            m(SLEEP_CANCEL)?.let { return YueNhacQuanCommand("sleep_timer") }
            m(SLEEP_MINUTES)?.let {
                val n = it[1].toInt() * if (fold(it[2]).lowercase().let { u -> u.startsWith("t") || u.startsWith("g") }) 60 else 1
                return YueNhacQuanCommand("sleep_timer", n.toString())
            }
            m(PAUSE)?.let { return YueNhacQuanCommand("control", "pause") }
            m(NEXT)?.let { return YueNhacQuanCommand("control", "next") }
            m(PREV)?.let { return YueNhacQuanCommand("control", "prev") }
            m(STATUS)?.let { return YueNhacQuanCommand("get_status") }
            m(SLEEP_END)?.let { return YueNhacQuanCommand("sleep_timer", endOfTrack = true) }
            m(SEEK_TO)?.let {
                val sec = if (it[1].isNotEmpty()) it[1].toInt() * 60 + it[2].toInt()
                else it[3].toInt() * 60 + (it[4].toIntOrNull() ?: 0)
                return YueNhacQuanCommand("seek_to", sec.toString())
            }
            m(LYRICS)?.let { return YueNhacQuanCommand("lyrics") }
            m(UNLIKE)?.let { return YueNhacQuanCommand("favorite_remove") }
            m(LIKE)?.let { return YueNhacQuanCommand("favorite_add") }
            m(SHUFFLE)?.let { return YueNhacQuanCommand("control", if (YueMusicRouting.normalize(it[1]) == "tat") "shuffle_off" else "shuffle_on") }
            m(BASS)?.let { return YueNhacQuanCommand("set_eq", "bass ${it[1]}%") }
            m(FX)?.let { return YueNhacQuanCommand("set_eq", it[1]) }
            m(QUEUE_NEXT)?.let { if (!NOT_A_TITLE.matches(it[1])) return YueNhacQuanCommand("queue_next", it[1]) }

            if (OTHER_APP.containsMatchIn(input)) return null
            m(NEWEST_PLAY)?.let { return YueNhacQuanCommand("play_newest") }
            m(NEWEST_VIEW)?.let { return YueNhacQuanCommand("browse", "newest") }
            val song = m(SONG_PLAY)?.get(1) ?: m(MUSIC_PLAY)?.get(1)?.let { "nhạc $it" } ?: return null
            if (NOT_A_TITLE.matches(song)) return null
            // "Mở MV bài X": the catalog has no videos.
            if (YueMusicRouting.wantsChieuAm(input)) return null
            return YueNhacQuanCommand("play_song", song)
        }
    }
}
