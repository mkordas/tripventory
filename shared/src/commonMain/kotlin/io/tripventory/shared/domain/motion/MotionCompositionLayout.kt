package io.tripventory.shared.domain.motion

/** Integer design-space bounds. Both axes run from 0 to 1000 across the canvas. */
data class MotionBounds(val x: Int, val y: Int, val width: Int, val height: Int) {
    internal fun contains(other: MotionBounds): Boolean =
        other.x >= x && other.y >= y && other.x + other.width <= x + width && other.y + other.height <= y + height

    internal fun intersects(other: MotionBounds): Boolean =
        other.x < x + width && other.y < y + height && other.x + other.width > x && other.y + other.height > y

    internal fun inset(padding: Int): MotionBounds {
        val dx = width * padding / 1000
        val dy = height * padding / 1000
        return MotionBounds(x + dx, y + dy, width - 2 * dx, height - 2 * dy)
    }
}

internal data class MotionPlacedNode(
    val node: MotionNode,
    val bounds: MotionBounds,
    val children: List<MotionPlacedNode>,
)

internal object MotionCompositionLayout {
    private val canvas = MotionBounds(0, 0, 1000, 1000)

    fun resolve(
        scene: MotionCompositionScene,
        format: MotionFormat,
        path: String,
        error: (String, MotionErrorCode, String) -> Unit,
    ): List<MotionPlacedNode> {
        val indexed = scene.nodes.withIndex().toList()
        val byId = indexed.associateBy { it.value.id }
        val children = indexed.groupBy { it.value.parentId }
        for ((i, node) in indexed) {
            val parentId = node.parentId ?: continue
            if (byId[parentId]?.value?.content !is MotionNodeContent.Group) {
                error("$path.nodes[$i].parentId", MotionErrorCode.INVALID_LAYOUT, "parent must be a group in this scene")
                return emptyList()
            }
            val ancestors = hashSetOf(node.id)
            var cursor: String? = parentId
            while (cursor != null) {
                if (!ancestors.add(cursor)) {
                    error("$path.nodes[$i].parentId", MotionErrorCode.INVALID_LAYOUT, "parent cycle")
                    return emptyList()
                }
                cursor = byId[cursor]?.value?.parentId
            }
        }
        fun place(
            parentId: String?,
            parent: MotionNodeContent.Group?,
            outer: MotionBounds,
            start: Int,
            end: Int,
            clips: List<MotionBounds>,
            groups: Int,
        ): List<MotionPlacedNode> {
            val siblings = children[parentId].orEmpty()
            val inner = outer.inset(parent?.padding ?: 0)
            val bounds = flowBounds(parent, inner, siblings.size)
            return siblings.mapIndexedNotNull { order, (i, node) ->
                val p = "$path.nodes[$i]"
                val placement = node.placement
                val nextStart = maxOf(start, node.startFrame)
                val nextEnd = minOf(end, node.endFrame ?: scene.frames)
                if (nextStart >= nextEnd) error(p, MotionErrorCode.INVALID_INTERVAL, "node has no visible interval within its ancestors")
                val box = if (bounds == null) {
                    if (placement == null) {
                        error("$p.placement", MotionErrorCode.INVALID_LAYOUT, "explicit placement required in FREE layout")
                        return@mapIndexedNotNull null
                    }
                    anchored(inner, placement, format)
                } else {
                    if (placement != null) error("$p.placement", MotionErrorCode.INVALID_LAYOUT, "flow children use their assigned cells")
                    bounds[order]
                }
                if (box.width <= 0 || box.height <= 0 || !box.intersects(canvas)) {
                    error(p, MotionErrorCode.INVALID_LAYOUT, "node has no visible bounds")
                    return@mapIndexedNotNull null
                }
                if (node.content is MotionNodeContent.Text && node.content.mandatory && clips.any { !it.contains(box) }) {
                    error(p, MotionErrorCode.INVALID_LAYOUT, "mandatory text must fit within the canvas and clipping groups")
                }
                val group = node.content as? MotionNodeContent.Group
                val descendants = when {
                    group == null -> emptyList()
                    groups >= MotionCompositionLimits.MAX_GROUP_DEPTH -> {
                        error(p, MotionErrorCode.INVALID_LAYOUT, "group nesting limit exceeded")
                        emptyList()
                    }
                    else -> place(node.id, group, box, nextStart, nextEnd, if (group.clip) clips + box else clips, groups + 1)
                }
                MotionPlacedNode(node, box, descendants)
            }.sortedBy { it.node.z }
        }
        return place(null, null, canvas, 0, scene.frames, listOf(canvas), 0)
    }

    private fun anchored(parent: MotionBounds, placement: MotionPlacement, format: MotionFormat): MotionBounds {
        val maxWidth = parent.width * placement.width / 1000
        val maxHeight = parent.height * placement.height / 1000
        val aspect = placement.aspect
        val width = if (aspect == null) maxWidth else
            minOf(maxWidth, maxHeight * format.height * aspect.width / (format.width * aspect.height))
        val height = if (aspect == null) maxHeight else
            minOf(maxHeight, maxWidth * format.width * aspect.height / (format.height * aspect.width))
        return MotionBounds(
            parent.x + (parent.width - width) * placement.anchor.x / 1000 + parent.width * placement.x / 1000,
            parent.y + (parent.height - height) * placement.anchor.y / 1000 + parent.height * placement.y / 1000,
            width,
            height,
        )
    }

    private fun flowBounds(group: MotionNodeContent.Group?, inner: MotionBounds, count: Int): List<MotionBounds>? {
        if (group == null || group.flow == MotionFlow.FREE) return null
        if (count == 0) return emptyList()
        val columns = when (group.flow) {
            MotionFlow.FREE, MotionFlow.STACK -> 1
            MotionFlow.ROW -> count
            MotionFlow.GRID -> group.columns
        }
        val rows = (count + columns - 1) / columns
        val gapX = inner.width * group.gap / 1000
        val gapY = inner.height * group.gap / 1000
        val width = inner.width - gapX * (columns - 1)
        val height = inner.height - gapY * (rows - 1)
        return List(count) { i ->
            val column = i % columns
            val row = i / columns
            val left = width * column / columns
            val top = height * row / rows
            MotionBounds(
                inner.x + left + gapX * column,
                inner.y + top + gapY * row,
                width * (column + 1) / columns - left,
                height * (row + 1) / rows - top,
            )
        }
    }
}
