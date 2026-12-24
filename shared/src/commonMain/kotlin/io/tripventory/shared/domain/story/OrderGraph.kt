package io.tripventory.shared.domain.story

import kotlinx.serialization.Serializable

/** Ordering guarantee of visits/legs inside a journey (OD-63). Mention order is never travel order. */
@Serializable
enum class OrderMode {
    /** Every item has an explicit confirmed sequence. */
    ORDERED,
    /** Some ordering anchors are known (e.g., visits before return leg), others are unordered. */
    PARTIAL,
    /** No travel order is known; UI must show pins/groups without numbers or connecting route lines. */
    UNORDERED
}

@Serializable
data class OrderEdge(
    val beforeId: String,
    val afterId: String
) {
    init {
        require(beforeId.isNotBlank() && afterId.isNotBlank()) { "Order edge IDs must not be blank" }
        require(beforeId != afterId) { "An item cannot precede itself" }
    }
}

sealed interface OrderValidationResult {
    data class Valid(val topologicalOrder: List<String>) : OrderValidationResult
    data class CycleDetected(val cycleNodeIds: List<String>) : OrderValidationResult
}

/**
 * Validates partial ordering graphs over distinct occurrence IDs (allowing repeated places like Rome -> Assisi -> Rome)
 * and rejects contradictory cycles gracefully without mutating history.
 */
object OrderGraph {
    fun validate(nodeIds: Collection<String>, edges: Collection<OrderEdge>): OrderValidationResult {
        val nodes = nodeIds.toList().distinct()
        val nodeSet = nodes.toSet()
        val relevantEdges = edges.filter { it.beforeId in nodeSet && it.afterId in nodeSet }
        val inDegree = nodes.associateWith { 0 }.toMutableMap()
        val adj = nodes.associateWith { mutableListOf<String>() }

        for (edge in relevantEdges) {
            if (edge.afterId !in adj.getValue(edge.beforeId)) {
                adj.getValue(edge.beforeId) += edge.afterId
                inDegree[edge.afterId] = inDegree.getValue(edge.afterId) + 1
            }
        }

        val queue = ArrayDeque(nodes.filter { inDegree.getValue(it) == 0 })
        val result = mutableListOf<String>()
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            result += current
            for (next in adj.getValue(current)) {
                val deg = inDegree.getValue(next) - 1
                inDegree[next] = deg
                if (deg == 0) queue.addLast(next)
            }
        }

        return if (result.size == nodes.size) {
            OrderValidationResult.Valid(result)
        } else {
            val cycleNodes = nodes.filter { it !in result }
            OrderValidationResult.CycleDetected(cycleNodes)
        }
    }

    /** True only when a connecting line may honestly be drawn between two consecutive items. */
    fun shouldDrawRouteLines(orderMode: OrderMode, hasGpsTrack: Boolean): Boolean =
        hasGpsTrack || orderMode == OrderMode.ORDERED

    /** True when sequential step numbers may honestly be shown beside stops. */
    fun shouldShowStepNumbers(orderMode: OrderMode): Boolean =
        orderMode == OrderMode.ORDERED
}
