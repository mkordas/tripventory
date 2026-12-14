package io.tripventory.geography.unesco

import io.tripventory.shared.explore.UnescoKind
import java.util.UUID

/** An edition must contain one active canonical entity per official reference, with matching external identity. */
internal data class UnescoEditionMember(
    val id: UUID,
    val ref: String?,
    val externalRef: String?,
    val activeAttraction: Boolean,
    val aliasConflict: Boolean
)

internal fun validateUnescoEdition(
    members: List<UnescoEditionMember>,
    expected: Map<String, UnescoKind>
): Map<UUID, UnescoKind>? {
    if (expected.isEmpty() || members.size != expected.size) return null
    if (members.any { !it.activeAttraction || it.aliasConflict || it.ref != it.externalRef }) return null
    if (members.map { it.ref }.toSet() != expected.keys || members.map { it.id }.toSet().size != members.size) return null
    return members.associate { it.id to expected.getValue(requireNotNull(it.ref)) }
}
