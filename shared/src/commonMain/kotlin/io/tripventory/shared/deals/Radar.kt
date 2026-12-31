package io.tripventory.shared.deals

import kotlinx.serialization.Serializable

@Serializable
data class Limit(val ow: Long, val rt: Long)

@Serializable
data class RadarPolicy(
    val version: Int,
    val limits: Map<String, Limit>,
    val paused: Boolean = true,
    val cap: Int = 1000,
    val verification: Int = 132,
    val observeOnly: Boolean = true,
    val disabled: Set<String> = emptySet(),
)

@Serializable
data class RadarRow(
    val id: String, val origin: String, val destination: String, val date: String, val back: String?,
    val region: String, val fare: String, val minor: Long, val currency: String,
    val observed: String, val expires: String, val source: String, val state: String,
    val revision: Int, val match: Boolean,
    val reason: String = "", val history: List<String> = emptyList(),
)

@Serializable
data class RadarPage(
    val policy: RadarPolicy, val rows: List<RadarRow>, val next: Boolean,
    val prompt: String, val used: Int?, val reserved: Int?, val reset: String?,
    val sources: List<String>, val versions: List<Int>, val affected: Int = 0,
    val hints: List<RadarHint> = emptyList(), val remaining: Int? = null,
    val sample: Int = 0, val diagnostics: List<String> = emptyList(), val test: Boolean = false,
)

@Serializable
data class RadarHint(
    val origin: String, val target: String, val provider: String, val date: String?,
    val currency: String, val minor: Long, val club: Boolean, val expires: String, val reason: String = "",
)

@Serializable
data class RadarCommand(
    val action: String = "READ", val offset: Int = 0, val query: String = "",
    val policy: RadarPolicy? = null, val id: String? = null, val revision: Int? = null,
    val restore: Int? = null, val source: String? = null, val state: String? = null,
    val maxMinor: Long? = null, val days: Int? = null,
)
