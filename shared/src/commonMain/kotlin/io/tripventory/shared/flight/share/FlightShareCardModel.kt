package io.tripventory.shared.flight.share

import io.tripventory.shared.api.ConfirmedCompanionAvatarDto
import io.tripventory.shared.api.FlightInvitationCardDto
import io.tripventory.shared.api.ShareableFlightLegDto
import io.tripventory.shared.api.SharedFlightStatusKind
import io.tripventory.shared.api.StatusEvidenceSource
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Ephemeral Nearby pairing symbols shared across Android, iOS and UI (never broadcast identity). */
enum class NearbyMatchSymbol(val key: String, val phraseEn: String, val phrasePl: String) {
    KITE("kite", "Blue Kite", "Niebieski latawiec"),
    COMPASS("compass", "Silver Compass", "Srebrny kompas"),
    WAVE("wave", "Calm Wave", "Spokojna fala"),
    STAR("star", "North Star", "Gwiazda północy"),
    PINE("pine", "Green Pine", "Zielona sosna"),
    LANTERN("lantern", "Amber Lantern", "Bursztynowa latarnia"),
    CRANE("crane", "Paper Crane", "Papierowy żuraw"),
    PEAK("peak", "High Peak", "Wysoki szczyt");

    fun label(languageCode: String): String = if (languageCode == "pl") phrasePl else phraseEn

    companion object {
        fun byKey(key: String?): NearbyMatchSymbol = entries.firstOrNull { it.key == key } ?: KITE
    }
}

data class AvatarStackProjection(
    val visible: List<ConfirmedCompanionAvatarDto>,
    val overflowCount: Int,
)

data class GreatCircleArc(
    val points: List<Pair<Double, Double>>, // (lat, lon) normalized across date line smoothly
    val headingDegreesAtMidpoint: Double,
    val crossesDateLine: Boolean,
)

data class FlightExportSpec(
    val name: String,
    val widthPx: Int,
    val heightPx: Int,
    val includesPrivateQr: Boolean = false,
    val includesInvitationLink: Boolean = false,
    val includesBookingCode: Boolean = false,
)

object FlightShareCardModel {
    val LANDSCAPE_EXPORT = FlightExportSpec("landscape", widthPx = 1200, heightPx = 630)
    val STORY_EXPORT = FlightExportSpec("story", widthPx = 1080, heightPx = 1920)

    /** Confirmed companions only; never mix followers into avatar stacks. */
    fun avatarStack(companions: List<ConfirmedCompanionAvatarDto>, maxVisible: Int = 4): AvatarStackProjection {
        val safeMax = maxVisible.coerceAtLeast(1)
        if (companions.size <= safeMax) {
            return AvatarStackProjection(visible = companions, overflowCount = 0)
        }
        return AvatarStackProjection(
            visible = companions.take(safeMax),
            overflowCount = companions.size - safeMax,
        )
    }

    /**
     * Collapses visually duplicate pending invitations for the same canonical leg while keeping
     * all underlying invitation IDs so each sender's independent access decision is preserved.
     */
    fun collapseDuplicates(invitations: List<FlightInvitationCardDto>): List<FlightInvitationCardDto> {
        if (invitations.size <= 1) return invitations
        val grouped = linkedMapOf<String, MutableList<FlightInvitationCardDto>>()
        for (inv in invitations) {
            val legKey = inv.legs.sortedBy { it.scheduledDepartureLocal ?: it.flightId }.joinToString("|") {
                "${it.originIata}-${it.destinationIata}-${it.scheduledDepartureLocal?.take(10).orEmpty()}-${it.flightNumber.replace(" ", "").uppercase()}"
            }
            grouped.getOrPut(legKey) { mutableListOf() }.add(inv)
        }
        return grouped.values.map { list ->
            val primary = list.first()
            if (list.size == 1) primary
            else primary.copy(
                duplicateInvitationIds = list.drop(1).map { it.invitationId },
            )
        }
    }

    /** Safe localized messenger share text fallback. Never includes booking codes, seats or internal IDs. */
    fun messengerFallbackText(
        languageCode: String,
        originCityOrIata: String,
        destinationCityOrIata: String,
        shareUrl: String?,
    ): String {
        val base = when (languageCode.lowercase().take(2)) {
            "pl" -> "Lecę z $originCityOrIata do $destinationCityOrIata. Lecisz ze mną czy chcesz śledzić lot?"
            "de" -> "Ich fliege von $originCityOrIata nach $destinationCityOrIata. Fliegst du mit oder möchtest du den Flug verfolgen?"
            "es" -> "Vuelo de $originCityOrIata a $destinationCityOrIata. ¿Vuelas conmigo o quieres seguir el vuelo?"
            "fr" -> "Je pars en vol de $originCityOrIata à $destinationCityOrIata. Tu voles avec moi ou tu veux suivre le vol ?"
            "it" -> "Volo da $originCityOrIata a $destinationCityOrIata. Voli con me o vuoi seguire il volo?"
            "pt" -> "Vou voar de $originCityOrIata para $destinationCityOrIata. Voas comigo ou queres seguir o voo?"
            else -> "Flying from $originCityOrIata to $destinationCityOrIata. Flying with me or want to follow the flight?"
        }
        return if (shareUrl.isNullOrBlank()) base else "$base\n$shareUrl"
    }

    /** Honest status priority — never invents boarding, safety or coordinates from the clock. */
    fun primaryFactLabel(kind: SharedFlightStatusKind, evidence: StatusEvidenceSource): String = when (kind) {
        SharedFlightStatusKind.PERSONALLY_CONFIRMED -> "personal_confirmed"
        SharedFlightStatusKind.LANDED -> "aircraft_landed"
        SharedFlightStatusKind.CANCELLED -> "cancelled"
        SharedFlightStatusKind.DIVERTED -> "diverted"
        SharedFlightStatusKind.DELAYED -> "delayed"
        SharedFlightStatusKind.IN_FLIGHT -> if (evidence == StatusEvidenceSource.PROVIDER_CONFIRMED) "in_flight_live" else "in_flight_est"
        SharedFlightStatusKind.CONNECTION -> "connection"
        SharedFlightStatusKind.STALE_OR_UNKNOWN -> "stale"
        SharedFlightStatusKind.REVOKED_OR_EXPIRED -> "unavailable"
        SharedFlightStatusKind.SCHEDULED -> "scheduled"
    }

    /**
     * Generates a smooth spherical great-circle arc suitable for polar and antimeridian routes.
     * Always marked illustrative when used without live aircraft telemetry.
     */
    fun illustrativeGreatCircle(
        originLat: Double,
        originLon: Double,
        destLat: Double,
        destLon: Double,
        steps: Int = 36,
    ): GreatCircleArc {
        val lat1 = originLat * PI / 180.0
        val lon1 = originLon * PI / 180.0
        val lat2 = destLat * PI / 180.0
        val lon2 = destLon * PI / 180.0
        val x1 = cos(lat1) * cos(lon1)
        val y1 = cos(lat1) * sin(lon1)
        val z1 = sin(lat1)
        val x2 = cos(lat2) * cos(lon2)
        val y2 = cos(lat2) * sin(lon2)
        val z2 = sin(lat2)
        val dot = (x1 * x2 + y1 * y2 + z1 * z2).coerceIn(-1.0, 1.0)
        val omega = kotlin.math.acos(dot)
        val sinOmega = sin(omega)

        val points = mutableListOf<Pair<Double, Double>>()
        var crossesDateLine = false
        var prevLon: Double? = null
        val safeSteps = steps.coerceAtLeast(2)
        for (i in 0..safeSteps) {
            val f = i.toDouble() / safeSteps
            val (px, py, pz) = if (sinOmega < 1e-6) {
                Triple(x1 * (1 - f) + x2 * f, y1 * (1 - f) + y2 * f, z1 * (1 - f) + z2 * f)
            } else {
                val a = sin((1 - f) * omega) / sinOmega
                val b = sin(f * omega) / sinOmega
                Triple(a * x1 + b * x2, a * y1 + b * y2, a * z1 + b * z2)
            }
            val lat = atan2(pz, sqrt(px * px + py * py)) * 180.0 / PI
            val lon = atan2(py, px) * 180.0 / PI
            if (prevLon != null && kotlin.math.abs(lon - prevLon) > 180.0) {
                crossesDateLine = true
            }
            prevLon = lon
            points += lat to lon
        }
        val mid = safeSteps / 2
        val pA = points[(mid - 1).coerceAtLeast(0)]
        val pB = points[(mid + 1).coerceAtMost(safeSteps)]
        var dLon = pB.second - pA.second
        if (dLon > 180.0) dLon -= 360.0
        if (dLon < -180.0) dLon += 360.0
        val heading = (atan2(dLon, pB.first - pA.first) * 180.0 / PI + 360.0) % 360.0
        return GreatCircleArc(points, heading, crossesDateLine)
    }

    /** Formats a safe route label for previews and share sheets. */
    fun routeSummary(legs: List<ShareableFlightLegDto>): String {
        if (legs.isEmpty()) return ""
        val first = legs.first()
        val last = legs.last()
        return if (legs.size == 1) {
            "${first.originIata} → ${first.destinationIata}"
        } else {
            val codes = listOf(first.originIata) + legs.map { it.destinationIata }
            codes.joinToString(" → ")
        }.also { check(last.destinationIata.isNotBlank()) }
    }
}
