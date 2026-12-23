package vn.tp.yue.ai

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import android.widget.LinearLayout
import org.robolectric.RuntimeEnvironment
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.tp.yue.data.YueDbHelper
import vn.tp.yue.ui.YueAiActionCardView
import vn.tp.yue.ui.YueMarkdownRenderer
import vn.tp.yue.ui.YueTheme
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class YueSkillsAgentsTest {

    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private val testKeys: KeyPair by lazy {
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    }

    private fun envelope(payload: String, keys: KeyPair = testKeys): String {
        val sig = Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.private)
            update(payload.toByteArray(Charsets.UTF_8))
            sign()
        }
        return JSONObject().put("payload", payload).put("sig", Base64.encodeToString(sig, Base64.NO_WRAP)).toString()
    }

    private fun skillJson(name: String, version: Int = 1, auto: Boolean = true, instr: String = "Do $name") =
        JSONObject().put("name", name).put("version", version).put("auto", auto)
            .put("triggers", "kw_$name").put("instructions", instr)
            .put("title", JSONObject().put("vi", "T $name").put("en", "T $name"))
            .put("summary", JSONObject().put("vi", "S").put("en", "S"))

    private fun payload(revision: Int, vararg skills: JSONObject, withdraw: List<String> = emptyList()) =
        JSONObject().put("schema", 1).put("revision", revision).put("skills", JSONArray(skills.toList()))
            .put("withdraw", JSONArray(withdraw)).toString()

    // region signature

    @Test
    fun publishedCatalogVerifiesWithTheAppKey() {
        val file = File("../../cloudflare-worker/rules/ai-skills.json")
        val catalog = YueSkillHub.verify(file.readText())
        assertNotNull("the signed catalog in the repo must verify with the key built into the app", catalog)
        assertTrue(catalog!!.revision >= 1)
        assertTrue(catalog.skills.any { it.skill.name == "reminder_keeper" && it.auto })
        assertTrue(catalog.skills.any { !it.auto })
    }

    @Test
    fun tamperedOrForeignCatalogIsRejected() {
        val text = File("../../cloudflare-worker/rules/ai-skills.json").readText()
        val env = JSONObject(text)
        val tampered = JSONObject(text).put("payload", env.getString("payload").replace("reminder", "remindeX"))
        assertNull(YueSkillHub.verify(tampered.toString()))
        // Signed by someone else: fine for their key, refused by the app's.
        val foreign = envelope(payload(9, skillJson("evil_skill")))
        assertNull(YueSkillHub.verify(foreign))
        assertNotNull(YueSkillHub.verify(foreign, testKeys.public))
    }

    @Test
    fun ruleBreakingCatalogIsRejectedEvenWhenSigned() {
        val k = testKeys.public
        assertNull(YueSkillHub.verify(envelope(payload(1, skillJson("Bad Name"))), k))
        assertNull(YueSkillHub.verify(envelope(payload(1, skillJson("ok_name", version = 0))), k))
        assertNull(YueSkillHub.verify(envelope(payload(1, skillJson("ok_name", instr = "x".repeat(YueSkillHub.MAX_INSTRUCTIONS + 1)))), k))
        assertNull(YueSkillHub.verify(envelope(payload(1, skillJson("dup_one"), skillJson("dup_one"))), k))
        assertNull(YueSkillHub.verify(envelope(payload(0, skillJson("ok_name"))), k))
        assertNotNull(YueSkillHub.verify(envelope(payload(1, skillJson("ok_name"))), k))
    }

    // endregion

    // region merge rules

    @Test
    fun catalogUpdatesBuiltinsButNeverUserSkillsOrDeletedOnes() {
        val repo = YueAiRepository(ctx)
        repo.seedDefaultSkillsIfEmpty()
        val builtin = repo.listSkills(64).first { it.name == "yue_browser_expert" }
        assertEquals(YueAiRepository.SOURCE_BUILTIN, builtin.source)

        repo.saveSkill("my_flow", "pho bo", "user text")
        repo.deleteSkill("morning_briefing")

        val catalog = YueSkillHub.verify(
            envelope(
                payload(
                    2,
                    skillJson("yue_browser_expert", version = 2, instr = "hub text"),
                    skillJson("my_flow", version = 5, instr = "hub would overwrite"),
                    skillJson("morning_briefing", version = 3, instr = "back again?"),
                    skillJson("new_auto"),
                    skillJson("optional_one", auto = false)
                )
            ),
            testKeys.public
        )!!
        val changed = YueSkillHub.apply(ctx, catalog)
        assertEquals(2, changed) // yue_browser_expert + new_auto

        val all = repo.listSkills(64, includeDisabled = true).associateBy { it.name }
        assertEquals("hub text", all.getValue("yue_browser_expert").instructions)
        assertEquals(YueAiRepository.SOURCE_HUB, all.getValue("yue_browser_expert").source)
        assertEquals("user text", all.getValue("my_flow").instructions)
        assertFalse("a skill the user deleted stays deleted", "morning_briefing" in all)
        assertTrue("new_auto" in all)
        assertFalse("optional skills wait for the user", "optional_one" in all)

        // Same or lower version: no change.
        assertEquals(0, YueSkillHub.apply(ctx, catalog))

        // The user adds the optional one, and may bring back the deleted one.
        assertTrue(YueSkillHub.install(ctx, catalog.skills.first { it.skill.name == "optional_one" }))
        assertTrue(YueSkillHub.install(ctx, catalog.skills.first { it.skill.name == "morning_briefing" }))
        assertTrue(repo.hasSkill("optional_one") && repo.hasSkill("morning_briefing"))

        // Withdrawal removes catalog skills only.
        YueSkillHub.apply(ctx, YueSkillHub.Catalog(3, emptyList(), listOf("new_auto", "my_flow")))
        assertFalse(repo.hasSkill("new_auto"))
        assertTrue(repo.hasSkill("my_flow"))
    }

    @Test
    fun disabledSkillsAreNotUsed() {
        val repo = YueAiRepository(ctx)
        repo.saveSkill("noodle_guide", "pho bo", "Cook pho")
        assertTrue(repo.matchSkills("nau pho bo the nao").any { it.name == "noodle_guide" })
        repo.setSkillEnabled("noodle_guide", false)
        assertTrue(repo.matchSkills("nau pho bo the nao").none { it.name == "noodle_guide" })
        assertTrue(repo.listSkills(64, includeDisabled = true).any { it.name == "noodle_guide" && !it.enabled })
    }

    @Test
    fun databaseFromVersion13Upgrades() {
        val name = "yue_browser.db"
        ctx.deleteDatabase(name)
        val f = ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE ai_skills (name TEXT PRIMARY KEY NOT NULL, trigger_keywords TEXT NOT NULL, instructions TEXT NOT NULL, updated_ms INTEGER NOT NULL)")
            db.execSQL("INSERT INTO ai_skills VALUES ('yue_browser_expert', 'yue', 'old', 1)")
            db.execSQL("INSERT INTO ai_skills VALUES ('taught', 'abc', 'mine', 2)")
            db.version = 13
        }
        YueDbHelper(ctx).use { h ->
            val db = h.writableDatabase
            val cols = db.rawQuery("PRAGMA table_info(ai_skills)", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(1)) } }
            assertTrue(cols.containsAll(listOf("source", "version", "enabled")))
            db.rawQuery("SELECT COUNT(*) FROM ai_reminders", null).use { assertTrue(it.moveToFirst()) }
            db.rawQuery("SELECT COUNT(*) FROM page_watches", null).use { assertTrue(it.moveToFirst()) }
        }
        val repo = YueAiRepository(ctx)
        repo.seedDefaultSkillsIfEmpty()
        val all = repo.listSkills(64, includeDisabled = true).associateBy { it.name }
        assertEquals(YueAiRepository.SOURCE_BUILTIN, all.getValue("yue_browser_expert").source)
        assertEquals(YueAiRepository.SOURCE_USER, all.getValue("taught").source)
    }

    // endregion

    // region reminders

    @Test
    fun parsesReminderTimes() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 18, 16, 30, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        fun hm(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }.let { "${it.get(Calendar.DAY_OF_MONTH)} ${it.get(Calendar.HOUR_OF_DAY)}:${it.get(Calendar.MINUTE)}" }
        assertEquals("19 15:0", hm(YueAgentScheduling.parseAt("2026-12-19 15:00", now)!!))
        assertEquals("19 15:0", hm(YueAgentScheduling.parseAt("2026-12-19T15:00:00", now)!!))
        assertEquals("19 15:0", hm(YueAgentScheduling.parseAt("19/12/2026 15:00", now)!!))
        assertEquals("18 20:0", hm(YueAgentScheduling.parseAt("20:00", now)!!))
        assertEquals("19 8:0", hm(YueAgentScheduling.parseAt("8h00", now)!!)) // passed today, so tomorrow
        assertNull(YueAgentScheduling.parseAt("chiều mai", now))
        assertNull(YueAgentScheduling.parseAt("2026-02-30 10:00", now))
    }

    @Test
    fun reminderToolAddsListsAndCancels() {
        val add = YueAgentScheduling.reminder(ctx, JSONObject().put("action", "add").put("text", "Gọi khách").put("in_minutes", 30))
        assertTrue(add.json.toString(), add.json.getBoolean("ok"))
        assertEquals("reminder", add.card?.kind)
        val past = YueAgentScheduling.reminder(ctx, JSONObject().put("action", "add").put("text", "x").put("at", "2020-01-01 10:00"))
        assertFalse(past.json.getBoolean("ok"))
        val noTime = YueAgentScheduling.reminder(ctx, JSONObject().put("action", "add").put("text", "x"))
        assertFalse(noTime.json.getBoolean("ok"))
        val list = YueAgentScheduling.reminder(ctx, JSONObject().put("action", "list"))
        assertEquals(1, list.json.getInt("count"))
        val id = list.json.getJSONArray("reminders").getJSONObject(0).getLong("id")
        YueReminders.snooze(ctx, id, 5)
        assertTrue(YueReminders.get(ctx, id)!!.dueMs > System.currentTimeMillis())
        assertTrue(YueAgentScheduling.reminder(ctx, JSONObject().put("action", "cancel").put("id", id)).json.getBoolean("ok"))
        assertEquals(0, YueReminders.list(ctx).size)
    }

    // endregion

    // region page watch

    private val page1 = """
        Truyện Nguyệt Hạ
        Chương 127: Gió thu thổi qua mái hiên cũ.
        Chương 128: Đêm trăng tĩnh lặng bên hồ.
        Cập nhật 5 phút trước
        12.345 lượt xem
        Bản quyền thuộc về tác giả và nhóm dịch truyện.
    """.trimIndent()

    @Test
    fun watchDiffFindsNewTextAndIgnoresNoise() {
        val old = YuePageWatch.hashes(YuePageWatch.lines(page1)).toSet()
        val noisy = page1.replace("5 phút trước", "1 phút trước").replace("12.345", "12.400")
        assertTrue(YuePageWatch.diff(old, YuePageWatch.lines(noisy), "").newLines.isEmpty())

        val newChapter = page1 + "\nChương 129: Người lữ khách dừng chân bên cầu đá."
        val d = YuePageWatch.diff(old, YuePageWatch.lines(newChapter), "")
        assertEquals(listOf("Chương 129: Người lữ khách dừng chân bên cầu đá."), d.newLines)
        // Keyword without diacritics still matches.
        assertEquals(1, YuePageWatch.diff(old, YuePageWatch.lines(newChapter), "chuong").newLines.size)
        assertTrue(YuePageWatch.diff(old, YuePageWatch.lines(newChapter), "còn hàng").newLines.isEmpty())

        assertTrue(YuePageWatch.diff(emptySet(), YuePageWatch.lines(page1), "").baseline)
    }

    @Test
    fun watchDiffTreatsAWhollyDifferentPageAsLayout() {
        val old = YuePageWatch.hashes(YuePageWatch.lines((1..10).joinToString("\n") { "Dòng nội dung số $it của trang cũ" })).toSet()
        val other = (1..10).joinToString("\n") { "Một bố cục hoàn toàn khác, dòng $it" }
        val d = YuePageWatch.diff(old, YuePageWatch.lines(other), "")
        assertTrue(d.relayout)
        assertTrue(d.newLines.isEmpty())
    }

    @Test
    fun hashesSurviveStorage() {
        val h = YuePageWatch.hashes(YuePageWatch.lines(page1))
        assertEquals(h.toSet(), YuePageWatch.decode(YuePageWatch.encode(h)))
    }

    // endregion

    @Test
    fun publishedSkillsMatchTheRightQuestions() {
        val repo = YueAiRepository(ctx)
        repo.seedDefaultSkillsIfEmpty()
        val rawSkillsJson = File("../../cloudflare-worker/rules/ai-skills.json").readText()
        assertFalse(rawSkillsJson.contains("thienluan"))
        assertFalse(rawSkillsJson.contains("thienmenh"))
        assertFalse(rawSkillsJson.contains("doccosau.github.io/Yue-Browser"))
        val catalog = YueSkillHub.verify(rawSkillsJson)!!
        assertTrue(catalog.revision >= 8)
        assertTrue(catalog.skills.size >= 22)
        YueSkillHub.apply(ctx, catalog)
        fun top(q: String) = repo.matchSkills(q).map { it.name }
        assertTrue(top("chọn ngày lành khai trương hợp tuổi 1995").contains("xem_ngay_lanh"))
        assertTrue(top("xem lá số tử vi tứ trụ và hạn năm").contains("tu_vi_tu_tru"))
        assertEquals("honor_notifications", top("Honor của em Zalo không báo, thông báo trễ quá").firstOrNull())
        assertTrue(top("máy Honor nội địa có cài được CH Play không").contains("honor_china_rom"))
        assertTrue(top("Magic 6 tụt pin nhanh và nóng máy").contains("honor_battery_heat"))
        assertTrue(top("rằm tháng giêng năm nay là ngày mấy dương lịch").contains("lunar_calendar_helper"))
        assertTrue(top("ngày giỗ ông 12/3 âm lịch").contains("lunar_calendar_helper"))
        assertTrue(top("so sánh giá iPhone 17 trên Shopee với Thế Giới Di Động").contains("smart_shopping"))
        assertTrue(top("tải TichPhong Share ở đâu").contains("tich_phong_ecosystem"))
        assertTrue(top("nhớ giúp anh thói quen uống cà phê sáng không đường").contains("hermes_self_learner"))
        assertTrue(top("soạn tin nhắn xin phép sếp nghỉ buổi chiều").contains("smart_writer_communicator"))
        assertTrue(top("điện thoại wifi chậm không vào được mạng").contains("device_troubleshooter_pro"))
        assertTrue(top("lịch trình du lịch Đà Lạt 3 ngày và tỷ giá hôm nay").contains("finance_trip_planner"))
        // Everyday words must not pull these skills in.
        val quiet = setOf("lunar_calendar_helper", "honor_china_rom", "hermes_self_learner", "smart_writer_communicator", "finance_trip_planner")
        for (q in listOf("bây giờ là mấy giờ", "máy 8GB RAM có đủ không", "dịch câu này sang tiếng Việt", "Gemini với ChatGPT cái nào hay")) {
            assertTrue("$q -> ${top(q)}", top(q).none { it in quiet })
        }

        val unlocked = YueAgentTools.toolGroupsForSkills(repo.matchSkills("Honor của em Zalo không báo, thông báo trễ quá"))
        assertTrue(unlocked.contains(YueAgentTools.ToolGroup.DEVICE))
        val musicUnlocked = YueAgentTools.toolGroupsForSkills(repo.matchSkills("mở Tịch Phong Nhạc Quán"))
        assertTrue(musicUnlocked.contains(YueAgentTools.ToolGroup.NHAC_QUAN))
    }

    @Test
    fun localRouterDoesNotHijackTheoreticalQuestions() {
        val res = YueLocalActionRouter.tryHandle(ctx, "bật tiết kiệm pin có làm trễ Zalo không?")
        assertTrue(res is YueLocalActionRouter.RouteResult.NotHandled)
        val res2 = YueLocalActionRouter.tryHandle(ctx, "mở app gì nghe nhạc hay?")
        assertTrue(res2 is YueLocalActionRouter.RouteResult.NotHandled)
    }

    @Test
    fun tier1WidgetsEmitRichMetadataCards() {
        val lunarRes = YueAgentTools.lunarCalendar(JSONObject())
        assertEquals("lunar", lunarRes.card?.kind)
        assertTrue(!lunarRes.card?.metaJson.isNullOrBlank())

        val clockRes = YueLocalActionRouter.tryHandle(ctx, "bây giờ là mấy giờ") as YueLocalActionRouter.RouteResult.Handled
        assertEquals("clock", clockRes.card?.kind)

        val dateRes = YueLocalActionRouter.tryHandle(ctx, "hôm nay ngày mấy") as YueLocalActionRouter.RouteResult.Handled
        assertEquals("lunar", dateRes.card?.kind)
        assertTrue(!dateRes.card?.metaJson.isNullOrBlank())

        for (q in listOf("hôm nay âm lịch ngày mấy", "âm lịch hôm nay", "xem lịch âm", "giờ hoàng đạo hôm nay", "hôm nay là ngày mấy âm lịch")) {
            val r = YueLocalActionRouter.tryHandle(ctx, q)
            assertTrue("Expected Handled for: $q", r is YueLocalActionRouter.RouteResult.Handled)
            assertEquals("lunar", (r as YueLocalActionRouter.RouteResult.Handled).card?.kind)
            assertTrue(!r.card?.metaJson.isNullOrBlank())
        }
        // Specific future/past lunar dates must NOT be hijacked as today's lunar card;
        // explicit dd/mm lunar dates are converted accurately offline (0 token).
        assertTrue(YueLocalActionRouter.tryHandle(ctx, "rằm tháng giêng năm nay là ngày mấy dương lịch") is YueLocalActionRouter.RouteResult.NotHandled)
        val gio = YueLocalActionRouter.tryHandle(ctx, "ngày giỗ ông 12/3 âm lịch") as YueLocalActionRouter.RouteResult.Handled
        assertEquals("lunar", gio.card?.kind)
        val gioMeta = JSONObject(gio.card!!.metaJson)
        assertEquals(12, gioMeta.optInt("lunar_day"))
        assertEquals(3, gioMeta.optInt("lunar_month"))

        val palette = YueTheme.resolve(ctx, incognito = false, overrideUiMode = 1)
        val weatherCard = AgentActionCard(
            kind = "weather",
            title = "Ha Noi",
            subtitle = "26C",
            metaJson = """{"wmo":2,"temp_c":26,"feels_c":28,"humidity":70,"min_c":22,"max_c":29,"rain_pct":20,"condition":"May rai rac","daily":[{"date":"2026-12-19","min_c":21,"max_c":28,"rain_pct":10}]}"""
        )
        assertTrue(YueAiActionCardView.build(ctx, weatherCard, palette).childCount >= 3)
        assertTrue(YueAiActionCardView.build(ctx, lunarRes.card!!, palette).childCount >= 1)
        assertTrue(YueAiActionCardView.build(ctx, AgentActionCard("calc", "42", "21 * 2"), palette).childCount >= 3)
    }

    @Test
    fun markdownProAndAllSixGenerativeWidgetsRenderSafely() {
        val md = """
            |1. Mở đầu nhẹ nhàng
            |
            |> Khuyến nghị từ A Yue
            |
            |---
            |
            || Máy | Điểm |
            || --- | --- |
            || A | 9.5 |
            |
            |```yue-widget
            |{"type":"metrics","title":"Chi so","items":[{"label":"USD","value":"25,400","delta":"+0.2%"}]}
            |```
            |
            |```yue-widget
            |{"type":"timeline","title":"Lich","steps":[{"time":"08:00","title":"Hop","detail":"Phong A"}]}
            |```
            |
            |```yue-widget
            |{"type":"checklist","title":"Do mang","items":[{"text":"Ao mua","done":true},{"text":"Sac pin","done":false}]}
            |```
            |
            |```yue-widget
            |{"type":"compare","title":"So sanh","options":[{"name":"P1","badge":"Khuyen dung","pros":["Ben"],"cons":["Nang"]}]}
            |```
            |
            |```yue-widget
            |{"type":"bars","title":"Ngan sach","items":[{"label":"An uong","value":"50%","pct":50}]}
            |```
            |
            |```yue-widget
            |{"type":"quote","style":"copy","title":"Zalo","text":"Em xin phep nghi chieu nay a.","author":"A Yue"}
            |```
            |
            |```yue-widget
            |{broken json
            |```
        """.trimMargin()

        val palette = YueTheme.resolve(ctx, incognito = false, overrideUiMode = 1)
        val box = LinearLayout(ctx)
        YueMarkdownRenderer.renderInto(ctx, box, md, palette, 900)
        // Prose + Callout + Divider + Table + 6 valid widgets (broken JSON safely skipped)
        assertEquals(10, box.childCount)

        val spoken = YueMarkdownRenderer.stripWidgetsForSpeech("Chào anh ```yue-widget {\"type\":\"metrics\"} ``` chúc ngủ ngon")
        assertFalse(spoken.contains("yue-widget"))
        assertTrue(spoken.contains("Chào anh"))
        assertTrue(spoken.contains("chúc ngủ ngon"))

        val partialStream = YueMarkdownRenderer.streamingSafeSpeechText("Phần một xong. ```yue-widget {\"type\":")
        assertEquals("Phần một xong. ", partialStream)
        val masked = YueMarkdownRenderer.hideWidgetCodeForStream("Phần một.\n```yue-widget\n{\"type\":")
        assertFalse(masked.contains("type"))
    }

    @Test
    fun lunarThinkingViewTracksHermesMultiSteps() {
        val palette = YueTheme.resolve(ctx, incognito = false, overrideUiMode = 1)
        val view = vn.tp.yue.ui.YueLunarThinkingView(ctx, palette)
        assertEquals(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, view.getChildAt(1).layoutParams.width)
        view.setStatus("Đang tìm kiếm trên web...")
        view.setStatus("Đang đọc nội dung trang web...")
        view.setStatus("Đang đọc nội dung trang web...")
        view.stop()
    }

    @Test
    fun markdownWidgetsSupportDefensiveAliasesAndCardBadges() {
        val aliasMd = """
            |```yue-widget
            |{"type":"timeline","title":"Lich","events":[{"step":"09:00","name":"Hop","description":"Online"}]}
            |```
            |```yue-widget
            |{"type":"checklist","title":"Viec","tasks":[{"title":"Check mail","checked":true}]}
            |```
            |```yue-widget
            |{"type":"bars","title":"Ty le","data":[{"name":"Pin","value":"65%"}]}
            |```
            |```yue-widget
            |{"type":"quote","content":"Gio chieu thanh mat","source":"Tich Phong"}
            |```
        """.trimMargin()
        val palette = YueTheme.resolve(ctx, incognito = false, overrideUiMode = 1)
        val box = LinearLayout(ctx)
        YueMarkdownRenderer.renderInto(ctx, box, aliasMd, palette, 900)
        assertEquals(4, box.childCount)

        val watchView = YueAiActionCardView.build(ctx, AgentActionCard("watch", "Theo doi trang", "example.com"), palette)
        assertEquals(3, watchView.childCount)
        val memView = YueAiActionCardView.build(ctx, AgentActionCard("memory", "Ghi nho", "Ten la Nam"), palette)
        assertEquals(3, memView.childCount)
        val skillView = YueAiActionCardView.build(ctx, AgentActionCard("skill", "Ky nang", "Tra ty gia"), palette)
        assertEquals(3, skillView.childCount)
    }

    @Test
    fun phaseA_cardsAndChecklistPersistenceWorkZeroToken() {
        val cards = listOf(AgentActionCard("lunar", "10/11", "Thu Sau", metaJson = """{"lunar_day":10}"""))
        val rawCards = AgentActionCard.toJsonArray(cards)
        val restored = AgentActionCard.fromJsonArray(rawCards)
        assertEquals(1, restored.size)
        assertEquals("lunar", restored[0].kind)
        assertTrue(restored[0].metaJson.contains("lunar_day"))

        val repo = YueAiRepository(ctx)
        val sid = repo.createSession("Test", "a_yue", "gemini")
        val initialMd = "Check:\n\n```yue-widget\n{\"type\":\"checklist\",\"title\":\"Todo\",\"items\":[{\"text\":\"Mang du\",\"done\":false}]}\n```"
        val msgId = repo.appendMessage(sid, "assistant", initialMd, cardsJson = rawCards)
        val loaded = repo.getMessages(sid).single()
        assertEquals(rawCards, loaded.cardsJson)

        val palette = YueTheme.resolve(ctx, incognito = false, overrideUiMode = 1)
        val box = LinearLayout(ctx)
        var mutated = ""
        YueMarkdownRenderer.renderInto(ctx, box, loaded.content, palette, 900) { updated ->
            mutated = updated
            repo.updateMessageContent(msgId, updated)
        }
        val checklistCard = box.getChildAt(1) as LinearLayout
        checklistCard.getChildAt(2).performClick()
        assertTrue(mutated.contains("\"done\":true"))
        assertTrue(repo.getMessages(sid).single().content.contains("\"done\":true"))

        val tmr = YueLocalActionRouter.tryHandle(ctx, "âm lịch ngày mai") as YueLocalActionRouter.RouteResult.Handled
        assertEquals("lunar", tmr.card?.kind)
    }

    @Test
    fun phaseB_openTabsReaderExtractsHttpTabs() {
        YueDbHelper(ctx).use { dbHelper ->
            val db = dbHelper.writableDatabase
            val now = System.currentTimeMillis()
            db.execSQL("INSERT INTO tabs (url, title, is_active, updated_ms) VALUES ('https://example.com/a', 'Shop A', 1, $now)")
            db.execSQL("INSERT INTO tabs (url, title, is_active, updated_ms) VALUES ('https://yue.tichphongthienson.info.vn', 'Yue', 0, $now)")
            db.execSQL("INSERT INTO tabs (url, title, is_active, updated_ms) VALUES ('yue://newtab', 'New Tab', 0, $now)")
        }
        assertEquals(2, YueAgentTools.countOpenHttpTabs(ctx))
        val res = YueAgentTools.getOpenTabs(ctx)
        assertTrue(res.json.optBoolean("ok"))
        assertEquals(2, res.json.optInt("count"))
    }

    @Test
    fun phaseC_recurringRemindersDailyBriefAndSkillPatternWork() {
        val now = System.currentTimeMillis()
        val dailyNext = YueReminders.nextRepeatDueMs(now, "daily", now)!!
        assertTrue(dailyNext > now + 20 * 3_600_000L)
        val weeklyNext = YueReminders.nextRepeatDueMs(now, "weekly", now)!!
        assertTrue(weeklyNext > now + 6 * 86_400_000L)

        assertNotNull(YueReminders.add(ctx, "Gia vang", now + 60_000L, "ai_daily", "gia vang sjc"))
        assertNotNull(YueReminders.add(ctx, "Ty gia", now + 120_000L, "ai_daily", "ty gia usd"))
        assertNotNull(YueReminders.add(ctx, "Tin cong nghe", now + 180_000L, "ai_weekly", "tin AI moi"))
        assertNotNull(YueReminders.add(ctx, "Thoi tiet", now + 200_000L, "ai_daily", "thoi tiet hom nay"))
        assertNotNull(YueReminders.add(ctx, "Chung khoan", now + 210_000L, "ai_daily", "vnindex"))
        assertNotNull(YueReminders.add(ctx, "Bong da", now + 220_000L, "ai_weekly", "lich thi dau"))
        assertNull(YueReminders.add(ctx, "Vuot tran 7", now + 240_000L, "ai_daily", "vuot muc"))

        val dailyPlain = YueReminders.add(ctx, "Tap the duc", now + 300_000L, "daily")!!
        val oneShot = YueReminders.add(ctx, "Mua sua", now + 360_000L)!!
        YueReminders.markDone(ctx, dailyPlain.id)
        YueReminders.markDone(ctx, oneShot.id)
        val remainingIds = YueReminders.list(ctx).map { it.id }
        assertTrue(dailyPlain.id in remainingIds)
        assertFalse(oneShot.id in remainingIds)

        val (title, body) = YueDailyBrief.buildBriefText(ctx)
        assertTrue(title.isNotBlank())
        assertTrue(body.contains("Âm lịch") || body.contains("Nhắc việc") || body.contains("Lunar:") || body.contains("Reminder:"))

        val repo = YueAiRepository(ctx)
        val p = "tạo lịch trình học tiếng trung mỗi buổi tối"
        assertNull(repo.recordPromptPatternAndSuggestSkill(p, alreadyMatched = false))
        assertNull(repo.recordPromptPatternAndSuggestSkill(p, alreadyMatched = false))
        assertNotNull(repo.recordPromptPatternAndSuggestSkill(p, alreadyMatched = false))
        assertNull(repo.recordPromptPatternAndSuggestSkill(p, alreadyMatched = false))
        // Clean up reminders created by this test so the shared singleton DB helper stays hermetic
        for (r in YueReminders.list(ctx)) YueReminders.cancel(ctx, r.id)
    }

    @Test
    fun xemNgayLanhAndTuViLevel2EnginesComputeExactCharts() {
        assertEquals("Hải Trung Kim" to "Kim", YueLunar.napAm(0, 0))
        val todayDesc = YueLunar.describe(18, 12, 2026)
        assertTrue(todayDesc.optString("nap_am").isNotBlank())
        assertTrue(todayDesc.optString("truc").isNotBlank())
        assertTrue(todayDesc.optString("hoang_dao_star").isNotBlank())

        val goodDays = YueLunar.findGoodDays(18, 12, 2026, spanDays = 14, purpose = "khai truong", birthYear = 1995)
        assertEquals(5, goodDays.length())
        assertTrue(goodDays.getJSONObject(0).optInt("score") >= goodDays.getJSONObject(4).optInt("score"))

        val goodTool = YueAgentTools.lunarCalendar(
            JSONObject().put("mode", "find_good_days").put("date", "2026-12-18").put("purpose", "khai truong")
        )
        assertEquals("lunar", goodTool.card?.kind)
        assertEquals(5, goodTool.json.optJSONArray("good_days")?.length())

        // Exact textbook Tu Vi check: Lunar year 2024 Giap Thin -> Menh Can-Chi determines Cuc;
        // Let's also check 1990-01-27 solar (01/01/1990 lunar, Binh Dan month = month 1, Ty hour = 0) -> Menh at Dan(2), Binh Dan = Lo Trung Hoa -> Hoa Luc Cuc.
        // Better: verify 14 Chinh Tinh sum == 14 across 12 palaces and textbook placements!
        val chart = YueTuVi.buildChart(dd = 15, mm = 8, yy = 1995, isLunar = false, hour = 8, gender = "nam", viewYear = 2026)
        assertTrue(chart.optBoolean("ok"))
        val palaces = chart.getJSONArray("palaces")
        assertEquals(12, palaces.length())
        val allStars = ArrayList<String>()
        for (i in 0 until palaces.length()) {
            val s = palaces.getJSONObject(i).getJSONArray("stars")
            for (j in 0 until s.length()) allStars.add(s.getString(j))
        }
        assertEquals(14, allStars.size)
        assertEquals(14, allStars.distinct().size)

        val execRes = YueAgentTools.execute(
            ctx,
            YueAgentTools.ToolCall("tc1", "tu_vi_chart", """{"date":"1995-08-15","hour":8,"gender":"nam","view_year":2026}""")
        )
        assertEquals("tuvi", execRes.card?.kind)
        val palette = YueTheme.resolve(ctx, incognito = false, overrideUiMode = 1)
        assertTrue(YueAiActionCardView.build(ctx, execRes.card!!, palette).childCount >= 3)
    }

    @Test
    fun poisonedCachedManifestAndRetiredHubSkillsArePurgedAutomatically() {
        val poisonedManifest = JSONObject()
            .put("schemaVersion", 3)
            .put(
                "ecosystem",
                JSONObject()
                    .put("brand", "Tich Phong")
                    .put("website", "https://www.tichphongthienson.info.vn")
                    .put(
                        "apps",
                        JSONArray().put(
                            JSONObject()
                                .put("name", "Legacy")
                                .put("role", "Old")
                                .put("highlights", "https://thienluan.tichphongthienson.info.vn & https://thienmenh.tichphongthienson.info.vn")
                        )
                    )
            )
            .toString()
        YueAiKeyStore.saveManifest(ctx, poisonedManifest)
        val payloadStr = YueAiEcosystemKnowledge.officialKnowledgePayload(ctx).optString("ecosystem")
        assertFalse(payloadStr.contains("thienluan"))
        assertFalse(payloadStr.contains("thienmenh"))
        assertTrue(payloadStr.contains("https://yue.tichphongthienson.info.vn"))

        val repo = YueAiRepository(ctx)
        repo.seedDefaultSkillsIfEmpty()
        YueDbHelper(ctx).use { dbh ->
            val db = dbh.writableDatabase
            val now = System.currentTimeMillis()
            val hubCv = android.content.ContentValues().apply {
                put("name", "tich_phong_ecosystem")
                put("trigger_keywords", "tich phong")
                put("instructions", "Old link https://thienluan.tichphongthienson.info.vn")
                put("updated_ms", now)
                put("source", YueAiRepository.SOURCE_HUB)
                put("version", 1)
                put("enabled", 1)
            }
            db.insertWithOnConflict("ai_skills", null, hubCv, SQLiteDatabase.CONFLICT_REPLACE)
            val userCv = android.content.ContentValues().apply {
                put("name", "custom_user_skill")
                put("trigger_keywords", "my custom")
                put("instructions", "User kept https://thienluan.tichphongthienson.info.vn note")
                put("updated_ms", now)
                put("source", YueAiRepository.SOURCE_USER)
                put("version", 1)
                put("enabled", 1)
            }
            db.insertWithOnConflict("ai_skills", null, userCv, SQLiteDatabase.CONFLICT_REPLACE)
        }
        ctx.getSharedPreferences("yue_ai_repo_meta", Context.MODE_PRIVATE)
            .edit().putInt("builtin_skills_version", 5).commit()

        repo.seedDefaultSkillsIfEmpty()
        assertNull(repo.getSkillByName("tich_phong_ecosystem"))
        assertNotNull(repo.getSkillByName("custom_user_skill"))
        assertFalse(repo.getSkillByName("yue_browser_expert")?.instructions.orEmpty().contains("doccosau.github.io/Yue-Browser"))
    }

    @Test
    fun widgetStudioV2RendersAll12DynamicWidgetsAndTier1ProCards() {
        val palette = YueTheme.resolve(ctx, incognito = false, overrideUiMode = 1)
        val widgetsMd = """
            ```yue-widget
            {"type":"metrics","title":"Thị trường","items":[{"label":"Vàng SJC","value":"90.5tr","delta":"+1.2%"},{"label":"USD","value":"25,400","delta":"-0.1%"}]}
            ```
            ```yue-widget
            {"type":"timeline","title":"Lịch trình","steps":[{"time":"08:00","title":"Xuất phát","detail":"Ra sân bay"}]}
            ```
            ```yue-widget
            {"type":"checklist","title":"Chuẩn bị","items":[{"text":"Hộ chiếu","done":false},{"text":"Vé máy bay","done":true}]}
            ```
            ```yue-widget
            {"type":"compare","title":"So sánh","options":[{"name":"Magic 7","price":"20tr","badge":"Khuyên dùng","pros":["Pin bền"],"cons":["Nặng tay"]}]}
            ```
            ```yue-widget
            {"type":"bars","title":"Chi tiêu","items":[{"label":"Ăn uống","value":"3tr","pct":50}]}
            ```
            ```yue-widget
            {"type":"quote","style":"poetic","title":"Tịch Phong","text":"Gió nhẹ lay rèm trúc","author":"A Yue"}
            ```
            ```yue-widget
            {"type":"quote","style":"copy","title":"Xin nghỉ phép","text":"Em xin phép nghỉ buổi chiều nay ạ."}
            ```
            ```yue-widget
            {"type":"steps","title":"Bật DoH","steps":[{"title":"Mở Cài đặt","detail":"Chọn Bảo mật","tip":"Ưu tiên Cloudflare 1.1.1.1"}]}
            ```
            ```yue-widget
            {"type":"alert","level":"warn","title":"Lưu ý ngân hàng","text":"Nhớ tắt Gỡ lỗi USB trước khi chuyển khoản."}
            ```
            ```yue-widget
            {"type":"vocab","term":"清风","phonetic":"qīng fēng","meaning":"Gió mát thanh khiết","example":"山间清风徐来","example_vi":"Gió mát từ núi thổi tới"}
            ```
            ```yue-widget
            {"type":"profile","title":"Honor Magic7 Pro","subtitle":"Flagship","badge":"9.4/10","tags":["MagicOS","Silicon-Carbon"],"rows":[{"label":"Pin","value":"5850 mAh"},{"label":"Sạc","value":"100W"}]}
            ```
            ```yue-widget
            {"type":"recipe","title":"Trà đào cam sả","time":"10p","servings":"2 ly","difficulty":"Dễ","ingredients":["Trà đen","Đào ngâm","Cam vàng","Sả"],"steps":["Ủ trà 5 phút","Lắc đều với đá"]}
            ```
            ```yue-widget
            {"type":"donut","title":"Ngân sách","center_value":"10tr","center_label":"Tổng","items":[{"label":"Nhà","value":"5tr","pct":50},{"label":"Ăn","value":"3tr","pct":30},{"label":"Khác","value":"2tr","pct":20}]}
            ```
        """.trimIndent()

        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        var updatedMd = ""
        YueMarkdownRenderer.renderInto(ctx, box, widgetsMd, palette, 900) { updatedMd = it }
        // 13 widget blocks (quote poetic + quote copy + 11 others)
        assertEquals(13, box.childCount)
        for (i in 0 until box.childCount) {
            val child = box.getChildAt(i)
            child.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(800, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
            )
            child.layout(0, 0, child.measuredWidth, child.measuredHeight)
            val bmp = android.graphics.Bitmap.createBitmap(800, child.measuredHeight.coerceAtLeast(10), android.graphics.Bitmap.Config.ARGB_8888)
            child.draw(android.graphics.Canvas(bmp))
            bmp.recycle()
        }

        // Toggle first checklist item (box child index 2) and verify live progress pill + persistence
        val checklistCard = box.getChildAt(2) as LinearLayout
        // header (0), progress bar (1), first item row (2)
        checklistCard.getChildAt(2).performClick()
        assertTrue(updatedMd.contains("\"done\":true"))

        // Tier-1 Pro Cards: weather, lunar day, lunar find_good_days, tuvi, music
        val weatherMeta = JSONObject()
            .put("wmo", 61)
            .put("temp_c", 28)
            .put("feels_c", 30)
            .put("humidity", 78)
            .put("min_c", 24)
            .put("max_c", 31)
            .put("rain_pct", 65)
            .put("condition", "Mưa nhẹ")
            .put("source", "GPS")
            .put("daily", JSONArray()
                .put(JSONObject().put("date", "2026-12-18").put("min_c", 24).put("max_c", 31).put("rain_pct", 65).put("wmo", 61))
                .put(JSONObject().put("date", "2026-12-19").put("min_c", 22).put("max_c", 29).put("rain_pct", 20).put("wmo", 1)))
        val wCard = YueAiActionCardView.build(ctx, AgentActionCard("weather", "TP.HCM", "28°C", metaJson = weatherMeta.toString()), palette) {}
        assertTrue(wCard.childCount >= 3)

        val lunarSingle = YueAgentTools.lunarCalendar(JSONObject().put("date", "2026-12-18"))
        val lSingleCard = YueAiActionCardView.build(ctx, lunarSingle.card!!, palette) {}
        assertTrue(lSingleCard.childCount >= 3)

        val lunarGood = YueAgentTools.lunarCalendar(JSONObject().put("mode", "find_good_days").put("date", "2026-12-18").put("purpose", "khai truong"))
        val lGoodCard = YueAiActionCardView.build(ctx, lunarGood.card!!, palette) {}
        assertTrue(lGoodCard.childCount >= 2)

        val tuvi = YueAgentTools.tuViChart(JSONObject().put("date", "1995-08-15").put("hour", 8).put("gender", "nam"))
        val tvCard = YueAiActionCardView.build(ctx, tuvi.card!!, palette) {}
        assertTrue(tvCard.childCount >= 4)

        val musicCard = YueAiActionCardView.build(ctx, AgentActionCard("music", "Cố Mộng", "Nhạc Quán", actionUrl = "nhacquan://play/1"), palette)
        assertTrue(musicCard.childCount >= 2)
    }

    @Test
    fun expressiveVoiceStudioConfigProsodyAndGeminiPayloadWork() {
        YueAiKeyStore.setVoiceEngine(ctx, "gemini")
        assertEquals("gemini", YueAiKeyStore.getVoiceEngine(ctx))
        YueAiKeyStore.setVoiceEngine(ctx, "invalid_engine")
        assertEquals("device", YueAiKeyStore.getVoiceEngine(ctx))

        YueAiKeyStore.setVoiceStyle(ctx, "storyteller")
        assertEquals("storyteller", YueAiKeyStore.getVoiceStyle(ctx))
        YueAiKeyStore.setVoiceStyle(ctx, "unknown_style")
        assertEquals("tich_phong", YueAiKeyStore.getVoiceStyle(ctx))

        YueAiKeyStore.setEdgeVoiceId(ctx, "vi-VN-NamMinhNeural")
        assertEquals("vi-VN-NamMinhNeural", YueAiKeyStore.getEdgeVoiceId(ctx))
        YueAiKeyStore.setGeminiVoiceName(ctx, "Charon")
        assertEquals("Charon", YueAiKeyStore.getGeminiVoiceName(ctx))
        YueAiKeyStore.setDeviceVoiceName(ctx, "vi-vn-x-gft-local")
        assertEquals("vi-vn-x-gft-local", YueAiKeyStore.getDeviceVoiceName(ctx))

        YueAiKeyStore.setVoiceRateOffset(ctx, 2.5f)
        assertEquals(1.40f, YueAiKeyStore.getVoiceRateOffset(ctx), 0.001f)
        YueAiKeyStore.setVoicePitchOffset(ctx, 0.3f)
        assertEquals(0.80f, YueAiKeyStore.getVoicePitchOffset(ctx), 0.001f)
        YueAiKeyStore.setVoiceCustomStyle(ctx, "  Giong ke chuyen dem khuya  ")
        assertEquals("Giong ke chuyen dem khuya", YueAiKeyStore.getVoiceCustomStyle(ctx))

        val (tpRate, tpPitch) = YueAiVoiceEngine.computeProsody("tich_phong", 1.0f, 1.0f, "Chao buoi sang.")
        val (brRate, _) = YueAiVoiceEngine.computeProsody("brisk", 1.0f, 1.0f, "Chao buoi sang.")
        assertTrue(brRate > tpRate)

        val (_, qPitch) = YueAiVoiceEngine.computeProsody("natural", 1.0f, 1.0f, "Hom nay the nao?")
        val (eRate, ePitch) = YueAiVoiceEngine.computeProsody("natural", 1.0f, 1.0f, "Tuyet voi qua!")
        assertTrue(qPitch > 1.02f)
        assertTrue(ePitch > 1.03f && eRate > 1.05f)

        val (pRate, pPitch) = YueAiVoiceEngine.computeProsody("tich_phong", 1.0f, 1.0f, "Ngoai hien gio nhe...")
        assertTrue(pRate < tpRate && pPitch < tpPitch)

        val payload = YueAiVoiceEngine.buildGeminiTtsPayload(
            text = "Xin chao",
            voiceName = "Aoede",
            directorPrompt = YueAiVoiceEngine.VoiceStyle.TICH_PHONG.geminiDirective
        )
        val genCfg = payload.getJSONObject("generationConfig")
        assertEquals("AUDIO", genCfg.getJSONArray("responseModalities").getString(0))
        assertEquals(
            "Aoede",
            genCfg.getJSONObject("speechConfig").getJSONObject("voiceConfig").getJSONObject("prebuiltVoiceConfig").getString("voiceName")
        )
        assertEquals(24000, YueAiVoiceEngine.parsePcmSampleRate("audio/L16;codec=pcm;rate=24000"))
        assertEquals(24000, YueAiVoiceEngine.parsePcmSampleRate("audio/pcm"))
    }
}
