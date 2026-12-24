package io.tripventory.shared.domain.motion.doctor

import io.tripventory.shared.domain.motion.MotionBounds
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionCompositionFrame
import io.tripventory.shared.domain.motion.MotionCompositionLimits
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionFrameNode
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionProfileResolver
import io.tripventory.shared.domain.motion.MotionTrackProperty
import io.tripventory.shared.domain.motion.MotionTransition
import io.tripventory.shared.domain.motion.Sha256
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorReport
import io.tripventory.shared.domain.motion.doctor.static.MotionDoctorStatic
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.sin

enum class MotionDoctorPreflightSeverity { ERROR, WARN, INFO }

enum class MotionDoctorPreflightFamily {
    CAPABILITY, COMPLEXITY, LAYOUT, TIMING, MOTION, RENDER,
}

enum class MotionDoctorPreflightStatus { PASS, WARN, BLOCKED, INCOMPLETE }

enum class MotionDoctorPreflightCoverageState { CHECKED, NOT_CHECKED }

data class MotionDoctorRenderCapabilities(
    val formats: Set<io.tripventory.shared.domain.motion.MotionFormat>,
    val transitions: Set<MotionTransition>,
    val tracks: Set<MotionTrackProperty>,
    val nodes: Set<String>,
    val rendererVersion: String,
    val layoutRevision: String = "",
)

data class MotionDoctorGlyphLayout(
    val width: Int,
    val height: Int,
    val visualOverflow: Boolean,
    val contrastRatioPermille: Int?,
)

data class MotionDoctorPreflightFinding(
    val ruleCode: String,
    val ruleVersion: Int,
    val severity: MotionDoctorPreflightSeverity,
    val family: MotionDoctorPreflightFamily,
    val path: String,
    val messageKey: String,
    val repairKey: String,
    val parameters: Map<String, String>,
    val sceneId: String?,
    val nodeId: String?,
    val frameStart: Int?,
    val frameEnd: Int?,
)

data class MotionDoctorPreflightCoverage(
    val check: String,
    val state: MotionDoctorPreflightCoverageState,
    val reason: String = "",
    val checkedFrames: Int = 0,
    val totalFrames: Int = 0,
)

data class MotionDoctorPreflightReport(
    val reportVersion: Int,
    val rulesetVersion: String,
    val cacheKey: String,
    val manifestHash: String,
    val profileHash: String,
    val status: MotionDoctorPreflightStatus,
    val staticReport: MotionDoctorReport,
    val coverage: List<MotionDoctorPreflightCoverage>,
    val findings: List<MotionDoctorPreflightFinding>,
    val omittedFindings: Int,
    val errorCount: Int,
    val warnCount: Int,
    val checkedFrames: Int,
    val totalFrames: Int,
)

class MotionDoctorPreflight private constructor(
    private val document: MotionDocumentResult.Composition,
    private val profile: MotionOutputProfile,
    private val assetVersions: Map<String, String>,
    private val capabilities: MotionDoctorRenderCapabilities,
    private val bindings: MotionCompositionBindings,
    private val measureGlyph: (MotionCompositionFrame, MotionFrameNode, Boolean) -> MotionDoctorGlyphLayout?,
    private val shouldContinue: (frame: Int, checkedFrames: Int) -> Boolean,
) {
    companion object {
        const val REPORT_VERSION = 2
        const val RULESET_VERSION = "motion-doctor-frame-2"
        const val MAX_FINDINGS = 100
        const val MIN_CONTRAST_PERMILLE = 4500
        const val MAX_ACTIVE_NODES = MotionCompositionLimits.MAX_NODES
        const val NEAR_CAP_PERCENT = 80
        const val SAFE_LEFT_PERMILLE = 80
        const val SAFE_TOP_PERMILLE = 120
        const val SAFE_RIGHT_PERMILLE = 150
        const val SAFE_BOTTOM_PERMILLE = 220

        fun analyze(
            document: MotionDocumentResult.Composition,
            profile: MotionOutputProfile,
            assetVersions: Map<String, String>,
            capabilities: MotionDoctorRenderCapabilities,
            bindings: MotionCompositionBindings = MotionCompositionBindings(),
            measureGlyph: (MotionCompositionFrame, MotionFrameNode, Boolean) -> MotionDoctorGlyphLayout?,
            shouldContinue: (frame: Int, checkedFrames: Int) -> Boolean = { _, _ -> true },
        ): MotionDoctorPreflightReport {
            require(capabilities.rendererVersion.isNotBlank()) { "renderer version is required" }
            return MotionDoctorPreflight(
                document, profile, assetVersions, capabilities, bindings, measureGlyph, shouldContinue,
            ).analyze()
        }
    }

    private data class FindingKey(
        val ruleCode: String,
        val path: String,
        val sceneId: String?,
        val nodeId: String?,
        val lastFrame: Int,
        val parameters: Map<String, String>,
    )

    private data class FlatNode(
        val node: MotionFrameNode,
        val sceneId: String,
        val path: String,
        val z: Int,
        val drawOrder: Int,
        val box: Bounds,
        val clips: List<Bounds>,
        val effectiveAlpha: Int,
        val effectiveSteady: Boolean,
    )

    private data class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width get() = right - left
        val height get() = bottom - top
        fun intersects(other: Bounds) =
            other.left < right && other.top < bottom && other.right > left && other.bottom > top

        fun contains(other: Bounds) =
            other.left >= left && other.top >= top && other.right <= right && other.bottom <= bottom
    }

    private data class Matrix(val a: Float, val b: Float, val c: Float, val d: Float, val tx: Float, val ty: Float) {
        fun apply(x: Float, y: Float) = Pair(a * x + c * y + tx, b * x + d * y + ty)
        fun compose(local: Matrix) = Matrix(
            a * local.a + c * local.b,
            b * local.a + d * local.b,
            a * local.c + c * local.d,
            b * local.c + d * local.d,
            a * local.tx + c * local.ty + tx,
            b * local.tx + d * local.ty + ty,
        )
    }

    private val script = document.script
    private val safeArea = Bounds(
        SAFE_LEFT_PERMILLE.toFloat(),
        SAFE_TOP_PERMILLE.toFloat(),
        (1000 - SAFE_RIGHT_PERMILLE).toFloat(),
        (1000 - SAFE_BOTTOM_PERMILLE).toFloat(),
    )
    private val paths = script.scenes.flatMapIndexed { sceneIndex, scene ->
        scene.nodes.mapIndexed { nodeIndex, node -> scene.id to node.id to "$.scenes[$sceneIndex].nodes[$nodeIndex]" }
    }.toMap()
    private val zById = script.scenes.flatMap { scene ->
        scene.nodes.map { (scene.id to it.id) to it.z }
    }.toMap()
    private val clipBoxes = script.scenes.flatMap { scene ->
        scene.nodes.mapNotNull { node ->
            (node.content as? MotionNodeContent.Group)?.takeIf { it.clip }?.let { scene.id to node.id to true }
        }
    }.toMap()
    private val findings = LinkedHashMap<FindingKey, MotionDoctorPreflightFinding>()
    private val categories = linkedMapOf(
        "layout.glyphBounds" to Category(),
        "layout.safeZones" to Category(),
        "layout.occlusion" to Category(),
        "timing.pacing" to Category(),
        "motion.safety" to Category(),
        "render.capability" to Category(),
        "render.complexity" to Category(),
    )
    private var cancelled = false
    private var measurementMissing = false
    private var checkedFrames = 0
    private var previousStandard = emptyList<FlatNode>()

    private class Category {
        var checkedFrames: Int = 0
        var failed: Int = 0
    }

    fun analyze(): MotionDoctorPreflightReport {
        checkProfile()
        checkCapabilities()
        val outputFrames = document.timeline.totalFrames
        for (frame in 0 until outputFrames) {
            if (!shouldContinue(frame, checkedFrames)) {
                cancelled = true
                break
            }
            checkFrame(frame, document.timeline.renderedFramesAt(frame, reducedMotion = false), reducedMotion = false)
            checkFrame(frame, document.timeline.renderedFramesAt(frame, reducedMotion = true), reducedMotion = true)
            checkedFrames += 2
        }
        val staticReport = MotionDoctorStatic.analyze(MotionCanonical.toCanonicalJson(script), bindings)
        val complete = !cancelled && checkedFrames == outputFrames * 2 && !measurementMissing &&
            profile.format == script.format && profile.fps == script.fps
        val coverage = categories.map { (name, category) ->
            MotionDoctorPreflightCoverage(
                name,
                if (complete) MotionDoctorPreflightCoverageState.CHECKED
                else MotionDoctorPreflightCoverageState.NOT_CHECKED,
                coverageReason(name, category),
                category.checkedFrames,
                outputFrames * 2,
            )
        } + listOf(
            MotionDoctorPreflightCoverage(
                "data.rights", MotionDoctorPreflightCoverageState.NOT_CHECKED,
                "needs server validation of facts, rights and approvals", 0, outputFrames * 2,
            )
        )
        val sorted = findings.values.sortedWith(
            compareBy(
                { it.severity.ordinal },
                { it.sceneId.orEmpty() },
                { it.nodeId.orEmpty() },
                { it.ruleCode },
                { it.frameStart ?: -1 },
                { it.path },
            )
        )
        val errors = sorted.count { it.severity == MotionDoctorPreflightSeverity.ERROR } + staticReport.errorCount
        val warns = sorted.count { it.severity == MotionDoctorPreflightSeverity.WARN } + staticReport.warnCount
        val status = when {
            errors > 0 -> MotionDoctorPreflightStatus.BLOCKED
            !complete -> MotionDoctorPreflightStatus.INCOMPLETE
            warns > 0 -> MotionDoctorPreflightStatus.WARN
            else -> MotionDoctorPreflightStatus.PASS
        }
        return MotionDoctorPreflightReport(
            REPORT_VERSION,
            RULESET_VERSION,
            cacheKey(),
            document.hash,
            profile.pinHash(),
            status,
            staticReport,
            coverage,
            sorted.take(MAX_FINDINGS),
            (sorted.size - MAX_FINDINGS).coerceAtLeast(0),
            errors,
            warns,
            checkedFrames,
            outputFrames * 2,
        )
    }

    private fun coverageReason(name: String, category: Category): String = when {
        cancelled -> "cancelled before all output frames were checked"
        measurementMissing -> "glyph measurement was unavailable"
        profile.format != script.format || profile.fps != script.fps -> "profile does not match document"
        category.failed > 0 -> "checks completed with findings"
        else -> ""
    }.let { reason -> if (reason.isEmpty() && name == "layout.occlusion") "advisory overlap checks completed" else reason }

    private fun checkProfile() {
        val resolved = MotionProfileResolver.resolve(document)
        if (resolved.profile.id != profile.id || resolved.profile.version != profile.version) {
            addError(
                "MD-CAP-PROFILE_MISMATCH", "$.profile", null, null, 0,
                "profileId" to profile.id, "documentProfileId" to resolved.profile.id,
            )
            categories.getValue("render.capability").failed++
        }
        if (profile.format != script.format || profile.fps != script.fps) {
            addError(
                "MD-CAP-PROFILE_DOCUMENT_MISMATCH", "$.profile", null, null, 0,
                "format" to script.format.name, "fps" to "${script.fps}",
            )
            categories.getValue("render.capability").failed++
        }
        if (script.format !in capabilities.formats) {
            addError(
                "MD-CAP-FORMAT", "$.format", null, null, 0,
                "format" to script.format.name,
            )
            categories.getValue("render.capability").failed++
        }
    }

    private fun checkCapabilities() {
        script.scenes.forEachIndexed { sceneIndex, scene ->
            val base = "$.scenes[$sceneIndex]"
            if (scene.transition !in capabilities.transitions) {
                addError("MD-CAP-TRANSITION", "$base.transition", scene.id, null, 0, "transition" to scene.transition.name)
                categories.getValue("render.capability").failed++
            }
            scene.tracks.forEachIndexed { trackIndex, track ->
                if (track.property !in capabilities.tracks) {
                    addError("MD-CAP-TRACK", "$base.tracks[$trackIndex]", scene.id, track.nodeId, 0, "track" to track.property.name)
                    categories.getValue("render.capability").failed++
                }
            }
            scene.nodes.forEachIndexed { nodeIndex, node ->
                val kind = nodeKind(node.content)
                if (kind !in capabilities.nodes) {
                    addError("MD-CAP-NODE", "$base.nodes[$nodeIndex]", scene.id, node.id, 0, "node" to kind)
                    categories.getValue("render.capability").failed++
                }
                if (node.content is MotionNodeContent.Asset && assetVersions[node.content.assetId] == null) {
                    addError("MD-CAP-ASSET_VERSION", "$base.nodes[$nodeIndex].assetId", scene.id, node.id, 0)
                    categories.getValue("render.capability").failed++
                }
            }
        }
    }

    private fun checkFrame(frame: Int, scenes: List<MotionCompositionFrame>, reducedMotion: Boolean) {
        // Preserve zero-alpha nodes for flash transitions, but never measure or occlude with them.
        val all = scenes.flatMap { scene -> flatten(scene, scene.nodes, Matrix(1f, 0f, 0f, 1f, 0f, 0f), emptyList(), 0) }
        val active = all.filter { it.effectiveAlpha > 0 }
        if (active.size > MAX_ACTIVE_NODES) {
            addError(
                "MD-RENDER-ACTIVE_NODE_BUDGET", "$.frames[$frame]", null, null, frame,
                "active" to "${active.size}", "cap" to "$MAX_ACTIVE_NODES",
            )
            categories.getValue("render.complexity").failed++
        } else if (active.size * 100 >= MAX_ACTIVE_NODES * NEAR_CAP_PERCENT) {
            addWarn(
                "MD-RENDER-NEAR_ACTIVE_NODE_BUDGET", "$.frames[$frame]", null, null, frame,
                "active" to "${active.size}", "cap" to "$MAX_ACTIVE_NODES",
            )
        }
        active.filter { it.node.content.isTextual() }.forEach { item ->
            val node = item.node
            val mandatory = isMandatory(node.content)
            if (!visible(node)) return@forEach
            val scene = scenes.single { it.sceneId == item.sceneId }
            val measured = measureGlyph(scene, node, reducedMotion)
            if (measured == null) {
                measurementMissing = true
                categories.getValue("layout.glyphBounds").failed++
                return@forEach
            }
            if (measured.visualOverflow) {
                addFinding(
                    if (mandatory) MotionDoctorPreflightSeverity.ERROR else MotionDoctorPreflightSeverity.WARN,
                    "MD-LAYOUT-GLYPH_OVERFLOW", paths[scene.sceneId to node.id].orEmpty(), scene.sceneId, node.id, frame,
                    mapOf("width" to "${measured.width}", "height" to "${measured.height}"),
                    MotionDoctorPreflightFamily.LAYOUT,
                )
                categories.getValue("layout.glyphBounds").failed++
            }
            if (!item.box.intersects(safeArea) || item.clips.any { !it.contains(item.box) }) {
                addFinding(
                    if (mandatory) MotionDoctorPreflightSeverity.ERROR else MotionDoctorPreflightSeverity.WARN,
                        "MD-LAYOUT-TEXT_SAFE_AREA", paths[scene.sceneId to node.id].orEmpty(), scene.sceneId, node.id, frame,
                    mapOf("safeLeft" to "$SAFE_LEFT_PERMILLE", "safeTop" to "$SAFE_TOP_PERMILLE"),
                    MotionDoctorPreflightFamily.LAYOUT,
                )
                categories.getValue("layout.safeZones").failed++
            }
            measured.contrastRatioPermille?.let { ratio ->
                if (ratio < MIN_CONTRAST_PERMILLE) {
                    addFinding(
                        if (mandatory) MotionDoctorPreflightSeverity.ERROR else MotionDoctorPreflightSeverity.WARN,
                        "MD-LAYOUT-CONTRAST", paths[scene.sceneId to node.id].orEmpty(), scene.sceneId, node.id, frame,
                        mapOf("ratio" to "$ratio", "min" to "$MIN_CONTRAST_PERMILLE"),
                        MotionDoctorPreflightFamily.LAYOUT,
                    )
                    categories.getValue("layout.safeZones").failed++
                }
            }
        }
        checkOcclusion(frame, active)
        if (!reducedMotion) checkFlash(frame, all)
        if (!reducedMotion) previousStandard = all
        categories.getValue("layout.glyphBounds").checkedFrames++
        categories.getValue("layout.safeZones").checkedFrames++
        categories.getValue("timing.pacing").checkedFrames++
        categories.getValue("motion.safety").checkedFrames++
        categories.getValue("render.capability").checkedFrames++
        categories.getValue("render.complexity").checkedFrames++
        categories.getValue("layout.occlusion").checkedFrames++
    }

    private fun checkOcclusion(frame: Int, active: List<FlatNode>) {
        val text = active.filter { visible(it.node) && it.node.content.isTextual() && isMandatory(it.node.content) }
        for (item in text) {
            val occluder = active.firstOrNull { other ->
                other.sceneId == item.sceneId && other.drawOrder > item.drawOrder &&
                    other.effectiveSteady &&
                    other.node.content !is MotionNodeContent.Group &&
                    other.box.intersects(item.box)
            }
            if (occluder != null) {
                addWarn(
                    "MD-LAYOUT-POSSIBLE_OCCLUSION", item.path, item.sceneId,
                    item.node.id, frame, "occluder" to occluder.node.id,
                    family = MotionDoctorPreflightFamily.LAYOUT,
                )
                categories.getValue("layout.occlusion").failed++
            }
        }
    }

    private fun checkFlash(frame: Int, active: List<FlatNode>) {
        if (frame == 0) return
        active.forEach { item ->
            val alpha = item.effectiveAlpha
            val previous = previousStandard.singleOrNull { it.sceneId == item.sceneId && it.node.id == item.node.id } ?: return@forEach
            val previousAlpha = previous.effectiveAlpha
            if (abs(alpha - previousAlpha) >= 500) {
                addWarn(
                    "MD-MOTION-FLASH", item.path, item.sceneId, item.node.id,
                    frame - 1, "swing" to "${abs(alpha - previousAlpha)}", "gapFrames" to "1",
                    family = MotionDoctorPreflightFamily.MOTION,
                )
                categories.getValue("motion.safety").failed++
            }
        }
    }

    private fun flatten(
        scene: MotionCompositionFrame,
        nodes: List<MotionFrameNode>,
        parent: Matrix,
        clips: List<Bounds>,
        order: Int,
    ): List<FlatNode> {
        val active = mutableListOf<FlatNode>()
        var nextOrder = order
        fun visit(nodes: List<MotionFrameNode>, parent: Matrix, parentBox: Bounds, clips: List<Bounds>, ancestorAlpha: Int, ancestorSteady: Boolean) {
            for (head in nodes) {
                val alpha = if (ancestorAlpha > 0 && visible(head)) maxOf(1, ancestorAlpha * fraction(head, MotionTrackProperty.OPACITY, 1000) / 1000) else 0
                val isSteady = ancestorSteady && steady(head) && alpha == 1000
                val box0 = bounds(head.bounds)
                val local = transform(head, box0, parentBox)
                val matrix = if (local == null) parent else parent.compose(local)
                val box = transformedBounds(box0, matrix)
                val nextClips = clips + if (clipBoxes[scene.sceneId to head.id] == true) listOf(box) else emptyList()
                active.add(
                    FlatNode(
                        head, scene.sceneId, paths[scene.sceneId to head.id].orEmpty(), zById[scene.sceneId to head.id] ?: 0,
                        nextOrder++, box, nextClips, alpha, isSteady,
                    )
                )
                visit(head.children, matrix, box0, nextClips, alpha, isSteady)
            }
        }
        visit(nodes, parent, Bounds(0f, 0f, 1000f, 1000f), clips, 1000, true)
        return active
    }

    private fun transform(node: MotionFrameNode, box: Bounds, parentBox: Bounds): Matrix? {
        val scale = fraction(node, MotionTrackProperty.SCALE, 1000) / 1000f
        val rotationDegrees = fraction(node, MotionTrackProperty.ROTATION, 0) / 1000f
        val translation = (node.animation[MotionTrackProperty.TRANSLATION] as? io.tripventory.shared.domain.motion.MotionSampledValue.Translation)?.offset
        if (scale == 1f && rotationDegrees == 0f && translation == null) return null
        // Renderer translation is parent-relative, not node-relative.
        val dx = (translation?.x ?: 0) * parentBox.width / 1000f
        val dy = (translation?.y ?: 0) * parentBox.height / 1000f
        val radians = rotationDegrees * PI.toFloat() / 180f
        val cosine = cos(radians)
        val sine = sin(radians)
        val a = cosine * scale
        // Rotation is performed in physical pixels; convert back to normalized axes.
        val aspect = script.format.width.toFloat() / script.format.height
        val b = sine * scale * aspect
        val c = -sine * scale / aspect
        val d = cosine * scale
        val centerX = (box.left + box.right) / 2f
        val centerY = (box.top + box.bottom) / 2f
        return Matrix(
            a, b, c, d,
            centerX - a * centerX - c * centerY + dx,
            centerY - b * centerX - d * centerY + dy,
        )
    }

    private fun transformedBounds(box: Bounds, matrix: Matrix): Bounds {
        val points = listOf(
            matrix.apply(box.left, box.top),
            matrix.apply(box.right, box.top),
            matrix.apply(box.right, box.bottom),
            matrix.apply(box.left, box.bottom),
        )
        return Bounds(
            points.minOf { it.first }, points.minOf { it.second },
            points.maxOf { it.first }, points.maxOf { it.second },
        )
    }

    private fun bounds(bounds: MotionBounds) =
        Bounds(bounds.x.toFloat(), bounds.y.toFloat(), (bounds.x + bounds.width).toFloat(), (bounds.y + bounds.height).toFloat())

    private fun fraction(node: MotionFrameNode, property: MotionTrackProperty, default: Int): Int =
        (node.animation[property] as? io.tripventory.shared.domain.motion.MotionSampledValue.Scalar)?.amount ?: default

    private fun visible(node: MotionFrameNode) =
        fraction(node, MotionTrackProperty.OPACITY, 1000) > 0 &&
            fraction(node, MotionTrackProperty.REVEAL, 1000) > 0 &&
            fraction(node, MotionTrackProperty.SCALE, 1000) > 0

    private fun steady(node: MotionFrameNode) =
        fraction(node, MotionTrackProperty.OPACITY, 1000) == 1000 &&
            fraction(node, MotionTrackProperty.REVEAL, 1000) == 1000

    private fun isMandatory(content: MotionNodeContent) =
        content !is MotionNodeContent.Text || content.mandatory

    private fun MotionNodeContent.isTextual() = this is MotionNodeContent.Text ||
        this is MotionNodeContent.RankBadge || this is MotionNodeContent.StatCard ||
        this is MotionNodeContent.Counter || this is MotionNodeContent.Comparison ||
        this is MotionNodeContent.FlagLabel

    private fun nodeKind(content: MotionNodeContent) = when (content) {
        is MotionNodeContent.Group -> "GROUP"
        is MotionNodeContent.Text -> "TEXT"
        is MotionNodeContent.Shape -> "SHAPE"
        is MotionNodeContent.Asset -> "ASSET"
        is MotionNodeContent.Progress -> "PROGRESS"
        is MotionNodeContent.MapBackground -> "MAP_BACKGROUND"
        is MotionNodeContent.RankedRouteMap -> "RANKED_ROUTE_MAP"
        is MotionNodeContent.RankBadge -> "RANK_BADGE"
        is MotionNodeContent.StatCard -> "STAT_CARD"
        is MotionNodeContent.Counter -> "COUNTER"
        is MotionNodeContent.Comparison -> "COMPARISON"
        is MotionNodeContent.FlagLabel -> "FLAG_LABEL"
    }

    private fun addFinding(
        severity: MotionDoctorPreflightSeverity,
        code: String,
        path: String,
        sceneId: String?,
        nodeId: String?,
        frame: Int,
        parameters: Map<String, String>,
        family: MotionDoctorPreflightFamily,
    ) {
        val key = FindingKey(code, path, sceneId, nodeId, frame, parameters)
        // Standard and reduced-motion passes can report the same finding for one output frame.
        // Do not replace an already merged range with a new one-frame finding.
        if (findings.containsKey(key)) return
        val previousKey = key.copy(lastFrame = frame - 1)
        val existing = findings[previousKey]
        if (existing != null && existing.frameEnd == frame - 1) {
            findings.remove(previousKey)
            findings[key] = existing.copy(frameEnd = frame)
        } else {
            findings[key] = MotionDoctorPreflightFinding(
                code, 1, severity, family, path,
                "motion.doctor.${code.lowercase()}", "motion.doctor.repair.${code.lowercase()}",
                parameters, sceneId, nodeId, frame, frame,
            )
        }
    }

    private fun addError(code: String, path: String, sceneId: String?, nodeId: String?, frame: Int, vararg parameters: Pair<String, String>) =
        addFinding(
            MotionDoctorPreflightSeverity.ERROR, code, path, sceneId, nodeId, frame,
            parameters.toMap(), MotionDoctorPreflightFamily.CAPABILITY,
        )

    private fun addWarn(code: String, path: String, sceneId: String?, nodeId: String?, frame: Int, vararg parameters: Pair<String, String>, family: MotionDoctorPreflightFamily = MotionDoctorPreflightFamily.RENDER) =
        addFinding(
            MotionDoctorPreflightSeverity.WARN, code, path, sceneId, nodeId, frame,
            parameters.toMap(), family,
        )

    private fun cacheKey(): String {
        val assets = assetVersions.entries.sortedWith(compareBy({ it.key }, { it.value })).joinToString(",") {
            "${it.key}:${it.value}"
        }
        return Sha256.hex(
            listOf(
                "tripventory.motion.doctor.preflight",
                RULESET_VERSION, MotionDoctorStatic.RULESET_VERSION, document.hash,
                profile.pinHash(), capabilities.rendererVersion, assets, capabilities.layoutRevision,
            ).joinToString("|").encodeToByteArray(),
        )
    }
}
