package vn.tp.yue.ai

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class YueOfflineSkillEngineTest {

    private fun fixedNow(year: Int, month: Int, day: Int, hour: Int = 9, minute: Int = 0): Long =
        Calendar.getInstance().apply {
            set(year, month - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test fun lunarConversionHandlesSolarLunarAndMilestones() {
        val now = fixedNow(2026, 12, 22)
        val solarToLunar = YueOfflineSkillEngine.handleLunarConversion("doi ngay 22/12/2026 duong sang am", now)
        assertNotNull(solarToLunar)
        assertEquals("lunar", solarToLunar!!.card?.kind)
        assertTrue(solarToLunar.replyText.contains("Can chi:"))

        val ram = YueOfflineSkillEngine.handleLunarConversion("ram thang nay ngay nao", now)
        assertNotNull(ram)
        assertEquals("lunar", ram!!.card?.kind)
        assertTrue(ram.replyText.contains("15/"))

        val mung1 = YueOfflineSkillEngine.handleLunarConversion("mung 1 toi ngay bao nhieu", now)
        assertNotNull(mung1)
        assertTrue(mung1!!.replyText.contains("M\u00F9ng 1"))

        val tet = YueOfflineSkillEngine.handleLunarConversion("tet nguyen dan nam nay", now)
        assertNotNull(tet)
        assertEquals("lunar", tet!!.card?.kind)
    }

    @Test fun goodDaysHandlesPurposeAndBirthYear() {
        val now = fixedNow(2026, 12, 22)
        val res = YueOfflineSkillEngine.handleGoodDays("xem ngay tot khai truong thang nay sinh nam 1995", now)
        assertNotNull(res)
        assertEquals("lunar", res!!.card?.kind)
        assertTrue(res.replyText.contains("30 ng\u00E0y t\u1EDBi"))
        assertTrue(res.replyText.contains("1995"))
        assertTrue(res.replyText.contains("khai truong"))

        val enRes = YueOfflineSkillEngine.handleGoodDays("good days this week", now)
        assertNotNull(enRes)
        assertTrue(enRes!!.replyText.contains("7 ng\u00E0y t\u1EDBi"))
    }

    @Test fun tuViPromptsWhenMissingAndBuildsChartWhenComplete() {
        val now = fixedNow(2026, 12, 22)
        val missing = YueOfflineSkillEngine.handleTuVi("xem tu vi cho anh", now)
        assertNotNull(missing)
        assertNull(missing!!.card)
        assertTrue(missing.replyText.contains("15/08/1995"))

        val yearOnly = YueOfflineSkillEngine.handleTuVi("sinh nam 1995 menh gi", now)
        assertNotNull(yearOnly)
        assertNull(yearOnly!!.card)
        assertTrue(yearOnly.replyText.contains("1995"))
        assertTrue(yearOnly.replyText.contains("Tam Tai"))

        val full = YueOfflineSkillEngine.handleTuVi("xem tu vi 15/08/1995 7h nam", now)
        assertNotNull(full)
        assertEquals("tuvi", full!!.card?.kind)
        assertTrue(full.replyText.contains("T\u1EE9 Tr\u1EE5:"))
    }

    @Test fun reminderParserHandlesRelativeAndVietnameseDayCues() {
        val now = fixedNow(2026, 12, 22, 9, 0)

        val relVi = YueOfflineSkillEngine.parseReminderDueMs("15 phut nua uong nuoc", now)
        assertEquals(now + 15 * 60_000L, relVi)

        val relEn = YueOfflineSkillEngine.parseReminderDueMs("in 15 minutes to drink water", now)
        assertEquals(now + 15 * 60_000L, relEn)

        val tmrAfternoon = YueOfflineSkillEngine.parseReminderDueMs("chieu mai goi khach", now)
        assertNotNull(tmrAfternoon)
        val cal = Calendar.getInstance().apply { timeInMillis = tmrAfternoon!! }
        assertEquals(23, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(15, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))

        val explicit = YueOfflineSkillEngine.parseReminderDueMs("ngay mai 8h30 hop nhom", now)
        assertNotNull(explicit)
        val cal2 = Calendar.getInstance().apply { timeInMillis = explicit!! }
        assertEquals(23, cal2.get(Calendar.DAY_OF_MONTH))
        assertEquals(8, cal2.get(Calendar.HOUR_OF_DAY))
        assertEquals(30, cal2.get(Calendar.MINUTE))
    }

    @Test fun reminderAndWatchCommandsWorkAgainstLocalDb() {
        val ctx = RuntimeEnvironment.getApplication()
        val now = fixedNow(2026, 12, 22, 9, 0)

        val emptyRem = YueOfflineSkillEngine.handleReminderCommand(ctx, "xem nhac viec", "xem nhac viec", now)
        assertNotNull(emptyRem)

        val badWatch = YueOfflineSkillEngine.handlePageWatchCommand(ctx, "theo doi trang nay", "theo doi trang nay", "", "")
        assertNotNull(badWatch)
        assertTrue(badWatch!!.replyText.contains("http") || badWatch.replyText.contains("m\u1EDF trang web"))

        val addedWatch = YueOfflineSkillEngine.handlePageWatchCommand(
            ctx,
            "bao anh khi co chuong moi",
            "bao anh khi co chuong moi",
            "https://example.com/truyen-hay",
            "Truyen Hay"
        )
        assertNotNull(addedWatch)
        assertEquals("watch", addedWatch!!.card?.kind)
        val watches = YuePageWatch.list(ctx)
        assertEquals(1, watches.size)
        assertEquals("Ch\u01B0\u01A1ng", watches[0].keyword)

        val removed = YueOfflineSkillEngine.handlePageWatchCommand(
            ctx,
            "ngung theo doi ${watches[0].id}",
            "ngung theo doi ${watches[0].id}",
            "",
            ""
        )
        assertNotNull(removed)
        assertTrue(YuePageWatch.list(ctx).isEmpty())
    }

    @Test fun playbookResponderStripsLlmDirectivesAndAttachesSafeCards() {
        val ctx = RuntimeEnvironment.getApplication()
        val skill = YueAiRepository.AiSkill(
            name = "honor_notifications",
            triggerKeywords = "thong bao tre, honor thong bao",
            instructions = "Ap dung cho may Honor.\n1) Bat Tu khoi chay.\nMo nhanh cai dat bang `device_action` (apps, notifications, battery).\nKhong doan ten menu khac; hoi ban MagicOS.",
            source = YueAiRepository.SOURCE_HUB,
            version = 1
        )
        val res = YueOfflineSkillEngine.tryAnswerPlaybook(ctx, listOf(skill), "sua thong bao tre honor")
        assertNotNull(res)
        assertFalse(res!!.replyText.contains("device_action"))
        assertFalse(res.replyText.contains("Khong doan ten menu"))
        assertTrue(res.replyText.contains("Bat Tu khoi chay"))
        assertTrue(res.allCards().any { it.actionUrl.startsWith(YueOfflineSkillEngine.INTERNAL_DEVICE_SETTING_PREFIX) })

        val nonPlaybook = YueAiRepository.AiSkill(
            name = "smart_writer_communicator",
            triggerKeywords = "viet email",
            instructions = "Draft an email.",
            source = YueAiRepository.SOURCE_HUB,
            version = 1
        )
        assertNull(YueOfflineSkillEngine.tryAnswerPlaybook(ctx, listOf(nonPlaybook), "viet email xin nghi"))
    }

    @Test fun noKeyUpgradeCardRoutesToInternalAiSettings() {
        val textRes = YueOfflineSkillEngine.buildNoKeyUpgradeResult(hasImage = false)
        assertEquals(YueOfflineSkillEngine.INTERNAL_AI_SETTINGS_URI, textRes.card?.actionUrl)
        assertTrue(textRes.replyText.contains("API key"))

        val imgRes = YueOfflineSkillEngine.buildNoKeyUpgradeResult(hasImage = true)
        assertEquals(YueOfflineSkillEngine.INTERNAL_AI_SETTINGS_URI, imgRes.card?.actionUrl)
        assertTrue(imgRes.replyText.contains("d\u1ECBch \u1EA3nh"))
    }

    @Test fun scheduledTaskParserAndAgentSchedulingRespectOnceVsRecurring() {
        val ctx = RuntimeEnvironment.getApplication()
        for (r in YueReminders.list(ctx)) YueReminders.cancel(ctx, r.id)
        val now = fixedNow(2026, 12, 22, 6, 0)

        val dailyRaw = "m\u1ED7i s\u00E1ng 7h t\u00F3m t\u1EAFt gi\u00E1 v\u00E0ng"
        val dailyRes = YueOfflineSkillEngine.tryHandleEngineSkill(ctx, dailyRaw, nowMs = now)
        assertNotNull(dailyRes)
        val dailyTask = YueReminders.list(ctx).firstOrNull { it.aiPrompt.contains("gi\u00E1 v\u00E0ng") }
        assertNotNull(dailyTask)
        assertEquals("ai_daily", dailyTask!!.repeatRule)
        assertTrue(dailyTask.aiPrompt.isNotBlank())

        YueReminders.setPaused(ctx, dailyTask.id, true)
        assertTrue(YueReminders.getMeta(ctx, dailyTask.id).paused)
        YueReminders.setPaused(ctx, dailyTask.id, false)
        assertFalse(YueReminders.getMeta(ctx, dailyTask.id).paused)

        // Agent tool: explicit one-time AI prompt stays "" (never forced to "ai_daily")
        val onceArgs = org.json.JSONObject()
            .put("action", "add")
            .put("text", "T\u00F3m t\u1EAFt tin c\u00F4ng ngh\u1EC7")
            .put("in_minutes", 30)
            .put("repeat", "once")
            .put("ai_prompt", "T\u00F3m t\u1EAFt tin c\u00F4ng ngh\u1EC7 m\u1EDBi nh\u1EA5t")
        val onceTool = YueAgentScheduling.reminder(ctx, onceArgs)
        assertTrue(onceTool.json.optBoolean("ok"))
        val onceTask = YueReminders.list(ctx).firstOrNull { it.text.contains("tin c\u00F4ng ngh\u1EC7") }
        assertNotNull(onceTask)
        assertEquals("", onceTask!!.repeatRule)
        assertTrue(onceTask.aiPrompt.isNotBlank())

        // Recurring next due calculation handles ai_* prefixes
        val nextDay = YueReminders.nextRepeatDueMs(now, "ai_daily", now)
        assertNotNull(nextDay)
        assertTrue(nextDay!! > now)
        assertNull(YueReminders.nextRepeatDueMs(now, "", now))

        // Cleanup
        YueReminders.cancel(ctx, dailyTask.id)
        YueReminders.cancel(ctx, onceTask.id)
    }
}
