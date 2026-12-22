package io.tripventory.explore.application

import io.tripventory.shared.api.CandidatePreviewPlaceDto
import org.springframework.core.io.ClassPathResource

/** Exact, independently researched visitor locations not supplied by the general research catalogue. */
internal object OfficialSightPoints {
    private const val HEADER = "subject_id\tname\tcountries\tcategory\tlatitude\tlongitude\tcoordinate_source"
    private val idPattern = Regex("(?:sight|curated):[a-z0-9]+(?:-[a-z0-9]+)*")
    private val countryPattern = Regex("[A-Z]{3}")
    private val categories = setOf("LANDMARK", "NATURAL_SITE", "MIXED_SITE", "CAVE", "CANYON", "WATERFALL", "PEAK")

    val bySubjectId: Map<String, CandidatePreviewPlaceDto> by lazy {
        val rows = ClassPathResource("catalogue/official-sight-points.tsv").inputStream
            .bufferedReader(Charsets.UTF_8).use { parse(it.readLines()) }
        val scoredSubjects = ApprovedSightScoreSeeds.entries.mapTo(hashSetOf()) { it.subjectId }
        require(rows.keys.all { it in scoredSubjects }) { "Official visitor point has no corresponding editorial score" }
        rows
    }

    fun parse(lines: List<String>): Map<String, CandidatePreviewPlaceDto> {
        require(lines.firstOrNull() == HEADER && lines.size in 1..5001)
        val rows = lines.drop(1).map { line ->
            val cells = line.split('\t')
            require(cells.size == 7 && cells.none { it.isBlank() || it != it.trim() })
            val (subjectId, name, territories, category, latitude) = cells
            val longitude = cells[5]
            val countries = territories.split('|')
            require(idPattern.matches(subjectId) && category in categories)
            require(countries == countries.distinct().sorted() && countries.all(countryPattern::matches))
            val source = java.net.URI.create(cells[6])
            require(source.scheme == "https" && !source.host.isNullOrBlank() && source.userInfo == null)
            subjectId to CandidatePreviewPlaceDto(
                id = subjectId.substringAfter(':'), name = name, countries = countries, categoryCode = category,
                latitude = latitude.toDouble(), longitude = longitude.toDouble(),
            )
        }
        require(rows.map { it.first }.distinct().size == rows.size) { "Duplicate official visitor point" }
        return rows.toMap()
    }
}
