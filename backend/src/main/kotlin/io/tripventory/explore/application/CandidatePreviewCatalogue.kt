package io.tripventory.explore.application

import io.tripventory.shared.api.CandidatePreviewPlaceDto
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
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
            )
        }.toList()
        // A new namespace invalidates the previously score-bearing response revision.
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("candidate-preview-geometry-only-v1".encodeToByteArray())
        digest.update(0.toByte())
        val revision = HexFormat.of().formatHex(digest.digest(bytes))
        return CandidatePreviewSnapshotDto(revision, places)
    }
}
