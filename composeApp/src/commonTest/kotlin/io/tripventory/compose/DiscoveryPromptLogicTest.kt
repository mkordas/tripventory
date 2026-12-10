package io.tripventory.compose

import io.tripventory.shared.api.DiscoveryPromptDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiscoveryPromptLogicTest {
    private val en = UiStrings(UiLanguages.fromTag("en"))
    private fun prompt(kind: String, vararg args: String) = DiscoveryPromptDto("$kind|a|b", kind, "a", "b", null, args.toList())

    @Test
    fun `durations are language neutral`() {
        assertEquals("7 h 20 min", DiscoveryPromptLogic.duration(440))
        assertEquals("6 h", DiscoveryPromptLogic.duration(360))
        assertEquals("2 d 3 h", DiscoveryPromptLogic.duration(2 * 1_440 + 190))
        assertEquals("3 d", DiscoveryPromptLogic.duration(3 * 1_440))
    }

    @Test
    fun `only connection prompts can be answered in place`() {
        assertTrue(DiscoveryPromptLogic.canAnswerStay(prompt("BORDERLINE_LAYOVER")))
        assertTrue(DiscoveryPromptLogic.canAnswerStay(prompt("DATE_ONLY_LAYOVER")))
        assertFalse(DiscoveryPromptLogic.canAnswerStay(prompt("OPEN_JAW_GAP")))
        assertFalse(DiscoveryPromptLogic.canAnswerStay(prompt("NEARBY_WONDER")))
        assertFalse(DiscoveryPromptLogic.canAnswerStay(prompt("SOMETHING_NEW")))
    }

    @Test
    fun `messages fill their arguments and an unknown kind renders nothing`() {
        assertEquals(
            "You had about 8 h at FRA between two flights. Did you leave the airport, or just change planes?",
            DiscoveryPromptLogic.message(en, prompt("BORDERLINE_LAYOVER", "FRA", "480"))
        )
        assertTrue(DiscoveryPromptLogic.message(en, prompt("NEARBY_WONDER", "Sintra", "LIS", "28", "4320")).contains("3 d"))
        assertEquals("", DiscoveryPromptLogic.message(en, prompt("SOMETHING_NEW")))
    }

    @Test
    fun `every locale translates every discovery key`() {
        val keys = listOf(
            UiTextDiscovery.TITLE, UiTextDiscovery.SUBTITLE, UiTextDiscovery.BORDERLINE_LAYOVER, UiTextDiscovery.DATE_ONLY_LAYOVER,
            UiTextDiscovery.OPEN_JAW_GAP, UiTextDiscovery.NEARBY_WONDER, UiTextDiscovery.ACTION_STAY, UiTextDiscovery.ACTION_TRANSIT,
            UiTextDiscovery.ACTION_OPEN, UiTextDiscovery.ACTION_DISMISS, UiTextDiscovery.DISMISSED_NOTICE, UiTextDiscovery.SAVED_NOTICE,
            UiTextDiscovery.LOAD_FAILED, UiTextDiscovery.ASK_MORE, UiTextDiscovery.NOTHING_MORE,
            UiTextDiscovery.ACTION_VISITED, UiTextDiscovery.ALL_DONE, UiTextDiscovery.PROGRESS, UiTextDiscovery.VISIT_TITLE, UiTextDiscovery.VISIT_HINT,
            UiTextDiscovery.VISIT_HINT_DATE, UiTextDiscovery.VISIT_DATE, UiTextDiscovery.VISIT_SAVE, UiTextDiscovery.VISIT_SAVED,
            UiTextDiscovery.VISIT_DATE_INVALID
        )
        UiLanguages.supported.forEach { language ->
            val strings = UiStrings(language)
            keys.forEach { assertTrue(strings.text(it) != it, "${language.code} is missing $it") }
        }
    }

    private fun wonder(sightId: String? = "sight-1", date: String? = "2025-04-12", time: String? = "11:33", drive: Int? = 33) =
        DiscoveryPromptDto("NEARBY_WONDER|sight-1", "NEARBY_WONDER", "a", "b", sightId, listOf("Sintra", "LIS", "28", "4320"), date, time, drive)

    @Test
    fun `only a sight prompt with a sight id can register a visit`() {
        assertTrue(DiscoveryPromptLogic.canRegisterVisit(wonder()))
        assertFalse(DiscoveryPromptLogic.canRegisterVisit(wonder(sightId = null)))
        assertFalse(DiscoveryPromptLogic.canRegisterVisit(prompt("OPEN_JAW_GAP")))
        assertFalse(DiscoveryPromptLogic.canRegisterVisit(prompt("BORDERLINE_LAYOVER")))
    }

    @Test
    fun `the visit hint shows the earliest realistic arrival and never invents a time`() {
        val withTime = DiscoveryPromptLogic.visitHint(en, wonder())
        assertTrue(withTime!!.contains("11:33") && withTime.contains("33 min"))
        val dateOnly = DiscoveryPromptLogic.visitHint(en, wonder(time = null))
        assertTrue(dateOnly!!.contains("33 min") && !dateOnly.contains("11:33"))
        assertEquals(null, DiscoveryPromptLogic.visitHint(en, wonder(date = null)))
    }
}
