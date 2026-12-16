package io.tripventory.collections.application

import java.util.Base64
import java.util.UUID

/** Members filter for a set page (TV-327). Paging is used only when a filter is supplied. */
enum class MemberFilter {
    COLLECTED, MISSING, ALL;

    companion object {
        fun parse(raw: String?): MemberFilter {
            require(raw != null) { "filter is required for paged members" }
            return entries.firstOrNull { it.name == raw.trim().uppercase() }
                ?: throw IllegalArgumentException("filter must be COLLECTED, MISSING or ALL")
        }
    }
}

data class CollectionMemberPage(
    val items: List<CollectionMemberSummary>,
    val nextCursor: String?,
    /** `collection.row_version` at read time; a cursor from another edition is rejected. */
    val editionToken: Long
)

internal data class PageRow(val canonicalName: String, val member: CollectionMemberSummary)

/**
 * Opaque keyset cursor: base64url of `filter|editionToken|canonicalName|geoEntityId`. The name is the
 * last field so a name containing the separator still round-trips (split with a limit).
 */
internal data class PageCursorPosition(val canonicalName: String, val geoEntityId: UUID)

internal object PageCursor {
    private const val SEPARATOR = "|"
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    private fun filterToken(filter: MemberFilter, searchScope: String): String =
        if (searchScope.isEmpty()) filter.name else filter.name + ":" +
            encoder.encodeToString(searchScope.toByteArray(Charsets.UTF_8))

    fun encode(filter: MemberFilter, editionToken: Long, canonicalName: String, geoEntityId: UUID, searchScope: String = ""): String =
        encoder.encodeToString(listOf(filterToken(filter, searchScope), editionToken.toString(), geoEntityId.toString(), canonicalName)
            .joinToString(SEPARATOR).toByteArray(Charsets.UTF_8))

    fun decode(cursor: String, filter: MemberFilter, editionToken: Long, searchScope: String = ""): PageCursorPosition {
        val parts = try {
            String(decoder.decode(cursor), Charsets.UTF_8).split(SEPARATOR, limit = 4)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("cursor is invalid")
        }
        if (parts.size != 4) throw IllegalArgumentException("cursor is invalid")
        if (parts[0] != filterToken(filter, searchScope)) throw IllegalArgumentException("cursor does not match the requested filter or search")
        if (parts[1] != editionToken.toString()) throw IllegalArgumentException("cursor is stale: the collection changed, restart from the first page")
        val id = try { UUID.fromString(parts[2]) } catch (error: IllegalArgumentException) { throw IllegalArgumentException("cursor is invalid") }
        return PageCursorPosition(parts[3], id)
    }
}
