package io.tripventory.compose.explore

import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import io.tripventory.shared.api.SightScore

/** Owner-imported editorial overlay. This file is never requested or uploaded by the app. */
internal object PrivateSightScorePilot {
    const val MAX_BYTES = 512L * 1024
    private const val HEADER = "id\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale"

    fun parse(text: String): Map<String, SightScore> {
        require(text.length <= MAX_BYTES)
        val lines = text.removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.iterator()
        require(lines.hasNext() && lines.next() == HEADER)
        return buildMap {
            for (line in lines) {
                val cols = line.split('\t')
                require(cols.size == 8 && size < 5000 && cols[0].matches(Regex("[a-z0-9]+(?:-[a-z0-9]+)*")))
                require(cols[6].startsWith("https://") || cols[6].startsWith("catalogue:"))
                require(cols[6].length <= 512 && cols[7].length <= 800)
                val rating = SightScore(
                    cols[1].toInt(), cols[2].toInt(), cols[3].toInt(), cols[4].toInt(), cols[5].toInt(),
                    rationale = cols[7], source = cols[6],
                )
                require(put(cols[0], rating) == null)
            }
            require(isNotEmpty())
        }
    }

    /** Join by exact research ID, never by alias, location or canonical rank. */
    fun apply(snapshot: CandidatePreviewSnapshotDto, pilot: Map<String, SightScore>): CandidatePreviewSnapshotDto {
        if (pilot.isEmpty()) return snapshot.withoutPilotScores()
        return snapshot.copy(places = snapshot.places.map { it.copy(score = pilot[it.id]) })
    }
}
