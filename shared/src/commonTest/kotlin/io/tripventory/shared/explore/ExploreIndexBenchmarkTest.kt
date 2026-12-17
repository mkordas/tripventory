package io.tripventory.shared.explore

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/**
 * 20,000-place synthetic benchmark for [ExploreIndex] (`EXPLORE_ARCHITECTURE.md#catalogue-index`).
 *
 * Reference mid-range Android budgets: build <= 50 ms, `query` + `nodes` <= 8 ms.
 * Assertions verify correctness on all 20,000 places and guard against algorithmic regressions
 * with CI-safe ceilings. These are regression guardrails, not Android qualification.
 */
class ExploreIndexBenchmarkTest {

    @Test
    fun benchmark20kBuildQueryAndNodes() {
        val places = syntheticCatalogue(seed = 20000, count = 20_000, unmappedCount = 100, serialCount = 500)
        val state = syntheticState(places, seed = 20001)
        val europeViewport = GeoBounds(south = 35.0, west = -10.0, north = 60.0, east = 30.0)
        val viewportQuery = ExploreQuery(bounds = europeViewport)
        val globalQuery = ExploreQuery(bounds = null)

        val clock = TimeSource.Monotonic
        val index = ExploreIndex(places)
        fun viewport() = index.query(viewportQuery, state) to index.nodes(viewportQuery, state, zoom = 6)
        fun global() = index.query(globalQuery, state) to index.nodes(globalQuery, state, zoom = 3)
        // Warm the actual index used for measurement, including lazy state and both query shapes.
        repeat(30) {
            viewport()
            global()
        }
        val (viewportResult, viewportNodes) = viewport()
        val (globalResult, globalNodes) = global()

        // Correctness checks at 20k scale.
        assertEquals(20_000, index.size)
        assertEquals(20_000, globalResult.counts.total)
        assertEquals(19_900, globalResult.mappedCounts.total)
        assertEquals(100, globalResult.unmappedCounts.total)

        val coveredViewport = viewportNodes.sumOf { node ->
            when (node) {
                is MapNode.Place -> 1
                is MapNode.Cluster -> node.total
            }
        }
        assertEquals(viewportResult.mappedCounts.total, coveredViewport)

        val coveredGlobal = globalNodes.sumOf { node ->
            when (node) {
                is MapNode.Place -> 1
                is MapNode.Cluster -> node.total
            }
        }
        assertEquals(globalResult.mappedCounts.total, coveredGlobal)

        fun <T> sample(block: () -> T, verify: (T) -> Unit): Double {
            val mark = clock.markNow()
            val result = block()
            val elapsed = mark.elapsedNow().inWholeNanoseconds / 1_000_000.0
            // Consume the result outside the timed interval: no discarded work or timed assertions.
            verify(result)
            return elapsed
        }
        fun report(name: String, raw: List<Double>, ceiling: Double) {
            val sorted = raw.sorted()
            val middle = sorted.size / 2
            val p50 = if (sorted.size % 2 == 0) (sorted[middle - 1] + sorted[middle]) / 2.0 else sorted[middle]
            fun percentile(percent: Int) = sorted[(sorted.size * percent + 99) / 100 - 1]
            val p95 = percentile(95)
            println("TRIPVENTORY_BENCHMARK explore.$name.p50 $p50")
            println("TRIPVENTORY_BENCHMARK explore.$name.p95 $p95")
            println("TRIPVENTORY_DISTRIBUTION explore.$name n=${raw.size} p25=${percentile(25)} p75=${percentile(75)} samples=$raw")
            // Preserve the absolute CI ceilings; require the measured tail to meet them.
            assertTrue(p95 < ceiling, "20k $name p95=${p95}ms, ceiling=${ceiling}ms")
        }
        val viewportSamples = mutableListOf<Double>()
        val globalSamples = mutableListOf<Double>()
        fun checkViewport(result: Pair<ExploreResult, List<MapNode>>) {
            assertEquals(viewportResult.counts, result.first.counts)
            assertEquals(viewportNodes.size, result.second.size)
        }
        fun checkGlobal(result: Pair<ExploreResult, List<MapNode>>) {
            assertEquals(globalResult.counts, result.first.counts)
            assertEquals(globalNodes.size, result.second.size)
        }
        // Balanced order removes fixed query-order bias. Build allocations are kept out of this phase.
        repeat(100) { iteration ->
            if (iteration % 2 == 0) {
                viewportSamples += sample(::viewport, ::checkViewport)
                globalSamples += sample(::global, ::checkGlobal)
            } else {
                globalSamples += sample(::global, ::checkGlobal)
                viewportSamples += sample(::viewport, ::checkViewport)
            }
        }
        report("viewport", viewportSamples, 500.0)
        report("global", globalSamples, 500.0)
        repeat(30) { assertEquals(20_000, ExploreIndex(places).size) }
        val buildSamples = List(100) { sample({ ExploreIndex(places) }) { assertEquals(20_000, it.size) } }
        report("build", buildSamples, 2_000.0)

        // Warm JVM, but a fresh index and fresh state for each first-use query.
        // Neither query shape may warm the other shape's lazy state.
        val firstBuild = mutableListOf<Double>()
        val firstViewport = mutableListOf<Double>()
        val firstGlobal = mutableListOf<Double>()
        fun firstQuery(isGlobal: Boolean) {
            val freshState = syntheticState(places, seed = 20001)
            val buildStart = clock.markNow()
            val freshIndex = ExploreIndex(places)
            val buildTime = buildStart.elapsedNow().inWholeNanoseconds / 1_000_000.0
            if (firstBuild.isEmpty()) assertTrue(buildTime < 2_000.0, "First index build took ${buildTime}ms")
            firstBuild += buildTime
            assertEquals(20_000, freshIndex.size)
            if (isGlobal) {
                firstGlobal += sample({
                    freshIndex.query(globalQuery, freshState) to freshIndex.nodes(globalQuery, freshState, zoom = 3)
                }, ::checkGlobal)
            } else {
                firstViewport += sample({
                    freshIndex.query(viewportQuery, freshState) to freshIndex.nodes(viewportQuery, freshState, zoom = 6)
                }, ::checkViewport)
            }
        }
        repeat(15) { iteration ->
            firstQuery(isGlobal = iteration % 2 == 0)
            firstQuery(isGlobal = iteration % 2 != 0)
        }
        report("first.build", firstBuild, 2_000.0)
        report("first.viewport", firstViewport, 500.0)
        report("first.global", firstGlobal, 500.0)
        println("Reference budgets (not a CI assertion): build <= 50ms; viewport <= 8ms; device qualification required")
    }
}
