package io.tripventory.compose.art

import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PlaceArtRecognitionTest {
    private val lenientJson = Json { ignoreUnknownKeys = true }

    @Test
    fun parkAndItsUnescoTitleCannotAppearTogetherInANameQuestion() {
        val root = locateRepoRoot()
        val edition = PlaceArtEditionLoader.load(root, File(root, "catalogue-art"))
        val places = edition.placesByKey
        val briefs = edition.shards.values.flatMap { it.briefRows }.associateBy { it.artKey }
        val parkNames = setOf("sight-vatnajokull", "unesco-1604").map { places.getValue(it).nameEn }
        for (key in listOf("sight-vatnajokull", "unesco-1604")) {
            val target = places.getValue(key)
            val choices = PlaceArtRecognitionEngine.selectNearestDistractors(
                target, places.values.toList(), briefs, "NAME", target.nameEn
            ) + target.nameEn
            assertEquals(5, choices.distinct().size)
            assertEquals(1, choices.count { it in parkNames })
        }

        // Put both park records ahead of the other three distractors by proximity.
        val target = places.getValue("sight-tatra")
        val nearby = listOf("sight-vatnajokull", "unesco-1604").map { key ->
            target.copy(artKey = key, nameEn = places.getValue(key).nameEn)
        }
        val distant = listOf("sight-arches", "sight-everglades", "sight-zion").map { places.getValue(it) }
        val alternatives = PlaceArtRecognitionEngine.selectNearestDistractors(
            target, nearby + distant, briefs, "NAME", target.nameEn
        )
        assertEquals(4, alternatives.distinct().size)
        assertEquals(1, alternatives.count { it in parkNames })
        assertTrue(distant.all { it.nameEn in alternatives })
    }

    @Test
    fun blindPacketNeverLeaksAnswerByOrderOrFilenameAndShufflesAcrossSeeds() {
        val repoRoot = locateRepoRoot()
        val edition = PlaceArtEditionLoader.load(repoRoot, File(repoRoot, "catalogue-art/fixtures"))
        val outBase = Files.createTempDirectory("place-art-g4-prep").toFile()
        try {
            val positionsSeen = mutableSetOf<Int>()
            val firstItemOrderings = mutableSetOf<List<String>>()
            for (seedIdx in 1..25) {
                val outDir = File(outBase, "run-$seedIdx")
                val prep = PlaceArtRecognitionEngine.prepare(
                    edition = edition,
                    shardArg = "fixtures/01",
                    outDir = outDir,
                    seed = "seed-$seedIdx",
                    createdAt = "2026-12-15"
                )
                val packetText = prep.packetFile.readText(Charsets.UTF_8)
                val packet = lenientJson.decodeFromString<BlindRecognitionPacket>(packetText)
                val key = lenientJson.decodeFromString<RecognitionAnswerKey>(prep.keyFile.readText(Charsets.UTF_8))

                assertEquals(3, packet.items.size)
                firstItemOrderings += packet.items.map { it.itemId }
                // Blind packet must never contain artKeys, expectedAnswer, or brief clues.
                assertFalse("sight-eiffel-tower" in packetText)
                assertFalse("sight-matterhorn" in packetText)
                assertFalse("unesco-0252" in packetText)
                assertFalse("expectedAnswer" in packetText)

                val keyById = key.items.associateBy { it.itemId }
                for (item in packet.items) {
                    assertTrue(item.imageFile.startsWith("images/item-"))
                    val imgFile = File(outDir, item.imageFile)
                    assertTrue(imgFile.isFile && imgFile.length() > 0L)
                    assertEquals(5, item.candidates.size)
                    assertEquals(5, item.candidates.distinct().size)

                    val expected = keyById.getValue(item.itemId).expectedAnswer
                    val pos = item.candidates.indexOf(expected)
                    assertTrue(pos in 0..4)
                    if (keyById.getValue(item.itemId).artKey == "sight-eiffel-tower") {
                        positionsSeen += pos
                    }
                }
            }
            assertEquals(setOf(0, 1, 2, 3, 4), positionsSeen, "True answer position must vary across all 5 slots")
            assertTrue(firstItemOrderings.size > 1, "Item presentation order should shuffle across seeds")
        } finally {
            outBase.deleteRecursively()
        }
    }

    @Test
    fun serialPropertyUsesMotifPromptModeAndRecordPreservesAttemptsAndIndependence() {
        val tmpRoot = Files.createTempDirectory("place-art-g4-record").toFile()
        try {
            val repoRoot = locateRepoRoot()
            val artRoot = copySyntheticReviewedFixtures(repoRoot, tmpRoot)

            // Reset sight-eiffel-tower to DRAWN to test the full synthetic record lifecycle.
            val regFile = File(artRoot, "registry/fixtures-01.tsv")
            val regRows = PlaceArtTsvCodec.readRegistry(regFile).map { row ->
                if (row.artKey == "sight-eiffel-tower") row.copy(status = "DRAWN") else row
            }
            PlaceArtTsvCodec.writeRegistryPreservingComments(regFile, regRows)

            val artReviewFile = File(artRoot, "artwork-reviews/fixtures/01/sight-eiffel-tower.json")
            val existingG3 = lenientJson.decodeFromString<ArtworkReviewEvidence>(artReviewFile.readText(Charsets.UTF_8)).g3
            // Keep synthetic G3 approved without G4 attempts initially.
            val skeleton = ArtworkReviewEvidence(
                schemaVersion = 1,
                artKey = "sight-eiffel-tower",
                svgSha256 = sha256Hex(File(artRoot, "places/fixtures/01/sight-eiffel-tower.svg")),
                placeSha256 = PlaceArtEditionLoader.load(repoRoot, artRoot).placesByKey.getValue("sight-eiffel-tower").placeSha256(),
                briefSha256 = PlaceArtEditionLoader.load(repoRoot, artRoot).shards.getValue("fixtures/01").briefRows.first { it.artKey == "sight-eiffel-tower" }.briefSha256(),
                directionSha256 = sha256Hex(File(artRoot, "STYLE.md")),
                factualReviewSha256 = sha256Hex(File(artRoot, "reviews/fixtures/01/sight-eiffel-tower.json")),
                rendererVersion = PlaceArtRendererIdentity.currentVersion(),
                author = "fixture-artist",
                g1 = G1Evidence(true, 0.77, true, "2026-12-15"),
                g2 = G2Evidence(true, 0.2),
                g3 = existingG3,
                g4 = G4Evidence(false, "", "", "", emptyList())
            )
            artReviewFile.writeText(Json { prettyPrint = true; encodeDefaults = true }.encodeToString(ArtworkReviewEvidence.serializer(), skeleton), Charsets.UTF_8)

            var edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val prepDir = File(tmpRoot, "g4-pkt")
            val prep = PlaceArtRecognitionEngine.prepare(
                edition = edition,
                shardArg = "fixtures/01",
                outDir = prepDir,
                artKeyFilter = "sight-eiffel-tower",
                seed = "record-seed",
                createdAt = "2026-12-15"
            )
            val key = lenientJson.decodeFromString<RecognitionAnswerKey>(prep.keyFile.readText(Charsets.UTF_8)).items.single()
            val wrongCandidate = key.candidates.first { it != key.expectedAnswer }

            // 1. Self-review by artist must fail.
            val selfReview = PlaceArtRecognitionEngine.record(
                edition = edition,
                keyFile = prep.keyFile,
                submissions = mapOf(key.itemId to key.expectedAnswer),
                reviewer = "fixture-artist",
                reviewedOn = "2026-12-15",
                updateRegistry = true
            )
            assertFalse(selfReview.passed)
            assertTrue(selfReview.errors.any { "must differ from artwork author" in it })

            // 2. Wrong answer preserves attempt #1 (correct=false) and refuses REVIEWED promotion.
            val failedAttempt = PlaceArtRecognitionEngine.record(
                edition = edition,
                keyFile = prep.keyFile,
                submissions = mapOf(key.itemId to wrongCandidate),
                reviewer = "independent-session-g4",
                reviewedOn = "2026-12-15",
                updateRegistry = true
            )
            assertFalse(failedAttempt.passed)
            assertEquals("DRAWN", PlaceArtTsvCodec.readRegistry(regFile).first { it.artKey == "sight-eiffel-tower" }.status)
            val afterFail = lenientJson.decodeFromString<ArtworkReviewEvidence>(artReviewFile.readText(Charsets.UTF_8))
            assertEquals(1, afterFail.g4.attempts.size)
            assertFalse(afterFail.g4.attempts[0].correct)

            // 3. A disclosed answer cannot be reused, even in a fresh packet with the same SVG.
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val replay = PlaceArtRecognitionEngine.record(
                edition, prep.keyFile, mapOf(key.itemId to key.expectedAnswer),
                reviewer = "independent-session-g4", reviewedOn = "2026-12-15", updateRegistry = true
            )
            assertFalse(replay.passed)
            assertTrue(replay.errors.any { "already recorded" in it })
            val fresh = PlaceArtRecognitionEngine.prepare(edition, "fixtures/01", File(tmpRoot, "fresh"), "sight-eiffel-tower", "fresh-seed")
            val freshKey = lenientJson.decodeFromString<RecognitionAnswerKey>(fresh.keyFile.readText()).items.single()
            val noRedraw = PlaceArtRecognitionEngine.record(
                edition, fresh.keyFile, mapOf(freshKey.itemId to freshKey.expectedAnswer),
                reviewer = "fresh-reviewer", updateRegistry = true
            )
            assertFalse(noRedraw.passed)
            assertTrue(noRedraw.errors.any { "revised SVG" in it })
            val authorOverride = PlaceArtRecognitionEngine.record(
                edition, fresh.keyFile, mapOf(freshKey.itemId to freshKey.expectedAnswer),
                reviewer = "fixture-artist", authorOverride = "other-author"
            )
            assertFalse(authorOverride.passed)
            assertTrue(authorOverride.errors.any { "cannot be overridden" in it })

            // A comment-only edit changes the SVG hash but not the rendered ICON.
            val redraw = File(artRoot, "places/fixtures/01/sight-eiffel-tower.svg")
            val originalSvg = redraw.readText()
            redraw.appendText("<!-- no visual change -->\n")
            val cosmetic = PlaceArtRecognitionEngine.prepare(edition, "fixtures/01", File(tmpRoot, "cosmetic"), "sight-eiffel-tower", "cosmetic-seed")
            val cosmeticKey = lenientJson.decodeFromString<RecognitionAnswerKey>(cosmetic.keyFile.readText()).items.single()
            val noVisualChange = PlaceArtRecognitionEngine.record(
                edition, cosmetic.keyFile, mapOf(cosmeticKey.itemId to cosmeticKey.expectedAnswer),
                reviewer = "fresh-reviewer", updateRegistry = true
            )
            assertFalse(noVisualChange.passed)
            assertTrue(noVisualChange.errors.any { "revised SVG" in it })

            // Redraw requires fresh G3; recording G4 must not renew old factual approval.
            redraw.writeText(originalSvg.replace("M34 62 L62 62", "M34 66 L62 66"))
            val newHash = sha256Hex(redraw)
            PlaceArtTsvCodec.writeRegistryPreservingComments(regFile, PlaceArtTsvCodec.readRegistry(regFile).map {
                if (it.artKey == "sight-eiffel-tower") it.copy(sourceHash = newHash) else it
            })
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val revised = PlaceArtRecognitionEngine.prepare(edition, "fixtures/01", File(tmpRoot, "revised"), "sight-eiffel-tower", "revised-seed")
            val revisedKey = lenientJson.decodeFromString<RecognitionAnswerKey>(revised.keyFile.readText()).items.single()
            val staleG3 = PlaceArtRecognitionEngine.record(
                edition, revised.keyFile, mapOf(revisedKey.itemId to revisedKey.expectedAnswer),
                reviewer = "fresh-reviewer", updateRegistry = true
            )
            assertFalse(staleG3.passed)
            val afterRedraw = lenientJson.decodeFromString<ArtworkReviewEvidence>(artReviewFile.readText())
            assertFalse(afterRedraw.g3.passed)
            assertEquals(2, afterRedraw.g4.attempts.size)
            assertFalse(afterRedraw.g4.attempts.first().correct)
            assertEquals("independent-session-g4", afterRedraw.g4.attempts.first().reviewer)
            assertEquals("DRAWN", PlaceArtTsvCodec.readRegistry(regFile).first { it.artKey == "sight-eiffel-tower" }.status)

            // Independent G3 review on the new binding and a fresh G4 packet permit promotion.
            val renewed = afterRedraw.copy(g3 = existingG3.copy(inputBinding = afterRedraw.inputBinding()))
            artReviewFile.writeText(Json { prettyPrint = true; encodeDefaults = true }.encodeToString(ArtworkReviewEvidence.serializer(), renewed))
            val finalPacket = PlaceArtRecognitionEngine.prepare(edition, "fixtures/01", File(tmpRoot, "final"), "sight-eiffel-tower", "final-seed")
            val finalKey = lenientJson.decodeFromString<RecognitionAnswerKey>(finalPacket.keyFile.readText()).items.single()
            val passedAttempt = PlaceArtRecognitionEngine.record(
                edition, finalPacket.keyFile, mapOf(finalKey.itemId to finalKey.expectedAnswer),
                reviewer = "new-independent-session", updateRegistry = true
            )
            assertTrue(passedAttempt.passed, passedAttempt.errors.toString())
            assertTrue(passedAttempt.outcomes.single().registryUpdated)
            assertEquals("REVIEWED", PlaceArtTsvCodec.readRegistry(regFile).first { it.artKey == "sight-eiffel-tower" }.status)
            val finalEvidence = lenientJson.decodeFromString<ArtworkReviewEvidence>(artReviewFile.readText())
            assertEquals(3, finalEvidence.g4.attempts.size)
            assertFalse(finalEvidence.g4.attempts.first().correct)

            // 4. Stale packet fails after SVG edit.
            val svgFile = File(artRoot, "places/fixtures/01/sight-eiffel-tower.svg")
            svgFile.writeText(svgFile.readText(Charsets.UTF_8) + "<!-- modified -->\n", Charsets.UTF_8)
            edition = PlaceArtEditionLoader.load(repoRoot, artRoot)
            val staleRes = PlaceArtRecognitionEngine.record(
                edition = edition,
                keyFile = prep.keyFile,
                submissions = mapOf(key.itemId to key.expectedAnswer),
                reviewer = "independent-session-g4",
                reviewedOn = "2026-12-15"
            )
            assertFalse(staleRes.passed)
            assertTrue(staleRes.errors.any { "stale" in it })

            // 5. Serial multi-component place uses MOTIF promptMode with motif descriptions.
            val serialPlace = edition.placesByKey.getValue("sight-matterhorn").copy(componentCount = 3)
            val serialBrief = edition.shards.getValue("fixtures/01").briefRows.first { it.artKey == "sight-matterhorn" }
            assertEquals("MOTIF", PlaceArtPromptAnswer.promptModeFor(serialPlace, serialBrief))
            assertNotEquals(
                serialPlace.nameEn,
                PlaceArtPromptAnswer.expectedAnswer(serialPlace, serialBrief, "MOTIF")
            )
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    private fun locateRepoRoot(): File =
        listOf(File("."), File("..")).firstOrNull { File(it, "catalogue-art/manifest.json").isFile }
            ?: error("Could not locate repository root from ${File(".").absolutePath}")
}
