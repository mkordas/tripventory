package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.OfflineCacheStorage

internal fun airport(
    iata: String,
    name: String = "$iata Airport",
    city: String? = null,
    country: String? = null,
    icao: String? = null,
    status: String = "ACTIVE",
    lat: Double? = 50.0,
    lon: Double? = 19.0,
    zone: String? = "Europe/Warsaw",
    passengers: Long? = null,
    year: Int? = null
) = AirportSnapshotEntryDto(
    geoEntityId = "00000000-0000-4000-8000-${iata.hashCode().toLong().and(0xffffffffffffL).toString(16).padStart(12, '0')}",
    iataCode = iata, icaoCode = icao, name = name, cityName = city, countryName = country,
    latitude = lat, longitude = lon, timeZoneId = zone, lifecycleStatus = status,
    annualPassengers = passengers, passengersYear = year
)

internal fun snapshot(version: String, vararg airports: AirportSnapshotEntryDto) = AirportSnapshotDto(version, airports.toList())

internal fun bigSnapshot(version: String, count: Int) = AirportSnapshotDto(
    version,
    (0 until count).map { i ->
        val code = "" + ('A' + i / 676 % 26) + ('A' + i / 26 % 26) + ('A' + i % 26)
        airport(code, name = "Airport number $i with a reasonably long descriptive name", city = "City $i", country = "Country ${i % 40}")
    }
)

/** In-memory storage that can be told to fail on the n-th write, to simulate a crash or a full disk. */
internal class MapStorage : OfflineCacheStorage {
    val data = linkedMapOf<String, String>()
    private var failOnPutNumber: Int? = null
    private var puts = 0

    /** The n-th write from now on (1 = the next one) throws. */
    fun failNthPutFromNow(n: Int) { puts = 0; failOnPutNumber = n }

    override fun getStringOrNull(key: String): String? = data[key]
    /** Total characters (keys and values) the storage can hold, like a browser quota; null means unlimited. */
    var capacityChars: Int? = null

    fun usedChars(): Int = data.entries.sumOf { it.key.length + it.value.length }

    override fun putString(key: String, value: String) {
        puts++
        if (puts == failOnPutNumber) throw IllegalStateException("storage full")
        val limit = capacityChars
        if (limit != null && usedChars() - (data[key]?.let { key.length + it.length } ?: 0) + key.length + value.length > limit) {
            throw IllegalStateException("quota exceeded")
        }
        data[key] = value
    }
    override fun remove(key: String) {
        data.remove(key)
    }
}
