package io.tripventory.compose

import io.tripventory.shared.countryprofile.TravellerSettingsDto

interface TravellerProfileApi {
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
