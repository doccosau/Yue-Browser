package vn.tp.yue.ai

import android.content.Context
import org.json.JSONObject
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.ai.YueLocalActionRouter.RouteResult
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 0-API-key offline skill engine for A Yue.
 *
 * Reuses existing local engines ([YueLunar], [YueTuVi], [YueReminders], [YuePageWatch],
 * [YuePrefsClient], [YueWeatherHelper]) and the P-256 signed skill cache from [YueSkillHub]
 * so more than half of A Yue's skills work cleanly without an API key, with zero new
 * permissions and minimal APK footprint.
 */
object YueOfflineSkillEngine {

    const val INTERNAL_AI_SETTINGS_URI = "yue-internal://ai-settings"
    const val INTERNAL_DEVICE_SETTING_PREFIX = "yue-internal://device-setting/"

    val PLAYBOOK_SKILL_NAMES: Set<String> = setOf(
        "yue_browser_expert",
        "tich_phong_ecosystem",
        "honor_notifications",
        "honor_china_rom",
        "honor_battery_heat",
        "device_troubleshooter_pro"
    )

    private val DIACRITICS_RE = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val DATE_FULL_RE = Regex("""\b(\d{1,2})\s*[/\-]\s*(\d{1,2})(?:\s*[/\-]\s*(\d{4}))?\b""")
    private val YEAR_4_RE = Regex("""\b(19[3-9]\d|20[0-2]\d)\b""")
    private val HOUR_EXPLICIT_RE = Regex("""\b([01]?\d|2[0-3])\s*(?:h|gio|:)\s*([0-5]\d)?\b""")

    private val LUNAR_CUE_RE = Regex("""\b(am lich|lich am|ngay am|duong lich|doi ngay|ram thang|ngay ram|ram nay|ram toi|mung 1|mung mot|tet nguyen dan)\b""")
    private val GOOD_DAY_CUE_RE = Regex("""\b(xem ngay lanh|xem ngay tot|ngay lanh|ngay tot|chon ngay|gio hoang dao|good days?|auspicious days?)\b""")
    private val GOOD_DAY_PURPOSE_RE = Regex("""\b(khai truong|mo hang|kinh doanh|cuoi hoi|cuoi|dong tho|xay nha|nhap trach|xuat hanh|ky hop dong)\b""")
    private val TUVI_CUE_RE = Regex("""\b(tu vi|la so|tu tru|ban menh|menh gi|nap am|tam tai|kim lau|hoang oc|thai tue|xem han|van han)\b""")
    private val REMINDER_LIST_RE = Regex("""^(?:xem|danh sach|liet ke|kiem tra|co)\s+(?:cac\s+)?(?:loi\s+)?nhac(?:\s+viec)?(?:\s+nao|\s+gi)?\s*$""")
    private val REMINDER_CANCEL_RE = Regex("""^(?:huy|xoa|bo|cancel|delete)\s+(?:loi\s+)?nhac(?:\s+viec)?\s*(?:#|so\s*)?(\d+)\s*$""")
    private val REMINDER_ADD_RE = Regex("""^(?:nhac\s+(?:anh|em|toi|minh|giup|ho)(?:\s+voi)?|dat\s+(?:loi\s+)?nhac|dung\s+quen|len\s+lich|remind\s+me)\s+(.+)$""")
    private val SCHEDULE_REPEAT_DAILY_RE = Regex("""\b(moi\s+(?:ngay|sang|trua|chieu|toi)|hang\s+ngay|daily|every\s+day)\b""")
    private val SCHEDULE_REPEAT_WEEKLY_RE = Regex("""\b(moi\s+tuan|hang\s+tuan|weekly|every\s+week)\b""")
    private val SCHEDULE_REPEAT_MONTHLY_RE = Regex("""\b(moi\s+thang|hang\s+thang|monthly|every\s+month)\b""")
    private val SCHEDULE_AI_CUE_RE = Regex("""\b(tom tat|tim kiem|tra cuu|kiem tra|cap nhat|bao cao|tin tuc|gia vang|ty gia|thoi tiet|phan tich|check|summarize|search)\b""")
    private val ZERO_KEY_WEB_RE = Regex("""\b(tim kiem|tim hieu|tra cuu|search|gia vang|ty gia|gia bao nhieu|tin tuc|moi nhat|hom nay|review|danh gia|la ai|o dau)\b""")
    private val WATCH_LIST_RE = Regex("""^(?:xem|danh sach|liet ke)\s+(?:cac\s+)?(?:trang\s+)?theo\s+doi\s*$""")
    private val WATCH_REMOVE_RE = Regex("""^(?:ngung|huy|xoa|tat|stop|unwatch)\s+(?:theo\s+doi(?:\s+trang)?)\s*(?:#|so\s*)?(\d+)\s*$""")
    private val WATCH_ADD_RE = Regex("""\b(theo doi trang|theo doi|bao(?: anh| em| minh| toi)? khi)\b""")
    private val SEARCH_BOOKMARK_RE = Regex("""^(?:tim|kiem|tra)\s+(?:dau trang|bookmark|bookmarks?)\s+(.+)$""")
    private val SEARCH_HISTORY_RE = Regex("""^(?:tim|kiem|tra)\s+(?:lich su|history)\s+(.+)$""")
    private val TAB_LIST_RE = Regex("""^(?:dang mo may tab|co may tab|danh sach tab|xem cac tab|open tabs)\s*\??$""")
    private val WEATHER_CUE_RE = Regex("""\b(thoi tiet|troi hom nay|co mua khong|nhiet do)\b""")

    private fun norm(s: String): String {
        val decomposed = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return DIACRITICS_RE.replace(decomposed, "")
            .replace('đ', 'd')
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Quick check used by [YueLocalActionRouter.looksLocalClause] so multi-clause
     * commands can also recognize offline skill clauses safely.
     */
    fun looksLikeEngineClause(clause: String): Boolean {
        val n = norm(clause)
        if (n.isEmpty()) return false
        return REMINDER_LIST_RE.matches(n) || REMINDER_CANCEL_RE.matches(n) ||
            REMINDER_ADD_RE.matches(n) || WATCH_LIST_RE.matches(n) || WATCH_REMOVE_RE.matches(n) ||
            GOOD_DAY_CUE_RE.containsMatchIn(n) || TAB_LIST_RE.matches(n)
    }

    /**
     * Engine-backed offline skills that ALWAYS run before the cloud LLM (0 token, instant),
     * even when the user has configured an API key.
     */
    fun tryHandleEngineSkill(
        ctx: Context,
        rawInput: String,
        pageUrl: String = "",
        pageTitle: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): RouteResult.Handled? {
        val input = rawInput.trim()
        val n = norm(input)
        if (n.isEmpty()) return null

        handleReminderCommand(ctx, input, n, nowMs)?.let { return it }
        handlePageWatchCommand(ctx, input, n, pageUrl, pageTitle)?.let { return it }
        handleBrowserSearch(ctx, input, n)?.let { return it }
        handleGoodDays(n, nowMs)?.let { return it }
        handleLunarConversion(n, nowMs)?.let { return it }
        handleTuVi(n, nowMs)?.let { return it }
        return null
    }

    /**
     * Free 0-key live web search fallback when no API key is configured: calls
     * [YueAgentTools.webSearch] directly and returns clickable web cards.
     */
    fun tryHandleZeroKeyWebSearch(ctx: Context, rawInput: String): RouteResult.Handled? {
        val clean = rawInput.trim()
        if (clean.length < 6) return null
        if (YueAiEcosystemKnowledge.isYueEcosystemQuery(clean)) return null
        if (!ZERO_KEY_WEB_RE.containsMatchIn(norm(clean))) return null
        val res = runCatching { YueAgentTools.webSearch(ctx, clean) }.getOrNull() ?: return null
        if (!res.json.optBoolean("ok", false)) return null
        val arr = res.json.optJSONArray("results") ?: return null
        if (arr.length() == 0) return null
        val cards = ArrayList<AgentActionCard>(3)
        val text = buildString {
            append("K\u1EBFt qu\u1EA3 t\u00ECm web nhanh (0 API key):\n")
            for (i in 0 until minOf(arr.length(), 3)) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("title").trim()
                val url = item.optString("url").trim()
                val snippet = item.optString("snippet").ifBlank { item.optString("description") }
                    .trim().replace(Regex("\\s+"), " ").take(180)
                append("${i + 1}. **${title.ifBlank { url }}**")
                if (snippet.isNotEmpty()) append(": $snippet")
                append("\n")
                if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                    cards.add(AgentActionCard("web", title.ifBlank { url }, url, actionUrl = url))
                }
            }
            append("\n(Nh\u1EADp API key mi\u1EC5n ph\u00ED \u0111\u1EC3 A Yue t\u1ED5ng h\u1EE3p v\u00E0 ph\u00E2n t\u00EDch s\u00E2u h\u01A1n.)")
        }
        return RouteResult.Handled(text, card = cards.firstOrNull(), extraCards = cards.drop(1))
    }

    /**
     * Cached weather reply used ONLY when no API key is configured (so Pro users
     * with a key still get live weather tool calls & rich analysis).
     */
    fun tryHandleNoKeyWeather(ctx: Context, rawInput: String): RouteResult.Handled? {
        val n = norm(rawInput)
        if (!WEATHER_CUE_RE.containsMatchIn(n)) return null
        val brief = YueWeatherHelper.getCachedBrief(ctx) ?: return null
        val text = "Th\u1EDDi ti\u1EBFt g\u1EA7n nh\u1EA5t tr\u00EAn m\u00E1y:\n${brief.promptLine()}\n(Nh\u1EADp API key \u0111\u1EC3 c\u1EADp nh\u1EADt tr\u1EF1c ti\u1EBFp & ph\u00E2n t\u00EDch s\u00E2u h\u01A1n.)"
        return RouteResult.Handled(text, AgentActionCard("weather", brief.city.ifBlank { "Th\u1EDDi ti\u1EBFt" }, "${brief.tempC}\u00B0C \u2022 ${brief.conditionText(true)}"))
    }

    /**
     * Formats one of the 6 static-knowledge skills directly from [matchedSkills]
     * (populated from the P-256 signed [YueSkillHub] cache / local DB), stripping
     * LLM-only tool directives and attaching safe action cards.
     *
     * Called ONLY when `!hasAnyApiKey` so users with an API key get full LLM answers.
     */
    fun tryAnswerPlaybook(
        ctx: Context,
        matchedSkills: List<YueAiRepository.AiSkill>,
        rawInput: String
    ): RouteResult.Handled? {
        val skill = matchedSkills.firstOrNull { it.name in PLAYBOOK_SKILL_NAMES } ?: return null
        val cleaned = formatPlaybookForUser(skill.instructions)
        if (cleaned.isBlank()) return null
        val n = norm(rawInput)
        val cards = buildPlaybookCards(skill.name, n)
        val header = playbookDisplayTitle(skill.name)
        val reply = "$header (ch\u1EBF \u0111\u1ED9 0 API key):\n\n$cleaned\n\n(C\u1EA7n t\u01B0 v\u1EA5n s\u00E2u theo t\u00ECnh hu\u1ED1ng ri\u00EAng? Nh\u1EADp API key mi\u1EC5n ph\u00ED \u0111\u1EC3 m\u1EDF ch\u1EBF \u0111\u1ED9 Pro.)"
        return RouteResult.Handled(reply, card = cards.firstOrNull(), extraCards = cards.drop(1))
    }

    /**
     * Friendly upgrade response when `!hasAnyApiKey` and the user asks an open-ended
     * Group B question or attaches an image for Vision translation.
     */
    fun buildNoKeyUpgradeResult(hasImage: Boolean): RouteResult.Handled {
        val text = if (hasImage) {
            "Ph\u00E2n t\u00EDch & d\u1ECBch \u1EA3nh tr\u1EF1c ti\u1EBFp c\u1EA7n ch\u1EBF \u0111\u1ED9 Pro (API key Gemini ho\u1EB7c Groq mi\u1EC5n ph\u00ED).\n\nB\u1EA1n v\u1EABn c\u00F3 th\u1EC3 d\u00F9ng ngay kh\u00F4ng c\u1EA7n key: l\u1ECBch \u00E2m, ng\u00E0y l\u00E0nh, t\u1EED vi, nh\u1EAFc vi\u1EC7c, theo d\u00F5i trang, macro, \u0111\u00E8n pin, \u00E2m l\u01B0\u1EE3ng, YOYO v\u00E0 c\u1EA9m nang Honor/Yue."
        } else {
            "C\u00E2u h\u1ECFi n\u00E0y c\u1EA7n suy lu\u1EADn m\u1EDF n\u00EAn h\u00E3y nh\u1EADp API key mi\u1EC5n ph\u00ED (Gemini ho\u1EB7c Groq) \u0111\u1EC3 m\u1EDF ch\u1EBF \u0111\u1ED9 Pro.\n\nKh\u00F4ng c\u1EA7n key, A Yue v\u1EABn l\u00E0m ngay \u0111\u01B0\u1EE3c: l\u1ECBch \u00E2m, xem ng\u00E0y l\u00E0nh, t\u1EED vi, nh\u1EAFc vi\u1EC7c, theo d\u00F5i trang, macro, YOYO, l\u1EC7nh m\u00E1y v\u00E0 c\u1EA9m nang Honor/Yue."
        }
        val card = AgentActionCard(
            kind = "skill",
            title = "Nh\u1EADp API key (Ch\u1EBF \u0111\u1ED9 Pro)",
            subtitle = "M\u1EDF kh\u00F3a h\u1ECFi \u0111\u00E1p s\u00E2u, vi\u1EBFt l\u00E1ch v\u00E0 d\u1ECBch \u1EA3nh",
            actionUrl = INTERNAL_AI_SETTINGS_URI
        )
        return RouteResult.Handled(text, card)
    }

    // --- Lunar conversion (lunar_calendar_helper) ---

    internal fun handleLunarConversion(normInput: String, nowMs: Long): RouteResult.Handled? {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val curYear = cal.get(Calendar.YEAR)
        val curMonth = cal.get(Calendar.MONTH) + 1
        val curDay = cal.get(Calendar.DAY_OF_MONTH)

        // Special lunar milestones: ram thang nay/toi, mung 1 toi, tet nguyen dan
        if (Regex("""\b(ram thang nay|ram nay|ram toi|ngay ram)\b""").containsMatchIn(normInput)) {
            val todayL = YueLunar.solarToLunar(curDay, curMonth, curYear)
            var tMonth = todayL.month
            var tYear = todayL.year
            if (todayL.day > 15) {
                tMonth += 1
                if (tMonth > 12) { tMonth = 1; tYear += 1 }
            }
            val solar = YueLunar.lunarToSolar(15, tMonth, tYear, false) ?: return null
            return formatSingleLunarResult(solar.first, solar.second, solar.third, "R\u1EB1m th\u00E1ng $tMonth/$tYear \u00E2m l\u1ECBch")
        }
        if (Regex("""\b(mung 1|mung mot)\b""").containsMatchIn(normInput) &&
            (normInput.contains("toi") || normInput.contains("sap") || normInput.contains("thang sau") || normInput.contains("thang nay"))) {
            val todayL = YueLunar.solarToLunar(curDay, curMonth, curYear)
            var tMonth = todayL.month + 1
            var tYear = todayL.year
            if (tMonth > 12) { tMonth = 1; tYear += 1 }
            val solar = YueLunar.lunarToSolar(1, tMonth, tYear, false) ?: return null
            return formatSingleLunarResult(solar.first, solar.second, solar.third, "M\u00F9ng 1 th\u00E1ng $tMonth/$tYear \u00E2m l\u1ECBch")
        }
        if (normInput.contains("tet nguyen dan")) {
            val todayL = YueLunar.solarToLunar(curDay, curMonth, curYear)
            val tYear = if (todayL.month == 1 && todayL.day <= 3) todayL.year else todayL.year + 1
            val solar = YueLunar.lunarToSolar(1, 1, tYear, false) ?: return null
            return formatSingleLunarResult(solar.first, solar.second, solar.third, "M\u00F9ng 1 T\u1EBFt ${YueLunar.yearCanChi(tYear)}")
        }

        // Explicit date conversion dd/mm[/yyyy]
        if (!LUNAR_CUE_RE.containsMatchIn(normInput)) return null
        val dm = DATE_FULL_RE.find(normInput) ?: return null
        val d = dm.groupValues[1].toIntOrNull() ?: return null
        val m = dm.groupValues[2].toIntOrNull() ?: return null
        val y = dm.groupValues[3].toIntOrNull() ?: if (normInput.contains("nam sau")) curYear + 1 else curYear
        if (y !in 1800..2199 || m !in 1..12 || d !in 1..31) return null

        val isLunarInput = Regex("""\b(am sang duong|ngay am|am lich|thang .* am|nhuan)\b""").containsMatchIn(normInput) &&
            !normInput.contains("duong sang am")
        val isLeap = normInput.contains("nhuan")
        val solar = if (isLunarInput) {
            YueLunar.lunarToSolar(d, m, y, isLeap)
                ?: return RouteResult.Handled("Ng\u00E0y \u00E2m l\u1ECBch $d/$m/$y kh\u00F4ng t\u1ED3n t\u1EA1i (ki\u1EC3m tra th\u00E1ng nhu\u1EADn ho\u1EB7c ng\u00E0y 30).")
        } else {
            if (YueLunar.jdToDate(YueLunar.jdFromDate(d, m, y)) != Triple(d, m, y)) {
                return RouteResult.Handled("Ng\u00E0y d\u01B0\u01A1ng l\u1ECBch $d/$m/$y kh\u00F4ng h\u1EE3p l\u1EC7.")
            }
            Triple(d, m, y)
        }
        return formatSingleLunarResult(solar.first, solar.second, solar.third, null)
    }

    private fun formatSingleLunarResult(dd: Int, mm: Int, yy: Int, heading: String?): RouteResult.Handled {
        val info = YueLunar.describe(dd, mm, yy).put("ok", true)
        val hoursArr = info.optJSONArray("auspicious_hours")
        val hours = if (hoursArr != null && hoursArr.length() > 0) {
            (0 until minOf(hoursArr.length(), 6)).joinToString(", ") { hoursArr.optString(it) }
        } else ""
        val hdLabel = if (info.optBoolean("hoang_dao")) {
            "Ho\u00E0ng \u0111\u1EA1o (${info.optString("hoang_dao_star")})"
        } else {
            "H\u1EAFc \u0111\u1EA1o (${info.optString("hoang_dao_star")})"
        }
        val text = buildString {
            if (!heading.isNullOrBlank()) append("$heading:\n")
            append("${info.optString("weekday")}, ${info.optString("solar")} d\u01B0\u01A1ng l\u1ECBch = **${info.optString("lunar")}**\n")
            append("Can chi: ng\u00E0y ${info.optString("day_can_chi")}, th\u00E1ng ${info.optString("month_can_chi")}, n\u0103m ${info.optString("year_can_chi")}\n")
            append("N\u1EA1p \u00E2m: ${info.optString("nap_am")} (${info.optString("nap_am_element")}) | Tr\u1EF1c ${info.optString("truc")} | $hdLabel | Ti\u1EBFt ${info.optString("solar_term")}")
            if (hours.isNotBlank()) append("\nGi\u1EDD ho\u00E0ng \u0111\u1EA1o: $hours")
        }
        val card = AgentActionCard(
            kind = "lunar",
            title = info.optString("lunar"),
            subtitle = "${info.optString("weekday")}, ${info.optString("solar")}",
            metaJson = info.toString()
        )
        return RouteResult.Handled(text, card)
    }

    // --- Auspicious day selector (xem_ngay_lanh) ---

    internal fun handleGoodDays(normInput: String, nowMs: Long): RouteResult.Handled? {
        if (!GOOD_DAY_CUE_RE.containsMatchIn(normInput) && !GOOD_DAY_PURPOSE_RE.containsMatchIn(normInput)) {
            return null
        }
        // Only trigger on purpose words if the user is clearly asking about a date/day
        if (!GOOD_DAY_CUE_RE.containsMatchIn(normInput) && !normInput.contains("ngay")) {
            return null
        }
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val spanDays = when {
            normInput.contains("thang") || normInput.contains("month") -> 30
            normInput.contains("tuan") || normInput.contains("week") -> 7
            else -> 14
        }
        val purpose = GOOD_DAY_PURPOSE_RE.find(normInput)?.value.orEmpty()
        val birthYear = Regex("""(?:sinh\s+nam|nam\s+sinh|tuoi)\s*(\d{4})""").find(normInput)?.groupValues?.get(1)?.toIntOrNull()
            ?: 0
        val goodDays = YueLunar.findGoodDays(
            cal.get(Calendar.DAY_OF_MONTH),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.YEAR),
            spanDays = spanDays,
            purpose = purpose,
            birthYear = birthYear
        )
        if (goodDays.length() == 0) return null
        val purposeLabel = if (purpose.isNotBlank()) " cho \"$purpose\"" else ""
        val birthLabel = if (birthYear in 1900..2100) " (l\u1ECDc xung tu\u1ED5i $birthYear)" else ""
        val text = buildString {
            append("Top ng\u00E0y t\u1ED1t trong $spanDays ng\u00E0y t\u1EDBi$purposeLabel$birthLabel:\n")
            for (i in 0 until goodDays.length()) {
                val obj = goodDays.optJSONObject(i) ?: continue
                append("${i + 1}. **${obj.optString("weekday")}, ${obj.optString("solar")}** (\u00C2m: ${obj.optString("lunar")}) - ${obj.optString("notes")}\n")
            }
            append("(Th\u00F4ng tin mang t\u00EDnh tham kh\u1EA3o v\u0103n h\u00F3a d\u00E2n gian.)")
        }
        val first = goodDays.optJSONObject(0) ?: return RouteResult.Handled(text)
        val payload = JSONObject()
            .put("ok", true)
            .put("mode", "find_good_days")
            .put("purpose", purpose)
            .put("good_days", goodDays)
        val card = AgentActionCard(
            kind = "lunar",
            title = "Ng\u00E0y t\u1ED1t: ${first.optString("lunar")}",
            subtitle = "${first.optString("weekday")}, ${first.optString("solar")}",
            metaJson = payload.toString()
        )
        return RouteResult.Handled(text, card)
    }

    // --- Tu Vi & Four Pillars (tu_vi_tu_tru) ---

    internal fun handleTuVi(normInput: String, nowMs: Long): RouteResult.Handled? {
        if (!TUVI_CUE_RE.containsMatchIn(normInput)) return null
        val viewYear = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.YEAR)
        val isLunar = Regex("""\b(am lich|ngay am|am)\b""").containsMatchIn(normInput) && !normInput.contains("duong")
        val isLeap = normInput.contains("nhuan")
        val gender = when {
            Regex("""\b(nu|gai|chi|co)\b""").containsMatchIn(normInput) -> "n\u1EEF"
            Regex("""\b(nam|trai|anh)\b""").containsMatchIn(normInput) -> "nam"
            else -> ""
        }

        val dm = DATE_FULL_RE.find(normInput)
        if (dm != null && dm.groupValues[3].isNotBlank()) {
            val d = dm.groupValues[1].toIntOrNull() ?: return null
            val m = dm.groupValues[2].toIntOrNull() ?: return null
            val y = dm.groupValues[3].toIntOrNull() ?: return null
            if (y !in 1900..2100 || m !in 1..12 || d !in 1..31) return null
            val hour = parseBirthHour(normInput) ?: 12
            val chart = YueTuVi.buildChart(
                dd = d, mm = m, yy = y,
                isLunar = isLunar, leap = isLeap,
                hour = hour, gender = gender, viewYear = viewYear
            )
            if (!chart.optBoolean("ok", false)) {
                return RouteResult.Handled("Ng\u00E0y sinh $d/$m/$y kh\u00F4ng h\u1EE3p l\u1EC7, b\u1EA1n ki\u1EC3m tra l\u1EA1i nh\u00E9.")
            }
            val starsArr = chart.optJSONArray("menh_stars")
            val starsText = if (starsArr != null && starsArr.length() > 0) {
                (0 until starsArr.length()).joinToString(", ") { starsArr.optString(it) }
            } else "V\u00F4 ch\u00EDnh di\u1EC7u"
            val tuTru = chart.optJSONObject("tu_tru")
            val han = chart.optJSONObject("han_nam")
            val text = buildString {
                append("**L\u00E1 s\u1ED1 T\u1EED Vi (0 token)** - Sinh: ${chart.optString("solar_birth")} (\u00C2m: ${chart.optString("lunar_birth")}), gi\u1EDD ${hour}h\n")
                append("B\u1EA3n M\u1EC7nh: **${chart.optString("ban_menh")}** (${chart.optString("menh_element")}) | C\u1EE5c: **${chart.optString("cuc")}**\n")
                append("Cung M\u1EC7nh t\u1EA1i ${chart.optString("menh_chi")}: $starsText | Cung Th\u00E2n: ${chart.optString("than_cung")}\n")
                if (tuTru != null) {
                    append("T\u1EE9 Tr\u1EE5: N\u0103m ${tuTru.optString("year")}, Th\u00E1ng ${tuTru.optString("month")}, Ng\u00E0y ${tuTru.optString("day")}, Gi\u1EDD ${tuTru.optString("hour")}\n")
                }
                if (han != null) {
                    append(formatHanLine(han))
                }
                append("\n(Tham kh\u1EA3o v\u0103n h\u00F3a ph\u01B0\u01A1ng \u0110\u00F4ng; ch\u00FAc b\u1EA1n lu\u00F4n v\u1EEFng t\u00E2m v\u00E0 b\u00ECnh an.)")
            }
            val card = AgentActionCard(
                kind = "tuvi",
                title = "${chart.optString("ban_menh")} \u2022 ${chart.optString("cuc")}",
                subtitle = "M\u1EC7nh ${chart.optString("menh_chi")}: $starsText",
                metaJson = chart.toString()
            )
            return RouteResult.Handled(text, card)
        }

        // Quick year-only lookup (Ban Menh + Han nam)
        val yr = YEAR_4_RE.find(normInput)?.groupValues?.get(1)?.toIntOrNull()
        if (yr != null && yr in 1900..2100) {
            val chart = YueTuVi.buildChart(dd = 1, mm = 6, yy = yr, isLunar = false, hour = 12, gender = gender, viewYear = viewYear)
            if (!chart.optBoolean("ok", false)) return null
            val han = chart.optJSONObject("han_nam")
            val text = buildString {
                append("**Tra nhanh n\u0103m sinh $yr (${YueLunar.yearCanChi(yr)})**\n")
                append("B\u1EA3n M\u1EC7nh N\u1EA1p \u00C2m: **${chart.optString("ban_menh")}** (${chart.optString("menh_element")})\n")
                if (han != null) append(formatHanLine(han))
                append("\n(\u0110\u1EC3 an ch\u00EDnh x\u00E1c 12 cung, h\u00E3y g\u1EEDi \u0111\u1EE7 ng\u00E0y/th\u00E1ng/n\u0103m sinh, gi\u1EDD sinh v\u00E0 gi\u1EDBi t\u00EDnh. V\u00ED d\u1EE5: \"xem t\u1EED vi 15/08/1995 7h nam\".)")
            }
            return RouteResult.Handled(text)
        }

        return RouteResult.Handled(
            "\u0110\u1EC3 an l\u00E1 s\u1ED1 T\u1EED Vi offline ch\u00EDnh x\u00E1c, b\u1EA1n cho m\u00ECnh ng\u00E0y/th\u00E1ng/n\u0103m sinh, gi\u1EDD sinh v\u00E0 gi\u1EDBi t\u00EDnh nh\u00E9.\nV\u00ED d\u1EE5: \"xem t\u1EED vi 15/08/1995 7h nam\" (ho\u1EB7c \"sinh n\u0103m 1995 m\u1EC7nh g\u00EC\")."
        )
    }

    private fun formatHanLine(han: JSONObject): String {
        val tt = if (han.optBoolean("tam_tai")) "Ph\u1EA1m Tam Tai" else "Kh\u00F4ng Tam Tai"
        val kl = if (han.optBoolean("kim_lau")) "Ph\u1EA1m Kim L\u00E2u" else "Kh\u00F4ng Kim L\u00E2u"
        val ho = "${han.optString("hoang_oc")} (${if (han.optBoolean("hoang_oc_good")) "t\u1ED1t" else "n\u00EAn c\u1EA9n tr\u1ECDng"})"
        return "H\u1EA1n n\u0103m ${han.optInt("view_year")} (${han.optString("year_can_chi")}, ${han.optInt("tuoi_mu")} tu\u1ED5i m\u1EE5): $tt | $kl | Hoang \u1ED0c: $ho | ${han.optString("thai_tue")}."
    }

    private fun parseBirthHour(normInput: String): Int? {
        HOUR_EXPLICIT_RE.find(normInput)?.let { return it.groupValues[1].toIntOrNull() }
        val chiHours = listOf(
            "gio ty" to 0, "gio suu" to 2, "gio dan" to 4, "gio mao" to 6,
            "gio thin" to 8, "gio ti" to 10, "gio ngo" to 12, "gio mui" to 14,
            "gio than" to 16, "gio dau" to 18, "gio tuat" to 20, "gio hoi" to 22
        )
        return chiHours.firstOrNull { normInput.contains(it.first) }?.second
    }

    // --- Reminder Keeper (reminder_keeper) ---

    internal fun handleReminderCommand(
        ctx: Context,
        rawInput: String,
        normInput: String,
        nowMs: Long
    ): RouteResult.Handled? {
        if (REMINDER_LIST_RE.matches(normInput)) {
            val items = YueReminders.list(ctx)
            if (items.isEmpty()) {
                return RouteResult.Handled("Hi\u1EC7n ch\u01B0a c\u00F3 l\u1EDDi nh\u1EAFc n\u00E0o \u0111ang ch\u1EDD.")
            }
            val fmt = SimpleDateFormat("EEE dd/MM HH:mm", Locale("vi"))
            val text = buildString {
                append("Danh s\u00E1ch l\u1EDDi nh\u1EAFc (${items.size}):\n")
                for (r in items.take(10)) {
                    append("- #${r.id} [${fmt.format(Date(r.dueMs))}] ${r.text}\n")
                }
                append("(N\u00F3i \"h\u1EE7y nh\u1EAFc <s\u1ED1>\" \u0111\u1EC3 x\u00F3a.)")
            }
            return RouteResult.Handled(text)
        }

        REMINDER_CANCEL_RE.matchEntire(normInput)?.let { m ->
            val id = m.groupValues[1].toLongOrNull() ?: return null
            val ok = YueReminders.cancel(ctx, id)
            return RouteResult.Handled(
                if (ok) "\u0110\u00E3 h\u1EE7y l\u1EDDi nh\u1EAFc #$id." else "Kh\u00F4ng t\u00ECm th\u1EA5y l\u1EDDi nh\u1EAFc #$id."
            )
        }

        val isScheduleLead = Regex("""\b(moi\s+(?:ngay|sang|trua|chieu|toi)|hang\s+ngay|moi\s+tuan|hang\s+tuan|moi\s+thang|hang\s+thang|len\s+lich)\b""").containsMatchIn(normInput)
        val addMatch = REMINDER_ADD_RE.matchEntire(normInput)
        if (addMatch == null && !isScheduleLead) return null
        val tailNorm = addMatch?.groupValues?.get(1) ?: normInput
        if (Regex("""\b(luc nao ranh|khi nao ranh|bua nao)\b""").containsMatchIn(tailNorm)) {
            return RouteResult.Handled("B\u1EA1n mu\u1ED1n m\u00ECnh nh\u1EAFc v\u00E0o gi\u1EDD/ng\u00E0y c\u1EE5 th\u1EC3 n\u00E0o?")
        }
        val dueMs = parseReminderDueMs(tailNorm, nowMs)
            ?: return RouteResult.Handled("M\u00ECnh ch\u01B0a r\u00F5 th\u1EDDi gian. B\u1EA1n n\u00F3i c\u1EE5 th\u1EC3 h\u01A1n nh\u00E9, v\u00ED d\u1EE5: \"nh\u1EAFc anh 15 ph\u00FAt n\u1EEFa u\u1ED1ng n\u01B0\u1EDBc\" ho\u1EB7c \"m\u1ED7i s\u00E1ng 7h t\u00F3m t\u1EAFt gi\u00E1 v\u00E0ng\".")
        val content = cleanReminderBody(rawInput)
        if (content.isBlank()) {
            return RouteResult.Handled("B\u1EA1n mu\u1ED1n m\u00ECnh nh\u1EAFc ho\u1EB7c t\u1EF1 ch\u1EA1y n\u1ED9i dung g\u00EC?")
        }
        val baseRepeat = when {
            SCHEDULE_REPEAT_DAILY_RE.containsMatchIn(normInput) -> "daily"
            SCHEDULE_REPEAT_WEEKLY_RE.containsMatchIn(normInput) -> "weekly"
            SCHEDULE_REPEAT_MONTHLY_RE.containsMatchIn(normInput) -> "monthly"
            else -> ""
        }
        val isAiTask = SCHEDULE_AI_CUE_RE.containsMatchIn(normInput) || normInput.startsWith("len lich")
        val repeatRule = if (isAiTask && baseRepeat.isNotEmpty()) "ai_$baseRepeat" else baseRepeat
        val aiPrompt = if (isAiTask) content else ""
        val saved = YueReminders.add(ctx, content, dueMs, repeatRule = repeatRule, aiPrompt = aiPrompt)
            ?: return RouteResult.Handled("Kh\u00F4ng th\u1EC3 t\u1EA1o l\u1ECBch l\u00FAc n\u00E0y (danh s\u00E1ch c\u00F3 th\u1EC3 \u0111\u00E3 \u0111\u1EA7y).")
        val fmt = SimpleDateFormat("EEEE dd/MM/yyyy 'l\u00FAc' HH:mm", Locale("vi"))
        val repTag = when (repeatRule) {
            "daily", "ai_daily" -> " (h\u00E0ng ng\u00E0y)"
            "weekly", "ai_weekly" -> " (h\u00E0ng tu\u1EA7n)"
            "monthly", "ai_monthly" -> " (h\u00E0ng th\u00E1ng)"
            else -> ""
        }
        val card = AgentActionCard(
            kind = "reminder",
            title = saved.text,
            subtitle = fmt.format(Date(saved.dueMs)) + repTag,
            metaJson = JSONObject().put("id", saved.id).put("due_ms", saved.dueMs).put("repeat", repeatRule).toString()
        )
        val kindLabel = if (isAiTask) "l\u1ECBch AI t\u1EF1 ch\u1EA1y" else "nh\u1EAFc"
        return RouteResult.Handled("\u0110\u00E3 \u0111\u1EB7t $kindLabel (#${saved.id}): \"${saved.text}\" v\u00E0o ${fmt.format(Date(saved.dueMs))}$repTag.", card)
    }

    internal fun parseReminderDueMs(normTail: String, nowMs: Long): Long? {
        // 1) Relative duration: only when an explicit relative cue is present so
        //    clock times like "ngay mai 8h30" are never misread as "8h 30m from now".
        Regex("""\b(?:sau|trong|in)\s+(\d+)\s*(giay|seconds?|secs?|phut|p|min|minutes?|gio|h|hours?|tieng)\b""").find(normTail)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: 0L
            val unit = m.groupValues[2]
            val sec = when {
                unit.startsWith("giay") || unit.startsWith("sec") -> n
                unit.startsWith("g") || unit.startsWith("h") || unit == "tieng" -> n * 3600
                else -> n * 60
            }
            if (sec in 15..86400 * 7) return nowMs + sec * 1000L
        }
        Regex("""\b(\d+)\s*(giay|phut|p|gio|tieng)\s*nua\b""").find(normTail)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: 0L
            val unit = m.groupValues[2]
            val sec = when {
                unit == "giay" -> n
                unit.startsWith("g") || unit == "tieng" -> n * 3600
                else -> n * 60
            }
            if (sec in 15..86400 * 7) return nowMs + sec * 1000L
        }
        val hasRelativeCue = Regex("""\b(nua tieng|nua gio|tieng ruoi|sau|trong|in)\b""").containsMatchIn(normTail) ||
            Regex("""\bnua\b""").containsMatchIn(normTail)
        val hasAbsoluteDayCue = DATE_FULL_RE.containsMatchIn(normTail) ||
            Regex("""\b(hom nay|ngay mai|ngay kia|ngay mot|mai|thu\s*[2-7]|chu\s*nhat|sang|trua|chieu|toi|luc)\b""").containsMatchIn(normTail)
        if (hasRelativeCue && !hasAbsoluteDayCue) {
            val dur = YueLocalActionRouter.parseVietnameseDurationSeconds("hen gio $normTail")
            if (dur != null && dur.first in 15..86400 * 7) {
                return nowMs + dur.first * 1000L
            }
        }

        // 2) Calendar date + optional clock time
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        var hasDayCue = false
        DATE_FULL_RE.find(normTail)?.let { m ->
            val d = m.groupValues[1].toIntOrNull() ?: return null
            val mo = m.groupValues[2].toIntOrNull() ?: return null
            val yr = m.groupValues[3].toIntOrNull() ?: cal.get(Calendar.YEAR)
            if (mo in 1..12 && d in 1..31 && yr in 2024..2100) {
                cal.set(yr, mo - 1, d)
                hasDayCue = true
            }
        }
        if (!hasDayCue) {
            when {
                normTail.contains("ngay kia") || normTail.contains("ngay mot") -> {
                    cal.add(Calendar.DAY_OF_MONTH, 2); hasDayCue = true
                }
                normTail.contains("ngay mai") || Regex("""\bmai\b""").containsMatchIn(normTail) -> {
                    cal.add(Calendar.DAY_OF_MONTH, 1); hasDayCue = true
                }
                normTail.contains("hom nay") -> hasDayCue = true
                else -> {
                    parseNextWeekday(normTail)?.let { targetDow ->
                        var diff = (targetDow - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7
                        if (diff == 0) diff = 7
                        cal.add(Calendar.DAY_OF_MONTH, diff)
                        hasDayCue = true
                    }
                }
            }
        }

        val explicitTime = YueLocalActionRouter.parseVietnameseAlarmTime("bao thuc $normTail")
        val periodHour = when {
            normTail.contains("sang") -> 8
            normTail.contains("trua") -> 12
            normTail.contains("chieu") -> 15
            normTail.contains("toi") -> 20
            else -> null
        }

        if (explicitTime != null) {
            cal.set(Calendar.HOUR_OF_DAY, explicitTime.first)
            cal.set(Calendar.MINUTE, explicitTime.second)
            if (!hasDayCue && cal.timeInMillis <= nowMs) cal.add(Calendar.DAY_OF_MONTH, 1)
            return cal.timeInMillis
        }
        if (periodHour != null) {
            cal.set(Calendar.HOUR_OF_DAY, periodHour)
            cal.set(Calendar.MINUTE, 0)
            if (!hasDayCue && cal.timeInMillis <= nowMs) cal.add(Calendar.DAY_OF_MONTH, 1)
            return cal.timeInMillis
        }
        if (hasDayCue) {
            cal.set(Calendar.HOUR_OF_DAY, 8)
            cal.set(Calendar.MINUTE, 0)
            return if (cal.timeInMillis > nowMs) cal.timeInMillis else null
        }
        return null
    }

    private fun parseNextWeekday(normTail: String): Int? = when {
        Regex("""\bthu\s*(2|hai)\b""").containsMatchIn(normTail) -> Calendar.MONDAY
        Regex("""\bthu\s*(3|ba)\b""").containsMatchIn(normTail) -> Calendar.TUESDAY
        Regex("""\bthu\s*(4|tu)\b""").containsMatchIn(normTail) -> Calendar.WEDNESDAY
        Regex("""\bthu\s*(5|nam)\b""").containsMatchIn(normTail) -> Calendar.THURSDAY
        Regex("""\bthu\s*(6|sau)\b""").containsMatchIn(normTail) -> Calendar.FRIDAY
        Regex("""\bthu\s*(7|bay)\b""").containsMatchIn(normTail) -> Calendar.SATURDAY
        Regex("""\bchu\s*nhat\b""").containsMatchIn(normTail) -> Calendar.SUNDAY
        else -> null
    }

    private fun cleanReminderBody(rawInput: String): String {
        var s = rawInput.trim()
        s = s.replace(Regex("(?i)^(?:nh\u1EAFc\\s+(?:anh|em|t\u00F4i|m\u00ECnh|gi\u00FAp|h\u1ED9)(?:\\s+v\u1EDBi)?|\u0111\u1EB7t\\s+(?:l\u1EDDi\\s+)?nh\u1EAFc|\u0111\u1EEBng\\s+qu\u00EAn|l\u00EAn\\s+l\u1ECBch|remind\\s+me)\\s*"), "")
        s = s.replace(Regex("(?i)\\b(?:m\u1ED7i\\s+(?:ng\u00E0y|s\u00E1ng|tr\u01B0a|chi\u1EC1u|t\u1ED1i|tu\u1EA7n|th\u00E1ng)|h\u00E0ng\\s+(?:ng\u00E0y|tu\u1EA7n|th\u00E1ng))\\b"), "")
        s = s.replace(Regex("(?i)\\b(?:v\u00E0o\\s+)?(?:l\u00FAc\\s+)?(?:\\d{1,2}\\s*(?:h|gi\u1EDD|:)\\s*\\d{0,2}|\\d+\\s*(?:ph\u00FAt|p|gi\u1EDD|ti\u1EBFng)\\s*n\u1EEFa|(?:sau|in)\\s+\\d+\\s*(?:ph\u00FAt|gi\u1EDD|ti\u1EBFng|minutes?|mins?|hours?|hrs?)(?:\\s+to)?)\\b"), "")
        s = s.replace(Regex("(?i)\\b(?:s\u00E1ng|tr\u01B0a|chi\u1EC1u|t\u1ED1i)?\\s*(?:h\u00F4m nay|ng\u00E0y mai|ng\u00E0y kia|ng\u00E0y m\u1ED1t|mai|th\u1EE9\\s*[2-7]|th\u1EE9\\s*(?:hai|ba|t\u01B0|n\u0103m|s\u00E1u|b\u1EA3y)|ch\u1EE7\\s*nh\u1EADt)\\b"), "")
        s = s.replace(Regex("(?i)\\b(?:nh\u1EAFc|l\u00FAc|v\u00E0o|gi\u00FAp|d\u00F9m)\\s*$"), "")
        s = s.replace(Regex("\\s+"), " ").trim(' ', ',', ':', '-', '.')
        return s.take(180)
    }

    // --- Page Watcher (page_watcher) ---

    internal fun handlePageWatchCommand(
        ctx: Context,
        rawInput: String,
        normInput: String,
        pageUrl: String,
        pageTitle: String
    ): RouteResult.Handled? {
        if (WATCH_LIST_RE.matches(normInput)) {
            val watches = YuePageWatch.list(ctx)
            if (watches.isEmpty()) {
                return RouteResult.Handled("B\u1EA1n ch\u01B0a theo d\u00F5i trang n\u00E0o.")
            }
            val text = buildString {
                append("Trang \u0111ang theo d\u00F5i (${watches.size}):\n")
                for (w in watches.take(10)) {
                    val kw = if (w.keyword.isNotBlank()) " | t\u1EEB kh\u00F3a: \"${w.keyword}\"" else ""
                    append("- #${w.id} ${w.title.ifBlank { w.url }} (m\u1ED7i ${w.everyHours}h$kw)\n")
                }
                append("(N\u00F3i \"ng\u1EEBng theo d\u00F5i <s\u1ED1>\" \u0111\u1EC3 x\u00F3a.)")
            }
            return RouteResult.Handled(text)
        }

        WATCH_REMOVE_RE.matchEntire(normInput)?.let { m ->
            val id = m.groupValues[1].toLongOrNull() ?: return null
            val ok = YuePageWatch.remove(ctx, id)
            return RouteResult.Handled(
                if (ok) "\u0110\u00E3 ng\u1EEBng theo d\u00F5i trang #$id." else "Kh\u00F4ng t\u00ECm th\u1EA5y m\u1EE5c theo d\u00F5i #$id."
            )
        }

        if (!WATCH_ADD_RE.containsMatchIn(normInput)) return null
        val url = pageUrl.trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            return RouteResult.Handled("H\u00E3y m\u1EDF trang web c\u1EA7n theo d\u00F5i trong Yue r\u1ED3i g\u1ECDi l\u1EA1i \"theo d\u00F5i trang n\u00E0y\" nh\u00E9.")
        }
        val (keyword, everyHours) = when {
            normInput.contains("chapter") -> "Chapter" to 3
            normInput.contains("chuong") -> "Ch\u01B0\u01A1ng" to 3
            normInput.contains("con hang") || normInput.contains("ve hang") -> "c\u00F2n h\u00E0ng" to 6
            normInput.contains("in stock") -> "in stock" to 6
            normInput.contains("gia") -> "" to 6
            else -> "" to 2
        }
        val saved = YuePageWatch.add(ctx, url, pageTitle.ifBlank { url }, keyword, everyHours, firstText = null)
            ?: return RouteResult.Handled("Kh\u00F4ng th\u1EC3 th\u00EAm theo d\u00F5i trang l\u00FAc n\u00E0y (c\u00F3 th\u1EC3 \u0111\u00E3 \u0111\u1EA7y danh s\u00E1ch).")
        val kwText = if (keyword.isNotBlank()) " khi xu\u1EA5t hi\u1EC7n \"$keyword\"" else " khi c\u00F3 n\u1ED9i dung m\u1EDBi"
        val card = AgentActionCard(
            kind = "watch",
            title = saved.title.ifBlank { saved.url },
            subtitle = "Ki\u1EC3m tra m\u1ED7i ${saved.everyHours} gi\u1EDD$kwText",
            actionUrl = saved.url
        )
        return RouteResult.Handled("\u0110\u00E3 b\u1EAFt \u0111\u1EA7u theo d\u00F5i \"${saved.title.ifBlank { saved.url }}\" (#${saved.id}), ki\u1EC3m tra m\u1ED7i ${saved.everyHours}h$kwText (0 token).", card)
    }

    // --- Local Yue browser queries (bookmarks / history / open tabs) ---

    private fun handleBrowserSearch(ctx: Context, rawInput: String, normInput: String): RouteResult.Handled? {
        if (TAB_LIST_RE.matches(normInput)) {
            val state = YuePrefsClient.loadTabs(ctx)
            val tabs = state.urls.indices.mapNotNull { i ->
                val u = state.urls.getOrNull(i).orEmpty()
                if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) null
                else (state.titles.getOrNull(i).orEmpty().ifBlank { u }) to u
            }
            if (tabs.isEmpty()) return RouteResult.Handled("Hi\u1EC7n kh\u00F4ng c\u00F3 tab web n\u00E0o \u0111ang m\u1EDF.")
            val text = buildString {
                append("\u0110ang m\u1EDF ${tabs.size} tab web:\n")
                for ((i, pair) in tabs.take(10).withIndex()) {
                    append("${i + 1}. ${pair.first.take(70)}\n")
                }
            }
            return RouteResult.Handled(text)
        }

        SEARCH_BOOKMARK_RE.matchEntire(normInput)?.let { m ->
            val kw = m.groupValues[1].trim()
            val q = norm(kw)
            val matches = YuePrefsClient.loadBookmarks(ctx).filter {
                norm(it.title).contains(q) || norm(it.url).contains(q)
            }.take(6)
            if (matches.isEmpty()) {
                return RouteResult.Handled("Kh\u00F4ng t\u00ECm th\u1EA5y d\u1EA5u trang n\u00E0o kh\u1EDBp \"$kw\".")
            }
            val cards = matches.take(3).map { AgentActionCard("bookmark", it.title.ifBlank { it.url }, it.url, actionUrl = it.url) }
            val text = buildString {
                append("T\u00ECm th\u1EA5y ${matches.size} d\u1EA5u trang:\n")
                for (b in matches) append("- ${b.title.ifBlank { b.url }}\n")
            }
            return RouteResult.Handled(text, card = cards.firstOrNull(), extraCards = cards.drop(1))
        }

        SEARCH_HISTORY_RE.matchEntire(normInput)?.let { m ->
            val kw = m.groupValues[1].trim()
            val q = norm(kw)
            val matches = YuePrefsClient.loadHistory(ctx, 120).filter {
                norm(it.title).contains(q) || norm(it.url).contains(q)
            }.take(6)
            if (matches.isEmpty()) {
                return RouteResult.Handled("Kh\u00F4ng t\u00ECm th\u1EA5y trang n\u00E0o trong l\u1ECBch s\u1EED kh\u1EDBp \"$kw\".")
            }
            val cards = matches.take(3).map { AgentActionCard("web", it.title.ifBlank { it.url }, it.url, actionUrl = it.url) }
            val text = buildString {
                append("T\u00ECm th\u1EA5y ${matches.size} m\u1EE5c l\u1ECBch s\u1EED:\n")
                for (h in matches) append("- ${h.title.ifBlank { h.url }}\n")
            }
            return RouteResult.Handled(text, card = cards.firstOrNull(), extraCards = cards.drop(1))
        }
        return null
    }

    // --- Playbook cleaning & safe cards (reads from YueSkillHub signed cache) ---

    internal fun formatPlaybookForUser(rawInstructions: String): String {
        val cleanedLines = rawInstructions.lines().mapNotNull { line ->
            val t = line.trim()
            if (t.isEmpty()) return@mapNotNull null
            val cleaned = t
                .replace(Regex("(?i)^QUY TAC CUNG:\\s*TUYET DOI KHONG goi\\s*`?web_search`?[^.]*\\.\\s*"), "")
                .replace(Regex("(?i)Chi tra loi dua tren tri thuc noi bo chinh thuc:\\s*"), "")
                .replace(Regex("(?i)\\b(?:goi|dung)\\s+`(?:web_search|research|device_action|open_in_yue|nhacquan_bridge)`[^.;\\n]*[.;]?"), "")
                .replace(Regex("(?i)Mo nhanh(?: cai dat)? bang\\s+`device_action`[^.\\n]*\\.?"), "")
                .replace(Regex("(?i)Khong doan ten menu khac;[^.\\n]*\\.?"), "")
                .replace(Regex("(?i)Khong hua tinh nang khong co[^.\\n]*\\.?"), "")
                .replace(Regex("(?i)Neu lam het van tre:\\s*"), "N\u1EBFu v\u1EABn tr\u1EC5: ")
                .replace(Regex("\\s+"), " ")
                .trim()
            cleaned.takeIf { it.length >= 6 }
        }
        return cleanedLines.joinToString("\n").take(1400)
    }

    private fun playbookDisplayTitle(skillName: String): String = when (skillName) {
        "yue_browser_expert" -> "Th\u00F4ng tin ch\u00EDnh th\u1EE9c Yue Browser"
        "tich_phong_ecosystem" -> "H\u1EC7 sinh th\u00E1i T\u1ECBch Phong Thi\u00EAn S\u01A1n"
        "honor_notifications" -> "C\u1EA9m nang th\u00F4ng b\u00E1o & ch\u1EA1y n\u1EC1n Honor"
        "honor_china_rom" -> "C\u1EA9m nang Honor n\u1ED9i \u0111\u1ECBa Trung Qu\u1ED1c"
        "honor_battery_heat" -> "C\u1EA9m nang pin, s\u1EA1c & n\u00F3ng m\u00E1y Honor"
        "device_troubleshooter_pro" -> "Ch\u1EA9n \u0111o\u00E1n nhanh Android & m\u1EA1ng"
        else -> "H\u01B0\u1EDBng d\u1EABn nhanh"
    }

    private fun buildPlaybookCards(skillName: String, normInput: String): List<AgentActionCard> = when (skillName) {
        "yue_browser_expert" -> listOf(
            AgentActionCard("web", "Trang ch\u1EE7 Yue Browser", "yue.tichphongthienson.info.vn", actionUrl = "https://yue.tichphongthienson.info.vn")
        )
        "tich_phong_ecosystem" -> buildList {
            if (normInput.contains("toolkit") || normInput.contains("honor")) {
                add(AgentActionCard("web", "TP Honor Toolkit", "hntoolkit.nhacquan.io.vn", actionUrl = "https://hntoolkit.nhacquan.io.vn"))
            }
            if (normInput.contains("power") || normInput.contains("pin") || normInput.contains("tppi")) {
                add(AgentActionCard("web", "TP Power Intelligence", "tppi.nhacquan.io.vn", actionUrl = "https://tppi.nhacquan.io.vn"))
            }
            if (normInput.contains("nhac")) {
                add(AgentActionCard("web", "T\u1ECBch Phong Nh\u1EA1c Qu\u00E1n", "nhacquan.io.vn", actionUrl = "https://nhacquan.io.vn"))
            }
            if (normInput.contains("share") || normInput.contains("localsend")) {
                add(AgentActionCard("web", "TichPhong Share", "tpshare.tichphongthienson.info.vn", actionUrl = "https://tpshare.tichphongthienson.info.vn"))
            }
            if (isEmpty()) {
                add(AgentActionCard("web", "T\u1ECBch Phong Thi\u00EAn S\u01A1n", "tichphongthienson.info.vn", actionUrl = "https://www.tichphongthienson.info.vn"))
            }
        }
        "honor_notifications" -> listOf(
            AgentActionCard("app", "M\u1EDF C\u00E0i \u0111\u1EB7t Th\u00F4ng b\u00E1o", "Ki\u1EC3m tra quy\u1EC1n b\u00E1o tin", actionUrl = "${INTERNAL_DEVICE_SETTING_PREFIX}notifications"),
            AgentActionCard("app", "M\u1EDF C\u00E0i \u0111\u1EB7t Pin", "Cho ph\u00E9p ch\u1EA1y n\u1EC1n", actionUrl = "${INTERNAL_DEVICE_SETTING_PREFIX}battery")
        )
        "honor_china_rom" -> listOf(
            AgentActionCard("web", "TP Honor Toolkit", "D\u1ECDn r\u00E1c, s\u1EEDa th\u00F4ng b\u00E1o qua USB", actionUrl = "https://hntoolkit.nhacquan.io.vn")
        )
        "honor_battery_heat" -> listOf(
            AgentActionCard("app", "M\u1EDF C\u00E0i \u0111\u1EB7t Pin", "Xem app ti\u00EAu th\u1EE5 24h", actionUrl = "${INTERNAL_DEVICE_SETTING_PREFIX}battery"),
            AgentActionCard("web", "TP Power Intelligence", "\u0110o W/d\u00F2ng s\u1EA1c SuperCharge", actionUrl = "https://tppi.nhacquan.io.vn")
        )
        "device_troubleshooter_pro" -> listOf(
            AgentActionCard("app", "M\u1EDF C\u00E0i \u0111\u1EB7t Wi-Fi", "Ki\u1EC3m tra k\u1EBFt n\u1ED1i m\u1EA1ng", actionUrl = "${INTERNAL_DEVICE_SETTING_PREFIX}wifi"),
            AgentActionCard("app", "M\u1EDF C\u00E0i \u0111\u1EB7t \u1EE8ng d\u1EE5ng", "X\u00F3a cache / c\u1EA5p quy\u1EC1n", actionUrl = "${INTERNAL_DEVICE_SETTING_PREFIX}apps")
        )
        else -> emptyList()
    }
}
