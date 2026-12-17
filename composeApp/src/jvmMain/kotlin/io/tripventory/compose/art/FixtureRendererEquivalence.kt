package io.tripventory.compose.art

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files

@Serializable
internal data class FixtureRendererProof(
    val schemaVersion: Int,
    val reviewedRendererVersion: String,
    val activeRendererVersion: String,
    val validatedBase: String,
    val comparedRevision: String,
    val workflowRunId: Long,
    val artifactId: Long,
    val sheetSha256: String,
    val reviewGitBlobs: Map<String, String>,
    val rowSha256: Map<String, String> = emptyMap(),
    val rendererTransitions: List<FixtureRendererTransition> = emptyList()
)

@Serializable
internal data class FixtureRendererTransition(
    val fromRendererVersion: String,
    val toRendererVersion: String,
    val validatedBase: String,
    val comparedRevision: String,
    val workflowRunId: Long,
    val artifactId: Long
)

/**
 * The fixture edition is a regression test input, not a production release.
 * Accept an append-only chain of exact renderer transitions only when the reviewed evidence is
 * unchanged and the corresponding 12-column row (or legacy complete sheet)
 * is identical to the independently validated baseline. No human review is created or renewed.
 */
internal object FixtureRendererEquivalence {
    private val sha1 = Regex("[0-9a-f]{40}")
    private val sha256 = Regex("[0-9a-f]{64}")
    private val renderer = Regex("tv-place-art-v2-[0-9a-f]{40}")

    private fun acceptsRendererVersion(proof: FixtureRendererProof, activeVersion: String): Boolean {
        var current = proof.activeRendererVersion
        val seen = mutableSetOf(proof.reviewedRendererVersion, current)
        if (proof.rendererTransitions.isNotEmpty() &&
            (proof.rowSha256.isEmpty() || proof.rowSha256.keys != proof.reviewGitBlobs.keys)
        ) return false
        for (transition in proof.rendererTransitions) {
            if (transition.fromRendererVersion != current ||
                !renderer.matches(transition.toRendererVersion) ||
                !seen.add(transition.toRendererVersion) ||
                !sha1.matches(transition.validatedBase) ||
                !sha1.matches(transition.comparedRevision) ||
                transition.workflowRunId <= 0 || transition.artifactId <= 0
            ) return false
            current = transition.toRendererVersion
        }
        return activeVersion == current
    }

    fun matches(
        proof: FixtureRendererProof,
        activeVersion: String,
        reviewBlobs: Map<String, String>,
        sheetHash: String
    ): Boolean =
        proof.schemaVersion == 1 &&
            renderer.matches(proof.reviewedRendererVersion) &&
            renderer.matches(proof.activeRendererVersion) &&
            proof.reviewedRendererVersion != proof.activeRendererVersion &&
            acceptsRendererVersion(proof, activeVersion) &&
            sha1.matches(proof.validatedBase) && sha1.matches(proof.comparedRevision) &&
            proof.workflowRunId > 0 && proof.artifactId > 0 &&
            proof.reviewGitBlobs.isNotEmpty() &&
            proof.reviewGitBlobs.values.all(sha1::matches) &&
            proof.reviewGitBlobs == reviewBlobs &&
            sha256.matches(proof.sheetSha256) && proof.sheetSha256 == sheetHash

    /** Match only the particular row; new or redrawn art never inherits a review. */
    fun matchesRow(
        proof: FixtureRendererProof,
        activeVersion: String,
        artKey: String,
        reviewBlob: String,
        rowHash: String
    ): Boolean =
        matches(proof, activeVersion, proof.reviewGitBlobs, proof.sheetSha256) &&
            proof.rowSha256.keys == proof.reviewGitBlobs.keys &&
            proof.rowSha256.values.all(sha256::matches) &&
            proof.reviewGitBlobs[artKey] == reviewBlob &&
            proof.rowSha256[artKey] == rowHash

    fun reviewedVersions(edition: LoadedEdition, mode: ValidateMode, activeVersion: String): Map<String, String> {
        // Never relax --final, another shard, a copied test edition or canonical artwork.
        if (mode != ValidateMode.Shard("fixtures/01") ||
            edition.artRoot.canonicalFile != File(edition.repoRoot, "catalogue-art/fixtures").canonicalFile
        ) return emptyMap()
        val file = File(edition.artRoot, "renderer-equivalence.json")
        if (!file.isFile) return emptyMap()
        return runCatching {
            val proof = Json.decodeFromString<FixtureRendererProof>(file.readText(Charsets.UTF_8))
            if (!acceptsRendererVersion(proof, activeVersion)) return emptyMap()
            val rows = edition.shards.getValue("fixtures/01").registryRows
            val candidates = rows.filter { it.status == "REVIEWED" && it.artKey in proof.reviewGitBlobs }
            val blobs = candidates.mapNotNull { row ->
                val review = edition.artworkReviewFile("fixtures/01", row.artKey)
                if (review.isFile) row.artKey to PlaceArtRendererIdentity.gitBlobSha(review.readBytes()) else null
            }.toMap()
            if (blobs.isEmpty()) return emptyMap()
            val dir = Files.createTempDirectory("fixture-render-equivalence").toFile()
            try {
                val (title, items) = PlaceArtContactSheetGenerator.collectItems(edition, "fixtures/01")
                val sheet = File(dir, "current.png")
                PlaceArtContactSheetGenerator.generate(title, items, sheet)
                if (proof.rowSha256.isEmpty()) {
                    if (rows.all { it.status == "REVIEWED" } &&
                        rows.map { it.artKey }.toSet() == proof.reviewGitBlobs.keys &&
                        matches(proof, activeVersion, blobs, sha256Hex(sheet))
                    ) blobs.keys.associateWith { proof.reviewedRendererVersion } else emptyMap()
                } else {
                    val hashes = PlaceArtContactSheetGenerator.rowHashes(sheet, items.map { it.key })
                    blobs.filter { (key, blob) ->
                        hashes[key]?.let { matchesRow(proof, activeVersion, key, blob, it) } == true
                    }.keys.associateWith { proof.reviewedRendererVersion }
                }
            } finally {
                dir.deleteRecursively()
            }
        }.getOrDefault(emptyMap())
    }
}
