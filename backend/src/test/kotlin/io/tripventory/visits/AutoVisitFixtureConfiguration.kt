package io.tripventory.visits

import io.tripventory.geography.application.VisitProfileCatalogLoader
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary

@TestConfiguration
class AutoVisitFixtureConfiguration {
    @Bean
    @Primary
    fun autoVisitProfileCatalog(): VisitProfileCatalogLoader =
        VisitProfileCatalogLoader("autovisit-fixture/catalogue")
}