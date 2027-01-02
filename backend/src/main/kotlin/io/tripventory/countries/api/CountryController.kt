package io.tripventory.countries.api

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryReasonsService
import io.tripventory.identity.CurrentUserProvider
import jakarta.validation.Valid
import java.util.UUID
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/countries")
class CountryController(
    private val catalog: CountryCatalogService,
    private val reasons: CountryReasonsService,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping
    fun progress(@RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?) =
        catalog.progress(currentUser.requireUserId(), acceptLanguage)

    /** Why each visited country counts: flights, road trips and direct visits (`/flight-reasons` stays flight-only). */
    @GetMapping("/reasons")
    fun reasons(@RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?) =
        reasons.reasons(currentUser.requireUserId(), acceptLanguage)

    /** Airport-only contacts not yet collected (`TV-340`), paged over countries by name. */
    @GetMapping("/airport-contacts")
    fun airportContacts(
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "50") size: Int,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
        @RequestParam(required = false) preferredUnitId: UUID? = null,
    ) = catalog.airportContacts(currentUser.requireUserId(), acceptLanguage, page, size, preferredUnitId)

    @PutMapping("/preferences")
    fun updatePreferences(
        @Valid @RequestBody request: CountryCategoryPreferenceRequest,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ) = catalog.updateIncludedCategories(
        userId = currentUser.requireUserId(),
        includedCategoryCodes = request.includedCategoryCodes,
        countWesternSaharaCityVisits = request.countWesternSaharaCityVisits,
        acceptLanguage = acceptLanguage,
        countIntegralOverseasInSovereign = request.countIntegralOverseasInSovereign,
        transitThresholdMinutes = request.transitThresholdMinutes,
        allowManualCountryMarking = request.allowManualCountryMarking
    )
}

data class CountryCategoryPreferenceRequest(
    @field:Size(max = 32) val includedCategoryCodes: Set<String>? = null,
    val countWesternSaharaCityVisits: Boolean? = null,
    val countIntegralOverseasInSovereign: Boolean? = null,
    val transitThresholdMinutes: Int? = null,
    val allowManualCountryMarking: Boolean? = null
)
