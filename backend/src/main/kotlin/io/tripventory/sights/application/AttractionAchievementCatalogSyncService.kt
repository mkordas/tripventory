package io.tripventory.sights.application

import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Publishes the approved achievement catalogue after the curated attractions it hangs on exist. */
@Service
@Order(11)
class AttractionAchievementCatalogSyncService(
    private val loader: AttractionAchievementCatalogLoader,
    private val repository: AttractionAchievementRepository,
) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) = sync()

    @Transactional
    fun sync() = repository.syncCatalog(loader.definitions)
}
