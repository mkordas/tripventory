package io.tripventory.compose.motion.export

import io.tripventory.compose.autovisit.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals

class MotionArtifactPurgeJournalTest {
    @Test
    fun markersSurviveRestartAndClearOnlyTheNamedAccount() {
        val settings = MapSettings()
        SettingsMotionArtifactPurgeJournal(settings).mark("account-a")
        val restarted = SettingsMotionArtifactPurgeJournal(settings)
        assertEquals(setOf("account-a"), restarted.pending())
        restarted.mark("account-b")
        restarted.clear("account-a")
        val secondRestart = SettingsMotionArtifactPurgeJournal(settings)
        assertEquals(setOf("account-b"), secondRestart.pending())
        secondRestart.clear("account-b")
        assertEquals(emptySet(), SettingsMotionArtifactPurgeJournal(settings).pending())
    }
}
