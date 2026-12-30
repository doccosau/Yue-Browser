package vn.tp.yue.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YueCtsAndSkillsTest {

    @Test
    fun ctsGeometryHandlesFitRectLassoTapAndBitmapClamp() {
        // 1080x1920 photo centered inside a wider 1200x1920 view -> 60px side letterboxes
        val fit = YueCtsGeometry.computeFitRect(1200f, 1920f, 1080, 1920)
        assertEquals(60f, fit.left, 0.5f)
        assertEquals(1080f, fit.width, 0.5f)
        assertEquals(1920f, fit.height, 0.5f)

        val lasso = listOf(
            YueCtsGeometry.Point(200f, 300f),
            YueCtsGeometry.Point(500f, 320f),
            YueCtsGeometry.Point(480f, 700f),
            YueCtsGeometry.Point(180f, 680f)
        )
        val viewBox = YueCtsGeometry.strokeToViewBox(lasso, fit, padPx = 10f)
        assertNotNull(viewBox)
        val bmpRect = YueCtsGeometry.viewBoxToBitmapRect(viewBox!!, fit, 1080, 1920)
        assertTrue(bmpRect.left in 0..1079 && bmpRect.top in 0..1919)
        assertTrue(bmpRect.right > bmpRect.left && bmpRect.bottom > bmpRect.top)
        assertTrue(bmpRect.right <= 1080 && bmpRect.bottom <= 1920)

        // Single tap expands into a square clipped cleanly within displayRect
        val tap = YueCtsGeometry.strokeToViewBox(listOf(YueCtsGeometry.Point(65f, 100f)), fit, tapHalfSizePx = 50f)
        assertNotNull(tap)
        assertEquals(60f, tap!!.left, 0.5f)

        // Median color ignores a bright outlier edge pixel
        val samples = intArrayOf(
            0xFF101010.toInt(), 0xFF121212.toInt(), 0xFF111111.toInt(),
            0xFF101010.toInt(), 0xFFFFFFFF.toInt()
        )
        val med = YueCtsGeometry.medianColor(samples)
        assertEquals(0xFF111111.toInt(), med)
        assertEquals(0xFFF8FAFC.toInt(), YueCtsGeometry.highContrastTextColor(med))
        assertEquals(0xFF0F172A.toInt(), YueCtsGeometry.highContrastTextColor(0xFFF5F5F5.toInt()))
    }

    @Test
    fun scrollStitchDetectsOverlapAndIgnoresFlatFrames() {
        val w = 32
        val h = 100
        fun patternRow(y: Int): Byte = ((y * 17 + (y % 5) * 41) and 0xFF).toByte()
        val prev = ByteArray(w * h)
        val next = ByteArray(w * h)
        for (y in 0 until h) {
            val v = patternRow(y)
            for (x in 0 until w) prev[y * w + x] = v
        }
        // Simulate fixed 8-row top bar + 30 rows overlapped from prev[62..91] + new content below
        for (y in 0 until h) {
            val v = when {
                y < 8 -> 0x20.toByte()
                y < 38 -> patternRow(62 + (y - 8))
                else -> patternRow(120 + y)
            }
            for (x in 0 until w) next[y * w + x] = v
        }
        val overlap = YueScrollStitch.findOverlap(prev, h, next, h, w)
        assertTrue(overlap.confident)
        assertEquals(38, overlap.cropTopRowsInNext)

        // Flat white frames must not falsely report overlap
        val flatA = ByteArray(w * h) { 0xFF.toByte() }
        val flatB = ByteArray(w * h) { 0xFF.toByte() }
        assertFalse(YueScrollStitch.findOverlap(flatA, h, flatB, h, w).confident)
    }

    @Test
    fun screenTranslatorSalvagesTruncatedJsonAndSuppressesRawGarbage() {
        val truncated = """
            ```json
            {"blocks":[
              {"box":[100,100,200,500],"src":"Hello","t":"Xin chao"},
              {"box":[300,100,400,600],"src":"Settings","t":"Cai dat"},
              {"box":[500,100,600,700],"src":"Broken
        """.trimIndent()
        val res = YueScreenTranslator.parseBlocks(truncated)
        assertEquals(2, res.blocks.size)
        assertEquals("Xin chao", res.blocks[0].text)
        assertEquals("Cai dat", res.blocks[1].text)
        assertEquals("", res.summary)

        val broken = """{"blocks":[{"box":[10,10,20,20],"t":"cut"""
        val emptyRes = YueScreenTranslator.parseBlocks(broken)
        assertTrue(emptyRes.blocks.isEmpty())
        assertEquals("", emptyRes.summary)

        // Overlap dedup drops nested duplicates while keeping separate rows
        val dupJson = """
            {"blocks":[
              {"box":[100,100,250,800],"t":"Parent block"},
              {"box":[120,120,230,780],"t":"Nested duplicate"},
              {"box":[400,100,500,800],"t":"Second row"}
            ]}
        """.trimIndent()
        val dedup = YueScreenTranslator.parseBlocks(dupJson)
        assertEquals(2, dedup.blocks.size)
        assertEquals("Japanese", YueScreenTranslator.targetLanguageName("ja"))
    }

    @Test
    fun quickSkillsParsesSmartActionsAndFixesVisionRouter() {
        val raw = """
            ```json
            {"actions":[
              {"kind":"calendar","label":"Hop nhom","value":"Hop san pham","extra":"2026-12-31 09:00"},
              {"kind":"call","label":"Goi shipper","value":"0912345678"},
              {"kind":"email","label":"Gui mail","value":"dev@example.com","extra":"Bao cao"},
              {"kind":"map","label":"Chi duong","value":"Ho Hoan Kiem"},
              {"kind":"copy","label":"Ma don","value":"VN123456"},
              {"kind":"unknown","label":"Ignore","value":"x"},
              {"kind":"sms","label":"Nhan","value":""}
            ]}
            ```
        """.trimIndent()
        val acts = YueAiQuickSkills.parseSmartActions(raw)
        assertEquals(5, acts.size)
        assertEquals(YueAiQuickSkills.ActionKind.CALENDAR, acts[0].kind)
        assertEquals(YueAiQuickSkills.ActionKind.DIAL, acts[1].kind)
        assertEquals(YueAiQuickSkills.ActionKind.EMAIL, acts[2].kind)
        assertEquals(YueAiQuickSkills.ActionKind.MAP, acts[3].kind)
        assertEquals(YueAiQuickSkills.ActionKind.COPY, acts[4].kind)

        assertFalse(YueAiRouter.supportsVision(AiProvider.DEEPSEEK, "deepseek-chat"))
        assertTrue(YueAiRouter.supportsVision(AiProvider.GEMINI, "gemini-2.5-flash"))
        assertTrue(YueAiRouter.supportsVision(AiProvider.FREEAI, "auto/chat:free"))

        // Assist mode fallback + CSV / friendly tone prompts
        assertEquals(
            YueAiKeyStore.ASSIST_MODE_TRANSLATE,
            YueAiKeyStore.normalizeAssistLaunchMode(YueAiKeyStore.ASSIST_MODE_TRANSLATE)
        )
        assertEquals(
            YueAiKeyStore.ASSIST_MODE_VOICE,
            YueAiKeyStore.normalizeAssistLaunchMode("cts")
        )
        assertEquals(
            YueAiKeyStore.ASSIST_MODE_VOICE,
            YueAiKeyStore.normalizeAssistLaunchMode("invalid_mode")
        )
        assertTrue(YueAiQuickSkills.ocrPrompt(vi = true, asCsv = true).contains("CSV"))
        assertTrue(YueAiQuickSkills.rewritePrompt("friendly", "hello", vi = true).contains("thân thiện"))
        assertTrue(YueAiQuickSkills.rewritePrompt("friendly", "hello", vi = false).contains("friendly"))
    }
}
