package io.tripventory.geography.application

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class VisitProfileConfiguration {
    @Bean
    fun visitProfileCatalogLoader(): VisitProfileCatalogLoader = VisitProfileCatalogLoader()
}