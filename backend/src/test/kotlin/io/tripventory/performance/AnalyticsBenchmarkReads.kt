package io.tripventory.performance

import io.tripventory.dashboard.application.TravelAnalyticsService
import io.tripventory.dashboard.infrastructure.jdbc.AnalyticsCatalog
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.AnalyticsItemKind
import io.tripventory.shared.domain.analytics.AnalyticsStatus
import org.springframework.context.ApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID
import kotlin.test.assertEquals

/** Typed candidate reads live outside the harness overlaid onto the pre-analytics baseline. */
class AnalyticsBenchmarkReads : java.util.function.BiFunction<ApplicationContext, Pair<UUID, UUID>, Map<String, () -> Unit>> {
    override fun apply(context: ApplicationContext, ids: Pair<UUID, UUID>): Map<String, () -> Unit> {
        val (userId, seededCity) = ids
        val jdbc = context.getBean(JdbcTemplate::class.java)
        val analytics = context.getBean(TravelAnalyticsService::class.java)
        val today = kotlinx.datetime.LocalDate(2025, 1, 1)
        val lifetime = AnalyticsPeriod.Lifetime
        val summary = analytics.summary(userId, lifetime, false, today)
        assertEquals(3000, summary.byYear.sumOf { it.flights })
        fun explain(name: String, sql: String, vararg args: Any) {
            val plan = jdbc.queryForList("EXPLAIN (ANALYZE, FORMAT TEXT) $sql", String::class.java, *args)
            println("Analytics $name EXPLAIN: " + plan.joinToString("\n"))
        }
        val country = jdbc.queryForObject("SELECT geo_entity_id FROM territorial_unit_detail LIMIT 1", UUID::class.java)!!
        explain("memberships", AnalyticsCatalog.MEMBERSHIPS, arrayOf(seededCity))
        explain("cities", AnalyticsCatalog.CITIES, arrayOf(seededCity))
        explain("units", AnalyticsCatalog.UNIT_PATHS, arrayOf(country), false)
        explain("preferences", AnalyticsCatalog.PREFERENCES, userId, userId)
        return mapOf<String, () -> Unit>(
            "lifetime" to { analytics.summary(userId, lifetime, false, today) },
            "year" to { analytics.summary(userId, AnalyticsPeriod.Year(2003), true, today) },
            "items" to { analytics.items(userId, lifetime, AnalyticsItemKind.FLIGHT, AnalyticsStatus.ALL, null, 30, "en") },
        )
    }
}
