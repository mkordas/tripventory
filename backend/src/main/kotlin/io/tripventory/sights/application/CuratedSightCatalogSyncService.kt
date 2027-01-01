package io.tripventory.sights.application

import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.sights.infrastructure.jdbc.JdbcReplacedPlaceMerge
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@Order(10)
class CuratedSightCatalogSyncService(
    private val loader: CuratedSightCatalogLoader,
    private val repository: SightCatalogRepository,
    private val replacedPlaces: JdbcReplacedPlaceMerge,
    @Autowired(required = false)
    private val placeSnapshots: PlaceSnapshotService? = null
) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        syncCatalog()
    }

    @Transactional
    fun syncCatalog() {
        replacedPlaces.mergeAll()
        val catalogs = loader.catalogs
        catalogs.forEach(repository::syncCatalog)
        repository.syncStandaloneSights(loader.standaloneEntries)
        repository.reconcileCountryRelationships(loader.allEntries)
        placeSnapshots?.invalidate()
    }

    @Transactional
    fun reconcileCountryRelationships() {
        repository.reconcileCountryRelationships(loader.allEntries)
        placeSnapshots?.invalidate()
    }
}
