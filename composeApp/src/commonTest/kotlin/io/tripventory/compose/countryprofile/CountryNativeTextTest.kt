package io.tripventory.compose.countryprofile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CountryNativeTextTest {
    @Test
    fun `native names use their contextual font and preserve mixed script`() {
        assertEquals("cjk_jp", countryNativeFontGroup("JPN", "日本"))
        assertEquals("cjk_sc", countryNativeFontGroup("CHN", "中国"))
        assertEquals("cjk_kr", countryNativeFontGroup("KOR", "대한민국"))
        assertEquals("cjk_tc", countryNativeFontGroup("TWN", "你好"))
        assertEquals("cjk_hk", countryNativeFontGroup("HKG", "你好"))
        assertEquals("cjk_sc", countryNativeFontGroup("SGP", "Singapore · 新加坡"))
        assertEquals("arabic", countryNativeFontGroup("ARE", "الإمارات"))
        assertEquals("hebrew", countryNativeFontGroup("ISR", "ישראל"))
        assertEquals("bengali", countryNativeFontGroup("BGD", "সাহায্য!"))
        assertEquals("sinhala", countryNativeFontGroup("LKA", "ආයුබෝවන්"))
        assertEquals("cjk_jp", countryNativeFontGroup("JPN", "助けてください"))
        assertNull(countryNativeFontGroup("ISL", "Ísland"))
        assertNull(countryNativeFontGroup("POL", "Dzień dobry"))
        // Future server text not in an exact subset must use platform font.
        assertNull(countryNativeFontGroup("JPN", "日本𠮷"))
        assertNull(countryNativeFontGroup("XXX", "日本"))
        assertNull(countryNativeFontGroup("ARE", "الإمارات★"))
        assertNull(countryNativeFontGroup("ARE", "مرحباً ·́ شكراً"))
    }

    @Test
    fun `only missing punctuation splits font runs and no native characters are lost`() {
        val text = "مرحباً · شكراً"
        val group = checkNotNull(countryNativeFontGroup("ARE", text))
        val runs = countryNativeFontRuns(group, text)
        val covered = runs.flatMap { it.toList() }.toSet()
        assertTrue(text.indices.filterNot { it in covered }.all { text[it] == '·' })
        assertTrue(text.indices.filter { text[it] == 'ً' }.all { it in covered && it - 1 in covered })
        val mixed = "Singapore · 新加坡"
        assertEquals(listOf(0 until mixed.length), countryNativeFontRuns("cjk_sc", mixed))
    }
}
