package io.tripventory.motion.application.catalogue

import io.tripventory.shared.domain.motion.MotionClaimScope
import io.tripventory.shared.domain.motion.MotionDistanceKind
import io.tripventory.shared.domain.motion.MotionDurationMeasure
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionSuperlativeClaim
import io.tripventory.shared.domain.motion.MotionTimeBasis
import java.time.LocalDate

/**
 * Strict parser for `catalogue/motion-public-route-facts.tsv` (TV-1252).
 * Kept separate from [PublicFactCatalogue] so the existing 26-column catalogue contract stays unchanged.
 */
object PublicRouteFactCatalogue {
    private const val FILE = "motion-public-route-facts.tsv"
    val header = listOf(
        "subject", "attribute", "kind", "valueType", "n", "unit", "scope", "label", "labelKey", "methodKey", "version",
        "sourceUrl", "sourceName", "asOf", "license", "credit", "timeSensitive", "approval",
        "verification", "rightsEvidenceUrl", "methodology", "reviewReference", "rightsApproved", "rightsNotes",
        "originAirportIdent", "destinationAirportIdent", "distanceMethod", "sourceDate",
        "scheduleStatus", "timetableSourceDate", "validFrom", "validTo", "timetableSourceUrl",
        "durationSeconds", "timeBasis", "maxListingAgeDays",
        "superlative", "claimScope", "reviewedGlobalScope", "scopeId", "currentCommercialRanking",
        "worldwideTitleKey", "scopedTitleKey",
        "originGeometrySha256", "destinationGeometrySha256", "syntheticFixture",
    )

    fun parse(text: String): List<PublicFactRecord> {
        val lines = text.lineSequence().mapIndexed { i, l -> (i + 1) to l.trimEnd('\r') }
            .filter { it.second.isNotBlank() && !it.second.startsWith("#") }.toList()
        require(lines.isNotEmpty()) { "Missing $FILE header" }
        require(lines.first().second.split('\t') == header) { "Unexpected $FILE header" }
        val seen = HashSet<String>()
        return lines.drop(1).map { (no, line) ->
            val c = line.split('\t')
            require(c.size == header.size) { "$FILE row $no: expected ${header.size} columns" }
            fun bad(what: String): Nothing = throw IllegalArgumentException("$FILE row $no: $what")
            fun optDate(idx: Int, name: String): LocalDate? =
                c[idx].trim().takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrElse { bad("bad $name") } }
            fun reqBool(idx: Int, name: String): Boolean = when (c[idx].trim()) {
                "true" -> true
                "false" -> false
                else -> bad("bad $name")
            }
            fun optLong(idx: Int, name: String): Long? =
                c[idx].trim().takeIf { it.isNotEmpty() }?.let { it.toLongOrNull() ?: bad("bad $name") }

            val subject = c[0].trim().ifEmpty { bad("missing subject") }
            if (!subject.startsWith("route:")) bad("subject must start with route:")
            val scope = runCatching { MotionFactScopeKind.valueOf(c[6].trim()) }.getOrElse { bad("bad scope") }
            if (scope == MotionFactScopeKind.YEAR) bad("YEAR scope not allowed for public route facts")

            val route = PublicRouteEvidence(
                originAirportIdent = c[24].trim().ifEmpty { bad("missing originAirportIdent") },
                destinationAirportIdent = c[25].trim().ifEmpty { bad("missing destinationAirportIdent") },
                distanceMethod = runCatching { MotionDistanceKind.valueOf(c[26].trim()) }.getOrElse { bad("bad distanceMethod") },
                sourceDate = runCatching { LocalDate.parse(c[27].trim()) }.getOrElse { bad("bad sourceDate") },
                schedule = RouteScheduleValidity(
                    status = runCatching { RouteScheduleStatus.valueOf(c[28].trim()) }.getOrElse { bad("bad scheduleStatus") },
                    timetableSourceDate = optDate(29, "timetableSourceDate"),
                    validFrom = optDate(30, "validFrom"),
                    validTo = optDate(31, "validTo"),
                    timetableSourceUrl = c[32].trim(),
                    duration = MotionDurationMeasure(
                        seconds = optLong(33, "durationSeconds"),
                        basis = runCatching { MotionTimeBasis.valueOf(c[34].trim()) }.getOrElse { bad("bad timeBasis") },
                    ),
                    maxListingAgeDays = c[35].trim().takeIf { it.isNotEmpty() }?.let {
                        it.toLongOrNull() ?: bad("bad maxListingAgeDays")
                    } ?: RouteScheduleValidity.DEFAULT_TIMETABLE_MAX_AGE_DAYS,
                ),
                qualification = RouteClaimQualification(
                    superlative = runCatching { MotionSuperlativeClaim.valueOf(c[36].trim()) }.getOrElse { bad("bad superlative") },
                    claimScope = runCatching { MotionClaimScope.valueOf(c[37].trim()) }.getOrElse { bad("bad claimScope") },
                    reviewedGlobalScope = reqBool(38, "reviewedGlobalScope"),
                    scopeId = c[39].trim().takeIf { it.isNotEmpty() },
                    currentCommercialRanking = reqBool(40, "currentCommercialRanking"),
                    worldwideTitleKey = c[41].trim().takeIf { it.isNotEmpty() },
                    scopedTitleKey = c[42].trim().takeIf { it.isNotEmpty() },
                ),
                originGeometrySha256 = c[43].trim(),
                destinationGeometrySha256 = c[44].trim(),
                syntheticFixture = reqBool(45, "syntheticFixture"),
            )

            val record = PublicFactRecord(
                subject = subject,
                attribute = c[1].trim().ifEmpty { bad("missing attribute") },
                kind = runCatching { MotionFactKind.valueOf(c[2].trim()) }.getOrElse { bad("bad kind") },
                valueType = runCatching { PublicFactValueType.valueOf(c[3].trim()) }.getOrElse { bad("bad valueType") },
                n = optLong(4, "n"),
                of = null,
                unit = c[5].trim().takeIf { it.isNotEmpty() },
                scope = scope,
                label = c[7].trim().ifEmpty { bad("missing label") },
                labelKey = c[8].trim(),
                methodKey = c[9].trim(),
                version = c[10].trim(),
                sourceUrl = c[11].trim(),
                sourceName = c[12].trim().ifEmpty { bad("missing sourceName") },
                asOf = runCatching { LocalDate.parse(c[13].trim()) }.getOrElse { bad("bad asOf") },
                license = c[14].trim(),
                credit = c[15].trim(),
                timeSensitive = reqBool(16, "timeSensitive"),
                approval = runCatching { PublicFactApproval.valueOf(c[17].trim()) }.getOrElse { bad("bad approval") },
                verification = runCatching { PublicFactVerification.valueOf(c[18].trim()) }.getOrElse { bad("bad verification") },
                rightsEvidenceUrl = c[19].trim(),
                methodology = c[20].trim(),
                reviewReference = c[21].trim(),
                rightsApproved = reqBool(22, "rightsApproved"),
                rightsNotes = c[23].trim(),
                route = route,
            )
            require('|' !in record.subject && '|' !in record.attribute) { "$FILE row $no: invalid key" }
            require(record.hasValidValueShape()) { "$FILE row $no: inconsistent value columns" }
            require(seen.add(record.canonicalKey)) { "$FILE row $no: duplicate ${record.canonicalKey}" }
            record
        }
    }

    /** The shipped public route catalogue (pending synthetic examples until OD-13 review). */
    fun load(): List<PublicFactRecord> =
        parse(requireNotNull(PublicRouteFactCatalogue::class.java.getResourceAsStream("/catalogue/$FILE")) { "Missing $FILE" }
            .use { it.readBytes().decodeToString() })
}
