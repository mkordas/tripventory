package io.tripventory.sights.application

import io.tripventory.shared.catalog.TopSightsCatalog
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
@Order(10)
class CuratedSightCatalogSyncService(
    private val repository: SightCatalogRepository
) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        syncCatalog()
    }

    @Transactional
    fun syncCatalog() {
        repository.syncCatalog(
            collectionId = UUID.fromString(TopSightsCatalog.COLLECTION_ID),
            collectionCode = TopSightsCatalog.COLLECTION_CODE,
            entries = TopSightsCatalog.entries
        )
    }

    @Transactional
    fun reconcileCountryRelationships() {
        repository.reconcileCountryRelationships(TopSightsCatalog.entries)
    }
}
