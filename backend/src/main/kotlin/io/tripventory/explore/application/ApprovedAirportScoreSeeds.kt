package io.tripventory.explore.application

import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import org.springframework.core.io.ClassPathResource

internal object ApprovedAirportScoreSeeds {
    const val REVIEWED_ON = "2026-12-25"
    const val REVIEW_REFERENCE = "TV-1033 current Changi calibration anchor v0.4 (TV-1048)"
    private const val RESOURCE = "catalogue/approved-airport-score-seeds.tsv"
    private const val HEADER =
        "place_key\tpreview_id_override\tdecision\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale"
    private val iataPattern = Regex("[A-Z0-9]{3}")

    val entries: List<Entry> by lazy {
        val lines = ClassPathResource(RESOURCE).inputStream.bufferedReader(Charsets.UTF_8).use { it.readLines() }
        parse(lines)
    }

    data class Entry(
        val iata: String,
        val score: SightScore,
        val reviewedOn: String = REVIEWED_ON,
        val reviewReference: String = REVIEW_REFERENCE,
    )

    fun parse(lines: List<String>): List<Entry> {
        require(lines.firstOrNull() == HEADER && lines.size in 2..501)
        val rows = lines.drop(1).map { line ->
            val cells = line.split('\t')
            require(cells.size == 10 && cells[2].isNotBlank())
            val namespace = cells[0].substringBefore(':')
            val iata = cells[0].substringAfter(':', "")
            require(namespace == "airport" && iataPattern.matches(iata)) { "Invalid airport score place key: ${cells[0]}" }
            require(cells[1].isEmpty()) { "Airport score preview overrides are not supported" }
            require(cells[8].length <= 512 && cells[9].length <= 800)
            require(cells[8].startsWith("https://") || cells[8].startsWith("catalogue:"))
            Entry(
                iata = iata,
                score = SightScore(
                    cells[3].toInt(), cells[4].toInt(), cells[5].toInt(), cells[6].toInt(), cells[7].toInt(),
                    rationale = cells[9], source = cells[8], status = SightScoreStatus.REVIEWED,
                    methodology = PublishedScoreMethodology.forReviewReference(REVIEW_REFERENCE),
                    publicExplanations = PublicScoreExplanations.forSubject(cells[0]),
                ),
            )
        }
        require(rows.map { it.iata }.distinct().size == rows.size) { "Duplicate airport score seed" }
        return rows
    }
}
