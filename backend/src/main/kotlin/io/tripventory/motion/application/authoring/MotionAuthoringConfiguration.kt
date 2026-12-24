package io.tripventory.motion.application.authoring

import io.tripventory.motion.application.catalogue.MotionCatalogueFactResolver
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration
@EnableConfigurationProperties(MotionProductOwnerProperties::class)
class MotionAuthoringConfiguration {
    @Bean
    fun motionProductOwnerAuthorizer(properties: MotionProductOwnerProperties): MotionProductOwnerAuthorizer =
        MotionProductOwnerAuthorizer(properties)

    @Bean
    @ConditionalOnMissingBean
    fun approvedClaimRegistry(): ApprovedClaimRegistry = ApprovedClaimRegistry { emptySet() }

    @Bean
    @ConditionalOnMissingBean
    fun approvedAssetRegistry(): ApprovedAssetRegistry = ApprovedAssetRegistry { emptyMap() }

    @Bean
    @ConditionalOnMissingBean
    fun motionAuthoringDraftStore(): MotionAuthoringDraftStore = InMemoryMotionAuthoringDraftStore()

    @Bean
    fun motionExternalAuthoringService(
        ownerAuthorizer: MotionProductOwnerAuthorizer,
        factResolver: MotionCatalogueFactResolver,
        approvedClaims: ApprovedClaimRegistry,
        approvedAssets: ApprovedAssetRegistry,
        draftStore: MotionAuthoringDraftStore,
        clock: Clock,
    ): MotionExternalAuthoringService = MotionExternalAuthoringService(
        ownerAuthorizer = ownerAuthorizer,
        factResolver = factResolver,
        approvedClaims = approvedClaims,
        approvedAssets = approvedAssets,
        draftStore = draftStore,
        clock = clock,
    )
}
