package io.tripventory.compose.art

import io.tripventory.shared.art.PlaceArtAuthoring
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.awt.image.BufferedImage
import java.io.File
import java.security.SecureRandom
import java.time.LocalDate
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
internal data class BlindRecognitionItem(
    val itemId: String,
    val imageFile: String,
    val promptMode: String,
    val candidates: List<String>
)

@Serializable
internal data class BlindRecognitionPacket(
    val schemaVersion: Int = 1,
    val testId: String,
    val shard: String,
    val createdAt: String,
    val items: List<BlindRecognitionItem>
)

@Serializable
internal data class RecognitionAnswerKeyItem(
    val itemId: String,
    val artKey: String,
    val shard: String,
    val promptMode: String,
    val expectedAnswer: String,
    val candidates: List<String>,
    val svgSha256: String,
    val placeSha256: String,
    val briefSha256: String,
    val directionSha256: String,
    val factualReviewSha256: String,
    val rendererVersion: String
)

@Serializable
internal data class RecognitionAnswerKey(
    val schemaVersion: Int = 1,
    val testId: String,
    val shard: String,
    val createdAt: String,
    val items: List<RecognitionAnswerKeyItem>
)

internal data class RecognitionPrepareResult(
    val testId: String,
    val packetFile: File,
    val keyFile: File,
    val itemCount: Int
)

internal data class RecognitionRecordOutcome(
    val artKey: String,
    val attemptNumber: Int,
    val correct: Boolean,
    val registryUpdated: Boolean
)

internal data class RecognitionRecordResult(
    val outcomes: List<RecognitionRecordOutcome>,
    val errors: List<String>
) {
    val passed: Boolean get() = errors.isEmpty()
}

internal object PlaceArtRecognitionEngine {
    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }
    private val lenientJson = Json { ignoreUnknownKeys = true }
    private val NON_INDEPENDENT_NAMES = setOf("auto", "validator", "bot", "system")

    fun prepare(
        edition: LoadedEdition,
        shardArg: String,
        outDir: File,
        artKeyFilter: String? = null,
        seed: String? = null,
        createdAt: String = LocalDate.now().toString()
    ): RecognitionPrepareResult {
        PlaceArtSkikoBootstrap.ensureInitialized()
        require(BriefAndFactualReviewValidator.isStrictIsoDate(createdAt)) {
            "createdAt must be an ISO calendar date, got '$createdAt'"
        }

        val targetRows: List<Pair<String, ArtRegistryRow>> = if (shardArg == "golden") {
            edition.shards.entries.flatMap { (shardName, s) ->
                s.registryRows.filter { it.artKey in edition.goldenArtKeys }.map { shardName to it }
            }
        } else {
            val s = edition.shards[shardArg] ?: throw IllegalArgumentException("Unknown shard '$shardArg'")
            s.registryRows.map { shardArg to it }
        }.filter { (_, row) -> artKeyFilter == null || row.artKey == artKeyFilter }

        val drawnRows = targetRows.filter { (shardName, row) ->
            edition.svgFile(shardName, row.artKey).isFile
        }
        require(drawnRows.isNotEmpty()) {
            "No drawn SVGs found for recognition test in shard '$shardArg'" +
                (artKeyFilter?.let { " (artKey=$it)" } ?: "")
        }

        val allPlaces = edition.placesByKey.values.toList()
        val allBriefsByKey = edition.shards.values
            .flatMap { it.briefRows }
            .associateBy { it.artKey }

        val salt = seed?.ifBlank { null } ?: randomHex(16)
        val testId = "g4-" + sha256Hex("$salt:$shardArg:$createdAt".toByteArray(Charsets.UTF_8)).take(12)
        val rendererVersion = PlaceArtRendererIdentity.currentVersion()
        val styleFile = edition.styleGuideFile()
        val directionSha = if (styleFile.isFile) sha256Hex(styleFile) else ""

        val imagesDir = File(outDir, "images").apply { mkdirs() }

        data class PreparedEntry(
            val orderSortKey: String,
            val blindItem: BlindRecognitionItem,
            val keyItem: RecognitionAnswerKeyItem
        )

        val prepared = mutableListOf<PreparedEntry>()
        for ((shardName, row) in drawnRows) {
            val place = edition.placesByKey[row.artKey]
                ?: throw IllegalArgumentException("Missing place metadata for '${row.artKey}'")
            val brief = allBriefsByKey[row.artKey]
                ?: throw IllegalArgumentException("Missing brief for '${row.artKey}'")
            val svgFile = edition.svgFile(shardName, row.artKey)
            val drawing = PlaceArtAuthoring.parse(row.artKey, svgFile.readText(Charsets.UTF_8))

            val promptMode = PlaceArtPromptAnswer.promptModeFor(place, brief)
            val expectedAnswer = PlaceArtPromptAnswer.expectedAnswer(place, brief, promptMode)
            val distractors = selectNearestDistractors(place, allPlaces, allBriefsByKey, promptMode, expectedAnswer)
            val itemId = "item-" + sha256Hex("$salt:id:${row.artKey}".toByteArray(Charsets.UTF_8)).take(12)
            val candidates = deterministicShuffle(
                list = listOf(expectedAnswer) + distractors,
                seedKey = "$salt:cand:$itemId"
            )

            val imageRelPath = "images/$itemId.png"
            renderBlindIconTile(drawing, File(imagesDir, "$itemId.png"))

            val factualFile = edition.factualReviewFile(shardName, row.artKey)
            val factualSha = if (factualFile.isFile) sha256Hex(factualFile) else ""
            val sortKey = sha256Hex("$salt:order:$itemId".toByteArray(Charsets.UTF_8))

            prepared += PreparedEntry(
                orderSortKey = sortKey,
                blindItem = BlindRecognitionItem(
                    itemId = itemId,
                    imageFile = imageRelPath,
                    promptMode = promptMode,
                    candidates = candidates
                ),
                keyItem = RecognitionAnswerKeyItem(
                    itemId = itemId,
                    artKey = row.artKey,
                    shard = shardName,
                    promptMode = promptMode,
                    expectedAnswer = expectedAnswer,
                    candidates = candidates,
                    svgSha256 = sha256Hex(svgFile),
                    placeSha256 = place.placeSha256(),
                    briefSha256 = brief.briefSha256(),
                    directionSha256 = directionSha,
                    factualReviewSha256 = factualSha,
                    rendererVersion = rendererVersion
                )
            )
        }

        prepared.sortBy { it.orderSortKey }

        val packet = BlindRecognitionPacket(
            schemaVersion = 1,
            testId = testId,
            shard = shardArg,
            createdAt = createdAt,
            items = prepared.map { it.blindItem }
        )
        val key = RecognitionAnswerKey(
            schemaVersion = 1,
            testId = testId,
            shard = shardArg,
            createdAt = createdAt,
            items = prepared.map { it.keyItem }
        )

        val packetFile = File(outDir, "blind-packet.json")
        val keyFile = File(outDir, "answer-key.json")
        PlaceArtTsvCodec.atomicWriteText(packetFile, prettyJson.encodeToString(packet) + "\n")
        PlaceArtTsvCodec.atomicWriteText(keyFile, prettyJson.encodeToString(key) + "\n")
        return RecognitionPrepareResult(testId, packetFile, keyFile, prepared.size)
    }

    fun record(
        edition: LoadedEdition,
        keyFile: File,
        submissions: Map<String, String>,
        reviewer: String,
        authorOverride: String? = null,
        reviewedOn: String = LocalDate.now().toString(),
        updateRegistry: Boolean = false,
        expectedRendererVersion: String = PlaceArtRendererIdentity.currentVersion()
    ): RecognitionRecordResult {
        val cleanReviewer = reviewer.trim()
        require(cleanReviewer.isNotEmpty()) { "Independent --reviewer must not be blank" }
        require(cleanReviewer.lowercase() !in NON_INDEPENDENT_NAMES) {
            "Reviewer '$cleanReviewer' is not an independent human/session reviewer"
        }
        require(BriefAndFactualReviewValidator.isStrictIsoDate(reviewedOn)) {
            "reviewedOn must be an ISO calendar date, got '$reviewedOn'"
        }
        require(keyFile.isFile) { "Answer key file not found: ${keyFile.path}" }
        require(submissions.isNotEmpty()) { "No answers supplied to record" }

        val keyPacket = lenientJson.decodeFromString<RecognitionAnswerKey>(keyFile.readText(Charsets.UTF_8))
        val keysByItemId = keyPacket.items.associateBy { it.itemId }

        val outcomes = mutableListOf<RecognitionRecordOutcome>()
        val errors = mutableListOf<String>()
        val currentShards = edition.shards.toMutableMap()

        for ((itemId, rawChoice) in submissions) {
            val keyItem = keysByItemId[itemId]
            if (keyItem == null) {
                errors += "Unknown recognition itemId '$itemId' in ${keyFile.path}"
                continue
            }
            val shardData = currentShards[keyItem.shard]
            if (shardData == null) {
                errors += "${keyItem.artKey}: unknown shard '${keyItem.shard}'"
                continue
            }
            val row = shardData.registryRows.firstOrNull { it.artKey == keyItem.artKey }
            val brief = shardData.briefRows.firstOrNull { it.artKey == keyItem.artKey }
            val place = edition.placesByKey[keyItem.artKey]
            if (row == null || brief == null || place == null) {
                errors += "${keyItem.artKey}: missing registry, brief, or place metadata"
                continue
            }

            val svgFile = edition.svgFile(keyItem.shard, keyItem.artKey)
            if (!svgFile.isFile) {
                errors += "${keyItem.artKey}: SVG missing (${svgFile.path})"
                continue
            }
            val actualSvgSha = sha256Hex(svgFile)
            val actualPlaceSha = place.placeSha256()
            val actualBriefSha = brief.briefSha256()
            val styleFile = edition.styleGuideFile()
            val actualDirSha = if (styleFile.isFile) sha256Hex(styleFile) else ""
            val factualFile = edition.factualReviewFile(keyItem.shard, keyItem.artKey)
            val actualFactualSha = if (factualFile.isFile) sha256Hex(factualFile) else ""

            if (actualSvgSha != keyItem.svgSha256 ||
                actualPlaceSha != keyItem.placeSha256 ||
                actualBriefSha != keyItem.briefSha256 ||
                actualDirSha != keyItem.directionSha256 ||
                actualFactualSha != keyItem.factualReviewSha256 ||
                keyItem.rendererVersion != expectedRendererVersion
            ) {
                errors += "${keyItem.artKey}: recognition packet '$itemId' is stale relative to current inputs or renderer; re-run recognize prepare"
                continue
            }

            val artReviewFile = edition.artworkReviewFile(keyItem.shard, keyItem.artKey)
            val existing = if (artReviewFile.isFile) {
                try {
                    lenientJson.decodeFromString<ArtworkReviewEvidence>(artReviewFile.readText(Charsets.UTF_8))
                } catch (e: Exception) {
                    errors += "${keyItem.artKey}: invalid existing artwork review; repair before recording: ${e.message}"
                    continue
                }
            } else {
                null
            }
            val binding = listOf(actualSvgSha, actualPlaceSha, actualBriefSha, actualDirSha, actualFactualSha, expectedRendererVersion)
            val previousAttempts = existing?.g4?.attempts.orEmpty()
            if (previousAttempts.any { it.testId == keyPacket.testId }) {
                errors += "${keyItem.artKey}: recognition test already recorded; prepare a new blind packet"
                continue
            }
            if (existing != null && authorOverride != null && !authorOverride.trim().equals(existing.author.trim(), ignoreCase = true)) {
                errors += "${keyItem.artKey}: existing artwork author cannot be overridden during recognition"
                continue
            }
            val iconSha = iconFingerprint(PlaceArtAuthoring.parse(keyItem.artKey, svgFile.readText(Charsets.UTF_8)))
            if (previousAttempts.any { !it.correct && (it.inputBinding.firstOrNull() == actualSvgSha ||
                        it.iconSha256 == iconSha || it.reviewer.equals(cleanReviewer, ignoreCase = true)) }) {
                errors += "${keyItem.artKey}: failed recognition requires revised SVG and a fresh independent reviewer"
                continue
            }

            val author = existing?.author?.trim()?.ifEmpty { null }
                ?: authorOverride?.trim()?.ifEmpty { null }
            if (author == null) {
                errors += "${keyItem.artKey}: --author is required when creating initial artwork-review JSON"
                continue
            }
            if (cleanReviewer.equals(author, ignoreCase = true)) {
                errors += "${keyItem.artKey}: G4 reviewer '$cleanReviewer' must differ from artwork author '$author'"
                continue
            }
            if (existing?.g3?.reviewer?.trim()?.equals(cleanReviewer, ignoreCase = true) == true) {
                errors += "${keyItem.artKey}: G4 requires a separate reviewer session from G3"
                continue
            }
            val factualAuthor = if (factualFile.isFile) {
                runCatching {
                    lenientJson.parseToJsonElement(factualFile.readText(Charsets.UTF_8))
                        .jsonObject["author"]?.jsonPrimitive?.content?.trim().orEmpty()
                }.getOrDefault("")
            } else ""
            if (factualAuthor.isNotEmpty() && cleanReviewer.equals(factualAuthor, ignoreCase = true)) {
                errors += "${keyItem.artKey}: G4 reviewer '$cleanReviewer' must differ from brief author '$factualAuthor'"
                continue
            }

            val expectedMode = PlaceArtPromptAnswer.promptModeFor(place, brief)
            val expectedAnswer = PlaceArtPromptAnswer.expectedAnswer(place, brief, expectedMode)
            val allBriefs = edition.shards.values.flatMap { it.briefRows }.associateBy { it.artKey }
            val expectedCandidates = selectNearestDistractors(place, edition.placesByKey.values.toList(), allBriefs, expectedMode, expectedAnswer) + expectedAnswer
            if (keyPacket.schemaVersion != 1 || keyPacket.testId.isBlank() || keyItem.promptMode != expectedMode ||
                keyItem.expectedAnswer != expectedAnswer || keyItem.candidates.size != 5 ||
                keyItem.candidates.toSet() != expectedCandidates.toSet()
            ) {
                errors += "${keyItem.artKey}: recognition key does not match current prompt and candidate set"
                continue
            }
            val selectedCandidate = resolveCandidateChoice(rawChoice, keyItem.candidates)
            if (selectedCandidate == null) {
                errors += "${keyItem.artKey}: invalid choice '$rawChoice' for item '$itemId' (expected 1..5 or exact candidate name)"
                continue
            }
            val correct = selectedCandidate == keyItem.expectedAnswer

            val (parsedDrawing, g1Result) = PlaceArtG1Gate.evaluate(keyItem.artKey, svgFile, brief, edition.canonicalPalette)
            val updatedAttempts = existing?.g4?.attempts.orEmpty() + RecognitionAttemptRecord(
                attemptNumber = (existing?.g4?.attempts?.size ?: 0) + 1,
                promptMode = keyItem.promptMode,
                candidates = keyItem.candidates,
                selectedCandidate = selectedCandidate,
                correct = correct,
                recordedAt = reviewedOn,
                reviewer = cleanReviewer,
                testId = keyPacket.testId,
                expectedAnswer = expectedAnswer,
                inputBinding = binding,
                iconSha256 = iconSha
            )

            val updatedG1 = G1Evidence(
                passed = g1Result.passed,
                occupancyRatio = g1Result.metrics?.occupancyRatio ?: 0.0,
                legibleAt24dp = g1Result.passed,
                checkedOn = reviewedOn
            )
            val updatedG2 = computeG2Evidence(
                edition = edition.copy(shards = currentShards),
                targetKey = keyItem.artKey,
                targetDrawing = parsedDrawing,
                existingReview = existing,
                rendererVersion = expectedRendererVersion
            )
            val updatedG3 = existing?.g3?.takeIf { it.inputBinding == binding } ?: G3Evidence(
                passed = false,
                reviewer = "",
                reviewedOn = "",
                verifiedFeatures = emptyList(),
                notes = "Pending independent G3 factual review",
                inputBinding = binding
            )
            val updatedG4 = G4Evidence(
                passed = correct,
                reviewer = cleanReviewer,
                reviewedOn = reviewedOn,
                testId = keyPacket.testId,
                attempts = updatedAttempts
            )

            val updatedEvidence = ArtworkReviewEvidence(
                schemaVersion = 1,
                artKey = keyItem.artKey,
                svgSha256 = actualSvgSha,
                placeSha256 = actualPlaceSha,
                briefSha256 = actualBriefSha,
                directionSha256 = actualDirSha,
                factualReviewSha256 = actualFactualSha,
                rendererVersion = expectedRendererVersion,
                author = author,
                g1 = updatedG1,
                g2 = updatedG2,
                g3 = updatedG3,
                g4 = updatedG4
            )
            PlaceArtTsvCodec.atomicWriteText(artReviewFile, prettyJson.encodeToString(updatedEvidence) + "\n")

            var registryUpdated = false
            if (row.status == "REVIEWED" && (!correct || !updatedG3.passed || !updatedG1.passed || !updatedG2.passed)) {
                val downgraded = shardData.registryRows.map { r -> if (r.artKey == row.artKey) r.copy(status = "DRAWN", sourceHash = actualSvgSha) else r }
                PlaceArtTsvCodec.writeRegistryPreservingComments(shardData.registryFile, downgraded)
                currentShards[keyItem.shard] = shardData.copy(registryRows = downgraded)
            }
            if (!correct) {
                errors += "${keyItem.artKey}: G4 attempt #${updatedAttempts.size} failed " +
                    "(selected '$selectedCandidate', expected '${keyItem.expectedAnswer}'); registry not promoted"
            } else if (updateRegistry) {
                val tentativeRows = shardData.registryRows.map { r ->
                    if (r.artKey == row.artKey) r.copy(status = "REVIEWED", sourceHash = actualSvgSha) else r
                }
                val updatedShard = shardData.copy(registryRows = tentativeRows)
                val tentativeShards = currentShards.toMutableMap().apply {
                    put(keyItem.shard, updatedShard)
                }
                val tentativeEdition = edition.copy(shards = tentativeShards)
                val checkReport = PlaceArtValidator.validate(
                    edition = tentativeEdition,
                    mode = ValidateMode.Shard(keyItem.shard),
                    expectedRendererVersion = expectedRendererVersion
                )
                val relevantErrors = checkReport.errors
                if (relevantErrors.isEmpty()) {
                    PlaceArtTsvCodec.writeRegistryPreservingComments(shardData.registryFile, tentativeRows)
                    currentShards[keyItem.shard] = updatedShard
                    registryUpdated = true
                } else {
                    errors += relevantErrors
                }
            }

            outcomes += RecognitionRecordOutcome(
                artKey = keyItem.artKey,
                attemptNumber = updatedAttempts.size,
                correct = correct,
                registryUpdated = registryUpdated
            )
        }

        return RecognitionRecordResult(outcomes, errors)
    }

    fun readSubmissionsFile(file: File): Map<String, String> {
        val el = lenientJson.parseToJsonElement(file.readText(Charsets.UTF_8))
        val obj = el.jsonObject
        val targetObj: JsonObject = (obj["answers"] as? JsonObject) ?: obj
        return targetObj.entries.associate { (k, v) -> k to v.jsonPrimitive.content }
    }

    // Two catalogue records depict the same park. Keep both artworks, but offer
    // only one name per question even when both records are distractors.
    private fun nameIdentity(key: String) = when (key) {
        "sight-vatnajokull" -> "unesco-1604"
        else -> key
    }

    internal fun selectNearestDistractors(
        target: ArtPlaceRecord,
        allPlaces: List<ArtPlaceRecord>,
        briefsByKey: Map<String, ArtBriefRow>,
        promptMode: String,
        expectedAnswer: String
    ): List<String> {
        val targetCountries = target.countries.toSet()
        val seenLabels = linkedSetOf(expectedAnswer)
        val candidates = mutableListOf<Triple<Int, Double, Pair<String, String>>>()

        for (other in allPlaces) {
            if (other.artKey == target.artKey) continue
            val otherBrief = briefsByKey[other.artKey] ?: continue
            val label = if (promptMode == "MOTIF") {
                otherBrief.signatureFeature.ifBlank { otherBrief.mustShowFeatures.firstOrNull() ?: otherBrief.subject }
            } else {
                other.nameEn.ifBlank { otherBrief.subject }
            }.trim()
            if (label.isEmpty() || label == expectedAnswer) continue

            val sameCat = other.category == target.category
            val sameCountry = other.countries.any { it in targetCountries }
            val sameRegion = other.unescoRegion == target.unescoRegion
            val sameGroup = other.group == target.group

            val tier = when {
                sameCat && sameCountry -> 0
                sameCat && sameRegion -> 1
                sameCat -> 2
                sameGroup && sameCountry -> 3
                sameGroup && sameRegion -> 4
                else -> 5
            }
            val dist = haversineKm(target, other)
            candidates += Triple(tier, dist, other.artKey to label)
        }

        candidates.sortWith(
            compareBy<Triple<Int, Double, Pair<String, String>>> { it.first }
                .thenBy { it.second }
                .thenBy { it.third.first }
        )

        val picked = mutableListOf<String>()
        val seenPlaces = mutableSetOf(nameIdentity(target.artKey))
        for ((_, _, pair) in candidates) {
            if (promptMode == "NAME" && nameIdentity(pair.first) in seenPlaces) continue
            if (seenLabels.add(pair.second)) {
                seenPlaces += nameIdentity(pair.first)
                picked += pair.second
                if (picked.size == 4) break
            }
        }
        require(picked.size == 4) {
            "Not enough distinct distractor candidates for '${target.artKey}' (found ${picked.size}, need 4)"
        }
        return picked
    }

    private fun computeG2Evidence(
        edition: LoadedEdition,
        targetKey: String,
        targetDrawing: io.tripventory.shared.art.PlaceArtDrawing?,
        existingReview: ArtworkReviewEvidence?,
        rendererVersion: String
    ): G2Evidence {
        val drawings = linkedMapOf<String, io.tripventory.shared.art.PlaceArtDrawing>()
        val masks = linkedMapOf<String, PlaceArtG2Gate.SilhouetteMask>()
        val hashes = linkedMapOf<String, String>()
        val reviews = linkedMapOf<String, ArtworkReviewEvidence>()
        for ((shardName, shardData) in edition.shards) {
            for (row in shardData.registryRows) {
                val svg = edition.svgFile(shardName, row.artKey)
                if (!svg.isFile) continue
                val drawing = if (row.artKey == targetKey) {
                    targetDrawing
                } else {
                    runCatching { PlaceArtAuthoring.parse(row.artKey, svg.readText(Charsets.UTF_8)) }.getOrNull()
                } ?: continue
                drawings[row.artKey] = drawing
                masks[row.artKey] = PlaceArtG2Gate.silhouetteMask32(drawing)
                hashes[row.artKey] = sha256Hex(svg)
                val reviewFile = edition.artworkReviewFile(shardName, row.artKey)
                if (row.artKey == targetKey) {
                    if (existingReview != null) reviews[row.artKey] = existingReview
                } else if (reviewFile.isFile) {
                    runCatching { lenientJson.decodeFromString<ArtworkReviewEvidence>(reviewFile.readText(Charsets.UTF_8)) }
                        .onSuccess { reviews[row.artKey] = it }
                }
            }
        }
        // Keep only pair approvals still bound to both current drawings and the renderer.
        val siblingReviews = existingReview?.g2?.siblingReviews.orEmpty().filter {
            it.ownerSvgSha256 == hashes[targetKey] && it.peerSvgSha256 == hashes[it.peerArtKey] &&
                it.rendererVersion == rendererVersion
        }
        if (existingReview != null) {
            reviews[targetKey] = existingReview.copy(g2 = existingReview.g2.copy(siblingReviews = siblingReviews))
        }
        if (targetDrawing == null || targetKey !in masks) {
            return G2Evidence(passed = false, maxIoU = 0.0, siblingReviews = siblingReviews)
        }
        val (groups, groupErrors) = PlaceArtG2Gate.buildSiblingGroups(edition.shards.values.flatMap { it.registryRows })
        val (maxIoU, nearestKey, result) = PlaceArtG2Gate.evaluateTarget(
            targetKey, targetDrawing, masks, drawings, groups, reviews, hashes, rendererVersion
        )
        return G2Evidence(
            passed = groupErrors.isEmpty() && result.second.isEmpty(),
            maxIoU = maxIoU,
            nearestArtKey = nearestKey,
            siblingReviews = siblingReviews
        )
    }

    private fun resolveCandidateChoice(rawChoice: String, candidates: List<String>): String? {
        val trimmed = rawChoice.trim()
        val idx = trimmed.toIntOrNull()
        if (idx != null) {
            return candidates.getOrNull(idx - 1)
        }
        return candidates.firstOrNull { it == trimmed }
    }

    internal fun iconFingerprint(drawing: io.tripventory.shared.art.PlaceArtDrawing): String {
        PlaceArtSkikoBootstrap.ensureInitialized()
        val pixels = java.nio.ByteBuffer.allocate(2 * 48 * 48 * 4)
        for (dark in listOf(true, false)) {
            val bitmap = PlaceArtRasterizer.renderDrawing(drawing, InkState.INKED, 48, darkTheme = dark, lod = ArtLod.ICON)
            val argb = IntArray(48 * 48)
            bitmap.readPixels(argb)
            for (pixel in argb) pixels.putInt(pixel)
        }
        return sha256Hex(pixels.array())
    }

    private fun renderBlindIconTile(drawing: io.tripventory.shared.art.PlaceArtDrawing, outFile: File) {
        val darkBmp = PlaceArtRasterizer.renderDrawing(drawing, InkState.INKED, 48, darkTheme = true, lod = ArtLod.ICON)
        val lightBmp = PlaceArtRasterizer.renderDrawing(drawing, InkState.INKED, 48, darkTheme = false, lod = ArtLod.ICON)
        val tile = BufferedImage(120, 64, BufferedImage.TYPE_INT_ARGB)
        PlaceArtPngWriter.fillRect(tile, 0, 0, 120, 64, 0xFF11161D.toInt())
        PlaceArtPngWriter.fillRect(tile, 4, 4, 54, 56, 0xFF1C2128.toInt())
        PlaceArtPngWriter.drawRectBorder(tile, 4, 4, 54, 56, 0xFF334155.toInt())
        PlaceArtPngWriter.fillRect(tile, 62, 4, 54, 56, 0xFFF7F4EC.toInt())
        PlaceArtPngWriter.drawRectBorder(tile, 62, 4, 54, 56, 0xFFCBD5E1.toInt())
        PlaceArtPngWriter.drawImageBlended(tile, PlaceArtPngWriter.toBufferedImage(darkBmp), 7, 8)
        PlaceArtPngWriter.drawImageBlended(tile, PlaceArtPngWriter.toBufferedImage(lightBmp), 65, 8)
        PlaceArtPngWriter.writePng(tile, outFile)
    }

    private fun deterministicShuffle(list: List<String>, seedKey: String): List<String> {
        val mutable = list.toMutableList()
        for (i in mutable.lastIndex downTo 1) {
            val digest = sha256Bytes("$seedKey:$i".toByteArray(Charsets.UTF_8))
            val raw = ((digest[0].toInt() and 0x7F) shl 24) or
                ((digest[1].toInt() and 0xFF) shl 16) or
                ((digest[2].toInt() and 0xFF) shl 8) or
                (digest[3].toInt() and 0xFF)
            val j = raw % (i + 1)
            val tmp = mutable[i]
            mutable[i] = mutable[j]
            mutable[j] = tmp
        }
        return mutable
    }

    private fun sha256Bytes(bytes: ByteArray): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun haversineKm(a: ArtPlaceRecord, b: ArtPlaceRecord): Double {
        val lat1 = a.latitude.toDoubleOrNull() ?: return 20_000.0
        val lon1 = a.longitude.toDoubleOrNull() ?: return 20_000.0
        val lat2 = b.latitude.toDoubleOrNull() ?: return 20_000.0
        val lon2 = b.longitude.toDoubleOrNull() ?: return 20_000.0
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val dLat = rLat2 - rLat1
        val dLon = Math.toRadians(lon2 - lon1)
        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val h = sinLat * sinLat + cos(rLat1) * cos(rLat2) * sinLon * sinLon
        return 2.0 * 6371.0 * atan2(sqrt(h), sqrt((1.0 - h).coerceAtLeast(0.0)))
    }
}
