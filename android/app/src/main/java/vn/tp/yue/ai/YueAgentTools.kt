package vn.tp.yue.ai

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.SystemClock
import android.provider.AlarmClock
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.core.YueBrowserActivity
import vn.tp.yue.core.YueIncognitoActivity
import vn.tp.yue.data.YueDbHelper
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.dns.YueDnsVpnService
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.shields.ShieldsManager
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Hermes-inspired progressive toolsets and safe local/HTTPS execution:
 * - Zero dangerous permissions (no AccessibilityService, QUERY_ALL_PACKAGES, CALL_PHONE, SEND_SMS)
 * - Includes free `web_search` replacing paid Google Search Grounding (429 on free keys)
 * - Emits structured AgentActionCard items for rich YOYO-style UI rendering
 */
object YueAgentTools {

    @Volatile var activePageUrl: String = ""
    @Volatile var activePageTitle: String = ""

    enum class ToolGroup {
        /** Always available: web, weather, memory and skills. */
        CORE,
        BROWSER_DATA,
        DEVICE,
        NHAC_QUAN,
        TPPI
    }

    data class ToolCall(
        val id: String,
        val name: String,
        val argsJson: String,
        val thoughtSignature: String = ""
    )

    data class ToolExecResult(
        val json: JSONObject,
        val card: AgentActionCard? = null
    )

    private data class ToolSpec(
        val group: ToolGroup,
        val name: String,
        val description: String,
        val paramsJson: String,
        val required: List<String>
    )

    private val SPECS = listOf(
        ToolSpec(
            group = ToolGroup.CORE,
            name = "web_search",
            description = "Search the public web. Use it before answering anything that may have changed: current office holders, prices, rates, scores, schedules, news, product releases.",
            paramsJson = """{"query":{"type":"string","description":"Search query"}}""",
            required = listOf("query")
        ),
        ToolSpec(
            group = ToolGroup.CORE,
            name = "fetch_page_text",
            description = "Fetch and extract readable text from a public HTTP/HTTPS web page URL.",
            paramsJson = """{"url":{"type":"string","description":"Public http/https URL"},"question":{"type":"string","description":"What to look for; long pages return only matching parts"}}""",
            required = listOf("url")
        ),
        ToolSpec(
            group = ToolGroup.CORE,
            name = "research",
            description = "Search and read several web pages at once, returning the relevant passages with numbered sources. Use once for comparisons, buying advice, fact checks and any question needing more than one source.",
            paramsJson = """{"question":{"type":"string","description":"Full search question"},"alt_query":{"type":"string","description":"Optional second search, e.g. in English"}}""",
            required = listOf("question")
        ),
        ToolSpec(
            group = ToolGroup.BROWSER_DATA,
            name = "open_in_yue",
            description = "Open a URL or web search query directly in Yue Browser.",
            paramsJson = """{"url_or_query":{"type":"string","description":"URL or search phrase"}}""",
            required = listOf("url_or_query")
        ),
        ToolSpec(
            group = ToolGroup.BROWSER_DATA,
            name = "search_history",
            description = "Search the user's Yue Browser browsing history by keyword in title or URL.",
            paramsJson = """{"query":{"type":"string","description":"Keyword to search"},"limit":{"type":"integer","description":"Max results (1-10)"}}""",
            required = listOf("query")
        ),
        ToolSpec(
            group = ToolGroup.BROWSER_DATA,
            name = "search_bookmarks",
            description = "Search the user's saved bookmarks in Yue Browser.",
            paramsJson = """{"query":{"type":"string","description":"Keyword to search"},"limit":{"type":"integer","description":"Max results (1-10)"}}""",
            required = listOf("query")
        ),
        ToolSpec(
            group = ToolGroup.BROWSER_DATA,
            name = "watch_page",
            description = "Watch a web page in the background and notify the user when new text appears, without using AI: action add (url defaults to the page open in Yue; keyword limits alerts to new text containing it, e.g. 'Chương' for new chapters or 'còn hàng'; every_hours 1-24, default 3), list, or remove (id from list).",
            paramsJson = """{"action":{"type":"string","description":"add, list or remove"},"url":{"type":"string","description":"Page URL; empty means the current page"},"keyword":{"type":"string","description":"Optional word the new text must contain"},"every_hours":{"type":"integer","description":"Check interval in hours"},"id":{"type":"integer","description":"Watch id for remove"}}""",
            required = listOf("action")
        ),
        ToolSpec(
            group = ToolGroup.BROWSER_DATA,
            name = "browser_control",
            description = "Control Yue Browser actions: bookmark the currently viewed web page (bookmark_current), open a new normal tab (open_new_tab), open a private incognito tab (open_incognito), or toggle Yue Shields ad/tracker blocking (toggle_shields).",
            paramsJson = """{"action":{"type":"string","description":"bookmark_current, open_new_tab, open_incognito, or toggle_shields"},"url":{"type":"string","description":"Optional URL for open_new_tab or bookmark_current"}}""",
            required = listOf("action")
        ),
        ToolSpec(
            group = ToolGroup.BROWSER_DATA,
            name = "get_open_tabs",
            description = "List currently open HTTP/HTTPS web tabs in Yue Browser (title, url, active).",
            paramsJson = """{}""",
            required = emptyList()
        ),
        ToolSpec(
            group = ToolGroup.BROWSER_DATA,
            name = "compare_open_tabs",
            description = "Read and extract key passages (<=950 chars/tab) from up to 4 open HTTP/HTTPS browser tabs to compare products, prices, or articles.",
            paramsJson = """{"question":{"type":"string","description":"Focus criteria or comparison question"},"max_tabs":{"type":"integer","description":"Max tabs to read (2-4, default 4)"}}""",
            required = emptyList()
        ),
        ToolSpec(
            group = ToolGroup.DEVICE,
            name = "set_timer",
            description = "Open the Clock app to set a countdown timer.",
            paramsJson = """{"seconds":{"type":"integer","description":"Duration in seconds"},"label":{"type":"string","description":"Optional timer label"}}""",
            required = listOf("seconds")
        ),
        ToolSpec(
            group = ToolGroup.DEVICE,
            name = "set_alarm",
            description = "Open the Clock app to set a wake-up alarm. For 'remind me to ...' use `reminder` instead.",
            paramsJson = """{"hour":{"type":"integer","description":"Hour 0-23"},"minute":{"type":"integer","description":"Minute 0-59"},"label":{"type":"string","description":"Optional alarm label"}}""",
            required = listOf("hour", "minute")
        ),
        ToolSpec(
            group = ToolGroup.DEVICE,
            name = "reminder",
            description = "A Yue's own reminders/routines, shown as a notification at a date and time: action add (text + at or in_minutes, optional repeat once|daily|weekly|monthly, optional ai_prompt for scheduled web/news/price check), list, or cancel (id from list). Resolve relative dates from current time.",
            paramsJson = """{"action":{"type":"string","description":"add, list or cancel"},"text":{"type":"string","description":"What to remind, in the user's words"},"at":{"type":"string","description":"Local time YYYY-MM-DD HH:mm"},"in_minutes":{"type":"integer","description":"Alternative to at: minutes from now"},"repeat":{"type":"string","description":"once (default), daily, weekly, monthly"},"ai_prompt":{"type":"string","description":"Optional concise lookup prompt when scheduled routine fires"},"id":{"type":"integer","description":"Reminder id for cancel"}}""",
            required = listOf("action")
        ),
        ToolSpec(
            group = ToolGroup.DEVICE,
            name = "open_app",
            description = "Open an installed app on the user's phone by app name.",
            paramsJson = """{"app_name":{"type":"string","description":"App name, e.g. YouTube, Nhac Quan, Zalo"}}""",
            required = listOf("app_name")
        ),
        ToolSpec(
            group = ToolGroup.DEVICE,
            name = "device_action",
            description = "Open specific Android settings/quick panels (wifi, internet, bluetooth, volume, battery, display, location, apps, notifications, dnd, security, hotspot) or launch device tools (camera, video_camera, maps, calendar, play_music, email, play_store).",
            paramsJson = """{"action":{"type":"string","description":"Target setting key or action (wifi, bluetooth, internet, volume, battery, display, location, apps, camera, maps, calendar, play_music, email, play_store)"},"target":{"type":"string","description":"Optional query, place, song name, event title, email, or app name"}}""",
            required = listOf("action")
        ),
        ToolSpec(
            group = ToolGroup.CORE,
            name = "get_current_location_weather",
            description = "Live weather and 7-day forecast for any place, or for the user's own position when place is omitted (GPS/network/IP). Use this, not web_search, for every weather question and for asking where the user is.",
            paramsJson = """{"place":{"type":"string","description":"City or province, e.g. Đà Lạt. For a district give its city. Omit for the user's current position"},"force_refresh":{"type":"boolean","description":"Set true to force a fresh live location and weather fix (default true)"}}""",
            required = emptyList()
        ),
        ToolSpec(
            group = ToolGroup.CORE,
            name = "lunar_calendar",
            description = "Exact Vietnamese lunar calendar & Xem Ngay Lanh computed on the phone: mode 'day' (default: solar<->lunar, can chi, nap am, truc, hoang dao, solar term, auspicious hours) or mode 'find_good_days' (scans next 7-30 days and ranks top 5 auspicious dates by purpose & birth_year). Use it for every lunar date, good day, rằm, mùng 1, Tết, giỗ question.",
            paramsJson = """{"mode":{"type":"string","description":"day (default) or find_good_days"},"date":{"type":"string","description":"YYYY-MM-DD or DD/MM/YYYY; omit for today"},"calendar":{"type":"string","description":"solar (default) or lunar"},"leap":{"type":"boolean","description":"With calendar lunar: leap month"},"days":{"type":"integer","description":"For find_good_days: days ahead (7-30, default 14)"},"purpose":{"type":"string","description":"For find_good_days: khai truong, cuoi hoi, dong tho, xuat hanh, nhap trach"},"birth_year":{"type":"integer","description":"Optional birth year e.g. 1995 to check xung tuoi"}}""",
            required = emptyList()
        ),
        ToolSpec(
            group = ToolGroup.CORE,
            name = "tu_vi_chart",
            description = "Compute exact Eastern Tu Vi Dau So chart (14 Chinh Tinh across 12 Cung), Tu Tru (Year/Month/Day/Hour Can Chi), Ban Menh Nap Am, Ngu Hanh Cuc, and annual Han Nam (Tam Tai, Kim Lau, Hoang Oc, Thai Tue) locally on the phone.",
            paramsJson = """{"date":{"type":"string","description":"Birth date YYYY-MM-DD or DD/MM/YYYY"},"calendar":{"type":"string","description":"solar (default) or lunar"},"leap":{"type":"boolean","description":"Birth month is lunar leap month"},"hour":{"type":"integer","description":"Birth hour 0-23 (default 12)"},"gender":{"type":"string","description":"nam or nu"},"view_year":{"type":"integer","description":"Target year for annual fortune check (omit for current year)"}}""",
            required = listOf("date")
        ),
        ToolSpec(
            group = ToolGroup.DEVICE,
            name = "prepare_call_or_sms",
            description = "Open the phone dialer or SMS composer pre-filled for user confirmation.",
            paramsJson = """{"mode":{"type":"string","description":"dial or sms"},"phone_number":{"type":"string","description":"Phone number"},"message":{"type":"string","description":"SMS body if mode is sms"}}""",
            required = listOf("mode", "phone_number")
        ),
        ToolSpec(
            group = ToolGroup.DEVICE,
            name = "handoff_assistant",
            description = "Hand off a query to another installed assistant (YOYO, Google, ChatGPT). For Honor YOYO, ALWAYS translate query into Simplified Chinese (zh-CN) so YOYO understands directly.",
            paramsJson = """{"assistant_name":{"type":"string","description":"Assistant name e.g. YOYO, Google, ChatGPT"},"query":{"type":"string","description":"Prompt to send (Simplified Chinese if targeting YOYO)"}}""",
            required = listOf("assistant_name", "query")
        ),
        ToolSpec(
            group = ToolGroup.NHAC_QUAN,
            name = "nhacquan_bridge",
            description = "Controls the Tich Phong Nhac Quan music app (v4 bridge). SOURCE RULE: songs come from Nhac Quan's catalog (play_song) by default. Use chieu_am_search (optional kind=yt_videos|yt_shorts|yt_live|yt_latest|yt_channels|yt_playlists) ONLY if user says Chieu Am/YouTube/MV/video/Shorts; use soundcloud_* ONLY if user says SoundCloud/SC. Actions: ask_triam, play_song, play_newest, play_artist, play_album, play_show, play_channel (tiet_khi|tuy_phong|phong_van), vault_play (source drive|telegram|local), browse (favorites|history|charts|shows|newest), control (play|pause|next|prev|restart|shuffle|shuffle_queue|shuffle_on|shuffle_off|repeat_one|repeat_all|repeat_off|video_on|video_off|video_toggle), get_status, audio_info, favorite_add, favorite_remove, queue (view/jump), queue_add, queue_next, queue_remove, queue_clear, queue_dedupe, queue_move (index, to_index), playlist_list|show|play|create|add|remove|rename|delete, radio_list|radio_start|radio_track|radio_scene|radio_tuning|radio_dislike|radio_undo_dislike|radio_unblock_song|radio_unblock_artist|radio_clear_blocked|radio_reset, soundcloud_search|soundcloud_feed|soundcloud_charts|soundcloud_mixed|soundcloud_station|soundcloud_playlist|soundcloud_like|soundcloud_repost|soundcloud_unrepost|soundcloud_follow|soundcloud_unfollow, download_song, download_playlist, download_video (index=height 480..2160), meditation_status|combo|channel|toggle|stop, iptv_list|play|open, connect_status|devices|handoff|disconnect, app_setting (source=key: pet|pet_climb|landscape|landscape_fx|status_bar_lyric|bilingual_lyrics|target_lufs|sound_scene, query=value), profile_info, tarot, volume, speed, crossfade, seek_offset, seek_to, sleep_timer, lyrics, set_eq (incl. slow_reverb/bright_fast/bien_tau, convolver, lufs -14/-16/-18, sound_scene), navigate (incl. player, shorts, soundcloud, radio, iptv, connect, settings/skins, settings/player-style, settings/widgets, settings/sessions, settings/tpus, settings/hwa, settings/offline, settings/notifications, member).",
            paramsJson = """{"action":{"type":"string","description":"Action name from the list"},"query":{"type":"string","description":"Song, prompt, preset, value or screen. Empty or 'bài này' = current song"},"playlist":{"type":"string","description":"Playlist name for playlist_*"},"new_name":{"type":"string","description":"For playlist_rename"},"source":{"type":"string","description":"vault_play: drive|telegram|local; app_setting: setting key"},"kind":{"type":"string","description":"soundcloud_search: tracks|playlists|users"},"scene":{"type":"string","description":"radio_scene/radio_start: default|solar_term|morning|focus|rain|nostalgia|night|energy"},"familiarity":{"type":"string","description":"radio_tuning: familiar|balanced|discover"},"tempo":{"type":"string","description":"radio_tuning: calm|balanced|lively"},"atmosphere":{"type":"string","description":"radio_tuning: cophong|lyrical|instrumental"},"device_id":{"type":"string","description":"connect_handoff"},"track_id":{"type":"integer","description":"SoundCloud track id"},"user_id":{"type":"integer","description":"SoundCloud user id"},"playlist_id":{"type":"integer","description":"SoundCloud playlist id"},"volume":{"type":"number","description":"meditation_channel 0..1"},"shuffle":{"type":"boolean"},"auto_play":{"type":"boolean"},"video_mode":{"type":"boolean"},"save_playlist":{"type":"boolean"},"delta_seconds":{"type":"integer"},"minutes":{"type":"integer"},"end_of_track":{"type":"boolean"},"cancel":{"type":"boolean"},"index":{"type":"integer","description":"1-based index for queue/queue_remove/queue_move"},"to_index":{"type":"integer","description":"1-based target index for queue_move"}}""",
            required = listOf("action")
        ),
        ToolSpec(
            group = ToolGroup.TPPI,
            name = "tppi_bridge",
            description = "Reads live battery telemetry and controls charging/cooling features in TP Power Intelligence (Honor MagicOS). Read actions: snapshot (all-in-one: realtime, health, prediction, advice, bms, cutoff), realtime, health, prediction, advice, bms, sessions (limit 1-10), thermal (days 1-30), app_activity (limit 1-10), standby, cutoff. Control actions (only when user explicitly requests): set_smart_charge (enabled), set_charge_limit (limit 70-100), set_overnight_protection (enabled), set_charge_turbo (enabled), set_bypass_charging (enabled), set_hardware_cutoff (enabled), trigger_cooling, freeze_app (package_name, only when safeToStop=true and isWhitelisted=false), open_screen (screen: dashboard|health|supercharge|activity|tools).",
            paramsJson = """{"action":{"type":"string","description":"Action name"},"enabled":{"type":"boolean","description":"Target state for set_* toggles"},"limit":{"type":"integer","description":"Charge limit 70-100 for set_charge_limit, or item limit 1-10 for sessions/app_activity"},"days":{"type":"integer","description":"Days window 1-30 for thermal"},"package_name":{"type":"string","description":"Target packageName for freeze_app"},"screen":{"type":"string","description":"Target screen for open_screen"}}""",
            required = listOf("action")
        ),
        ToolSpec(
            group = ToolGroup.CORE,
            name = "load_skill",
            description = "Load full step-by-step instructions of one A Yue skill by its exact name from the Skill Index before executing it.",
            paramsJson = """{"name":{"type":"string","description":"Exact skill name from the indexed list"}}""",
            required = listOf("name")
        ),
        ToolSpec(
            group = ToolGroup.CORE,
            name = "save_memory",
            description = "Save an important user preference, name, or recurring fact to long-term memory.",
            paramsJson = """{"key":{"type":"string","description":"Short memory key"},"value":{"type":"string","description":"Memory value"}}""",
            required = listOf("key", "value")
        ),
        ToolSpec(
            group = ToolGroup.CORE,
            name = "save_skill",
            description = "Save a reusable user-taught workflow or custom instruction rule as a persistent skill.",
            paramsJson = """{"name":{"type":"string","description":"Skill name"},"trigger_keywords":{"type":"string","description":"Comma-separated trigger words"},"instructions":{"type":"string","description":"Step-by-step instructions"}}""",
            required = listOf("name", "trigger_keywords", "instructions")
        ),
        ToolSpec(
            group = ToolGroup.CORE,
            name = "recall_past_chats",
            description = "Search previous A Yue chat conversations by keyword for cross-session recall.",
            paramsJson = """{"keyword":{"type":"string","description":"Keyword to search in past chats"}}""",
            required = listOf("keyword")
        )
    )

    private val BROWSER_RE = Regex("(?i)(?<![\\p{L}])(lịch sử|lich su|dấu trang|dau trang|lưu trang|luu trang|bookmarks?|history|đã xem|da xem|hôm qua|hom qua|tab|các tab|cac tab|tab đang mở|tab dang mo|so sánh tab|so sanh tab|nhiều tab|nhieu tab|open tabs|ẩn danh|an danh|incognito|chặn quảng cáo|chan quang cao|shields|theo dõi|theo doi|watch|chương mới|chuong moi|giảm giá|giam gia|còn hàng|con hang|khiên|mở trang|mo trang|mở web|mo web|vào trang|vao trang|trang web|website|link)(?![\\p{L}])")
    private val DEVICE_RE = Regex("(?i)(?<![\\p{L}])(mở|mo|open|bật|bat|tắt|tat|hẹn giờ|hen gio|đồng hồ|dong ho|timer|alarm|báo thức|bao thuc|nhắc|lời nhắc|loi nhac|nhắc việc|remind|reminders?|đánh thức|gọi|goi|call|nhắn|sms|nhờ|trợ lý|tro ly|yoyo|bixby|siri|google assistant|chatgpt|wifi|wi-fi|bluetooth|pin|âm lượng|am luong|màn hình|man hinh|độ sáng|do sang|cài đặt|cai dat|camera|máy ảnh|may anh|chụp|chup|bản đồ|ban do|chỉ đường|chi duong|đường đi|đường đến|duong den|maps|lịch hẹn|lich hen|tạo lịch|tao lich|đặt lịch|dat lich|thêm lịch|lịch họp|email|mail|4g|5g|hotspot|gps|định vị|dinh vi|ứng dụng|ung dung|app|thông báo|thong bao|tiết kiệm pin|tiet kiem pin|chạy nền|chay nen|chụp màn hình|chup man hinh|dịch màn hình|dich man hinh)(?![\\p{L}])")
    private val NHAC_QUAN_RE = Regex("(?i)(?<![\\p{L}])(nhạc|nhac|playlist|bài hát|bai hat|ca khúc|ca khuc|ca sĩ|nghe|phát|phat|eq|equalizer|bass|dolby|bit-perfect|tri âm|tri am|chiếu âm|chieu am|chiếu ảnh|chieu anh|tọa thiền|toa thien|tiết khí|tiet khi|vạn thanh lưu|van thanh luu|tàng thư|tang thu|tàng ảnh|tang anh|cổ cầm|sáo trúc|lặp lại|repeat|bảng xếp hạng|bang xep hang|gieo quẻ|gieo que|youtube|mv|cổ phong|co phong|tua|thả tim|tha tim|yêu thích|yeu thich|hàng đợi|hang doi|queue|thư giãn|thu gian|đi ngủ|di ngu|ngủ ngon|ngu ngon|music|songs?|play|radio|đài|dai|soundcloud|sc|iptv|m3u|lufs|cảnh âm|canh am|convolver|tiểu miêu|tieu mieu|màn ngang|man ngang|offline|tải bài|tai bai|tải video|tai video|không thích|khong thich|repost|album|đĩa nhạc|dia nhac|tu vi|linh thạch|nq connect|shorts?|reels?|slow\\s*reverb|nightcore|biến tấu|bien tau|song ngữ|song ngu|skin|thủy kính|thuy kinh|tpus|hwa|lhdc|ldac|hội viên|hoi vien)(?![\\p{L}])")
    internal val TPPI_RE = Regex("(?i)(?<![\\p{L}])(tppi|power\\s*intelligence|pin|sạc|sac|supercharge|bypass|tách\\s*nguồn|tach\\s*nguon|turbo|soh|mah|chai\\s*pin|tình\\s*trạng\\s*pin|tinh\\s*trang\\s*pin|sức\\s*khỏe\\s*pin|suc\\s*khoe\\s*pin|dung\\s*lượng\\s*pin|dung\\s*luong\\s*pin|còn\\s*dùng\\s*được\\s*bao\\s*lâu|con\\s*dung\\s*duoc\\s*bao\\s*lau|chu\\s*kỳ|chu\\s*ky|cycles?|bms|dcir|nội\\s*trở|noi\\s*tro|thanh\\s*hải\\s*hồ|thanh\\s*hai\\s*ho|silicon[\\s-]*carbon|nhiệt\\s*độ|nhiet\\s*do|nóng\\s*máy|nong\\s*máy|nong\\s*may|máy\\s*nóng|may\\s*nong|quá\\s*nhiệt|qua\\s*nhiet|làm\\s*mát|lam\\s*mat|hạ\\s*nhiệt|ha\\s*nhiet|tụt\\s*pin|tut\\s*pin|hao\\s*pin|tốn\\s*pin|ton\\s*pin|qua\\s*đêm|qua\\s*dem|standby|wakeup|đóng\\s*băng|dong\\s*bang|ngắt\\s*sạc|ngat\\s*sac|giới\\s*hạn\\s*sạc|gioi\\s*han\\s*sac|battery|charging|overheat(?:ing)?|watt|công\\s*suất|cong\\s*suat|dòng\\s*sạc|dong\\s*sac|điện\\s*áp|dien\\s*ap)(?![\\p{L}])")

    private const val WEB_CACHE_TTL_MS = 15 * 60 * 1000L
    private const val MAX_WEB_CACHE_ENTRIES = 24
    private const val MIN_PAGE_CHARS = 500
    private const val MAX_PAGE_BYTES = 700 * 1024
    private const val MAX_RESEARCH_PAGES = 6
    private const val RESEARCH_MS = 22_000L
    private const val CB_OPEN_MS = 30 * 1000L

    private data class CachedWebEntry(val result: ToolExecResult, val cachedAtMs: Long)

    private val webCache = object : LinkedHashMap<String, CachedWebEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedWebEntry>?): Boolean =
            size > MAX_WEB_CACHE_ENTRIES
    }
    @Volatile private var consecutiveWebFailures = 0
    @Volatile private var webCircuitOpenUntilMs = 0L

    /** Core tools always ship so the model can decide by itself; the bulky app/device groups join when relevant. */
    fun selectRelevantGroups(prompt: String): Set<ToolGroup> {
        val groups = linkedSetOf(ToolGroup.CORE)
        if (BROWSER_RE.containsMatchIn(prompt)) groups.add(ToolGroup.BROWSER_DATA)
        if (DEVICE_RE.containsMatchIn(prompt)) groups.add(ToolGroup.DEVICE)
        if (NHAC_QUAN_RE.containsMatchIn(prompt)) groups.add(ToolGroup.NHAC_QUAN)
        if (TPPI_RE.containsMatchIn(prompt)) groups.add(ToolGroup.TPPI)
        return groups
    }

    private val SKILL_DEVICE_IDS = setOf(
        "honor_notifications", "honor_china_rom", "honor_battery_heat",
        "device_troubleshooter_pro", "daily_planner_assistant", "reminder_keeper",
        "hermes_workflow_orchestrator", "yoyo_screen_translator"
    )
    private val SKILL_BROWSER_IDS = setOf(
        "page_watcher", "story_companion", "smart_shopping",
        "hermes_workflow_orchestrator", "hermes_self_learner",
        "tich_phong_ecosystem", "yue_browser_expert"
    )
    internal val SKILL_TPPI_IDS = setOf(
        "honor_battery_heat", "tich_phong_ecosystem",
        "tppi_battery_doctor", "tppi_charge_coach", "tppi_drain_optimizer"
    )

    fun toolGroupsForSkills(skills: List<YueAiRepository.AiSkill>): Set<ToolGroup> {
        if (skills.isEmpty()) return emptySet()
        val out = linkedSetOf<ToolGroup>()
        for (sk in skills) {
            if (sk.name in SKILL_DEVICE_IDS) out.add(ToolGroup.DEVICE)
            if (sk.name in SKILL_BROWSER_IDS) out.add(ToolGroup.BROWSER_DATA)
            if (sk.name == "tich_phong_ecosystem") out.add(ToolGroup.NHAC_QUAN)
            if (sk.name in SKILL_TPPI_IDS) out.add(ToolGroup.TPPI)
        }
        return out
    }

    private val REMEMBER_RE = Regex("(?i)(?<![\\p{L}])(nhớ|ghi nhớ|remember)\\s+(giúp|giùm|dùm|hộ|cho|là|rằng|that)(?![\\p{L}])")
    private val RECALL_RE = Regex("(?i)(có nhớ|còn nhớ|do you remember|\\?\\s*$|(?<![\\p{L}])không\\s*$)")

    /** "Nhớ giúp anh là..." must really be stored; light models otherwise just claim they did. */
    fun mustSaveMemory(prompt: String): Boolean =
        REMEMBER_RE.containsMatchIn(prompt) && !RECALL_RE.containsMatchIn(prompt.trim())

    fun approxSchemaChars(groups: Set<ToolGroup>): Int =
        SPECS.filter { it.group in groups }.sumOf { it.name.length + it.description.length + it.paramsJson.length + 110 }

    fun geminiFunctionDeclarations(groups: Set<ToolGroup>): JSONArray {
        val arr = JSONArray()
        for (s in SPECS) {
            if (s.group !in groups) continue
            val schema = JSONObject()
                .put("type", "OBJECT")
                .put("properties", JSONObject(s.paramsJson))
                .put("required", JSONArray(s.required))
            arr.put(
                JSONObject()
                    .put("name", s.name)
                    .put("description", s.description)
                    .put("parameters", schema)
            )
        }
        return arr
    }

    fun openAiToolsArray(groups: Set<ToolGroup>): JSONArray {
        val arr = JSONArray()
        for (s in SPECS) {
            if (s.group !in groups) continue
            val schema = JSONObject()
                .put("type", "object")
                .put("properties", JSONObject(s.paramsJson))
                .put("required", JSONArray(s.required))
            arr.put(
                JSONObject()
                    .put("type", "function")
                    .put(
                        "function",
                        JSONObject()
                            .put("name", s.name)
                            .put("description", s.description)
                            .put("parameters", schema)
                    )
            )
        }
        return arr
    }

    private fun parseYmd(raw: String): Triple<Int, Int, Int>? {
        val t = raw.trim()
        if (t.isEmpty()) {
            val c = java.util.Calendar.getInstance()
            return Triple(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH))
        }
        val iso = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})").find(t)
        val dmy = Regex("^(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4})").find(t)
        return when {
            iso != null -> Triple(iso.groupValues[1].toInt(), iso.groupValues[2].toInt(), iso.groupValues[3].toInt())
            dmy != null -> Triple(dmy.groupValues[3].toInt(), dmy.groupValues[2].toInt(), dmy.groupValues[1].toInt())
            else -> null
        }
    }

    /** Compact Hermes-style XML tool instructions for Gemma 4 / models without native JSON tool calling. */
    internal fun lunarCalendar(args: JSONObject): ToolExecResult {
        val ymd = parseYmd(args.optString("date"))
            ?: return ToolExecResult(JSONObject().put("ok", false).put("error", "Date must be YYYY-MM-DD or DD/MM/YYYY"))
        val (y, m, d) = ymd
        if (y !in 1800..2199 || m !in 1..12 || d !in 1..31) {
            return ToolExecResult(JSONObject().put("ok", false).put("error", "Date out of range (years 1800-2199)"))
        }
        val lunarInput = args.optString("calendar").trim().lowercase(Locale.ROOT).startsWith("lunar") ||
            args.optString("calendar").trim().lowercase(Locale.ROOT).startsWith("am")
        val solar = if (lunarInput) {
            YueLunar.lunarToSolar(d, m, y, args.optBoolean("leap", false))
                ?: return ToolExecResult(JSONObject().put("ok", false).put("error", "That lunar date does not exist (check the leap month or day 30)"))
        } else {
            if (YueLunar.jdToDate(YueLunar.jdFromDate(d, m, y)) != Triple(d, m, y)) {
                return ToolExecResult(JSONObject().put("ok", false).put("error", "Invalid solar date"))
            }
            Triple(d, m, y)
        }
        if (args.optString("mode").trim().equals("find_good_days", ignoreCase = true)) {
            val purpose = args.optString("purpose").trim()
            val birthYear = args.optInt("birth_year", 0)
            val days = YueLunar.findGoodDays(solar.first, solar.second, solar.third, args.optInt("days", 14), purpose, birthYear)
            val first = days.optJSONObject(0)
            val payload = JSONObject().put("ok", true).put("mode", "find_good_days").put("purpose", purpose).put("good_days", days)
            val card = first?.let {
                AgentActionCard("lunar", "Ng\u00E0y t\u1ED1t: ${it.optString("lunar")}", "${it.optString("weekday")}, ${it.optString("solar")}", metaJson = payload.toString())
            }
            return ToolExecResult(payload, card)
        }
        val out = YueLunar.describe(solar.first, solar.second, solar.third).put("ok", true)
        return ToolExecResult(
            out,
            AgentActionCard(
                kind = "lunar",
                title = out.optString("lunar"),
                subtitle = "${out.optString("weekday")}, ${out.optString("solar")}",
                metaJson = out.toString()
            )
        )
    }

    internal fun tuViChart(args: JSONObject): ToolExecResult {
        val ymd = parseYmd(args.optString("date"))
            ?: return ToolExecResult(JSONObject().put("ok", false).put("error", "Birth date must be YYYY-MM-DD or DD/MM/YYYY"))
        val (y, m, d) = ymd
        if (y !in 1900..2100 || m !in 1..12 || d !in 1..31) {
            return ToolExecResult(JSONObject().put("ok", false).put("error", "Birth date out of range (1900-2100)"))
        }
        val calRaw = args.optString("calendar").trim().lowercase(Locale.ROOT)
        val isLunar = calRaw.startsWith("lunar") || calRaw.startsWith("am")
        val viewYear = args.optInt("view_year", 0).let { if (it in 1900..2100) it else java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) }
        val chart = YueTuVi.buildChart(
            dd = d, mm = m, yy = y, isLunar = isLunar, leap = args.optBoolean("leap", false),
            hour = args.optInt("hour", 12), gender = args.optString("gender").trim(), viewYear = viewYear
        )
        if (!chart.optBoolean("ok", false)) return ToolExecResult(chart)
        val starsArr = chart.optJSONArray("menh_stars")
        val starsText = if (starsArr != null && starsArr.length() > 0) {
            (0 until starsArr.length()).joinToString(", ") { starsArr.optString(it) }
        } else "V\u00F4 ch\u00EDnh di\u1EC7u"
        val card = AgentActionCard(
            kind = "tuvi",
            title = "${chart.optString("ban_menh")} \u2022 ${chart.optString("cuc")}",
            subtitle = "M\u1EC7nh ${chart.optString("menh_chi")}: $starsText",
            metaJson = chart.toString()
        )
        return ToolExecResult(chart, card)
    }

    fun xmlToolInstructions(groups: Set<ToolGroup>): String {
        if (groups.isEmpty()) return ""
        val sb = StringBuilder("Nếu cần dùng công cụ, chỉ trả về 1 thẻ dạng <tool_call>{\"name\":\"...\",\"args\":{...}}</tool_call>:\n")
        for (s in SPECS) {
            if (s.group !in groups) continue
            sb.append("- ").append(s.name).append("(").append(s.required.joinToString(",")).append("): ").append(s.description).append('\n')
        }
        return sb.toString().trim()
    }

    fun statusLabelFor(name: String, isVi: Boolean): String = when (name) {
        "web_search" -> if (isVi) "Đang tìm kiếm trên web..." else "Searching the web..."
        "search_history" -> if (isVi) "Đang tìm trong lịch sử Yue..." else "Searching Yue history..."
        "search_bookmarks" -> if (isVi) "Đang tìm trong dấu trang..." else "Searching bookmarks..."
        "browser_control" -> if (isVi) "Đang điều khiển trình duyệt Yue..." else "Controlling Yue Browser..."
        "get_open_tabs" -> if (isVi) "Đang xem các tab đang mở..." else "Checking open tabs..."
        "compare_open_tabs" -> if (isVi) "Đang đọc và đối chiếu các tab đang mở..." else "Reading & comparing open tabs..."
        "research" -> if (isVi) "Đang đọc và đối chiếu nhiều nguồn..." else "Reading several sources..."
        "fetch_page_text" -> if (isVi) "Đang đọc nội dung trang web..." else "Reading web page..."
        "open_in_yue" -> if (isVi) "Đang mở trên trình duyệt Yue..." else "Opening in Yue Browser..."
        "set_timer" -> if (isVi) "Đang mở hẹn giờ..." else "Opening timer..."
        "set_alarm" -> if (isVi) "Đang mở báo thức..." else "Opening alarm..."
        "reminder" -> if (isVi) "Đang sắp xếp lời nhắc..." else "Setting up reminders..."
        "lunar_calendar" -> if (isVi) "Đang xem lịch âm & ngày lành..." else "Checking lunar calendar..."
        "tu_vi_chart" -> if (isVi) "Đang an lá số Tử Vi & Tứ Trụ..." else "Computing Tu Vi chart..."
        "watch_page" -> if (isVi) "Đang đặt theo dõi trang..." else "Setting up page watch..."
        "open_app" -> if (isVi) "Đang mở ứng dụng..." else "Opening app..."
        "device_action" -> if (isVi) "Đang mở thiết lập thiết bị..." else "Opening device action..."
        "get_current_location_weather" -> if (isVi) "Đang định vị và cập nhật thời tiết..." else "Locating device and fetching weather..."
        "prepare_call_or_sms" -> if (isVi) "Đang chuẩn bị cuộc gọi/tin nhắn..." else "Preparing dialer/SMS..."
        "handoff_assistant" -> if (isVi) "Đang chuyển sang trợ lý trên máy..." else "Handing off to assistant..."
        "nhacquan_bridge" -> if (isVi) "Đang kết nối Tịch Phong Nhạc Quán..." else "Connecting to Nhac Quan..."
        "tppi_bridge" -> if (isVi) "Đang đọc dữ liệu TP Power Intelligence..." else "Connecting to TP Power Intelligence..."
        "load_skill" -> if (isVi) "Đang nạp kỹ năng A Yue..." else "Loading A Yue skill..."
        "save_memory" -> if (isVi) "Đang ghi nhớ..." else "Saving memory..."
        "save_skill" -> if (isVi) "Đang lưu kỹ năng mới..." else "Saving new skill..."
        "recall_past_chats" -> if (isVi) "Đang lục lại trí nhớ hội thoại..." else "Recalling past chats..."
        else -> if (isVi) "Đang xử lý..." else "Working..."
    }

    /** [userText] and [previousUser] let music requests be checked against what the user really said. */
    fun execute(
        ctx: Context,
        call: ToolCall,
        currentSessionId: Long = -1L,
        userText: String = "",
        previousUser: String = ""
    ): ToolExecResult {
        val args = runCatching { JSONObject(call.argsJson) }.getOrElse { JSONObject() }
        return when (call.name) {
            "web_search" -> webSearch(ctx, args.optString("query"))
            "search_history" -> queryDbList(
                ctx,
                table = "history",
                orderCol = "visited_ms",
                query = args.optString("query"),
                limit = args.optInt("limit", 5).coerceIn(1, 10)
            )
            "search_bookmarks" -> queryDbList(
                ctx,
                table = "bookmarks",
                orderCol = "created_ms",
                query = args.optString("query"),
                limit = args.optInt("limit", 5).coerceIn(1, 10)
            )
            "browser_control" -> executeBrowserControl(ctx, args.optString("action"), args.optString("url"))
            "get_open_tabs" -> getOpenTabs(ctx)
            "compare_open_tabs" -> compareOpenTabs(ctx, args.optString("question").ifBlank { userText }, args.optInt("max_tabs", 4))
            "fetch_page_text" -> fetchPageText(ctx, args.optString("url"), args.optString("question"))
            "research" -> research(ctx, args.optString("question"), args.optString("alt_query"))
            "open_in_yue" -> openInYue(ctx, args.optString("url_or_query"))
            "set_timer" -> setTimer(ctx, args.optInt("seconds", 60), args.optString("label"))
            "set_alarm" -> setAlarm(ctx, args.optInt("hour", 7), args.optInt("minute", 0), args.optString("label"))
            "reminder" -> YueAgentScheduling.reminder(ctx, args)
            "lunar_calendar" -> lunarCalendar(args)
            "tu_vi_chart" -> tuViChart(args)
            "watch_page" -> YueAgentScheduling.watchPage(ctx, args)
            "open_app" -> openApp(ctx, args.optString("app_name"))
            "device_action" -> deviceAction(ctx, args.optString("action"), args.optString("target"))
            "get_current_location_weather" -> args.optString("place").trim().let { place ->
                if (place.isNotEmpty()) getPlaceWeather(place) else getCurrentLocationWeather(ctx, args.optBoolean("force_refresh", true))
            }
            "prepare_call_or_sms" -> prepareCallOrSms(
                ctx,
                args.optString("mode"),
                args.optString("phone_number"),
                args.optString("message")
            )
            "handoff_assistant" -> handoffAssistant(ctx, args.optString("assistant_name"), args.optString("query"))
            "nhacquan_bridge" -> executeNhacQuanBridge(
                ctx = ctx,
                action = args.optString("action"),
                query = args.optString("query"),
                source = args.optString("source"),
                shuffle = args.optBoolean("shuffle", false),
                // "Xem danh sách yêu thích" only lists; music starts when the model asks for it.
                autoPlay = args.optBoolean("auto_play", args.optString("action") !in setOf("browse", "browse_library", "library")),
                videoMode = args.optBoolean("video_mode", false),
                savePlaylist = args.optBoolean("save_playlist", false),
                deltaSeconds = args.optInt("delta_seconds", 0),
                minutes = args.optInt("minutes", 0),
                cancel = args.optBoolean("cancel", false),
                index = args.optInt("index", -1),
                toIndex = args.optInt("to_index", -1),
                playlist = args.optString("playlist"),
                newName = args.optString("new_name"),
                endOfTrack = args.optBoolean("end_of_track", false),
                scene = args.optString("scene"),
                familiarity = args.optString("familiarity"),
                tempo = args.optString("tempo"),
                atmosphere = args.optString("atmosphere"),
                kind = args.optString("kind"),
                deviceId = args.optString("device_id"),
                trackId = args.optLong("track_id", 0L),
                userId = args.optLong("user_id", 0L),
                playlistId = args.optLong("playlist_id", 0L),
                ambientVolume = args.optDouble("volume", -1.0).toFloat(),
                userText = userText,
                previousUser = previousUser
            )
            "tppi_bridge" -> executeTppiBridge(
                ctx = ctx,
                action = args.optString("action"),
                enabled = if (args.has("enabled")) args.optBoolean("enabled") else null,
                limit = if (args.has("limit")) args.optInt("limit", -1) else -1,
                days = if (args.has("days")) args.optInt("days", -1) else -1,
                packageName = args.optString("package_name"),
                screen = args.optString("screen")
            )
            "load_skill" -> {
                val skillName = args.optString("name").trim()
                val skill = YueAiRepository(ctx).getSkillByName(skillName)
                if (skill != null) {
                    ToolExecResult(
                        JSONObject()
                            .put("ok", true)
                            .put("name", skill.name)
                            .put("instructions", skill.instructions)
                    )
                } else {
                    ToolExecResult(JSONObject().put("ok", false).put("error", "Skill not found: $skillName"))
                }
            }
            "save_memory" -> {
                val k = args.optString("key").trim()
                val v = args.optString("value").trim()
                YueAiRepository(ctx).saveMemory(k, v)
                ToolExecResult(
                    JSONObject().put("ok", true).put("saved", "$k: $v"),
                    AgentActionCard("memory", "Đã ghi nhớ: $k", v)
                )
            }
            "save_skill" -> {
                val name = args.optString("name").trim()
                val triggers = args.optString("trigger_keywords").trim()
                val instr = args.optString("instructions").trim()
                YueAiRepository(ctx).saveSkill(name, triggers, instr)
                ToolExecResult(
                    JSONObject().put("ok", true).put("skill", name),
                    AgentActionCard("skill", "Kỹ năng: $name", triggers.ifBlank { instr })
                )
            }
            "recall_past_chats" -> {
                val kw = args.optString("keyword").trim()
                val hits = YueAiRepository(ctx).recallMessages(kw, currentSessionId, limit = 6)
                val arr = JSONArray()
                for ((title, msg) in hits) {
                    arr.put(JSONObject().put("session", title).put("snippet", msg))
                }
                ToolExecResult(JSONObject().put("ok", true).put("count", arr.length()).put("matches", arr))
            }
            else -> ToolExecResult(JSONObject().put("ok", false).put("error", "Unknown tool: ${call.name}"))
        }
    }

    /** Free public web search via DuckDuckGo HTML Lite (cached 15m + circuit-breaker). */
    internal fun webSearch(ctx: Context, rawQuery: String): ToolExecResult {
        val q = rawQuery.trim()
        if (q.isEmpty()) return ToolExecResult(JSONObject().put("ok", false).put("error", "Empty query"))
        if (YueAiEcosystemKnowledge.isYueSelfSearchQuery(q)) {
            return ToolExecResult(YueAiEcosystemKnowledge.officialKnowledgePayload(ctx))
        }
        val cacheKey = "search:${q.lowercase(Locale.ROOT)}"
        getCachedWeb(cacheKey)?.let { return it }
        if (System.currentTimeMillis() < webCircuitOpenUntilMs) {
            return ToolExecResult(JSONObject().put("ok", false).put("error", "Web search temporarily unavailable offline"))
        }
        val (results, note) = try {
            searchDuckDuckGo(q)?.let { it to "" } ?: (searchNewsAndWiki(q) to NEWS_NOTE)
        } catch (e: Exception) {
            recordWebFailure()
            return ToolExecResult(JSONObject().put("ok", false).put("error", e.message ?: "Search failed"))
        }
        if (results.length() == 0) {
            // Never cached: an empty page usually means a blocked source, not a missing answer.
            return ToolExecResult(JSONObject().put("ok", false).put("error", "No results. Say the search found nothing; do not guess."))
        }
        val first = results.getJSONObject(0)
        val payload = JSONObject().put("ok", true).put("query", q).put("results", results)
        if (note.isNotEmpty()) payload.put("note", note)
        val res = ToolExecResult(payload, AgentActionCard("web", first.optString("title"), first.optString("url"), actionUrl = first.optString("url")))
        recordWebSuccess(cacheKey, res)
        return res
    }

    @Volatile private var ddgBlockedUntilMs = 0L
    private const val NEWS_NOTE =
        "News headlines with dates plus Wikipedia. Snippets are short: call research or fetch_page_text when exact figures matter."

    /** Null when DuckDuckGo is unreachable or answers with its bot check (HTTP 202, no results). */
    private fun searchDuckDuckGo(q: String): JSONArray? {
        if (System.currentTimeMillis() < ddgBlockedUntilMs) return null
        val results = runCatching {
            parseDdgResults(httpText("https://html.duckduckgo.com/html/?q=${Uri.encode(q)}", 5_000))
        }.getOrNull()
        if (results == null || results.length() == 0) {
            ddgBlockedUntilMs = System.currentTimeMillis() + 10 * 60 * 1000L
            return null
        }
        return results
    }

    /** Keyless backup: dated Google News headlines for current events, Wikipedia for stable facts. */
    private fun searchNewsAndWiki(q: String): JSONArray {
        val isVi = Locale.getDefault().language.equals("vi", ignoreCase = true) || VI_LETTER_RE.containsMatchIn(q)
        val region = if (isVi) "hl=vi&gl=VN&ceid=VN:vi" else "hl=en-US&gl=US&ceid=US:en"
        val wiki = FutureTask {
            parseWiki(
                httpText("https://${if (isVi) "vi" else "en"}.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=2&srsearch=${Uri.encode(q)}", 5_000),
                if (isVi) "vi" else "en"
            )
        }
        Thread(wiki, "yue-ai-wiki").start()
        val news = runCatching { parseNewsRss(httpText("https://news.google.com/rss/search?$region&q=${Uri.encode(q)}", 7_000)) }
        val facts = runCatching { wiki.get(6, TimeUnit.SECONDS) }
        if (news.isFailure && facts.isFailure) throw IOException("Search sources unreachable")
        val out = JSONArray()
        for (r in news.getOrDefault(emptyList()) + facts.getOrDefault(emptyList())) out.put(r)
        return out
    }

    private val VI_LETTER_RE = Regex("(?i)[ăâđêôơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ]")
    private val RSS_ITEM_RE = Regex("(?s)<item>(.*?)</item>")

    internal fun parseNewsRss(xml: String): List<JSONObject> = RSS_ITEM_RE.findAll(xml).take(7).mapNotNull { m ->
        fun tag(name: String) = m.groupValues[1].substringAfter("<$name>", "").substringBefore("</$name>").trim()
        val title = stripTags(tag("title"))
        val link = tag("link")
        if (title.isBlank() || !link.startsWith("https://")) null
        else JSONObject().put("title", title).put("url", link).put("date", tag("pubDate").removeSuffix(" GMT"))
    }.toList()

    private fun parseWiki(json: String, lang: String): List<JSONObject> {
        val hits = JSONObject(json).optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        return (0 until hits.length()).map { hits.getJSONObject(it) }.map {
            val title = it.optString("title")
            JSONObject().put("title", "$title (Wikipedia)")
                .put("url", "https://$lang.wikipedia.org/wiki/${Uri.encode(title.replace(' ', '_'))}")
                .put("snippet", stripTags(it.optString("snippet")))
        }
    }

    private fun httpText(url: String, timeoutMs: Int): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
        }
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun getCachedWeb(key: String): ToolExecResult? {
        val now = System.currentTimeMillis()
        synchronized(webCache) {
            val hit = webCache[key] ?: return null
            if (now - hit.cachedAtMs <= WEB_CACHE_TTL_MS) return hit.result
            webCache.remove(key)
        }
        return null
    }

    private fun recordWebSuccess(key: String, res: ToolExecResult) {
        consecutiveWebFailures = 0
        webCircuitOpenUntilMs = 0L
        synchronized(webCache) {
            webCache[key] = CachedWebEntry(res, System.currentTimeMillis())
        }
    }

    private fun recordWebFailure() {
        val fails = consecutiveWebFailures + 1
        consecutiveWebFailures = fails
        if (fails >= 2) {
            webCircuitOpenUntilMs = System.currentTimeMillis() + CB_OPEN_MS
        }
    }

    private val DDG_LINK_RE = Regex("(?is)<a[^>]*class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>")
    private val DDG_SNIP_RE = Regex("(?is)class=\"result__snippet\"[^>]*>(.*?)</(?:a|div)>")

    private fun parseDdgResults(html: String): JSONArray {
        val links = DDG_LINK_RE.findAll(html).take(6).toList()
        val snips = DDG_SNIP_RE.findAll(html).take(6).toList()
        val arr = JSONArray()
        for ((i, m) in links.withIndex()) {
            var href = m.groupValues[1]
            if (href.contains("uddg=")) {
                val u = Uri.parse(if (href.startsWith("//")) "https:$href" else href).getQueryParameter("uddg")
                if (!u.isNullOrBlank()) href = u
            }
            val title = stripTags(m.groupValues[2])
            val snippet = snips.getOrNull(i)?.let { stripTags(it.groupValues[1]) }.orEmpty()
            if (href.startsWith("http") && title.isNotBlank()) {
                arr.put(JSONObject().put("title", title).put("url", href).put("snippet", snippet))
            }
        }
        return arr
    }

    private fun stripTags(raw: String): String =
        if (YueNative.ensureLoaded()) YueNative.nativeAiHtmlToCleanText(raw, 360)
        else raw.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().take(360)

    /** Hybrid accent-insensitive search over SQLite bookmarks/history using Rust BM25-style ranker. */
    private fun queryDbList(ctx: Context, table: String, orderCol: String, query: String, limit: Int): ToolExecResult {
        val q = query.trim()
        val recent = ArrayList<Pair<String, String>>()
        YueDbHelper(ctx).use { dbHelper ->
            runCatching {
                dbHelper.readableDatabase.rawQuery(
                    "SELECT title, url FROM $table ORDER BY $orderCol DESC LIMIT 120",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        recent.add(c.getString(0).orEmpty() to c.getString(1).orEmpty())
                    }
                }
            }
        }
        val rankedPairs = ArrayList<Pair<String, String>>()
        if (recent.isNotEmpty() && q.isNotEmpty() && YueNative.ensureLoaded()) {
            val candArr = JSONArray()
            for (i in recent.indices) {
                candArr.put(JSONObject().put("i", i).put("t", recent[i].first).put("b", recent[i].second))
            }
            val rawIndices = YueNative.nativeAiRankCandidates(q, candArr.toString(), limit)
            val idxArr = runCatching { JSONArray(rawIndices) }.getOrNull()
            if (idxArr != null) {
                for (k in 0 until idxArr.length()) {
                    val idx = idxArr.optInt(k, -1)
                    if (idx in recent.indices) rankedPairs.add(recent[idx])
                }
            }
        }
        if (rankedPairs.isEmpty() && q.isNotEmpty()) {
            val cleanQ = "%$q%"
            YueDbHelper(ctx).use { dbHelper ->
                runCatching {
                    dbHelper.readableDatabase.rawQuery(
                        "SELECT title, url FROM $table WHERE title LIKE ? OR url LIKE ? ORDER BY $orderCol DESC LIMIT ?",
                        arrayOf(cleanQ, cleanQ, limit.toString())
                    ).use { c ->
                        while (c.moveToNext()) {
                            rankedPairs.add(c.getString(0).orEmpty() to c.getString(1).orEmpty())
                        }
                    }
                }
            }
        } else if (q.isEmpty()) {
            for (p in recent.take(limit)) rankedPairs.add(p)
        }
        val items = JSONArray()
        for ((t, u) in rankedPairs) {
            items.put(JSONObject().put("title", t).put("url", u))
        }
        val first = rankedPairs.firstOrNull()
        val card = if (first != null && first.second.isNotEmpty()) {
            AgentActionCard("web", first.first.ifBlank { first.second }, first.second, actionUrl = first.second)
        } else null
        return ToolExecResult(JSONObject().put("ok", true).put("count", items.length()).put("items", items), card)
    }

    /** Offline browser-data fallback when network/API keys are unavailable. */
    fun searchBrowserOfflineFallback(ctx: Context, query: String): ToolExecResult {
        val wantHistory = query.contains("lịch sử", ignoreCase = true) || query.contains("history", ignoreCase = true)
        val table = if (wantHistory) "history" else "bookmarks"
        val orderCol = if (wantHistory) "visited_ms" else "created_ms"
        val cleaned = query
            .replace(Regex("(?i)\\b(tìm|tim|xem|kiểm tra|lịch sử|lich su|dấu trang|dau trang|bookmarks?|history|trong|của|cua)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return queryDbList(ctx, table, orderCol, cleaned.ifBlank { query }, 5)
    }

    internal data class OpenTabRow(val url: String, val title: String, val isActive: Boolean)

    private fun readOpenHttpTabRows(ctx: Context, limit: Int = 12): List<OpenTabRow> {
        val out = ArrayList<OpenTabRow>()
        YueDbHelper(ctx).use { dbHelper ->
            runCatching {
                dbHelper.readableDatabase.rawQuery(
                    "SELECT url, title, is_active FROM tabs WHERE url LIKE 'http%' ORDER BY is_active DESC, id DESC LIMIT ?",
                    arrayOf(limit.toString())
                ).use { c ->
                    while (c.moveToNext()) {
                        val u = c.getString(0).orEmpty().trim()
                        if (u.startsWith("http://") || u.startsWith("https://")) {
                            out.add(OpenTabRow(u, c.getString(1).orEmpty().trim(), c.getInt(2) == 1))
                        }
                    }
                }
            }
        }
        return out
    }

    fun countOpenHttpTabs(ctx: Context): Int = readOpenHttpTabRows(ctx, 12).size

    internal fun getOpenTabs(ctx: Context): ToolExecResult {
        val rows = readOpenHttpTabRows(ctx, 12)
        val arr = JSONArray()
        for (r in rows) {
            arr.put(JSONObject().put("title", r.title).put("url", r.url).put("active", r.isActive))
        }
        return ToolExecResult(JSONObject().put("ok", true).put("count", arr.length()).put("tabs", arr))
    }

    private fun compareOpenTabs(ctx: Context, question: String, maxTabs: Int): ToolExecResult {
        val cap = maxTabs.coerceIn(2, 4)
        val rows = readOpenHttpTabRows(ctx, cap)
        if (rows.isEmpty()) {
            return ToolExecResult(
                JSONObject()
                    .put("ok", false)
                    .put("error", "No open web tabs found")
                    .put("recovery_hint", "Ask the user to open pages or use web_search / research instead.")
            )
        }
        val pool = Executors.newFixedThreadPool(minOf(3, rows.size))
        val pages = try {
            YueReaderClient(ctx).use { reader ->
                val jobs = rows.map { r ->
                    pool.submit(Callable {
                        if (YueNative.nativeIsLoopbackOrPrivate(r.url)) null
                        else readPage(r.url, reader, 12_000L)
                    })
                }
                jobs.map { j -> runCatching { j.get(12_500L, TimeUnit.MILLISECONDS) }.getOrNull() }
            }
        } finally {
            pool.shutdownNow()
        }
        val q = question.trim()
        val arr = JSONArray()
        var okCount = 0
        for ((i, r) in rows.withIndex()) {
            val page = pages.getOrNull(i)
            val o = JSONObject()
                .put("title", page?.title?.ifBlank { r.title } ?: r.title)
                .put("url", r.url)
                .put("active", r.isActive)
            if (page != null) {
                okCount++
                o.put("excerpt", YuePageText.select(page.text, q, 950))
            } else {
                o.put("unreadable", true)
            }
            arr.put(o)
        }
        val summary = rows.joinToString(" \u2022 ") { it.title.ifBlank { Uri.parse(it.url).host.orEmpty() } }
        return ToolExecResult(
            JSONObject().put("ok", true).put("count", rows.size).put("read", okCount).put("tabs", arr),
            AgentActionCard("browser", "\u0110\u00E3 \u0111\u1ECDc $okCount/${rows.size} tab \u0111ang m\u1EDF", summary.take(90))
        )
    }

    /** Plain HTTP first (fast, cheap); the hidden reader only for pages that need JavaScript or refuse plain clients. */
    /** Page text the way A Yue reads it; for background page watching. */
    fun readPageText(url: String, reader: YueReaderClient, timeoutMs: Long): String? {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return null
        if (YueNative.nativeIsLoopbackOrPrivate(url)) return null
        return readPage(url, reader, timeoutMs)?.text
    }

    private fun readPage(url: String, reader: YueReaderClient, timeoutMs: Long): YueReaderClient.Page? {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        fun left() = end - SystemClock.elapsedRealtime()
        val target = if (YueReaderService.isNewsHop(url)) reader.read(url, left())?.url ?: return null else url
        val plain = runCatching { httpPageText(target, minOf(6_000L, left()).coerceAtLeast(1L).toInt()) }.getOrNull()
        if (plain != null && plain.length >= MIN_PAGE_CHARS) return YueReaderClient.Page("", target, plain)
        return reader.read(target, left())?.takeIf { it.text.isNotBlank() }
    }

    private fun httpPageText(url: String, timeoutMs: Int): String {
        val conn = (vn.tp.yue.core.YueNetBypass.open(URL(url)) as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
        }
        try {
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
            if (YueNative.nativeIsLoopbackOrPrivate(conn.url.toString())) throw IOException("Blocked private URL")
            if (!conn.contentType.orEmpty().startsWith("text/", ignoreCase = true)) throw IOException("Not a text page")
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            conn.inputStream.use { inp ->
                while (out.size() < MAX_PAGE_BYTES) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
            return YueNative.nativeAiHtmlToCleanText(out.toString("UTF-8"), 30_000)
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchPageText(ctx: Context, rawUrl: String, question: String): ToolExecResult {
        val url = rawUrl.trim()
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return ToolExecResult(JSONObject().put("ok", false).put("error", "Only http/https URLs supported"))
        }
        if (YueNative.nativeIsLoopbackOrPrivate(url)) {
            return ToolExecResult(JSONObject().put("ok", false).put("error", "Blocked private/loopback URL"))
        }
        val cacheKey = "page:$url|${question.lowercase(Locale.ROOT)}"
        getCachedWeb(cacheKey)?.let { return it }
        val page = YueReaderClient(ctx).use { readPage(url, it, 16_000L) }
            ?: return ToolExecResult(
                JSONObject()
                    .put("ok", false)
                    .put("error", "Could not read this page")
                    .put("recovery_hint", "Try web_search or open_in_yue with this URL instead.")
            )
        val budget = if (YuePageText.isRoomy(ctx)) 9_000 else 2_200
        val host = runCatching { Uri.parse(page.url).host.orEmpty() }.getOrDefault("")
        val res = ToolExecResult(
            JSONObject().put("ok", true).put("url", page.url).put("text", YuePageText.select(page.text, question, budget)),
            AgentActionCard("web", page.title.ifBlank { host.ifBlank { page.url } }, page.url, actionUrl = page.url)
        )
        recordWebSuccess(cacheKey, res)
        return res
    }

    /** Searches, reads the best sources in parallel and returns only matching passages: many pages, one model request. */
    private fun research(ctx: Context, question: String, altQuery: String): ToolExecResult {
        val q = question.trim()
        if (q.isEmpty()) return ToolExecResult(JSONObject().put("ok", false).put("error", "Empty question"))
        if (YueAiEcosystemKnowledge.isYueSelfSearchQuery(q)) return ToolExecResult(YueAiEcosystemKnowledge.officialKnowledgePayload(ctx))
        val cacheKey = "research:${q.lowercase(Locale.ROOT)}|${altQuery.lowercase(Locale.ROOT)}"
        getCachedWeb(cacheKey)?.let { return it }
        val end = SystemClock.elapsedRealtime() + RESEARCH_MS
        val lists = listOf(q, altQuery.trim()).filter { it.isNotEmpty() }.distinct().map { term ->
            val r = webSearch(ctx, term).json.optJSONArray("results") ?: JSONArray()
            (0 until r.length()).map { r.getJSONObject(it) }
        }
        // Alternate between the two searches so both languages are represented.
        val hits = (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
            .distinctBy { it.optString("title").lowercase(Locale.ROOT) }
        if (hits.isEmpty()) return ToolExecResult(JSONObject().put("ok", false).put("error", "No sources found; do not guess."))

        val pool = Executors.newFixedThreadPool(3)
        val pages = try {
            YueReaderClient(ctx).use { reader ->
                val jobs = hits.take(MAX_RESEARCH_PAGES).map { h ->
                    pool.submit(Callable { readPage(h.optString("url"), reader, minOf(11_000L, end - SystemClock.elapsedRealtime())) })
                }
                jobs.map { j ->
                    runCatching { j.get((end - SystemClock.elapsedRealtime()).coerceAtLeast(1L), TimeUnit.MILLISECONDS) }.getOrNull()
                }
            }
        } finally {
            pool.shutdownNow()
        }
        val perSource = if (YuePageText.isRoomy(ctx)) 2_200 else 420
        val sources = JSONArray()
        var read = 0
        for ((i, h) in hits.take(8).withIndex()) {
            val page = pages.getOrNull(i)
            val o = JSONObject().put("n", sources.length() + 1).put("title", h.optString("title")).put("url", page?.url ?: h.optString("url"))
            if (h.has("date")) o.put("date", h.optString("date"))
            if (page != null) {
                read++
                o.put("text", YuePageText.select(page.text, q, perSource))
            } else {
                o.put("headline_only", true)
                if (h.has("snippet")) o.put("snippet", h.optString("snippet"))
            }
            sources.put(o)
        }
        val first = sources.getJSONObject(0)
        val isVi = Locale.getDefault().language.equals("vi", ignoreCase = true)
        val res = ToolExecResult(
            JSONObject().put("ok", true).put("pages_read", read).put("sources", sources)
                .put("note", "Cite sources as [n]. headline_only sources were not opened."),
            AgentActionCard("web", if (isVi) "Đã đọc $read nguồn" else "Read $read sources", first.optString("title"), actionUrl = first.optString("url"))
        )
        if (read > 0) recordWebSuccess(cacheKey, res)
        return res
    }

    private fun openInYue(ctx: Context, raw: String): ToolExecResult {
        val q = raw.trim()
        if (q.isEmpty()) return ToolExecResult(JSONObject().put("ok", false).put("error", "Empty URL or query"))
        val target = if (q.startsWith("http://") || q.startsWith("https://")) {
            q
        } else {
            "https://www.google.com/search?q=${Uri.encode(q)}"
        }
        ctx.startActivity(
            Intent(ctx, YueBrowserActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse(target)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        return ToolExecResult(
            JSONObject().put("ok", true).put("opened", target),
            AgentActionCard("web", q, target, actionUrl = target)
        )
    }

    private fun setTimer(ctx: Context, seconds: Int, label: String): ToolExecResult {
        val s = seconds.coerceIn(1, 86400)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, s)
            if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (intent.resolveActivity(ctx.packageManager) != null) {
            ctx.startActivity(intent)
            ToolExecResult(
                JSONObject().put("ok", true).put("seconds", s),
                AgentActionCard("timer", "Hẹn giờ ${s}s", label.ifBlank { "Ứng dụng Đồng hồ" })
            )
        } else {
            ToolExecResult(JSONObject().put("ok", false).put("error", "No Clock app found"))
        }
    }

    private fun setAlarm(ctx: Context, hour: Int, minute: Int, label: String): ToolExecResult {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val hhmm = String.format(Locale.US, "%02d:%02d", h, m)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, h)
            putExtra(AlarmClock.EXTRA_MINUTES, m)
            if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (intent.resolveActivity(ctx.packageManager) != null) {
            ctx.startActivity(intent)
            ToolExecResult(
                JSONObject().put("ok", true).put("time", hhmm),
                AgentActionCard("alarm", "Báo thức $hhmm", label.ifBlank { "Ứng dụng Đồng hồ" })
            )
        } else {
            ToolExecResult(JSONObject().put("ok", false).put("error", "No Clock app found"))
        }
    }

    private fun openApp(ctx: Context, appName: String): ToolExecResult {
        val res = YueLocalActionRouter.tryHandle(ctx, "mở ${appName.trim()}")
        return if (res is YueLocalActionRouter.RouteResult.Handled) {
            ToolExecResult(JSONObject().put("ok", true).put("message", res.replyText), res.card)
        } else {
            ToolExecResult(
                JSONObject()
                    .put("ok", false)
                    .put("error", "App not found: $appName")
                    .put("recovery_hint", "Try common English/Vietnamese app name aliases or guide the user clearly.")
            )
        }
    }

    private fun deviceAction(ctx: Context, action: String, target: String): ToolExecResult {
        val res = YueLocalActionRouter.executeDeviceAction(ctx, action, target)
        return if (res is YueLocalActionRouter.RouteResult.Handled) {
            ToolExecResult(JSONObject().put("ok", true).put("message", res.replyText), res.card)
        } else {
            ToolExecResult(
                JSONObject()
                    .put("ok", false)
                    .put("error", "Unsupported or unavailable action: $action")
                    .put("recovery_hint", "Fall back to open_settings or give clear 2-3 step instructions on Honor/Android.")
            )
        }
    }

    private fun prepareCallOrSms(ctx: Context, mode: String, phone: String, message: String): ToolExecResult {
        val num = phone.trim()
        if (num.isEmpty()) return ToolExecResult(JSONObject().put("ok", false).put("error", "Missing phone number"))
        return if (mode.equals("sms", ignoreCase = true)) {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$num")).apply {
                if (message.isNotBlank()) putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(ctx.packageManager) != null) {
                ctx.startActivity(intent)
                ToolExecResult(
                    JSONObject().put("ok", true).put("mode", "sms").put("to", num),
                    AgentActionCard("sms", "Nhắn tin tới $num", message.ifBlank { "SMS" })
                )
            } else {
                ToolExecResult(JSONObject().put("ok", false).put("error", "No SMS app found"))
            }
        } else {
            ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$num")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ToolExecResult(
                JSONObject().put("ok", true).put("mode", "dial").put("to", num),
                AgentActionCard("dial", "Quay số $num", "Nhấn Gọi để xác nhận")
            )
        }
    }

    private fun handoffAssistant(ctx: Context, assistantName: String, query: String): ToolExecResult {
        val targetNorm = assistantName.lowercase(Locale.ROOT)
        val match = YueDeviceAssistants.discoverAssistants(ctx).firstOrNull {
            val l = it.label.lowercase(Locale.ROOT)
            val p = it.packageName.lowercase(Locale.ROOT)
            l.contains(targetNorm) || p.contains(targetNorm) || (targetNorm == "yoyo" && p.contains("magicvoice"))
        } ?: return ToolExecResult(
            JSONObject()
                .put("ok", false)
                .put("error", "Assistant not found: $assistantName")
                .put("recovery_hint", "Handle the request directly with A Yue's own tools or inform the user cleanly.")
        )

        val ok = YueDeviceAssistants.handoffToAssistant(ctx, match, query)
        return ToolExecResult(
            JSONObject().put("ok", ok).put("target", match.label).put("copied", query),
            AgentActionCard("assistant", match.label, query.ifBlank { match.packageName }, actionPackage = match.packageName)
        )
    }

    fun executeBrowserControl(ctx: Context, action: String, url: String = "", title: String = ""): ToolExecResult {
        val act = action.trim().lowercase(Locale.ROOT)
        return when (act) {
            "bookmark_current", "bookmark", "save_bookmark" -> {
                val targetUrl = url.ifBlank { activePageUrl }.trim()
                if (!targetUrl.startsWith("http://") && !targetUrl.startsWith("https://")) {
                    return ToolExecResult(
                        JSONObject().put("ok", false).put("message", "Chưa có trang web đang mở để lưu vào Dấu trang.")
                    )
                }
                val targetTitle = title.ifBlank { activePageTitle }.ifBlank { targetUrl }
                runCatching {
                    val cv = ContentValues().apply {
                        put("url", targetUrl)
                        put("title", targetTitle)
                        put("created_ms", System.currentTimeMillis())
                        put("folder", "")
                        put("favorite", 0)
                        put("read_later", 0)
                        put("offline_path", "")
                    }
                    YueDbHelper(ctx).writableDatabase.insertWithOnConflict(
                        "bookmarks",
                        null,
                        cv,
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
                val msg = "Đã lưu '$targetTitle' vào Dấu trang Yue."
                ToolExecResult(
                    JSONObject().put("ok", true).put("message", msg).put("url", targetUrl),
                    AgentActionCard("bookmark", "Đã lưu Dấu trang", targetTitle, actionUrl = targetUrl)
                )
            }
            "open_incognito", "incognito", "private_tab" -> {
                val i = Intent(ctx, YueIncognitoActivity::class.java).apply {
                    if (url.startsWith("http")) {
                        setAction(Intent.ACTION_VIEW)
                        data = Uri.parse(url)
                    }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(i)
                val msg = "Đã mở tab Ẩn danh mới trên trình duyệt Yue."
                ToolExecResult(
                    JSONObject().put("ok", true).put("message", msg),
                    AgentActionCard("browser", "Tab Ẩn danh mới", "Trình duyệt Yue")
                )
            }
            "toggle_shields", "shields_on", "shields_off" -> {
                val cur = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_SHIELDS_ENABLED, true)
                val next = when (act) {
                    "shields_on" -> true
                    "shields_off" -> false
                    else -> !cur
                }
                YuePrefsClient.putBool(ctx, YuePrefsClient.KEY_SHIELDS_ENABLED, next)
                ShieldsManager.invalidateCaches(ctx)
                YuePrefsClient.bumpShieldsGeneration(ctx)
                YueDnsVpnService.applyNativeOptions(ctx)
                val stateLabel = if (next) "Bật" else "Tắt"
                val msg = "Đã $stateLabel Yue Shields (chặn quảng cáo & trình theo dõi)."
                ToolExecResult(
                    JSONObject().put("ok", true).put("enabled", next).put("message", msg),
                    AgentActionCard("shields", "Yue Shields: $stateLabel", "Bảo vệ quyền riêng tư")
                )
            }
            else -> {
                val i = Intent(ctx, YueBrowserActivity::class.java).apply {
                    setAction(Intent.ACTION_VIEW)
                    data = Uri.parse(if (url.startsWith("http")) url else "yue://newtab")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(i)
                val msg = "Đã mở tab mới trên trình duyệt Yue."
                ToolExecResult(
                    JSONObject().put("ok", true).put("message", msg),
                    AgentActionCard("browser", "Tab mới Yue", url.ifBlank { "Trang chủ Yue" }, actionUrl = url.takeIf { it.startsWith("http") }.orEmpty())
                )
            }
        }
    }

    internal fun executeNhacQuanBridge(
        ctx: Context,
        action: String,
        query: String,
        source: String = "",
        shuffle: Boolean = false,
        autoPlay: Boolean = true,
        videoMode: Boolean = false,
        savePlaylist: Boolean = false,
        deltaSeconds: Int = 0,
        minutes: Int = 0,
        cancel: Boolean = false,
        index: Int = -1,
        toIndex: Int = -1,
        playlist: String = "",
        newName: String = "",
        endOfTrack: Boolean = false,
        scene: String = "",
        familiarity: String = "",
        tempo: String = "",
        atmosphere: String = "",
        kind: String = "",
        deviceId: String = "",
        trackId: Long = 0L,
        userId: Long = 0L,
        playlistId: Long = 0L,
        ambientVolume: Float = -1f,
        userText: String = "",
        previousUser: String = ""
    ): ToolExecResult {
        // A playlist name may arrive in query when the model has nothing else to put there.
        val plName = playlist.ifBlank { query }
        val out = when (val act = resolveMusicAction(action, userText, previousUser)) {
            "get_status", "status" -> YueEcosystemBridge.getStatus(ctx)
            "control" -> YueEcosystemBridge.controlPlayback(ctx, query.trim().lowercase(Locale.ROOT).ifBlank { "toggle" })
            "play_song", "play" -> YueEcosystemBridge.playSong(ctx, query)
            "chieu_am_search", "chieu_am", "chieu_anh", "youtube_search" ->
                YueEcosystemBridge.searchAndPlayChieuAm(ctx, query, autoPlay, videoMode || YueMusicRouting.wantsVideo(userText), filter = kind)
            "favorite_add", "like" -> YueEcosystemBridge.setFavorite(ctx, true, query)
            "favorite_remove", "unlike" -> YueEcosystemBridge.setFavorite(ctx, false, query)
            "queue_add" -> YueEcosystemBridge.editQueue(ctx, "add", query)
            "queue_next" -> YueEcosystemBridge.editQueue(ctx, "play_next", query)
            "queue_remove" -> YueEcosystemBridge.editQueue(ctx, "remove", query, index)
            "queue_clear" -> YueEcosystemBridge.editQueue(ctx, "clear")
            "queue_dedupe" -> YueEcosystemBridge.editQueue(ctx, "dedupe")
            "queue_move" -> YueEcosystemBridge.editQueue(ctx, "move", oneBasedIndex = index, oneBasedToIndex = toIndex)
            "radio", "radio_list" -> YueEcosystemBridge.radio(ctx, "list")
            "radio_start" -> YueEcosystemBridge.radio(ctx, "start", query = query, scene = scene)
            "radio_track" -> YueEcosystemBridge.radio(ctx, "track", song = query)
            "radio_scene" -> YueEcosystemBridge.radio(ctx, "scene", scene = scene.ifBlank { query })
            "radio_tuning" -> YueEcosystemBridge.radio(ctx, "tuning", familiarity = familiarity, tempo = tempo, atmosphere = atmosphere)
            "radio_dislike" -> YueEcosystemBridge.radio(ctx, "dislike")
            "radio_undo_dislike" -> YueEcosystemBridge.radio(ctx, "undo_dislike")
            "radio_unblock_song" -> YueEcosystemBridge.radio(ctx, "unblock_song", song = query)
            "radio_unblock_artist" -> YueEcosystemBridge.radio(ctx, "unblock_artist", artist = query)
            "radio_clear_blocked" -> YueEcosystemBridge.radio(ctx, "clear_blocked")
            "radio_reset" -> YueEcosystemBridge.radio(ctx, "reset")
            "soundcloud_search" -> YueEcosystemBridge.soundcloud(ctx, "search", query = query, kind = kind.ifBlank { "tracks" }, autoPlay = autoPlay)
            "soundcloud_feed" -> YueEcosystemBridge.soundcloud(ctx, "feed", autoPlay = autoPlay)
            "soundcloud_charts" -> YueEcosystemBridge.soundcloud(ctx, "charts", autoPlay = autoPlay)
            "soundcloud_mixed" -> YueEcosystemBridge.soundcloud(ctx, "mixed", autoPlay = autoPlay)
            "soundcloud_station" -> YueEcosystemBridge.soundcloud(ctx, "station", query = query, trackId = trackId, userId = userId)
            "soundcloud_playlist" -> YueEcosystemBridge.soundcloud(ctx, "playlist_play", query = query.ifBlank { playlist }, playlistId = playlistId)
            "soundcloud_like" -> YueEcosystemBridge.soundcloud(ctx, "like", trackId = trackId)
            "soundcloud_repost" -> YueEcosystemBridge.soundcloud(
                ctx, "repost", trackId = trackId,
                value = !(cancel || source.equals("off", true) || query.equals("off", true))
            )
            "soundcloud_unrepost" -> YueEcosystemBridge.soundcloud(ctx, "repost", trackId = trackId, value = false)
            "soundcloud_follow" -> YueEcosystemBridge.soundcloud(
                ctx, "follow", userId = userId,
                value = !(cancel || source.equals("off", true) || query.equals("off", true))
            )
            "soundcloud_unfollow" -> YueEcosystemBridge.soundcloud(ctx, "follow", userId = userId, value = false)
            "play_artist" -> YueEcosystemBridge.playArtist(ctx, query, shuffle)
            "play_album" -> YueEcosystemBridge.playAlbum(ctx, query, shuffle)
            "play_show" -> YueEcosystemBridge.playShow(ctx, query, shuffle)
            "play_channel" -> YueEcosystemBridge.playChannel(ctx, query.ifBlank { source })
            "audio_info" -> YueEcosystemBridge.audioInfo(ctx)
            "download_song" -> YueEcosystemBridge.downloadTrack(ctx, "song", query)
            "download_playlist" -> YueEcosystemBridge.downloadTrack(ctx, "playlist", playlist.ifBlank { query })
            "download_video" -> YueEcosystemBridge.downloadTrack(
                ctx, "video", query,
                maxHeight = if (index in 480..2160) index else 720
            )
            "meditation_status" -> YueEcosystemBridge.meditation(ctx, "status")
            "meditation_combo" -> YueEcosystemBridge.meditation(ctx, "combo", id = query)
            "meditation_channel" -> YueEcosystemBridge.meditation(ctx, "channel", id = query, volume = ambientVolume)
            "meditation_toggle" -> YueEcosystemBridge.meditation(ctx, "toggle", id = query)
            "meditation_stop" -> YueEcosystemBridge.meditation(ctx, "stop")
            "iptv_list" -> YueEcosystemBridge.iptv(ctx, "list", query)
            "iptv_play" -> YueEcosystemBridge.iptv(ctx, "play", query)
            "iptv_open" -> YueEcosystemBridge.iptv(ctx, "open")
            "connect_status" -> YueEcosystemBridge.connect(ctx, "status")
            "connect_devices" -> YueEcosystemBridge.connect(ctx, "devices")
            "connect_handoff" -> YueEcosystemBridge.connect(ctx, "handoff", deviceId = deviceId)
            "connect_disconnect" -> YueEcosystemBridge.connect(ctx, "disconnect")
            "app_setting" -> YueEcosystemBridge.appSetting(ctx, key = source.ifBlank { kind }, value = query)
            "profile_info" -> YueEcosystemBridge.companionInfo(ctx, "profile")
            "tarot" -> YueEcosystemBridge.companionInfo(ctx, "tarot")
            "playlist_list" -> YueEcosystemBridge.playlist(ctx, "list", "")
            "playlist_show", "playlist_play", "playlist_delete" ->
                YueEcosystemBridge.playlist(ctx, act.removePrefix("playlist_"), plName)
            "playlist_create" -> YueEcosystemBridge.playlist(ctx, "create", plName, song = if (playlist.isBlank()) "" else query)
            "playlist_add" -> YueEcosystemBridge.playlist(ctx, "add", playlist, song = query)
            "playlist_remove" -> YueEcosystemBridge.playlist(ctx, "remove", playlist, song = query)
            "playlist_rename" -> YueEcosystemBridge.playlist(ctx, "rename", plName, newName = newName)
            "volume", "speed", "crossfade", "seek_to" -> YueEcosystemBridge.playerOption(ctx, act, query)
            "lyrics" -> YueEcosystemBridge.lyrics(ctx)
            "vault_play", "play_vault", "vault" -> {
                val src = source.ifBlank { query }
                val q = if (source.isNotBlank()) query else ""
                YueEcosystemBridge.playVault(ctx, src, q, shuffle, autoPlay)
            }
            "set_eq", "eq", "audio_fx", "sound_effect" ->
                YueEcosystemBridge.setAudioEffect(ctx, query)
            "browse", "browse_library", "library" -> {
                val lowerQ = query.lowercase(Locale.ROOT)
                if (lowerQ.contains("mới") || lowerQ.contains("moi") || lowerQ.contains("newest") || lowerQ.contains("latest") || lowerQ.contains("new release")) {
                    YueEcosystemBridge.playNewestSongs(ctx, autoPlay)
                } else {
                    val sec = when {
                        lowerQ.contains("yêu thích") || lowerQ.contains("yeu thich") || lowerQ.contains("fav") -> "favorites"
                        lowerQ.contains("lịch sử") || lowerQ.contains("lich su") || lowerQ.contains("hist") -> "history"
                        lowerQ.contains("bxh") || lowerQ.contains("xếp hạng") || lowerQ.contains("chart") -> "charts"
                        lowerQ.contains("show") || lowerQ.contains("phim") || lowerQ.contains("ost") -> "shows"
                        else -> "playlists"
                    }
                    YueEcosystemBridge.browseNhacQuan(ctx, sec, query, autoPlay)
                }
            }
            "play_newest", "newest", "latest" -> YueEcosystemBridge.playNewestSongs(ctx, autoPlay = true)
            "navigate", "open_screen", "screen" -> YueEcosystemBridge.openNhacQuanScreen(ctx, query)
            "ask_triam", "triam", "playlist" -> YueEcosystemBridge.askTriAm(ctx, query, autoPlay, savePlaylist)
            "toggle_favorite", "favorite", "fav" -> YueEcosystemBridge.setFavorite(ctx, null)
            "seek_offset", "seek" -> {
                val secs = if (deltaSeconds != 0) deltaSeconds else query.trim().toIntOrNull() ?: 15
                YueEcosystemBridge.seekPlayback(ctx, secs * 1000L)
            }
            "sleep_timer", "timer" -> {
                val mins = if (minutes > 0) minutes else query.trim().toIntOrNull() ?: 0
                YueEcosystemBridge.setSleepTimer(ctx, mins, cancel || (mins <= 0 && !endOfTrack), endOfTrack)
            }
            "queue" -> {
                val idx = if (index > 0) index else query.trim().toIntOrNull() ?: -1
                YueEcosystemBridge.manageQueue(ctx, idx)
            }
            else -> YueEcosystemBridge.playSong(ctx, query)
        }
        return wrapOutcome(out)
    }

    private fun wrapOutcome(out: YueEcosystemBridge.BridgeOutcome): ToolExecResult {
        val payload = JSONObject(out.rawJson.toString())
            .put("ok", out.ok)
            .put("message", out.message)
            .put("starts_music", out.startsMusic && out.rawJson.has("playState"))
        return ToolExecResult(payload, out.card)
    }

    internal fun executeTppiBridge(
        ctx: Context,
        action: String,
        enabled: Boolean? = null,
        limit: Int = -1,
        days: Int = -1,
        packageName: String = "",
        screen: String = ""
    ): ToolExecResult {
        val act = action.trim().lowercase(Locale.ROOT)
        val out = when (act) {
            "", "snapshot", "get_snapshot_all", "all", "overview" -> YueTppiBridge.getSnapshotAll(ctx)
            "realtime", "get_realtime", "status", "now" -> YueTppiBridge.getRealtime(ctx)
            "health", "get_health", "soh" -> YueTppiBridge.getHealth(ctx)
            "prediction", "get_prediction", "predict" -> YueTppiBridge.getPrediction(ctx)
            "advice", "get_advice" -> YueTppiBridge.getAdvice(ctx)
            "bms", "get_bms" -> YueTppiBridge.getBms(ctx)
            "sessions", "get_recent_sessions", "recent_sessions" ->
                YueTppiBridge.getRecentSessions(ctx, if (limit in 1..10) limit else 5)
            "thermal", "get_thermal_summary", "thermal_summary" ->
                YueTppiBridge.getThermalSummary(ctx, if (days in 1..30) days else 7)
            "app_activity", "get_app_activity", "apps", "drain" ->
                YueTppiBridge.getAppActivity(ctx, if (limit in 1..10) limit else 5)
            "standby", "get_standby_audit", "standby_audit" -> YueTppiBridge.getStandbyAudit(ctx)
            "cutoff", "get_cutoff_status", "cutoff_status" -> YueTppiBridge.getCutoffStatus(ctx)
            "set_smart_charge" -> YueTppiBridge.setSmartCharge(ctx, enabled ?: true)
            "set_overnight_protection" -> YueTppiBridge.setOvernightProtection(ctx, enabled ?: true)
            "set_charge_turbo" -> YueTppiBridge.setChargeTurbo(ctx, enabled ?: true)
            "set_bypass_charging" -> YueTppiBridge.setBypassCharging(ctx, enabled ?: true)
            "set_hardware_cutoff" -> YueTppiBridge.setHardwareCutoff(ctx, enabled ?: true)
            "set_charge_limit" -> YueTppiBridge.setChargeLimit(ctx, limit)
            "trigger_cooling", "cooling" -> YueTppiBridge.triggerCooling(ctx)
            "freeze_app", "freeze" -> YueTppiBridge.freezeApp(ctx, packageName)
            "open_screen", "navigate" -> YueTppiBridge.openScreen(ctx, screen.ifBlank { "dashboard" })
            else -> YueTppiBridge.BridgeOutcome(false, "Hành động TPPI không hợp lệ: $act")
        }
        return wrapTppiOutcome(out)
    }

    private fun wrapTppiOutcome(out: YueTppiBridge.BridgeOutcome): ToolExecResult {
        val payload = JSONObject(out.rawJson.toString())
            .put("ok", out.ok)
            .put("message", out.message)
        return ToolExecResult(payload, out.card)
    }

    private val CHIEU_AM_ACTIONS = setOf("chieu_am_search", "chieu_am", "chieu_anh", "youtube_search")

    /** Overrides the model when it picks YouTube for a plain song request, or the catalog for an MV. */
    internal fun resolveMusicAction(action: String, userText: String, previousUser: String): String {
        val act = action.trim().lowercase(Locale.ROOT)
        if (userText.isBlank()) return act
        val chieuAm = YueMusicRouting.wantsChieuAm(userText, previousUser)
        return when {
            act in CHIEU_AM_ACTIONS && !chieuAm -> "play_song"
            (act == "play_song" || act == "play") && chieuAm -> "chieu_am_search"
            else -> act
        }
    }

    internal fun weatherCardMeta(
        w: YueWeatherHelper.WeatherBrief,
        condition: String,
        source: String,
        daily: org.json.JSONArray?
    ): String {
        val meta = JSONObject()
            .put("wmo", w.wmoCode)
            .put("temp_c", w.tempC)
            .put("feels_c", w.feelsC)
            .put("humidity", w.humidity)
            .put("min_c", w.minC)
            .put("max_c", w.maxC)
            .put("rain_pct", w.rainChancePct)
            .put("condition", condition)
            .put("source", source)
        if (daily != null && daily.length() > 0) meta.put("daily", daily)
        return meta.toString()
    }

    private fun getPlaceWeather(place: String): ToolExecResult {
        val isVi = Locale.getDefault().language.equals("vi", ignoreCase = true)
        val w = YueWeatherHelper.weatherForPlace(place)
            ?: return ToolExecResult(JSONObject().put("ok", false).put("error", "Place not found or weather service unreachable: $place. Try the parent city name."))
        val cond = w.conditionText(isVi)
        val payload = JSONObject().put("ok", true).put("place", w.city).put("temp_c", w.tempC).put("feels_c", w.feelsC)
            .put("humidity", w.humidity).put("condition", cond)
        val daily = YueWeatherHelper.dailyForecast(w.latitude, w.longitude, isVi)?.also { payload.put("daily", it) }
        return ToolExecResult(
            payload,
            AgentActionCard(
                kind = "weather",
                title = w.city,
                subtitle = "${w.tempC}\u00B0C \u2022 $cond",
                metaJson = weatherCardMeta(w, cond, "", daily)
            )
        )
    }

    private fun getCurrentLocationWeather(ctx: Context, forceRefresh: Boolean): ToolExecResult {
        val isVi = Locale.getDefault().language.equals("vi", ignoreCase = true)
        val hasPerm = YueWeatherHelper.hasLocationPermission(ctx)
        val svcEnabled = YueWeatherHelper.isLocationServiceEnabled(ctx)
        val brief = YueWeatherHelper.refreshIfStale(ctx, forceRefresh = forceRefresh)
        val payload = JSONObject()
            .put("ok", brief != null)
            .put("has_location_permission", hasPerm)
            .put("location_service_enabled", svcEnabled)
            .put("used_device_location", brief?.usedDeviceLocation ?: false)
            .put("city", brief?.city.orEmpty())
            .put("latitude", if (brief != null && !brief.latitude.isNaN()) brief.latitude else JSONObject.NULL)
            .put("longitude", if (brief != null && !brief.longitude.isNaN()) brief.longitude else JSONObject.NULL)
            .put("temp_c", brief?.tempC ?: 0)
            .put("feels_c", brief?.feelsC ?: 0)
            .put("humidity", brief?.humidity ?: 0)
            .put("min_c", brief?.minC ?: 0)
            .put("max_c", brief?.maxC ?: 0)
            .put("rain_chance_pct", brief?.rainChancePct ?: 0)
            .put("condition", brief?.conditionText(isVi).orEmpty())
            .put("summary", brief?.promptLine().orEmpty())
        val daily = if (brief != null && !brief.latitude.isNaN()) {
            YueWeatherHelper.dailyForecast(brief.latitude, brief.longitude, isVi)?.also { payload.put("daily", it) }
        } else {
            null
        }

        if (brief == null) {
            val title = if (isVi) "Chưa thể định vị" else "Unable to locate"
            val sub = when {
                !hasPerm -> if (isVi) "Chưa có quyền Vị trí cho Yue" else "Location permission not granted"
                !svcEnabled -> if (isVi) "GPS/Vị trí trên máy đang tắt" else "Device GPS/Location is OFF"
                else -> if (isVi) "Kiểm tra kết nối mạng hoặc GPS" else "Check network or GPS connection"
            }
            return ToolExecResult(payload, AgentActionCard("device", title, sub))
        }
        val locLabel = brief.city.ifBlank {
            if (isVi) "Khu vực hiện tại" else "Current area"
        }
        val sourceTag = when {
            brief.usedDeviceLocation -> if (isVi) "GPS/Thiết bị" else "GPS/Device"
            !hasPerm -> if (isVi) "IP (chưa cấp quyền vị trí)" else "IP (no location permission)"
            !svcEnabled -> if (isVi) "IP (GPS máy đang tắt)" else "IP (GPS OFF)"
            else -> if (isVi) "Ước lượng IP" else "IP estimate"
        }
        val cond = brief.conditionText(isVi)
        val subtitle = "${brief.tempC}\u00B0C \u2022 $cond \u2022 $sourceTag"
        return ToolExecResult(
            payload,
            AgentActionCard(
                kind = "weather",
                title = locLabel,
                subtitle = subtitle,
                metaJson = weatherCardMeta(brief, cond, sourceTag, daily)
            )
        )
    }
}
