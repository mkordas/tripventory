package io.tripventory.compose.autopilot

import kotlinx.serialization.Serializable

/** Platform-owned Live Activity / rich ongoing recording notification snapshot (AP16). */
@Serializable
data class LiveActivitySnapshot(
    val sessionId: String,
    val title: String,
    val dayNumber: Int,
    val elapsedMinutes: Long,
    val distanceKm: Double,
    val discoveryCount: Int,
    val lastPlaceName: String? = null,
    val lastPlaceScore: Double? = null,
    val paused: Boolean = false,
    val offline: Boolean = false,
    val lockScreenPrivate: Boolean = true
)

expect object LiveActivityBridge {
    val isSupported: Boolean
    fun update(snapshot: LiveActivitySnapshot)
    fun end()
}
