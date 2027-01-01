package io.tripventory.compose.art

import io.tripventory.shared.art.PlaceArtAccentHue
import io.tripventory.shared.resources.Utf8Properties
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate

@Serializable
internal data class ArtPlaceRecord(
    val artKey: String,
    val canonicalId: String,
    val group: String,
    val unescoRegion: String,
    val primaryCountry: String,
    val countries: List<String>,
    val nameEn: String,
    val descriptionEn: String,
    val category: String,
    val worldIconsRank: Int? = null,
    val unescoRef: String? = null,
    val unescoCategory: String? = null,
    val wikidataId: String? = null,
    val componentCount: Int = 1,
    val latitude: String,
    val longitude: String,
    val elevationM: String = "",
    val transboundary: Boolean = false,
    val dateInscribed: String = "",
    val criteria: String = "",
    val hero: Boolean = false,
    val components: List<List<String>> = emptyList()
) {
    /** Canonical snake_case map matching Python `asdict(PlaceRecord)` in `scripts/generate-art-registry.py`. */
    fun toCanonicalMap(): Map<String, Any?> = mapOf(
        "art_key" to artKey,
        "canonical_id" to canonicalId,
        "group" to group,
        "unesco_region" to unescoRegion,
        "primary_country" to primaryCountry,
        "countries" to countries,
        "name_en" to nameEn,
        "description_en" to descriptionEn,
        "category" to category,
        "world_icons_rank" to worldIconsRank,
        "unesco_ref" to unescoRef,
        "unesco_category" to unescoCategory,
        "wikidata_id" to wikidataId,
        "component_count" to componentCount,
        "latitude" to latitude,
        "longitude" to longitude,
        "elevation_m" to elevationM,
        "transboundary" to transboundary,
        "date_inscribed" to dateInscribed,
        "criteria" to criteria,
        "hero" to hero,
        "components" to components
    )

    fun placeSha256(): String = CanonicalJson.sha256(toCanonicalMap())
}

internal data class ArtRegistryRow(
    val artKey: String,
    val canonicalId: String,
    val shard: String,
    val hero: Boolean,
    val status: String,
    val sourceHash: String,
    val siblingOf: String
)

internal data class ArtBriefRow(
    val artKey: String,
    val columns: Map<String, String>
) {
    val subject: String get() = columns["subject"].orEmpty()
    val viewpoint: String get() = columns["viewpoint"].orEmpty()
    val mustShowFeatures: List<String> get() = splitPipe(columns["must_show_features"])
    val accents: List<String> get() = splitPipe(columns["accents"])
    val references: List<String> get() = splitPipe(columns["references"])
    val notes: String get() = columns["notes"].orEmpty()
    val candidateFeatures: List<String> get() = splitPipe(columns["candidate_features"])
    val briefReviewStatus: String get() = columns["brief_review_status"].orEmpty()
    val signatureFeature: String get() = columns["signature_feature"].orEmpty()
    val representativeComponent: String get() = columns["representative_component"].orEmpty()
    val composition: String get() = columns["composition"].orEmpty()
    val visualStory: String get() = columns["visual_story"].orEmpty()
    val avoid: String get() = columns["avoid"].orEmpty()
    val lookalikes: String get() = columns["lookalikes"].orEmpty()
    val distinguishingFeatures: String get() = columns["distinguishing_features"].orEmpty()
    val culturalSensitivity: String get() = columns["cultural_sensitivity"].orEmpty()
    val reviewer: String get() = columns["reviewer"].orEmpty()

    fun briefSha256(): String = CanonicalJson.sha256(columns)

    companion object {
        private fun splitPipe(raw: String?): List<String> =
            raw.orEmpty().split('|').map { it.trim() }.filter { it.isNotEmpty() }
    }
}

@Serializable
internal data class ArtShardManifestEntry(
    val shard: String,
    val group: String,
    val ticket: String = "",
    val registryFile: String,
    val briefsFile: String,
    val packChunk: String = "",
    val count: Int = 0
)

@Serializable
internal data class G1Evidence(
    val passed: Boolean,
    val occupancyRatio: Double,
    val legibleAt24dp: Boolean,
    val checkedOn: String
)

@Serializable
internal data class SiblingReviewRecord(
    val peerArtKey: String,
    val reviewer: String,
    val reviewedOn: String,
    val distinguishingIconFeature: String,
    val approved: Boolean,
    val ownerSvgSha256: String = "",
    val peerSvgSha256: String = "",
    val rendererVersion: String = ""
)

@Serializable
internal data class G2Evidence(
    val passed: Boolean,
    val maxIoU: Double,
    val nearestArtKey: String? = null,
    val siblingReviews: List<SiblingReviewRecord> = emptyList()
)

@Serializable
internal data class G3Evidence(
    val passed: Boolean,
    val reviewer: String,
    val reviewedOn: String,
    val verifiedFeatures: List<String>,
    val notes: String = "",
    val inputBinding: List<String> = emptyList()
)

@Serializable
internal data class RecognitionAttemptRecord(
    val attemptNumber: Int,
    val promptMode: String,
    val candidates: List<String>,
    val selectedCandidate: String,
    val correct: Boolean,
    val recordedAt: String,
    val reviewer: String = "",
    val testId: String = "",
    val expectedAnswer: String = "",
    val inputBinding: List<String> = emptyList(),
    val iconSha256: String = ""
)

@Serializable
internal data class G4Evidence(
    val passed: Boolean,
    val reviewer: String,
    val reviewedOn: String,
    val testId: String = "",
    val attempts: List<RecognitionAttemptRecord> = emptyList()
)

@Serializable
internal data class ArtworkReviewEvidence(
    val schemaVersion: Int = 1,
    val artKey: String,
    val svgSha256: String,
    val placeSha256: String,
    val briefSha256: String,
    val directionSha256: String,
    val factualReviewSha256: String,
    val rendererVersion: String,
    val author: String,
    val g1: G1Evidence,
    val g2: G2Evidence,
    val g3: G3Evidence,
    val g4: G4Evidence
) {
    fun inputBinding(): List<String> = listOf(svgSha256, placeSha256, briefSha256, directionSha256, factualReviewSha256, rendererVersion)
}

internal data class LoadedShard(
    val shard: String,
    val registryFile: File,
    val briefsFile: File,
    val registryRows: List<ArtRegistryRow>,
    val briefRows: List<ArtBriefRow>
)

internal data class LoadedEdition(
    val repoRoot: File,
    val artRoot: File,
    val goldenArtKeys: Set<String>,
    val canonicalPalette: Set<String>,
    val shards: Map<String, LoadedShard>,
    val placesByKey: Map<String, ArtPlaceRecord>
) {
    private val approvedPackKeys: Map<String, String> by lazy {
        val canonicalRoot = File(repoRoot, "catalogue-art").canonicalFile
        val approval = File(artRoot, "places/production/owner-approved.json")
        if (artRoot.canonicalFile != canonicalRoot || !approval.isFile) emptyMap()
        else Json.parseToJsonElement(approval.readText()).jsonObject.getValue("artwork").jsonArray.associate { item ->
            val record = item.jsonObject
            record.getValue("canonicalKey").jsonPrimitive.content to record.getValue("packKey").jsonPrimitive.content
        }
    }

    fun approvedSvgFile(artKey: String): File? =
        approvedPackKeys[artKey]?.let { File(artRoot, "places/production/$it.svg") }

    fun shardSvgFile(shard: String, artKey: String): File = File(artRoot, "places/$shard/$artKey.svg")

    fun svgFile(shard: String, artKey: String): File =
        approvedSvgFile(artKey) ?: shardSvgFile(shard, artKey)

    fun factualReviewFile(shard: String, artKey: String): File =
        File(artRoot, "reviews/$shard/$artKey.json")

    fun artworkReviewFile(shard: String, artKey: String): File =
        File(artRoot, "artwork-reviews/$shard/$artKey.json")

    fun styleGuideFile(): File = File(artRoot, "STYLE.md")

    fun findShardForArtKey(artKey: String): String? =
        shards.entries.firstOrNull { (_, shardData) ->
            shardData.registryRows.any { it.artKey == artKey }
        }?.key
}

internal object PlaceArtTsvCodec {
    private val REGISTRY_HEADER = listOf(
        "art_key", "canonical_id", "shard", "hero", "status", "source_hash", "sibling_of"
    )
    private val REQUIRED_BRIEF_HEADER = listOf(
        "art_key", "subject", "viewpoint", "must_show_features", "accents", "references", "notes",
        "candidate_features", "brief_review_status", "signature_feature", "representative_component",
        "composition", "visual_story", "avoid", "lookalikes", "distinguishing_features",
        "cultural_sensitivity", "reviewer"
    )

    fun readTsv(file: File): Pair<List<String>, List<Map<String, String>>> {
        val lines = file.readLines(Charsets.UTF_8)
            .filter { it.isNotBlank() && !it.startsWith("#") }
        require(lines.isNotEmpty()) { "Empty TSV file: ${file.path}" }
        val header = lines.first().split('\t')
        require(header.distinct().size == header.size) { "Duplicate TSV column in ${file.path}" }
        val rows = ArrayList<Map<String, String>>(lines.size - 1)
        for (idx in 1 until lines.size) {
            val parts = lines[idx].split('\t')
            require(parts.size == header.size) {
                "${file.path}: row ${idx + 1} has ${parts.size} cols, expected ${header.size}"
            }
            val map = LinkedHashMap<String, String>(header.size)
            for (c in header.indices) {
                map[header[c]] = parts[c]
            }
            rows += map
        }
        return header to rows
    }

    fun readRegistry(file: File): List<ArtRegistryRow> {
        val (header, rows) = readTsv(file)
        require(header == REGISTRY_HEADER) {
            "${file.path}: unexpected registry header $header"
        }
        return rows.map { r ->
            ArtRegistryRow(
                artKey = r.getValue("art_key"),
                canonicalId = r.getValue("canonical_id"),
                shard = r.getValue("shard"),
                hero = r.getValue("hero") == "true",
                status = r.getValue("status"),
                sourceHash = r.getValue("source_hash"),
                siblingOf = r.getValue("sibling_of")
            )
        }
    }

    fun readBriefs(file: File): List<ArtBriefRow> {
        val (header, rows) = readTsv(file)
        require(header == REQUIRED_BRIEF_HEADER) {
            "${file.path}: unexpected brief header $header"
        }
        return rows.map { r -> ArtBriefRow(r.getValue("art_key"), r) }
    }

    fun writeRegistryPreservingComments(file: File, updatedRows: List<ArtRegistryRow>) {
        val rawLines = file.readLines(Charsets.UTF_8)
        val comments = rawLines.takeWhile { it.isBlank() || it.startsWith("#") }
        val content = buildString {
            for (comment in comments) append(comment).append('\n')
            append(REGISTRY_HEADER.joinToString("\t")).append('\n')
            for (row in updatedRows) {
                append(row.artKey).append('\t')
                    .append(row.canonicalId).append('\t')
                    .append(row.shard).append('\t')
                    .append(if (row.hero) "true" else "false").append('\t')
                    .append(row.status).append('\t')
                    .append(row.sourceHash).append('\t')
                    .append(row.siblingOf).append('\n')
            }
        }
        atomicWriteText(file, content)
    }

    fun atomicWriteText(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmp = Files.createTempFile(target.parentFile.toPath(), ".tmp-", ".part").toFile()
        try {
            tmp.writeText(text, Charsets.UTF_8)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: UnsupportedOperationException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}

internal object BriefAndFactualReviewValidator {
    private val REFERENCE_RE = Regex("""^https://\S+\s+\([^()]+\)$""")
    private val LICENCE_RE = Regex("""(?:CC0(?: 1\.0)?|CC BY(?:-SA)? [1-4]\.0(?: IGO)?|Public Domain|ODbL 1\.0)""")
    private val FORBIDDEN_READY_TOKENS = listOf(
        "licence unverified", "search=", "openstreetmap.org/", "wikidata.org/wiki/", "data.unesco.org/explore/"
    )
    private val OWNER_REVIEW_URL = Regex(
        """^https://github\.com/mkordas/tripventory/pull/[1-9][0-9]*(?:#(?:pullrequestreview|issuecomment)-[1-9][0-9]*)?$"""
    )
    private val GENERIC_FEATURES = listOf(
        "distinctive primary architectural silhouette",
        "characteristic facade and roof proportions",
        "representative motif for",
        "signature terrain landform silhouette",
        "or water framing"
    )

    fun isOriginalGolden(brief: ArtBriefRow, goldenArtKeys: Set<String>): Boolean =
        brief.artKey in goldenArtKeys && brief.briefReviewStatus == "READY" && brief.references.isEmpty()

    fun validateReadyBrief(
        brief: ArtBriefRow,
        place: ArtPlaceRecord,
        canonicalPalette: Set<String>,
        goldenArtKeys: Set<String> = emptySet()
    ): List<String> {
        val errors = mutableListOf<String>()
        val prefix = "${brief.artKey}: "
        if (brief.briefReviewStatus != "READY") {
            errors += prefix + "factual brief must be READY before drawing"
            return errors
        }
        val originalGolden = isOriginalGolden(brief, goldenArtKeys)
        if (brief.subject.isBlank()) errors += prefix + "empty subject"
        if (brief.viewpoint.isBlank()) errors += prefix + "empty viewpoint"
        if (brief.notes.isBlank()) errors += prefix + "empty notes"

        val features = brief.mustShowFeatures
        if (features.size !in 2..4) {
            errors += prefix + "expected 2-4 must_show_features, got ${features.size}"
        } else if (features.map { it.lowercase() }.distinct().size != features.size) {
            errors += prefix + "duplicate must_show_features"
        }
        if (brief.signatureFeature.isBlank() || brief.signatureFeature !in features) {
            errors += prefix + "READY signature must be an approved must_show_feature"
        }
        if (brief.lookalikes.startsWith("Pending visual research") ||
            brief.distinguishingFeatures.startsWith("Candidate comparison:")
        ) {
            errors += prefix + "READY needs verified visual comparisons, not draft suggestions"
        }
        val requiredFields = mutableListOf(
            "signature_feature" to brief.signatureFeature,
            "composition" to brief.composition,
            "avoid" to brief.avoid,
            "lookalikes" to brief.lookalikes,
            "distinguishing_features" to brief.distinguishingFeatures,
            "reviewer" to brief.reviewer
        )
        if (!originalGolden) {
            requiredFields += "visual_story" to brief.visualStory
            requiredFields += "cultural_sensitivity" to brief.culturalSensitivity
        }
        for ((name, value) in requiredFields) {
            if (value.isBlank()) errors += prefix + "READY brief needs $name"
        }

        val accents = brief.accents
        if (accents.size !in 1..2) {
            errors += prefix + "expected 1-2 accents, got ${accents.size}"
        } else if (accents.distinct().size != accents.size) {
            errors += prefix + "duplicate accents"
        }
        val allowedAccents = canonicalPalette.ifEmpty { PlaceArtAccentHue.CANONICAL_ATLAS_KEYS }
        for (a in accents) {
            if (a !in allowedAccents) errors += prefix + "unknown accent token '$a'"
        }

        val refs = brief.references
        if (!originalGolden) {
            if (refs.size < 2) errors += prefix + "expected >=2 references, got ${refs.size}"
            val urls = refs.map { it.substringBefore(' ') }
            if (urls.distinct().size != urls.size) errors += prefix + "duplicate reference URL"
            for (ref in refs) {
                val parenIdx = ref.lastIndexOf('(')
                val label = if (parenIdx >= 0) ref.substring(parenIdx + 1).removeSuffix(")") else ""
                val sepIdx = label.lastIndexOf(", ")
                val source = if (sepIdx > 0) label.substring(0, sepIdx) else ""
                val licence = if (sepIdx > 0) label.substring(sepIdx + 2) else ""
                if (!REFERENCE_RE.matches(ref) || sepIdx <= 0 || source.isEmpty() || !LICENCE_RE.matches(licence)) {
                    errors += prefix + "reference missing https URL or verified (source, licence): '$ref'"
                }
                val lower = ref.lowercase()
                if (FORBIDDEN_READY_TOKENS.any { it in lower }) {
                    errors += prefix + "READY requires specific verified references: $ref"
                }
            }
        }
        for (feat in features) {
            val lower = feat.lowercase()
            if (GENERIC_FEATURES.any { it in lower }) {
                errors += prefix + "generic feature is not a factual checklist"
            }
        }
        if (place.componentCount > 1 && brief.representativeComponent.isBlank()) {
            errors += prefix + "READY serial brief needs a named representative component"
        }
        return errors
    }

    fun validateFactualReview(
        reviewFile: File,
        place: ArtPlaceRecord,
        brief: ArtBriefRow,
        goldenArtKeys: Set<String> = emptySet()
    ): List<String> {
        val prefix = "${place.artKey}: "
        if (!reviewFile.isFile) {
            return listOf(prefix + "READY requires independent review evidence JSON (${reviewFile.path})")
        }
        return try {
            val root = Json.parseToJsonElement(reviewFile.readText(Charsets.UTF_8)).jsonObject
            val errors = mutableListOf<String>()
            if (root["schemaVersion"]?.intOrNull() != 2) {
                errors += prefix + "review schemaVersion mismatch; renewed review required"
            }
            if (root["artKey"]?.stringOrNull() != place.artKey) {
                errors += prefix + "review artKey mismatch; renewed review required"
            }
            if (root["placeSha256"]?.stringOrNull() != place.placeSha256()) {
                errors += prefix + "review placeSha256 mismatch; renewed review required"
            }
            if (root["briefSha256"]?.stringOrNull() != brief.briefSha256()) {
                errors += prefix + "review briefSha256 mismatch; renewed review required"
            }
            val author = root["author"]?.stringOrNull()?.trim().orEmpty()
            val reviewer = root["reviewer"]?.stringOrNull()?.trim().orEmpty()
            if (reviewer != brief.reviewer.trim()) {
                errors += prefix + "review reviewer mismatch; renewed review required"
            }
            if (author.isEmpty() || reviewer.isEmpty() || author.equals(reviewer, ignoreCase = true)) {
                errors += prefix + "author and independent reviewer must be distinct declared identities"
            }
            val reviewedOn = root["reviewedOn"]?.stringOrNull().orEmpty()
            if (!isStrictIsoDate(reviewedOn)) {
                errors += prefix + "reviewedOn must be an ISO calendar date"
            }

            val sourcesEl = root["sources"]
            if (sourcesEl !is JsonArray || sourcesEl.any { it !is JsonObject }) {
                errors += prefix + "sources must be a list of evidence objects"
                return errors
            }

            val selectionEl = root["componentSelection"]
            if (place.componentCount > 1) {
                errors += validateSerialSelection(prefix, place, selectionEl)
            } else if (selectionEl != null && selectionEl !is JsonNull) {
                errors += prefix + "non-serial review must not declare componentSelection"
            }

            if (isOriginalGolden(brief, goldenArtKeys)) {
                if (reviewer != "mkordas") {
                    errors += prefix + "source-free golden review must declare the repository owner mkordas"
                }
                if (author.trimStart('@').equals("mkordas", ignoreCase = true)) {
                    errors += prefix + "the source-free golden reviewer must not author the artwork"
                }
                if (root["method"]?.stringOrNull() != "ORIGINAL_GOLDEN" ||
                    (root["originalWork"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull != true
                ) {
                    errors += prefix + "source-free golden review requires original-work attestation"
                }
                val reviewUrl = root["ownerReviewUrl"]?.stringOrNull().orEmpty()
                if (!OWNER_REVIEW_URL.matches(reviewUrl)) {
                    errors += prefix + "source-free golden review requires an owner review or merged PR link"
                }
                val verified = (root["verifiedFeatures"] as? JsonArray)?.map { it.stringOrNull() }
                val required = brief.mustShowFeatures.toSet()
                if (verified == null || verified.size != required.size || verified.toSet() != required) {
                    errors += prefix + "owner review must confirm the complete approved feature checklist"
                }
                if (sourcesEl.isNotEmpty()) {
                    errors += prefix + "source-free golden review must not include source evidence"
                }
                return errors
            }

            val expectedRefs = linkedMapOf<String, String>()
            for (ref in brief.references) {
                val url = ref.substringBefore(' ')
                val licence = ref.substringAfterLast(", ").removeSuffix(")")
                expectedRefs[url] = licence
            }

            val requiredFeatures = brief.mustShowFeatures.toSet()
            val coveredFeatures = linkedSetOf<String>()
            val seenUrls = linkedSetOf<String>()
            val componentName = brief.representativeComponent.trim()
            var componentCovered = false

            var scope: String? = null
            var componentRef: String? = null
            if (selectionEl is JsonObject) {
                scope = selectionEl["scope"]?.stringOrNull()
                componentRef = selectionEl["componentRef"]?.stringOrNull()
            }

            for (sourceEl in sourcesEl) {
                val src = sourceEl.jsonObject
                val url = src["url"]?.stringOrNull()
                if (url == null || url in seenUrls || url !in expectedRefs) {
                    errors += prefix + "unknown or duplicate evidence URL"
                    continue
                }
                seenUrls += url
                if (src["licence"]?.stringOrNull() != expectedRefs[url]) {
                    errors += prefix + "source licence differs from brief"
                }
                for (field in listOf("title", "author", "attribution")) {
                    if (src[field]?.stringOrNull().isNullOrBlank()) {
                        errors += prefix + "source needs $field: $url"
                    }
                }
                val srcFeaturesEl = src["features"]
                val srcFeatures = (srcFeaturesEl as? JsonArray)?.mapNotNull { it.stringOrNull() }
                if (srcFeatures == null || srcFeatures.isEmpty() ||
                    srcFeatures.size != (srcFeaturesEl as JsonArray).size ||
                    srcFeatures.any { it !in requiredFeatures }
                ) {
                    errors += prefix + "source needs exact approved feature evidence: $url"
                } else {
                    coveredFeatures += srcFeatures
                }
                if (componentName.isNotEmpty() &&
                    (scope == "COMPONENT" || scope == "PROPERTY_SYMBOLIC") &&
                    src["representativeComponent"]?.stringOrNull() == componentName &&
                    src["componentScope"]?.stringOrNull() == scope &&
                    src["componentRef"]?.stringOrNull() == componentRef
                ) {
                    componentCovered = true
                }
            }

            if (seenUrls != expectedRefs.keys || seenUrls.size < 2) {
                errors += prefix + "review must cover every specific reference (at least two)"
            }
            if (coveredFeatures != requiredFeatures) {
                errors += prefix + "approved features lack source evidence"
            }
            if (place.componentCount > 1 && !componentCovered) {
                errors += prefix + "representative component lacks matching structured source evidence"
            }
            errors
        } catch (e: Exception) {
            listOf(prefix + "invalid review evidence: ${e.message}")
        }
    }

    private fun validateSerialSelection(
        prefix: String,
        place: ArtPlaceRecord,
        selectionEl: JsonElement?
    ): List<String> {
        if (selectionEl !is JsonObject) {
            return listOf(prefix + "serial review needs structured componentSelection")
        }
        val errors = mutableListOf<String>()
        val scope = selectionEl["scope"]?.stringOrNull()
        val componentRef = selectionEl["componentRef"]?.stringOrNull()
        if (selectionEl["rationale"]?.stringOrNull().isNullOrBlank()) {
            errors += prefix + "componentSelection needs a documented rationale"
        }
        when (scope) {
            "COMPONENT" -> {
                val pinnedIds = place.components.mapNotNull { it.firstOrNull() }.toSet()
                if (componentRef == null || componentRef !in pinnedIds) {
                    errors += prefix + "componentSelection must identify a pinned component of this property"
                }
            }
            "PROPERTY_SYMBOLIC" -> {
                if (componentRef != "") {
                    errors += prefix + "property-wide symbolic motif must not assert a component ID"
                }
            }
            else -> errors += prefix + "componentSelection scope must be COMPONENT or PROPERTY_SYMBOLIC"
        }
        return errors
    }

    fun isStrictIsoDate(raw: String): Boolean {
        if (!Regex("""^\d{4}-\d{2}-\d{2}$""").matches(raw)) return false
        return runCatching { LocalDate.parse(raw).toString() == raw }.getOrDefault(false)
    }

    private fun JsonElement.stringOrNull(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonElement.intOrNull(): Int? =
        (this as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
}

internal object PlaceArtEditionLoader {
    private val json = Json { ignoreUnknownKeys = true }

    private val UNESCO_ARAB_STATES = setOf(
        "ARE", "BHR", "DZA", "EGY", "IRQ", "JOR", "KWT", "LBN", "LBY",
        "MAR", "MRT", "OMN", "PSE", "QAT", "SAU", "SDN", "SYR", "TUN", "YEM"
    )
    private val UNESCO_EUR_NA_EXTRA = setOf(
        "CAN", "USA", "ISR", "TUR", "ARM", "AZE", "GEO", "CYP", "RUS", "GRL", "BMU", "GIB", "KOSOVO"
    )
    private val VALID_UNESCO_REGIONS = setOf(
        "Africa", "Arab States", "Asia and the Pacific",
        "Europe and North America", "Latin America and the Caribbean", "Antarctica"
    )

    fun resolveArtRoot(repoRoot: File, artRootOverride: File?, shardArg: String?): File =
        artRootOverride ?: if (shardArg?.startsWith("fixtures/") == true) {
            File(repoRoot, "catalogue-art/fixtures")
        } else {
            File(repoRoot, "catalogue-art")
        }

    fun load(repoRoot: File, artRoot: File): LoadedEdition {
        val manifestFile = File(artRoot, "manifest.json")
        require(manifestFile.isFile) { "Missing art manifest: ${manifestFile.path}" }
        val manifestObj = json.parseToJsonElement(manifestFile.readText(Charsets.UTF_8)).jsonObject
        val goldenKeys = manifestObj["goldenArtKeys"]?.jsonArray
            ?.map { it.jsonPrimitive.content }?.toSet().orEmpty()
        val canonicalPalette = manifestObj["accentPalette"]?.jsonArray
            ?.map { it.jsonPrimitive.content }?.toSet().orEmpty()
        val shardEntries = manifestObj["shards"]?.jsonArray.orEmpty().map { el ->
            val obj = el.jsonObject
            ArtShardManifestEntry(
                shard = obj.getValue("shard").jsonPrimitive.content,
                group = obj.getValue("group").jsonPrimitive.content,
                ticket = obj["ticket"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                registryFile = obj.getValue("registryFile").jsonPrimitive.content,
                briefsFile = obj.getValue("briefsFile").jsonPrimitive.content,
                packChunk = obj["packChunk"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                count = obj["count"]?.jsonPrimitive?.intOrNull ?: 0
            )
        }

        val placesMetadataFile = File(artRoot, "places-metadata.json")
        val placesByKey = if (placesMetadataFile.isFile) {
            loadPlacesFromMetadataJson(placesMetadataFile)
        } else {
            loadCanonicalPlacesFromCatalogue(repoRoot, artRoot, goldenKeys)
        }

        val shards = linkedMapOf<String, LoadedShard>()
        for (entry in shardEntries) {
            val regFile = resolveManifestPath(repoRoot, artRoot, entry.registryFile)
            val briefFile = resolveManifestPath(repoRoot, artRoot, entry.briefsFile)
            require(regFile.isFile) { "Missing registry file for shard ${entry.shard}: ${regFile.path}" }
            require(briefFile.isFile) { "Missing briefs file for shard ${entry.shard}: ${briefFile.path}" }
            val regRows = PlaceArtTsvCodec.readRegistry(regFile)
            val briefRows = PlaceArtTsvCodec.readBriefs(briefFile)
            require(regRows.map { it.artKey } == briefRows.map { it.artKey }) {
                "Registry/brief bijection mismatch in shard ${entry.shard}"
            }
            shards[entry.shard] = LoadedShard(entry.shard, regFile, briefFile, regRows, briefRows)
        }

        return LoadedEdition(
            repoRoot = repoRoot,
            artRoot = artRoot,
            goldenArtKeys = goldenKeys,
            canonicalPalette = canonicalPalette,
            shards = shards,
            placesByKey = placesByKey
        )
    }

    private fun resolveManifestPath(repoRoot: File, artRoot: File, manifestPath: String): File {
        val rel = manifestPath
            .removePrefix("catalogue-art/fixtures/")
            .removePrefix("catalogue-art/")
        val fromArtRoot = File(artRoot, rel)
        if (fromArtRoot.exists()) return fromArtRoot
        return File(repoRoot, manifestPath)
    }

    private fun loadPlacesFromMetadataJson(file: File): Map<String, ArtPlaceRecord> {
        val list = json.decodeFromString<List<ArtPlaceRecord>>(file.readText(Charsets.UTF_8))
        return list.associateBy { it.artKey }
    }

    private fun loadCanonicalPlacesFromCatalogue(
        repoRoot: File,
        artRoot: File,
        goldenSet: Set<String>
    ): Map<String, ArtPlaceRecord> {
        val catDir = File(repoRoot, "backend/src/main/resources/catalogue")
        val setsDir = File(catDir, "sets")

        val m49Obj = json.parseToJsonElement(File(catDir, "continents-m49.json").readText(Charsets.UTF_8)).jsonObject
        val m49Map = m49Obj.getValue("territories").jsonArray.associate { t ->
            val obj = t.jsonObject
            obj.getValue("isoAlpha3").jsonPrimitive.content to (
                (obj["m49Region"]?.jsonPrimitive?.contentOrNull ?: "") to
                    (obj["m49Subregion"]?.jsonPrimitive?.contentOrNull ?: "")
                )
        }

        val setsManifest = json.parseToJsonElement(File(setsDir, "manifest.json").readText(Charsets.UTF_8)).jsonObject
        val setsI18n = readPropertiesStrict(File(catDir, "sets-i18n/en.properties"))
        val unescoI18n = readPropertiesStrict(File(setsDir, "unesco-i18n/en.properties"))

        val (_, umapRows) = PlaceArtTsvCodec.readTsv(File(setsDir, "unesco-curated-map.tsv"))
        val slugToRef = linkedMapOf<String, String>()
        val refToSlug = linkedMapOf<String, String>()
        for (row in umapRows) {
            val slug = row.getValue("slug").trim()
            val ref = row.getValue("unesco_ref").trim()
            slugToRef[slug] = ref
            refToSlug[ref] = slug
        }

        data class CuratedEntry(
            val slug: String,
            val category: String,
            val countries: List<String>,
            val latitude: String,
            val longitude: String,
            val elevationM: String,
            var illustrationKey: String,
            var worldIconsRank: Int?
        )

        val curated = linkedMapOf<String, CuratedEntry>()
        for (s in setsManifest.getValue("sets").jsonArray) {
            val sObj = s.jsonObject
            val code = sObj.getValue("code").jsonPrimitive.content
            val filePath = sObj.getValue("file").jsonPrimitive.content
            val (_, rows) = PlaceArtTsvCodec.readTsv(File(catDir, filePath))
            for (r in rows) {
                val slug = r.getValue("slug").trim()
                val ikey = r.getValue("illustration_key").trim()
                val existing = curated[slug]
                if (existing == null) {
                    curated[slug] = CuratedEntry(
                        slug = slug,
                        category = r.getValue("category").trim(),
                        countries = r.getValue("countries").split('|').map { it.trim() }.filter { it.isNotEmpty() },
                        latitude = r.getValue("latitude").trim(),
                        longitude = r.getValue("longitude").trim(),
                        elevationM = r.getValue("elevation_m").trim(),
                        illustrationKey = ikey,
                        worldIconsRank = if (code == "WORLD_ICONS_250") r.getValue("rank").toInt() else null
                    )
                } else {
                    if (code == "WORLD_ICONS_250") {
                        existing.worldIconsRank = r.getValue("rank").toInt()
                    }
                    if (ikey.isNotEmpty() && existing.illustrationKey.isEmpty()) {
                        existing.illustrationKey = ikey
                    }
                }
            }
        }

        val (_, unescoSiteRows) = PlaceArtTsvCodec.readTsv(File(setsDir, "unesco-sites.tsv"))
        val (_, unescoMetaRows) = PlaceArtTsvCodec.readTsv(File(artRoot, "unesco-metadata.tsv"))
        val (_, componentRows) = PlaceArtTsvCodec.readTsv(File(setsDir, "unesco-components.tsv"))

        val componentsByRef = linkedMapOf<String, MutableList<List<String>>>()
        for (c in componentRows) {
            val ref = c.getValue("unesco_ref")
            val key = c.getValue("component_ref")
            componentsByRef.getOrPut(ref) { mutableListOf() }
                .add(listOf(key, c.getValue("latitude"), c.getValue("longitude")))
        }
        val metaByRef = unescoMetaRows.associateBy { it.getValue("unesco_ref").trim() }

        val related = PlaceArtTsvCodec.readTsv(File(setsDir, "unesco-curated-related.tsv")).second
            .map { it.getValue("slug").trim() to it.getValue("unesco_ref").trim() }.toSet()
        val places = linkedMapOf<String, ArtPlaceRecord>()

        for ((slug, c) in curated.entries.sortedBy { it.key }) {
            if (slug in slugToRef) continue
            val artKey = c.illustrationKey.ifEmpty { "sight-$slug" }
            // A separate UNESCO record of the same place has the approved drawing, as in generate-art-registry.py.
            if (slug to artKey.removePrefix("unesco-") in related) continue
            val primaryCountry = c.countries.first()
            val region = mapCountryToUnescoRegion(primaryCountry, m49Map)
            val rank = c.worldIconsRank
            val hero = (rank != null && rank <= 100) || (artKey in goldenSet)
            places[artKey] = ArtPlaceRecord(
                artKey = artKey,
                canonicalId = slug,
                group = "non-unesco",
                unescoRegion = region,
                primaryCountry = primaryCountry,
                countries = c.countries,
                nameEn = setsI18n.getValue("$slug.name"),
                descriptionEn = setsI18n["$slug.description"].orEmpty(),
                category = c.category,
                worldIconsRank = rank,
                unescoRef = null,
                unescoCategory = null,
                wikidataId = null,
                componentCount = 1,
                latitude = c.latitude,
                longitude = c.longitude,
                elevationM = c.elevationM,
                transboundary = c.countries.size > 1,
                dateInscribed = "",
                criteria = "",
                hero = hero,
                components = emptyList()
            )
        }

        for (u in unescoSiteRows) {
            val ref = u.getValue("unesco_ref").trim()
            val meta = metaByRef.getValue(ref)
            val ucat = meta.getValue("category").trim()
            val uRegion = meta.getValue("region").trim()
            require(uRegion in VALID_UNESCO_REGIONS) { "Unknown UNESCO region '$uRegion' for $ref" }
            val group = if (ucat == "Natural") "unesco-natural" else "unesco-cultural"
            val mappedSlug = refToSlug[ref]
            val artKey: String
            val canonicalId: String
            val nameEn: String
            val descEn: String
            val category: String
            val countries: List<String>
            val lat: String
            val lon: String
            val elev: String
            val rank: Int?
            if (mappedSlug != null) {
                val c = curated.getValue(mappedSlug)
                artKey = c.illustrationKey.ifEmpty { "sight-$mappedSlug" }
                canonicalId = mappedSlug
                nameEn = setsI18n.getValue("$mappedSlug.name")
                descEn = setsI18n["$mappedSlug.description"].orEmpty().ifEmpty { meta.getValue("short_description_en") }
                category = c.category
                countries = c.countries
                lat = c.latitude
                lon = c.longitude
                elev = c.elevationM
                rank = c.worldIconsRank
            } else {
                artKey = "unesco-$ref"
                canonicalId = ref
                nameEn = unescoI18n.getValue("unesco.$ref.name")
                descEn = meta.getValue("short_description_en")
                category = if (ucat != "Natural") "LANDMARK" else "PARK"
                countries = u.getValue("country_codes").split('|').map { it.trim() }.filter { it.isNotEmpty() }
                lat = u.getValue("latitude").trim()
                lon = u.getValue("longitude").trim()
                elev = ""
                rank = null
            }
            val primaryCountry = countries.first()
            val hero = (rank != null && rank <= 100) || (artKey in goldenSet)
            val sortedComponents = componentsByRef[ref].orEmpty().sortedBy { it.first() }
            places[artKey] = ArtPlaceRecord(
                artKey = artKey,
                canonicalId = canonicalId,
                group = group,
                unescoRegion = uRegion,
                primaryCountry = primaryCountry,
                countries = countries,
                nameEn = nameEn,
                descriptionEn = descEn,
                category = category,
                worldIconsRank = rank,
                unescoRef = ref,
                unescoCategory = ucat,
                wikidataId = u.getValue("wikidata_id").trim().ifEmpty { null },
                componentCount = u.getValue("component_count").toInt(),
                latitude = lat,
                longitude = lon,
                elevationM = elev,
                transboundary = meta.getValue("transboundary").trim().equals("true", ignoreCase = true) ||
                    countries.size > 1,
                dateInscribed = meta.getValue("date_inscribed").trim(),
                criteria = meta.getValue("criteria").trim(),
                hero = hero,
                components = sortedComponents
            )
        }
        return places
    }

    private fun readPropertiesStrict(file: File): Map<String, String> =
        Utf8Properties.parseStrict(file.readText(Charsets.UTF_8)).mapValues { (_, v) -> v.trim() }

    private fun mapCountryToUnescoRegion(iso3: String, m49Map: Map<String, Pair<String, String>>): String {
        if (iso3 == "ATA") return "Antarctica"
        if (iso3 in UNESCO_ARAB_STATES) return "Arab States"
        if (iso3 in UNESCO_EUR_NA_EXTRA) return "Europe and North America"
        val (region, subregion) = m49Map[iso3] ?: ("" to "")
        return when (region) {
            "150" -> "Europe and North America"
            "019" -> if (subregion == "021") "Europe and North America" else "Latin America and the Caribbean"
            "002" -> "Africa"
            "142", "009" -> "Asia and the Pacific"
            "010" -> "Antarctica"
            else -> throw IllegalArgumentException("Cannot map ISO3 '$iso3' to UNESCO region")
        }
    }
}
