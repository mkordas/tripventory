package io.tripventory.compose

import io.tripventory.shared.api.CountryCategoryProgressDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CountryPendingPreferencesTest {
    // Oracle: verbatim copy of the optimistic branch in CountryCountingSettings.updatePreferences (.onFailure).
    private fun oracleNormalize(includedCodes: List<String>, allowed: Set<String>) =
        (includedCodes.filter { it in allowed } + "UN_MEMBER_STATE").distinct()

    private fun oracle(current: CountryProgressDto, normalizedCodes: List<String>, dto: UpdateCountryCategoryPreferencesDto): CountryProgressDto {
        val nextSet = normalizedCodes.toSet()
        val updatedCategories = current.categoryProgress.map { it.copy(included = it.code in nextSet) }
        val nextVisitedCount = current.countries
            .filter { it.visited && it.counts(nextSet) }
            .distinctBy { it.geoEntityId }
            .size
        return current.copy(
            visitedCount = nextVisitedCount,
            categoryProgress = updatedCategories,
            countWesternSaharaCityVisits = dto.countWesternSaharaCityVisits ?: current.countWesternSaharaCityVisits,
            countIntegralOverseasInSovereign = dto.countIntegralOverseasInSovereign ?: current.countIntegralOverseasInSovereign,
            transitThresholdMinutes = dto.transitThresholdMinutes ?: current.transitThresholdMinutes,
            allowManualCountryMarking = dto.allowManualCountryMarking ?: current.allowManualCountryMarking
        )
    }

    private fun country(id: String, categories: List<String>, visited: Boolean, key: String = id) =
        CountryItemDto(geoEntityId = id, name = id, mapKey = key, categoryCodes = categories, visited = visited)

    private fun cat(code: String, included: Boolean) = CountryCategoryProgressDto(code, "n", "d", 1, 0, included)

    private val current = CountryProgressDto(
        visitedCount = 99,
        categoryProgress = listOf(cat("UN_MEMBER_STATE", true), cat("ISO_EXPANDED", false), cat("DE_FACTO_TAIWAN", true)),
        countries = listOf(
            country("a", listOf("UN_MEMBER_STATE"), visited = true),
            country("a", listOf("UN_MEMBER_STATE", "ISO_EXPANDED"), visited = true, key = "A2"), // same entity twice
            country("b", listOf("ISO_EXPANDED"), visited = true),
            country("c", listOf("UN_MEMBER_STATE"), visited = false),
            country("t", listOf("DE_FACTO_TAIWAN"), visited = true)
        ),
        countWesternSaharaCityVisits = true,
        countIntegralOverseasInSovereign = true,
        transitThresholdMinutes = 240,
        allowManualCountryMarking = true
    )
    private val allowed = setOf("UN_MEMBER_STATE", "ISO_EXPANDED", "DE_FACTO_TAIWAN", "UK_CONSTITUENT_COUNTRY")

    private fun dto(vararg codes: String, ws: Boolean? = null, overseas: Boolean? = null, transit: Int? = null, manual: Boolean? = null) =
        UpdateCountryCategoryPreferencesDto(codes.toList(), ws, overseas, transit, manual)

    private fun pending(codes: List<String>, dto: UpdateCountryCategoryPreferencesDto) = oracle(current, codes, dto)

    @Test
    fun `visited count is distinct by geoEntityId over the counted entries`() {
        val next = pending(listOf("UN_MEMBER_STATE"), dto("UN_MEMBER_STATE"))
        assertEquals(1, next.visitedCount) // a (twice) counted once; b/t not in the set; c unvisited
        val withIso = pending(listOf("UN_MEMBER_STATE", "ISO_EXPANDED"), dto("UN_MEMBER_STATE", "ISO_EXPANDED"))
        assertEquals(2, withIso.visitedCount) // a, b
    }

    @Test
    fun `category included flags follow the next set`() {
        val next = pending(listOf("UN_MEMBER_STATE", "ISO_EXPANDED"), dto("UN_MEMBER_STATE", "ISO_EXPANDED"))
        assertEquals(
            mapOf("UN_MEMBER_STATE" to true, "ISO_EXPANDED" to true, "DE_FACTO_TAIWAN" to false),
            next.categoryProgress.associate { it.code to it.included }
        )
    }

    @Test
    fun `UN member state is always in the normalized codes`() {
        assertEquals(listOf("UN_MEMBER_STATE"), oracleNormalize(emptyList(), allowed))
        assertEquals(listOf("ISO_EXPANDED", "UN_MEMBER_STATE"), oracleNormalize(listOf("ISO_EXPANDED", "BOGUS", "UN_MEMBER_STATE"), allowed))
        val next = pending(oracleNormalize(emptyList(), allowed), dto())
        assertTrue(next.categoryProgress.first { it.code == "UN_MEMBER_STATE" }.included)
    }

    @Test
    fun `null optional fields are carried over and provided ones replace them`() {
        val kept = pending(listOf("UN_MEMBER_STATE"), dto("UN_MEMBER_STATE"))
        assertEquals(true, kept.countWesternSaharaCityVisits)
        assertEquals(true, kept.countIntegralOverseasInSovereign)
        assertEquals(240, kept.transitThresholdMinutes)
        assertEquals(true, kept.allowManualCountryMarking)
        val replaced = pending(listOf("UN_MEMBER_STATE"), dto("UN_MEMBER_STATE", ws = false, overseas = false, transit = 120, manual = false))
        assertEquals(false, replaced.countWesternSaharaCityVisits)
        assertEquals(false, replaced.countIntegralOverseasInSovereign)
        assertEquals(120, replaced.transitThresholdMinutes)
        assertEquals(false, replaced.allowManualCountryMarking)
    }

    @Test
    fun `outbox payload shape is stable`() {
        val payload = CountryPreferencesOfflinePayload(dto("UN_MEMBER_STATE", "ISO_EXPANDED", ws = false, transit = 120))
        assertEquals(
            """{"countryPreferences":{"includedCategoryCodes":["UN_MEMBER_STATE","ISO_EXPANDED"],"countWesternSaharaCityVisits":false,"transitThresholdMinutes":120}}""",
            Json.encodeToString(payload)
        )
    }
}
