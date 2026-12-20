package io.tripventory.geography.application

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class VisitProfileConfiguration {
    @Bean
    fun visitProfileCatalogLoader(
        @Value("\${tripventory.visit-profiles.root:catalogue}") root: String,
    ): VisitProfileCatalogLoader = VisitProfileCatalogLoader(root)
}