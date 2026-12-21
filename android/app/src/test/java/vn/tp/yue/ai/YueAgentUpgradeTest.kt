package vn.tp.yue.ai

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class YueAgentUpgradeTest {

    @Test fun yoyoOfflinePhrasebookUsesLongestSpecificMatch() {
        assertEquals("\u5173\u95ED\u624B\u7535\u7B52", YueDeviceAssistants.translateForYoyoOffline("tắt đèn pin")?.chineseCommand)
        assertEquals("\u6253\u5F00\u624B\u7535\u7B52", YueDeviceAssistants.translateForYoyoOffline("bật đèn pin")?.chineseCommand)
        assertEquals("\u8C03\u4F4E\u5C4F\u5E55\u4EAE\u5EA6", YueDeviceAssistants.translateForYoyoOffline("giảm độ sáng màn hình")?.chineseCommand)
        assertEquals("\u8C03\u9AD8\u5C4F\u5E55\u4EAE\u5EA6", YueDeviceAssistants.translateForYoyoOffline("tăng độ sáng")?.chineseCommand)
        assertEquals("\u5173\u95ED\u7701\u7535\u6A21\u5F0F", YueDeviceAssistants.translateForYoyoOffline("tắt tiết kiệm pin")?.chineseCommand)
        assertEquals("\u5F00\u542F\u7701\u7535\u6A21\u5F0F", YueDeviceAssistants.translateForYoyoOffline("bật tiết kiệm pin")?.chineseCommand)
        assertEquals("\u5173\u95EDWi-Fi", YueDeviceAssistants.translateForYoyoOffline("tắt wifi")?.chineseCommand)
        assertEquals("\u5F00\u542F\u5206\u5C4F", YueDeviceAssistants.translateForYoyoOffline("chia đôi màn hình")?.chineseCommand)
        assertEquals("\u5F00\u59CB\u5F55\u5C4F", YueDeviceAssistants.translateForYoyoOffline("quay màn hình")?.chineseCommand)
        assertEquals("\u6253\u5F00\u5E94\u7528\u9501", YueDeviceAssistants.translateForYoyoOffline("mở khóa ứng dụng")?.chineseCommand)
        assertEquals("\u660E\u5929\u5929\u6C14\u600E\u4E48\u6837", YueDeviceAssistants.translateForYoyoOffline("thời tiết ngày mai")?.chineseCommand)
        assertEquals("\u4ECA\u5929\u5929\u6C14\u600E\u4E48\u6837", YueDeviceAssistants.translateForYoyoOffline("thời tiết hôm nay")?.chineseCommand)
        assertNull(YueDeviceAssistants.translateForYoyoOffline(""))
        assertNull(YueDeviceAssistants.translateForYoyoOffline("kể cho anh một câu chuyện cười"))
    }

    @Test fun voiceStopCommandRecognizesPoliteExitsOnly() {
        assertTrue(YueLocalActionRouter.isVoiceStopCommand("cảm ơn nhé"))
        assertTrue(YueLocalActionRouter.isVoiceStopCommand("Dừng nghe."))
        assertTrue(YueLocalActionRouter.isVoiceStopCommand("thôi!"))
        assertTrue(YueLocalActionRouter.isVoiceStopCommand("stop listening"))
        assertFalse(YueLocalActionRouter.isVoiceStopCommand("cảm ơn vì đã trả lời, hỏi tiếp thời tiết"))
        assertFalse(YueLocalActionRouter.isVoiceStopCommand("mở youtube"))
        assertFalse(YueLocalActionRouter.isVoiceStopCommand("bật đèn pin"))
    }

    @Test fun parseVolumeCommandHandlesStreamsAndOps() {
        val up = YueLocalActionRouter.parseVolumeCommand("tang am luong")
        assertNotNull(up)
        assertEquals(AudioManager.STREAM_MUSIC, up!!.stream)
        assertEquals(YueLocalActionRouter.VolumeOp.UP, up.op)

        val pct = YueLocalActionRouter.parseVolumeCommand("dat am luong bao thuc 70%")
        assertNotNull(pct)
        assertEquals(AudioManager.STREAM_ALARM, pct!!.stream)
        assertEquals(YueLocalActionRouter.VolumeOp.SET_PERCENT, pct.op)
        assertEquals(70, pct.percent)

        val mute = YueLocalActionRouter.parseVolumeCommand("tat tieng chuong")
        assertNotNull(mute)
        assertEquals(AudioManager.STREAM_RING, mute!!.stream)
        assertEquals(YueLocalActionRouter.VolumeOp.MUTE, mute.op)

        val unmute = YueLocalActionRouter.parseVolumeCommand("mo tieng")
        assertNotNull(unmute)
        assertEquals(YueLocalActionRouter.VolumeOp.UNMUTE, unmute!!.op)

        assertNull(YueLocalActionRouter.parseVolumeCommand("thoi tiet hom nay"))
    }

    @Test fun systemMediaKeyParserMatchesExplicitSystemCommands() {
        assertEquals(
            android.view.KeyEvent.KEYCODE_MEDIA_PAUSE,
            YueLocalActionRouter.parseSystemMediaKey("tam dung nhac he thong")?.first
        )
        assertEquals(
            android.view.KeyEvent.KEYCODE_MEDIA_NEXT,
            YueLocalActionRouter.parseSystemMediaKey("qua bai tren may")?.first
        )
        assertEquals(
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY,
            YueLocalActionRouter.parseSystemMediaKey("media play")?.first
        )
        assertNull(YueLocalActionRouter.parseSystemMediaKey("qua bai ben nhac quan"))
    }

    @Test fun macroParserHandlesCreateListRunAndDelete() {
        val create = YueAgentMacros.parseCommand("tạo macro học bài: tắt đèn pin, tắt tiếng chuông rồi đặt âm lượng nhạc 20%")
        assertTrue(create is YueAgentMacros.MacroCommand.Create)
        create as YueAgentMacros.MacroCommand.Create
        assertEquals("học bài", create.name)
        assertEquals(listOf("tắt đèn pin", "tắt tiếng chuông", "đặt âm lượng nhạc 20%"), create.steps)

        assertTrue(YueAgentMacros.parseCommand("xem macro") is YueAgentMacros.MacroCommand.ListAll)
        val run = YueAgentMacros.parseCommand("chạy macro đi ngủ") as? YueAgentMacros.MacroCommand.Run
        assertEquals("đi ngủ", run?.name)
        val del = YueAgentMacros.parseCommand("xóa macro học bài") as? YueAgentMacros.MacroCommand.Delete
        assertEquals("học bài", del?.name)
        assertNull(YueAgentMacros.parseCommand("hôm nay trời đẹp quá"))
    }

    @Test fun vietnameseTimeParsersHandleNaturalSpeech() {
        assertEquals(6 to 30, YueLocalActionRouter.parseVietnameseAlarmTime("bao thuc 6 ruoi sang mai"))
        assertEquals(18 to 45, YueLocalActionRouter.parseVietnameseAlarmTime("bao thuc 7 gio kem 15 toi"))
        assertEquals(15 to 15, YueLocalActionRouter.parseVietnameseAlarmTime("dat bao thuc chieu 3h15"))
        assertEquals(0 to 0, YueLocalActionRouter.parseVietnameseAlarmTime("bao thuc 12 gio sang"))
        assertNull(YueLocalActionRouter.parseVietnameseAlarmTime("bao thuc 25 gio"))
        assertNull(YueLocalActionRouter.parseVietnameseAlarmTime("thoi tiet 6 ruoi"))

        assertEquals(1800, YueLocalActionRouter.parseVietnameseDurationSeconds("nua tieng nua")?.first)
        assertEquals(5400, YueLocalActionRouter.parseVietnameseDurationSeconds("hen gio 1 tieng ruoi")?.first)
        assertEquals(4500, YueLocalActionRouter.parseVietnameseDurationSeconds("dem nguoc 1 gio 15 phut")?.first)
        assertEquals(7200, YueLocalActionRouter.parseVietnameseDurationSeconds("2 tieng nua")?.first)
        assertNull(YueLocalActionRouter.parseVietnameseDurationSeconds("toi di hoc 2 tieng"))
    }

    @Test fun pageContextKindDetectionMatchesExpectedCategories() {
        assertEquals(
            vn.tp.yue.ui.YueAiChatActivity.Companion.PageContextKind.SHOPPING,
            vn.tp.yue.ui.YueAiChatActivity.detectPageContextKind("https://shopee.vn/product/123", "Tai nghe", "")
        )
        assertEquals(
            vn.tp.yue.ui.YueAiChatActivity.Companion.PageContextKind.VIDEO,
            vn.tp.yue.ui.YueAiChatActivity.detectPageContextKind("https://www.youtube.com/watch?v=abc", "Video", "")
        )
        assertEquals(
            vn.tp.yue.ui.YueAiChatActivity.Companion.PageContextKind.FOREIGN,
            vn.tp.yue.ui.YueAiChatActivity.detectPageContextKind("https://example.cn/doc", "荣耀手机使用指南系统设置", "请帮我清理手机内存并开启护眼模式")
        )
        assertEquals(
            vn.tp.yue.ui.YueAiChatActivity.Companion.PageContextKind.ARTICLE,
            vn.tp.yue.ui.YueAiChatActivity.detectPageContextKind("https://vnexpress.net/bai-viet", "Tin tức", "đã ".repeat(700))
        )
        assertEquals(
            vn.tp.yue.ui.YueAiChatActivity.Companion.PageContextKind.GENERAL,
            vn.tp.yue.ui.YueAiChatActivity.detectPageContextKind("https://example.com/", "Xin chào", "Trang ngắn tiếng Việt")
        )
    }

    @Test fun yoyoSignedCatalogRejectsBadSignatureAndParsesValidSchema() {
        val kp = java.security.KeyPairGenerator.getInstance("EC").apply {
            initialize(java.security.spec.ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val payload = """{"schema":1,"revision":3,"items":[{"keys":["che do may tinh"],"zh":"打开电脑模式","hintVi":"Bật chế độ máy tính"}]}"""
        val sig = java.security.Signature.getInstance("SHA256withECDSA").run {
            initSign(kp.private)
            update(payload.toByteArray(Charsets.UTF_8))
            sign()
        }
        val b64Sig = java.util.Base64.getEncoder().encodeToString(sig)
        val env = org.json.JSONObject().put("payload", payload).put("sig", b64Sig).toString()

        val ok = YueDeviceAssistants.verifyYoyoCatalog(env, kp.public)
        assertNotNull(ok)
        assertEquals(3, ok!!.revision)
        assertEquals(1, ok.entries.size)

        val tampered = org.json.JSONObject().put("payload", payload.replace("3", "4")).put("sig", b64Sig).toString()
        assertNull(YueDeviceAssistants.verifyYoyoCatalog(tampered, kp.public))
        assertNull(YueDeviceAssistants.parseYoyoCatalog("""{"schema":2,"revision":1,"items":[]}"""))
    }

    @Test fun macrosRoundTripAndProtectBuiltins() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        YueAgentMacros.saveCustom(ctx, "hoc bai", listOf("tắt đèn pin", "tắt tiếng chuông"))
        val found = YueAgentMacros.find(ctx, "Học bài")
        assertNotNull(found)
        assertEquals(listOf("tắt đèn pin", "tắt tiếng chuông"), found!!.steps)
        assertTrue(YueAgentMacros.listAll(ctx).any { it.builtin && it.name == "đi ngủ" })
        assertFalse(YueAgentMacros.deleteCustom(ctx, "đi ngủ"))
        assertTrue(YueAgentMacros.deleteCustom(ctx, "hoc bai"))
        assertNull(YueAgentMacros.find(ctx, "hoc bai"))
    }
}
