@file:OptIn(ExperimentalSerializationApi::class)

package io.tripventory.shared.domain.motion

import io.tripventory.shared.domain.motion.story.MotionStoryKeys
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames

/** What a stored project needs to know about a script, whichever schema version it uses. */
class MotionProjectScript internal constructor(
    val schemaVersion: Int,
    val format: MotionFormat,
    val locale: String,
    /** Null for a lifetime story. */
    val year: Int?,
    val canonicalJson: String,
    val hash: String,
)

sealed interface MotionProjectScriptResult {
    class Valid internal constructor(val script: MotionProjectScript) : MotionProjectScriptResult
    data class Invalid(val errors: List<MotionError>) : MotionProjectScriptResult
}

/**
 * Rules for a script saved in a personal project (TV-513), on top of [MotionScriptDecoder].
 *
 * The decoder already refuses literal text in personal scripts. It still accepts figures, ranks, countries and
 * coordinates typed straight into a v2 scene, and any words shaped like a text key or an id. Here every figure has to be
 * a reference to an approved fact, every text key has to belong to the story frame or to a fact shown with it, and
 * ids only say what a scene or node is. No asset is approved for personal projects yet.
 */
object MotionProjectRules {
    private val roles = listOf("hook", "beat", "scene", "end", "group", "node", "title", "label", "value", "bar", "shape", "text")
    private val idPattern = Regex("(${roles.joinToString("|")})[0-9]{0,3}")
    private const val FULL_PROGRESS = 1000

    /** Share of its visible time within which a bar must be full; the same as the counters' default hold window. */
    private const val PROGRESS_WINDOW_PERCENT = 60

    /** [snapshot] is the approved facts. Without it only the rules that do not depend on facts are checked. */
    fun check(text: String, snapshot: MotionFactSnapshot? = null): MotionProjectScriptResult {
        val facts = snapshot?.facts?.filter { it.value != MotionFactValue.Unknown }?.associateBy { it.id }
        val bindings = MotionCompositionBindings(facts = facts?.mapValues { it.value.kind })
        val found = Findings(facts)
        val script = when (val decoded = MotionScriptDecoder.decodeVersioned(text, facts?.keys, bindings)) {
            is MotionDocumentResult.Failure -> return MotionProjectScriptResult.Invalid(decoded.errors.map(::withSchemaPath))
            is MotionDocumentResult.Legacy -> with(decoded.result.script) {
                found.checkHeader(purpose, context, locale, privacy, snapshot)
                found.setFrame(context, scenes.any { it.factRefList.isNotEmpty() })
                scenes.forEachIndexed { i, scene -> found.checkScene(scene, "$.scenes[$i]") }
                MotionProjectScript(schemaVersion, format, locale, context.year, decoded.result.canonicalJson, decoded.result.hash)
            }
            is MotionDocumentResult.Composition -> with(decoded.script) {
                found.checkHeader(purpose, context, locale, privacy, snapshot)
                found.setFrame(context, scenes.any { scene -> scene.nodes.any { factIds(it.content).isNotEmpty() } })
                scenes.forEachIndexed { i, scene -> found.checkScene(scene, "$.scenes[$i]") }
                MotionProjectScript(schemaVersion, format, locale, context.year, decoded.canonicalJson, decoded.hash)
            }
        }
        return if (found.errors.isEmpty()) MotionProjectScriptResult.Valid(script) else MotionProjectScriptResult.Invalid(found.errors)
    }

    private fun factIds(content: MotionNodeContent): List<String> = when (content) {
        is MotionNodeContent.Text -> content.spans.mapNotNull { (it as? MotionTextSpan.Fact)?.factId }
        is MotionNodeContent.Progress -> listOf(content.factId)
        else -> emptyList()
    }

    private class Findings(private val facts: Map<String, MotionFact>?) {
        val errors = ArrayList<MotionError>()
        private var framing: Set<String> = emptySet()

        fun setFrame(context: StoryContext, hasFacts: Boolean) {
            framing = MotionStoryKeys.framing(context.kind, hasFacts)
        }

        private fun err(path: String, code: MotionErrorCode, detail: String) {
            if (errors.size < MotionLimits.MAX_ERRORS) errors += MotionError(path, code, detail)
        }

        fun checkHeader(
            purpose: MotionPurpose, context: StoryContext, locale: String, privacy: MotionPrivacyPolicy, snapshot: MotionFactSnapshot?,
        ) {
            if (purpose != MotionPurpose.PERSONAL_PRIVATE) {
                err("$.purpose", MotionErrorCode.INVALID_CONTEXT, "personal projects only")
            } else if (context.kind != StoryContextKind.LIFETIME && context.kind != StoryContextKind.YEAR) {
                err("$.context.kind", MotionErrorCode.INVALID_CONTEXT, "LIFETIME or YEAR required")
            }
            if (snapshot == null) return
            if (locale != snapshot.locale) err("$.locale", MotionErrorCode.INVALID_CONTEXT, "approved facts use another locale")
            if (privacy != snapshot.privacy) err("$.privacy", MotionErrorCode.PRIVACY_VIOLATION, "approved facts use another policy")
        }

        fun checkScene(scene: MotionScene, path: String) {
            checkId(scene.id, path)
            val keys = allowedKeys(scene.factRefList)
            checkKey(scene.headlineKeyOrNull, keys, "$path.headlineKey")
            if (scene is MotionScene.Comparison) {
                checkKey(scene.methodKey, facts?.let { known -> scene.factRefs.mapNotNull { known[it]?.methodKey }.toSet() }, "$path.methodKey")
            }
            if (scene is MotionScene.FlagGrid) checkKey(scene.creditKey, keys, "$path.creditKey")
        }

        fun checkScene(scene: MotionCompositionScene, path: String) {
            checkId(scene.id, path)
            fun MotionNode.end() = endFrame ?: scene.frames
            scene.nodes.forEachIndexed { i, node ->
                checkId(node.id, "$path.nodes[$i]")
                // A label belongs to a fact in the same text, or in the same group for as long as the label is visible.
                val group = if (node.parentId == null) emptyList() else scene.nodes.filter {
                    it.parentId == node.parentId && it.startFrame <= node.startFrame && it.end() >= node.end()
                }
                checkNode(node.content, allowedKeys((group + node).flatMap { factIds(it.content) }), "$path.nodes[$i].content")
            }
            scene.tracks.forEachIndexed { i, track ->
                if (track.property != MotionTrackProperty.PROGRESS) return@forEachIndexed
                // A bar may fill up, but then it has to show the approved figure for the rest of its time.
                // A node is visible only while all its groups are; the decoder has already refused unknown parents and cycles.
                val byId = scene.nodes.associateBy { it.id }
                val visible = generateSequence(byId.getValue(track.nodeId)) { node -> node.parentId?.let(byId::getValue) }.toList()
                val start = visible.maxOf { it.startFrame }
                val latest = start + (visible.minOf { it.end() } - start) * PROGRESS_WINDOW_PERCENT / 100
                val amounts = track.keyframes.map { (it.value as MotionTrackValue.Scalar).amount }
                val full = amounts.indexOf(FULL_PROGRESS)
                if (full < 0 || track.keyframes[full].frame > latest || amounts.zipWithNext().any { (a, b) -> b < a }) {
                    err("$path.tracks[$i]", MotionErrorCode.INVALID_TRACK, "must rise to $FULL_PROGRESS by frame $latest and stay there")
                }
            }
        }

        /** No `else`: a new kind of content must be classified here before a personal project can store it. */
        private fun checkNode(content: MotionNodeContent, keys: Set<String>?, path: String) = when (content) {
            is MotionNodeContent.Counter, is MotionNodeContent.Comparison, is MotionNodeContent.RankBadge,
            is MotionNodeContent.StatCard, is MotionNodeContent.MapBackground, is MotionNodeContent.RankedRouteMap ->
                err(path, MotionErrorCode.PRIVACY_VIOLATION, "personal figures and places must come from approved facts")
            is MotionNodeContent.Asset, is MotionNodeContent.FlagLabel ->
                err(path, MotionErrorCode.UNKNOWN_ASSET_REF, "no asset is approved for personal projects")
            is MotionNodeContent.Text -> content.spans.forEachIndexed { i, span ->
                if (span is MotionTextSpan.Key) checkKey(span.key, keys, "$path.spans[$i].key")
            }
            is MotionNodeContent.Group, is MotionNodeContent.Shape, is MotionNodeContent.Progress -> Unit
        }

        /** Null while the facts are not known yet. */
        private fun allowedKeys(factIds: List<String>): Set<String>? = facts?.let { known ->
            framing + factIds.mapNotNull(known::get).flatMap(MotionStoryKeys::describing)
        }

        private fun checkKey(key: String?, allowed: Set<String>?, path: String) {
            if (key != null && allowed != null && key !in allowed) {
                err(path, MotionErrorCode.INVALID_HEADLINE_KEY, "story key or key of a fact shown with it required")
            }
        }

        private fun checkId(id: String, path: String) {
            if (!idPattern.matches(id)) err("$path.id", MotionErrorCode.INVALID_ID, "one of $roles with an optional number")
        }
    }

    /** The decoder puts submitted property names into the path, one step each. Stop before the first that is no schema field. */
    private fun withSchemaPath(error: MotionError): MotionError {
        var end = 1
        while (end < error.path.length) {
            val step = pathStep.matchAt(error.path, end) ?: break
            val field = step.groupValues[1]
            if (field.isNotEmpty() && field !in schemaFields) break
            end = step.range.last + 1
        }
        return MotionError(error.path.take(end), error.code)
    }

    private val pathStep = Regex("""\.([A-Za-z]+)(?=[.\[]|$)|\[[0-9]{1,6}]""")

    private val schemaFields: Set<String> by lazy {
        buildSet {
            add("type")
            // Names alone are not unique: a v1 scene and a v2 node are both called COMPARISON.
            val seen = hashSetOf<Pair<String, List<String>>>()
            fun visit(descriptor: SerialDescriptor) {
                if (!seen.add(descriptor.serialName to descriptor.elementNames.toList()) && descriptor.kind != StructureKind.LIST) return
                if (descriptor.kind == StructureKind.CLASS) addAll(descriptor.elementNames)
                if (descriptor.kind != SerialKind.ENUM) descriptor.elementDescriptors.forEach(::visit)
            }
            visit(MotionScript.serializer().descriptor)
            visit(MotionComposition.serializer().descriptor)
        }
    }
}

/** The one hash that pins an authorized revision. The server issues it; a device recomputes it before local export. */
object MotionProjectManifest {
    fun hash(
        projectId: String,
        revision: Int,
        scriptHash: String,
        factsHash: String,
        approvedFactsHash: String,
        timeZonePolicy: String,
        rulesVersion: String,
        catalogueVersion: String,
        format: MotionFormat,
    ): String = Sha256.hex(
        listOf(
            "tripventory.motion.project", projectId, revision, scriptHash, factsHash, approvedFactsHash,
            timeZonePolicy, rulesVersion, catalogueVersion, MotionOutputProfile.native(format).pinHash(),
        ).joinToString("|").encodeToByteArray(),
    )
}

/** Checks stored canonical text against the hash saved with it. */
object MotionTextHash {
    fun matches(text: String, hash: String): Boolean = Sha256.hex(text.encodeToByteArray()) == hash
}
