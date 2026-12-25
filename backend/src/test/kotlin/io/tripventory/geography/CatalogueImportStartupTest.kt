package io.tripventory.geography

import io.tripventory.backend.startTripventory
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers(disabledWithoutDocker = true)
class CatalogueImportStartupTest {
    @Test
    fun `non-web catalogue job starts the full context and closes after runners return`() {
        val url = SharedPostgisContainer.jdbcUrlFor("tripventory_catalogue_startup_test")
        startTripventory(
            arrayOf(
                "--spring.profiles.active=geonames-import",
                "--spring.main.web-application-type=none",
                "--spring.datasource.url=$url",
                "--spring.datasource.username=${SharedPostgisContainer.username}",
                "--spring.datasource.password=${SharedPostgisContainer.password}",
                "--tripventory.geonames.import.enabled=false",
                "--tripventory.ourairports.import.enabled=false",
                "--tripventory.flight.aerodatabox.enabled=false",
                "--tripventory.flight.wingbits.enabled=false",
                "--tripventory.intelligence.gemini.enabled=false"
            )
        ).use { context ->
            assertFalse(context.beanFactory.containsBeanDefinition("funnelTelemetrySecurityFilterChain"))
            assertFalse(context.isActive)
        }
    }
}
