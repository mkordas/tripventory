package io.tripventory.aviation.infrastructure.demo

import io.tripventory.aviation.application.LiveFlightTrackingProvider
import io.tripventory.aviation.application.NoOpLiveFlightTrackingProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.scheduling.annotation.EnableScheduling
import java.time.Clock

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Profile("!geonames-import")
class LiveFlightTrackingFallbackConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "tripventory.flight.aerodatabox", name = ["enabled"], havingValue = "false", matchIfMissing = true)
    @ConditionalOnProperty(prefix = "tripventory.flight.wingbits", name = ["enabled"], havingValue = "false", matchIfMissing = true)
    @ConditionalOnProperty(prefix = "tripventory.local.demo-data", name = ["enabled"], havingValue = "true")
    fun demoLiveFlightTrackingProvider(clock: Clock): LiveFlightTrackingProvider =
        DemoLiveFlightTrackingProvider(clock)

    @Bean
    @ConditionalOnProperty(prefix = "tripventory.flight.aerodatabox", name = ["enabled"], havingValue = "false", matchIfMissing = true)
    @ConditionalOnProperty(prefix = "tripventory.flight.wingbits", name = ["enabled"], havingValue = "false", matchIfMissing = true)
    @ConditionalOnProperty(prefix = "tripventory.local.demo-data", name = ["enabled"], havingValue = "false", matchIfMissing = true)
    fun noOpLiveFlightTrackingProvider(): LiveFlightTrackingProvider =
        NoOpLiveFlightTrackingProvider()
}

/** Catalogue jobs start the journey service, but must never activate a tracking provider. */
@Configuration(proxyBeanMethods = false)
@Profile("geonames-import")
class CatalogueImportTrackingConfiguration {
    @Bean
    fun catalogueImportTrackingProvider(): LiveFlightTrackingProvider = NoOpLiveFlightTrackingProvider()
}
