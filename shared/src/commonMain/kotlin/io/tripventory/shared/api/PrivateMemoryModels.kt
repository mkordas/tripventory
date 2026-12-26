package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** A list entry belongs to the owner's named list. An absent list name denotes a standalone note. */
@Serializable
data class PrivateMemoryContentDto(
    val text: String,
    val listName: String? = null,
    val precision: String = "UNKNOWN",
    val startsOn: String? = null,
    val endsOn: String? = null
) {
    override fun toString() = "PrivateMemoryContentDto(redacted)"
}

@Serializable
data class SavePrivateMemoryDto(
    val expectedVersion: Long,
    val content: PrivateMemoryContentDto,
    val unlockOn: String? = null,
    val unlockZone: String? = null
) {
    override fun toString() = "SavePrivateMemoryDto(redacted)"
}

/** Sealed entries have no content, including the list name and remembered dates. */
@Serializable
data class PrivateMemoryDto(
    val id: String,
    val version: Long,
    val locked: Boolean,
    val content: PrivateMemoryContentDto? = null,
    val unlockOn: String? = null,
    val unlockZone: String? = null,
    val unlockAt: String? = null
) {
    override fun toString() = "PrivateMemoryDto(redacted)"
}

@Serializable
data class PrivateMemoriesDto(val userId: String, val entries: List<PrivateMemoryDto>) {
    override fun toString() = "PrivateMemoriesDto(redacted)"
}
