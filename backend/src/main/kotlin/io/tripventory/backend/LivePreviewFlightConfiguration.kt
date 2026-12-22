package io.tripventory.backend

import io.tripventory.aviation.application.DesignatedFlight
import io.tripventory.aviation.application.LivePreviewFlightSelection
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.application.SyntheticFlightClassifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.annotation.Order
import java.time.OffsetDateTime
import java.util.UUID

@ConfigurationProperties("tripventory.flight.preview-one")
class LivePreviewFlightProperties {
    var enabled = false
    var ownerId = ""
    var flightNumber = ""
    var originIata = ""
    var destinationIata = ""
    var departure = ""
    var arrival = ""
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(LivePreviewFlightProperties::class)
class LivePreviewFlightConfiguration {
    @Bean
    fun livePreviewFlightSelection(properties: LivePreviewFlightProperties): LivePreviewFlightSelection =
        if (!properties.enabled) LivePreviewFlightSelection.unrestricted() else {
            LivePreviewFlightSelection.exactly(DesignatedFlight(
                UUID.fromString(properties.ownerId), properties.flightNumber, properties.originIata,
                properties.destinationIata, OffsetDateTime.parse(properties.departure), OffsetDateTime.parse(properties.arrival)
            ))
        }

    @Bean
    fun syntheticFlightClassifier(): SyntheticFlightClassifier {
        val knownIds by lazy {
            (LocalDemoData.flights() + LocalDemoData.previewFlights()).map { it.localDemoCandidateId().toString() }.toSet()
        }
        return SyntheticFlightClassifier {
            it.candidate.providerCode == ManualFlightService.PROVIDER_CODE && it.candidate.candidateId in knownIds
        }
    }

    @Bean
    @Profile("local")
    @Order(60)
    @ConditionalOnProperty(prefix = "tripventory.flight.preview-one", name = ["enabled"], havingValue = "true")
    fun seedDesignatedLivePreviewFlight(
        selection: LivePreviewFlightSelection,
        manual: ManualFlightService,
        @Value("\${tripventory.local.user-id}") localOwnerId: UUID
    ): ApplicationRunner = ApplicationRunner {
        val flight = requireNotNull(selection.designated())
        require(flight.ownerId == localOwnerId) { "Designated flight must belong to the authenticated preview owner" }
        val seeded = requireNotNull(manual.create(flight.ownerId, flight.command()).activity)
        check(flight.matches(seeded)) { "Designated flight did not resolve to the configured schedule" }
    }
}
