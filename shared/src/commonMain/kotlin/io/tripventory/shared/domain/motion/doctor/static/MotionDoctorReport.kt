package io.tripventory.shared.domain.motion.doctor.static

enum class MotionDoctorSeverity { ERROR, WARN, INFO }

enum class MotionDoctorFamily { STRUCTURE, CAPABILITY, PARAMETER, COMPLEXITY }

/** Static analysis only emits BLOCKED or INCOMPLETE (advisories are in [MotionDoctorReport.warnCount]); PASS/WARN are reserved for TV-532. PASS is never produced by static checks: layout, timing and render feasibility are not evaluated here. */
enum class MotionDoctorStatus { PASS, WARN, BLOCKED, INCOMPLETE }

enum class MotionDoctorCoverageState { CHECKED, NOT_CHECKED }

/** One rule family and whether this static pass evaluated it. Unchecked mandatory families keep the report INCOMPLETE. */
data class MotionDoctorCoverage(
    val check: String,
    val state: MotionDoctorCoverageState,
    val reason: String = "",
)

/**
 * A single diagnostic. [path] is a JSON-pointer-like authored path; [parameters] hold only numbers and enum names,
 * never authored text, identifiers or facts, so reports are safe to share.
 */
data class MotionDoctorFinding(
    val ruleCode: String,
    val ruleVersion: Int,
    val severity: MotionDoctorSeverity,
    val family: MotionDoctorFamily,
    val path: String,
    val messageKey: String,
    val parameters: Map<String, String> = emptyMap(),
    val sceneId: String? = null,
)

data class MotionDoctorReport(
    val reportVersion: Int,
    val rulesetVersion: String,
    val manifestHash: String?,
    val status: MotionDoctorStatus,
    val coverage: List<MotionDoctorCoverage>,
    val findings: List<MotionDoctorFinding>,
    val omittedFindings: Int,
    val errorCount: Int,
    val warnCount: Int,
)
