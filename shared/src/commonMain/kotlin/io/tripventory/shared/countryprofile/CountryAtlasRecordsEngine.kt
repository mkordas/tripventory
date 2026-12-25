package io.tripventory.shared.countryprofile

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

data class AtlasRankResult(
    val entityKey: String,
    val value: Double,
    /** Competition rank (1, 2, 2, 4), largest first. */
    val rank: Int,
    /** Competition reverse rank (1, 2, 2, 4), smallest first. */
    val reverseRank: Int,
    val totalWithData: Int,
    val percentile: Double,
)

/**
 * Deterministic competition-ranking (1, 2, 2, 4) and geodesic helper engine for the Country Atlas.
 * Never ranks unknown values, distinguishes real zero, and computes direct reverse ranks.
 */
object CountryAtlasRecordsEngine {
    private const val EARTH_RADIUS_KM = 6371.0088

    /** Ranks unrounded comparable values with standard competition ties (1, 2, 2, 4). */
    fun rankMetric(valuesByKey: Map<String, Double?>): Map<String, AtlasRankResult> {
        val valid = valuesByKey.entries
            .mapNotNull { (k, v) -> if (v != null && v.isFinite()) k to v else null }
        val total = valid.size
        if (total == 0) return emptyMap()

        val desc = valid.sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
        val asc = valid.sortedWith(compareBy<Pair<String, Double>> { it.second }.thenBy { it.first })

        val descRanks = HashMap<String, Int>(total)
        var prevVal = Double.NaN
        var prevRank = 0
        for ((idx, pair) in desc.withIndex()) {
            val rank = if (idx > 0 && pair.second == prevVal) prevRank else idx + 1
            descRanks[pair.first] = rank
            prevVal = pair.second
            prevRank = rank
        }

        val ascRanks = HashMap<String, Int>(total)
        prevVal = Double.NaN
        prevRank = 0
        for ((idx, pair) in asc.withIndex()) {
            val rank = if (idx > 0 && pair.second == prevVal) prevRank else idx + 1
            ascRanks[pair.first] = rank
            prevVal = pair.second
            prevRank = rank
        }

        return valid.associate { (key, value) ->
            val r = descRanks[key] ?: total
            val rr = ascRanks[key] ?: total
            val pct = if (total == 1) 100.0 else ((total - r).toDouble() / (total - 1).toDouble()) * 100.0
            key to AtlasRankResult(
                entityKey = key,
                value = value,
                rank = r,
                reverseRank = rr,
                totalWithData = total,
                percentile = round(pct * 10.0) / 10.0,
            )
        }
    }

    /** Selects up to [limit] diverse superlatives favoring exceptional ranks at either end. */
    fun selectSuperlatives(indicators: List<AtlasIndicatorRowDto>, limit: Int = 3): List<AtlasIndicatorRowDto> {
        val ranked = indicators.filter {
            it.worldRank != null && it.worldReverseRank != null && (it.worldTotalWithData ?: 0) >= 10 &&
                it.state != FactState.UNKNOWN && it.state != FactState.OUTDATED
        }
        val scored = ranked.mapNotNull { row ->
            val high = row.worldRank ?: return@mapNotNull null
            val low = row.worldReverseRank ?: return@mapNotNull null
            val bestEdge = minOf(high, low)
            val exceptional = bestEdge <= 10 || (row.percentile ?: 50.0) >= 92.0 || (row.percentile ?: 50.0) <= 8.0
            if (!exceptional) null else row to bestEdge
        }.sortedWith(compareBy<Pair<AtlasIndicatorRowDto, Int>> { it.second }.thenBy { it.first.metricKey })

        val picked = mutableListOf<AtlasIndicatorRowDto>()
        val usedGroups = mutableSetOf<String>()
        for ((row, _) in scored) {
            val group = metricGroup(row.metricKey)
            if (group in usedGroups) continue
            usedGroups += group
            picked += row
            if (picked.size >= limit) break
        }
        return picked
    }

    /** Computes great-circle distance in km between two WGS84 coordinates. */
    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = (lat2 - lat1) * PI / 180.0
        val dLon = (lon2 - lon1) * PI / 180.0
        val a = sin(dLat / 2.0) * sin(dLat / 2.0) +
            cos(lat1 * PI / 180.0) * cos(lat2 * PI / 180.0) *
            sin(dLon / 2.0) * sin(dLon / 2.0)
        return 2.0 * EARTH_RADIUS_KM * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** Computes antipode coordinates for a selected point on Earth. */
    fun antipode(lat: Double, lon: Double): Pair<Double, Double> {
        val aLat = -lat
        val rawLon = if (lon > 0) lon - 180.0 else lon + 180.0
        val aLon = when {
            rawLon > 180.0 -> rawLon - 360.0
            rawLon < -180.0 -> rawLon + 360.0
            else -> rawLon
        }
        return aLat to aLon
    }

    /** Computes intermediate great-circle arc points for map overlays. */
    fun greatCircleArc(lat1: Double, lon1: Double, lat2: Double, lon2: Double, steps: Int = 24): List<Pair<Double, Double>> {
        val phi1 = lat1 * PI / 180.0
        val lam1 = lon1 * PI / 180.0
        val phi2 = lat2 * PI / 180.0
        val lam2 = lon2 * PI / 180.0
        val d = haversineKm(lat1, lon1, lat2, lon2) / EARTH_RADIUS_KM
        if (d < 1e-6 || steps < 2) return listOf(lat1 to lon1, lat2 to lon2)
        val sinD = sin(d)
        return (0..steps).map { i ->
            val f = i.toDouble() / steps.toDouble()
            val a = sin((1.0 - f) * d) / sinD
            val b = sin(f * d) / sinD
            val x = a * cos(phi1) * cos(lam1) + b * cos(phi2) * cos(lam2)
            val y = a * cos(phi1) * sin(lam1) + b * cos(phi2) * sin(lam2)
            val z = a * sin(phi1) + b * sin(phi2)
            val lat = atan2(z, sqrt(x * x + y * y)) * 180.0 / PI
            val lon = atan2(y, x) * 180.0 / PI
            lat to lon
        }
    }

    private fun metricGroup(key: String): String = when (key) {
        "area_total_km2", "area_land_km2", "area_water_km2" -> "area"
        "population", "density_per_km2", "urbanization_pct" -> "pop"
        "highest_point_m", "lowest_point_m", "mean_altitude_m", "relief_m" -> "elevation"
        "coastline_km" -> "coast"
        "annual_visitors", "tourism_intensity" -> "tourism"
        else -> key
    }
}
