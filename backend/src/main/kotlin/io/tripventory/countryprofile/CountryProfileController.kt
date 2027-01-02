package io.tripventory.countryprofile

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.countryprofile.TravellerSettingsDto
import io.tripventory.shared.countryprofile.SelectTravellerPassportRequest
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import java.util.UUID

@RestController
@RequestMapping("/api/v1")
class CountryProfileController(
    private val service: CountryProfileService,
    private val fxProvider: FrankfurterFxRateProvider,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping("/countries/{key}/profile")
    fun profile(
        @PathVariable key: String,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
    ): ResponseEntity<Any> {
        val result = service.getProfile(currentUser.requireUserId(), key, acceptLanguage)
            ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok(result)
    }

    @GetMapping("/countries/fx/rates")
    fun fxRates(
        @RequestParam base: String,
        @RequestParam quotes: String,
    ) = fxProvider.getRates(base, quotes.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet())

    @PutMapping("/countries/{key}/checklist/{itemKey}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun updateChecklist(
        @PathVariable key: String,
        @PathVariable itemKey: String,
        @RequestBody body: ChecklistUpdateRequest,
    ) {
        service.setChecklistItem(currentUser.requireUserId(), key, itemKey, body.completed)
    }

    @PutMapping("/countries/{key}/save")
    fun saveCountry(
        @PathVariable key: String,
        @RequestBody body: SaveCountryRequest,
    ): Map<String, Boolean> = mapOf("saved" to service.setSaved(currentUser.requireUserId(), key, body.saved))

    @PostMapping("/countries/{key}/itineraries")
    fun createItinerary(
        @PathVariable key: String,
        @RequestBody body: CreateItineraryRequest,
    ): ResponseEntity<Any> {
        val created = service.saveItinerary(currentUser.requireUserId(), key, body.title, body.days, body.style)
            ?: return ResponseEntity.notFound().build()
        return ResponseEntity.status(HttpStatus.CREATED).body(created)
    }

    @DeleteMapping("/countries/{key}/itineraries/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteItinerary(
        @PathVariable key: String,
        @PathVariable id: UUID,
    ) {
        service.deleteItinerary(currentUser.requireUserId(), key, id)
    }

    @GetMapping("/settings/traveller")
    fun getTravellerSettings(): TravellerSettingsDto =
        service.getTravellerSettings(currentUser.requireUserId())

    @PutMapping("/settings/traveller")
    fun putTravellerSettings(@RequestBody body: TravellerSettingsDto): TravellerSettingsDto =
        service.updateTravellerSettings(currentUser.requireUserId(), body)

    @PutMapping("/settings/traveller/passport")
    fun selectTravellerPassport(@RequestBody body: SelectTravellerPassportRequest): TravellerSettingsDto =
        service.selectTravellerPassport(currentUser.requireUserId(), body)
}

data class ChecklistUpdateRequest(val completed: Boolean)
data class SaveCountryRequest(val saved: Boolean)
data class CreateItineraryRequest(val title: String, val days: Int, val style: String = "ESSENTIAL")
