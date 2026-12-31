package io.tripventory.compose

import io.tripventory.shared.deals.DealPreferences
import io.tripventory.shared.deals.RadarCommand
import io.tripventory.shared.deals.RadarPage
import io.tripventory.shared.api.CountryFlightReasonsDto
import io.tripventory.shared.api.CountryReasonsDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import io.tripventory.shared.countryprofile.TravellerSettingsDto

interface TravellerProfileApi {
    suspend fun saveDeals(settings: DealPreferences): DealPreferences = error("Deals unavailable")
    suspend fun radarAccess(): Boolean = false
    suspend fun radar(command: RadarCommand): RadarPage = error("Radar unavailable")
    /** Why each visited country counts (the landings behind it); empty when unavailable. */
    suspend fun countryFlightReasons(): List<CountryFlightReasonsDto> = emptyList()
    /** Why each visited country counts across flights, road trips and visits; empty when unavailable. */
    suspend fun countryReasons(): List<CountryReasonsDto> = emptyList()
    suspend fun updateCountryCategoryPreferences(request: UpdateCountryCategoryPreferencesDto): CountryProgressDto

    /** Fetches the full Country Profile for a UUID, curated mapKey, ISO-3 or ISO-2 key; null when unavailable. */
    suspend fun countryProfile(key: String): io.tripventory.shared.countryprofile.CountryProfileDto? = null
    /** Fetches bounded public reference FX rates (base -> quotes) from the shared cache / Frankfurter v2. */
    suspend fun fxRates(base: String, quotes: Set<String>): io.tripventory.shared.countryprofile.FxRatesResponseDto? = null
    suspend fun setCountryChecklistItem(countryKey: String, itemKey: String, completed: Boolean) {}
    suspend fun setCountrySaved(countryKey: String, saved: Boolean): Boolean = saved
    suspend fun flightDeals(): List<io.tripventory.shared.deals.Deal> = emptyList()
    suspend fun getTravellerSettings(): TravellerSettingsDto? = null
    suspend fun updateTravellerSettings(
        settings: TravellerSettingsDto
    ): TravellerSettingsDto = settings
}
