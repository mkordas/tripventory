package io.tripventory.sights.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Publishes subattractions after both curated and UNESCO imports; reuse the actual canonical property owner. */
@Service
@Order(21)
class AttractionAchievementCatalogSyncService(
    private val loader: AttractionAchievementCatalogLoader,
    private val repository: AttractionAchievementRepository,
    private val jdbc: JdbcTemplate,
) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) = sync()

    @Transactional
    fun sync() {
        val parents = jdbc.query(
            """SELECT external_id, geo_entity_id FROM geo_entity_external_id WHERE source_code = ?""".trimIndent(),
            { rs, _ -> rs.getString(1) to rs.getObject(2, UUID::class.java) }, UnescoCatalogLoader.SOURCE_CODE,
        ).toMap()
        repository.syncCatalog(loader.load(parents))
    }
}
