package io.tripventory.compose.art

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Synthetic positive-path data for tests of the validator and recognition protocol.
 *
 * Never changes the checked-in evidence or claims to perform a visual review.
 * The standalone CI place-art validator still checks real evidence against the
 * active renderer, independently of these temporary test editions.
 */
internal fun copySyntheticReviewedFixtures(repoRoot: File, tmpRoot: File): File {
    val source = File(repoRoot, "catalogue-art/fixtures").canonicalFile
    val target = File(tmpRoot, "fixtures").canonicalFile
    require(!target.toPath().startsWith(repoRoot.canonicalFile.toPath())) {
        "Synthetic review data must live outside the repository"
    }
    check(!target.exists()) { "Expected a new temporary fixture directory" }
    check(source.copyRecursively(target))
    // Positive-path protocol tests require reviewed drawings regardless of the
    // real fixture review lifecycle. Promote only the temporary test edition.
    val registry = File(target, "registry/fixtures-01.tsv")
    val rows = PlaceArtTsvCodec.readRegistry(registry)
    PlaceArtTsvCodec.writeRegistryPreservingComments(registry, rows.map {
        if (it.status == "DRAWN") it.copy(status = "REVIEWED") else it
    })
    val edition = PlaceArtEditionLoader.load(repoRoot, target)
    val version = PlaceArtRendererIdentity.currentVersion()
    val json = Json { prettyPrint = true; encodeDefaults = true }
    val date = "2026-12-15"
    for ((shardName, shard) in edition.shards) {
        for (row in shard.registryRows.filter { it.status == "REVIEWED" }) {
            val key = row.artKey
            val place = edition.placesByKey.getValue(key)
            val brief = shard.briefRows.single { it.artKey == key }
            val mode = PlaceArtPromptAnswer.promptModeFor(place, brief)
            val answer = PlaceArtPromptAnswer.expectedAnswer(place, brief, mode)
            val testId = "synthetic-test-$key"
            val g4Reviewer = "synthetic-test-g4"
            val evidence = ArtworkReviewEvidence(
                artKey = key,
                svgSha256 = sha256Hex(edition.svgFile(shardName, key)),
                placeSha256 = place.placeSha256(),
                briefSha256 = brief.briefSha256(),
                directionSha256 = sha256Hex(edition.styleGuideFile()),
                factualReviewSha256 = sha256Hex(edition.factualReviewFile(shardName, key)),
                rendererVersion = version,
                author = "synthetic-test-author",
                g1 = G1Evidence(true, 0.8, true, date),
                g2 = G2Evidence(true, 0.0),
                g3 = G3Evidence(true, "synthetic-test-g3", date, brief.mustShowFeatures,
                    notes = "Synthetic unit-test data; not a visual review"),
                g4 = G4Evidence(true, g4Reviewer, date, testId)
            )
            val binding = evidence.inputBinding()
            val attempt = RecognitionAttemptRecord(
                attemptNumber = 1,
                promptMode = mode,
                candidates = listOf(answer) + (1..4).map { "Synthetic distractor $it" },
                selectedCandidate = answer,
                correct = true,
                recordedAt = date,
                reviewer = g4Reviewer,
                testId = testId,
                expectedAnswer = answer,
                inputBinding = binding
            )
            val bound = evidence.copy(
                g3 = evidence.g3.copy(inputBinding = binding),
                g4 = evidence.g4.copy(attempts = listOf(attempt))
            )
            val file = edition.artworkReviewFile(shardName, key)
            file.parentFile.mkdirs()
            file.writeText(json.encodeToString(bound) + "\n", Charsets.UTF_8)
        }
    }
    return target
}
