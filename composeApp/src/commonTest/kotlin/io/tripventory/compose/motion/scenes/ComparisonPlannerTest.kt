package io.tripventory.compose.motion.scenes

import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ComparisonPlannerTest {
    private val km = MotionSceneFixtures.fact("a", MotionFactValue.Measure(100, "km"))
    private val km2 = MotionSceneFixtures.fact("b", MotionFactValue.Measure(100, "km"))
    private val mi = MotionSceneFixtures.fact("c", MotionFactValue.Measure(100, "mi"))
    private val unknown = MotionSceneFixtures.fact("u", MotionFactValue.Unknown)
    private val count = MotionSceneFixtures.fact("n", MotionFactValue.Count(100))

    private fun plan(
        left: io.tripventory.shared.domain.motion.MotionFact? = km,
        right: io.tripventory.shared.domain.motion.MotionFact? = km2,
        method: String = ComparisonPlanner.EQUALITY_METHOD,
        leftStart: Int = 0,
        leftDuration: Int = 0,
        rightStart: Int = 0,
        rightDuration: Int = 0,
    ) = ComparisonPlanner.plan(left, right, method, leftStart, leftDuration, rightStart, rightDuration)

    @Test
    fun `unknown is missing not a zero and never a tie`() {
        val p = plan(unknown, km)
        assertEquals(ComparisonEligibility.MISSING, p.eligibility)
        assertFalse(p.equalityAllowed)
        assertFalse(p.showTie(1000, 1000))
        assertEquals("—", MotionNumberFormat.display(unknown, "en", 0))
        assertEquals("—", MotionNumberFormat.display(unknown, "en", 1000))
        assertEquals("0", MotionNumberFormat.display(MotionSceneFixtures.fact("z", MotionFactValue.Count(0)), "en", 1000))
    }

    @Test
    fun `unlike units or methods are incomparable`() {
        assertEquals(ComparisonEligibility.INCOMPARABLE, plan(km, mi).eligibility)
        val otherMethod = km2.copy(methodKey = "motion.method.other")
        assertEquals(ComparisonEligibility.INCOMPARABLE, plan(km, otherMethod).eligibility)
        assertEquals(ComparisonEligibility.INCOMPARABLE, plan(km, count).eligibility)
        assertFalse(plan(km, mi).showTie(1000, 1000))
    }

    @Test
    fun `tie only when equality is the method both counters have finished and values match`() {
        val equal = plan()
        assertTrue(equal.equalityAllowed)
        assertFalse(equal.showTie(500, 1000))
        assertFalse(equal.showTie(1000, 999))
        assertTrue(equal.showTie(1000, 1000))
        val independent = plan(method = "motion.compare.independent")
        assertFalse(independent.equalityAllowed)
        assertFalse(independent.showTie(1000, 1000))
        val different = plan(km, MotionSceneFixtures.fact("d", MotionFactValue.Measure(80, "km")))
        assertFalse(different.showTie(1000, 1000))
    }

    @Test
    fun `each route uses its own start and duration and never depends on the other`() {
        assertEquals(0, ComparisonPlanner.permille(0, 10, 20, 90, reduced = false))
        assertEquals(0, ComparisonPlanner.permille(10, 10, 20, 90, reduced = false))
        assertEquals(500, ComparisonPlanner.permille(20, 10, 20, 90, reduced = false))
        assertEquals(1000, ComparisonPlanner.permille(29, 10, 20, 90, reduced = false))
        assertEquals(1000, ComparisonPlanner.permille(30, 10, 20, 90, reduced = false))
        assertEquals(1000, ComparisonPlanner.permille(89, 10, 20, 90, reduced = false))
        assertEquals(1000, ComparisonPlanner.permille(0, 10, 20, 90, reduced = true))
        assertEquals(1000, ComparisonPlanner.permille(89, 0, 90, 90, reduced = false))
        assertEquals(1000, ComparisonPlanner.permille(89, 80, 0, 90, reduced = false))
        assertEquals(500, ComparisonPlanner.permille(85, 80, 0, 90, reduced = false))
        val default = ComparisonPlanner.permille(27, 0, 0, 90, reduced = false)
        assertEquals(500, default)
        assertEquals(100, MotionNumberFormat.countUp(100, 1000))
        assertEquals(50, MotionNumberFormat.countUp(100, 500))
        assertNull(ComparisonPlanner.amount(unknown))
        assertEquals(MotionFactPrecision.UNKNOWN, unknown.precision)
        assertFalse(ComparisonPlanner.routeFits(0, Int.MAX_VALUE, 90))
        assertFalse(ComparisonPlanner.routeFits(Int.MAX_VALUE, 1, 90))
        assertFalse(ComparisonPlanner.routeFits(80, 11, 90))
        assertTrue(ComparisonPlanner.routeFits(80, 10, 90))
        assertTrue(ComparisonPlanner.routeFits(0, 0, 90))
    }

    @Test
    fun consecutiveFlightYearsRequireExplicitMethodAndMatchingProvenance() {
        val current = count.copy(kind = MotionFactKind.COUNT, methodKey = "motion.method.timedFlightsLocal",
            scope = MotionFactScope(MotionFactScopeKind.YEAR, 2025))
        val previous = current.copy(scope = MotionFactScope(MotionFactScopeKind.YEAR, 2024))
        assertEquals(ComparisonEligibility.COMPARABLE, plan(current, previous, ComparisonPlanner.FLIGHT_YEARS_METHOD).eligibility)
        assertEquals(ComparisonEligibility.INCOMPARABLE, plan(current, previous).eligibility)
        assertEquals(ComparisonEligibility.INCOMPARABLE, plan(current, current, ComparisonPlanner.FLIGHT_YEARS_METHOD).eligibility)
        assertEquals(ComparisonEligibility.INCOMPARABLE, plan(current, previous.copy(precision = MotionFactPrecision.APPROXIMATE),
            ComparisonPlanner.FLIGHT_YEARS_METHOD).eligibility)
    }

    @Test
    fun `equality needs the same kind of of unit precision and scope`() {
        val ofA = MotionSceneFixtures.fact("oa", MotionFactValue.Count(5, 10))
        val ofB = MotionSceneFixtures.fact("ob", MotionFactValue.Count(5, 12))
        assertEquals(ComparisonEligibility.INCOMPARABLE, plan(ofA, ofB).eligibility)
        val year = km.copy(scope = MotionFactScope(MotionFactScopeKind.YEAR, 2024))
        assertEquals(ComparisonEligibility.INCOMPARABLE, plan(km, year).eligibility)
        val distance = km.copy(kind = MotionFactKind.DISTANCE)
        assertEquals(ComparisonEligibility.INCOMPARABLE, plan(km, distance).eligibility)
        val approx = km2.copy(precision = MotionFactPrecision.APPROXIMATE)
        val approxPlan = plan(km, approx)
        assertEquals(ComparisonEligibility.COMPARABLE, approxPlan.eligibility)
        assertFalse(approxPlan.equalityAllowed)
        assertFalse(approxPlan.showTie(1000, 1000))
        assertFalse(ComparisonPlanner.valuesEqual(km, approx))
        assertTrue(ComparisonPlanner.valuesEqual(km, km2))
        assertEquals("100\u00A0km", MotionNumberFormat.display(km, "en", 1000))
    }
}
