package io.tripventory.aviation.api

import io.tripventory.aviation.application.FlightCountryImpactService
import io.tripventory.aviation.application.FlightExtrasService
import io.tripventory.aviation.application.FlightPotential
import io.tripventory.aviation.application.FlightPotentialAssumption
import io.tripventory.aviation.application.FlightPotentialService
import io.tripventory.aviation.application.FlightPotentialVariant
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UnauthorizedException
import io.tripventory.identity.CurrentUserProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.util.UUID

class FlightPotentialControllerTest {
    private val userId = UUID.randomUUID()
    private val flightId = UUID.randomUUID()
    private val impact = mock(FlightCountryImpactService::class.java)
    private val extras = mock(FlightExtrasService::class.java)
    private val potentialService = mock(FlightPotentialService::class.java)
    private val currentUser = object : CurrentUserProvider {
        override fun requireUserId(): UUID = userId
    }
    private val controller = FlightExtrasController(impact, extras, potentialService, currentUser)

    @Test
    fun `potential is private non-cacheable and returns the saved plan version`() {
        val result = FlightPotential(
            flightId = flightId,
            version = 12,
            variants = listOf(
                FlightPotentialVariant(
                    assumption = FlightPotentialAssumption.CALCULATED,
                    countries = emptyList(),
                    airports = emptyList(),
                    setProgress = emptyList(),
                    trophyTiers = emptyList(),
                    truncated = false,
                )
            ),
        )
        `when`(potentialService.evaluate(userId, flightId)).thenReturn(result)

        val response = controller.potential(flightId)

        assertEquals(200, response.statusCode.value())
        assertEquals("no-store", response.headers.cacheControl)
        assertEquals(flightId.toString(), response.body!!.flightId)
        assertEquals(12, response.body!!.version)
        assertEquals("CALCULATED", response.body!!.variants.single().assumption)
    }

    @Test
    fun `unauthenticated requests use the existing authentication failure`() {
        val unauthenticated = FlightExtrasController(
            impact,
            extras,
            potentialService,
            object : CurrentUserProvider {
                override fun requireUserId(): UUID = throw UnauthorizedException("Authentication required")
            },
        )

        assertThrows(UnauthorizedException::class.java) { unauthenticated.potential(flightId) }
        verifyNoInteractions(potentialService)
    }

    @Test
    fun `missing and foreign flights are indistinguishable not found responses`() {
        `when`(potentialService.evaluate(userId, flightId)).thenThrow(NotFoundException("Flight was not found"))
        val foreignId = UUID.randomUUID()
        `when`(potentialService.evaluate(userId, foreignId)).thenThrow(NotFoundException("Flight was not found"))

        assertThrows(NotFoundException::class.java) { controller.potential(flightId) }
        assertThrows(NotFoundException::class.java) { controller.potential(foreignId) }
    }

    @Test
    fun `an owned non-planned flight conflicts instead of being evaluated`() {
        `when`(potentialService.evaluate(userId, flightId)).thenThrow(ConflictException("Only planned flights can be evaluated"))

        assertThrows(ConflictException::class.java) { controller.potential(flightId) }
    }
}
