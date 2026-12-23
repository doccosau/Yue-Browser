package vn.tp.yue.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.tp.yue.ai.YueAgentTools.ToolGroup

class YueAiPolicyTest {
    private val t0 = 1_797_500_000_000L // 2026-12-17 in UTC

    private fun auto(q: String, prev: String = "", page: Boolean = false) =
        YueAiRouter.effortFor(AiModelTier.AUTO, q, prev, false, page)

    @Test fun effortMatchesQuestion() {
        for (q in listOf("chào em", "tổng thống Mỹ hiện tại là ai", "blockchain là gì", "anh mệt quá", "mai mưa không", "kể chuyện cười đi", "thủ đô nước Úc"))
            assertEquals(q, AiEffort.QUICK, auto(q))
        for (q in listOf("dịch câu này sang tiếng Anh: tôi đi học", "tóm tắt giúp anh", "tại sao trời xanh", "你好吗", "đánh giá quán phở này"))
            assertEquals(q, AiEffort.BALANCED, auto(q))
        for (q in listOf("viết code python đọc file csv", "phân tích ưu nhược điểm xe điện", "so sánh iPhone và Honor", "lập kế hoạch học tiếng Trung 3 tháng"))
            assertEquals(q, AiEffort.DEEP, auto(q))
        assertEquals(AiEffort.BALANCED, auto("bài này nói gì", page = true))
        assertEquals(AiEffort.DEEP, auto("sửa đoạn trên đi", prev = "viết code kotlin sắp xếp"))
        assertEquals(AiEffort.QUICK, auto("cảm ơn em", prev = "viết code kotlin sắp xếp"))
        assertEquals(AiEffort.BALANCED, YueAiRouter.effortFor(AiModelTier.FAST, "viết code python", "", false, false))
        assertEquals(AiEffort.DEEP, YueAiRouter.effortFor(AiModelTier.SMART, "chào", "", false, false))
    }

    @Test fun toolGroupsForVietnameseQuestions() {
        val core = listOf(
            "tổng thống Mỹ hiện tại là ai", "đội nào vô địch World Cup 2026", "lãi suất ngân hàng bao nhiêu", "kết quả trận tối qua",
            "Honor Magic 9 có gì hay", "tỷ giá đô", "giá vàng hôm nay", "ngày mai có mưa không", "em nhớ anh thích gì không",
            "hôm trước mình nói gì", "blockchain là gì", "viết thơ tặng mẹ", "1 dặm bằng mấy km", "cách nấu phở bò", "anh mệt quá",
            "tin tức công nghệ", "vé tàu Tết 2027 bao giờ bán", "giải thích lượng tử", "dịch giúp anh câu này", "tóm tắt bài này"
        )
        for (q in core) assertTrue(q, ToolGroup.CORE in YueAgentTools.selectRelevantGroups(q))
        val device = listOf(
            "đặt nhắc uống nước lúc 3 giờ", "báo thức 6 giờ sáng mai", "hẹn giờ 10 phút", "mở Zalo", "bật wifi", "tăng âm lượng",
            "gọi cho mẹ", "nhắn tin cho Nam là anh tới trễ", "chỉ đường tới chợ Bến Thành", "nhờ YOYO mở đèn pin", "tạo lịch họp thứ 2",
            "soạn email xin nghỉ", "độ sáng màn hình thấp quá", "chụp ảnh", "mở bản đồ"
        )
        for (q in device) assertTrue(q, ToolGroup.DEVICE in YueAgentTools.selectRelevantGroups(q))
        val browser = listOf(
            "tìm trong lịch sử trang nấu ăn", "lưu trang này", "dấu trang về kotlin", "mở tab ẩn danh", "tắt chặn quảng cáo",
            "trang anh đã xem hôm qua", "mở web vnexpress", "bookmark của anh"
        )
        for (q in browser) assertTrue(q, ToolGroup.BROWSER_DATA in YueAgentTools.selectRelevantGroups(q))
        val music = listOf(
            "phát bài Tây Vương Nữ Quốc", "tạo playlist buồn", "nghe nhạc cổ phong", "chỉnh eq sáo trúc", "tua 30 giây", "thả tim bài này đi, nhạc hay",
            "đang phát bài gì", "mở nhạc thư giãn", "hẹn giờ tắt nhạc 30 phút", "xem mv trên youtube"
        )
        for (q in music) assertTrue(q, ToolGroup.NHAC_QUAN in YueAgentTools.selectRelevantGroups(q))
        for (q in listOf("blockchain là gì", "tổng thống Mỹ hiện tại là ai", "giải thích lượng tử", "nhắc anh uống nước", "apple ra mắt gì"))
            assertFalse(q, ToolGroup.NHAC_QUAN in YueAgentTools.selectRelevantGroups(q))
    }

    @Test fun ecosystemKnowledgeOnlyForYue() {
        for (q in listOf("blockchain là gì", "cài đặt wifi ở đâu", "tính năng iPhone 18", "có gì mới trên thế giới", "trợ lý giám đốc làm gì"))
            assertFalse(q, YueAiEcosystemKnowledge.isYueEcosystemQuery(q))
        for (q in listOf("Yue có gì mới", "Tịch Phong là ai", "cài theme .yth sao", "em là ai", "Nhạc Quán là gì"))
            assertTrue(q, YueAiEcosystemKnowledge.isYueEcosystemQuery(q))
    }

    @Test fun classifiesGeminiQuota() {
        val daily = """{"error":{"code":429,"message":"You exceeded your current quota","details":[{"violations":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier","quotaValue":"20"}]},{"retryDelay":"37s"}]}}"""
        val b = AiQuotaLedger.classify(AiProvider.GEMINI, 429, emptyMap(), daily, t0)!!
        assertEquals(AiBlockKind.DAY, b.kind)
        assertEquals(20, b.dailyLimit)
        assertEquals(AiQuotaLedger.nextResetMs(AiProvider.GEMINI, t0), b.untilMs)
        val minute = """{"error":{"details":[{"violations":[{"quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]},{"retryDelay":"12.5s"}]}}"""
        val m = AiQuotaLedger.classify(AiProvider.GEMINI, 429, emptyMap(), minute, t0)!!
        assertEquals(AiBlockKind.MINUTE, m.kind)
        assertEquals(t0 + 12_500, m.untilMs)
        val badKey = AiQuotaLedger.classify(AiProvider.GEMINI, 400, emptyMap(), """{"error":{"message":"API key not valid. Please pass a valid API key."}}""", t0)!!
        assertEquals(AiBlockScope.KEY, badKey.scope)
    }

    @Test fun classifiesOtherServices() {
        val tpd = "Rate limit reached for model `openai/gpt-oss-120b` on tokens per day (TPD): Limit 200000. Please try again in 7m12.5s."
        val g = AiQuotaLedger.classify(AiProvider.GROQ, 429, emptyMap(), tpd, t0)!!
        assertEquals(AiBlockKind.DAY, g.kind)
        assertEquals(t0 + 432_500, g.untilMs)
        assertEquals(t0 + 2_000, AiQuotaLedger.classify(AiProvider.GROQ, 429, mapOf("retry-after" to "2"), "tokens per minute (TPM)", t0)!!.untilMs)
        val or = AiQuotaLedger.classify(AiProvider.OPENROUTER, 429, emptyMap(), "Rate limit exceeded: free-models-per-day", t0)!!
        assertEquals(AiBlockScope.KEY, or.scope)
        assertEquals(AiQuotaLedger.nextResetMs(AiProvider.OPENROUTER, t0), or.untilMs)
        assertEquals(AiBlockScope.MODEL, AiQuotaLedger.classify(AiProvider.GROQ, 400, emptyMap(), """{"error":{"code":"model_decommissioned","message":"has been decommissioned"}}""", t0)!!.scope)
        assertEquals(AiBlockScope.SLOT, AiQuotaLedger.classify(AiProvider.NVIDIA, 403, emptyMap(), "", t0)!!.scope)
        assertNull(AiQuotaLedger.classify(AiProvider.GROQ, 400, emptyMap(), "bad request", t0))
        assertNull(AiQuotaLedger.classify(AiProvider.GROQ, 413, emptyMap(), "Request too large", t0))
    }

    @Test fun ledgerSurvivesRestartAndResetsDaily() {
        var now = t0
        val a = AiQuotaLedger { now }
        a.apply(AiProvider.GEMINI, "k1", "m", AiBlock(AiBlockScope.SLOT, AiBlockKind.DAY, t0 + 1000, 20))
        repeat(16) { a.recordRequest(AiProvider.GEMINI, "k1", "m") }
        assertFalse(a.toJson().contains("k1|"))
        val b = AiQuotaLedger { now }.apply { loadJson(a.toJson()) }
        assertEquals(t0 + 1000, b.blockedUntil(AiProvider.GEMINI, "k1", "m"))
        assertEquals(0L, b.blockedUntil(AiProvider.GEMINI, "k2", "m"))
        assertTrue(b.isRunningLow(AiProvider.GEMINI, "k1", "m"))
        now = AiQuotaLedger.nextResetMs(AiProvider.GEMINI, t0) + 1
        assertEquals(0L, b.blockedUntil(AiProvider.GEMINI, "k1", "m"))
        assertEquals(0, b.requestsToday(AiProvider.GEMINI, "k1", "m"))
    }

    @Test fun cursorLimitsAttemptsAndReachesOtherServices() {
        val strong = listOf("gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite")
        val routes = strong.map { AiRoute(AiProvider.GEMINI, "g", it) } +
            listOf("a", "b").map { AiRoute(AiProvider.GROQ, "q", it) } + AiRoute(AiProvider.OPENROUTER, "o", "openrouter/free")
        val cursor = AiRouteCursor(routes) { 0L }
        val order = generateSequence { cursor.next() }.map { it.model }.toList()
        assertEquals(listOf("gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.5-flash-lite", "a", "openrouter/free"), order)
        val blocked = AiRouteCursor(routes) { if (it.provider == AiProvider.GEMINI) 99L else 0L }
        assertEquals("a", blocked.next()!!.model)
        assertEquals(99L, blocked.earliestResumeMs())
    }

    @Test fun repeatedlyBusyStrongModelRestsLonger() {
        var now = t0
        val l = AiQuotaLedger { now }
        fun rest(m: String, slow: Boolean): Long {
            l.markBusy(AiProvider.GEMINI, "k", m, slow)
            return l.blockedUntil(AiProvider.GEMINI, "k", m) - now
        }
        assertEquals(listOf(45_000L, 180_000L, 600_000L, 1_800_000L, 1_800_000L), List(5) { rest("gemini-3.8-flash", false) })
        l.recordSuccess(AiProvider.GEMINI, "k", "gemini-3.8-flash", 1, 0)
        assertEquals(600_000L, rest("gemini-3.8-flash", true))
        assertEquals(listOf(45_000L, 45_000L), List(2) { rest("gemini-3.5-flash-lite", true) })
    }

    @Test fun memoryRequestsAreRecognised() {
        for (q in listOf("nhớ giúp anh là anh thích uống cà phê đen", "nhớ giúp anh là anh không ăn cay", "em ghi nhớ là con anh tên Bo", "remember that I live in Hue"))
            assertTrue(q, YueAgentTools.mustSaveMemory(q))
        for (q in listOf("em nhớ anh thích gì không", "em có nhớ là anh thích gì không", "anh nhớ nhà quá", "nhớ là mấy giờ rồi?"))
            assertFalse(q, YueAgentTools.mustSaveMemory(q))
    }

    @Test fun poolIsFreeOnly() {
        val all: (AiProvider) -> Boolean = { it != AiProvider.CUSTOM }
        assertFalse(AiProvider.DEEPSEEK in YueAiRouter.poolOrder(AiProvider.GEMINI, true, all))
        assertEquals(AiProvider.DEEPSEEK, YueAiRouter.poolOrder(AiProvider.DEEPSEEK, true, all).first())
        assertEquals(listOf(AiProvider.GROQ), YueAiRouter.poolOrder(AiProvider.GROQ, false, all))
        val or = YueAiModelCatalog.merge(AiProvider.OPENROUTER, "anthropic/claude-opus-5.5", listOf("x/dead:free", "openrouter/free"), listOf("openrouter/free", "y/z:free"))
        assertEquals(listOf("openrouter/free", "y/z:free"), or)
        assertEquals(listOf("a"), YueAiModelCatalog.merge(AiProvider.GROQ, "", listOf("a", "dead"), listOf("a", "b")))
    }

    @Test fun deltaGateHidesMarkupAcrossChunks() {
        val g = AiDeltaGate()
        val out = listOf("Xin <", "b>chào</b> <thi", "nk>bí mật</th", "ink>bạn 1 < 2 <tool", "_call>{\"name\":\"x\"}", "</tool_call>").joinToString("") { g.feed(it) } + g.finish()
        assertEquals("Xin <b>chào</b> bạn 1 < 2 ", out)
        assertTrue(g.toolMarkup.startsWith("<tool_call>{"))
        val tail = AiDeltaGate()
        assertEquals("a <", tail.feed("a <") + tail.finish())
    }

    @Test fun historyKeepsLatestAnswerWhole() {
        val long = "x".repeat(5_000)
        val h = (1..20).flatMap { listOf(msg("user", "q$it"), msg("assistant", if (it == 20) long else "a$it")) } + msg("notice", "hết lượt")
        val (kept, dropped) = YueAiRouter.selectHistory(h, 8_000)
        assertEquals(long, kept.last().content)
        assertEquals("user", kept.first().role)
        assertTrue(kept.none { it.role == "notice" })
        assertEquals(40, kept.size + dropped.size)
    }

    @Test fun freeAiProviderRoutesAndFiltersFreeModels() {
        assertEquals(AiProvider.FREEAI, AiProvider.fromId("freeai"))
        assertTrue(AiProvider.FREEAI.hasFreeTierWithoutCard)
        assertTrue(YueAiRouter.isFreeModel(AiProvider.FREEAI, "auto/chat:free"))
        assertTrue(YueAiRouter.isFreeModel(AiProvider.FREEAI, "auto/reasoning:free"))
        assertFalse(YueAiRouter.isFreeModel(AiProvider.FREEAI, "paid/model-x"))
        assertTrue(YueAiRouter.poolOrder(AiProvider.GEMINI, true) { it == AiProvider.FREEAI }.contains(AiProvider.FREEAI))
        val parsed = YueAiModelCatalog.parse(
            AiProvider.FREEAI,
            """{"data":[{"id":"auto/chat:free","free":true},{"id":"auto/reasoning:free","free":true},{"id":"paid/pro","free":false}]}"""
        )
        assertEquals(listOf("auto/chat:free", "auto/reasoning:free"), parsed)
    }

    @Test fun freeAiReasoningEffortAndLatencySummary() {
        assertEquals("low", YueAiRouter.freeAiReasoningEffort("auto/reasoning:free", AiEffort.QUICK))
        assertEquals("medium", YueAiRouter.freeAiReasoningEffort("auto/reasoning:free", AiEffort.BALANCED))
        assertEquals("high", YueAiRouter.freeAiReasoningEffort("auto/reasoning:free", AiEffort.DEEP))
        assertNull(YueAiRouter.freeAiReasoningEffort("auto/chat:free", AiEffort.DEEP))

        val rows = listOf(
            YueAiLatencyStats.TurnStat(1L, "groq", "m1", 600L, 1800L),
            YueAiLatencyStats.TurnStat(2L, "groq", "m1", 400L, 1200L),
            YueAiLatencyStats.TurnStat(3L, "freeai", "auto/chat:free", 900L, 2500L)
        )
        val sum = YueAiLatencyStats.summarize(rows)
        assertEquals(2, sum.size)
        assertEquals("groq", sum[0].providerId)
        assertEquals(2, sum[0].count)
        assertEquals(500L, sum[0].avgTtftMs)
        assertEquals(1500L, sum[0].avgTotalMs)
        assertEquals("freeai", sum[1].providerId)
    }

    private fun msg(role: String, text: String) = AiMessage(0, 1, role, text)
}
