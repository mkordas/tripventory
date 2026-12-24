package io.tripventory.geography.imports

import io.tripventory.imports.domain.Rfc4180Parser

data class OurAirportsRunwayCoordinates(
    val latitudeDegrees: Double,
    val longitudeDegrees: Double,
)

data class OurAirportsRunwayEnd(
    val designator: String?,
    val coordinates: OurAirportsRunwayCoordinates?,
    val elevationMeters: Double?,
    val trueHeadingDegrees: Double?,
    val displacedThresholdMeters: Double?,
)

data class OurAirportsRunwayRow(
    val rowId: String,
    val airportIdent: String,
    val lengthMeters: Double?,
    val widthMeters: Double?,
    val surface: String?,
    val lighted: Boolean?,
    val closed: Boolean?,
    val sourceEdition: String,
    val lowEnd: OurAirportsRunwayEnd?,
    val highEnd: OurAirportsRunwayEnd?,
)

object OurAirportsRunwayRowDecoder {
    private val requiredColumns = setOf(
        "id", "airport_ident", "length_ft", "width_ft", "surface", "lighted", "closed",
        "le_ident", "le_latitude_deg", "le_longitude_deg", "le_elevation_ft", "le_heading_degt",
        "le_displaced_threshold_ft", "he_ident", "he_latitude_deg", "he_longitude_deg",
        "he_elevation_ft", "he_heading_degt", "he_displaced_threshold_ft",
    )

    fun decode(csv: String, sourceEdition: String): List<OurAirportsRunwayRow> {
        require(sourceEdition.isNotBlank()) { "Runway source edition is required" }
        val records = Rfc4180Parser.parse(csv)
        require(records.isNotEmpty()) { "Runway CSV must contain a header" }
        val headers = records.first().values.map { it.trim().lowercase() }
        val missing = requiredColumns - headers.toSet()
        require(missing.isEmpty()) { "Runway CSV is missing columns: ${missing.joinToString(", ")}" }
        val index = headers.withIndex().associate { (position, header) -> header to position }

        fun cell(record: io.tripventory.imports.domain.CsvRecord, key: String): String =
            record.values.getOrNull(index[key] ?: -1)?.trim().orEmpty()

        fun feetToMeters(value: String): Double? =
            value.toDoubleOrNull()
                ?.takeIf { !it.isInfinite() && !it.isNaN() }
                ?.times(0.3048)

        fun boolean(value: String): Boolean? = when (value) {
            "0" -> false
            "1" -> true
            else -> null
        }

        fun heading(value: String): Double? =
            value.toDoubleOrNull()
                ?.takeIf { !it.isInfinite() && !it.isNaN() && it in 0.0..360.0 }

        fun coordinates(latitude: String, longitude: String): OurAirportsRunwayCoordinates? {
            val lat = latitude.toDoubleOrNull()
                ?.takeIf { !it.isInfinite() && !it.isNaN() && it in -90.0..90.0 }
                ?: return null
            val lon = longitude.toDoubleOrNull()
                ?.takeIf { !it.isInfinite() && !it.isNaN() && it in -180.0..180.0 }
                ?: return null
            return OurAirportsRunwayCoordinates(lat, lon)
        }

        fun end(prefix: String, record: io.tripventory.imports.domain.CsvRecord): OurAirportsRunwayEnd? {
            val designator = cell(record, "${prefix}_ident").takeIf(String::isNotBlank)
            val elevation = feetToMeters(cell(record, "${prefix}_elevation_ft"))
            val trueHeading = heading(cell(record, "${prefix}_heading_degt"))
            val threshold = feetToMeters(cell(record, "${prefix}_displaced_threshold_ft"))
            val runwayCoordinates = coordinates(
                cell(record, "${prefix}_latitude_deg"),
                cell(record, "${prefix}_longitude_deg"),
            )
            if (designator == null && runwayCoordinates == null && elevation == null && trueHeading == null && threshold == null) return null
            return OurAirportsRunwayEnd(designator, runwayCoordinates, elevation, trueHeading, threshold)
        }

        return records.drop(1).map { record ->
            OurAirportsRunwayRow(
                rowId = cell(record, "id"),
                airportIdent = cell(record, "airport_ident"),
                lengthMeters = feetToMeters(cell(record, "length_ft")),
                widthMeters = feetToMeters(cell(record, "width_ft")),
                surface = cell(record, "surface").takeIf(String::isNotBlank),
                lighted = boolean(cell(record, "lighted")),
                closed = boolean(cell(record, "closed")),
                sourceEdition = sourceEdition,
                lowEnd = end("le", record),
                highEnd = end("he", record),
            )
        }
    }
}
