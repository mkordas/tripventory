package io.tripventory.compose

fun localizedTravelMode(strings: UiStrings, mode: io.tripventory.shared.domain.TravelMode): String =
    strings.text(when (mode) {
        io.tripventory.shared.domain.TravelMode.CAR -> UiText.MODE_CAR
        io.tripventory.shared.domain.TravelMode.MOTORCYCLE -> UiText.MODE_MOTORCYCLE
        io.tripventory.shared.domain.TravelMode.CAMPER -> UiText.MODE_CAMPER
        io.tripventory.shared.domain.TravelMode.TRAIN -> UiText.MODE_TRAIN
        io.tripventory.shared.domain.TravelMode.BUS -> UiText.MODE_BUS
        io.tripventory.shared.domain.TravelMode.FERRY -> UiText.MODE_FERRY
        io.tripventory.shared.domain.TravelMode.BICYCLE -> UiText.MODE_BICYCLE
        io.tripventory.shared.domain.TravelMode.WALKING -> UiText.MODE_WALKING
        io.tripventory.shared.domain.TravelMode.HIKING -> UiText.MODE_HIKING
        io.tripventory.shared.domain.TravelMode.OTHER -> UiText.MODE_OTHER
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
    "DATE_RANGE" -> UiText.DATE_RANGE
    "MONTH" -> UiText.MONTH
    "YEAR" -> UiText.YEAR
    "UNKNOWN" -> UiText.UNKNOWN_DATE
    else -> UiText.DATE_PRECISION
})

fun localizedCsvStatus(strings: UiStrings, status: String): String = strings.text(when (status.uppercase()) {
    "REQUIRES_REVIEW" -> UiText.CSV_STATUS_REVIEW
    "READY" -> UiText.CSV_STATUS_READY
    "COMMITTED" -> UiText.CSV_STATUS_COMMITTED
    else -> UiText.GENERIC_ERROR
})

fun localizedVisitSource(strings: UiStrings, source: String): String = strings.text(when (source.uppercase()) {
    "DERIVED_PROPAGATION" -> UiText.VISIT_SOURCE_DERIVED
    "MANUAL", "USER" -> UiText.VISIT_SOURCE_MANUAL
    else -> UiText.VISIT_SOURCE_MANUAL
})

fun localizedEntityType(strings: UiStrings, entityType: String): String = strings.text(when (entityType.uppercase()) {
    "CITY", "PPL", "PPLA", "PPLC", "PPLG" -> UiText.ENTITY_CITY
    "ATTRACTION", "UNESCO_SITE", "POI", "POINT_OF_INTEREST" -> UiText.ENTITY_ATTRACTION
    "COUNTRY", "SOVEREIGN_STATE", "DEPENDENT_TERRITORY" -> UiText.ENTITY_COUNTRY
    "PLACE", "GEOGRAPHIC_FEATURE" -> UiText.ENTITY_PLACE
    else -> UiText.ENTITY_PLACE
})

fun localizedTripDistance(strings: UiStrings, captureMode: String): String = strings.text(
    if (captureMode == "GPS_RECORDING") UiText.DISTANCE_GPS else UiText.DISTANCE_STRAIGHT
)

fun localizedLocationError(strings: UiStrings, error: DeviceLocationError): String = strings.text(when (error) {
    DeviceLocationError.PRECISE_LOCATION_REQUIRED -> UiText.GPS_PRECISE_REQUIRED
    DeviceLocationError.ANDROID_BACKGROUND_RECORDING_DENIED -> UiText.ANDROID_GPS_BACKGROUND_DENIED
    DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED -> UiText.IOS_LOCATION_ALWAYS_DENIED
    DeviceLocationError.IOS_LOCATION_ALWAYS_REQUIRED -> UiText.IOS_LOCATION_ALWAYS_REQUIRED
    DeviceLocationError.GPS_DISABLED -> UiText.GPS_DISABLED
    DeviceLocationError.LOCATION_PERMISSION_REVOKED -> UiText.GPS_PERMISSION_REVOKED
    DeviceLocationError.GPS_PROVIDER_UNAVAILABLE -> UiText.GPS_PROVIDER_UNAVAILABLE
    DeviceLocationError.PLATFORM_ERROR -> UiText.GPS_NATIVE_ERROR
})

fun localizedAirportLifecycleStatus(strings: UiStrings, status: String): String = strings.text(when (status.uppercase()) {
    "ACTIVE" -> UiText.AIRPORT_STATUS_ACTIVE
    "CLOSED" -> UiText.AIRPORT_STATUS_CLOSED
    "HISTORICAL" -> UiText.AIRPORT_STATUS_HISTORICAL
    else -> UiText.AIRPORT_UNKNOWN
})
