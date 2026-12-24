package io.tripventory.compose.motion.scenes

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.compose.countNounForm
import io.tripventory.shared.domain.motion.MotionScene

/**
 * Headline plus one count-up scalar (`n` or `n / of` for a comparison against a total). Labels come from a
 * catalogue key, or the literal label that the privacy-checked snapshot allows. Unknown shows a dash.
 */
internal class StatScene(private val env: MotionSceneEnvironment) : MotionSceneContribution {
    override val kind = MotionSceneKind.STAT
    override val capabilities: Set<MotionCapability> = MotionSceneRegistry.basicCapabilities
    override fun reject(scene: MotionScene) = MotionSceneRequirements.rejection(scene)

    private fun label(f: MotionFact, locale: String): String? = f.label ?: f.labelKey?.let { env.text.resolve(it, locale) }

    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        val scene = input.scene as MotionScene.Stat
        val p = MotionScenePainter(scope, env, input)
        p.background()
        val fact = input.facts.firstOrNull() ?: return
        val h = p.bounds.height
        val headline = env.text.resolve(statHeadlineKey(scene.headlineKey, fact.value, input.locale), input.locale)
        val caption = label(fact, input.locale)
        val editorial = fact.methodKey in setOf("motion.method.timedFlightsLocal", "motion.method.recordedFlights",
            "motion.method.timedFlightGreatCircle", "motion.method.recordedFlightGreatCircle", "motion.method.recentCountries", "motion.method.recordedAttractions", "motion.method.completedTrips")
        val inset = p.px(36f)
        val left = p.bounds.left + inset
        val width = p.bounds.width - inset * 2
        val art = when (fact.methodKey) {
            "motion.method.timedFlightsLocal", "motion.method.recordedFlights",
            "motion.method.timedFlightGreatCircle", "motion.method.recordedFlightGreatCircle" -> MotionTravelArt.FLIGHT
            "motion.method.recentCountries", "motion.method.selectedCountryList" -> MotionTravelArt.GLOBE
            "motion.method.recordedAttractions" -> MotionTravelArt.SIGHT
            else -> MotionTravelArt.COMPASS
        }
        p.passportFrame()
        p.brand()
        p.travelArt(art, Offset(p.bounds.center.x, p.bounds.top + h * 0.28f),
            minOf(p.bounds.width * 0.28f, h * 0.16f))
        // Show the real target from the first paused frame; only the ornament moves.
        p.text(MotionNumberFormat.display(fact, input.locale, 1000), p.bounds.top + h * 0.45f,
            310f, 56f, FontWeight.ExtraBold, Color.White, 2, left = left, width = width,
            floor = p.bounds.top + h * 0.72f)
        if (headline != null) p.text(headline, p.bounds.top + h * 0.73f, 90f, 36f,
            FontWeight.Bold, p.accent, 3, left = left, width = width, floor = p.bounds.top + h * 0.88f)
        if (!editorial && caption != null && caption != headline) p.text(caption, p.bounds.top + h * 0.89f,
            42f, 26f, FontWeight.Medium, p.muted(), 2, left = left, width = width,
            floor = p.bounds.bottom - p.px(18f))

    }
}

/** Recorded flights is a count noun, unlike comparison headlines or distance units. */
internal fun statHeadlineKey(key: String, value: MotionFactValue, locale: String): String =
    if (key in setOf("motion.story.year.recordedFlights", "motion.story.lifetime.recordedFlights") &&
        value is MotionFactValue.Count && value.of == null
    ) "wrapped.line.flights" + countNounForm(locale, value.n) else key
