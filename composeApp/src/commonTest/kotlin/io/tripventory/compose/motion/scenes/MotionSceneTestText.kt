package io.tripventory.compose.motion.scenes

/** Fixed English strings for the fixture keys; unknown keys resolve to null. Test-only. */
internal val MotionSceneTestText = MotionSceneText { key, _ ->
    mapOf(
        "motion.fixture.hook" to "Your year in places",
        "motion.fixture.long" to "An extraordinarily long headline that keeps going well past any sensible length so it must shrink and then ellipsize " +
            "instead of leaving the safe area ".repeat(3),
        "motion.fixture.stat" to "You collected",
        "motion.fixture.label" to "countries",
        "motion.fixture.end" to "Start your own inventory",
        "motion.reveal.complete" to "Complete",
        "motion.reveal.earned" to "Earned this year",
        "motion.reveal.vaulted" to "Vaulted · historic icon that can no longer be visited, kept for the record " + "and so on ".repeat(8),
        "motion.compare.equality" to "Same definition",
        "motion.compare.independent" to "Independent figures",
        "motion.compare.tie" to "Tie",
        "motion.fixture.credit" to "Source: public catalogue",
        "motion.fixture.longname" to "An extraordinarily long territory name that must wrap inside the flag cell " + "and still stay in the safe area ".repeat(2),
        "motion.fixture.left" to "Belgium",
        "motion.fixture.right" to "Netherlands",
    )[key]
}
