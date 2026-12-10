package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Local development build & live-reload status exposed only in the `local` backend profile. */
@Serializable
data class DevStatusDto(
    val branch: String,
    val revision: String,
    val dirty: Boolean = false,
    val status: DevReloadState = DevReloadState.READY,
    val buildId: String = "",
    val liveReloadEnabled: Boolean = false,
    val message: String? = null,
    val updatedAt: String? = null
)

@Serializable
enum class DevReloadState {
    READY,
    REBUILDING,
    ERROR
}
