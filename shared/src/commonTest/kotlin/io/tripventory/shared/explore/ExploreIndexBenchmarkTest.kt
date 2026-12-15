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

        // Warm up JIT / runtime and ExploreState lazy ink cache before timing steady-state operations.
        repeat(5) {
            val warmupIndex = ExploreIndex(places)
            warmupIndex.query(viewportQuery, state)
            warmupIndex.nodes(viewportQuery, state, zoom = 6)
            warmupIndex.query(globalQuery, state)
            warmupIndex.nodes(globalQuery, state, zoom = 3)
        }

        val clock = TimeSource.Monotonic
        val buildMark = clock.markNow()
        val index = ExploreIndex(places)
        val buildMs = buildMark.elapsedNow().inWholeNanoseconds / 1_000_000.0

        val queryMark = clock.markNow()
        val viewportResult = index.query(viewportQuery, state)
        val viewportNodes = index.nodes(viewportQuery, state, zoom = 6)
        val viewportMs = queryMark.elapsedNow().inWholeNanoseconds / 1_000_000.0

        val globalMark = clock.markNow()
        val globalResult = index.query(globalQuery, state)
        val globalNodes = index.nodes(globalQuery, state, zoom = 3)
        val globalMs = globalMark.elapsedNow().inWholeNanoseconds / 1_000_000.0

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

        // Keep the original single-run guardrails and collect an independent steady-state median
        // for paired CI comparison. Use the same catalogue and queries in both revisions.
        fun medianMs(block: () -> Unit): Double = List(15) {
            val mark = clock.markNow()
            block()
            mark.elapsedNow().inWholeNanoseconds / 1_000_000.0
        }.sorted()[7]

        val buildMedian = medianMs {
            assertEquals(20_000, ExploreIndex(places).size)
        }
        val viewportMedian = medianMs {
            index.query(viewportQuery, state)
            index.nodes(viewportQuery, state, zoom = 6)
        }
        val globalMedian = medianMs {
            index.query(globalQuery, state)
            index.nodes(globalQuery, state, zoom = 3)
        }
        println("TRIPVENTORY_BENCHMARK explore.build.p50 $buildMedian")
        println("TRIPVENTORY_BENCHMARK explore.viewport.p50 $viewportMedian")
        println("TRIPVENTORY_BENCHMARK explore.global.p50 $globalMedian")

        // Guardrail ceilings (generous for slow CI runners, while logging real timings).
        println("ExploreIndex 20k benchmark: build=${buildMs}ms, viewport(query+nodes)=${viewportMs}ms, global(query+nodes)=${globalMs}ms")
        println("Reference budgets (not a CI assertion): build <= 50ms; viewport <= 8ms; device qualification required")
        assertTrue(buildMs < 2_000, "20k index build took ${buildMs}ms")
        assertTrue(viewportMs < 500, "20k viewport query+nodes took ${viewportMs}ms")
        assertTrue(globalMs < 500, "20k global query+nodes took ${globalMs}ms")
    }
}
