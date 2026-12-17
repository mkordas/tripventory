package io.tripventory.compose.art

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaceArtValidatorTest {
    private val prettyJson = Json { prettyPrint = true; encodeDefaults = true }
    private val lenientJson = Json { ignoreUnknownKeys = true }

    @Test
    fun rendererIdentityTracksSourceAndDependencyChanges() {
        val tmp = Files.createTempDirectory("renderer-source-id").toFile()
        try {
            val common = File(tmp, "composeApp/src/commonMain/kotlin/io/tripventory/compose/art")
            val shared = File(tmp, "shared/src/commonMain/kotlin/io/tripventory/shared/art")
            common.mkdirs()
            shared.mkdirs()
            val renderer = File(common, "PlaceArt.kt").apply { writeText("fun draw() = 1\n") }
            File(shared, "PlaceArtPack.kt").writeText("fun decode() = 1\n")
            val versions = File(tmp, "gradle/libs.versions.toml")
            versions.parentFile.mkdirs()
            versions.writeText("[versions]\ncompose = \"1\"\n")
            val original = PlaceArtRendererIdentity.sourceVersion(tmp)
            renderer.writeText("fun draw() = 2\n")
            val changed = PlaceArtRendererIdentity.sourceVersion(tmp)
            assertTrue(original != changed)
            versions.appendText("skiko = \"2\"\n")
            assertTrue(changed != PlaceArtRendererIdentity.sourceVersion(tmp))
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun syntheticRendererProof() = FixtureRendererProof(
        schemaVersion = 1,
        reviewedRendererVersion = "tv-place-art-v2-" + "1".repeat(40),
        activeRendererVersion = "tv-place-art-v2-" + "2".repeat(40),
        validatedBase = "3".repeat(40),
        comparedRevision = "4".repeat(40),
        workflowRunId = 1L,
        artifactId = 2L,
        sheetSha256 = "5".repeat(64),
        reviewGitBlobs = mapOf("first" to "6".repeat(40), "second" to "7".repeat(40)),
        rowSha256 = mapOf("first" to "8".repeat(64), "second" to "9".repeat(64))
    )

    @Test
    fun fixtureEquivalenceRejectsAnyChangedVersionEvidenceOrRenderedBytes() {
        val proof = syntheticRendererProof()
        assertTrue(FixtureRendererEquivalence.matches(
            proof, proof.activeRendererVersion, proof.reviewGitBlobs, proof.sheetSha256
        ))
        assertFalse(FixtureRendererEquivalence.matches(
            proof, proof.reviewedRendererVersion, proof.reviewGitBlobs, proof.sheetSha256
        ))
        assertFalse(FixtureRendererEquivalence.matches(
            proof, proof.activeRendererVersion, proof.reviewGitBlobs - "first", proof.sheetSha256
        ))
        assertFalse(FixtureRendererEquivalence.matches(
            proof, proof.activeRendererVersion, proof.reviewGitBlobs, "0".repeat(64)
        ))
    }

    @Test
    fun fixtureRowEquivalenceRejectsChangedHashReviewOrRenderer() {
        val proof = syntheticRendererProof()
        val key = "first"
        val blob = proof.reviewGitBlobs.getValue(key)
        val hash = proof.rowSha256.getValue(key)
        assertTrue(FixtureRendererEquivalence.matchesRow(proof, proof.activeRendererVersion, key, blob, hash))
        assertFalse(FixtureRendererEquivalence.matchesRow(proof, proof.activeRendererVersion, key, blob, "0".repeat(64)))
        assertFalse(FixtureRendererEquivalence.matchesRow(proof, proof.activeRendererVersion, key, "0".repeat(40), hash))
        assertFalse(FixtureRendererEquivalence.matchesRow(proof, proof.reviewedRendererVersion, key, blob, hash))
        assertFalse(FixtureRendererEquivalence.matchesRow(proof, proof.activeRendererVersion, "unknown", blob, hash))
        assertFalse(FixtureRendererEquivalence.matchesRow(proof.copy(rowSha256 = mapOf(key to hash)), proof.activeRendererVersion, key, blob, hash))
    }

    @Test
    fun fixtureRendererTransitionsRequireExactAppendOnlyContinuityAndOriginalRowEvidence() {
        val original = syntheticRendererProof()
        val next = "tv-place-art-v2-" + "a".repeat(40)
        val later = "tv-place-art-v2-" + "b".repeat(40)
        val first = FixtureRendererTransition(original.activeRendererVersion, next,
            "c".repeat(40), "d".repeat(40), 3L, 4L)
        val second = first.copy(fromRendererVersion = next, toRendererVersion = later)
        val proof = original.copy(rendererTransitions = listOf(first, second))
        fun matches(candidate: FixtureRendererProof, version: String = later,
                    rowHash: String = original.rowSha256.getValue("first"),
                    blob: String = original.reviewGitBlobs.getValue("first")) =
            FixtureRendererEquivalence.matchesRow(candidate, version, "first", blob, rowHash)

        assertTrue(matches(proof))
        assertFalse(matches(proof, next))
        assertFalse(matches(proof, original.activeRendererVersion))
        assertFalse(matches(proof, rowHash = "0".repeat(64)))
        assertFalse(matches(proof, blob = "0".repeat(40)))
        assertFalse(matches(proof.copy(rendererTransitions = listOf(second))))
        assertFalse(matches(proof.copy(rendererTransitions = listOf(first, second.copy(artifactId = 0)))))
        assertFalse(matches(proof.copy(rendererTransitions = listOf(first, second.copy(comparedRevision = "bad")))))
        assertFalse(matches(proof.copy(rendererTransitions = listOf(first, second.copy(
            toRendererVersion = original.activeRendererVersion))), original.activeRendererVersion))
        assertFalse(matches(proof.copy(rowSha256 = emptyMap())))
    }

    @Test
    fun fixtureRowEquivalenceFollowsReviewLifecycleWithoutPinningRealEvidence() {
        val root = locateRepoRoot()
        val tmp = Files.createTempDirectory("synthetic-fixture-equivalence").toFile()
        try {
            // Exercise the canonical-path restriction in a disposable fake repository.
            // Neither the checked-in continuity proof nor real review files are used as evidence.
            val fakeRepo = File(tmp, "repo")
            val artRoot = File(fakeRepo, "catalogue-art/fixtures")
            check(copySyntheticReviewedFixtures(root, tmp).copyRecursively(artRoot))
            val shard = "fixtures/01"
            val mode = ValidateMode.Shard(shard)
            val registry = File(artRoot, "registry/fixtures-01.tsv")
            val rows = PlaceArtTsvCodec.readRegistry(registry)
            val keys = rows.filter { it.status == "REVIEWED" }.map { it.artKey }
            assertTrue(keys.size >= 3, "Synthetic fixture needs three drawable subjects")
            val freshKey = keys[1]
            val drawnKey = keys[2]
            val proofFile = File(artRoot, "renderer-equivalence.json")
            val initial = PlaceArtEditionLoader.load(root, artRoot).copy(repoRoot = fakeRepo)
            val template = syntheticRendererProof().copy(activeRendererVersion = PlaceArtRendererIdentity.currentVersion())
            // Simulate old review bytes, then restore one newly bound review below.
            val freshFile = initial.artworkReviewFile(shard, freshKey)
            val freshBytes = freshFile.readBytes()
            for (key in keys) {
                val review = initial.artworkReviewFile(shard, key)
                val evidence = Json.decodeFromString<ArtworkReviewEvidence>(review.readText())
                review.writeText(prettyJson.encodeToString(evidence.copy(rendererVersion = template.reviewedRendererVersion)))
            }
            val (title, items) = PlaceArtContactSheetGenerator.collectItems(initial, shard)
            val sheet = File(tmp, "synthetic.png")
            PlaceArtContactSheetGenerator.generate(title, items, sheet)
            val proof = template.copy(
                sheetSha256 = sha256Hex(sheet),
                reviewGitBlobs = keys.associateWith {
                    PlaceArtRendererIdentity.gitBlobSha(initial.artworkReviewFile(shard, it).readBytes())
                },
                rowSha256 = PlaceArtContactSheetGenerator.rowHashes(sheet, items.map { it.key }).filterKeys { it in keys }
            )
            proofFile.writeText(prettyJson.encodeToString(proof))
            assertEquals(
                keys.associateWith { proof.reviewedRendererVersion },
                FixtureRendererEquivalence.reviewedVersions(initial, mode, proof.activeRendererVersion)
            )

            freshFile.writeBytes(freshBytes)
            PlaceArtTsvCodec.writeRegistryPreservingComments(registry, rows.map {
                if (it.artKey == drawnKey) it.copy(status = "DRAWN") else it
            })
            val current = PlaceArtEditionLoader.load(root, artRoot).copy(repoRoot = fakeRepo)
            assertEquals(
                keys.filterNot { it == freshKey || it == drawnKey }.associateWith { proof.reviewedRendererVersion },
                FixtureRendererEquivalence.reviewedVersions(current, mode, proof.activeRendererVersion)
            )
            assertTrue(FixtureRendererEquivalence.reviewedVersions(current, ValidateMode.Final, proof.activeRendererVersion).isEmpty())
            assertTrue(FixtureRendererEquivalence.reviewedVersions(current, ValidateMode.Shard("golden"), proof.activeRendererVersion).isEmpty())
            assertTrue(FixtureRendererEquivalence.reviewedVersions(current.copy(repoRoot = root), mode, proof.activeRendererVersion).isEmpty())
            check(proofFile.delete())
            assertTrue(FixtureRendererEquivalence.reviewedVersions(current, mode, proof.activeRendererVersion).isEmpty())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun fixtureShardPassesEvenWithIncompleteOtherShard() {
        val root = locateRepoRoot()
        val tmpRoot = Files.createTempDirectory("place-art-shard").toFile()
        try {
            val edition = PlaceArtEditionLoader.load(root, copySyntheticReviewedFixtures(root, tmpRoot))
            val report = PlaceArtValidator.validate(edition, ValidateMode.Shard("fixtures/01"))
            assertTrue(report.passed, "Expected fixtures/01 to pass, got: ${report.errors}")
            assertEquals(3, report.reviewedCount)
            assertEquals(3, report.totalTargetRows)

            val finalReport = PlaceArtValidator.validate(edition, ValidateMode.Final)
            assertFalse(finalReport.passed, "--final must fail while fixtures/02 is BRIEFED")
            assertTrue(finalReport.errors.any { "fixtures/02" in it || "BRIEFED" in it }, finalReport.errors.toString())
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun pilotSourceBudgetAllowsEightKiBWithoutChangingProductionOrG1() {
        val dir = Files.createTempDirectory("place-art-pilot-budget").toFile()
        try {
            val source = """<svg viewBox="0 0 96 96"><g id="subject"><path d="M22 82 L48 12 L74 82 Z" class="t-ink"/></g></svg>"""
            val file = File(dir, "pilot.svg")
            file.writeText(source.padEnd(7 * 1024, ' '))
            val (_, production) = PlaceArtG1Gate.evaluate("production", file)
            assertFalse(production.passed)
            assertTrue(production.errors.any { "exceeding limit" in it })
            val (_, pilot) = PlaceArtG1Gate.evaluate("pilot", file, budget = pilotSvgBudget)
            assertTrue(pilot.passed, pilot.errors.toString())
            file.writeText(source.padEnd(8 * 1024 + 1, ' '))
            val (_, tooLarge) = PlaceArtG1Gate.evaluate("pilot", file, budget = pilotSvgBudget)
            assertFalse(tooLarge.passed)
            assertTrue(tooLarge.errors.any { "exceeding limit" in it })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun g1RejectsIllegibleSilhouettesAndExemptsFinePlateDetails() {
        val dir = Files.createTempDirectory("place-art-g1").toFile()
        try {
            val valid = File(dir, "valid.svg").apply {
                writeText(
                    """
                    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96" data-accents="slate,copper">
                      <g id="backdrop"><circle cx="48" cy="48" r="42" class="t-light" /></g>
                      <g id="subject"><path d="M22 82 L48 12 L74 82 Z" class="t-ink" /></g>
                      <g id="detail">
                        <line x1="36" y1="54" x2="60" y2="54" class="t-paper" fill="none" stroke-width="1.5" />
                        <line x1="48" y1="24" x2="48" y2="78" class="t-paper" fill="none" stroke-width="1.5" />
                      </g>
                    </svg>
                    """.trimIndent(),
                    Charsets.UTF_8
                )
            }
            val (_, okRes) = PlaceArtG1Gate.evaluate("valid", valid)
            assertTrue(okRes.passed, "Valid silhouette with 1.5 detail strokes should pass G1: ${okRes.errors}")

            val hairline = File(dir, "hairline.svg").apply {
                writeText(
                    """
                    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96">
                      <g id="subject">
                        <line x1="16" y1="48" x2="80" y2="48" class="t-ink" fill="none" stroke-width="1.5" />
                      </g>
                    </svg>
                    """.trimIndent(),
                    Charsets.UTF_8
                )
            }
            val (_, hairlineRes) = PlaceArtG1Gate.evaluate("hairline", hairline)
            assertFalse(hairlineRes.passed, "Hairline-only silhouette vanishing at 24dp must fail G1")

            val undersized = File(dir, "tiny.svg").apply {
                writeText(
                    """
                    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96">
                      <g id="subject"><rect x="30" y="30" width="36" height="36" class="t-ink" /></g>
                    </svg>
                    """.trimIndent(),
                    Charsets.UTF_8
                )
            }
            val (_, tinyRes) = PlaceArtG1Gate.evaluate("tiny", undersized)
            assertFalse(tinyRes.passed, "< 70% occupancy silhouette must fail G1")
            assertTrue(tinyRes.errors.any { "occupancy" in it }, tinyRes.errors.toString())

            val clipped = File(dir, "clipped.svg").apply {
                writeText(
                    """
                    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96">
                      <g id="subject"><rect x="0" y="0" width="96" height="96" class="t-ink" /></g>
                    </svg>
                    """.trimIndent(),
                    Charsets.UTF_8
                )
            }
            val (_, clippedRes) = PlaceArtG1Gate.evaluate("clipped", clipped)
            assertFalse(clippedRes.passed, "Edge-clipping > 92% silhouette must fail G1")

            val invisiblePaper = File(dir, "paper.svg").apply {
                writeText(
                    """
                    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96">
                      <g id="subject"><rect x="12" y="12" width="72" height="72" class="t-paper" /></g>
                    </svg>
                    """.trimIndent(),
                    Charsets.UTF_8
                )
            }
            val (_, paperRes) = PlaceArtG1Gate.evaluate("paper", invisiblePaper)
            assertFalse(paperRes.passed, "Zero-contrast t-paper silhouette must fail G1")
            assertTrue(paperRes.errors.any { "contrast" in it }, paperRes.errors.toString())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun g2BlocksUnreviewedNearDuplicatesAndAllowsSiblingWithDistinctIconAndReview() {
        val tmpRoot = Files.createTempDirectory("place-art-g2").toFile()
        try {
            val repoRoot = locateRepoRoot()
            val artRoot = copyFixturesEdition(repoRoot, tmpRoot, singleShardOnly = false)
            val dupKey = "sight-arc-de-triomphe"
            val dupSvgFile = File(artRoot, "places/fixtures/02/$dupKey.svg")
            dupSvgFile.parentFile.mkdirs()

            // Copy Eiffel Tower SVG verbatim (identical 32x32 glyph and identical 48dp ICON render).
            val eiffelSvg = File(artRoot, "places/fixtures/01/sight-eiffel-tower.svg").readText(Charsets.UTF_8)
            dupSvgFile.writeText(eiffelSvg, Charsets.UTF_8)

            // Prepare READY brief and factual review for sight-arc-de-triomphe in fixtures/02.
            promoteFixture02RowToDrawn(artRoot, dupKey, dupSvgFile, siblingOf = "", accents = "slate|copper")

            // 1. Unreviewed near-duplicate pair blocks G2 in both shard 02 and shard 01!
            var edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val unreviewed02 = PlaceArtValidator.validate(edition, ValidateMode.Shard("fixtures/02"))
            assertFalse(unreviewed02.passed)
            assertTrue(unreviewed02.errors.any { "near-duplicate silhouette" in it }, unreviewed02.errors.toString())

            // 2. Setting sibling_of without distinct ICON or independent siblingReviews still blocks G2.
            promoteFixture02RowToDrawn(artRoot, dupKey, dupSvgFile, siblingOf = "sight-eiffel-tower", accents = "slate|copper")
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val missingReview = PlaceArtValidator.validate(edition, ValidateMode.Shard("fixtures/02"))
            assertFalse(missingReview.passed)
            assertTrue(missingReview.errors.any { "lacks distinguishing ICON features" in it }, missingReview.errors.toString())
            assertTrue(missingReview.errors.any { "requires independent siblingReviews" in it }, missingReview.errors.toString())

            // 3. Give dupKey distinct 48dp ICON detail while keeping 32x32 GLYPH silhouette identical,
            //    plus record independent siblingReviews in dupKey's artwork-review JSON -> G2 passes!
            val distinctIconSvg = """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96" data-accents="slate,copper">
                  <g id="backdrop"><circle cx="48" cy="48" r="40" class="t-light" /></g>
                  <g id="subject">
                    <path d="M48 6 L53 24 L59 50 L72 80 L60 80 A12 12 0 0 0 36 80 L24 80 L37 50 L43 24 Z" class="t-ink" />
                  </g>
                  <g id="detail">
                    <circle cx="48" cy="46" r="14" class="t-paper" />
                    <rect x="28" y="34" width="40" height="8" class="t-a1" />
                  </g>
                  <g id="accent">
                    <line x1="48" y1="6" x2="48" y2="14" class="t-a2" fill="none" stroke-width="2" />
                    <path d="M34 62 L62 62" class="t-a1" fill="none" stroke-width="2" />
                  </g>
                </svg>
            """.trimIndent() + "\n"
            dupSvgFile.writeText(distinctIconSvg, Charsets.UTF_8)
            promoteFixture02RowToDrawn(artRoot, dupKey, dupSvgFile, siblingOf = "sight-eiffel-tower", accents = "slate|copper")

            val place = edition.placesByKey.getValue(dupKey)
            val brief = PlaceArtTsvCodec.readBriefs(File(artRoot, "briefs/fixtures-02.tsv")).first { it.artKey == dupKey }
            val factualFile = File(artRoot, "reviews/fixtures/02/$dupKey.json")
            val artReviewFile = File(artRoot, "artwork-reviews/fixtures/02/$dupKey.json")
            artReviewFile.parentFile.mkdirs()
            val evidence = ArtworkReviewEvidence(
                schemaVersion = 1,
                artKey = dupKey,
                svgSha256 = sha256Hex(dupSvgFile),
                placeSha256 = place.placeSha256(),
                briefSha256 = brief.briefSha256(),
                directionSha256 = sha256Hex(File(artRoot, "STYLE.md")),
                factualReviewSha256 = sha256Hex(factualFile),
                rendererVersion = PlaceArtRendererIdentity.currentVersion(),
                author = "fixture-artist",
                g1 = G1Evidence(passed = true, occupancyRatio = 0.78, legibleAt24dp = true, checkedOn = "2026-12-15"),
                g2 = G2Evidence(
                    passed = true,
                    maxIoU = 1.0,
                    nearestArtKey = "sight-eiffel-tower",
                    siblingReviews = listOf(
                        SiblingReviewRecord(
                            peerArtKey = "sight-eiffel-tower",
                            reviewer = "independent-sibling-reviewer",
                            reviewedOn = "2026-12-15",
                            distinguishingIconFeature = "central circular medallion and crossbar on ICON detail layer",
                            approved = true,
                            ownerSvgSha256 = sha256Hex(dupSvgFile),
                            peerSvgSha256 = sha256Hex(File(artRoot, "places/fixtures/01/sight-eiffel-tower.svg")),
                            rendererVersion = PlaceArtRendererIdentity.currentVersion()
                        )
                    )
                ),
                g3 = G3Evidence(
                    passed = true,
                    reviewer = "independent-g3",
                    reviewedOn = "2026-12-15",
                    verifiedFeatures = brief.mustShowFeatures
                ),
                g4 = G4Evidence(
                    passed = true,
                    reviewer = "independent-g4",
                    reviewedOn = "2026-12-15",
                    testId = "g4-sib",
                    attempts = listOf(
                        RecognitionAttemptRecord(
                            attemptNumber = 1,
                            promptMode = "NAME",
                            candidates = listOf(
                                place.nameEn, "Eiffel Tower", "Louvre Pyramid", "Colosseum", "Matterhorn"
                            ),
                            selectedCandidate = place.nameEn,
                            correct = true,
                            recordedAt = "2026-12-15"
                        )
                    )
                )
            )
            artReviewFile.writeText(prettyJson.encodeToString(evidence) + "\n", Charsets.UTF_8)

            // Both fixtures/01 and fixtures/02 validate cleanly once sibling review and ICON distinction exist!
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val r01 = PlaceArtValidator.validate(edition, ValidateMode.Shard("fixtures/01"))
            assertTrue(r01.passed, "fixtures/01 should pass with sibling review on peer: ${r01.errors}")

            dupSvgFile.appendText("<!-- changed peer -->\n")
            val stalePeer = PlaceArtValidator.validate(edition, ValidateMode.Shard("fixtures/01"))
            assertFalse(stalePeer.passed)
            assertTrue(stalePeer.errors.any { "requires independent siblingReviews" in it })
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun finalValidationFailsOnStaleBoundEvidenceAndRendererChanges() {
        val tmpRoot = Files.createTempDirectory("place-art-final").toFile()
        try {
            val repoRoot = locateRepoRoot()
            val artRoot = copyFixturesEdition(repoRoot, tmpRoot, singleShardOnly = true)
            var edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            assertTrue(PlaceArtValidator.validate(edition, ValidateMode.Final).passed)

            // 1. Renderer version mismatch fails --final.
            val wrongRenderer = PlaceArtValidator.validate(edition, ValidateMode.Final, expectedRendererVersion = "old-renderer")
            assertFalse(wrongRenderer.passed)
            assertTrue(wrongRenderer.errors.any { "rendererVersion" in it })

            // 2. Edited SVG even with updated registry source_hash fails --final (stale svgSha256 in artwork review).
            val svgFile = File(artRoot, "places/fixtures/01/sight-matterhorn.svg")
            val origSvg = svgFile.readText(Charsets.UTF_8)
            svgFile.writeText(origSvg + "<!-- edited -->\n", Charsets.UTF_8)
            val newSvgHash = sha256Hex(svgFile)
            val regFile = File(artRoot, "registry/fixtures-01.tsv")
            val regRows = PlaceArtTsvCodec.readRegistry(regFile).map {
                if (it.artKey == "sight-matterhorn") it.copy(sourceHash = newSvgHash) else it
            }
            PlaceArtTsvCodec.writeRegistryPreservingComments(regFile, regRows)
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val staleSvgReport = PlaceArtValidator.validate(edition, ValidateMode.Final)
            assertFalse(staleSvgReport.passed)
            assertTrue(staleSvgReport.errors.any { "svgSha256 mismatch" in it }, staleSvgReport.errors.toString())

            // Restore SVG and hash.
            svgFile.writeText(origSvg, Charsets.UTF_8)
            PlaceArtTsvCodec.writeRegistryPreservingComments(
                regFile,
                PlaceArtTsvCodec.readRegistry(regFile).map {
                    if (it.artKey == "sight-matterhorn") it.copy(sourceHash = sha256Hex(svgFile)) else it
                }
            )

            // 3. Changed STYLE.md fails --final (directionSha256 mismatch).
            val styleFile = File(artRoot, "STYLE.md")
            val origStyle = styleFile.readText(Charsets.UTF_8)
            styleFile.writeText(origStyle + "\n- updated direction\n", Charsets.UTF_8)
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val staleDir = PlaceArtValidator.validate(edition, ValidateMode.Final)
            assertFalse(staleDir.passed)
            assertTrue(staleDir.errors.any { "directionSha256 mismatch" in it })
            styleFile.writeText(origStyle, Charsets.UTF_8)

            // 4. Changed brief fails --final (briefSha256 mismatch).
            val briefFile = File(artRoot, "briefs/fixtures-01.tsv")
            val origBriefText = briefFile.readText(Charsets.UTF_8)
            briefFile.writeText(origBriefText.replace("Champ de Mars horizon", "Trocadero horizon"), Charsets.UTF_8)
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val staleBrief = PlaceArtValidator.validate(edition, ValidateMode.Final)
            assertFalse(staleBrief.passed)
            assertTrue(staleBrief.errors.any { "briefSha256 mismatch" in it })
            briefFile.writeText(origBriefText, Charsets.UTF_8)

            // 5. Changed place metadata fails --final (placeSha256 mismatch).
            val metaFile = File(artRoot, "places-metadata.json")
            val origMeta = metaFile.readText(Charsets.UTF_8)
            metaFile.writeText(origMeta.replace("\"elevationM\": \"330\"", "\"elevationM\": \"331\""), Charsets.UTF_8)
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val stalePlace = PlaceArtValidator.validate(edition, ValidateMode.Final)
            assertFalse(stalePlace.passed)
            assertTrue(stalePlace.errors.any { "placeSha256 mismatch" in it })
            metaFile.writeText(origMeta, Charsets.UTF_8)

            // 6. Changed factual review JSON fails --final (factualReviewSha256 mismatch).
            val factualFile = File(artRoot, "reviews/fixtures/01/unesco-0252.json")
            val origFactual = factualFile.readText(Charsets.UTF_8)
            factualFile.writeText(origFactual + "\n", Charsets.UTF_8)
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val staleFactual = PlaceArtValidator.validate(edition, ValidateMode.Final)
            assertFalse(staleFactual.passed)
            assertTrue(staleFactual.errors.any { "factualReviewSha256 mismatch" in it })
            factualFile.writeText(origFactual, Charsets.UTF_8)

            // 6b. G3 self-review (reviewer == author) fails --final.
            val artReviewFile = File(artRoot, "artwork-reviews/fixtures/01/unesco-0252.json")
            val origArtReview = artReviewFile.readText(Charsets.UTF_8)
            val origEvidence = lenientJson.decodeFromString<ArtworkReviewEvidence>(origArtReview)
            artReviewFile.writeText(
                prettyJson.encodeToString(
                    origEvidence.copy(g3 = origEvidence.g3.copy(reviewer = origEvidence.author))
                ) + "\n",
                Charsets.UTF_8
            )
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val g3SelfReview = PlaceArtValidator.validate(edition, ValidateMode.Final)
            assertFalse(g3SelfReview.passed)
            assertTrue(
                g3SelfReview.errors.any { "independent reviewer distinct from author" in it },
                g3SelfReview.errors.toString()
            )

            // 6c. Missing G3 verifiedFeatures fails --final.
            artReviewFile.writeText(
                prettyJson.encodeToString(
                    origEvidence.copy(g3 = origEvidence.g3.copy(verifiedFeatures = origEvidence.g3.verifiedFeatures.dropLast(1)))
                ) + "\n",
                Charsets.UTF_8
            )
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val missingG3Features = PlaceArtValidator.validate(edition, ValidateMode.Final)
            assertFalse(missingG3Features.passed)
            assertTrue(
                missingG3Features.errors.any { "verifiedFeatures must match brief must_show_features" in it },
                missingG3Features.errors.toString()
            )

            // 6d. Empty G4 attempts fails --final.
            artReviewFile.writeText(
                prettyJson.encodeToString(
                    origEvidence.copy(g4 = origEvidence.g4.copy(attempts = emptyList()))
                ) + "\n",
                Charsets.UTF_8
            )
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val emptyG4Attempts = PlaceArtValidator.validate(edition, ValidateMode.Final)
            assertFalse(emptyG4Attempts.passed)
            assertTrue(
                emptyG4Attempts.errors.any { "at least one recorded blind recognition attempt" in it },
                emptyG4Attempts.errors.toString()
            )
            artReviewFile.writeText(origArtReview, Charsets.UTF_8)

            // 7. Non-REVIEWED status (DRAWN / REJECTED) fails --final.
            PlaceArtTsvCodec.writeRegistryPreservingComments(
                regFile,
                PlaceArtTsvCodec.readRegistry(regFile).map {
                    if (it.artKey == "unesco-0252") it.copy(status = "DRAWN") else it
                }
            )
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val nonReviewed = PlaceArtValidator.validate(edition, ValidateMode.Final)
            assertFalse(nonReviewed.passed)
            assertTrue(nonReviewed.errors.any { "--final requires REVIEWED" in it })
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun canonicalHashesMatchPythonRegistryGeneratorAcrossRealCataloguePlaces() {
        val repoRoot = locateRepoRoot()
        val edition = PlaceArtEditionLoader.load(repoRoot, File(repoRoot, "catalogue-art"))
        val sampleKeys = listOf(
            "sight-namib",
            "sight-eiffel-tower",
            "sight-sagrada-familia",
            "unesco-1363",
            "sight-taj-mahal"
        )

        val script = """
            import json, sys
            from dataclasses import asdict
            sys.path.insert(0, "scripts")
            import importlib.util
            spec = importlib.util.spec_from_file_location("gen", "scripts/generate-art-registry.py")
            gen = importlib.util.module_from_spec(spec)
            sys.modules[spec.name] = gen
            spec.loader.exec_module(gen)
            places, _, _ = gen.load_canonical_places(gen.ROOT)
            _, owners = gen.assign_shards(places, gen.ROOT)
            by_key = {p.art_key: p for p in places}
            briefs = {}
            for shard in set(owners.values()):
                _, rows = gen.read_tsv(gen.BRIEFS_DIR / gen.shard_filename(shard))
                for r in rows:
                    briefs[r["art_key"]] = r
            out = {}
            for k in ${sampleKeys.joinToString(",", "[", "]") { "\"$it\"" }}:
                out[k] = {
                    "placeSha256": gen.fingerprint(asdict(by_key[k])),
                    "briefSha256": gen.fingerprint(briefs[k]),
                }
            print(json.dumps(out))
        """.trimIndent()

        val proc = ProcessBuilder("python3", "-c", script)
            .directory(repoRoot)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        assertTrue(proc.waitFor(30, TimeUnit.SECONDS), "Python parity script timed out")
        assertEquals(0, proc.exitValue(), "Python parity script failed: $output")

        val parsed = lenientJson.decodeFromString<Map<String, Map<String, String>>>(output.trim())
        val kotlinBriefs = edition.shards.values.flatMap { it.briefRows }.associateBy { it.artKey }
        for (key in sampleKeys) {
            val expected = parsed.getValue(key)
            val place = edition.placesByKey.getValue(key)
            val brief = kotlinBriefs.getValue(key)
            assertEquals(expected["placeSha256"], place.placeSha256(), "placeSha256 mismatch for $key")
            assertEquals(expected["briefSha256"], brief.briefSha256(), "briefSha256 mismatch for $key")
        }
    }

    private fun promoteFixture02RowToDrawn(
        artRoot: File,
        artKey: String,
        svgFile: File,
        siblingOf: String,
        accents: String
    ) {
        val regFile = File(artRoot, "registry/fixtures-02.tsv")
        val hash = sha256Hex(svgFile)
        val rows = PlaceArtTsvCodec.readRegistry(regFile).map { row ->
            if (row.artKey == artKey) row.copy(status = "DRAWN", sourceHash = hash, siblingOf = siblingOf) else row
        }
        PlaceArtTsvCodec.writeRegistryPreservingComments(regFile, rows)

        val briefFile = File(artRoot, "briefs/fixtures-02.tsv")
        val (header, rawBriefs) = PlaceArtTsvCodec.readTsv(briefFile)
        val comments = briefFile.readLines(Charsets.UTF_8).takeWhile { it.isBlank() || it.startsWith("#") }
        val updatedBriefs = rawBriefs.map { r ->
            if (r["art_key"] == artKey) {
                r.toMutableMap().apply {
                    put("accents", accents)
                    put("brief_review_status", "READY")
                    put("must_show_features", "monumental triumphal arch|attic frieze cornice")
                    put("signature_feature", "monumental triumphal arch")
                    put("candidate_features", "")
                    put("references", "https://commons.wikimedia.org/wiki/File:Arc_Triomphe.jpg (Wikimedia Commons, CC BY-SA 4.0)|https://whc.unesco.org/en/list/600 (UNESCO World Heritage Centre, CC BY-SA 3.0 IGO)")
                    put("reviewer", "fixture-factual-reviewer")
                }
            } else {
                r
            }
        }
        val rendered = buildString {
            for (c in comments) append(c).append('\n')
            append(header.joinToString("\t")).append('\n')
            for (r in updatedBriefs) {
                append(header.joinToString("\t") { col -> r.getValue(col) }).append('\n')
            }
        }
        PlaceArtTsvCodec.atomicWriteText(briefFile, rendered)

        val edition = PlaceArtEditionLoader.load(locateRepoRoot(), artRoot)
        val place = edition.placesByKey.getValue(artKey)
        val brief = edition.shards.getValue("fixtures/02").briefRows.first { it.artKey == artKey }
        val reviewFile = File(artRoot, "reviews/fixtures/02/$artKey.json")
        reviewFile.parentFile.mkdirs()
        val reviewMap = linkedMapOf(
            "schemaVersion" to 2,
            "artKey" to artKey,
            "placeSha256" to place.placeSha256(),
            "briefSha256" to brief.briefSha256(),
            "author" to "fixture-brief-author",
            "reviewer" to "fixture-factual-reviewer",
            "reviewedOn" to "2026-12-15",
            "sources" to listOf(
                mapOf(
                    "url" to "https://commons.wikimedia.org/wiki/File:Arc_Triomphe.jpg",
                    "title" to "Arc de Triomphe facade",
                    "author" to "Photographer",
                    "licence" to "CC BY-SA 4.0",
                    "attribution" to "Wikimedia Commons CC BY-SA 4.0",
                    "features" to listOf("monumental triumphal arch"),
                    "representativeComponent" to "",
                    "componentScope" to "",
                    "componentRef" to ""
                ),
                mapOf(
                    "url" to "https://whc.unesco.org/en/list/600",
                    "title" to "Paris Banks of the Seine",
                    "author" to "UNESCO",
                    "licence" to "CC BY-SA 3.0 IGO",
                    "attribution" to "UNESCO World Heritage Centre",
                    "features" to listOf("attic frieze cornice"),
                    "representativeComponent" to "",
                    "componentScope" to "",
                    "componentRef" to ""
                )
            )
        )
        reviewFile.writeText(CanonicalJson.encode(reviewMap) + "\n", Charsets.UTF_8)
    }

    private fun copyFixturesEdition(repoRoot: File, tmpRoot: File, singleShardOnly: Boolean): File {
        val dst = copySyntheticReviewedFixtures(repoRoot, tmpRoot)
        if (singleShardOnly) {
            val manifest = """
                {
                  "schemaVersion": 1,
                  "ticket": "TV-870",
                  "accentPalette": ["ochre","terracotta","crimson","amber","olive","forest","teal","cobalt","slate","plum","copper","ice"],
                  "goldenArtKeys": ["sight-eiffel-tower","sight-matterhorn","unesco-0252"],
                  "shards": [
                    {
                      "shard": "fixtures/01",
                      "group": "fixtures",
                      "ticket": "TV-870",
                      "registryFile": "registry/fixtures-01.tsv",
                      "briefsFile": "briefs/fixtures-01.tsv",
                      "count": 3
                    }
                  ]
                }
            """.trimIndent() + "\n"
            File(dst, "manifest.json").writeText(manifest, Charsets.UTF_8)
            val metaSubset = lenientJson.decodeFromString<List<ArtPlaceRecord>>(
                File(dst, "places-metadata.json").readText(Charsets.UTF_8)
            ).filter { it.artKey in setOf("sight-eiffel-tower", "sight-matterhorn", "unesco-0252") }
            File(dst, "places-metadata.json").writeText(prettyJson.encodeToString(metaSubset) + "\n", Charsets.UTF_8)
        }
        return dst
    }

    private fun locateRepoRoot(): File =
        listOf(File("."), File("..")).firstOrNull { File(it, "catalogue-art/manifest.json").isFile }
            ?: error("Could not locate repository root from ${File(".").absolutePath}")
}
