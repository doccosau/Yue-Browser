package vn.tp.yue.ai

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import vn.tp.yue.core.YueBrowserActivity
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueBookmarksActivity
import vn.tp.yue.ui.YueHistoryActivity
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Zero-token local router executed before calling remote LLMs.
 * Handles time/date, math/unit conversions, ~20 system settings & floating Settings.Panels,
 * camera/maps/calendar/music/email device actions, clock timer/alarm UI, safe dial/SMS UI,
 * browser screens, installed apps (with Play Store fallback), and assistant handoff.
 */
object YueLocalActionRouter {

    sealed class RouteResult {
        data class Handled(
            val replyText: String,
            val card: AgentActionCard? = null,
            val suppressTts: Boolean = false,
            val extraCards: List<AgentActionCard> = emptyList()
        ) : RouteResult() {
            fun allCards(): List<AgentActionCard> = buildList {
                card?.let { add(it) }
                addAll(extraCards)
            }
        }
        data object NotHandled : RouteResult()
    }

    private data class SystemSettingEntry(
        val key: String,
        val aliases: List<String>,
        val labelVi: String,
        val settingsAction: String,
        val panelAction: String? = null
    )

    private val SYSTEM_SETTINGS = buildList {
        val pWifi = if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else null
        val pNet = if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else null
        val pVol = if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_VOLUME else null
        val pNfc = if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_NFC else null
        val notifAct = if (Build.VERSION.SDK_INT >= 26) Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS else Settings.ACTION_SETTINGS
        val dndAct = if (Build.VERSION.SDK_INT >= 26) Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS else Settings.ACTION_SOUND_SETTINGS

        add(SystemSettingEntry("wifi", listOf("wifi", "wi-fi", "mang wifi"), "Wi-Fi", Settings.ACTION_WIFI_SETTINGS, pWifi))
        add(SystemSettingEntry("internet", listOf("4g", "5g", "du lieu", "du lieu di dong", "mang", "internet", "data"), "Internet & Dữ liệu", Settings.ACTION_WIRELESS_SETTINGS, pNet))
        add(SystemSettingEntry("volume", listOf("am luong", "am thanh", "loa", "nhac chuong", "volume", "sound"), "Âm lượng & Âm thanh", Settings.ACTION_SOUND_SETTINGS, pVol))
        add(SystemSettingEntry("nfc", listOf("nfc"), "NFC", Settings.ACTION_NFC_SETTINGS, pNfc))
        add(SystemSettingEntry("bluetooth", listOf("bluetooth", "blutooth", "tai nghe"), "Bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS))
        add(SystemSettingEntry("battery", listOf("pin", "tiet kiem pin", "sac pin", "battery"), "Pin & Tiết kiệm pin", Settings.ACTION_BATTERY_SAVER_SETTINGS))
        add(SystemSettingEntry("display", listOf("man hinh", "do sang", "hien thi", "display", "brightness"), "Màn hình & Độ sáng", Settings.ACTION_DISPLAY_SETTINGS))
        add(SystemSettingEntry("apps", listOf("ung dung", "quan ly ung dung", "apps"), "Quản lý Ứng dụng", Settings.ACTION_APPLICATION_SETTINGS))
        add(SystemSettingEntry("location", listOf("dinh vi", "vi tri", "gps", "location"), "Vị trí / GPS", Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        add(SystemSettingEntry("datetime", listOf("ngay gio", "mui gio", "ngay va gio", "date"), "Ngày & Giờ", Settings.ACTION_DATE_SETTINGS))
        add(SystemSettingEntry("language", listOf("ngon ngu", "ban phim", "language"), "Ngôn ngữ", Settings.ACTION_LOCALE_SETTINGS))
        add(SystemSettingEntry("notifications", listOf("thong bao", "notification", "notifications"), "Thông báo", notifAct))
        add(SystemSettingEntry("security", listOf("bao mat", "van tay", "mat khau", "security"), "Bảo mật", Settings.ACTION_SECURITY_SETTINGS))
        add(SystemSettingEntry("dnd", listOf("khong lam phien", "im lang", "dnd", "do not disturb"), "Không làm phiền", dndAct))
        add(SystemSettingEntry("hotspot", listOf("hotspot", "phat wifi", "diem phat", "chia se mang"), "Điểm phát sóng", Settings.ACTION_WIRELESS_SETTINGS))
        add(SystemSettingEntry("accessibility", listOf("tro nang", "accessibility"), "Trợ năng", Settings.ACTION_ACCESSIBILITY_SETTINGS))
        add(SystemSettingEntry("developer", listOf("nha phat trien", "developer", "usb debugging"), "Tùy chọn Nhà phát triển", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        add(SystemSettingEntry("device_info", listOf("gioi thieu", "thong tin may", "thong tin dien thoai", "about phone"), "Thông tin Thiết bị", Settings.ACTION_DEVICE_INFO_SETTINGS))
        add(SystemSettingEntry("assistant", listOf("tro ly mac dinh", "giong noi", "assistant settings"), "Cài đặt Trợ lý", Settings.ACTION_VOICE_INPUT_SETTINGS))
        add(SystemSettingEntry("settings", listOf("cai dat", "cai dat may", "thiet lap", "settings"), "Cài đặt Thiết bị", Settings.ACTION_SETTINGS))
    }

    private val TIME_RE = Regex("(?i)^(mấy giờ|may gio|bây giờ là mấy giờ|what time is it)\\??$")
    private val DATE_RE = Regex("(?i)^(hôm nay ngày mấy|hom nay ngay may|ngày mấy|what date is it|today's date|lunar date today|today's lunar date)\\??$")
    private val LUNAR_TODAY_RE = Regex(
        "(?i)^(?:(?:xem|cho\\s+(?:anh|em|tôi|toi|mình|minh)\\s+xem|hỏi|hoi|tra|coi)\\s+)?(?:(?:hôm\\s+nay|hom\\s+nay|ngày\\s+hôm\\s+nay|ngay\\s+hom\\s+nay)\\s+)?(?:(?:là\\s+|la\\s+)?(?:ngày\\s+mấy|ngay\\s+may|mấy|may)\\s+)?(?:âm\\s+lịch|am\\s+lich|lịch\\s+âm|lich\\s+am|tiết\\s+khí|tiet\\s+khi|giờ\\s+hoàng\\s+đạo|gio\\s+hoang\\s+dao|ngày\\s+âm|ngay\\s+am|âm|am)(?:\\s+(?:hôm\\s+nay|hom\\s+nay|là\\s+ngày\\s+mấy|la\\s+ngay\\s+may|là\\s+mùng\\s+mấy|la\\s+mung\\s+may|ngày\\s+mấy|ngay\\s+may|là\\s+gì|la\\s+gi|thế\\s+nào|the\\s+nao|gì|gi|nào|nao))*\\s*\\??$"
    )
    private val LUNAR_TOMORROW_RE = Regex(
        "(?i)^(?:(?:xem|tra|coi)\\s+)?(?:(?:ngày\\s+mai|ngay\\s+mai)\\s+(?:là\\s+|la\\s+)?(?:ngày\\s+mấy|ngay\\s+may\\s+)?(?:âm\\s+lịch|am\\s+lich|lịch\\s+âm|lich\\s+am|ngày\\s+âm|ngay\\s+am|âm|am)|(?:âm\\s+lịch|am\\s+lich|lịch\\s+âm|lich\\s+am)\\s+(?:ngày\\s+mai|ngay\\s+mai)(?:\\s+là\\s+ngày\\s+mấy)?)\\s*\\??$"
    )
    private val BOOKMARKS_RE = Regex("(?i)^(?:mở|mo|xem|open)\\s+(?:dấu trang|dau trang|bookmarks?)\\s*$")
    private val HISTORY_RE = Regex("(?i)^(?:mở|mo|xem|open)\\s+(?:lịch sử|lich su|history)\\s*$")
    private val TIMER_RE = Regex("(?i)^(?:đặt\\s+)?hẹn\\s+giờ\\s+(\\d+)\\s*(giây|giay|phút|phut|giờ|gio|s|m|min|h)\\b.*")
    private val ALARM_RE = Regex("(?i)^(?:đặt\\s+)?báo\\s+thức\\s+(\\d{1,2})(?:[:hg](\\d{1,2}))?\\b.*")
    private val MAPS_RE = Regex("(?i)^(?:chỉ đường|chi duong|tìm đường|tim duong|mở bản đồ|mo ban do|directions to)\\s+(.{2,80})$")
    private val CAMERA_RE = Regex("(?i)^(?:mở|mo|bat|bật|open)\\s+(?:camera|máy ảnh|may anh|chụp ảnh|chup anh|quay video|quay phim)$")
    private val PLAY_MUSIC_RE = Regex("(?i)^(?:phát nhạc|phat nhac|nghe bài|nghe bai|mở bài|mo bai|play song|play music)\\s+(.{2,70})$")
    private val CALENDAR_RE = Regex("(?i)^(?:tạo lịch|tao lich|thêm lịch|them lich|nhắc lịch|nhac lich|đặt lịch|dat lich)\\s+(.{2,80})$")
    private val OPEN_SETTING_PREFIX_RE = Regex("(?i)^(?:mở|mo|bật|bat|tắt|tat|chỉnh|chinh|open|toggle)\\s+(?:cài đặt\\s+|cai dat\\s+|bảng\\s+|bang\\s+)?(.{2,40})$")
    private val OPEN_APP_RE = Regex("(?i)^(?:mở|mo|open|chạy|launch)\\s+(.{2,40})$")
    private val SEARCH_WEB_RE = Regex("(?i)^(?:tìm trên web|tim tren web|tìm kiếm|search web|google)\\s+(.+)$")
    private val DIAL_RE = Regex("(?i)^(?:gọi|goi|call)\\s+(\\+?[0-9][0-9\\s.-]{5,16})$")
    private val SMS_RE = Regex("(?i)^(?:nhắn tin|nhan tin|gửi tin nhắn|gui tin nhan|sms)\\s+(\\+?[0-9][0-9\\s.-]{5,16})(?:\\s+(.+))?$")
    private val HANDOFF_RE = Regex("(?i)^(?:nhờ|nho|hỏi|hoi|nói|noi|bảo|bao|chuyển sang|chuyen sang)\\s+(google|yoyo|bixby|chatgpt|copilot|deepseek|claude|perplexity)\\b[:,\\s]*(.*)$")
    private val NQ_EQ_RE = Regex("(?i)^(?:(?:chỉnh|chinh|đặt|dat|đổi|doi|bật|bat|tắt|tat|áp dụng|ap dung)\\s+(?:eq|equalizer|bộ chỉnh âm|hiệu ứng âm thanh|âm thanh|am thanh|chế độ âm thanh|che do am thanh)|(?:bật|bat|tắt|tat|chỉnh|chinh)\\s+(?:chế độ\\s+)?)((?:3d|hd|bit[-\\s]?perfect|dolby|dsee(?:\\s+hx)?|clearaudio\\+?|s-?force|dts|reverb|tiếng vang|đại sảnh|phòng lớn|cổ cầm|co cam|tỳ bà|ty ba|nhị hồ|nhi ho|sáo trúc|sao truc|thiền định|thien dinh|zen|giọng hát|giong hat|vocal|thiên nhiên|thien nhien|nature|tăng bass|tang bass|bass boost|bass|đêm khuya|dem khuya|night mode|nguyên âm|nguyen am|flat|mặc định|trầm lực|tram luc|thanh ca|linh tiêu|linh tieu|hòa tấu|hoa tau|đàm thoại|dam thoai).*?)(?:\\s+(?:trên|bên|trong|của)\\s+(?:nhạc quán|nhac quan))?\\s*$")
    private val NQ_EQ_SIMPLE_RE = Regex("(?i)^(?:chỉnh|chinh|đổi|doi|đặt|dat|mở|mo)\\s+(?:eq|equalizer|hiệu ứng âm thanh)\\s+(?:thành|sang|kiểu|chế độ|là)?\\s*(.+?)(?:\\s+(?:trên|bên|trong|của)\\s+(?:nhạc quán|nhac quan))?\\s*$")
    private val NQ_VAULT_RE = Regex("(?i)^(?:mở|mo|phát|phat|nghe|tìm|tim|bật|bat)\\s+(?:ngẫu nhiên\\s+)?(?:1\\s+bài\\s+|nhạc\\s+|bài\\s+(?:hát\\s+)?)?(?:(.+?)\\s+)?(?:trên|trong|từ|ở|của)\\s+(?:tàng thư\\s+|tang thu\\s+)?(google\\s+drive|drive|telegram|tg|nhạc trên máy|nhac tren may|trên máy|tren may|máy)(?:\\s+(?:nhạc quán|nhac quan|trên nhạc quán|bên nhạc quán))?\\s*$")
    private val NQ_CREATE_PLAYLIST_RE = Regex("(?i)^(?:tạo|tao|lập|lap|làm|lam|soạn|soan|sinh)\\s+(?:giúp\\s+|hộ\\s+|cho\\s+anh\\s+|cho\\s+mình\\s+)?(?:1\\s+|một\\s+)?(?:playlist|tuyển tập|tuyen tap|danh sách phát|danh sach phat|list nhạc|list nhac)\\b(.*)$")
    private val NQ_CHIEU_AM_RE = Regex("(?i)^(?:(?:tìm|tim|mở|mo|phát|phat|nghe|xem|search)\\s+(?:youtube\\s+|mv\\s+|video\\s+|bài\\s+|nhạc\\s+)?(?:trên|bên|trong|ở|từ|qua)?\\s*(?:chiếu âm|chieu am|chiếu ảnh|chieu anh|youtube\\s+(?:trên|bên|trong)\\s+(?:nhạc quán|nhac quan))|(?:nhờ|nho|kêu|keu|bảo|bao|mở|mo)?\\s*(?:chiếu âm|chieu am|chiếu ảnh|chieu anh)(?:\\s+(?:tìm|tim|mở|mo|phát|phat|nghe|xem|search))?)[:,\\s]+(.+)$")
    private val NQ_BROWSE_RE = Regex("(?i)^(?:xem|mở|mo|đọc|doc|phát|phat|nghe)\\s+(?:danh sách\\s+)?(bài(?:\\s+hát)?\\s+yêu thích|yêu thích|yeu thich|lịch sử(?:\\s+nghe)?|lich su(?:\\s+nghe)?|bảng xếp hạng|bang xep hang|bxh|playlist(?:\\s+của tôi)?|tv\\s*show|nhạc phim)\\s+(?:bên|trên|trong|ở|của)\\s+(?:nhạc quán|nhac quan)(?:\\s+(.+))?\\s*$")
    private val NQ_NAV_RE = Regex("(?i)^(?:mở|mo|vào|vao|chuyển sang|chuyen sang)\\s+(?:mục\\s+|trang\\s+|tab\\s+)?(chiếu âm|chieu am|chiếu ảnh|chieu anh|tọa thiền|toa thien|linh đài|linh dai|tiết khí|tiet khi|24 tiết khí|tàng thư các|tang thu cac|nhạc trên máy|nhac tren may|nhạc ngoại tuyến|hiệu ứng âm thanh|eq|peq|tịch phong link|tich phong link|vạn thanh lưu|van thanh luu|gieo quẻ|gieo que|đố vui|do vui|sảnh cầu khúc|google drive|telegram|tri âm(?:\\s+đạo sĩ)?|tri am|bảng vàng|niên giám|phong hoa nhạc phổ|đĩa nhạc|nghệ sĩ|cài đặt)(?:\\s+(?:bên|trên|trong|của)\\s+(?:nhạc quán|nhac quan))?\\s*$")
    private val NQ_CONNECT_RE = Regex("(?i)^(?:kết nối|ket noi|kiểm tra|kiem tra|mở|mo|bật|bat|vào|vao)\\s+(?:với\\s+|ứng dụng\\s+|app\\s+)?(?:tịch phong\\s+|tich phong\\s+)?(?:nhạc quán|nhac quan)(?:\\s+(?:đi|di|nào|nao|nhé|nhe))?\\s*$")
    private val NQ_TRIAM_RE = Regex("(?i)^(?:kêu|keu|nhờ|nho|bảo|bao|hỏi|hoi|nói|noi)\\s+(?:ai\\s+|trợ lý\\s+|tro ly\\s+)?(?:nhạc quán|nhac quan|tri âm(?:\\s+đạo sĩ)?|tri am(?:\\s+dao si)?)\\b[:,\\s]*(.+)$")
    private val NQ_PLAY_RE = Regex("(?i)^(?:(?:mở|mo|phát|phat|nghe|bật|bat|tìm|tim)\\s+(?:1\\s+|một\\s+)?(?:bài\\s+|ca khúc\\s+|nhạc\\s+|playlist\\s+)?(.+?)\\s+(?:bên|trong|trên|ở|của)\\s+(?:nhạc quán|nhac quan)|(?:nhạc quán|nhac quan)\\s+(?:mở|mo|phát|phat|bật|bat|nghe)\\s+(?:1\\s+|một\\s+)?(?:bài\\s+|nhạc\\s+)?(.+?))\\s*$")
    private val NQ_STATUS_RE = Regex("(?i)^(?:nhạc quán|nhac quan)?\\s*(?:đang phát bài gì|dang phat bai gi|đang nghe bài gì|bài gì đang phát)(?:\\s+(?:bên|trên)\\s+(?:nhạc quán|nhac quan))?\\??$")
    private val NQ_CTRL_RE = Regex("(?i)^(?:(tạm\\s+)?dừng|dung|pause|tiếp tục|tiep tuc|phát tiếp|qua bài|qua bai|bài tiếp|next|bài trước|bai truoc|previous|phát ngẫu nhiên|nghe ngẫu nhiên|lặp lại\\s+(?:1|một)\\s+bài|lặp lại\\s+(?:tất cả|danh sách)|tắt lặp lại)(?:\\s+(?:nhạc\\s+)?(?:bên|trong|trên|của)\\s*(?:nhạc quán|nhac quan))?\\s*$")
    private val NQ_FAV_RE = Regex("(?i)^(?:thả tim|tha tim|thích bài này|thich bai nay|bỏ thích bài này|bo thich bai nay|bỏ tim|bo tim|thêm vào yêu thích|them vao yeu thich|lưu bài hát này|luu bai hat nay|toggle favorite)(?:\\s+(?:bên|trên|trong)\\s+(?:nhạc quán|nhac quan))?\\s*$")
    private val NQ_SEEK_RE = Regex("(?i)^(?:tua|tới|lui|tiến|lùi|seek)\\s*(tới|toi|lên|len|tiến|tien|lui|lùi|trở lại|tro lai|forward|back)?\\s*(\\d{1,3})\\s*(giây|giay|s|phút|phut|m|min)\\b(?:\\s+(?:trên|bên)\\s+(?:nhạc quán|nhac quan))?\\s*$")
    private val NQ_SLEEP_RE = Regex("(?i)^(?:(hủy|huy|tắt|tat|bỏ|bo)\\s+(?:hẹn giờ\\s+)?tắt nhạc|(?:hẹn giờ\\s+|hen gio\\s+)?tắt nhạc\\s+(?:sau\\s+)?(\\d{1,3})\\s*(?:phút|phut|p|m|min)(?:\\s+(?:bên|trên)\\s+(?:nhạc quán|nhac quan))?|(?:đặt|dat)\\s+hẹn giờ tắt nhạc\\s+(\\d{1,3})\\s*(?:phút|phut|p|m|min)?)\\s*$")
    private val NQ_QUEUE_RE = Regex("(?i)^(?:(?:xem|mở|mo|hiện|hien)\\s+(?:danh sách\\s+)?(?:hàng đợi|hang doi|queue)(?:\\s+(?:nhạc quán|nhac quan))?|(?:phát|phat|mở|mo|chuyển|chuyen)\\s+(?:bài\\s+)?(?:số|so|thứ|thu)\\s*(\\d{1,3})(?:\\s+trong\\s+(?:hàng đợi|hang doi|queue))?)\\s*$")
    private val NQ_RITUAL_RE = Regex("(?i)^(?:(?:bật|bat|mở|mo|vào|vao)\\s+)?chế độ\\s+(tập trung|tap trung|thư giãn|thu gian|ngủ ngon|ngu ngon|đi ngủ|di ngu|focus|sleep)\\s*$")
    private val BROWSER_BOOKMARK_RE = Regex("(?i)^(?:lưu trang(?:\\s+này)?(?:\\s+vào\\s+dấu trang)?|luu trang(?:\\s+nay)?(?:\\s+vao\\s+dau\\s+trang)?|thêm vào dấu trang|them vao dau trang|bookmark(?:\\s+(?:trang\\s+này|this\\s+page))?|save bookmark)\\s*$")
    private val BROWSER_TAB_RE = Regex("(?i)^(?:mở|mo|tạo|tao|open)\\s+(?:1\\s+|một\\s+)?tab\\s+(ẩn danh|an danh|riêng tư|rieng tu|incognito|mới|moi|new)(?:\\s+mới)?\\s*$")
    private val BROWSER_SHIELDS_RE = Regex("(?i)^(?:(bật|bat|tắt|tat|đổi|doi)\\s+(?:yue\\s+)?(?:chặn quảng cáo|chan quang cao|shields|khiên bảo vệ|khien bao ve))\\s*$")
    private val FLASHLIGHT_RE = Regex("(?i)^(?:(bật|bat|tắt|tat|mở|mo|turn on|turn off)\\s+(?:đèn pin|den pin|flashlight|torch))\\s*$")
    private val SHOW_ALARMS_RE = Regex("(?i)^(?:xem|mở|mo|hiện|hien|show)\\s+(?:danh sách\\s+)?(?:báo thức|bao thuc|hẹn giờ|hen gio|alarms?|timers?)\\s*$")
    private val SYSTEM_MEDIA_KEY_RE = Regex("(?i)^(?:(tam\\s*dung|dung|pause)\\s+(?:nhac\\s+(?:he thong|tren may)|media)|(tiep tuc|phat tiep|resume)\\s+(?:nhac\\s+(?:he thong|tren may)|media)|(qua bai|bai tiep|next track)\\s+(?:he thong|tren may)|(bai truoc|prev track|previous track)\\s+(?:he thong|tren may)|media\\s+(play|pause|next|prev|previous))\\s*$")
    private val VOICE_STOP_PHRASES = setOf(
        "thoi", "thoi duoc roi", "cam on", "cam on nhe", "cam on em", "tam biet",
        "dung nghe", "tat mic", "nghi di", "khong can nua", "duoc roi cam on",
        "bye", "goodbye", "stop listening", "nevermind", "thanks", "thank you"
    )

    internal enum class VolumeOp { UP, DOWN, MUTE, UNMUTE, SET_PERCENT }
    internal data class VolumeCommand(val stream: Int, val streamLabel: String, val op: VolumeOp, val percent: Int = -1)

    private val QUESTION_CUE_RE = Regex(
        "(?i)(\\?|(?<![\\p{L}])(tại sao|tai sao|vì sao|vi sao|có nên|co nen|có làm|co lam|có bị|co bi|có được|co duoc|như thế nào|nhu the nao|là gì|la gi|bao nhiêu|bao nhieu|nào tốt|nao tot|khác gì|khac gi|làm sao|lam sao|nên dùng|nen dung|app gì|app nao|ứng dụng gì|ung dung gi|why|how does|should i|what is)(?![\\p{L}]))"
    )
    private val APP_ALIASES = arrayOf(
        "zalo|com.zing.zalo",
        "facebook|com.facebook.katana",
        "fb|com.facebook.katana,facebook",
        "messenger|com.facebook.orca",
        "mess|com.facebook.orca,messenger",
        "youtube|com.google.android.youtube",
        "yt|com.google.android.youtube,youtube",
        "wechat|com.tencent.mm,weixin",
        "alipay|com.eg.android.AlipayGphone",
        "momo|com.mservice.momotransfer",
        "vneid|com.vnid",
        "chrome|com.android.chrome",
        "cai dat|com.android.settings,settings",
        "ban do|com.google.android.apps.maps,com.autonavi.minimap,maps,amap",
        "dong ho|com.hihonor.deskclock,com.android.deskclock,clock",
        "lich|com.hihonor.calendar,com.android.calendar,calendar",
        "may anh|com.hihonor.camera,com.android.camera,camera",
        "thu vien|com.hihonor.photos,com.android.gallery3d,gallery,photos",
        "anh|com.hihonor.photos,com.google.android.apps.photos,gallery,photos",
        "tin nhan|com.android.mms,com.google.android.apps.messaging,messages",
        "nhac quan|vn.io.nhacquan,nhac quan",
        "shopee|com.shopee.vn",
        "tiktok|com.ss.android.ugc.trill,com.ss.android.ugc.aweme,douyin",
        "douyin|com.ss.android.ugc.aweme"
    )

    private val COMPOUND_SPLIT_RE = Regex("(?i)(?:\\s*,\\s*(?:rồi|roi|sau đó|sau do|và|va|tiếp theo)?\\s*|\\s+(?:rồi|roi|sau đó|sau do)\\s+)")

    private fun looksLocalClause(clause: String): Boolean {
        val c = clause.trim()
        if (c.isEmpty()) return false
        return TIME_RE.matches(c) || DATE_RE.matches(c) || BOOKMARKS_RE.matches(c) || HISTORY_RE.matches(c) ||
            TIMER_RE.matches(c) || ALARM_RE.matches(c) || SHOW_ALARMS_RE.matches(c) || FLASHLIGHT_RE.matches(c) ||
            parseVolumeCommand(normalize(c)) != null || CAMERA_RE.matches(c) || MAPS_RE.matches(c) ||
            CALENDAR_RE.matches(c) || BROWSER_BOOKMARK_RE.matches(c) || BROWSER_TAB_RE.matches(c) ||
            BROWSER_SHIELDS_RE.matches(c) || NQ_EQ_RE.matches(c) || NQ_EQ_SIMPLE_RE.matches(c) ||
            NQ_VAULT_RE.matches(c) || NQ_CHIEU_AM_RE.matches(c) || NQ_NAV_RE.matches(c) ||
            NQ_CTRL_RE.matches(c) || NQ_FAV_RE.matches(c) || NQ_SEEK_RE.matches(c) ||
            NQ_SLEEP_RE.matches(c) || NQ_QUEUE_RE.matches(c) || NQ_PLAY_RE.matches(c) ||
            NQ_RITUAL_RE.matches(c) || YueNhacQuanCommand.parse(c) != null || YueOfflineSkillEngine.looksLikeEngineClause(c) || (!QUESTION_CUE_RE.containsMatchIn(c) && OPEN_SETTING_PREFIX_RE.matches(c))
    }

    /** Returns true when a spoken utterance politely ends the continuous voice loop without calling an LLM. */
    fun isVoiceStopCommand(raw: String): Boolean {
        val norm = normalize(raw).replace(Regex("[.!?,;:\"'()]+"), "").trim()
        return norm in VOICE_STOP_PHRASES
    }

    internal fun parseVolumeCommand(norm: String): VolumeCommand? {
        val clean = norm.replace(Regex("[.!?]+$"), "").trim()
        if (!clean.contains("am luong") && !clean.contains("tieng") && !clean.contains("volume") && !clean.contains("mute")) return null
        val (stream, label) = when {
            clean.contains("bao thuc") || clean.contains("alarm") -> AudioManager.STREAM_ALARM to "Báo thức"
            clean.contains("chuong") || clean.contains("ring") -> AudioManager.STREAM_RING to "Chuông"
            else -> AudioManager.STREAM_MUSIC to "Đa phương tiện"
        }
        val pctMatch = Regex("(\\d{1,3})\\s*(?:%|phan tram)").find(clean)
        if (pctMatch != null && (clean.contains("dat") || clean.contains("chinh") || clean.contains("set") || clean.contains("am luong") || clean.contains("volume"))) {
            val pct = pctMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 100) ?: return null
            return VolumeCommand(stream, label, VolumeOp.SET_PERCENT, pct)
        }
        return when {
            Regex("\\b(bo tat tieng|mo tieng|bat tieng|unmute)\\b").containsMatchIn(clean) ->
                VolumeCommand(stream, label, VolumeOp.UNMUTE)
            Regex("\\b(tat tieng|im lang|mute)\\b").containsMatchIn(clean) ->
                VolumeCommand(stream, label, VolumeOp.MUTE)
            Regex("\\b(tang|to len|len|up|increase)\\b").containsMatchIn(clean) && (clean.contains("am luong") || clean.contains("volume")) ->
                VolumeCommand(stream, label, VolumeOp.UP)
            Regex("\\b(giam|nho bot|nho lai|xuong|down|decrease)\\b").containsMatchIn(clean) && (clean.contains("am luong") || clean.contains("volume")) ->
                VolumeCommand(stream, label, VolumeOp.DOWN)
            else -> null
        }
    }

    fun tryHandle(ctx: Context, rawInput: String, pageUrl: String = "", pageTitle: String = ""): RouteResult {
        val input = rawInput.trim()
        if (input.isEmpty()) return RouteResult.NotHandled

        answerPendingQuestion(ctx, input)?.let { return it }

        handleMacroCommand(ctx, input, pageUrl, pageTitle)?.let { return it }

        val single = tryHandleSingle(ctx, input, pageUrl, pageTitle)
        if (single !is RouteResult.NotHandled) return single

        val clauses = input.split(COMPOUND_SPLIT_RE).map { it.trim() }.filter { it.isNotEmpty() }
        if (clauses.size in 2..3 && clauses.all { looksLocalClause(it) }) {
            val parts = ArrayList<RouteResult.Handled>(clauses.size)
            for (clause in clauses) {
                val res = tryHandleSingle(ctx, clause, pageUrl, pageTitle)
                if (res is RouteResult.Handled) {
                    parts.add(res)
                }
            }
            if (parts.isNotEmpty()) {
                val mergedReply = parts.joinToString("\n") { it.replyText }
                val mergedCards = parts.flatMap { it.allCards() }
                return RouteResult.Handled(
                    replyText = mergedReply,
                    card = mergedCards.firstOrNull(),
                    suppressTts = parts.any { it.suppressTts },
                    extraCards = if (mergedCards.size > 1) mergedCards.drop(1) else emptyList()
                )
            }
        }
        return RouteResult.NotHandled
    }

    /** Handles "ừ" / "thôi" after A Yue asked something. Deleting a playlist can only happen here. */
    private fun answerPendingQuestion(ctx: Context, input: String): RouteResult? {
        val pending = YueMusicRouting.takePending() ?: return null
        val yes = YueMusicRouting.isYes(input)
        if (!yes && !YueMusicRouting.isNo(input)) return null
        return when (pending) {
            is YueMusicRouting.Pending.SearchChieuAm -> {
                if (!yes) return RouteResult.Handled("Dạ, vậy không tìm bên Chiếu Âm nữa.")
                val out = YueEcosystemBridge.searchAndPlayChieuAm(ctx, pending.query, autoPlay = true, videoMode = false)
                RouteResult.Handled(out.message, out.card, suppressTts = out.startsMusic)
            }
            is YueMusicRouting.Pending.DeletePlaylist -> {
                if (!yes) return RouteResult.Handled("Dạ, playlist \"${pending.name}\" vẫn giữ nguyên.")
                val out = YueEcosystemBridge.deletePlaylistConfirmed(ctx, pending.id, pending.name)
                RouteResult.Handled(out.message, out.card)
            }
            YueMusicRouting.Pending.ClearRadioBlocked -> {
                if (!yes) return RouteResult.Handled("Dạ, vẫn giữ nguyên danh sách ẩn trên Đài Nhạc Quán.")
                val out = YueEcosystemBridge.clearRadioBlockedConfirmed(ctx)
                RouteResult.Handled(out.message, out.card)
            }
        }
    }

    private fun runNhacQuanCommand(ctx: Context, input: String): RouteResult? {
        val cmd = YueNhacQuanCommand.parse(input) ?: return null
        if (!YueEcosystemBridge.isNhacQuanBridgeReady(ctx)) return null
        val res = YueAgentTools.executeNhacQuanBridge(
            ctx = ctx,
            action = cmd.action,
            query = cmd.query,
            source = cmd.source,
            videoMode = cmd.videoMode,
            playlist = cmd.playlist,
            newName = cmd.newName,
            endOfTrack = cmd.endOfTrack,
            kind = cmd.kind
        )
        val ok = res.json.optBoolean("ok", false)
        // "Phát playlist buồn" is a mood, not a saved playlist: let the model ask Tri Âm.
        if (!ok && cmd.action == "playlist_play") return null
        return RouteResult.Handled(res.json.optString("message"), res.card, suppressTts = res.json.optBoolean("starts_music", false))
    }

    private fun tryHandleSingle(ctx: Context, input: String, pageUrl: String, pageTitle: String): RouteResult {

        if (TIME_RE.matches(input)) {
            val now = Date()
            val t = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
            val d = SimpleDateFormat("EEEE, dd/MM/yyyy", Locale("vi")).format(now)
            return RouteResult.Handled("Bây giờ là $t.", AgentActionCard("clock", t, d))
        }
        if (DATE_RE.matches(input) || LUNAR_TODAY_RE.matches(input) || LUNAR_TOMORROW_RE.matches(input)) {
            val isTomorrow = LUNAR_TOMORROW_RE.matches(input)
            val cal = java.util.Calendar.getInstance().apply {
                if (isTomorrow) add(java.util.Calendar.DAY_OF_MONTH, 1)
            }
            val prefix = if (isTomorrow) "Ngày mai" else "Hôm nay"
            val d = SimpleDateFormat("EEEE, dd/MM/yyyy", Locale("vi")).format(cal.time)
            val lunar = YueLunar.describe(
                cal.get(java.util.Calendar.DAY_OF_MONTH),
                cal.get(java.util.Calendar.MONTH) + 1,
                cal.get(java.util.Calendar.YEAR)
            )
            return RouteResult.Handled(
                "$prefix là $d, tức ngày ${lunar.optString("lunar")} (ngày ${lunar.optString("day_can_chi")}, tiết ${lunar.optString("solar_term")}).",
                AgentActionCard("lunar", lunar.optString("lunar"), d, metaJson = lunar.toString())
            )
        }

        if (BOOKMARKS_RE.matches(input)) {
            ctx.startActivity(Intent(ctx, YueBookmarksActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return RouteResult.Handled(
                "Đã mở Dấu trang Yue.",
                AgentActionCard("app", "Dấu trang Yue", "Danh sách trang đã lưu")
            )
        }
        if (HISTORY_RE.matches(input)) {
            ctx.startActivity(Intent(ctx, YueHistoryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return RouteResult.Handled(
                "Đã mở Lịch sử duyệt web Yue.",
                AgentActionCard("app", "Lịch sử Yue", "Các trang đã truy cập")
            )
        }
        if (BROWSER_BOOKMARK_RE.matches(input)) {
            val exec = YueAgentTools.executeBrowserControl(ctx, "bookmark_current", pageUrl, pageTitle)
            return RouteResult.Handled(exec.json.optString("message"), exec.card)
        }
        BROWSER_TAB_RE.matchEntire(input)?.let { m ->
            val kind = normalize(m.groupValues[1])
            val act = if (kind.contains("an danh") || kind.contains("rieng tu") || kind.contains("incognito")) {
                "open_incognito"
            } else {
                "open_new_tab"
            }
            val exec = YueAgentTools.executeBrowserControl(ctx, act)
            return RouteResult.Handled(exec.json.optString("message"), exec.card)
        }
        BROWSER_SHIELDS_RE.matchEntire(input)?.let { m ->
            val verb = normalize(m.groupValues[1])
            val act = when {
                verb.startsWith("bat") -> "shields_on"
                verb.startsWith("tat") -> "shields_off"
                else -> "toggle_shields"
            }
            val exec = YueAgentTools.executeBrowserControl(ctx, act)
            return RouteResult.Handled(exec.json.optString("message"), exec.card)
        }

        if (YueNative.ensureLoaded()) {
            val nativeRes = YueNative.nativeAiEvalMath(input)
            if (nativeRes.isNotEmpty()) {
                return RouteResult.Handled("Kết quả: $nativeRes", AgentActionCard("calc", nativeRes, input))
            }
        }

        // Offline engine-backed skills (always run locally before LLM: 0 token, instant).
        YueOfflineSkillEngine.tryHandleEngineSkill(ctx, input, pageUrl, pageTitle)?.let { return it }

        parseVietnameseDurationSeconds(normalize(input))?.let { (seconds, label) ->
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(ctx.packageManager) != null) {
                ctx.startActivity(intent)
                return RouteResult.Handled(
                    "Đã mở hẹn giờ $label trên ứng dụng Đồng hồ.",
                    AgentActionCard("timer", "Hẹn giờ $label", "Ứng dụng Đồng hồ")
                )
            }
        }
        TIMER_RE.matchEntire(input)?.let { m ->
            val value = m.groupValues[1].toIntOrNull() ?: return@let
            val unit = m.groupValues[2].lowercase(Locale.ROOT)
            val seconds = when {
                unit.startsWith("giờ") || unit.startsWith("gio") || unit == "h" -> value * 3600
                unit.startsWith("phút") || unit.startsWith("phut") || unit == "m" || unit == "min" -> value * 60
                else -> value
            }
            if (seconds in 1..86400) {
                val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (intent.resolveActivity(ctx.packageManager) != null) {
                    ctx.startActivity(intent)
                    return RouteResult.Handled(
                        "Đã mở hẹn giờ $value $unit trên ứng dụng Đồng hồ.",
                        AgentActionCard("timer", "Hẹn giờ $value $unit", "Ứng dụng Đồng hồ")
                    )
                }
            }
        }

        parseVietnameseAlarmTime(normalize(input))?.let { (hour, min) ->
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, min)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(ctx.packageManager) != null) {
                ctx.startActivity(intent)
                val hhmm = String.format(Locale.getDefault(), "%02d:%02d", hour, min)
                return RouteResult.Handled(
                    "Đã mở đặt báo thức $hhmm.",
                    AgentActionCard("alarm", "Báo thức $hhmm", "Ứng dụng Đồng hồ")
                )
            }
        }
        ALARM_RE.matchEntire(input)?.let { m ->
            val hour = m.groupValues[1].toIntOrNull() ?: return@let
            val min = m.groupValues[2].toIntOrNull() ?: 0
            if (hour in 0..23 && min in 0..59) {
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, min)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (intent.resolveActivity(ctx.packageManager) != null) {
                    ctx.startActivity(intent)
                    val hhmm = String.format(Locale.getDefault(), "%02d:%02d", hour, min)
                    return RouteResult.Handled(
                        "Đã mở đặt báo thức $hhmm.",
                        AgentActionCard("alarm", "Báo thức $hhmm", "Ứng dụng Đồng hồ")
                    )
                }
            }
        }

        runNhacQuanCommand(ctx, input)?.let { return it }
        NQ_EQ_RE.matchEntire(input)?.let { m ->
            if (normalize(input).contains("nhac quan") || YueEcosystemBridge.isNhacQuanBridgeReady(ctx)) {
                val cmd = m.groupValues[1].trim()
                val out = YueEcosystemBridge.setAudioEffect(ctx, if (normalize(input).startsWith("tat ")) "tat $cmd" else cmd)
                return RouteResult.Handled(out.message, out.card)
            }
        }
        NQ_EQ_SIMPLE_RE.matchEntire(input)?.let { m ->
            if (normalize(input).contains("nhac quan") || YueEcosystemBridge.isNhacQuanBridgeReady(ctx)) {
                val out = YueEcosystemBridge.setAudioEffect(ctx, m.groupValues[1].trim())
                return RouteResult.Handled(out.message, out.card)
            }
        }
        NQ_VAULT_RE.matchEntire(input)?.let { m ->
            val songQ = m.groupValues[1].trim()
            val srcRaw = normalize(m.groupValues[2])
            val src = when {
                srcRaw.contains("telegram") || srcRaw == "tg" -> "telegram"
                srcRaw.contains("may") -> "local"
                else -> "drive"
            }
            val shuf = normalize(input).contains("ngau nhien")
            val out = YueEcosystemBridge.playVault(ctx, src, songQ, shuffle = shuf, autoPlay = true)
            val startedAudio = out.ok && out.rawJson.optBoolean("autoPlayed", false)
            return RouteResult.Handled(out.message, out.card, suppressTts = startedAudio)
        }
        NQ_CREATE_PLAYLIST_RE.matchEntire(input)?.let { m ->
            val rawTail = m.groupValues[1].trim()
            val normTail = normalize(rawTail)
            if (!normTail.contains("chieu am") && !normTail.contains("chieu anh") && !normTail.contains("youtube") &&
                (normTail.contains("nhac quan") || YueEcosystemBridge.isNhacQuanBridgeReady(ctx))
            ) {
                val cleanTopic = rawTail
                    .replace(Regex("(?i)\\b(?:bên|trên|trong|ở|của)\\s+(?:nhạc quán|nhac quan)\\b"), "")
                    .trim()
                val promptTriAm = if (cleanTopic.isBlank()) "Tạo playlist nhạc Cổ Phong chọn lọc" else "Tạo playlist $cleanTopic"
                val out = YueEcosystemBridge.askTriAm(ctx, promptTriAm, autoPlay = true, savePlaylist = true)
                return RouteResult.Handled(out.message, out.card, suppressTts = out.startsMusic)
            }
        }
        NQ_NAV_RE.matchEntire(input)?.let { m ->
            val target = m.groupValues[1].trim()
            val mentionsNq = normalize(input).contains("nhac quan")
            if (mentionsNq || YueEcosystemBridge.isNhacQuanBridgeReady(ctx)) {
                val out = YueEcosystemBridge.openNhacQuanScreen(ctx, target)
                return RouteResult.Handled(out.message, out.card)
            }
        }
        NQ_CHIEU_AM_RE.matchEntire(input)?.let { m ->
            val q = m.groupValues[1]
                .replace(Regex("(?i)\\b(?:trên|bên|trong|của)\\s+(?:nhạc quán|nhac quan)\\b"), "")
                .trim()
            if (q.isNotEmpty()) {
                val normIn = normalize(input)
                val wantsVideo = normIn.startsWith("xem ") || normIn.contains(" mv") || normIn.contains("video ")
                val out = YueEcosystemBridge.searchAndPlayChieuAm(ctx, q, autoPlay = true, videoMode = wantsVideo)
                return RouteResult.Handled(out.message, out.card, suppressTts = out.startsMusic)
            }
        }
        NQ_BROWSE_RE.matchEntire(input)?.let { m ->
            val sec = m.groupValues[1].trim()
            val q = m.groupValues[2].trim()
            val normIn = normalize(input)
            val autoPlay = normIn.startsWith("phat ") || normIn.startsWith("nghe ")
            val out = YueEcosystemBridge.browseNhacQuan(ctx, sec, q, autoPlay = autoPlay)
            return RouteResult.Handled(out.message, out.card, suppressTts = out.startsMusic && autoPlay)
        }
        NQ_CONNECT_RE.matchEntire(input)?.let {
            val out = YueEcosystemBridge.getStatus(ctx)
            if (out.ok) return RouteResult.Handled("Đã kết nối Tịch Phong Nhạc Quán. ${out.message}", out.card)
            return RouteResult.Handled(out.message, out.card)
        }
        NQ_STATUS_RE.matchEntire(input)?.let {
            val out = YueEcosystemBridge.getStatus(ctx)
            return RouteResult.Handled(out.message, out.card)
        }
        NQ_CTRL_RE.matchEntire(input)?.let {
            val mentionsNq = normalize(input).contains("nhac quan")
            if (mentionsNq || YueEcosystemBridge.isNhacQuanBridgeReady(ctx)) {
                val norm = normalize(input)
                val cmd = when {
                    norm.contains("dung") || norm.contains("pause") -> "pause"
                    norm.contains("qua bai") || norm.contains("next") || norm.contains("bai tiep") -> "next"
                    norm.contains("bai truoc") || norm.contains("previous") -> "prev"
                    norm.contains("ngau nhien") -> "shuffle"
                    norm.contains("tat lap") -> "repeat_off"
                    norm.contains("lap lai 1") || norm.contains("lap lai mot") -> "repeat_one"
                    norm.contains("lap lai") -> "repeat_all"
                    else -> "play"
                }
                val out = YueEcosystemBridge.controlPlayback(ctx, cmd)
                val resumesMusic = out.startsMusic && cmd in setOf("play", "toggle", "next", "prev", "shuffle")
                return RouteResult.Handled(out.message, out.card, suppressTts = resumesMusic)
            }
        }
        NQ_PLAY_RE.matchEntire(input)?.let { m ->
            val songQuery = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
            if (songQuery.isNotEmpty()) {
                val normQ = normalize(songQuery)
                val out = if (normQ == "ngau nhien" || normQ == "nhac ngau nhien" || normQ == "1 bai ngau nhien") {
                    YueEcosystemBridge.controlPlayback(ctx, "shuffle")
                } else if (normQ in setOf("moi nhat", "bai moi nhat", "moi ra", "moi phat hanh", "vua ra", "moi dang")) {
                    YueEcosystemBridge.playNewestSongs(ctx, autoPlay = true)
                } else if (YueMusicRouting.wantsChieuAm(input)) {
                    YueEcosystemBridge.searchAndPlayChieuAm(ctx, songQuery, autoPlay = true, videoMode = YueMusicRouting.wantsVideo(input))
                } else {
                    YueEcosystemBridge.playSong(ctx, songQuery)
                }
                return RouteResult.Handled(out.message, out.card, suppressTts = out.startsMusic)
            }
        }
        NQ_TRIAM_RE.matchEntire(input)?.let { m ->
            val triPrompt = m.groupValues[1].trim()
            val normP = normalize(triPrompt)
            val mentionsTriAm = normalize(input).contains("tri am") || normP.contains("playlist") || normP.contains("tuyen tap") || normP.contains("danh sach") || normP.contains("goi y") || normP.contains("ke ")
            val savePl = normP.contains("luu") || normP.contains("tao ") || normP.contains("lap ") || normP.contains("soan ")
            val isQuickPlay = Regex("^(?:mo|phat|bat|nghe)\\s+(?:1\\s+|mot\\s+)?(?:bai\\s+)?(.+)$").matchEntire(normP)
            val out = if (isQuickPlay != null && !mentionsTriAm) {
                val songName = triPrompt.replace(Regex("(?i)^(?:mở|phát|bật|nghe)\\s+(?:1\\s+|một\\s+)?(?:bài\\s+|ca khúc\\s+)?"), "").trim()
                if (songName.isBlank() || normalize(songName) in setOf("nhac", "nhac hay", "1 bai", "mot bai", "ngau nhien")) {
                    YueEcosystemBridge.controlPlayback(ctx, "shuffle")
                } else {
                    YueEcosystemBridge.playSong(ctx, songName)
                }
            } else {
                YueEcosystemBridge.askTriAm(ctx, triPrompt, autoPlay = true, savePlaylist = savePl)
            }
            return RouteResult.Handled(out.message, out.card, suppressTts = out.startsMusic)
        }
        if (NQ_FAV_RE.matches(input)) {
            val out = YueEcosystemBridge.setFavorite(ctx, normalize(input).startsWith("bo ").not())
            val isPlaying = out.rawJson.optBoolean("playing", false)
            return RouteResult.Handled(out.message, out.card, suppressTts = isPlaying)
        }
        NQ_SEEK_RE.matchEntire(input)?.let { m ->
            val dir = normalize(m.groupValues[1])
            val amount = m.groupValues[2].toIntOrNull() ?: 15
            val unit = normalize(m.groupValues[3])
            val secs = if (unit.startsWith("p") || unit.startsWith("m")) amount * 60 else amount
            val isBack = dir.contains("lui") || dir.contains("tro lai") || dir == "back"
            val signedMs = (if (isBack) -secs else secs) * 1000L
            val out = YueEcosystemBridge.seekPlayback(ctx, signedMs)
            return RouteResult.Handled(out.message, out.card, suppressTts = out.startsMusic)
        }
        NQ_SLEEP_RE.matchEntire(input)?.let { m ->
            val isCancel = m.groupValues[1].isNotBlank()
            val mins = (m.groupValues[2].ifBlank { m.groupValues[3] }).toIntOrNull() ?: 0
            val out = YueEcosystemBridge.setSleepTimer(ctx, mins, cancel = isCancel || mins <= 0)
            val isPlaying = out.rawJson.optBoolean("playing", false)
            return RouteResult.Handled(out.message, out.card, suppressTts = isPlaying)
        }
        NQ_QUEUE_RE.matchEntire(input)?.let { m ->
            val idx = m.groupValues[1].toIntOrNull() ?: -1
            val out = YueEcosystemBridge.manageQueue(ctx, idx)
            val isPlaying = idx > 0 && out.startsMusic
            return RouteResult.Handled(out.message, out.card, suppressTts = isPlaying)
        }
        NQ_RITUAL_RE.matchEntire(input)?.let { m ->
            val mode = normalize(m.groupValues[1])
            val isSleep = mode.contains("ngu") || mode.contains("sleep")
            val isFocus = mode.contains("tap trung") || mode.contains("focus")
            val eqName = when {
                isSleep -> "NightMode"
                isFocus -> "Guqin"
                else -> "Zen"
            }
            val eqOut = YueEcosystemBridge.setAudioEffect(ctx, eqName)
            val musicOut = if (isSleep) {
                YueEcosystemBridge.askTriAm(ctx, "Tạo playlist Cổ Phong nhẹ nhàng dễ ngủ", autoPlay = true, savePlaylist = false)
            } else {
                YueEcosystemBridge.askTriAm(ctx, "Tạo playlist Cổ Phong tĩnh tâm tập trung", autoPlay = true, savePlaylist = false)
            }
            val cards = buildList {
                eqOut.card?.let { add(it) }
                musicOut.card?.let { add(it) }
                if (isSleep) {
                    val sleepOut = YueEcosystemBridge.setSleepTimer(ctx, 30, cancel = false)
                    sleepOut.card?.let { add(it) }
                }
            }
            val summary = buildString {
                append(eqOut.message)
                append('\n').append(musicOut.message)
                if (isSleep) append("\nĐã đặt hẹn giờ tắt nhạc sau 30 phút.")
            }
            return RouteResult.Handled(
                replyText = summary,
                card = cards.firstOrNull(),
                suppressTts = musicOut.startsMusic,
                extraCards = if (cards.size > 1) cards.drop(1) else emptyList()
            )
        }

        FLASHLIGHT_RE.matchEntire(input)?.let { m ->
            val verb = normalize(m.groupValues[1])
            val enable = verb.startsWith("bat") || verb.startsWith("mo") || verb == "turn on"
            return toggleFlashlight(ctx, enable)
        }
        if (SHOW_ALARMS_RE.matches(input)) {
            val wantTimers = normalize(input).let { it.contains("hen gio") || it.contains("timer") }
            val action = if (wantTimers) AlarmClock.ACTION_SHOW_TIMERS else AlarmClock.ACTION_SHOW_ALARMS
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (startSafe(ctx, intent)) {
                val label = if (wantTimers) "hẹn giờ" else "báo thức"
                return RouteResult.Handled(
                    "Đã mở danh sách $label.",
                    AgentActionCard("alarm", "Danh sách $label", "Ứng dụng Đồng hồ")
                )
            }
        }
        parseVolumeCommand(normalize(input))?.let { cmd ->
            return applyVolumeCommand(ctx, cmd)
        }
        parseSystemMediaKey(normalize(input))?.let { (keyCode, label) ->
            return sendSystemMediaKey(ctx, keyCode, label)
        }
        if (CAMERA_RE.matches(input)) {
            val isVideo = normalize(input).contains("video") || normalize(input).contains("phim")
            return executeDeviceAction(ctx, if (isVideo) "video_camera" else "camera", "")
        }
        MAPS_RE.matchEntire(input)?.let { m ->
            return executeDeviceAction(ctx, "maps", m.groupValues[1].trim())
        }
        PLAY_MUSIC_RE.matchEntire(input)?.let { m ->
            return executeDeviceAction(ctx, "play_music", m.groupValues[1].trim())
        }
        CALENDAR_RE.matchEntire(input)?.let { m ->
            return executeDeviceAction(ctx, "calendar", m.groupValues[1].trim())
        }

        DIAL_RE.matchEntire(input)?.let { m ->
            val number = m.groupValues[1].trim()
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            return RouteResult.Handled(
                "Đã mở trình quay số với số $number.",
                AgentActionCard("dial", "Quay số $number", "Nhấn Gọi để xác nhận")
            )
        }

        SMS_RE.matchEntire(input)?.let { m ->
            val number = m.groupValues[1].trim()
            val body = m.groupValues[2].trim()
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
                if (body.isNotEmpty()) putExtra("sms_body", body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(ctx.packageManager) != null) {
                ctx.startActivity(intent)
                return RouteResult.Handled(
                    "Đã mở ứng dụng tin nhắn tới số $number.",
                    AgentActionCard("sms", "Nhắn tin tới $number", body.ifBlank { "Soạn tin nhắn SMS" })
                )
            }
        }

        HANDOFF_RE.matchEntire(input)?.let { m ->
            val targetName = m.groupValues[1].lowercase(Locale.ROOT)
            val subQuery = m.groupValues[2].trim()
            val assistants = YueDeviceAssistants.discoverAssistants(ctx)
            val match = assistants.firstOrNull {
                val l = it.label.lowercase(Locale.ROOT)
                val p = it.packageName.lowercase(Locale.ROOT)
                l.contains(targetName) || p.contains(targetName) ||
                    (targetName == "yoyo" && p.contains("magicvoice"))
            }
            if (targetName == "yoyo" && subQuery.isNotEmpty()) {
                val offlineZh = YueDeviceAssistants.translateForYoyoOffline(subQuery, ctx)
                if (offlineZh != null && match != null) {
                    YueDeviceAssistants.handoffToAssistant(ctx, match, offlineZh.chineseCommand)
                    return RouteResult.Handled(
                        "Đã dịch sang tiếng Trung cho YOYO & chép vào Clipboard: \"${offlineZh.chineseCommand}\" (${offlineZh.hintVi}). Đã mở ${match.label}, anh chỉ cần dán hoặc nói trực tiếp.",
                        AgentActionCard("assistant", "YOYO: ${offlineZh.chineseCommand}", offlineZh.hintVi, actionPackage = match.packageName)
                    )
                }
                // Let remote LLM translate freeform Vietnamese -> Simplified Chinese & invoke handoff_assistant
                return RouteResult.NotHandled
            }
            if (match != null && YueDeviceAssistants.handoffToAssistant(ctx, match, subQuery)) {
                return RouteResult.Handled(
                    "Đã chuyển yêu cầu sang ${match.label} (và đã sao chép sẵn vào Clipboard).",
                    AgentActionCard("assistant", match.label, subQuery.ifBlank { match.packageName }, actionPackage = match.packageName)
                )
            }
        }

        SEARCH_WEB_RE.matchEntire(input)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotEmpty()) {
                val url = "https://www.google.com/search?q=${Uri.encode(q)}"
                ctx.startActivity(
                    Intent(ctx, YueBrowserActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = Uri.parse(url)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
                return RouteResult.Handled(
                    "Đã mở tìm kiếm \"$q\" trên trình duyệt Yue.",
                    AgentActionCard("web", q, "Tìm kiếm trên Yue Browser", actionUrl = url)
                )
            }
        }

        tryHandleTppiLocal(ctx, input)?.let { return it }

        val isQuestion = QUESTION_CUE_RE.containsMatchIn(input)
        if (!isQuestion) {
            OPEN_SETTING_PREFIX_RE.matchEntire(input)?.let { m ->
                val normTarget = normalize(m.groupValues[1])
                val settingMatch = findSystemSetting(normTarget)
                if (settingMatch != null) {
                    return launchSystemSetting(ctx, settingMatch)
                }
            }

            OPEN_APP_RE.matchEntire(input)?.let { m ->
                val targetRaw = m.groupValues[1].trim()
                val targetNorm = normalize(targetRaw)
                if (targetNorm == "yue" || targetNorm == "trinh duyet" || targetNorm == "trinh duyet yue") {
                    val intent = Intent(ctx, YueBrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(intent)
                    return RouteResult.Handled("Đã mở trình duyệt Yue.", AgentActionCard("app", "Yue Browser", "Trình duyệt web"))
                }
                val matched = findLauncherApp(ctx, targetNorm)
                if (matched != null) {
                    val launch = ctx.packageManager.getLaunchIntentForPackage(matched.first)
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        ctx.startActivity(launch)
                        return RouteResult.Handled(
                            "Đã mở ${matched.second}.",
                            AgentActionCard("app", matched.second, matched.first, actionPackage = matched.first)
                        )
                    }
                }
            }
        }

        return RouteResult.NotHandled
    }

    /** Executes safe system settings panels or device actions (shared by 0-token router & LLM tools). */
    fun executeDeviceAction(ctx: Context, rawAction: String, rawTarget: String): RouteResult {
        val actionNorm = normalize(rawAction)
        val target = rawTarget.trim()
        val targetNorm = normalize(target)

        findSystemSetting(actionNorm)?.let { return launchSystemSetting(ctx, it) }
        if (actionNorm == "setting" || actionNorm == "settings" || actionNorm == "cai dat") {
            val found = findSystemSetting(targetNorm)
            return launchSystemSetting(ctx, found ?: SYSTEM_SETTINGS.last())
        }

        return when (actionNorm) {
            "camera", "may anh", "chup anh" -> {
                val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (startSafe(ctx, intent)) {
                    RouteResult.Handled("Đã mở Camera.", AgentActionCard("app", "Camera", "Chụp ảnh"))
                } else RouteResult.NotHandled
            }
            "video_camera", "quay video" -> {
                val intent = Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (startSafe(ctx, intent)) {
                    RouteResult.Handled("Đã mở chế độ Quay video.", AgentActionCard("app", "Camera", "Quay video"))
                } else RouteResult.NotHandled
            }
            "maps", "map", "directions", "ban do", "chi duong" -> {
                val q = target.ifBlank { "gần đây" }
                val geoUrl = "geo:0,0?q=${Uri.encode(q)}"
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(geoUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (startSafe(ctx, intent)) {
                    RouteResult.Handled("Đã mở Bản đồ chỉ đường tới $q.", AgentActionCard("web", "Chỉ đường: $q", "Bản đồ / Maps", actionUrl = geoUrl))
                } else {
                    val webMaps = "https://maps.google.com/?q=${Uri.encode(q)}"
                    ctx.startActivity(Intent(ctx, YueBrowserActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = Uri.parse(webMaps)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                    RouteResult.Handled("Đã mở Google Maps trên trình duyệt Yue.", AgentActionCard("web", "Bản đồ: $q", webMaps, actionUrl = webMaps))
                }
            }
            "calendar", "lich", "su kien" -> {
                val title = target.ifBlank { "Sự kiện mới" }
                val intent = Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    putExtra(CalendarContract.Events.TITLE, title)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (startSafe(ctx, intent)) {
                    RouteResult.Handled("Đã mở tạo lịch: \"$title\".", AgentActionCard("app", title, "Ứng dụng Lịch"))
                } else RouteResult.NotHandled
            }
            "play_music", "music", "phat nhac" -> {
                val q = target.ifBlank { "nhạc" }
                if (target.isNotBlank() && YueEcosystemBridge.isNhacQuanBridgeReady(ctx)) {
                    val out = YueEcosystemBridge.playSong(ctx, target)
                    return RouteResult.Handled(out.message, out.card, suppressTts = out.startsMusic)
                }
                val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                    putExtra(SearchManager.QUERY, q)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (startSafe(ctx, intent)) {
                    RouteResult.Handled("Đã gửi yêu cầu phát \"$q\" sang ứng dụng nhạc.", AgentActionCard("app", "Phát: $q", "Trình phát nhạc"))
                } else RouteResult.NotHandled
            }
            "email", "mail" -> {
                val mailUri = Uri.parse("mailto:${Uri.encode(target)}")
                val intent = Intent(Intent.ACTION_SENDTO, mailUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (startSafe(ctx, intent)) {
                    RouteResult.Handled("Đã mở trình soạn Email.", AgentActionCard("app", "Email", target.ifBlank { "Soạn thư mới" }))
                } else RouteResult.NotHandled
            }
            "media_pause" -> sendSystemMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE, "tạm dừng nhạc")
            "media_play" -> sendSystemMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY, "tiếp tục nhạc")
            "media_next" -> sendSystemMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_NEXT, "chuyển bài tiếp theo")
            "media_prev" -> sendSystemMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS, "quay lại bài trước")
            "play_store", "store" -> {
                val q = target.ifBlank { "Yue Browser" }
                val marketUri = "market://search?q=${Uri.encode(q)}"
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(marketUri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (startSafe(ctx, intent)) {
                    RouteResult.Handled("Đã mở CH Play tìm \"$q\".", AgentActionCard("app", "CH Play: $q", "Cửa hàng ứng dụng", actionUrl = marketUri))
                } else RouteResult.NotHandled
            }
            else -> RouteResult.NotHandled
        }
    }

    private fun findSystemSetting(normTarget: String): SystemSettingEntry? {
        if (normTarget.isEmpty()) return null
        return SYSTEM_SETTINGS.firstOrNull { entry ->
            entry.aliases.any { a -> normTarget == a || (a.length >= 3 && normTarget.contains(a)) }
        }
    }

    private fun launchSystemSetting(ctx: Context, entry: SystemSettingEntry): RouteResult {
        val panel = entry.panelAction
        if (panel != null && Build.VERSION.SDK_INT >= 29) {
            val panelIntent = Intent(panel).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (startSafe(ctx, panelIntent)) {
                return RouteResult.Handled(
                    "Đã mở bảng điều khiển ${entry.labelVi}.",
                    AgentActionCard("app", entry.labelVi, "Bảng gạt nhanh hệ thống")
                )
            }
        }
        val actIntent = Intent(entry.settingsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!startSafe(ctx, actIntent)) {
            startSafe(ctx, Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return RouteResult.Handled(
            "Đã mở cài đặt ${entry.labelVi}.",
            AgentActionCard("app", entry.labelVi, "Cài đặt hệ thống")
        )
    }

    private fun toggleFlashlight(ctx: Context, enable: Boolean): RouteResult {
        return runCatching {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return RouteResult.NotHandled
            val camId = cm.cameraIdList.firstOrNull { id ->
                val ch = cm.getCameraCharacteristics(id)
                ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return RouteResult.NotHandled
            cm.setTorchMode(camId, enable)
            val state = if (enable) "bật" else "tắt"
            RouteResult.Handled(
                "Đã $state đèn pin.",
                AgentActionCard("setting", "Đèn pin", if (enable) "Đang bật" else "Đã tắt")
            )
        }.getOrElse {
            RouteResult.NotHandled
        }
    }

    private fun applyVolumeCommand(ctx: Context, cmd: VolumeCommand): RouteResult {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return RouteResult.NotHandled
        val flags = AudioManager.FLAG_SHOW_UI
        return runCatching {
            val msg = when (cmd.op) {
                VolumeOp.UP -> {
                    am.adjustStreamVolume(cmd.stream, AudioManager.ADJUST_RAISE, flags)
                    "Đã tăng âm lượng ${cmd.streamLabel.lowercase(Locale.ROOT)}."
                }
                VolumeOp.DOWN -> {
                    am.adjustStreamVolume(cmd.stream, AudioManager.ADJUST_LOWER, flags)
                    "Đã giảm âm lượng ${cmd.streamLabel.lowercase(Locale.ROOT)}."
                }
                VolumeOp.MUTE -> {
                    if (Build.VERSION.SDK_INT >= 23) {
                        am.adjustStreamVolume(cmd.stream, AudioManager.ADJUST_MUTE, flags)
                    } else {
                        am.setStreamVolume(cmd.stream, 0, flags)
                    }
                    "Đã tắt tiếng ${cmd.streamLabel.lowercase(Locale.ROOT)}."
                }
                VolumeOp.UNMUTE -> {
                    if (Build.VERSION.SDK_INT >= 23) {
                        am.adjustStreamVolume(cmd.stream, AudioManager.ADJUST_UNMUTE, flags)
                    }
                    "Đã mở tiếng ${cmd.streamLabel.lowercase(Locale.ROOT)}."
                }
                VolumeOp.SET_PERCENT -> {
                    val maxVol = am.getStreamMaxVolume(cmd.stream).coerceAtLeast(1)
                    val target = ((cmd.percent / 100.0) * maxVol).toInt().coerceIn(0, maxVol)
                    am.setStreamVolume(cmd.stream, target, flags)
                    "Đã đặt âm lượng ${cmd.streamLabel.lowercase(Locale.ROOT)} ở mức ${cmd.percent}%."
                }
            }
            RouteResult.Handled(msg, AgentActionCard("setting", "Âm lượng: ${cmd.streamLabel}", msg))
        }.getOrElse {
            RouteResult.NotHandled
        }
    }

    internal fun parseVietnameseDurationSeconds(norm: String): Pair<Int, String>? {
        val clean = norm.replace(Regex("[.!?]+$"), "").trim()
        val isTimerCue = clean.contains("hen gio") || clean.contains("dem nguoc") || clean.endsWith("nua")
        if (!isTimerCue) return null
        if (clean.contains("nua tieng") || clean.contains("nua gio")) {
            return 1800 to "30 phút"
        }
        val halfHourMatch = Regex("(\\d{1,2})\\s*(?:tieng|gio)\\s*ruoi").find(clean)
        if (halfHourMatch != null) {
            val h = halfHourMatch.groupValues[1].toIntOrNull() ?: return null
            val secs = h * 3600 + 1800
            if (secs in 1..86400) return secs to "$h giờ 30 phút"
        }
        val hmMatch = Regex("(\\d{1,2})\\s*(?:tieng|gio|h)\\s*(\\d{1,2})\\s*(?:phut|p|m)?").find(clean)
        if (hmMatch != null) {
            val h = hmMatch.groupValues[1].toIntOrNull() ?: return null
            val m = hmMatch.groupValues[2].toIntOrNull() ?: return null
            if (m in 0..59) {
                val secs = h * 3600 + m * 60
                if (secs in 1..86400) return secs to (if (m > 0) "$h giờ $m phút" else "$h giờ")
            }
        }
        val singleMatch = Regex("(\\d{1,4})\\s*(tieng|gio|phut|giay)").find(clean) ?: return null
        val v = singleMatch.groupValues[1].toIntOrNull() ?: return null
        val unit = singleMatch.groupValues[2]
        val (secs, label) = when (unit) {
            "tieng", "gio" -> v * 3600 to "$v giờ"
            "phut" -> v * 60 to "$v phút"
            else -> v to "$v giây"
        }
        return if (secs in 1..86400) secs to label else null
    }

    internal fun parseVietnameseAlarmTime(norm: String): Pair<Int, Int>? {
        val clean = norm.replace(Regex("[.!?]+$"), "").trim()
        if (!clean.contains("bao thuc") && !clean.contains("danh thuc") && !clean.contains("goi day")) return null
        var hour: Int
        var min: Int
        val kemMatch = Regex("(\\d{1,2})\\s*(?:gio|h|:)\\s*kem\\s*(\\d{1,2})").find(clean)
        val ruoiMatch = Regex("(\\d{1,2})\\s*(?:gio|h)?\\s*ruoi").find(clean)
        val hmMatch = Regex("(\\d{1,2})\\s*(?:[:hg]|gio)\\s*(\\d{1,2})?").find(clean)
        when {
            kemMatch != null -> {
                val rawH = kemMatch.groupValues[1].toIntOrNull() ?: return null
                val minus = kemMatch.groupValues[2].toIntOrNull() ?: return null
                if (minus !in 1..59 || rawH !in 0..24) return null
                hour = (rawH + 23) % 24
                min = 60 - minus
            }
            ruoiMatch != null -> {
                hour = ruoiMatch.groupValues[1].toIntOrNull() ?: return null
                min = 30
            }
            hmMatch != null -> {
                hour = hmMatch.groupValues[1].toIntOrNull() ?: return null
                min = hmMatch.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            }
            else -> return null
        }
        if (hour !in 0..23 || min !in 0..59) return null
        val isPm = clean.contains("chieu") || clean.contains("toi") || clean.contains("dem")
        val isAm = clean.contains("sang")
        when {
            isPm && hour in 1..11 -> hour += 12
            isAm && hour == 12 -> hour = 0
        }
        return hour to min
    }

    internal fun parseSystemMediaKey(norm: String): Pair<Int, String>? {
        val clean = norm.replace(Regex("[.!?]+$"), "").trim()
        if (!SYSTEM_MEDIA_KEY_RE.matches(clean)) return null
        return when {
            clean.contains("pause") || clean.contains("dung") -> KeyEvent.KEYCODE_MEDIA_PAUSE to "tạm dừng nhạc"
            clean.contains("next") || clean.contains("qua bai") || clean.contains("bai tiep") -> KeyEvent.KEYCODE_MEDIA_NEXT to "chuyển bài tiếp theo"
            clean.contains("prev") || clean.contains("bai truoc") -> KeyEvent.KEYCODE_MEDIA_PREVIOUS to "quay lại bài trước"
            else -> KeyEvent.KEYCODE_MEDIA_PLAY to "tiếp tục nhạc"
        }
    }

    private fun sendSystemMediaKey(ctx: Context, keyCode: Int, labelVi: String): RouteResult {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return RouteResult.NotHandled
        return runCatching {
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            RouteResult.Handled(
                "Đã gửi lệnh $labelVi.",
                AgentActionCard("media", "Điều khiển media", labelVi),
                suppressTts = keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
            )
        }.getOrElse {
            RouteResult.NotHandled
        }
    }

    private fun handleMacroCommand(ctx: Context, input: String, pageUrl: String, pageTitle: String): RouteResult.Handled? {
        val cmd = YueAgentMacros.parseCommand(input) ?: return null
        return when (cmd) {
            is YueAgentMacros.MacroCommand.Create -> {
                val created = YueAgentMacros.saveCustom(ctx, cmd.name, cmd.steps)
                val stepList = created.steps.joinToString(" -> ")
                RouteResult.Handled(
                    "Đã lưu macro \"${created.name}\": $stepList. Khi cần, chỉ cần nói \"chạy macro ${created.name}\".",
                    AgentActionCard("setting", "Macro: ${created.name}", stepList)
                )
            }
            is YueAgentMacros.MacroCommand.Delete -> {
                val ok = YueAgentMacros.deleteCustom(ctx, cmd.name)
                if (ok) {
                    RouteResult.Handled("Đã xóa macro \"${cmd.name}\".")
                } else {
                    RouteResult.Handled("Không tìm thấy macro tự tạo tên \"${cmd.name}\" (macro mặc định không xóa được).")
                }
            }
            YueAgentMacros.MacroCommand.ListAll -> {
                val all = YueAgentMacros.listAll(ctx)
                val text = all.joinToString("\n") { m ->
                    val tag = if (m.builtin) " (mặc định)" else ""
                    "- ${m.name}$tag: ${m.steps.joinToString(", ")}"
                }
                RouteResult.Handled(
                    "Danh sách macro hiện có:\n$text",
                    AgentActionCard("setting", "Macro (${all.size})", "Nói \"chạy macro <tên>\" để dùng")
                )
            }
            is YueAgentMacros.MacroCommand.Run -> {
                val macro = YueAgentMacros.find(ctx, cmd.name) ?: return RouteResult.Handled(
                    "Chưa có macro \"${cmd.name}\". Nói \"xem macro\" để xem danh sách hoặc \"tạo macro ${cmd.name}: bước 1, bước 2\"."
                )
                val results = ArrayList<RouteResult.Handled>(macro.steps.size)
                for (step in macro.steps) {
                    val res = tryHandleSingle(ctx, step, pageUrl, pageTitle)
                    if (res is RouteResult.Handled) results.add(res)
                }
                if (results.isEmpty()) {
                    return RouteResult.Handled("Macro \"${macro.name}\" chưa có bước nào chạy được trên máy này.")
                }
                val mergedReply = "Đã chạy macro \"${macro.name}\":\n" + results.joinToString("\n") { "- ${it.replyText}" }
                val mergedCards = results.flatMap { it.allCards() }
                RouteResult.Handled(
                    replyText = mergedReply,
                    card = mergedCards.firstOrNull(),
                    suppressTts = results.any { it.suppressTts },
                    extraCards = if (mergedCards.size > 1) mergedCards.drop(1) else emptyList()
                )
            }
        }
    }

    private fun startSafe(ctx: Context, intent: Intent): Boolean = runCatching {
        if (intent.resolveActivity(ctx.packageManager) != null) {
            ctx.startActivity(intent)
            true
        } else {
            false
        }
    }.getOrDefault(false)

    private fun findLauncherApp(ctx: Context, targetNorm: String): Pair<String, String>? {
        val pm = ctx.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }
        val aliasKeys = APP_ALIASES.firstOrNull { it.startsWith("$targetNorm|") }?.substringAfter('|')?.split(',').orEmpty()
        var bestAlias: Pair<String, String>? = null
        var bestContains: Pair<String, String>? = null
        for (ri in apps) {
            val pkg = ri.activityInfo?.packageName ?: continue
            val label = ri.loadLabel(pm).toString()
            val norm = normalize(label)
            if (norm == targetNorm) return pkg to label
            if (bestAlias == null && aliasKeys.isNotEmpty()) {
                val pkgLower = pkg.lowercase(Locale.ROOT)
                if (aliasKeys.any { a -> pkgLower == a.lowercase(Locale.ROOT) || norm == a || (a.length >= 4 && norm.contains(a)) }) {
                    bestAlias = pkg to label
                }
            }
            if (bestContains == null && targetNorm.length >= 3 && norm.contains(targetNorm)) {
                bestContains = pkg to label
            }
        }
        return bestAlias ?: bestContains
    }

    private val TPPI_ANALYSIS_RE = Regex("\\b(tai sao|vi sao|co nen|nhu the nao|giai thich|phan tich|so sanh|nen dung|nen sac|cach|meo|loi khuyen|tu van|chu ky nao|hay bi|nguyen nhan|huong dan|kiem tra giup)\\b")
    private val TPPI_OPEN_RE = Regex("^(?:mo|vao|chay|open)\\s+(?:app\\s+|ung dung\\s+)?(?:tppi|tp\\s*power\\s*intelligence|power\\s*intelligence|ung dung\\s+pin)$")
    private val TPPI_COOLING_RE = Regex("^(?:lam mat|ha nhiet|giam nhiet|toi uu nhiet|don (?:app )?chay (?:nen|ngam)|quet lam mat)(?:\\s+(?:may|pin|dien thoai|di|giup|dum|gium|ngay))?$")
    private val TPPI_LIMIT_RE = Regex("^(?:dat|chinh|set|gioi han)\\s*(?:gioi han\\s*)?sac\\s*(?:den|toi|o|muc)?\\s*(\\d{2,3})\\s*%?$")
    private val TPPI_SMART_CHARGE_RE = Regex("^(bat|tat)\\s+sac\\s+thong\\s+minh(?:\\s+(?:di|giup|nha|nhe|ngay))?$")
    private val TPPI_BYPASS_RE = Regex("^(bat|tat)\\s+(?:(?:sac\\s+)?bypass(?:\\s+charging)?|tach\\s+nguon(?:\\s+sac)?)(?:\\s+(?:di|giup|nha|nhe|ngay))?$")
    private val TPPI_TURBO_RE = Regex("^(bat|tat)\\s+(?:sac\\s+(?:sieu\\s+)?nhanh(?:\\s+turbo)?|charge\\s+turbo|turbo\\s+sac)(?:\\s+(?:di|giup|nha|nhe|ngay))?$")
    private val TPPI_OVERNIGHT_RE = Regex("^(bat|tat)\\s+bao\\s+ve\\s+(?:sac\\s+)?qua\\s+dem(?:\\s+(?:di|giup|nha|nhe|ngay))?$")
    private val TPPI_CUTOFF_RE = Regex("^(bat|tat)\\s+ngat\\s+sac(?:\\s+phan\\s+cung)?(?:\\s+(?:di|giup|nha|nhe|ngay))?$")
    private val TPPI_SNAPSHOT_RE = Regex("^(?:(?:kiem tra|xem|check|cho xem|cho biet)\\s+)?(?:tinh trang pin|trang thai pin|pin hien tai|xem pin)(?:\\s+(?:roi|vay|nha|nhe|khong|chua))?[?.!]*$")
    private val TPPI_STATUS_RE = Regex("^(?:(?:kiem tra|xem|check|cho xem|cho biet)\\s+)?(?:(?:con\\s+)?may\\s*(?:%|phan tram)\\s*pin|pin\\s+(?:con\\s+)?(?:bao nhieu|may)\\s*(?:%|phan tram)|phan tram pin|muc pin|xem pin)(?:\\s+(?:roi|vay|nha|nhe|khong|chua))?[?.!]*$")
    private val TPPI_TEMP_RE = Regex("^(?:(?:kiem tra|xem|check|cho xem|cho biet)\\s+)?(?:nhiet do(?:\\s+pin|\\s+may)?(?:\\s+(?:bao nhieu|may do|hien tai|luc nay))?|may\\s+(?:co\\s+)?nong\\s+(?:bao\\s+nhieu|khong)|pin\\s+(?:co\\s+)?nong\\s+(?:bao\\s+nhieu|khong))(?:\\s+(?:roi|vay|c|do c|a))?[?.!]*$")
    private val TPPI_HEALTH_RE = Regex("^(?:(?:kiem tra|xem|check|cho xem|cho biet)\\s+)?(?:suc khoe pin|soh(?:\\s+pin)?|do chai pin|chai pin bao nhieu|dung luong thuc(?:\\s+pin)?|chu ky sac(?:\\s+pin)?)(?:\\s+(?:roi|vay|hien tai))?[?.!]*$")
    private val TPPI_PRED_RE = Regex("^(?:(?:pin\\s+)?con\\s+(?:dung|xai|sai)\\s+duoc\\s+(?:bao lau|may tieng)|du doan(?:\\s+thoi luong)?\\s+pin|pin\\s+con\\s+may\\s+tieng)[?.!]*$")
    private val TPPI_WATT_RE = Regex("^(?:(?:dang\\s+)?sac\\s+(?:bao nhieu\\s*(?:w|watt)|may\\s*(?:w|watt)|co\\s+nhanh\\s+khong)|cong suat sac(?:\\s+hien tai)?|toc do sac(?:\\s+hien tai)?|trang thai sac)[?.!]*$")

    internal fun matchTppiLocalIntent(rawInput: String): String? {
        val norm = normalize(rawInput).replace(Regex("\\s+"), " ").trim()
        if (norm.isEmpty() || TPPI_ANALYSIS_RE.containsMatchIn(norm)) return null
        return when {
            TPPI_OPEN_RE.matches(norm) -> "open_screen"
            TPPI_COOLING_RE.matches(norm) -> "trigger_cooling"
            TPPI_LIMIT_RE.matches(norm) -> "set_charge_limit"
            TPPI_SMART_CHARGE_RE.matches(norm) -> "set_smart_charge"
            TPPI_BYPASS_RE.matches(norm) -> "set_bypass_charging"
            TPPI_TURBO_RE.matches(norm) -> "set_charge_turbo"
            TPPI_OVERNIGHT_RE.matches(norm) -> "set_overnight_protection"
            TPPI_CUTOFF_RE.matches(norm) -> "set_hardware_cutoff"
            TPPI_SNAPSHOT_RE.matches(norm) -> "snapshot"
            TPPI_STATUS_RE.matches(norm) -> "realtime"
            TPPI_TEMP_RE.matches(norm) -> "temp"
            TPPI_HEALTH_RE.matches(norm) -> "health"
            TPPI_PRED_RE.matches(norm) -> "prediction"
            TPPI_WATT_RE.matches(norm) -> "cutoff_realtime"
            else -> null
        }
    }

    private fun tryHandleTppiLocal(ctx: Context, rawInput: String): RouteResult? {
        val intent = matchTppiLocalIntent(rawInput) ?: return null
        if (!YueTppiBridge.isTppiBridgeReady(ctx)) return null
        val norm = normalize(rawInput).replace(Regex("\\s+"), " ").trim()
        val out = when (intent) {
            "open_screen" -> YueTppiBridge.openScreen(ctx, "dashboard")
            "trigger_cooling" -> YueTppiBridge.triggerCooling(ctx)
            "set_charge_limit" -> {
                val pct = TPPI_LIMIT_RE.matchEntire(norm)?.groupValues?.get(1)?.toIntOrNull() ?: return null
                YueTppiBridge.setChargeLimit(ctx, pct)
            }
            "set_smart_charge" -> YueTppiBridge.setSmartCharge(ctx, norm.startsWith("bat "))
            "set_bypass_charging" -> YueTppiBridge.setBypassCharging(ctx, norm.startsWith("bat "))
            "set_charge_turbo" -> YueTppiBridge.setChargeTurbo(ctx, norm.startsWith("bat "))
            "set_overnight_protection" -> YueTppiBridge.setOvernightProtection(ctx, norm.startsWith("bat "))
            "set_hardware_cutoff" -> YueTppiBridge.setHardwareCutoff(ctx, norm.startsWith("bat "))
            "snapshot" -> YueTppiBridge.getSnapshotAll(ctx)
            "realtime", "temp" -> YueTppiBridge.getRealtime(ctx)
            "health" -> YueTppiBridge.getHealth(ctx)
            "prediction" -> YueTppiBridge.getPrediction(ctx)
            "cutoff_realtime" -> {
                val rt = YueTppiBridge.getRealtime(ctx)
                val cut = YueTppiBridge.getCutoffStatus(ctx)
                if (rt.ok && cut.ok) {
                    YueTppiBridge.BridgeOutcome(true, "${rt.message} ${cut.message}", rt.rawJson, rt.card)
                } else {
                    rt
                }
            }
            else -> return null
        }
        return RouteResult.Handled(out.message, out.card)
    }

    private fun normalize(s: String): String {
        val decomposed = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace('đ', 'd')
            .replace('_', ' ')
            .trim()
    }
}
