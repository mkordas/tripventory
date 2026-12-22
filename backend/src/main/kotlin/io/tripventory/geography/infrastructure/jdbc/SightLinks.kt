package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.springframework.core.io.ClassPathResource
import java.util.UUID

internal enum class SightLinkKind { PART, PARENT, RELATED }

/** Editorial links are bidirectional for discovery only. No geo_entity_relationship rows are written. */
internal object SightLinks {
    val byId: Map<UUID, Map<UUID, SightLinkKind>> by lazy {
        val rows = ClassPathResource("catalogue/sight-links.tsv").inputStream
            .bufferedReader(Charsets.UTF_8).use { it.readLines() }
        require(rows.first() == "from_slug\trelation\tto_slug")
        val links = mutableMapOf<UUID, MutableMap<UUID, SightLinkKind>>()
        fun id(slug: String) = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:$slug")
        fun add(from: UUID, to: UUID, kind: SightLinkKind) {
            require(from != to && links.getOrPut(from) { linkedMapOf() }.put(to, kind) == null) {
                "Invalid or duplicate sight link: $from / $to"
            }
        }
        rows.drop(1).forEach { line ->
            val cells = line.split('\t')
            require(cells.size == 3 && cells[1] in setOf("PART", "RELATED")) { "Bad sight link: $line" }
            val (from, relation, to) = cells
            add(id(from), id(to), SightLinkKind.valueOf(relation))
            add(id(to), id(from), if (relation == "PART") SightLinkKind.PARENT else SightLinkKind.RELATED)
        }
        links
    }

    /** Optional map-cell priority rules: leader slug leads before_slug when both fall in one cell. */
    val mapPriorities: Map<UUID, UUID> by lazy {
        val rows = ClassPathResource("catalogue/sight-map-priority.tsv").inputStream
            .bufferedReader(Charsets.UTF_8).use { it.readLines() }
        parseMapPriorities(rows)
    }

    fun parseMapPriorities(rows: List<String>): Map<UUID, UUID> {
        require(rows.firstOrNull() == "leader_slug\tbefore_slug") { "Bad sight map priority header" }
        val result = linkedMapOf<UUID, UUID>()
        rows.drop(1).filter { it.isNotBlank() }.forEach { line ->
            val cells = line.split('\t')
            require(cells.size == 2 && cells[0].isNotBlank() && cells[1].isNotBlank()) { "Bad sight map priority: $line" }
            val leader = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:${cells[0]}")
            val before = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:${cells[1]}")
            require(leader != before && result.put(leader, before) == null) {
                "Invalid or duplicate sight map priority: ${cells[0]} / ${cells[1]}"
            }
        }
        return result
    }
}

