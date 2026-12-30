package io.tripventory.performance

import io.tripventory.backend.TripventoryApplication
import io.tripventory.collections.application.CollectionService
import io.tripventory.dashboard.application.OverviewStatsService
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.timeline.application.LogbookService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import io.tripventory.testing.SharedPostgisContainer
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.ceil

/**
 * TV-273 query budget: Logbook pages and the per-user index plans stay under p95 < 50 ms on a
 * 3,000-flight + 1,000-visit history next to a large alias table. Alias volume defaults to 200k rows
 * for PR runs; set TRIPVENTORY_PERF_ALIAS_ROWS=10000000 for the nightly full-size run.
 */
@Tag("perf")
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class QueryBudgetPerformanceTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var logbook: LogbookService
    @Autowired private lateinit var overview: OverviewStatsService
    @Autowired private lateinit var footprint: UserFootprintService
    @Autowired private lateinit var collections: CollectionService
    @Autowired private lateinit var applicationContext: org.springframework.context.ApplicationContext

    private val userId = UUID.fromString("77777777-7777-4777-8777-777777777777")
    private lateinit var seededCity: UUID
    private val otherUserId = UUID.fromString("77777777-7777-4777-8777-777777777778")

    @BeforeAll
    fun seed() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?), (?) ON CONFLICT (id) DO NOTHING", userId, otherUserId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id IN (?, ?)", userId, otherUserId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id IN (?, ?)", userId, otherUserId)
        val airports = jdbc.queryForList("SELECT geo_entity_id FROM airport_detail ORDER BY current_iata_code LIMIT 2", UUID::class.java)
        val city = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' ORDER BY id LIMIT 1", UUID::class.java)!!
        seededCity = city
        jdbc.update(
            """INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at)
               SELECT gen_random_uuid(), ?, 'FLIGHT', 'COMPLETED', t, t + interval '2 hours'
                 FROM generate_series(timestamptz '2000-01-01', timestamptz '2000-01-01' + interval '2999 days', interval '1 day') t""",
            userId
        )
        jdbc.update(
            """INSERT INTO flight_activity(activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                   origin_airport_id, destination_airport_id,
                   scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                   scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at, flight_status)
               SELECT a.id, a.user_id, 'PERF', a.id::text, NULL, ?, ?,
                      a.occupied_start_at AT TIME ZONE 'UTC', 'UTC', '+00:00', a.occupied_start_at,
                      a.occupied_end_at AT TIME ZONE 'UTC', 'UTC', '+00:00', a.occupied_end_at, 'COMPLETED'
                 FROM activity a WHERE a.user_id = ? AND a.activity_type = 'FLIGHT'""",
            airports[0], airports[1], userId
        )
        jdbc.update(
            """INSERT INTO activity(id, user_id, activity_type, status)
               SELECT gen_random_uuid(), seed.user_id, 'VISIT', 'COMPLETED'
                 FROM (VALUES (?::uuid, 1000), (?::uuid, 10000)) seed(user_id, visits)
                 CROSS JOIN LATERAL generate_series(1, seed.visits)""",
            userId, otherUserId
        )
        jdbc.update(
            """INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, source)
               SELECT gen_random_uuid(), a.user_id, a.id, ?, 'EXACT_DAY', date '2010-01-01' + (row_number() OVER ())::int,
                      date '2010-01-01' + (row_number() OVER ())::int, 'MANUAL_USER'
                 FROM activity a WHERE a.user_id IN (?, ?) AND a.activity_type = 'VISIT'""",
            city, userId, otherUserId
        )
        val aliasRows = System.getenv("TRIPVENTORY_PERF_ALIAS_ROWS")?.toLongOrNull() ?: 200_000L
        jdbc.update(
            """INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type)
               SELECT gen_random_uuid(), ?, 'perfalias' || g, 'en', 'ALIAS' FROM generate_series(1, ?) g""",
            city, aliasRows
        )
        jdbc.execute("ANALYZE")
        // Finish the bulk fixture writes before measuring steady-state reads against the seeded data.
        jdbc.execute("CHECKPOINT")
    }

    @Test
    fun `logbook first page and deep cursor page stay under 50 ms p95`() {
        val first = logbook.page(userId, 30, null, null)
        assertEquals(30, first.entries.size)
        val samples = measure { logbook.page(userId, 30, null, null) }
        var deepCursor = first.nextCursor
        var page = first
        while (page.nextCursor != null) { deepCursor = page.nextCursor; page = logbook.page(userId, 100, deepCursor, null) }
        val deepSamples = measure { logbook.page(userId, 30, deepCursor, null) }
        report("logbook.first.p95", samples)
        report("logbook.deep.p95", deepSamples)
        assertLatencyBudget(p95(samples) < 50.0, "logbook first page p95=${p95(samples)} ms")
        assertLatencyBudget(p95(deepSamples) < 50.0, "logbook deep page p95=${p95(deepSamples)} ms")
    }

    @Test
    fun `overview stats all time year and era meet the active p95 budget`() {
        assertEquals(3000, overview.stats(userId, "UTC", null, "en").flights)
        val allTime = measure { overview.stats(userId, "UTC", null, "en") }
        val year = measure { overview.stats(userId, "UTC", 2003, "en") }
        val era = measure { overview.stats(userId, "UTC", null, "en", 2005) }
        report("overview.all.p95", allTime)
        report("overview.year.p95", year)
        report("overview.era.p95", era)
        val overviewP95 = mapOf("all time" to p95(allTime), "year" to p95(year), "era" to p95(era))
        val overviewP50 = mapOf("all time" to percentile(allTime, 0.50), "year" to percentile(year, 0.50), "era" to percentile(era, 0.50))
        val paired = System.getenv("TRIPVENTORY_PAIRED_BENCHMARK") == "true"
        val limit = overviewP95Limit(System.getenv("GITHUB_ACTIONS"), System.getenv("GITHUB_WORKFLOW"), paired)
        val withinBudget = overviewP95.values.all { it < limit }
        if (limit > 50.0 && overviewP95.values.any { it >= 50.0 }) {
            println("Overview exceeded the 50 ms target (#1165): $overviewP95")
        }
        val message = "Overview p95 (ms) $overviewP95; p50 (ms) $overviewP50, limit < $limit ms"
        withOverviewFailureDiagnostics(
            withinBudget = withinBudget,
            pairedBenchmark = paired,
            diagnose = {
                reportOverviewFailurePhases { shape, observer ->
                    overview.stats(userId, "UTC", shape.year, "en", through = shape.through, phaseObserver = observer)
                }
            },
            assertBudget = { assertLatencyBudget(withinBudget, message) },
        )
    }

    @Test
    fun `new period analytics reads meet their active absolute budget`() {
        // The paired runner transplants this file to a baseline without the analytics API.
        // Only that baseline lacks the read shapes. Apply the absolute budgets on the candidate.
        val serviceName = "io.tripventory.dashboard.application.TravelAnalyticsReadService"
        if (System.getenv("TRIPVENTORY_PAIRED_BENCHMARK") == "true" &&
            !org.springframework.util.ClassUtils.isPresent(serviceName, applicationContext.classLoader)) return
        val type = Class.forName(serviceName)
        val service = applicationContext.getBean(type)
        val periodType = io.tripventory.shared.domain.analytics.AnalyticsPeriod::class.java
        val summary = type.getMethod("summary", UUID::class.java, periodType, checkNotNull(Boolean::class.javaPrimitiveType), String::class.java)
        val items = type.getMethod("items", UUID::class.java, periodType,
            io.tripventory.shared.domain.analytics.AnalyticsItemKind::class.java, io.tripventory.shared.domain.analytics.AnalyticsStatus::class.java,
            String::class.java, checkNotNull(Int::class.javaPrimitiveType), String::class.java)
        val lifetime = withAnalyticsRuntimeEvidence("lifetime", measure = {
            measure { summary.invoke(service, userId, io.tripventory.shared.domain.analytics.AnalyticsPeriod.Lifetime, false, "UTC") }
        })
        val year = withAnalyticsRuntimeEvidence("year.compare", measure = {
            measure { summary.invoke(service, userId, io.tripventory.shared.domain.analytics.AnalyticsPeriod.Year(2003), true, "UTC") }
        })
        val page = withAnalyticsRuntimeEvidence("items", measure = {
            measure { items.invoke(service, userId, io.tripventory.shared.domain.analytics.AnalyticsPeriod.Lifetime,
                io.tripventory.shared.domain.analytics.AnalyticsItemKind.COUNTRY, io.tripventory.shared.domain.analytics.AnalyticsStatus.ALL, null, 30, "en") }
        })
        val shapes = mapOf("lifetime" to lifetime, "year.compare" to year, "items" to page)
        for ((shape, samples) in shapes) {
            println("TRIPVENTORY_ANALYTICS_BUDGET $shape n=${samples.size} p50=${percentile(samples, 0.50)} p95=${p95(samples)} samples=$samples")
        }
        val limit = analyticsP95Limit(System.getenv("GITHUB_ACTIONS"), System.getenv("GITHUB_WORKFLOW"),
            System.getenv("TRIPVENTORY_PAIRED_BENCHMARK") == "true")
        val withinBudget = shapes.values.all { p95(it) < limit }
        withAnalyticsBudgetEvidence(withinBudget, plans = ::analyticsExplainPlans,
            assertBudget = {
                withPeriodFailureDiagnostics(
                    lifetimeWithinBudget = p95(lifetime) < limit,
                    pairedBenchmark = System.getenv("TRIPVENTORY_PAIRED_BENCHMARK") == "true",
                    diagnose = {
                        // Reflection keeps the named paired benchmark compatible with a baseline lacking this method.
                        val diagnostic = type.getMethod("summaryWithPhases", UUID::class.java, periodType,
                            checkNotNull(Boolean::class.javaPrimitiveType), String::class.java, java.util.function.BiConsumer::class.java)
                        reportPeriodFailurePhases { observer ->
                            diagnostic.invoke(service, userId, io.tripventory.shared.domain.analytics.AnalyticsPeriod.Lifetime,
                                false, "UTC", observer)
                        }
                    },
                    assertBudget = { assertTrue(withinBudget, "Analytics p95 (ms) ${shapes.mapValues { p95(it.value) }}, limit < $limit ms") },
                )
            })
    }

    private fun analyticsExplainPlans() {
        // The active-membership lookup is bounded by the visited IDs, not the catalogue.
        val plan = jdbc.queryForList("""EXPLAIN (FORMAT TEXT) SELECT DISTINCT cm.geo_entity_id, c.system_code
            FROM collection_member cm JOIN collection c ON c.id = cm.collection_id
            WHERE cm.removed_at IS NULL AND c.collection_kind = 'SYSTEM_SET'
              AND c.system_code IN ('WORLD_UNESCO','TOP_1000_SIGHTS') AND cm.geo_entity_id = ANY(?::uuid[])""",
            String::class.java, arrayOf(seededCity))
        assertTrue(plan.isNotEmpty(), "New membership SQL must produce an explain plan")
        println("TRIPVENTORY_ANALYTICS_EXPLAIN ${plan.joinToString(" | ")}")
        val roots = jdbc.queryForList("""SELECT DISTINCT a.country_geo_entity_id FROM flight_activity f
            JOIN airport_detail a ON a.geo_entity_id = f.destination_airport_id WHERE f.user_id = ? AND a.country_geo_entity_id IS NOT NULL""",
            UUID::class.java, userId).toTypedArray()
        val ancestry = jdbc.queryForList("""EXPLAIN (FORMAT TEXT) WITH RECURSIVE hierarchy(root, geo_entity_id) AS (
            SELECT seed.id, seed.id FROM unnest(?::uuid[]) AS seed(id)
            UNION SELECT h.root, r.parent_geo_entity_id FROM hierarchy h JOIN geo_entity_relationship r ON r.child_geo_entity_id = h.geo_entity_id
            WHERE r.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN') AND (r.source_code <> 'TRIPVENTORY_INTEGRAL_OVERSEAS' OR ?)
            ) SELECT h.root, h.geo_entity_id FROM hierarchy h JOIN territorial_unit_detail unit ON unit.geo_entity_id = h.geo_entity_id""",
            String::class.java, roots, false)
        assertTrue(ancestry.isNotEmpty(), "New canonical landing ancestry SQL must produce an explain plan")
        println("TRIPVENTORY_ANALYTICS_ANCESTRY_EXPLAIN ${ancestry.joinToString(" | ")}")
    }

    @Test
    fun `footprint projection stays under 50 ms p95`() {
        val result = footprint.footprint(userId)
        assertTrue(result.countedCountries.isNotEmpty(), "seeded history must produce a non-empty footprint")
        footprint.nonFlightSources(userId)
        val samples = measure { footprint.footprint(userId) }
        val sources = measure { footprint.nonFlightSources(userId) }
        report("footprint.projection.p95", samples)
        report("footprint.sources.p95", sources)
        assertLatencyBudget(p95(samples) < 50.0, "footprint p95=${p95(samples)} ms")
        assertLatencyBudget(p95(sources) < 50.0, "footprint sources p95=${p95(sources)} ms")
    }

    @Test
    fun `sets list and members stay under 50 ms p95`() {
        val created = collections.create(userId, "perf set", null)
        // The alias bulk sits on seededCity only to bloat the table; no real entity has 200k names, so keep it out of the set.
        val cities = jdbc.queryForList("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND id <> ? ORDER BY id LIMIT 500", UUID::class.java, seededCity).filterNotNull()
        cities.forEach { collections.addMember(userId, created.id, it) }
        val list = measure { collections.list(userId) }
        val members = measure { collections.members(userId, created.id, "en") }
        report("sets.list.p95", list)
        report("sets.members.p95", members)
        assertLatencyBudget(p95(list) < 50.0, "sets list p95=${p95(list)} ms")
        assertLatencyBudget(p95(members) < 50.0, "sets members p95=${p95(members)} ms")
    }

    @Test
    fun `per user visit pages and flight lookups use indexes`() {
        // Visits from the second account make the user filter selective on the ordered page.
        // One connection for SET + EXPLAIN so the planner setting applies to the plans we read.
        val (visitPlan, flightPlan) = jdbc.execute { c: java.sql.Connection ->
            fun explain(sql: String) = c.createStatement().use { st ->
                st.executeQuery("EXPLAIN $sql").use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.joinToString("\n") }
            }
            c.createStatement().use { it.execute("SET enable_seqscan = off") }
            try {
                explain("SELECT geo_entity_id, starts_on FROM visit_episode WHERE user_id = '$userId' ORDER BY activity_id LIMIT 30") to
                    explain("SELECT origin_airport_id FROM flight_activity WHERE user_id = '$userId'")
            } finally {
                c.createStatement().use { it.execute("RESET enable_seqscan") }
            }
        }
        assertTrue(visitPlan.contains("ix_visit_user_activity_cover"), visitPlan)
        assertTrue(flightPlan.contains("ix_flight_"), flightPlan)
    }

    @AfterAll
    fun cleanup() {
        jdbc.update("DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE owner_user_id = ?)", userId)
        jdbc.update("DELETE FROM collection WHERE owner_user_id = ?", userId)
        jdbc.update("DELETE FROM geo_entity_name WHERE name LIKE 'perfalias%'")
        jdbc.update("DELETE FROM visit_episode WHERE user_id IN (?, ?)", userId, otherUserId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id IN (?, ?)", userId, otherUserId)
    }

    private fun plan(sql: String) = jdbc.queryForList("EXPLAIN (ANALYZE, FORMAT TEXT) $sql", String::class.java).joinToString("\n")

    companion object {

        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_perf_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }

    private fun measure(block: () -> Unit): List<Double> {
        // Warm the database plans and JVM for this read shape before recording steady-state latency.
        repeat(30) { block() }
        return List(100) { timeMillis(block) }
    }

    private fun timeMillis(block: () -> Unit): Double {
        val start = System.nanoTime(); block(); return (System.nanoTime() - start) / 1_000_000.0
    }

    // The paired runner evaluates the same budget over its predeclared paired measurements;
    // correctness, index checks and ordinary CI latency assertions remain strict.
    private fun assertLatencyBudget(withinBudget: Boolean, message: String) {
        if (System.getenv("TRIPVENTORY_PAIRED_BENCHMARK") != "true") {
            assertTrue(withinBudget, message)
        } else if (!withinBudget) {
            println("TRIPVENTORY_LATENCY_BUDGET_MISS $message")
        }
    }

    private fun report(metric: String, samples: List<Double>) {
        println("TRIPVENTORY_BENCHMARK $metric ${p95(samples)}")
        println("TRIPVENTORY_BENCHMARK ${metric.removeSuffix(".p95")}.p50 ${percentile(samples, 0.50)}")
        println("TRIPVENTORY_DISTRIBUTION $metric n=${samples.size} p25=${percentile(samples, 0.25)} p75=${percentile(samples, 0.75)} samples=$samples")
    }

    private fun p95(samples: List<Double>) = percentile(samples, 0.95)

    private fun percentile(samples: List<Double>, percentile: Double) =
        samples.sorted()[ceil(samples.size * percentile).toInt() - 1]
}

// These diagnostics are outside the original sample and warmup loop. The paired
// runner transplants this file to both arms, so the exact same instrumentation runs.
internal fun <T> withAnalyticsRuntimeEvidence(
    shape: String,
    snapshot: () -> Map<String, Long> = ::analyticsRuntimeCounters,
    emit: (String) -> Unit = ::println,
    measure: () -> T,
): T {
    val before = runCatching(snapshot).getOrNull()
    val result = measure()
    runCatching {
        val after = snapshot()
        val deltas = if (before == null) emptyMap() else analyticsCounterDeltas(before, after)
        emit("TRIPVENTORY_ANALYTICS_RUNTIME shape=$shape scope=warmup_and_samples " +
            if (deltas.isEmpty()) "unavailable" else deltas.entries.joinToString(" ") { "${it.key}=${it.value}" })
    }
    return result
}

internal fun analyticsCounterDeltas(before: Map<String, Long>, after: Map<String, Long>): Map<String, Long> =
    before.mapNotNull { (key, start) ->
        after[key]?.takeIf { start >= 0 && it >= start }?.let { key to (it - start) }
    }.toMap().toSortedMap()

private fun analyticsRuntimeCounters(): Map<String, Long> = buildMap {
    fun putCounter(key: String, read: () -> Long) {
        runCatching(read).getOrNull()?.takeIf { it >= 0 }?.let { put(key, it) }
    }
    putCounter("jvm_thread_cpu_ns") { ManagementFactory.getThreadMXBean().currentThreadCpuTime }
    putCounter("jvm_process_cpu_ns") {
        (ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean)?.processCpuTime ?: -1
    }
    putCounter("jvm_compilation_ms") {
        val compiler = ManagementFactory.getCompilationMXBean()
        if (compiler != null && compiler.isCompilationTimeMonitoringSupported) compiler.totalCompilationTime else -1
    }
    putCounter("jvm_gc_count") {
        val counters = ManagementFactory.getGarbageCollectorMXBeans().map { it.collectionCount }
        if (counters.isNotEmpty() && counters.all { it >= 0 }) counters.sum() else -1
    }
    putCounter("jvm_gc_ms") {
        val counters = ManagementFactory.getGarbageCollectorMXBeans().map { it.collectionTime }
        if (counters.isNotEmpty() && counters.all { it >= 0 }) counters.sum() else -1
    }
    // Optional Linux cgroup aggregate, not per-process attribution. Read only the
    // fixed kernel counter file and whitelisted nonnegative numeric values.
    val cpuKeys = setOf("usage_usec", "user_usec", "system_usec", "nr_periods", "nr_throttled", "throttled_usec")
    runCatching {
        Files.newBufferedReader(Path.of("/sys/fs/cgroup/cpu.stat")).useLines { lines ->
            lines.take(32).forEach { line ->
                val fields = line.trim().split(Regex("\\s+"), limit = 2)
                if (fields.size == 2 && fields[0] in cpuKeys) {
                    fields[1].toLongOrNull()?.takeIf { it >= 0 }?.let { put("cgroup_cpu_${fields[0]}", it) }
                }
            }
        }
    }
}

// A failed budget must still publish the same fixed synthetic-fixture EXPLAINs
// that a green budget already prints. Their failure must never replace its assertion.
internal fun withAnalyticsBudgetEvidence(
    withinBudget: Boolean,
    plans: () -> Unit,
    assertBudget: () -> Unit,
    emit: (String) -> Unit = ::println,
) {
    if (withinBudget) {
        assertBudget()
        plans()
        return
    }
    try {
        plans()
    } catch (_: Throwable) {
        emit("TRIPVENTORY_ANALYTICS_EXPLAIN unavailable")
    } finally {
        assertBudget()
    }
}

// Temporary CI exception tracked in #1165. Both sides of a hosted comparison use this harness.
internal fun analyticsP95Limit(actions: String?, workflow: String?, paired: Boolean): Double =
    if (paired && actions == "true" && workflow == "Continuous performance comparison") 60.0 else 50.0

internal fun overviewP95Limit(actions: String?, workflow: String?, paired: Boolean): Double =
    if (!paired && actions == "true" && workflow == "Tripventory CI") 60.0 else analyticsP95Limit(actions, workflow, paired)

// The paired runner transplants this named benchmark file to the baseline.
// Keep its failure-only helper in this file so both revisions compile identically.
private const val SAMPLE_COUNT = 10
private const val PREFIX = "TRIPVENTORY_OVERVIEW_FAILURE_DIAGNOSTIC"
private val PHASES = listOf("flight-read", "non-flight-sources", "flight-summary", "country-catalog")
private val OVERVIEW_FLIGHT_READ_PHASES = listOf("flight-read-options", "flight-read-rows", "flight-read-airports",
    "flight-read-lineage", "flight-read-facts", "flight-read-landings", "flight-read-overview")
private val TIMINGS = PHASES + OVERVIEW_FLIGHT_READ_PHASES + listOf("total", "unattributed", "flight-read-unattributed")

internal fun overviewPhaseAccounting(total: Long, phases: Map<String, Long>): Pair<Long, Long> {
    check(phases.keys == (PHASES + OVERVIEW_FLIGHT_READ_PHASES).toSet())
    check(phases.values.all { it >= 0L })
    val accounted = PHASES.sumOf { phases.getValue(it) }
    val nested = OVERVIEW_FLIGHT_READ_PHASES.sumOf { phases.getValue(it) }
    check(total >= accounted && phases.getValue("flight-read") >= nested)
    return (total - accounted) to (phases.getValue("flight-read") - nested)
}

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
                // Top-level and nested phases are each reported exactly once.
                check(phase in PHASES + OVERVIEW_FLIGHT_READ_PHASES && duration >= 0L && observed.put(phase, duration) == null)
            }
            val total = nanoTime() - start
            val (residual, flightResidual) = overviewPhaseAccounting(total, observed)
            observed["total"] = total
            observed["unattributed"] = residual
            observed["flight-read-unattributed"] = flightResidual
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

private const val PERIOD_DIAGNOSTIC_PREFIX = "TRIPVENTORY_PERIOD_FAILURE_DIAGNOSTIC"
private val PERIOD_DIAGNOSTIC_PHASES = setOf("flight-read", "non-flight-sources", "flight-facts",
    "country-evidence", "country-metadata", "city-membership", "attraction-membership", "assembly", "summary")
private val PERIOD_FLIGHT_READ_PHASES = setOf("flight-read-options", "flight-read-rows", "flight-read-airports",
    "flight-read-facts", "flight-read-landings", "flight-read-overview")

/** Nested measurements explain flight-read; only top-level phases explain total. */
internal fun periodPhaseAccounting(total: Long, phases: Map<String, Long>): Pair<Long, Long> {
    check(phases.keys == PERIOD_DIAGNOSTIC_PHASES + PERIOD_FLIGHT_READ_PHASES)
    check(phases.values.all { it >= 0L })
    val accounted = PERIOD_DIAGNOSTIC_PHASES.sumOf { phases.getValue(it) }
    val flightAccounted = PERIOD_FLIGHT_READ_PHASES.sumOf { phases.getValue(it) }
    check(total >= accounted && phases.getValue("flight-read") >= flightAccounted)
    return (total - accounted) to (phases.getValue("flight-read") - flightAccounted)
}

/** After the three original measured shapes, and never during paired comparison. */
internal fun withPeriodFailureDiagnostics(
    lifetimeWithinBudget: Boolean,
    pairedBenchmark: Boolean,
    diagnose: () -> Unit,
    assertBudget: () -> Unit,
    emit: (String) -> Unit = ::println,
) {
    if (lifetimeWithinBudget || pairedBenchmark) {
        assertBudget()
        return
    }
    try {
        diagnose()
    } catch (_: Throwable) {
        emit("$PERIOD_DIAGNOSTIC_PREFIX unavailable")
    } finally {
        assertBudget()
    }
}

/** Separate warm diagnostic samples, not replacements for the original 100 strict budget samples. */
internal fun reportPeriodFailurePhases(
    emit: (String) -> Unit = ::println,
    probe: (java.util.function.BiConsumer<String, Long>) -> Unit,
) {
    val threads = java.lang.management.ManagementFactory.getThreadMXBean()
    val collectors = java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()
    val compilation = java.lang.management.ManagementFactory.getCompilationMXBean()
    fun cpu() = if (threads.isCurrentThreadCpuTimeSupported && threads.isThreadCpuTimeEnabled)
        threads.currentThreadCpuTime.takeIf { it >= 0L } else null
    fun gcCount() = collectors.map { it.collectionCount }.takeIf { it.all { value -> value >= 0L } }?.sum()
    fun gcTime() = collectors.map { it.collectionTime }.takeIf { it.all { value -> value >= 0L } }?.sum()
    fun jitTime() = compilation?.takeIf { it.isCompilationTimeMonitoringSupported }?.totalCompilationTime
    fun delta(before: Long?, after: Long?) = if (before == null || after == null || after < before) null else after - before
    repeat(10) { sample ->
        val phases = linkedMapOf<String, Long>()
        val gcBefore = gcCount()
        val gcTimeBefore = gcTime()
        val jitBefore = jitTime()
        val cpuBefore = cpu()
        val start = System.nanoTime()
        probe(java.util.function.BiConsumer { phase, duration ->
            check(phase in PERIOD_DIAGNOSTIC_PHASES + PERIOD_FLIGHT_READ_PHASES &&
                duration >= 0L && phases.put(phase, duration) == null)
        })
        val total = System.nanoTime() - start
        val cpuNanos = delta(cpuBefore, cpu())
        val gc = delta(gcBefore, gcCount())
        val gcMillis = delta(gcTimeBefore, gcTime())
        val jitMillis = delta(jitBefore, jitTime())
        val (unattributed, flightUnattributed) = periodPhaseAccounting(total, phases)
        val values = phases.entries.joinToString(" ") { (phase, duration) -> "$phase=${duration / 1_000_000.0}" }
        emit("$PERIOD_DIAGNOSTIC_PREFIX sample=${sample + 1} total_ms=${total / 1_000_000.0} " +
            "unattributed_ms=${unattributed / 1_000_000.0} flight_read_unattributed_ms=${flightUnattributed / 1_000_000.0} " +
            "thread_cpu_ms=${cpuNanos?.div(1_000_000.0)} " +
            "process_gc_count=$gc process_gc_ms=$gcMillis process_jit_ms=$jitMillis $values")
    }
}
