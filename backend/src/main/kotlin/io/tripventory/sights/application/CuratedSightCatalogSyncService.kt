package io.tripventory.sights.application

import io.tripventory.geography.application.PlaceSnapshotService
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
    @Autowired(required = false)
    private val placeSnapshots: PlaceSnapshotService? = null
) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        syncCatalog()
    }

    @Transactional
    fun syncCatalog() {
        val catalogs = loader.catalogs
        catalogs.forEach(repository::syncCatalog)
        val allEntries = catalogs.flatMap { it.entries }.distinctBy { it.slug }
        repository.reconcileCountryRelationships(allEntries)
        placeSnapshots?.invalidate()
    }

    @Transactional
    fun reconcileCountryRelationships() {
        repository.reconcileCountryRelationships(loader.catalogs.flatMap { it.entries }.distinctBy { it.slug })
        placeSnapshots?.invalidate()
    }
}
