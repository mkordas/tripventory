package io.tripventory.geography.imports

import io.tripventory.imports.domain.CsvRecord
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

    /**
     * Structural ambiguity (duplicate columns, unequal record widths or missing identity) invalidates
     * the input. An individual missing or invalid measurement remains nullable instead.
     */
    fun decode(csv: String, sourceEdition: String): List<OurAirportsRunwayRow> {
        require(sourceEdition.isNotBlank()) { "Runway source edition is required" }
        val records = Rfc4180Parser.parse(csv.removePrefix("\uFEFF"))
        require(records.isNotEmpty()) { "Runway CSV must contain a header" }
        val headers = records.first().values.map { it.trim().lowercase() }
        val duplicates = headers.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        require(duplicates.isEmpty()) { "Runway CSV contains duplicate columns: ${duplicates.joinToString(", ")}" }
        val missing = requiredColumns - headers.toSet()
        require(missing.isEmpty()) { "Runway CSV is missing columns: ${missing.joinToString(", ")}" }
        val index = headers.withIndex().associate { (position, header) -> header to position }

        fun cell(record: CsvRecord, key: String): String =
            record.values[index.getValue(key)].trim()

        fun feetToMeters(value: String, valid: (Double) -> Boolean = { true }): Double? =
            value.toDoubleOrNull()
                ?.takeIf { it.isFinite() && valid(it) }
                ?.times(0.3048)

        fun boolean(value: String): Boolean? = when (value) {
            "0" -> false
            "1" -> true
            else -> null
        }

        fun heading(value: String): Double? =
            value.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in 0.0..360.0 }

        fun coordinates(latitude: String, longitude: String): OurAirportsRunwayCoordinates? {
            val lat = latitude.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in -90.0..90.0 }
                ?: return null
            val lon = longitude.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in -180.0..180.0 }
                ?: return null
            return OurAirportsRunwayCoordinates(lat, lon)
        }

        fun end(prefix: String, record: CsvRecord): OurAirportsRunwayEnd? {
            val designator = cell(record, "${prefix}_ident")
            val latitude = cell(record, "${prefix}_latitude_deg")
            val longitude = cell(record, "${prefix}_longitude_deg")
            val elevation = cell(record, "${prefix}_elevation_ft")
            val trueHeading = cell(record, "${prefix}_heading_degt")
            val threshold = cell(record, "${prefix}_displaced_threshold_ft")
            if (listOf(designator, latitude, longitude, elevation, trueHeading, threshold).all(String::isBlank)) return null
            return OurAirportsRunwayEnd(
                designator = designator.takeIf(String::isNotBlank),
                coordinates = coordinates(latitude, longitude),
                elevationMeters = feetToMeters(elevation),
                trueHeadingDegrees = heading(trueHeading),
                displacedThresholdMeters = feetToMeters(threshold) { it >= 0.0 },
            )
        }

        return records.drop(1).map { record ->
            require(record.values.size == headers.size) {
                "Runway CSV record ${record.rowNumber} has ${record.values.size} fields; expected ${headers.size}"
            }
            val rowId = cell(record, "id")
            val airportIdent = cell(record, "airport_ident")
            require(rowId.isNotBlank() && airportIdent.isNotBlank()) {
                "Runway CSV record ${record.rowNumber} is missing id or airport_ident"
            }
            OurAirportsRunwayRow(
                rowId = rowId,
                airportIdent = airportIdent,
                lengthMeters = feetToMeters(cell(record, "length_ft")) { it > 0.0 },
                widthMeters = feetToMeters(cell(record, "width_ft")) { it > 0.0 },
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
