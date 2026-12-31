package io.tripventory.compose.art

internal sealed interface ValidateMode {
    data class Shard(val shardName: String) : ValidateMode
    data object Final : ValidateMode
    data object Featured : ValidateMode
}

internal data class G1Metrics(
    val occupancyRatio: Double,
    val subjectOccupancyRatio: Double,
    val spanPreservationRatio: Double,
    val downsampleIoU: Double,
    val solidPixelsDark24: Int,
    val solidPixelsLight24: Int,
    val connectedComponents24: Int
)

internal data class G1Result(
    val artKey: String,
    val passed: Boolean,
    val metrics: G1Metrics?,
    val errors: List<String>
)

internal data class G2PairScore(
    val leftKey: String,
    val rightKey: String,
    val iou: Double,
    val siblings: Boolean,
    val iconDiffDark: Double?,
    val iconDiffLight: Double?
)

internal data class ValidationReport(
    val modeLabel: String,
    val totalTargetRows: Int,
    val reviewedCount: Int,
    val drawnCount: Int,
    val briefedCount: Int,
    val rejectedCount: Int,
    val errors: List<String>,
    val g1MetricsByKey: Map<String, G1Metrics> = emptyMap(),
    val flaggedNearDuplicates: List<G2PairScore> = emptyList()
) {
    val passed: Boolean get() = errors.isEmpty()
}
