package io.tripventory.aviation.infrastructure.demo

import io.tripventory.aviation.application.LiveFlightTrackingProvider
import io.tripventory.aviation.application.NoOpLiveFlightTrackingProvider
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.core.env.MapPropertySource
import kotlin.test.assertFalse
import kotlin.test.assertIs

class LiveFlightTrackingFallbackConfigurationTest {
    @Test
    fun catalogueImportAlwaysHasOneDisabledProvider() {
        for (enabled in listOf(false, true)) {
            AnnotationConfigApplicationContext().use { context ->
                context.environment.setActiveProfiles("geonames-import")
                context.environment.propertySources.addFirst(
                    MapPropertySource(
                        "tracking",
                        mapOf<String, Any>(
                            "tripventory.flight.aerodatabox.enabled" to enabled,
                            "tripventory.flight.wingbits.enabled" to enabled,
                            "tripventory.local.demo-data.enabled" to enabled
                        )
                    )
                )
                context.register(
                    LiveFlightTrackingFallbackConfiguration::class.java,
                    CatalogueImportTrackingConfiguration::class.java
                )
                context.refresh()
                val provider = context.getBeansOfType(LiveFlightTrackingProvider::class.java).values.single()
                assertIs<NoOpLiveFlightTrackingProvider>(provider)
                assertFalse(provider.enabled)
            }
        }
    }

    @Test
    fun localProfileKeepsItsSingleFallback() {
        AnnotationConfigApplicationContext().use { context ->
            context.environment.setActiveProfiles("local")
            context.register(
                LiveFlightTrackingFallbackConfiguration::class.java,
                CatalogueImportTrackingConfiguration::class.java
            )
            context.refresh()
            assertIs<NoOpLiveFlightTrackingProvider>(
                context.getBeansOfType(LiveFlightTrackingProvider::class.java).values.single()
            )
        }
    }
}
