package io.tripventory.performance

import kotlin.math.ceil

private const val SAMPLE_COUNT = 10
private const val PREFIX = "TRIPVENTORY_OVERVIEW_FAILURE_DIAGNOSTIC"
private val PHASES = listOf("flight-read", "non-flight-sources", "flight-summary", "country-catalog")
private val TIMINGS = PHASES + listOf("total", "unattributed")

internal enum class OverviewDiagnosticShape(val label: String, val year: Int?, val through: Int?) {
    ALL("all", null, null),
    YEAR("year", 2003, null),
    ERA("era", null, 2005),
}

/** Never instrument a passing or paired benchmark. The original strict assertion is authoritative. */
internal fun withOverviewFailureDiagnostics(
    withinBudget: Boolean,
    pairedBenchmark: Boolean,
    diagnose: () -> Unit,
    assertBudget: () -> Unit,
    emit: (String) -> Unit = ::println,
) {
    if (withinBudget || pairedBenchmark) {
        assertBudget()
        return
    }
    try {
        diagnose()
    } catch (_: Throwable) {
        // Diagnostic errors (including their messages) are never part of the CI budget result.
        emit("$PREFIX unavailable")
    } finally {
        // Even a failure while reporting the diagnostic cannot mask the original assertion.
        assertBudget()
    }
}

/**
 * A small, separate, instrumented diagnostic cohort, after all ordinary samples have been recorded.
 * Interleaving shapes avoids always measuring one period last. These ten measurements per shape
 * are not comparable to the ordinary 100-sample budget and never enter benchmark output.
 */
internal fun reportOverviewFailurePhases(
    nanoTime: () -> Long = System::nanoTime,
    emit: (String) -> Unit = ::println,
    probe: (OverviewDiagnosticShape, (String, Long) -> Unit) -> Unit,
) {
    val samples = OverviewDiagnosticShape.entries.associateWith {
        TIMINGS.associateWith { mutableListOf<Long>() }
    }
    repeat(SAMPLE_COUNT) {
        for (shape in OverviewDiagnosticShape.entries) {
            val observed = mutableMapOf<String, Long>()
            val start = nanoTime()
            probe(shape) { phase, duration ->
                // The observer contract reports four disjoint, completed phases exactly once.
                check(phase in PHASES && duration >= 0L && observed.put(phase, duration) == null)
            }
            val total = nanoTime() - start
            check(observed.keys == PHASES.toSet())
            val attributed = observed.values.sum()
            check(total >= attributed)
            observed["total"] = total
            observed["unattributed"] = total - attributed
            val shapeSamples = samples.getValue(shape)
            for (timing in TIMINGS) shapeSamples.getValue(timing).add(observed.getValue(timing))
        }
    }
    for (shape in OverviewDiagnosticShape.entries) {
        for (timing in TIMINGS) {
            val sorted = samples.getValue(shape).getValue(timing).sorted()
            fun millis(q: Double) = sorted[ceil(sorted.size * q).toInt() - 1] / 1_000_000.0
            emit("$PREFIX shape=${shape.label} phase=$timing n=${sorted.size} p50_ms=${millis(0.50)} p95_ms=${millis(0.95)}")
        }
    }
}
