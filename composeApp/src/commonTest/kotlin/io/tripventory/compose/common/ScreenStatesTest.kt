package io.tripventory.compose.common

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScreenStatesTest {
    private val error = UserFacingError("Something went wrong", "abc-123")

    @Test
    fun `a known zero is empty only when online, loaded and not failed`() {
        assertEquals(ScreenStateKind.EMPTY, resolveScreenState(count = 0))
    }

    @Test
    fun `an unknown count is never rendered as zero`() {
        assertEquals(ScreenStateKind.UNKNOWN, resolveScreenState(count = null))
        assertFalse(resolveScreenState(count = null) == ScreenStateKind.EMPTY)
    }

    @Test
    fun `zero or unknown while loading shows loading, not empty`() {
        assertEquals(ScreenStateKind.LOADING, resolveScreenState(count = 0, loading = true))
        assertEquals(ScreenStateKind.LOADING, resolveScreenState(count = null, loading = true))
    }

    @Test
    fun `zero or unknown after a failure shows the error with retry, never empty`() {
        assertEquals(ScreenStateKind.ERROR, resolveScreenState(count = 0, error = error))
        assertEquals(ScreenStateKind.ERROR, resolveScreenState(count = null, error = error))
    }

    @Test
    fun `offline without a positive count shows the offline state, not a zero`() {
        assertEquals(ScreenStateKind.OFFLINE, resolveScreenState(count = 0, offline = true))
        assertEquals(ScreenStateKind.OFFLINE, resolveScreenState(count = null, offline = true))
    }

    @Test
    fun `a positive count is content regardless of loading, failure or offline`() {
        assertEquals(ScreenStateKind.CONTENT, resolveScreenState(count = 3))
        assertEquals(ScreenStateKind.CONTENT, resolveScreenState(count = 3, loading = true, error = error, offline = true))
    }

    @Test
    fun `loading takes precedence over an earlier failure while a retry is in flight`() {
        assertEquals(ScreenStateKind.LOADING, resolveScreenState(count = null, loading = true, error = error))
    }

    @Test
    fun `generic offline error changes only an explicitly classified recoverable read`() {
        val generic = UserFacingError("Places: Something went wrong")
        val read = retryPresentation(generic, false, true, true, "Something went wrong", "Connect to see details")
        assertEquals(UserFacingError("Places: Connect to see details"), read.error)
        assertTrue(read.quiet)
        val write = retryPresentation(generic, false, true, false, "Something went wrong", "Connect to see details")
        assertEquals(generic, write.error)
        assertFalse(write.quiet)
        val support = generic.copy(supportCode = "abc-123")
        val protected = retryPresentation(support, false, true, true, "Something went wrong", "Connect to see details")
        assertEquals(support, protected.error)
        assertFalse(protected.quiet)
    }

    @Test
    fun `every shipped locale has distinct, non-key text for each new state primitive`() {
        val keys = listOf(
            UiText.STATE_LOADING,
            UiText.STATE_EMPTY,
            UiText.STATE_UNKNOWN,
            UiText.STATE_RETRY,
            UiText.STATE_STALE,
            UiText.STATE_OFFLINE,
        )
        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            keys.forEach { key ->
                val text = strings.text(key, "2026-12-01")
                assertTrue(text.isNotBlank() && text != key, "${locale.code}: missing $key")
            }
            assertTrue(
                strings.text(UiText.STATE_EMPTY) != strings.text(UiText.STATE_UNKNOWN),
                "${locale.code}: zero and unknown need distinct copy",
            )
        }
    }

    @Test
    fun `stale notices carry the formatted date in every locale`() {
        UiLanguages.supported.forEach { locale ->
            val text = UiStrings(locale).text(UiText.STATE_STALE, "2026-12-01")
            assertTrue(text.contains("2026-12-01"), "${locale.code}: stale date missing in '$text'")
            assertFalse(text.contains("{0}"), "${locale.code}: placeholder not filled in '$text'")
        }
    }
}
