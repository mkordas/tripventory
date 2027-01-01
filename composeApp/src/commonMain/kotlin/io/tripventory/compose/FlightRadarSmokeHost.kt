package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.globe.GlobeGeography
import io.tripventory.shared.api.*
import io.tripventory.shared.domain.SavedFlightOption
import kotlin.time.Instant

/** Android instrumentation and iOS Debug launch only. No account, persistence or network. */
@Composable
fun FlightRadarSmokeHost(widthDp: Int? = null, scenario: String = "inbound") = TripventoryTheme {
    val language = UiLanguages.fromTag("en")
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        UiStrings.ensureLoaded(language)
        ready = GlobeGeography.ensureLoaded().isNotEmpty()
    }
    if (ready) key(widthDp, scenario) {
        val now = Instant.parse("2030-01-03T17:35:00Z").toEpochMilliseconds()
        val flight = remember {
            SavedFlightOption("test", "ZZ102", "MXP – KRK", "PLANNED", originIata = "MXP", destinationIata = "KRK",
                departureZone = "Europe/Rome", arrivalZone = "Europe/Warsaw", aircraftTypeCode = "A20N",
                scheduledDepartureInstant = "2030-01-03T18:30:00Z")
        }
        val session = remember {
            val past = flight.copy(id = "past", status = "COMPLETED", actualAircraftRegistration = "SYN-TH",
                scheduledDepartureLocal = "2024-01-02T09:00", routeLabel = "KRK – MXP")
            val parked = scenario == "parked"
            val leg = RadarLegDto("ZZ101", "BIO", "MXP", now - 5400000,
                stand = if (parked) now - 120000 else now + 60000,
                status = if (parked) "ARRIVED" else "DEPARTED",
                position = if (parked) null else RadarPositionDto(44.75, 2.6, now - 8000, 78.0))
            val radar = AircraftRadarDto("AERODATABOX", now, listOf(leg), inbound = true,
                turnLow = 30, turnTypical = 35, turnHigh = 40, decisionVersion = 1, predecessor = 0,
                active = if (parked) null else 0)
            FlightPulseSession(if (scenario == "unknown") listOf(flight) else listOf(flight, past)).apply {
                hydrated = true
                if (scenario == "error") fail(flight.id)
                if (scenario == "pending") record(flight, FlightDetailTimesDto(radarPending = true))
                if (scenario !in setOf("offline", "disabled", "error", "pending")) record(flight, FlightDetailTimesDto(
                    registration = if (scenario == "swap") "SYN-B" else "SYN-TH", aircraftModel = "A320neo",
                    assignmentChanged = scenario == "swap", assignedAt = now - 60000,
                    receivedAtUtc = "2030-01-03T17:34:00Z",
                    radar = radar.takeIf { scenario in setOf("inbound", "cached") || parked }))
            }
        }
        val airports = remember {
            fun station(code: String, city: String, lat: Double, lon: Double) = AirportSnapshotEntryDto(
                code, code, name = city, cityName = city, latitude = lat, longitude = lon,
                timeZoneId = "Europe/Rome", lifecycleStatus = "ACTIVE")
            listOf(station("BIO", "Bilbao", 43.30, -2.91), station("MXP", "Milano", 45.63, 8.73),
                station("KRK", "Kraków", 50.07, 19.78)).associateBy { it.iataCode }
        }
        val strings = remember { UiStrings(language) }
        var expanded by remember { mutableStateOf(false) }
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                val native = LocalDensity.current
                val density = if (widthDp == null) native else Density(constraints.maxWidth.toFloat() / widthDp, native.fontScale)
                CompositionLocalProvider(LocalOffline provides (scenario in setOf("offline", "cached")), LocalPulseNow provides { now }, LocalPulseSession provides session,
                    LocalUiStrings provides strings, LocalDensity provides density) {
                    Column(Modifier.fillMaxSize().testTag("radar-test-$scenario").verticalScroll(rememberScrollState()).padding(8.dp)) {
                        PulseRotation(flight, airports, strings, expanded, { expanded = it }, null)
                    }
                }
            }
        }
    }
}
