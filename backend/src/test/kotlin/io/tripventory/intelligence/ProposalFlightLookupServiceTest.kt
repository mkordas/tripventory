package io.tripventory.intelligence

import tools.jackson.databind.ObjectMapper
import io.tripventory.aviation.application.FlightSearchProvider
import io.tripventory.aviation.application.FlightSearchService
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightSearchCriteria
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.NotFoundException
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.domain.Airport
import io.tripventory.intelligence.application.FlightProposal
import io.tripventory.intelligence.application.ProposalFlightLookupService
import io.tripventory.intelligence.application.ProposalSource
import io.tripventory.intelligence.application.StagedProposal
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ProposalFlightLookupServiceTest {
    private val user = UUID.randomUUID()
    private val lhr = UUID.nameUUIDFromBytes("LHR".encodeToByteArray())
    private val lgw = UUID.nameUUIDFromBytes("LGW".encodeToByteArray())
    private val krk = UUID.nameUUIDFromBytes("KRK".encodeToByteArray())
    private val day = LocalDate.parse("2027-05-25")

    private fun proposal(unknownDay: Boolean = false) = StagedProposal(
        UUID.randomUUID(), ProposalSource.TRAVEL_NOTE, null,
        FlightProposal(lhr, krk, day, day, dayUnknown = unknownDay), Instant.EPOCH
    )

    private class Repo(val stored: List<StagedProposal>, val cities: Map<UUID, List<JdbcStagedProposalRepository.AirportOption>>) :
        JdbcStagedProposalRepository(JdbcTemplate(), NamedParameterJdbcTemplate(JdbcTemplate()), ObjectMapper()) {
        override fun list(userId: UUID) = stored
        override fun airportOptions(airportId: UUID?, countryId: UUID?) =
            cities.getValue(countryId ?: requireNotNull(airportId))
        override fun airportOptionsOfSameCity(airportId: UUID) = cities.getValue(airportId)
    }

    private fun option(id: UUID, code: String) = JdbcStagedProposalRepository.AirportOption(id, code, "$code Airport")

    private val catalog = AirportCatalogService(object : AirportCatalog {
        private val all = listOf("LHR", "LGW", "KRK").associateWith { code ->
            Airport(UUID.nameUUIDFromBytes(code.encodeToByteArray()), code, null, code, null, null, null, null, "ACTIVE")
        }
        override fun findByIataCode(iataCode: String) = all[iataCode]
        override fun search(query: String, limit: Int, languageTag: String) = all.values.take(limit)
    })

    private fun flight(id: String, origin: String, hour: Int) = FlightCandidate(
        "TEST", id, "XX$hour", "XX", "XX", origin, "KRK",
        FlightTime.resolve(LocalDateTime.parse("2027-05-25T%02d:00:00".format(hour)), ZoneId.of("Europe/London")),
        FlightTime.resolve(LocalDateTime.parse("2027-05-25T%02d:00:00".format(hour + 3)), ZoneId.of("Europe/Warsaw")),
        null, "TEST_FIXTURE"
    )

    private class Provider(val byRoute: Map<String, List<FlightCandidate>>, val failOn: Set<String> = emptySet()) : FlightSearchProvider {
        override val providerCode = "TEST"
        override fun search(criteria: FlightSearchCriteria): List<FlightCandidate> {
            val key = "${criteria.originIata}-${criteria.destinationIata}"
            if (key in failOn) error("provider down")
            return byRoute[key].orEmpty()
        }
        override fun resolve(candidateId: String): FlightCandidate? = null
    }

    private fun service(p: StagedProposal, provider: Provider?) = ProposalFlightLookupService(
        Repo(listOf(p), mapOf(lhr to listOf(option(lhr, "LHR"), option(lgw, "LGW")), lgw to listOf(option(lgw, "LGW"), option(lhr, "LHR")), krk to listOf(option(krk, "KRK")))),
        FlightSearchService(catalog, listOfNotNull(provider))
    )

    @Test
    fun `country route only searches the explicitly chosen airport even beyond the city limit`() {
        val country = UUID.randomUUID()
        val p = proposal().copy(details = FlightProposal(lhr, null, day, day, destinationCountryId = country))
        val choices = List(9) { option(UUID.randomUUID(), "QZ${'A' + it}") } + option(krk, "KRK")
        val repo = Repo(listOf(p), mapOf(lhr to listOf(option(lhr, "LHR")), country to choices))
        val provider = Provider(mapOf("LHR-KRK" to listOf(flight("a", "LHR", 9))))
        val lookup = ProposalFlightLookupService(repo, FlightSearchService(catalog, listOf(provider)))
        assertFailsWith<IllegalArgumentException> { lookup.lookup(user, p.id, null, null, day, false) }
        assertFailsWith<IllegalArgumentException> { lookup.lookup(user, p.id, null, lgw, day, false) }
        assertEquals("a", lookup.lookup(user, p.id, null, krk, day, false).single().candidateId)
    }

    @Test
    fun `only the chosen airports are searched unless the whole city is asked for`() {
        val p = proposal()
        val provider = Provider(mapOf("LHR-KRK" to listOf(flight("a", "LHR", 9)), "LGW-KRK" to listOf(flight("b", "LGW", 7))))
        assertEquals(listOf("a"), service(p, provider).lookup(user, p.id, null, null, null, false).map { it.candidateId })
        assertEquals(listOf("b"), service(p, provider).lookup(user, p.id, lgw, null, null, false).map { it.candidateId })
    }

    @Test
    fun `whole city merges every airport of the two cities sorted by departure`() {
        val p = proposal()
        val provider = Provider(mapOf("LHR-KRK" to listOf(flight("a", "LHR", 9)), "LGW-KRK" to listOf(flight("b", "LGW", 7))))
        assertEquals(listOf("b", "a"), service(p, provider).lookup(user, p.id, null, null, null, true).map { it.candidateId })
    }

    @Test
    fun `one failing airport pair does not hide the others but total failure is reported`() {
        val p = proposal()
        val partial = Provider(mapOf("LGW-KRK" to listOf(flight("b", "LGW", 7))), failOn = setOf("LHR-KRK"))
        assertEquals(listOf("b"), service(p, partial).lookup(user, p.id, null, null, null, true).map { it.candidateId })
        assertFailsWith<IllegalStateException> { service(p, Provider(emptyMap(), failOn = setOf("LHR-KRK"))).lookup(user, p.id, null, null, null, false) }
    }

    @Test
    fun `an airport the suggestion does not offer is refused`() {
        val p = proposal()
        val provider = Provider(mapOf("LHR-KRK" to listOf(flight("a", "LHR", 9))))
        assertFailsWith<IllegalArgumentException> { service(p, provider).lookup(user, p.id, krk, null, null, false) }
    }

    @Test
    fun `no schedule source, unknown proposal and an unpicked date are refused`() {
        val p = proposal()
        assertFailsWith<ServiceUnavailableException> { service(p, null).lookup(user, p.id, null, null, null, false) }
        assertFailsWith<NotFoundException> { service(p, Provider(emptyMap())).lookup(user, UUID.randomUUID(), null, null, null, false) }
        val vague = proposal(unknownDay = true)
        assertFailsWith<IllegalArgumentException> { service(vague, Provider(emptyMap())).lookup(user, vague.id, null, null, null, false) }
        assertEquals(emptyList(), service(vague, Provider(emptyMap())).lookup(user, vague.id, null, null, day, false))
    }
}
