package vn.tp.yue.media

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

@RunWith(RobolectricTestRunner::class)
class MediaExtractAndXhsTest {

    @Test
    fun youtubeAdaptiveSelectionPicksBestM4aAndOpus() {
        val adaptive = JSONArray().apply {
            put(JSONObject().apply {
                put("url", "https://rr1.googlevideo.com/videoplayback?itag=139")
                put("mimeType", "audio/mp4; codecs=\"mp4a.40.5\"")
                put("bitrate", 48_000)
            })
            put(JSONObject().apply {
                put("url", "https://rr1.googlevideo.com/videoplayback?itag=140")
                put("mimeType", "audio/mp4; codecs=\"mp4a.40.2\"")
                put("bitrate", 128_000)
            })
            put(JSONObject().apply {
                put("url", "https://rr1.googlevideo.com/videoplayback?itag=249")
                put("mimeType", "audio/webm; codecs=\"opus\"")
                put("bitrate", 50_000)
            })
            put(JSONObject().apply {
                put("url", "https://rr1.googlevideo.com/videoplayback?itag=251")
                put("mimeType", "audio/webm; codecs=\"opus\"")
                put("bitrate", 160_000)
            })
            put(JSONObject().apply {
                // Missing URL must be skipped
                put("mimeType", "audio/webm; codecs=\"opus\"")
                put("bitrate", 999_000)
            })
            put(JSONObject().apply {
                put("url", "https://rr1.googlevideo.com/videoplayback?itag=137")
                put("mimeType", "video/mp4; codecs=\"avc1.640028\"")
                put("height", 1080)
                put("width", 1920)
                put("bitrate", 3_500_000)
            })
        }

        val picked = YouTubeExtractor.selectAdaptiveStreams(adaptive)
        assertNotNull(picked.bestM4a)
        assertTrue(picked.bestM4a!!.url.contains("itag=140"))
        assertEquals(128, picked.bestM4a!!.bitrateKbps)
        assertNotNull(picked.bestOpus)
        assertTrue(picked.bestOpus!!.url.contains("itag=251"))
        assertEquals(160, picked.bestOpus!!.bitrateKbps)
        assertTrue(picked.bestVideoByHeight.containsKey(1080))
    }

    @Test
    fun xhsHostAndNoteIdParsing() {
        assertTrue(XhsExtractor.isXhsHost("https://www.xiaohongshu.com/explore/65a1b2c3d4e5f60718293a4b"))
        assertTrue(XhsExtractor.isXhsHost("https://xhslink.com/AbCdEf"))
        assertFalse(XhsExtractor.isXhsHost("https://example.com/explore/65a1b2c3d4e5f60718293a4b"))

        assertEquals(
            "65a1b2c3d4e5f60718293a4b",
            XhsExtractor.extractNoteId("https://www.xiaohongshu.com/explore/65a1b2c3d4e5f60718293a4b?xsec_token=abc")
        )
        assertEquals(
            "65a1b2c3d4e5f60718293a4b",
            XhsExtractor.extractNoteId("https://www.xiaohongshu.com/discovery/item/65a1b2c3d4e5f60718293a4b")
        )
        assertEquals(
            "65a1b2c3d4e5f60718293a4b",
            XhsExtractor.extractNoteId("https://www.xiaohongshu.com/user/profile/123456/65a1b2c3d4e5f60718293a4b")
        )
        assertNull(XhsExtractor.extractNoteId("https://xhslink.com/AbCdEf"))
    }

    @Test
    fun xhsParsesVideoAndPrefersCleanImageScenes() {
        val videoJson = """
            {
              "noteId": "65a1b2c3d4e5f60718293a4b",
              "title": "Tra dem Tich Phong",
              "type": "video",
              "imageList": [
                {
                  "urlDefault": "http://sns-img-bd.xhscdn.com/cover_default.jpg",
                  "width": 1080,
                  "height": 1920,
                  "infoList": [
                    { "imageScene": "WB_WM", "url": "https://sns-img-bd.xhscdn.com/cover_wm.jpg" },
                    { "imageScene": "WB_DFT", "url": "https://sns-img-bd.xhscdn.com/cover_clean.jpg" }
                  ]
                }
              ],
              "video": {
                "duration": 0,
                "h264": [
                  {
                    "masterUrl": "http://sns-video-bd.xhscdn.com/stream/110/low.mp4",
                    "width": 540,
                    "height": 960,
                    "duration": 24000,
                    "size": 1000000
                  },
                  {
                    "masterUrl": "https://sns-video-bd.xhscdn.com/stream/110/hd.mp4",
                    "width": 1080,
                    "height": 1920,
                    "duration": 24000,
                    "size": 4500000
                  }
                ],
                "h265": [
                  {
                    "masterUrl": "",
                    "backupUrls": ["https://sns-video-hw.xhscdn.com/stream/111/hevc.mp4"],
                    "width": 1080,
                    "height": 1920,
                    "duration": 24000,
                    "size": 3000000
                  }
                ]
              }
            }
        """.trimIndent()

        val res = XhsExtractor.parseExtractedJson(
            videoJson,
            "https://www.xiaohongshu.com/explore/65a1b2c3d4e5f60718293a4b"
        )
        assertNotNull(res)
        assertEquals("Tra dem Tich Phong", res!!.title)
        assertEquals("https://sns-img-bd.xhscdn.com/cover_clean.jpg", res.coverUrl)
        assertEquals(2, res.videos.size)
        assertEquals("https://sns-video-bd.xhscdn.com/stream/110/hd.mp4", res.videos[0].url)
        assertEquals("MP4", res.videos[0].badge)
        assertEquals(24.0, res.videos[0].durationSec, 0.01)
        assertEquals("https://sns-video-hw.xhscdn.com/stream/111/hevc.mp4", res.videos[1].url)
        assertEquals("HEVC", res.videos[1].badge)

        assertNull(XhsExtractor.parseExtractedJson("{}", "https://www.xiaohongshu.com/explore/invalid"))
    }

    @Test
    fun mediaAudioToolExtensionAndCompatibilityChecks() {
        assertTrue(MediaAudioTool.canExtractM4a("clip.mp4"))
        assertTrue(MediaAudioTool.canExtractM4a("movie.mkv"))
        assertFalse(MediaAudioTool.canExtractM4a("audio.webm"))
        assertTrue(MediaAudioTool.canConvertToMp3("track.webm"))
        assertTrue(MediaAudioTool.canConvertToMp3("song.m4a"))
        assertTrue(MediaAudioTool.canConvertToMp3("clip.mp4"))
        assertFalse(MediaAudioTool.canConvertToMp3("document.pdf"))
        assertEquals("Nhac_dem.mp3", MediaAudioTool.replaceExtension("Nhac_dem.m4a", "mp3"))
        assertEquals("video.m4a", MediaAudioTool.replaceExtension("video.mp4", ".m4a"))
        assertTrue(MediaAudioTool.isMp4CompatibleAudioMime("audio/mp4a-latm"))
        assertFalse(MediaAudioTool.isMp4CompatibleAudioMime("audio/opus"))
    }

    @Test
    fun youtubeHeaderResolverRecognizesEncodedVisionOsClientTag() {
        val (ua, ref) = YouTubeExtractor.resolveDownloadHeaders(
            "https://rr1---sn-a.googlevideo.com/videoplayback?c=EgVo2aDSNQ%3D%3D&itag=140",
            "DefaultUA",
            "https://m.youtube.com/watch?v=abc"
        )
        assertEquals(YouTubeExtractor.UA_VISIONOS, ua)
        assertEquals("https://www.youtube.com/", ref)

        val (uaIos, refIos) = YouTubeExtractor.resolveDownloadHeaders(
            "https://rr1---sn-a.googlevideo.com/videoplayback?c=IOS&itag=140",
            "DefaultUA",
            "https://m.youtube.com/watch?v=abc"
        )
        assertEquals(YouTubeExtractor.UA_IOS, uaIos)
        assertEquals("", refIos)
    }

    @Test
    fun xhsExtractsWatermarkFreeOriginVideoKeyAndMobileNoteData() {
        val mobileJson = """
            {
              "noteData": {
                "data": {
                  "noteData": {
                    "noteId": "65a1b2c3d4e5f60718293a4c",
                    "title": "Nhan Gian Huu Sac",
                    "video": {
                      "consumer": {
                        "originVideoKey": "spectrum/1040g0k0328examplekey"
                      },
                      "capa": { "duration": 18 },
                      "media": {
                        "stream": {
                          "h264": [
                            { "masterUrl": "https://sns-video-bd.xhscdn.com/stream/110/wm.mp4", "width": 720, "height": 1280, "size": 5000000 }
                          ]
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val parsed = XhsExtractor.parseExtractedJson(mobileJson, "https://www.xiaohongshu.com/explore/65a1b2c3d4e5f60718293a4c")
        assertNotNull(parsed)
        assertTrue(parsed!!.videos.isNotEmpty())
        assertTrue(parsed.videos[0].isOriginal)
        assertEquals("https://sns-video-bd.xhscdn.com/spectrum/1040g0k0328examplekey", parsed.videos[0].url)
        assertEquals("ORIG", parsed.videos[0].badge)

        // Unsigned XHS originVideoKey links expand to sibling CDN mirrors; signed URLs stay untouched.
        val mirrors = XhsExtractor.originMirrorUrls("https://sns-video-bd.xhscdn.com/spectrum/1040g0k0328examplekey")
        assertEquals(5, mirrors.size)
        assertEquals("https://sns-video-bd.xhscdn.com/spectrum/1040g0k0328examplekey", mirrors[0])
        assertTrue(mirrors.contains("https://sns-video-hw.xhscdn.com/spectrum/1040g0k0328examplekey"))
        assertTrue(mirrors.contains("https://sns-video-al.xhscdn.com/spectrum/1040g0k0328examplekey"))
        assertTrue(mirrors.contains("https://sns-video-qc.xhscdn.com/spectrum/1040g0k0328examplekey"))
        assertTrue(mirrors.contains("https://sns-video-default.rednotecdn.com/spectrum/1040g0k0328examplekey"))
        val signedUrl = "https://sns-video-bd.xhscdn.com/stream/110/wm.mp4?sign=abc&t=123"
        assertEquals(listOf(signedUrl), XhsExtractor.originMirrorUrls(signedUrl))

        // RedNote pages use rednotecdn.com default mirror (works regardless of Referer) while platform referers stay accurate.
        val rnParsed = XhsExtractor.parseExtractedJson(mobileJson, "https://www.rednote.com/discovery/item/65a1b2c3d4e5f60718293a4c")
        assertEquals("https://sns-video-default.rednotecdn.com/spectrum/1040g0k0328examplekey", rnParsed!!.videos[0].url)
        assertEquals(
            "https://www.xiaohongshu.com/",
            vn.tp.yue.downloads.DownloadHeaders.platformRefererFor("https://sns-video-bd.xhscdn.com/pre_post/abc")
        )
        assertEquals(
            "https://www.rednote.com/",
            vn.tp.yue.downloads.DownloadHeaders.platformRefererFor("https://sns-video-default.rednotecdn.com/pre_post/abc")
        )

        // Media probe must never treat 403/401/400/405/416 (anti-hotlink header rejection) as dead links.
        assertFalse(YueMediaProbe.isDefinitelyDeadHttp(403))
        assertFalse(YueMediaProbe.isDefinitelyDeadHttp(401))
        assertFalse(YueMediaProbe.isDefinitelyDeadHttp(400))
        assertFalse(YueMediaProbe.isDefinitelyDeadHttp(405))
        assertFalse(YueMediaProbe.isDefinitelyDeadHttp(416))
        assertTrue(YueMediaProbe.isDefinitelyDeadHttp(404))
        assertTrue(YueMediaProbe.isDefinitelyDeadHttp(410))
    }

    @Test
    fun opusOggMuxerProducesValidRfc7845PagesAndExactDurations() {
        // RFC 6716 TOC: 0xFC = CELT FB (config=31, 20ms=960 samples), stereo, code=0 (1 frame)
        assertEquals(960, OpusOggMuxer.opusPacketDuration48k(byteArrayOf(0xFC.toByte(), 0x00)))
        // code=1 (2 frames of 20ms = 1920 samples)
        assertEquals(1920, OpusOggMuxer.opusPacketDuration48k(byteArrayOf(0xFD.toByte(), 0x00)))
        // SILK NB 60ms (config=3, code=0 -> 2880 samples)
        assertEquals(2880, OpusOggMuxer.opusPacketDuration48k(byteArrayOf((3 shl 3).toByte())))

        val head = OpusOggMuxer.buildOpusHead(null, channels = 2, sampleRate = 48_000, codecDelayNs = 6_500_000L)
        assertEquals(19, head.size)
        assertEquals("OpusHead", head.copyOfRange(0, 8).toString(Charsets.US_ASCII))
        assertEquals(1, head[8].toInt())
        assertEquals(2, head[9].toInt())

        val tags = OpusOggMuxer.buildOpusTags(vendor = "Yue Browser", title = "Thanh Y")
        assertEquals("OpusTags", tags.copyOfRange(0, 8).toString(Charsets.US_ASCII))

        val out = java.io.ByteArrayOutputStream()
        val writer = OpusOggMuxer.OggWriter(out, serial = 0x12345678)
        writer.writeSinglePacketPage(head, granulePos = 0L, bos = true, eos = false)
        writer.writeSinglePacketPage(tags, granulePos = 0L, bos = false, eos = false)
        val fakePkt = byteArrayOf(0xFC.toByte(), 0x01, 0x02, 0x03)
        writer.addAudioPacket(fakePkt, granulePos = 960L, eos = false)
        writer.addAudioPacket(fakePkt, granulePos = 1920L, eos = true)
        writer.flush(eos = true, granuleFallback = 1920L)

        val bytes = out.toByteArray()
        assertEquals("OggS", bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals(0x02, bytes[5].toInt() and 0xFF) // BOS on page 0

        // Walk all Ogg pages and verify magic, sequential page numbers, CRC-32, and final EOS flag.
        var pos = 0
        var pages = 0
        var lastFlags = 0
        while (pos < bytes.size) {
            assertEquals("OggS", bytes.copyOfRange(pos, pos + 4).toString(Charsets.US_ASCII))
            lastFlags = bytes[pos + 5].toInt() and 0xFF
            val nSeg = bytes[pos + 26].toInt() and 0xFF
            var bodyLen = 0
            for (i in 0 until nSeg) bodyLen += bytes[pos + 27 + i].toInt() and 0xFF
            val pageLen = 27 + nSeg + bodyLen
            val pageCopy = bytes.copyOfRange(pos, pos + pageLen)
            val savedCrc = java.nio.ByteBuffer.wrap(pageCopy, 22, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
            pageCopy[22] = 0; pageCopy[23] = 0; pageCopy[24] = 0; pageCopy[25] = 0
            assertEquals(savedCrc, OpusOggMuxer.oggCrc32(pageCopy))
            pos += pageLen
            pages++
        }
        assertEquals(3, pages) // OpusHead, OpusTags, 1 audio page (EOS)
        assertEquals(0x04, lastFlags and 0x04) // EOS set on last page
    }
}
