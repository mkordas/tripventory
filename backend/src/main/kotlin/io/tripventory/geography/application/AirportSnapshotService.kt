package io.tripventory.geography.application

import io.tripventory.geography.domain.Airport
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest

/** All airports usable as flight endpoints, with a content-derived [version] so clients can skip an unchanged download. */
data class AirportSnapshot(val version: String, val airports: List<Airport>)

@Service
class AirportSnapshotService(private val catalog: AirportCatalog) {
    @Transactional(readOnly = true)
    fun snapshot(): AirportSnapshot {
        val airports = catalog.listIataAirports()
            .filter { !it.iataCode.isNullOrBlank() }
            .sortedWith(compareBy({ it.iataCode }, { it.geoEntityId }))
        return AirportSnapshot(versionOf(airports), airports)
    }

    companion object {
        /** First 16 hex characters of SHA-256 over every snapshot field, so any change to a listed airport changes the version. */
        fun versionOf(airports: List<Airport>): String {
            val digest = MessageDigest.getInstance("SHA-256")
            airports.forEach { airport ->
                listOf(
                    airport.geoEntityId, airport.iataCode, airport.icaoCode, airport.name, airport.cityName,
                    airport.countryName, airport.latitude, airport.longitude, airport.timeZoneId, airport.lifecycleStatus,
                    airport.annualPassengers, airport.passengersYear
                ).forEach { field ->
                    // null and "" must differ, and length-prefixing keeps field boundaries unambiguous.
                    val encoded = field?.toString()?.let { "=${it.length}:$it" } ?: "~"
                    digest.update(encoded.toByteArray(Charsets.UTF_8))
                    digest.update(0x1f)
                }
                digest.update('\n'.code.toByte())
            }
            return digest.digest().joinToString("") { "%02x".format(it) }.take(16)
        }
    }
}
