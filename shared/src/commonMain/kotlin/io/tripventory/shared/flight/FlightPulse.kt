package io.tripventory.shared.flight

import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.parseInstantMillis

/** UTC milliseconds. A missing bound is represented by an absent window, never midnight. */
data class PulseWindow(val earliest: Long, val typical: Long, val latest: Long) {
    init { require(earliest <= typical && typical <= latest) }
    fun after(minutes: IntRange, median: Int): PulseWindow {
        require(minutes.first >= 0 && median in minutes)
        return PulseWindow(earliest + minutes.first * MINUTE, typical + median * MINUTE, latest + minutes.last * MINUTE)
    }

    companion object {
        fun exact(at: Long) = PulseWindow(at, at, at)
    }
}

private const val MINUTE = 60_000L

data class PulseDuration(val range: IntRange, val median: Int)
data class InboundRotation(
    val confirmedTail: String,
    val destination: String,
    val atStand: PulseWindow,
    val turnaround: PulseDuration,
    val validUntil: Long,
)

data class PulsePrediction(val departure: PulseWindow, val arrival: PulseWindow?, val issued: Long, val version: Int = 1)

/** A stand-to-stand constraint. The typical turn is a scenario, never a hard lower bound. */
fun predictRotation(
    now: Long, assignedTail: String?, origin: String, inbound: InboundRotation?,
    schedule: Long, official: PulseWindow?, block: PulseDuration?,
): PulsePrediction? {
    if (inbound == null || inbound.validUntil <= now || assignedTail.isNullOrBlank() ||
        inbound.confirmedTail != assignedTail || origin.isBlank() || inbound.destination != origin) return null
    val ready = inbound.atStand.after(inbound.turnaround.range, inbound.turnaround.median)
    val base = official ?: PulseWindow.exact(schedule)
    if (ready.typical <= base.typical) return null
    val out = PulseWindow(maxOf(base.earliest, ready.earliest), ready.typical, maxOf(base.latest, ready.latest))
    return PulsePrediction(out, block?.let { out.after(it.range, it.median) }, now)
}

enum class PulseDeadline { CHECK_IN, BAG_DROP, GATE, CAR, HOTEL, FERRY, TRAIN, BUS, TRANSFER }
enum class PulseRisk { MISSED_LIKELY, HIGH, TIGHT, COMFORTABLE }
data class PulsePath(val kind: PulseDeadline, val closes: PulseWindow?, val totalMinutes: IntRange?)
data class PulseMargin(val kind: PulseDeadline, val minutes: LongRange, val risk: PulseRisk)

/** Each total includes all steps to that specific deadline. Never add MCT to an aggregate. */
fun limitingMargin(atStand: PulseWindow?, paths: List<PulsePath>, previous: PulseMargin? = null): PulseMargin? {
    if (atStand == null) return null
    return paths.mapNotNull { path ->
        val deadline = path.closes ?: return@mapNotNull null
        val effort = path.totalMinutes?.takeIf { !it.isEmpty() && it.first >= 0 } ?: return@mapNotNull null
        val low = (deadline.earliest - atStand.latest).floorDiv(MINUTE) - effort.last
        val high = (deadline.latest - atStand.earliest).floorDiv(MINUTE) - effort.first
        val prior = previous?.takeIf { it.kind == path.kind }?.risk
        val risk = when {
            high < 0 || prior == PulseRisk.MISSED_LIKELY && high < 3 -> PulseRisk.MISSED_LIKELY
            low < 0 || prior == PulseRisk.HIGH && low < 3 -> PulseRisk.HIGH
            low < 15 || prior == PulseRisk.TIGHT && low < 18 -> PulseRisk.TIGHT
            else -> PulseRisk.COMFORTABLE
        }
        PulseMargin(path.kind, low..high, risk)
    }.minWithOrNull(compareBy({ it.risk }, { it.minutes.first }, { it.kind }))
}

data class PulseOutcome(val departureMinutes: Long, val arrivalMinutes: Long) {
    val recoveredMinutes get() = departureMinutes - arrivalMinutes
}

fun SavedFlightOption.pulseOutcome(): PulseOutcome? {
    if (status != "COMPLETED" || dateOnly || timePrecision != "EXACT_INSTANT" ||
        actualDestinationIata?.let { it != (scheduledDestinationIata ?: destinationIata) } == true) return null
    fun actual(local: String?, offset: String?): Long? {
        if (local == null || offset.isNullOrBlank()) return null
        return parseInstantMillis((if (local.length == 16) "$local:00" else local) + offset)
    }
    val start = scheduledDepartureInstant?.let(::parseInstantMillis) ?: return null
    val end = scheduledArrivalInstant?.let(::parseInstantMillis) ?: return null
    val out = actual(actualDepartureLocal, actualDepartureOffset) ?: return null
    val arrived = actual(actualArrivalLocal, actualArrivalOffset) ?: return null
    if (end <= start || arrived <= out) return null
    return PulseOutcome((out - start) / MINUTE, (arrived - end) / MINUTE)
}

fun nextPulseFlight(history: List<SavedFlightOption>, now: Long): SavedFlightOption? =
    history.asSequence().filter { it.status == "PLANNED" && !it.dateOnly && it.timePrecision == "EXACT_INSTANT" }
        .mapNotNull { flight ->
            val start = flight.scheduledDepartureInstant?.let(::parseInstantMillis) ?: return@mapNotNull null
            val end = flight.scheduledArrivalInstant?.let(::parseInstantMillis)
            if (start > now + 72 * 60 * MINUTE || (end ?: start) <= now || end != null && end <= start) null
            else flight to start
        }.minWithOrNull(compareBy({ it.second }, { it.first.id }))?.first

/** Preview only. PersonalFleet omits untyped tails, so include those registrations separately. */
fun newFleetTail(history: List<SavedFlightOption>, assigned: String?): String? {
    val tail = assigned?.trim()?.uppercase()?.takeIf(String::isNotEmpty) ?: return null
    val flown = history.filter { it.status == "COMPLETED" }.distinctBy { it.id }
        .map { FlownAircraft(it.aircraftTypeCode, it.actualAircraftRegistration) }
    if (flown.any { registrationKey(it.registration) == null || registrationKey(it.registration) == registrationKey(tail) }) return null
    return tail.takeUnless { PersonalFleet.build(flown, emptyMap()).any { entry -> entry.tails.any { it.first == tail } } }
}

data class StandMargin(val available: Long, val typical: Long?, val range: LongRange?)

fun standMargin(schedule: Long, stand: PulseWindow, turn: PulseDuration?): StandMargin {
    val available = (schedule - stand.typical).floorDiv(MINUTE)
    val ready = turn?.let { stand.after(it.range, it.median) }
    return StandMargin(available, turn?.let { available - it.median }, ready?.let {
        (schedule - it.latest).floorDiv(MINUTE)..(schedule - it.earliest).floorDiv(MINUTE)
    })
}

fun registrationKey(value: String?): String? = value?.takeIf { it.matches(Regex("[a-zA-Z0-9 -]{3,20}")) }
    ?.uppercase()?.replace("-", "")?.replace(" ", "")?.takeIf { it.length in 3..10 }

/** Only legacy payloads predate the server's explicit rotation decision. */
fun io.tripventory.shared.api.AircraftRadarDto.inboundLeg() = when (decisionVersion) {
    0 -> legs.lastOrNull()
    1 -> predecessor?.let(legs::getOrNull)
    else -> null
}?.takeIf { inbound && it.status != "CANCELLED" }
