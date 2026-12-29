package io.tripventory.compose

fun localizedTravelMode(strings: UiStrings, mode: io.tripventory.shared.domain.TravelMode): String =
    strings.text(when (mode) {
        io.tripventory.shared.domain.TravelMode.CAR -> UiText.MODE_CAR
        io.tripventory.shared.domain.TravelMode.MOTORCYCLE -> UiText.MODE_MOTORCYCLE
        io.tripventory.shared.domain.TravelMode.CAMPER -> UiText.MODE_CAMPER
        io.tripventory.shared.domain.TravelMode.TRAIN -> UiText.MODE_TRAIN
        io.tripventory.shared.domain.TravelMode.BUS -> UiText.MODE_BUS
        io.tripventory.shared.domain.TravelMode.FERRY -> UiText.MODE_FERRY
        io.tripventory.shared.domain.TravelMode.HELICOPTER -> UiText.MODE_HELICOPTER
        io.tripventory.shared.domain.TravelMode.BICYCLE -> UiText.MODE_BICYCLE
        io.tripventory.shared.domain.TravelMode.WALKING -> UiText.MODE_WALKING
        io.tripventory.shared.domain.TravelMode.HIKING -> UiText.MODE_HIKING
        io.tripventory.shared.domain.TravelMode.OTHER -> UiText.MODE_OTHER
        io.tripventory.shared.domain.TravelMode.UNKNOWN -> UiText.MODE_UNKNOWN
    })

fun localizedFlightStatus(strings: UiStrings, status: String): String =
    strings.text(when (status.uppercase()) {
        "PLANNED" -> UiText.STATUS_PLANNED
        "CONFIRMED" -> UiText.STATUS_CONFIRMED
        "COMPLETED" -> UiText.STATUS_COMPLETED
        "CANCELLED" -> UiText.STATUS_CANCELLED
        "DIVERTED" -> UiText.STATUS_DIVERTED
        "UNCONFIRMED" -> UiText.STATUS_UNCONFIRMED
        else -> UiText.GENERIC_ERROR
    })

fun localizedDatePrecision(strings: UiStrings, precision: String): String = strings.text(when (precision.uppercase()) {
    "EXACT_DAY" -> UiText.EXACT_DAY
    "DATE_RANGE" -> UiTextWorld.DATE_RANGE
    "MONTH" -> UiTextWorld.MONTH
    "YEAR" -> UiText.YEAR
    "UNKNOWN" -> UiText.UNKNOWN_DATE
    else -> UiTextWorld.DATE_PRECISION
})

fun localizedCsvStatus(strings: UiStrings, status: String): String = strings.text(when (status.uppercase()) {
    "DUPLICATE" -> UiTextAviation.CSV_STATUS_DUPLICATE
    "INVALID" -> UiTextAviation.CSV_STATUS_INVALID
    "SKIPPED" -> UiTextAviation.CSV_STATUS_SKIPPED
    "REQUIRES_REVIEW" -> UiTextAviation.CSV_STATUS_REVIEW
    "READY" -> UiTextAviation.CSV_STATUS_READY
    "COMMITTED" -> UiTextAviation.CSV_STATUS_COMMITTED
    else -> UiText.GENERIC_ERROR
})

fun localizedVisitSource(strings: UiStrings, source: String): String = strings.text(when (source.uppercase()) {
    "DERIVED_PROPAGATION" -> UiTextWorld.VISIT_SOURCE_DERIVED
    "MANUAL", "USER" -> UiTextWorld.VISIT_SOURCE_MANUAL
    else -> UiTextWorld.VISIT_SOURCE_MANUAL
})

fun localizedEntityType(strings: UiStrings, entityType: String): String = strings.text(when (entityType.uppercase()) {
    "AIRPORT" -> UiTextEntity.TYPE_AIRPORT
    "CITY", "PPL", "PPLA", "PPLC", "PPLG" -> UiTextWorld.ENTITY_CITY
    "ATTRACTION", "UNESCO_SITE", "POI", "POINT_OF_INTEREST" -> UiTextWorld.ENTITY_ATTRACTION
    "COUNTRY", "SOVEREIGN_STATE", "DEPENDENT_TERRITORY" -> UiTextWorld.ENTITY_COUNTRY
    "PLACE", "GEOGRAPHIC_FEATURE" -> UiTextWorld.ENTITY_PLACE
    else -> UiTextWorld.ENTITY_PLACE
})

/** Localizes the typed distance methodology code sent by the server (TV-201: no per-language branches in the server text). */
fun localizedDistanceMethodology(strings: UiStrings, trip: io.tripventory.shared.api.RoadTripDto): String = when (trip.distanceMethodology) {
    io.tripventory.shared.api.RoadTripDistanceMethodology.GPS_TRACK -> strings.text(UiTextWorld.DISTANCE_METHOD_GPS)
    io.tripventory.shared.api.RoadTripDistanceMethodology.HAVERSINE -> strings.text(UiTextWorld.DISTANCE_METHOD_HAVERSINE)
    io.tripventory.shared.api.RoadTripDistanceMethodology.PARTIAL_HAVERSINE ->
        strings.text(UiTextWorld.DISTANCE_METHOD_PARTIAL, trip.distanceMeasuredLegs, trip.distanceMissingLegs)
    io.tripventory.shared.api.RoadTripDistanceMethodology.MISSING_COORDINATES -> strings.text(UiTextWorld.DISTANCE_METHOD_MISSING)
    else -> strings.text(UiTextWorld.DISTANCE_UNAVAILABLE)
}

fun localizedTripDistance(strings: UiStrings, captureMode: String): String = strings.text(
    if (captureMode == "GPS_RECORDING") UiTextWorld.DISTANCE_GPS else UiTextWorld.DISTANCE_STRAIGHT
)

fun localizedLocationError(strings: UiStrings, error: DeviceLocationError): String = strings.text(when (error) {
    DeviceLocationError.PRECISE_LOCATION_REQUIRED -> UiTextWorld.GPS_PRECISE_REQUIRED
    DeviceLocationError.ANDROID_BACKGROUND_RECORDING_DENIED -> UiText.ANDROID_GPS_BACKGROUND_DENIED
    DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED -> UiText.IOS_LOCATION_ALWAYS_DENIED
    DeviceLocationError.IOS_LOCATION_ALWAYS_REQUIRED -> UiText.IOS_LOCATION_ALWAYS_REQUIRED
    DeviceLocationError.GPS_DISABLED -> UiTextWorld.GPS_DISABLED
    DeviceLocationError.LOCATION_PERMISSION_REVOKED -> UiTextWorld.GPS_PERMISSION_REVOKED
    DeviceLocationError.GPS_PROVIDER_UNAVAILABLE -> UiTextWorld.GPS_PROVIDER_UNAVAILABLE
    DeviceLocationError.PLATFORM_ERROR -> UiTextWorld.GPS_NATIVE_ERROR
})

fun localizedAirportLifecycleStatus(strings: UiStrings, status: String): String = strings.text(when (status.uppercase()) {
    "ACTIVE" -> UiTextAviation.AIRPORT_STATUS_ACTIVE
    "CLOSED" -> UiTextAviation.AIRPORT_STATUS_CLOSED
    "HISTORICAL" -> UiTextAviation.AIRPORT_STATUS_HISTORICAL
    else -> UiTextAviation.AIRPORT_UNKNOWN
})
