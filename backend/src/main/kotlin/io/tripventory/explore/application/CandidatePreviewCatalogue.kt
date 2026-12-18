package io.tripventory.explore.application

import io.tripventory.shared.api.CandidatePreviewPlaceDto
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import io.tripventory.shared.api.SightScore
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.util.HexFormat

/** Preview-only reference data: never imports a GeoEntity, set membership or visit boundary. */
@Component
class CandidatePreviewCatalogue {
    val snapshot: CandidatePreviewSnapshotDto = load()

    private fun load(): CandidatePreviewSnapshotDto {
        val bytes = ClassPathResource("catalogue/candidate-preview.tsv").inputStream.use { it.readBytes() }
        val scoreBytes = ClassPathResource("catalogue/sight-score-pilot-v03.tsv").inputStream.use { it.readBytes() }
        val scores = loadScores(scoreBytes)
        val lines = bytes.toString(Charsets.UTF_8).lineSequence().filter { it.isNotBlank() }.iterator()
        require(lines.next() == "id\tname\tcountries\tcategory\tlatitude\tlongitude\tcanonical_identity\taliases")
        val places = lines.asSequence().map { line ->
            val columns = line.split('\t')
            require(columns.size == 8) { "Invalid candidate preview row" }
            CandidatePreviewPlaceDto(
                id = columns[0], name = columns[1], countries = columns[2].split('|'),
                categoryCode = columns[3], latitude = columns[4].toDouble(), longitude = columns[5].toDouble(),
                canonicalIdentity = columns[6].ifBlank { null },
                aliases = columns[7].split('|').filter { it.isNotBlank() },
                score = scores[columns[0]],
            )
        }.toList()
        // Retain pilot judgments if an editorial nomination leaves the current shortlist.
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes)
        digest.update(0.toByte())
        val revision = HexFormat.of().formatHex(digest.digest(scoreBytes))
        return CandidatePreviewSnapshotDto(revision, places)
    }

    private fun loadScores(bytes: ByteArray): Map<String, SightScore> {
        val lines = bytes.toString(Charsets.UTF_8).lineSequence().filter { it.isNotBlank() }.iterator()
        require(lines.next() == "id\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale")
        return buildMap {
            for (line in lines) {
                val cols = line.split('\t')
                require(cols.size == 8)
                val score = SightScore(cols[1].toInt(), cols[2].toInt(), cols[3].toInt(), cols[4].toInt(),
                    cols[5].toInt(), rationale = cols[7], source = cols[6])
                require(put(cols[0], score) == null) { "Duplicate pilot score: ${cols[0]}" }
            }
        }
    }
}
