package vn.tp.yue.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YueNetBypassTest {
    private val set = setOf(".medium.com", "cdn.example.net")

    @Test fun wholeSiteCoversNamesBelowIt() {
        assertTrue(YueNetBypass.matches("medium.com", set))
        assertTrue(YueNetBypass.matches("A.B.Medium.com", set))
        assertFalse(YueNetBypass.matches("notmedium.com", set))
    }

    @Test fun singleHostCoversOnlyItself() {
        assertTrue(YueNetBypass.matches("cdn.example.net", set))
        assertFalse(YueNetBypass.matches("example.net", set))
        assertFalse(YueNetBypass.matches("a.cdn.example.net", set))
        assertFalse(YueNetBypass.matches("", set))
    }

    @Test fun normalizesManualHostsAndRejectsInvalidOnes() {
        assertEquals("rou.video", YueNetBypass.normalizeManualHost("rou.video"))
        assertEquals("www.rou.video", YueNetBypass.normalizeManualHost("https://www.ROU.video/watch?v=1#top"))
        assertEquals("example.com", YueNetBypass.normalizeManualHost(" *.example.com:443/ "))
        assertNull(YueNetBypass.normalizeManualHost(""))
        assertNull(YueNetBypass.normalizeManualHost("localhost"))
        assertNull(YueNetBypass.normalizeManualHost("127.0.0.1"))
        assertNull(YueNetBypass.normalizeManualHost("[::1]"))
        assertNull(YueNetBypass.normalizeManualHost("not a host"))
        assertNull(YueNetBypass.normalizeManualHost("nodot"))
    }
}
