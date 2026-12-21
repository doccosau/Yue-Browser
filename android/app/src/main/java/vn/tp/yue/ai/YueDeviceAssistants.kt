package vn.tp.yue.ai

import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import org.json.JSONObject
import vn.tp.yue.data.YueHub
import java.security.PublicKey
import java.security.Signature
import java.text.Normalizer
import java.util.Locale

/**
 * Discovers installed system assistants and AI apps using scoped Android <queries>
 * (never uses QUERY_ALL_PACKAGES), provides a zero-token Vietnamese -> Chinese phrasebook
 * for Honor YOYO commands, copies handoff prompts to Clipboard, and launches target assistants.
 */
object YueDeviceAssistants {

    data class AssistantInfo(
        val packageName: String,
        val label: String,
        val supportsAssistIntent: Boolean,
        val supportsVoiceCommand: Boolean
    )

    data class YoyoTranslation(
        val chineseCommand: String,
        val hintVi: String
    )

    data class YoyoCatalog(
        val revision: Int,
        val entries: List<Pair<List<String>, YoyoTranslation>>
    )

    private const val YOYO_HUB_PATH = "/yoyo-commands.json"
    private const val YOYO_PREFS = "yue_yoyo_hub"
    private const val K_YOYO_PAYLOAD = "payload"
    private const val K_YOYO_REVISION = "revision"
    private const val K_YOYO_CHECKED = "checked_ms"
    private const val K_YOYO_OK = "last_ok"
    private const val YOYO_FRESH_MS = 12 * 60 * 60 * 1000L
    private const val YOYO_RETRY_MS = 60 * 60 * 1000L
    const val MAX_YOYO_PAYLOAD = 32 * 1024
    const val MAX_YOYO_ITEMS = 250

    /** Uses the same maintainer P-256 public key pinned in [YueSkillHub]. */
    private const val YOYO_PUBLIC_KEY_B64 =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEx9HgItkGr4yk6N5qJVABVJxDTjU0xc1zAxt8mSD8e/gcddJtfc3TD9shUOzq+6BX1YWeHL6nRBcixEqcKiiR2Q=="

    private val yoyoPublicKey: PublicKey by lazy { YueSkillHub.decodeKey(YOYO_PUBLIC_KEY_B64) }

    @Volatile
    private var cachedRemoteEntries: List<Pair<List<String>, YoyoTranslation>>? = null

    private val KNOWN_AI_PACKAGES = setOf(
        "com.google.android.googlequicksearchbox",
        "com.google.android.apps.bard",
        "com.hihonor.magicvoice",
        "com.hihonor.awareness",
        "com.huawei.vassistant",
        "com.samsung.android.bixby.agent",
        "com.openai.chatgpt",
        "com.microsoft.copilot",
        "com.deepseek.chat",
        "ai.perplexity.app.android",
        "com.anthropic.claude"
    )

    private val YOYO_ZH_PHRASEBOOK = listOf(
        // System cleanup, performance & memory
        listOf("don bo nho", "don rac", "giai phong ram", "tang toc", "don dep") to YoyoTranslation("\u8BF7\u5E2E\u6211\u6E05\u7406\u624B\u673A\u5185\u5B58", "Dọn bộ nhớ và tăng tốc máy"),
        listOf("xoa bo nho dem", "xoa cache") to YoyoTranslation("\u6E05\u7406\u5E94\u7528\u7F13\u5B58", "Xóa bộ nhớ đệm ứng dụng"),
        listOf("tang toc game", "che do choi game", "bat game turbo") to YoyoTranslation("\u5F00\u542F\u6E38\u620F\u6A21\u5F0F", "Bật chế độ chơi game / tăng tốc"),
        listOf("tat che do choi game") to YoyoTranslation("\u5173\u95ED\u6E38\u620F\u6A21\u5F0F", "Tắt chế độ chơi game"),
        listOf("kiem tra nhiet do", "may nong") to YoyoTranslation("\u624B\u673A\u53D1\u70EB\u600E\u4E48\u529E", "Kiểm tra nhiệt độ và làm mát máy"),
        listOf("khoi dong lai", "reboot") to YoyoTranslation("\u91CD\u542F\u624B\u673A", "Khởi động lại điện thoại"),
        listOf("cap nhat he thong", "cap nhat magicos") to YoyoTranslation("\u68C0\u67E5\u7CFB\u7EDF\u66F4\u65B0", "Kiểm tra cập nhật hệ thống"),
        listOf("kiem tra dung luong", "bo nho trong") to YoyoTranslation("\u67E5\u770B\u5B58\u50A8\u7A7A\u95F4", "Xem dung lượng bộ nhớ còn trống"),
        listOf("sao luu du lieu") to YoyoTranslation("\u6253\u5F00\u5907\u4EFD", "Mở sao lưu dữ liệu Honor"),
        listOf("che do hieu suat", "hieu suat cao") to YoyoTranslation("\u5F00\u542F\u6027\u80FD\u6A21\u5F0F", "Bật chế độ hiệu suất cao"),

        // Battery & charging
        listOf("tat tiet kiem pin", "tat che do tiet kiem") to YoyoTranslation("\u5173\u95ED\u7701\u7535\u6A21\u5F0F", "Tắt chế độ tiết kiệm pin"),
        listOf("sieu tiet kiem pin") to YoyoTranslation("\u5F00\u542F\u8D85\u7EA7\u7701\u7535\u6A21\u5F0F", "Bật siêu tiết kiệm pin"),
        listOf("bat tiet kiem pin", "tiet kiem pin") to YoyoTranslation("\u5F00\u542F\u7701\u7535\u6A21\u5F0F", "Bật chế độ tiết kiệm pin"),
        listOf("pin con bao nhieu", "phan tram pin", "kiem tra pin") to YoyoTranslation("\u8FD8\u6709\u591A\u5C11\u7535", "Kiểm tra phần trăm pin còn lại"),
        listOf("suc khoe pin", "tinh trang pin") to YoyoTranslation("\u67E5\u770B\u7535\u6C60\u5065\u5EB7", "Xem tình trạng / sức khỏe pin"),
        listOf("sac thong minh", "bao ve pin") to YoyoTranslation("\u6253\u5F00\u667A\u80FD\u5145\u7535\u6A21\u5F0F", "Mở chế độ sạc thông minh bảo vệ pin"),
        listOf("sac nguoc khong day", "sac nguoc") to YoyoTranslation("\u5F00\u542F\u65E0\u7EBF\u53CD\u5411\u5145\u7535", "Bật sạc ngược không dây"),

        // Flashlight, display, brightness & eye comfort
        listOf("tat den pin", "tat den") to YoyoTranslation("\u5173\u95ED\u624B\u7535\u7B52", "Tắt đèn pin"),
        listOf("bat den pin", "den pin", "bat den") to YoyoTranslation("\u6253\u5F00\u624B\u7535\u7B52", "Bật đèn pin"),
        listOf("giam do sang", "toi bot", "man hinh toi") to YoyoTranslation("\u8C03\u4F4E\u5C4F\u5E55\u4EAE\u5EA6", "Giảm độ sáng màn hình"),
        listOf("tang do sang", "do sang", "man hinh sang") to YoyoTranslation("\u8C03\u9AD8\u5C4F\u5E55\u4EAE\u5EA6", "Tăng độ sáng màn hình"),
        listOf("tu dong dieu chinh do sang", "do sang tu dong") to YoyoTranslation("\u5F00\u542F\u81EA\u52A8\u4EAE\u5EA6", "Bật tự động điều chỉnh độ sáng"),
        listOf("tat che do toi", "che do sang", "nen sang") to YoyoTranslation("\u5173\u95ED\u6DF1\u8272\u6A21\u5F0F", "Tắt chế độ tối (nền sáng)"),
        listOf("che do toi", "nen toi", "dark mode") to YoyoTranslation("\u5F00\u542F\u6DF1\u8272\u6A21\u5F0F", "Bật chế độ tối (Dark Mode)"),
        listOf("tat bao ve mat", "tat loc anh sang xanh") to YoyoTranslation("\u5173\u95ED\u62A4\u773C\u6A21\u5F0F", "Tắt chế độ bảo vệ mắt"),
        listOf("bao ve mat", "eye comfort", "loc anh sang xanh") to YoyoTranslation("\u5F00\u542F\u62A4\u773C\u6A21\u5F0F", "Bật chế độ bảo vệ mắt"),
        listOf("che do doc sach", "doc sach", "ebook mode") to YoyoTranslation("\u5F00\u542F\u7535\u5B50\u4E66\u6A21\u5F0F", "Bật chế độ đọc sách (eBook)"),
        listOf("tan so quet", "120hz", "man hinh muot") to YoyoTranslation("\u6253\u5F00\u5C4F\u5E55\u5237\u65B0\u7387\u8BBE\u7F6E", "Mở cài đặt tần số quét màn hình"),
        listOf("do phan giai man hinh", "do phan giai") to YoyoTranslation("\u6253\u5F00\u5C4F\u5E55\u5206\u8FA8\u7387\u8BBE\u7F6E", "Mở cài đặt độ phân giải màn hình"),
        listOf("always on display", "man hinh luon sang", "aod") to YoyoTranslation("\u6253\u5F00\u706D\u5C4F\u663E\u793A", "Mở Always On Display"),
        listOf("tat xoay man hinh", "khoa xoay") to YoyoTranslation("\u5173\u95ED\u81EA\u52A8\u65CB\u8F6C", "Tắt tự động xoay màn hình"),
        listOf("xoay man hinh", "tu dong xoay") to YoyoTranslation("\u5F00\u542F\u81EA\u52A8\u65CB\u8F6C", "Bật tự động xoay màn hình"),
        listOf("thoi gian cho man hinh", "tat man hinh sau") to YoyoTranslation("\u6253\u5F00\u4F11\u7720\u65F6\u95F4\u8BBE\u7F6E", "Cài đặt thời gian chờ màn hình"),
        listOf("co chu", "phong chu", "chu to") to YoyoTranslation("\u6253\u5F00\u5B57\u4F53\u5927\u5C0F\u8BBE\u7F6E", "Chỉnh cỡ chữ hiển thị"),

        // Sound, vibration & DND
        listOf("tat khong lam phien", "tat im lang") to YoyoTranslation("\u5173\u95ED\u514D\u6253\u6270\u6A21\u5F0F", "Tắt chế độ Không làm phiền"),
        listOf("khong lam phien", "dnd") to YoyoTranslation("\u5F00\u542F\u514D\u6253\u6270\u6A21\u5F0F", "Bật chế độ Không làm phiền"),
        listOf("tat tieng", "im lang", "mute") to YoyoTranslation("\u5F00\u542F\u9759\u97F3\u6A21\u5F0F", "Bật chế độ im lặng"),
        listOf("che do rung", "bat rung") to YoyoTranslation("\u5207\u6362\u5230\u9707\u52A8\u6A21\u5F0F", "Chuyển sang chế độ rung"),
        listOf("bat am thanh", "bo tat tieng", "che do chuong") to YoyoTranslation("\u5207\u6362\u5230\u54CD\u94C3\u6A21\u5F0F", "Chuyển sang chế độ chuông"),
        listOf("giam am luong", "nho bot") to YoyoTranslation("\u628A\u97F3\u91CF\u8C03\u5C0F\u4E00\u70B9", "Giảm âm lượng"),
        listOf("tang am luong", "am luong", "to len") to YoyoTranslation("\u628A\u97F3\u91CF\u8C03\u5927\u4E00\u70B9", "Tăng âm lượng"),
        listOf("nhac chuong", "doi nhac chuong") to YoyoTranslation("\u6253\u5F00\u94C3\u58F0\u8BBE\u7F6E", "Mở cài đặt nhạc chuông"),

        // Connectivity & wireless
        listOf("tat wifi", "tat wi-fi") to YoyoTranslation("\u5173\u95EDWi-Fi", "Tắt Wi-Fi"),
        listOf("bat wifi", "wifi", "wi-fi") to YoyoTranslation("\u6253\u5F00Wi-Fi", "Bật Wi-Fi"),
        listOf("tat bluetooth") to YoyoTranslation("\u5173\u95ED\u84DD\u7259", "Tắt Bluetooth"),
        listOf("bat bluetooth", "bluetooth") to YoyoTranslation("\u6253\u5F00\u84DD\u7259", "Bật Bluetooth"),
        listOf("tat che do may bay") to YoyoTranslation("\u5173\u95ED\u98DE\u884C\u6A21\u5F0F", "Tắt chế độ máy bay"),
        listOf("che do may bay", "may bay") to YoyoTranslation("\u6253\u5F00\u98DE\u884C\u6A21\u5F0F", "Bật chế độ máy bay"),
        listOf("tat du lieu di dong", "tat 4g", "tat 5g") to YoyoTranslation("\u5173\u95ED\u79FB\u52A8\u6570\u636E", "Tắt dữ liệu di động"),
        listOf("du lieu di dong", "bat 4g", "bat 5g") to YoyoTranslation("\u6253\u5F00\u79FB\u52A8\u6570\u636E", "Bật dữ liệu di động"),
        listOf("tat diem phat song", "tat hotspot", "tat phat wifi") to YoyoTranslation("\u5173\u95ED\u4E2A\u4EBA\u70ED\u70B9", "Tắt điểm phát sóng cá nhân"),
        listOf("diem phat song", "phat wifi", "hotspot") to YoyoTranslation("\u6253\u5F00\u4E2A\u4EBA\u70ED\u70B9", "Bật Điểm phát sóng cá nhân"),
        listOf("tat nfc") to YoyoTranslation("\u5173\u95EDNFC", "Tắt NFC"),
        listOf("bat nfc", "nfc") to YoyoTranslation("\u6253\u5F00NFC", "Bật NFC"),
        listOf("tat dinh vi", "tat gps") to YoyoTranslation("\u5173\u95ED\u4F4D\u7F6E\u4FE1\u606F", "Tắt định vị GPS"),
        listOf("dinh vi", "bat gps", "vi tri") to YoyoTranslation("\u6253\u5F00\u4F4D\u7F6E\u4FE1\u606F", "Bật định vị GPS"),
        listOf("chieu man hinh", "cast", "phan chieu") to YoyoTranslation("\u6253\u5F00\u65E0\u7EBF\u6295\u5C4F", "Mở chiếu màn hình không dây"),
        listOf("hong ngoai", "dieu khien tu xa", "remote") to YoyoTranslation("\u6253\u5F00\u667A\u80FD\u9065\u63A7", "Mở điều khiển hồng ngoại"),
        listOf("honor share", "chia se nhanh") to YoyoTranslation("\u6253\u5F00\u8363\u8000\u5206\u4EAB", "Mở Honor Share"),

        // MagicOS multitasking, capture & tools
        listOf("chup man hinh cuon", "chup cuon") to YoyoTranslation("\u6EDA\u52A8\u622A\u5C4F", "Chụp màn hình cuộn"),
        listOf("chup man hinh", "chup anh man hinh") to YoyoTranslation("\u622A\u5C4F", "Chụp ảnh màn hình"),
        listOf("quay man hinh", "ghi man hinh") to YoyoTranslation("\u5F00\u59CB\u5F55\u5C4F", "Bắt đầu quay màn hình"),
        listOf("chia doi man hinh", "split screen") to YoyoTranslation("\u5F00\u542F\u5206\u5C4F", "Bật chia đôi màn hình"),
        listOf("cua so noi", "cua so nho", "multi window") to YoyoTranslation("\u6253\u5F00\u5C0F\u7A97", "Mở cửa sổ nổi đa nhiệm"),
        listOf("quay ve man hinh chinh", "ve trang chu") to YoyoTranslation("\u8FD4\u56DE\u684C\u9762", "Quay về màn hình chính"),
        listOf("quet ma", "ma qr", "quet qr") to YoyoTranslation("\u6253\u5F00\u626B\u4E00\u626B", "Mở quét mã QR"),
        listOf("ghi am", "may ghi am") to YoyoTranslation("\u6253\u5F00\u5F55\u97F3\u673A", "Mở máy ghi âm"),
        listOf("la ban") to YoyoTranslation("\u6253\u5F00\u6307\u5357\u9488", "Mở la bàn"),
        listOf("may tinh bo tui", "calculator") to YoyoTranslation("\u6253\u5F00\u8BA1\u7B97\u5668", "Mở máy tính"),
        listOf("dong ho bam gio", "bam gio") to YoyoTranslation("\u6253\u5F00\u79D2\u8868", "Mở đồng hồ bấm giờ"),
        listOf("tao ban sao", "song song ung dung", "app twin") to YoyoTranslation("\u6253\u5F00\u5E94\u7528\u5206\u8EAB", "Mở nhân bản ứng dụng (App Twin)"),
        listOf("khong gian song song", "khong gian rieng tu") to YoyoTranslation("\u6253\u5F00\u9690\u79C1\u7A7A\u95F4", "Mở Không gian riêng tư"),
        listOf("magic capsule", "dao dong") to YoyoTranslation("\u6253\u5F00\u7075\u52A8\u80F6\u56CA\u8BBE\u7F6E", "Mở cài đặt Magic Capsule"),
        listOf("magic portal", "cua than ky") to YoyoTranslation("\u6253\u5F00\u4EFB\u610F\u95E8\u8BBE\u7F6E", "Mở cài đặt Magic Portal"),
        listOf("dich cuoc goi", "phien dich ai") to YoyoTranslation("\u6253\u5F00AI\u7FFB\u8BD1", "Mở phiên dịch AI"),
        listOf("che do nguoi cao tuoi", "che do don gian") to YoyoTranslation("\u6253\u5F00\u7B80\u6613\u6A21\u5F0F", "Mở chế độ đơn giản"),
        listOf("che do lai xe", "lai xe") to YoyoTranslation("\u5F00\u542F\u9A7E\u9A76\u6A21\u5F0F", "Bật chế độ lái xe"),
        listOf("che do gang tay") to YoyoTranslation("\u5F00\u542F\u624B\u5957\u6A21\u5F0F", "Bật chế độ găng tay"),
        listOf("dieu khien mot tay", "che do mot tay") to YoyoTranslation("\u5F00\u542F\u5355\u624B\u6A21\u5F0F", "Bật chế độ một tay"),

        // Security, privacy & finding phone
        listOf("khoa man hinh") to YoyoTranslation("\u9501\u5C4F", "Khóa màn hình"),
        listOf("khoa ung dung", "app lock") to YoyoTranslation("\u6253\u5F00\u5E94\u7528\u9501", "Mở Khóa ứng dụng"),
        listOf("ket an toan", "thu muc bi mat") to YoyoTranslation("\u6253\u5F00\u4FDD\u5BC6\u67DC", "Mở két an toàn / thư mục bí mật"),
        listOf("tim dien thoai", "dien thoai dau") to YoyoTranslation("\u6253\u5F00\u67E5\u627E\u624B\u673A", "Mở tìm điện thoại"),
        listOf("van tay", "nhan dien khuon mat", "sinh trac hoc") to YoyoTranslation("\u6253\u5F00\u751F\u7269\u8BC6\u522B\u548C\u5BC6\u7801", "Mở cài đặt sinh trắc học và mật khẩu"),
        listOf("che do bao tri", "sua chua") to YoyoTranslation("\u6253\u5F00\u7EF4\u4FEE\u6A21\u5F0F", "Mở chế độ bảo trì / sửa chữa"),
        listOf("chan cuoc goi", "danh sach den") to YoyoTranslation("\u6253\u5F00\u9A9A\u6270\u62E6\u622A", "Mở chặn cuộc gọi rác"),

        // Daily utility
        listOf("thoi tiet ngay mai") to YoyoTranslation("\u660E\u5929\u5929\u6C14\u600E\u4E48\u6837", "Hỏi thời tiết ngày mai"),
        listOf("thoi tiet", "troi hom nay") to YoyoTranslation("\u4ECA\u5929\u5929\u6C14\u600E\u4E48\u6837", "Hỏi thời tiết hôm nay"),
        listOf("mo the xe", "the giao thong", "vi dien tu honor") to YoyoTranslation("\u6253\u5F00\u8363\u8000\u94B1\u5305", "Mở ví Honor / thẻ giao thông")
    )

    /** Verifies a signed `{payload, sig}` envelope from Yue Hub for hot-updated YOYO phrases. */
    fun verifyYoyoCatalog(envelope: String, key: PublicKey = yoyoPublicKey): YoyoCatalog? = runCatching {
        val env = JSONObject(envelope)
        val payload = env.getString("payload")
        if (payload.length > MAX_YOYO_PAYLOAD) return null
        val sig = Base64.decode(env.getString("sig"), Base64.DEFAULT)
        val ok = Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(payload.toByteArray(Charsets.UTF_8))
            verify(sig)
        }
        if (!ok) return null
        parseYoyoCatalog(payload)
    }.getOrNull()

    internal fun parseYoyoCatalog(payload: String): YoyoCatalog? = runCatching {
        val root = JSONObject(payload)
        if (root.optInt("schema") != 1) return null
        val revision = root.optInt("revision")
        if (revision <= 0) return null
        val arr = root.optJSONArray("items") ?: return null
        if (arr.length() > MAX_YOYO_ITEMS) return null
        val out = ArrayList<Pair<List<String>, YoyoTranslation>>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: return null
            val zh = o.optString("zh").trim()
            val hintVi = o.optString("hintVi").trim()
            val keysArr = o.optJSONArray("keys") ?: return null
            if (zh.isEmpty() || zh.length > 120 || hintVi.isEmpty() || hintVi.length > 160) return null
            val keys = buildList {
                for (j in 0 until keysArr.length()) {
                    val k = normalizePhrase(keysArr.optString(j))
                    if (k.isNotEmpty() && k.length <= 64) add(k)
                }
            }
            if (keys.isEmpty()) return null
            out.add(keys to YoyoTranslation(zh, hintVi))
        }
        YoyoCatalog(revision, out)
    }.getOrNull()

    /** Network; call off the main thread. */
    fun refreshIfStale(ctx: Context) {
        val p = ctx.applicationContext.getSharedPreferences(YOYO_PREFS, Context.MODE_PRIVATE)
        val wait = if (p.getBoolean(K_YOYO_OK, false)) YOYO_FRESH_MS else YOYO_RETRY_MS
        if (System.currentTimeMillis() - p.getLong(K_YOYO_CHECKED, 0L) < wait) return
        val raw = YueHub.fetchText(YOYO_HUB_PATH, maxBytes = MAX_YOYO_PAYLOAD * 2)
        val catalog = raw?.let { verifyYoyoCatalog(it) }
        p.edit().putLong(K_YOYO_CHECKED, System.currentTimeMillis()).putBoolean(K_YOYO_OK, catalog != null).apply()
        if (catalog == null || catalog.revision < p.getInt(K_YOYO_REVISION, 0)) return
        val payloadStr = runCatching { JSONObject(raw).getString("payload") }.getOrNull() ?: return
        p.edit()
            .putString(K_YOYO_PAYLOAD, payloadStr)
            .putInt(K_YOYO_REVISION, catalog.revision)
            .apply()
        cachedRemoteEntries = catalog.entries
    }

    private fun loadRemoteEntries(ctx: Context?): List<Pair<List<String>, YoyoTranslation>> {
        cachedRemoteEntries?.let { return it }
        if (ctx == null) return emptyList()
        val p = ctx.applicationContext.getSharedPreferences(YOYO_PREFS, Context.MODE_PRIVATE)
        val payload = p.getString(K_YOYO_PAYLOAD, null) ?: return emptyList()
        val parsed = parseYoyoCatalog(payload)?.entries.orEmpty()
        cachedRemoteEntries = parsed
        return parsed
    }

    private fun normalizePhrase(raw: String): String {
        val decomposed = Normalizer.normalize(raw.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace('đ', 'd')
            .trim()
    }

    fun translateForYoyoOffline(viQuery: String, ctx: Context? = null): YoyoTranslation? {
        val norm = normalizePhrase(viQuery)
        if (norm.isEmpty()) return null
        // Pick the longest matching trigger so specific phrases ("tat den pin") beat shorter ones ("den pin").
        // Remote signed entries are scanned before built-ins so hotfix updates win ties.
        var bestLen = -1
        var best: YoyoTranslation? = null
        val sources = listOf(loadRemoteEntries(ctx), YOYO_ZH_PHRASEBOOK)
        for (source in sources) {
            for ((keys, res) in source) {
                for (k in keys) {
                    if (norm.contains(k) && k.length > bestLen) {
                        bestLen = k.length
                        best = res
                    }
                }
            }
        }
        return best
    }

    fun discoverAssistants(ctx: Context): List<AssistantInfo> {
        val pm = ctx.packageManager
        val selfPkg = ctx.packageName
        val found = LinkedHashMap<String, AssistantInfo>()

        fun addMatch(pkg: String, label: String, assist: Boolean, voice: Boolean) {
            if (pkg.isBlank() || pkg == selfPkg) return
            val existing = found[pkg]
            if (existing == null) {
                found[pkg] = AssistantInfo(pkg, label, assist, voice)
            } else {
                found[pkg] = existing.copy(
                    supportsAssistIntent = existing.supportsAssistIntent || assist,
                    supportsVoiceCommand = existing.supportsVoiceCommand || voice
                )
            }
        }

        val visIntent = Intent("android.service.voice.VoiceInteractionService")
        for (ri in queryServicesCompat(pm, visIntent)) {
            val pkg = ri.serviceInfo?.packageName ?: continue
            val label = ri.loadLabel(pm).toString().ifBlank { pkg }
            addMatch(pkg, label, assist = true, voice = true)
        }

        for (ri in queryActivitiesCompat(pm, Intent(Intent.ACTION_ASSIST))) {
            val pkg = ri.activityInfo?.packageName ?: continue
            val label = ri.loadLabel(pm).toString().ifBlank { pkg }
            addMatch(pkg, label, assist = true, voice = false)
        }

        for (ri in queryActivitiesCompat(pm, Intent(Intent.ACTION_VOICE_COMMAND))) {
            val pkg = ri.activityInfo?.packageName ?: continue
            val label = ri.loadLabel(pm).toString().ifBlank { pkg }
            addMatch(pkg, label, assist = false, voice = true)
        }

        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        for (ri in queryActivitiesCompat(pm, mainIntent)) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg in KNOWN_AI_PACKAGES) {
                val label = ri.loadLabel(pm).toString().ifBlank { pkg }
                addMatch(pkg, label, assist = false, voice = false)
            }
        }

        return found.values.toList()
    }

    fun formatSummaryForPrompt(ctx: Context): String {
        val list = discoverAssistants(ctx)
        if (list.isEmpty()) return ""
        return list.joinToString(", ") { "${it.label} (${it.packageName})" }
    }

    fun isYoyoAssistant(info: AssistantInfo): Boolean {
        val p = info.packageName.lowercase(Locale.ROOT)
        val l = info.label.lowercase(Locale.ROOT)
        return p.contains("hihonor") || p.contains("magicvoice") || l.contains("yoyo")
    }

    fun copyToClipboard(ctx: Context, text: String) {
        if (text.isBlank()) return
        runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cm.setPrimaryClip(ClipData.newPlainText("A Yue Command", text))
        }
    }

    fun handoffToAssistant(ctx: Context, target: AssistantInfo, query: String): Boolean {
        val pm = ctx.packageManager
        val cleanQuery = query.trim()
        if (cleanQuery.isNotEmpty()) {
            copyToClipboard(ctx, cleanQuery)
        }

        if (cleanQuery.isNotEmpty()) {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                setPackage(target.packageName)
                putExtra(Intent.EXTRA_TEXT, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (sendIntent.resolveActivity(pm) != null) {
                ctx.startActivity(sendIntent)
                return true
            }
            val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                setPackage(target.packageName)
                putExtra(SearchManager.QUERY, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (searchIntent.resolveActivity(pm) != null) {
                ctx.startActivity(searchIntent)
                return true
            }
        }

        if (target.supportsVoiceCommand) {
            val voiceIntent = Intent(Intent.ACTION_VOICE_COMMAND).apply {
                setPackage(target.packageName)
                if (cleanQuery.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (voiceIntent.resolveActivity(pm) != null) {
                ctx.startActivity(voiceIntent)
                return true
            }
        }

        if (target.supportsAssistIntent) {
            val assistIntent = Intent(Intent.ACTION_ASSIST).apply {
                setPackage(target.packageName)
                if (cleanQuery.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (assistIntent.resolveActivity(pm) != null) {
                ctx.startActivity(assistIntent)
                return true
            }
        }

        val launch = pm.getLaunchIntentForPackage(target.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return false
        ctx.startActivity(launch)
        return true
    }

    private fun queryActivitiesCompat(pm: PackageManager, intent: Intent) =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }

    private fun queryServicesCompat(pm: PackageManager, intent: Intent) =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(intent, 0)
        }
}
