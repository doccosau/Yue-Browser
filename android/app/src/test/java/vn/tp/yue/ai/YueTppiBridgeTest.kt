package vn.tp.yue.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class YueTppiBridgeTest {

    @Test
    fun trustedPackageAndDigestRules() {
        assertTrue(YueTppiBridge.isTrustedPackage("vn.tp.powerintelligence", isDebugBuild = false))
        assertFalse(YueTppiBridge.isTrustedPackage("vn.tp.powerintelligence.debug", isDebugBuild = false))
        assertTrue(YueTppiBridge.isTrustedPackage("vn.tp.powerintelligence.debug", isDebugBuild = true))
        assertFalse(YueTppiBridge.isTrustedPackage("com.evil.spoof", isDebugBuild = true))

        val expected = YueTppiBridge.PINNED_RELEASE_SHA256
            .chunked(2)
            .map { it.toInt(16).toByte() }
            .toByteArray()
        assertTrue(YueTppiBridge.matchesPinnedDigest(expected))
        val tampered = expected.copyOf().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() }
        assertFalse(YueTppiBridge.matchesPinnedDigest(tampered))
        assertFalse(YueTppiBridge.matchesPinnedDigest(MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1, 2, 3))))
    }

    @Test
    fun deepLinkBuilderUsesAllowedRoutes() {
        assertEquals("tppi://screen/health", YueTppiBridge.buildCardDeepLink("health"))
        assertEquals("tppi://screen/supercharge", YueTppiBridge.buildCardDeepLink("supercharge"))
        assertEquals("tppi://screen/activity", YueTppiBridge.buildCardDeepLink("activity"))
        assertEquals("tppi://screen/tools", YueTppiBridge.buildCardDeepLink("tools"))
        assertEquals("tppi://screen/dashboard", YueTppiBridge.buildCardDeepLink("unknown_screen"))
    }

    @Test
    fun toolGroupRoutingIncludesTppiForBatteryAndPowerQueries() {
        assertTrue(YueAgentTools.ToolGroup.TPPI in YueAgentTools.selectRelevantGroups("Pin máy Honor của anh còn bao nhiêu %?"))
        assertTrue(YueAgentTools.ToolGroup.TPPI in YueAgentTools.selectRelevantGroups("Kiểm tra độ chai pin SoH và nội trở BMS"))
        assertTrue(YueAgentTools.ToolGroup.TPPI in YueAgentTools.selectRelevantGroups("Bật sạc bypass và giới hạn sạc 80%"))
        assertTrue(YueAgentTools.ToolGroup.TPPI in YueAgentTools.selectRelevantGroups("Bật tách nguồn khi chơi game"))
        assertTrue(YueAgentTools.ToolGroup.TPPI in YueAgentTools.selectRelevantGroups("Thanh Hải Hồ dung lượng 5600 mAh"))
        assertTrue(YueAgentTools.ToolGroup.TPPI in YueAgentTools.selectRelevantGroups("còn dùng được bao lâu"))
        assertTrue(YueAgentTools.ToolGroup.TPPI in YueAgentTools.selectRelevantGroups("Máy nóng quá, làm mát máy giúp"))
        assertFalse(YueAgentTools.ToolGroup.TPPI in YueAgentTools.selectRelevantGroups("Hôm nay thời tiết Hà Nội thế nào?"))
    }

    @Test
    fun skillToToolGroupMapsAllFiveBatterySkillsToTppi() {
        val dummySkills = listOf(
            "honor_battery_heat",
            "tich_phong_ecosystem",
            "tppi_battery_doctor",
            "tppi_charge_coach",
            "tppi_drain_optimizer"
        ).map { name ->
            YueAiRepository.AiSkill(name = name, triggerKeywords = "", instructions = "")
        }
        val mapped = YueAgentTools.toolGroupsForSkills(dummySkills)
        assertTrue(YueAgentTools.ToolGroup.TPPI in mapped)
        for (id in listOf("tppi_battery_doctor", "tppi_charge_coach", "tppi_drain_optimizer")) {
            val single = YueAgentTools.toolGroupsForSkills(listOf(YueAiRepository.AiSkill(id, "", "")))
            assertTrue("Expected TPPI group for $id", YueAgentTools.ToolGroup.TPPI in single)
        }
    }

    @Test
    fun localRouterMatchesDirectCommandsAndSkipsGenericOrAnalyticalQueries() {
        assertEquals("open_screen", YueLocalActionRouter.matchTppiLocalIntent("mở TPPI"))
        assertEquals("trigger_cooling", YueLocalActionRouter.matchTppiLocalIntent("làm mát máy"))
        assertEquals("trigger_cooling", YueLocalActionRouter.matchTppiLocalIntent("dọn app chạy ngầm"))
        assertEquals("trigger_cooling", YueLocalActionRouter.matchTppiLocalIntent("tối ưu nhiệt"))
        assertEquals("set_charge_limit", YueLocalActionRouter.matchTppiLocalIntent("đặt giới hạn sạc 80%"))
        assertEquals("set_smart_charge", YueLocalActionRouter.matchTppiLocalIntent("bật sạc thông minh"))
        assertEquals("set_bypass_charging", YueLocalActionRouter.matchTppiLocalIntent("tắt sạc bypass"))
        assertEquals("set_bypass_charging", YueLocalActionRouter.matchTppiLocalIntent("bật tách nguồn"))
        assertEquals("set_bypass_charging", YueLocalActionRouter.matchTppiLocalIntent("tắt tách nguồn"))
        assertEquals("set_charge_turbo", YueLocalActionRouter.matchTppiLocalIntent("bật sạc nhanh turbo"))
        assertEquals("set_overnight_protection", YueLocalActionRouter.matchTppiLocalIntent("bật bảo vệ qua đêm"))
        assertEquals("set_hardware_cutoff", YueLocalActionRouter.matchTppiLocalIntent("tắt ngắt sạc phần cứng"))
        assertEquals("snapshot", YueLocalActionRouter.matchTppiLocalIntent("tình trạng pin"))
        assertEquals("snapshot", YueLocalActionRouter.matchTppiLocalIntent("xem pin"))
        assertEquals("realtime", YueLocalActionRouter.matchTppiLocalIntent("pin còn bao nhiêu %?"))
        assertEquals("realtime", YueLocalActionRouter.matchTppiLocalIntent("còn mấy % pin"))
        assertEquals("temp", YueLocalActionRouter.matchTppiLocalIntent("nhiệt độ pin bao nhiêu"))
        assertEquals("temp", YueLocalActionRouter.matchTppiLocalIntent("máy có nóng không"))
        assertEquals("health", YueLocalActionRouter.matchTppiLocalIntent("sức khỏe pin"))
        assertEquals("health", YueLocalActionRouter.matchTppiLocalIntent("dung lượng thực"))
        assertEquals("prediction", YueLocalActionRouter.matchTppiLocalIntent("còn dùng được bao lâu"))
        assertEquals("cutoff_realtime", YueLocalActionRouter.matchTppiLocalIntent("đang sạc bao nhiêu W"))
        assertEquals("cutoff_realtime", YueLocalActionRouter.matchTppiLocalIntent("sạc có nhanh không"))

        // Must NOT hijack generic Android settings or analytical questions
        assertNull(YueLocalActionRouter.matchTppiLocalIntent("mở cài đặt pin"))
        assertNull(YueLocalActionRouter.matchTppiLocalIntent("tại sao máy nóng và tụt pin nhanh?"))
        assertNull(YueLocalActionRouter.matchTppiLocalIntent("có nên bật sạc thông minh 80% không?"))
        assertNull(YueLocalActionRouter.matchTppiLocalIntent("hướng dẫn tiết kiệm pin Honor"))
    }
}
