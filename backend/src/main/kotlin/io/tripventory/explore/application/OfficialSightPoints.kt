package io.tripventory.explore.application

import io.tripventory.shared.api.CandidatePreviewPlaceDto

/** Exact, independently researched visitor locations not supplied by the general research catalogue. */
internal object OfficialSightPoints {
    private const val HEADER = "subject_id\tname\tcountries\tcategory\tlatitude\tlongitude\tcoordinate_source"
    private val idPattern = Regex("(?:sight|curated):[a-z0-9]+(?:-[a-z0-9]+)*")
    private val countryPattern = Regex("[A-Z]{3}")
    private val categories = setOf("LANDMARK", "NATURAL_SITE", "MIXED_SITE", "CAVE", "CANYON", "WATERFALL", "PEAK")

    /** Reviewed UNKNOWN outcomes retain exact visitor geometry without entering the scored ranking. */
    val explicitlyUnscoredSubjects: Set<String> by lazy {
        val lines = CatalogueShards.readTable(
            "catalogue/official-sight-unscored.tsv", "catalogue/sight-unscored", "subject_id",
        ) { it }
        val subjects = lines.drop(1)
        require(subjects.all(idPattern::matches) && subjects.distinct().size == subjects.size) {
            "Invalid or duplicate explicitly unscored visitor subject"
        }
        subjects.toSet()
    }

    val bySubjectId: Map<String, CandidatePreviewPlaceDto> by lazy {
        val rows = parse(
            CatalogueShards.readTable(
                "catalogue/official-sight-points.tsv", "catalogue/sight-points", HEADER,
            ) { it.substringBefore('\t') },
        )
        val scoredSubjects = ApprovedSightScoreSeeds.entries.mapTo(hashSetOf()) { it.subjectId }
        require(rows.keys - scoredSubjects == explicitlyUnscoredSubjects) {
            "Official visitor point must have an editorial score or an explicit reviewed UNKNOWN outcome"
        }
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
