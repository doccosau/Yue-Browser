package vn.tp.yue.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YueNhacQuanTest {

    private fun cmd(text: String) = YueNhacQuanCommand.parse(text)

    @Test fun plainSongRequestsUseTheCatalog() {
        for (q in listOf("phát bài Xích Linh", "mở bài hát Lạc Trôi", "nghe bài Đại Ngư của Châu Thâm", "mở nhạc buồn", "tìm bài Tây Lâu Biệt Tự", "phát Hàn Dạ Quy"))
            assertEquals(q, "play_song", YueAgentTools.resolveMusicAction("chieu_am_search", q, ""))
        for (q in listOf("mở Lạc Trôi trên Chiếu Âm", "tìm trên youtube bài Xích Linh", "xem MV Đại Ngư", "dùng chiếu âm phát Lạc Trôi", "mở video biểu diễn cổ tranh")) {
            assertEquals(q, "chieu_am_search", YueAgentTools.resolveMusicAction("chieu_am_search", q, ""))
            assertEquals(q, "chieu_am_search", YueAgentTools.resolveMusicAction("play_song", q, ""))
        }
        for (q in listOf("phát Lạc Trôi, không phải chiếu âm nhé", "đừng mở chiếu âm, phát Xích Linh trong kho nhạc quán", "không dùng youtube, phát Đại Ngư"))
            assertEquals(q, "play_song", YueAgentTools.resolveMusicAction("chieu_am_search", q, ""))
        assertEquals("queue_add", YueAgentTools.resolveMusicAction("queue_add", "thêm mv này", ""))
    }

    @Test fun followUpsKeepTheSource() {
        assertTrue(YueMusicRouting.wantsChieuAm("tìm bản khác đi", "mở Lạc Trôi trên chiếu âm"))
        assertFalse(YueMusicRouting.wantsChieuAm("tìm bản khác đi", "phát bài Xích Linh"))
        assertFalse(YueMusicRouting.wantsChieuAm("phát bài Đại Ngư", "mở Lạc Trôi trên chiếu âm"))
    }

    @Test fun offlineSongCommands() {
        assertEquals(YueNhacQuanCommand("play_song", "Xích Linh"), cmd("phát bài Xích Linh"))
        assertEquals(YueNhacQuanCommand("play_song", "Xích Linh"), cmd("mở bài Xích Linh trên Nhạc Quán đi em"))
        assertEquals("Đại Ngư của Châu Thâm", cmd("nghe bài Đại Ngư của Châu Thâm")?.query)
        assertEquals("nhạc buồn", cmd("phát nhạc buồn")?.query)
        assertEquals(YueNhacQuanCommand("chieu_am_search", "Lạc Trôi"), cmd("phát Lạc Trôi trên chiếu âm"))
        assertTrue(cmd("xem mv Lạc Trôi bên chiếu ảnh")!!.videoMode)
        for (q in listOf("mở bài báo này", "mở bài tiếp", "phát bài số 3", "mở bài viết về Hà Nội", "phát bài này trên spotify", "mở mv bài Đại Ngư", "bài này nói gì", "nghe bài khác"))
            assertFalse(q, cmd(q)?.action == "play_song")
    }

    @Test fun offlineQueueAndPlaylistCommands() {
        assertEquals(YueNhacQuanCommand("queue_add", "Xích Linh"), cmd("thêm bài Xích Linh vào hàng chờ"))
        assertEquals(YueNhacQuanCommand("queue_next", "Đại Ngư"), cmd("phát bài Đại Ngư tiếp theo"))
        assertEquals("queue_clear", cmd("xóa hàng chờ")?.action)
        assertEquals(YueNhacQuanCommand("queue_remove", "Đại Ngư"), cmd("bỏ bài Đại Ngư khỏi hàng đợi"))
        assertEquals(YueNhacQuanCommand("playlist_add", "bài này", playlist = "Đêm Khuya"), cmd("thêm bài này vào playlist Đêm Khuya"))
        assertEquals(YueNhacQuanCommand("playlist_remove", "Đại Ngư", playlist = "Đêm Khuya"), cmd("xóa bài Đại Ngư khỏi playlist Đêm Khuya"))
        assertEquals(YueNhacQuanCommand("playlist_delete", playlist = "Đêm Khuya"), cmd("xóa playlist Đêm Khuya"))
        assertEquals(YueNhacQuanCommand("playlist_rename", playlist = "Đêm Khuya", newName = "Đêm Trăng"), cmd("đổi tên playlist Đêm Khuya thành Đêm Trăng"))
        assertEquals(YueNhacQuanCommand("playlist_create", playlist = "Lái Xe"), cmd("tạo playlist mới tên Lái Xe"))
        assertEquals("playlist_list", cmd("xem playlist của anh")?.action)
        assertEquals(YueNhacQuanCommand("playlist_play", playlist = "Đêm Khuya"), cmd("phát playlist Đêm Khuya"))
        assertEquals("Dứt Cơn Mưa Này", cmd("thêm bài Dứt Cơn Mưa Này vào hàng chờ")?.query)
        for (q in listOf("xem hàng chờ", "hàng chờ có gì", "mở danh sách hàng đợi trên nhạc quán")) assertEquals(q, "queue", cmd(q)?.action)
        assertNull(cmd("tạo playlist nhạc buồn"))
    }

    @Test fun offlinePlayerCommands() {
        assertEquals("40", cmd("chỉnh âm lượng nhạc còn 40%")?.query)
        assertEquals("giảm 20", cmd("giảm âm lượng nhạc 20%")?.query)
        assertEquals("tăng", cmd("tăng âm lượng nhạc")?.query)
        assertNull(cmd("tăng âm lượng"))
        assertEquals(YueNhacQuanCommand("speed", "1.25"), cmd("chỉnh tốc độ phát 1,25x"))
        assertEquals(YueNhacQuanCommand("speed", "1"), cmd("tốc độ phát bình thường"))
        assertEquals(YueNhacQuanCommand("seek_to", "90"), cmd("tua tới 1:30"))
        assertEquals(YueNhacQuanCommand("seek_to", "120"), cmd("tua đến phút thứ 2 phút"))
        assertTrue(cmd("tắt nhạc khi hết bài này")!!.endOfTrack)
        assertEquals("lyrics", cmd("xem lời bài hát này")?.action)
        assertEquals("favorite_remove", cmd("bỏ thích bài này")?.action)
        assertEquals("favorite_add", cmd("thả tim bài này")?.action)
        assertEquals(YueNhacQuanCommand("control", "shuffle_off"), cmd("tắt trộn bài"))
        assertEquals(YueNhacQuanCommand("set_eq", "bass 70%"), cmd("tăng bass lên 70%"))
        assertEquals("bật 432hz", cmd("bật 432hz")?.query)
        assertEquals(YueNhacQuanCommand("crossfade", "5"), cmd("bật chuyển bài mượt 5 giây"))
        for (q in listOf("chào em", "thời tiết hôm nay", "mở Zalo", "xóa lịch sử", "dịch bài này", "tắt đèn", "thêm vào dấu trang", "lưu trang này"))
            assertNull(q, cmd(q))
    }

    @Test fun unaccentedTypingMeansTheSame() {
        val lines = listOf(
            "phát bài Xích Linh", "tắt nhạc sau 30 phút", "hủy hẹn giờ tắt nhạc", "tạm dừng nhạc", "bài tiếp theo", "bài trước",
            "thêm bài Đại Ngư vào hàng chờ", "xem hàng chờ", "xóa playlist Đêm Khuya", "bỏ thích bài này", "xem lời bài hát này",
            "tắt nhạc khi hết bài này", "chỉnh âm lượng nhạc còn 40%", "phát Lạc Trôi trên chiếu âm", "đang phát bài gì", "tăng bass lên 70%"
        )
        for (l in lines) {
            val a = cmd(l)
            val b = cmd(YueNhacQuanCommand.fold(l))
            assertTrue(l, a != null)
            assertEquals(l, a!!.action, b?.action)
            assertEquals(l, YueNhacQuanCommand.fold(a.query), YueNhacQuanCommand.fold(b!!.query))
        }
        assertEquals(YueNhacQuanCommand("sleep_timer", "60"), cmd("tắt nhạc sau 1 tiếng nữa"))
        assertEquals(YueNhacQuanCommand("sleep_timer", "1"), cmd("tat nhac sau 1 phut"))
        assertEquals("Đại Ngư", cmd("thêm bài Đại Ngư vào hàng chờ")?.query)
        for (q in listOf("đúng", "dùng", "dung roi", "tắt đèn", "tiếp theo là gì", "bài trước mình nói gì")) assertNull(q, cmd(q))
    }

    @Test fun questionsNeedTheUsersOwnAnswer() {
        val del = YueMusicRouting.Pending.DeletePlaylist("id1", "Đêm Khuya")
        YueMusicRouting.ask(del, 1_000L)
        assertEquals(del, YueMusicRouting.takePending(2_000L))
        assertNull("only once", YueMusicRouting.takePending(2_000L))
        YueMusicRouting.ask(del, 1_000L)
        assertNull("expired", YueMusicRouting.takePending(1_000L + 4 * 60_000L))
        for (y in listOf("đồng ý", "ừ", "ok em", "có", "xóa đi", "tìm đi em", "ừ tìm đi", "vâng", "Đồng ý!")) assertTrue(y, YueMusicRouting.isYes(y))
        for (n in listOf("không", "thôi", "đừng xóa", "hủy", "thôi khỏi")) {
            assertTrue(n, YueMusicRouting.isNo(n))
            assertFalse(n, YueMusicRouting.isYes(n))
        }
        for (o in listOf("có gì mới không", "ừ mà thời tiết sao rồi", "xóa bài này", "phát bài khác")) {
            assertFalse(o, YueMusicRouting.isYes(o))
            assertFalse(o, YueMusicRouting.isNo(o))
        }
    }

    @Test fun newestSongRequestsDoNotOpenCharts() {
        assertEquals("play_newest", cmd("mở bài mới nhất trên Nhạc Quán")?.action)
        assertEquals("play_newest", cmd("phát bài hát mới phát hành")?.action)
        assertEquals("play_newest", cmd("nghe nhạc mới ra mắt bên nhạc quán đi em")?.action)
        assertEquals(YueNhacQuanCommand("browse", "newest"), cmd("xem các bài mới nhất trên Nhạc Quán"))
        assertFalse(cmd("mở bài mới nhất trên Nhạc Quán")?.action == "play_song")
    }

    @Test fun twoPartMusicRequestsAreNotCutShort() {
        assertTrue(YueAiClient.isMultiMusicRequest("phát bài Xích Linh rồi hẹn giờ tắt nhạc 30 phút"))
        assertFalse(YueAiClient.isMultiMusicRequest("phát bài Em Và Trịnh"))
    }

    @Test fun v3InstantCommandsParseCleanly() {
        assertEquals("radio_track", cmd("mở đài từ bài này")?.action)
        assertEquals("radio_dislike", cmd("không thích bài này")?.action)
        assertEquals("radio_undo_dislike", cmd("hoàn tác không thích")?.action)
        assertEquals(YueNhacQuanCommand("radio_start", "đêm khuya"), cmd("mở đài đêm khuya"))
        assertEquals(YueNhacQuanCommand("control", "shuffle_queue"), cmd("xáo trộn hàng chờ"))
        assertEquals("queue_dedupe", cmd("lọc trùng trong hàng chờ")?.action)
        assertEquals(YueNhacQuanCommand("control", "restart"), cmd("phát lại bài này"))
        assertEquals("audio_info", cmd("xem chất lượng âm thanh đang phát")?.action)
        assertEquals("download_song", cmd("tải bài này")?.action)
        assertEquals("meditation_stop", cmd("tắt âm thanh thiên nhiên")?.action)
        assertEquals(YueNhacQuanCommand("navigate", "soundcloud"), cmd("mở soundcloud"))
        YueMusicRouting.ask(YueMusicRouting.Pending.ClearRadioBlocked, 1_000L)
        assertEquals(YueMusicRouting.Pending.ClearRadioBlocked, YueMusicRouting.takePending(2_000L))
    }
}
