package io.tripventory.shared.domain.motion.doctor.static

import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionCompositionLimits as Limits
import io.tripventory.shared.domain.motion.MotionComposition
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionError
import io.tripventory.shared.domain.motion.MotionErrorCode
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.MotionTrackProperty
import io.tripventory.shared.domain.motion.MotionTrackValue

/**
 * Static Motion Doctor: schema, capability, safe-parameter and complexity diagnostics computed without drawing a frame.
 * Deterministic, offline, no LLM. It never claims anything about actual glyph visibility, layout, safe zones, contrast
 * or pacing; those families are reported NOT_CHECKED and the status stays INCOMPLETE until TV-532 adds them.
 */
object MotionDoctorStatic {
    const val REPORT_VERSION = 1
    const val RULESET_VERSION = "motion-doctor-static-1"
    const val MAX_FINDINGS = 100

    /** Hold under this many frames (0.5 s at native 60 fps) is flagged for mandatory text. */
    const val MIN_TEXT_HOLD_FRAMES = 30
    const val MAX_SCALE_PERMILLE = 2000
    /** Opacity swings of at least this size between keyframes this close together are flagged as possible flashing. */
    const val FLASH_SWING_PERMILLE = 500
    const val FLASH_GAP_FRAMES = 6
    /** Budgets at or above this share of a hard cap raise an advisory. */
    const val NEAR_CAP_PERCENT = 80

    private val UNCHECKED = listOf(
        "layout.glyphBounds" to "needs frame/layout evaluation (TV-532)",
        "layout.safeZones" to "needs frame/layout evaluation (TV-532)",
        "timing.pacing" to "needs per-locale text and frame evaluation (TV-532)",
        "data.rights" to "needs server validation of facts, rights and approvals",
        "render.capability" to "needs local encoder and preview capability probe",
    )

    fun analyze(text: String, bindings: MotionCompositionBindings = MotionCompositionBindings()): MotionDoctorReport =
        when (val result = MotionScriptDecoder.decodeVersioned(text, bindings = bindings)) {
            is MotionDocumentResult.Failure -> build(null, result.errors.map(::fromError), Scope.INPUT_INVALID)
            is MotionDocumentResult.Legacy -> build(result.result.hash, emptyList(), Scope.LEGACY_V1)
            is MotionDocumentResult.Composition -> build(result.hash, parameters(result.script) + complexity(result.script), Scope.FULL)
        }

    private enum class Scope { FULL, INPUT_INVALID, LEGACY_V1 }

    private fun build(hash: String?, found: List<MotionDoctorFinding>, scope: Scope): MotionDoctorReport {
        val sorted = found.sortedWith(
            compareBy<MotionDoctorFinding>({ it.severity.ordinal }, { it.sceneId.orEmpty() }, { it.ruleCode }, { it.path }),
        )
        val errors = sorted.count { it.severity == MotionDoctorSeverity.ERROR }
        val warns = sorted.count { it.severity == MotionDoctorSeverity.WARN }
        val coverage = buildList {
            add(MotionDoctorCoverage("structure", MotionDoctorCoverageState.CHECKED))
            val rest = when (scope) {
                Scope.INPUT_INVALID -> "blocked by malformed or invalid input"
                Scope.LEGACY_V1 -> "legacy v1 script: v2 static rules not applied"
                Scope.FULL -> ""
            }
            val state = if (scope == Scope.FULL) MotionDoctorCoverageState.CHECKED else MotionDoctorCoverageState.NOT_CHECKED
            // The decoder validates capability before anything else, so it was evaluated for any script it parsed.
            add(MotionDoctorCoverage("capability", if (scope == Scope.LEGACY_V1) state else MotionDoctorCoverageState.CHECKED, if (scope == Scope.LEGACY_V1) rest else ""))
            add(MotionDoctorCoverage("parameters", state, rest))
            add(MotionDoctorCoverage("complexity", state, rest))
            UNCHECKED.forEach { (name, reason) -> add(MotionDoctorCoverage(name, MotionDoctorCoverageState.NOT_CHECKED, reason)) }
        }
        // Aggregate status survives truncation: it is computed from the full counts, never from the capped list.
        val status = if (errors > 0) MotionDoctorStatus.BLOCKED else MotionDoctorStatus.INCOMPLETE
        return MotionDoctorReport(
            REPORT_VERSION, RULESET_VERSION, hash, status, coverage,
            sorted.take(MAX_FINDINGS), (sorted.size - MAX_FINDINGS).coerceAtLeast(0), errors, warns,
        )
    }

    private fun fromError(error: MotionError): MotionDoctorFinding {
        val (family, code) = when (error.code) {
            MotionErrorCode.UNSUPPORTED_VERSION, MotionErrorCode.UNSUPPORTED_CAPABILITY, MotionErrorCode.UNSUPPORTED_FPS,
            MotionErrorCode.UNSUPPORTED_LOCALE, MotionErrorCode.UNKNOWN_SCENE_TYPE, MotionErrorCode.UNKNOWN_VARIANT,
            MotionErrorCode.UNKNOWN_ASSET_REF, MotionErrorCode.INCOMPATIBLE_FACT_KIND ->
                MotionDoctorFamily.CAPABILITY to "MD-CAP-${error.code.name}"
            MotionErrorCode.TOO_LARGE, MotionErrorCode.TOO_DEEP, MotionErrorCode.TOO_MANY ->
                MotionDoctorFamily.COMPLEXITY to "MD-BUDGET-${error.code.name}"
            MotionErrorCode.OUT_OF_RANGE -> if (error.path == "$.scenes") {
                MotionDoctorFamily.COMPLEXITY to "MD-BUDGET-OUT_OF_RANGE"
            } else MotionDoctorFamily.STRUCTURE to "MD-STRUCT-OUT_OF_RANGE"
            else -> MotionDoctorFamily.STRUCTURE to "MD-STRUCT-${error.code.name}"
        }
        // The decoder's free-text detail may echo authored content, so only the stable code and path are exposed.
        return MotionDoctorFinding(code, 1, MotionDoctorSeverity.ERROR, family, error.path, "motion.doctor.${code.lowercase()}")
    }

    private fun parameters(script: MotionComposition): List<MotionDoctorFinding> = buildList {
        script.scenes.forEachIndexed { si, scene ->
            val base = "$.scenes[$si]"
            scene.nodes.forEachIndexed { ni, node ->
                val end = node.endFrame ?: scene.frames
                val content = node.content
                if (content is MotionNodeContent.Text && content.mandatory && end - node.startFrame < MIN_TEXT_HOLD_FRAMES) {
                    add(warn("MD-PARAM-SHORT-HOLD", "$base.nodes[$ni]", scene.id, "frames" to "${end - node.startFrame}", "min" to "$MIN_TEXT_HOLD_FRAMES"))
                }
            }
            scene.tracks.forEachIndexed { ti, track ->
                val path = "$base.tracks[$ti]"
                val scalars = track.keyframes.mapNotNull { k -> (k.value as? MotionTrackValue.Scalar)?.let { k.frame to it.amount } }
                if (track.property == MotionTrackProperty.SCALE && scalars.any { it.second > MAX_SCALE_PERMILLE }) {
                    add(warn("MD-PARAM-ZOOM", path, scene.id, "max" to "$MAX_SCALE_PERMILLE"))
                }
                if (track.property == MotionTrackProperty.OPACITY && scalars.zipWithNext().any { (a, b) ->
                        b.first - a.first <= FLASH_GAP_FRAMES && kotlin.math.abs(b.second - a.second) >= FLASH_SWING_PERMILLE
                    }
                ) add(warn("MD-PARAM-FLASH", path, scene.id, "gapFrames" to "$FLASH_GAP_FRAMES", "swing" to "$FLASH_SWING_PERMILLE"))
            }
        }
    }

    private fun complexity(script: MotionComposition): List<MotionDoctorFinding> = buildList {
        fun near(name: String, value: Long, cap: Long, path: String) {
            if (value * 100 >= cap * NEAR_CAP_PERCENT) {
                add(warn("MD-BUDGET-NEAR-CAP", path, null, "budget" to name, "used" to "$value", "cap" to "$cap"))
            }
        }
        near("scenes", script.scenes.size.toLong(), MotionLimits.MAX_SCENES.toLong(), "$.scenes")
        near("nodes", script.scenes.sumOf { it.nodes.size }.toLong(), Limits.MAX_NODES.toLong(), "$.scenes")
        near("keyframes", script.scenes.sumOf { s -> s.tracks.sumOf { it.keyframes.size } }.toLong(), Limits.MAX_KEYFRAMES.toLong(), "$.scenes")
        val frames = script.scenes.sumOf { (it.frames - it.transitionFrames).toLong() }
        near("frames", frames, MotionOutputProfile.native(script.format).maxFrames.toLong(), "$.scenes")
        script.scenes.forEachIndexed { i, scene ->
            near("nodesPerScene", scene.nodes.size.toLong(), Limits.MAX_NODES_PER_SCENE.toLong(), "$.scenes[$i].nodes")
        }
    }

    private fun warn(code: String, path: String, scene: String?, vararg params: Pair<String, String>) = MotionDoctorFinding(
        code, 1, MotionDoctorSeverity.WARN, if (code.startsWith("MD-BUDGET")) MotionDoctorFamily.COMPLEXITY else MotionDoctorFamily.PARAMETER,
        path, "motion.doctor.${code.lowercase()}", params.toMap(), scene,
    )
}
