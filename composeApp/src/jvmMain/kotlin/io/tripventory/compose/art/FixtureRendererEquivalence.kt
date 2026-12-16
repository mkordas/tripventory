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
    val reviewGitBlobs: Map<String, String>
)

/**
 * The fixture edition is a regression test input, not a production release.
 * Accept one exact renderer transition only when the reviewed evidence is
 * unchanged and the current 12-column sheet is byte-identical to the
 * independently validated baseline. No human review is created or renewed.
 */
internal object FixtureRendererEquivalence {
    private val sha1 = Regex("[0-9a-f]{40}")
    private val sha256 = Regex("[0-9a-f]{64}")
    private val renderer = Regex("tv-place-art-v2-[0-9a-f]{40}")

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
            activeVersion == proof.activeRendererVersion &&
            sha1.matches(proof.validatedBase) && sha1.matches(proof.comparedRevision) &&
            proof.workflowRunId > 0 && proof.artifactId > 0 &&
            proof.reviewGitBlobs.isNotEmpty() &&
            proof.reviewGitBlobs.values.all(sha1::matches) &&
            proof.reviewGitBlobs == reviewBlobs &&
            sha256.matches(proof.sheetSha256) && proof.sheetSha256 == sheetHash

    fun reviewedVersion(edition: LoadedEdition, mode: ValidateMode, activeVersion: String): String? {
        // Never relax --final, another shard, a copied test edition or canonical artwork.
        if (mode != ValidateMode.Shard("fixtures/01") ||
            edition.artRoot.canonicalFile != File(edition.repoRoot, "catalogue-art/fixtures").canonicalFile
        ) return null
        val file = File(edition.artRoot, "renderer-equivalence.json")
        if (!file.isFile) return null
        return runCatching {
            val proof = Json.decodeFromString<FixtureRendererProof>(file.readText(Charsets.UTF_8))
            if (proof.activeRendererVersion != activeVersion) return null
            val rows = edition.shards.getValue("fixtures/01").registryRows
            if (rows.any { it.status != "REVIEWED" } || rows.map { it.artKey }.toSet() != proof.reviewGitBlobs.keys) return null
            val blobs = rows.associate { row ->
                row.artKey to PlaceArtRendererIdentity.gitBlobSha(
                    edition.artworkReviewFile("fixtures/01", row.artKey).readBytes()
                )
            }
            if (blobs != proof.reviewGitBlobs) return null
            val dir = Files.createTempDirectory("fixture-render-equivalence").toFile()
            try {
                val (title, items) = PlaceArtContactSheetGenerator.collectItems(edition, "fixtures/01")
                val sheet = File(dir, "current.png")
                PlaceArtContactSheetGenerator.generate(title, items, sheet)
                proof.reviewedRendererVersion.takeIf { matches(proof, activeVersion, blobs, sha256Hex(sheet)) }
            } finally {
                dir.deleteRecursively()
            }
        }.getOrNull()
    }
}
