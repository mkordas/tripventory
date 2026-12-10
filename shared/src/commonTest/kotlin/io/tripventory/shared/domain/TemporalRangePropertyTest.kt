@file:OptIn(io.kotest.common.ExperimentalKotest::class)

package io.tripventory.shared.domain

import io.kotest.core.spec.style.FunSpec
import io.kotest.property.PropTestConfig
import io.kotest.property.checkAll
import kotlin.math.abs
import kotlin.test.assertEquals

/** Generative invariants run with a reproducible seed from Kotest's property runner. */
class TemporalRangePropertyTest : FunSpec({
    test("overlap is symmetric for generated temporal intervals") {
        checkAll<Long, Long, Long, Long>(500, PropTestConfig(seed = 127305235)) { startASeed, durationASeed, startBSeed, durationBSeed ->
            val startA = startASeed % 10_000_000L
            val startB = startBSeed % 10_000_000L
            val durationA = abs(durationASeed % 100_000L) + 1L
            val durationB = abs(durationBSeed % 100_000L) + 1L
            val a = TemporalRange(startA, startA + durationA)
            val b = TemporalRange(startB, startB + durationB)
            assertEquals(a.overlaps(b), b.overlaps(a))
        }
    }

    test("adjacent generated intervals never overlap") {
        checkAll<Long, Long, Long>(500, PropTestConfig(seed = 2026120301)) { startSeed, durationASeed, durationBSeed ->
            val start = startSeed % 10_000_000L
            val durationA = abs(durationASeed % 100_000L) + 1L
            val durationB = abs(durationBSeed % 100_000L) + 1L
            val first = TemporalRange(start, start + durationA)
            val next = TemporalRange(start + durationA, start + durationA + durationB)
            assertEquals(false, first.overlaps(next))
        }
    }
})
