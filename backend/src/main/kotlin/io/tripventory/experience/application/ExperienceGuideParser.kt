package io.tripventory.experience.application

import java.net.URI
import java.time.LocalDate
import java.time.ZoneOffset

/** One validated catalogue row. Null means unknown; sets are null when empty. Keys are not yet resolved. */
data class ExperienceRecord(
    val shard: String,
    val attractionKey: String,
    val bestMonths: String?,
    val avoidMonths: String?,
    val bestTimeOfDay: String?,
    val typicalDurationMin: String?,
    val signatureExperienceKey: String?,
    val signatureConditions: List<String>?,
    val weatherSensitivity: String?,
    val crowdSensitivity: String?,
    val reservation: String?,
    val access: List<String>?,
    val detourWorthiness: String?,
    val photoTipKey: String?,
    val sourceUrls: List<String>,
    val verifiedOn: LocalDate,
)

/**
 * Strict parser for the TSV shards under catalogue/experience (TV-1035). Pure: it takes shard text by file base name
 * and never reads resources, so every grammar rule has a direct negative test.
 * Throws [IllegalArgumentException] naming the shard and the offending value.
 */
object ExperienceGuideParser {
    const val HEADER =
        "attraction_id\tbest_months\tavoid_months\tbest_time_of_day\ttypical_duration_min\tsignature_experience\t" +
            "signature_conditions\tweather_sensitivity\tcrowd_sensitivity\treservation\taccess\tdetour_worthiness\t" +
            "photo_tip\tsource\tverified_on"
    const val MAX_SHARD_BYTES = 512 * 1024
    private const val COLUMNS = 15

    private val TIME_OF_DAY = setOf("OPENING", "MORNING", "MIDDAY", "AFTERNOON", "GOLDEN_HOUR", "NIGHT", "ANY")
    private val CONDITIONS = setOf("CLEAR_SKY", "SUN_ANGLE", "HIGH_WATER", "LOW_WATER", "SNOW", "NIGHT_SKY", "NONE")
    private val SENSITIVITY = setOf("LOW", "MEDIUM", "HIGH")
    private val RESERVATION = setOf("NONE", "RECOMMENDED", "REQUIRED", "GUIDED_ONLY")
    private val ACCESS = setOf("STEPS", "STEEP", "ALTITUDE", "BOAT", "PERMIT", "LONG_WALK", "ROAD_ONLY")
    private val DETOUR = setOf("DESTINATION", "WORTH_A_DETOUR", "IF_NEARBY", "NICHE")

    private val MONTH_TOKEN = Regex("(\\d{1,2})(?:-(\\d{1,2}))?")
    private val DURATION = Regex("(\\d+)-(\\d+)")
    private val KEY = Regex("[a-z0-9]+(\\.[a-z0-9]+)*")
    private val ID = Regex("[a-z0-9]+(-[a-z0-9]+)*|unesco-[0-9]+")

    /**
     * Parses every shard. [shards] maps shard base name (for example `anchors`) to its text, in file-name order.
     * A place may appear in only one row across all shards; a duplicate names both shards.
     */
    fun parse(shards: Map<String, String>, today: LocalDate = LocalDate.now(ZoneOffset.UTC)): Map<String, ExperienceRecord> =
        parseCatalogue(shards, today).records

    internal data class CatalogueRows(val owners: Map<String, String>, val records: Map<String, ExperienceRecord>)

    internal fun parseCatalogue(
        shards: Map<String, String>,
        today: LocalDate = LocalDate.now(ZoneOffset.UTC),
    ): CatalogueRows {
        val result = linkedMapOf<String, ExperienceRecord>()
        val owner = linkedMapOf<String, String>()
        shards.forEach { (shard, text) ->
            require(text.toByteArray(Charsets.UTF_8).size <= MAX_SHARD_BYTES) { "Shard $shard exceeds 512 KB" }
            val lines = text.lines().filter { it.isNotBlank() }
            require(lines.firstOrNull() == HEADER) { "Unexpected header in $shard.tsv" }
            lines.drop(1).forEach { line ->
                val cols = line.split('\t')
                require(cols.size == COLUMNS) { "Expected $COLUMNS columns in $shard.tsv: '$line'" }
                val id = cols[0]
                require(id.matches(ID)) { "Invalid attraction_id '$id' in $shard.tsv" }
                val previous = owner.putIfAbsent(id, shard)
                require(previous == null) { "Attraction '$id' appears in both $previous.tsv and $shard.tsv" }
                parseRow(shard, cols, today)?.let { result[id] = it }
            }
        }
        return CatalogueRows(owner, result)
    }

    private fun parseRow(shard: String, cols: List<String>, today: LocalDate): ExperienceRecord? {
        val id = cols[0]
        val fields = cols.subList(1, 13)
        // A row with no data field is no verified information and is skipped (the place answers 204).
        if (fields.all { it.isEmpty() }) return null

        val sourceText = cols[13]
        val verifiedText = cols[14]
        require(sourceText.isNotEmpty() && verifiedText.isNotEmpty()) {
            "Row '$id' in $shard.tsv has data but no source and verified_on"
        }
        val sources = sourceText.split('|').onEach { u ->
            val uri = URI.create(u)
            require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
                (uri.port == -1 || uri.port in 1..65535)
            ) { "Source for '$id' must be https URLs: '$u'" }
        }
        val verifiedOn = runCatching { LocalDate.parse(verifiedText) }
            .getOrElse { throw IllegalArgumentException("Bad verified_on '$verifiedText' for '$id'", it) }
        require(!verifiedOn.isAfter(today)) { "verified_on '$verifiedText' for '$id' is in the future" }

        fun single(field: String, value: String, allowed: Set<String>): String? =
            value.takeIf { it.isNotEmpty() }?.also {
                require(!it.contains('|') && it in allowed) { "Bad $field '$it' for '$id' in $shard.tsv" }
            }

        fun set(field: String, value: String, allowed: Set<String>): List<String>? =
            value.takeIf { it.isNotEmpty() }?.let { v ->
                val parts = v.split('|')
                require(parts.all { it in allowed }) { "Bad $field '$v' for '$id' in $shard.tsv" }
                require(parts == parts.sorted() && parts.toSet().size == parts.size) {
                    "$field for '$id' must be sorted and unique: '$v'"
                }
                parts
            }

        fun key(field: String, value: String): String? =
            value.takeIf { it.isNotEmpty() }?.also {
                require(it.matches(KEY)) { "Bad $field key '$it' for '$id' in $shard.tsv" }
            }

        val best = fields[0].ifEmpty { null }
        val avoid = fields[1].ifEmpty { null }
        val covered = BooleanArray(13)
        best?.let { validateMonths("best_months", it, id, shard, covered) }
        avoid?.let { validateMonths("avoid_months", it, id, shard, covered) }
        val conditions = set("signature_conditions", fields[5], CONDITIONS)
        if (conditions != null) {
            require("NONE" !in conditions || conditions.size == 1) { "NONE must stand alone for '$id' in $shard.tsv" }
            require("HIGH_WATER" !in conditions || "LOW_WATER" !in conditions) {
                "Conflicting water levels for '$id' in $shard.tsv"
            }
        }

        return ExperienceRecord(
            shard = shard,
            attractionKey = id,
            bestMonths = best,
            avoidMonths = avoid,
            bestTimeOfDay = single("best_time_of_day", fields[2], TIME_OF_DAY),
            typicalDurationMin = fields[3].takeIf { it.isNotEmpty() }?.also { validateDuration(it, id, shard) },
            signatureExperienceKey = key("signature_experience", fields[4]),
            signatureConditions = conditions,
            weatherSensitivity = single("weather_sensitivity", fields[6], SENSITIVITY),
            crowdSensitivity = single("crowd_sensitivity", fields[7], SENSITIVITY),
            reservation = single("reservation", fields[8], RESERVATION),
            access = set("access", fields[9], ACCESS),
            detourWorthiness = single("detour_worthiness", fields[10], DETOUR),
            photoTipKey = key("photo_tip", fields[11]),
            sourceUrls = sources,
            verifiedOn = verifiedOn,
        )
    }

    /** Month ranges `m-m` or `m`, comma-separated, months 1-12; a wrap such as `11-2` is allowed; no month repeats. */
    private fun validateMonths(field: String, value: String, id: String, shard: String, covered: BooleanArray) {
        value.split(',').forEach { token ->
            val match = requireNotNull(MONTH_TOKEN.matchEntire(token)) { "Bad $field '$token' for '$id' in $shard.tsv" }
            val start = match.groupValues[1].toInt()
            val end = match.groupValues[2].ifEmpty { null }?.toInt() ?: start
            require(start in 1..12 && end in 1..12) { "Month out of range in $field for '$id' in $shard.tsv" }
            var month = start
            while (true) {
                require(!covered[month]) { "Overlapping $field for '$id' in $shard.tsv" }
                covered[month] = true
                if (month == end) break
                month = month % 12 + 1
            }
        }
    }

    /** `a-b` with `0 < a <= b <= 1440`. */
    private fun validateDuration(value: String, id: String, shard: String) {
        val match = requireNotNull(DURATION.matchEntire(value)) { "Bad typical_duration_min '$value' for '$id' in $shard.tsv" }
        val a = match.groupValues[1].toInt()
        val b = match.groupValues[2].toInt()
        require(a > 0 && a <= b && b <= 1440) { "typical_duration_min '$value' out of range for '$id' in $shard.tsv" }
    }
}
