package io.tripventory.sights.application

import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.geography.unesco.UnescoCatalogImporter
import io.tripventory.geography.unesco.UnescoWorldSetSync
import io.tripventory.explore.application.ApprovedSightScoreSeedRunner
import io.tripventory.explore.application.ApprovedSightScoreSeeds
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
    private val unescoImporter: UnescoCatalogImporter,
    private val unescoSets: UnescoWorldSetSync,
    private val achievementSync: AttractionAchievementCatalogSyncService,
    private val scoreSeeds: ApprovedSightScoreSeedRunner,
    @Autowired(required = false)
    private val placeSnapshots: PlaceSnapshotService? = null
) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        syncCatalog()
    }

    @Transactional
    fun syncCatalog() {
        val cutover = replacedPlaces.prepare()
        val catalogs = loader.catalogs
        catalogs.forEach(repository::syncCatalog)
        repository.syncStandaloneSights(loader.standaloneEntries)
        repository.reconcileCountryRelationships(loader.allEntries)
        if (cutover != null) {
            // First cutover is atomic with all catalogue publication, including the
            // ordinary later runners' idempotent work. Any failure rolls back the epoch.
            unescoImporter.importCatalog()
            achievementSync.sync()
            unescoSets.sync()
            scoreSeeds.publish(ApprovedSightScoreSeeds.entries, reconcileSnapshot = true)
            replacedPlaces.complete(cutover)
        }
        placeSnapshots?.invalidate()
    }

    @Transactional
    fun reconcileCountryRelationships() {
        repository.reconcileCountryRelationships(loader.allEntries)
        placeSnapshots?.invalidate()
    }
}
