package io.tripventory.compose.art

import androidx.compose.ui.graphics.ImageBitmap
import io.tripventory.shared.art.PlaceArtAuthoring
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.art.PlaceArtLayer
import io.tripventory.shared.art.PlaceArtLayerId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal sealed interface ValidateMode {
    data class Shard(val shardName: String) : ValidateMode
    data object Final : ValidateMode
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

internal object PlaceArtG1Gate {
    const val MIN_OCCUPANCY = 0.70
    const val MAX_OCCUPANCY = 0.92
    private const val TAJ_MAHAL_SHA256 = "26f3139a9096feb8503b48c3d0dc28bf0c1bd85cf0d27b52fa054215b90187a1"
    private const val ART_SIDE_96 = 96.0 * (1.0 - 2.0 * 0.04)

    // Only the exact palette mismatches merged in #1245 are grandfathered.
    private val approvedLegacyAccents = mapOf(
        "sight-taj-mahal" to (TAJ_MAHAL_SHA256 to listOf("ice", "teal")),
        "sight-matterhorn" to ("95ab437202ab98db825b913052569c004439cc6bd1d3cd61bd4dc1f2c6dd3577" to listOf("slate", "ice")),
        "sight-eiffel-tower" to ("ba7f601c27b96ed088d3b234976520b3fc5910eb88b5d6c3c6124e953d2fc2fc" to listOf("slate", "copper")),
        "sight-colosseum" to ("b34f891f0b6b35966aeb2dc0a747437992049a038f741f5eadb991ab2d2f5af7" to listOf("ochre", "terracotta"))
    )

    // The owner accepted only the original 82-pixel Taj Mahal silhouette.
    fun acceptsOccupancy(artKey: String, svgSha256: String, ratio: Double): Boolean =
        if (artKey == "sight-taj-mahal" && svgSha256 == TAJ_MAHAL_SHA256) {
            ratio == 82.0 / ART_SIDE_96
        } else {
            ratio in MIN_OCCUPANCY..MAX_OCCUPANCY
        }

    private const val MIN_SUBJECT_OCCUPANCY = 0.55
    private const val MIN_SOLID_24 = 29
    private const val MAX_SOLID_24 = 432
    private const val MIN_CRISPNESS_24 = 0.35
    private const val MIN_LUMA_DELTA = 40.0
    private const val MIN_CONTRAST_SHARE = 0.50
    private const val MIN_SPAN_PRESERVATION = 0.70
    private const val MIN_DOWNSAMPLE_IOU = 0.50
    private const val MAX_COMPONENTS_24 = 6
    private const val MIN_GHOST_PIXELS_24 = 20

    fun evaluate(
        artKey: String,
        svgFile: File,
        brief: ArtBriefRow? = null,
        canonicalPalette: Set<String> = emptySet()
    ): Pair<PlaceArtDrawing?, G1Result> {
        val errors = mutableListOf<String>()
        if (!svgFile.isFile) {
            return null to G1Result(artKey, false, null, listOf("$artKey: missing SVG file ${svgFile.path}"))
        }
        val svgBytes = svgFile.readBytes()
        val svgHash = sha256Hex(svgBytes)
        val svgSource = svgBytes.toString(Charsets.UTF_8)
        val drawing = try {
            PlaceArtAuthoring.parse(artKey, svgSource)
        } catch (e: Exception) {
            return null to G1Result(artKey, false, null, listOf("$artKey: G1 SVG subset failed: ${e.message}"))
        }

        if (brief != null && brief.accents.isNotEmpty()) {
            val allowed = canonicalPalette.ifEmpty { io.tripventory.shared.art.PlaceArtAccentHue.CANONICAL_ATLAS_KEYS }
            for (acc in brief.accents) {
                if (acc !in allowed) errors += "$artKey: G1 brief accent '$acc' is not in canonical atlas palette"
            }
            val expectedA1 = brief.accents[0]
            val expectedA2 = if (brief.accents.size >= 2) brief.accents[1] else expectedA1
            val mismatch = drawing.accent1.key != expectedA1 || drawing.accent2.key != expectedA2
            if (mismatch && approvedLegacyAccents[artKey] != (svgHash to brief.accents)) {
                errors += "$artKey: G1 SVG data-accents (${drawing.accent1.key},${drawing.accent2.key}) " +
                    "must match brief accents (${brief.accents.joinToString(",")})"
            }
        }

        PlaceArtSkikoBootstrap.ensureInitialized()

        val glyph96 = PlaceArtRasterizer.renderDrawing(
            drawing = drawing,
            state = InkState.INKED,
            sizePx = 96,
            darkTheme = true,
            lod = ArtLod.GLYPH
        )
        val px96 = readPixels(glyph96)
        val bbox96 = computeBBox(px96, 96, 96, alphaThreshold = 128)
        if (bbox96 == null) {
            errors += "$artKey: G1 essential silhouette renders empty at 96x96"
            return drawing to G1Result(artKey, false, null, errors)
        }
        if (bbox96.minX == 0 || bbox96.maxX == 95 || bbox96.minY == 0 || bbox96.maxY == 95) {
            errors += "$artKey: G1 silhouette touches or clips outer frame edge (${bbox96.minX}..${bbox96.maxX}, ${bbox96.minY}..${bbox96.maxY})"
        }
        val occupancyRatio = max(bbox96.width, bbox96.height) / ART_SIDE_96
        if (!acceptsOccupancy(artKey, svgHash, occupancyRatio)) {
            errors += "$artKey: G1 bounding-box occupancy %.1f%% violates the approved occupancy rule".format(occupancyRatio * 100.0)
        }

        val subjectLayer = drawing.layer(PlaceArtLayerId.SUBJECT)
        val subjectOnly = drawing.copy(layers = listOfNotNull(subjectLayer))
        val subj96 = PlaceArtRasterizer.renderDrawing(
            drawing = subjectOnly,
            state = InkState.INKED,
            sizePx = 96,
            darkTheme = true,
            lod = ArtLod.GLYPH
        )
        val subjBbox96 = computeBBox(readPixels(subj96), 96, 96, alphaThreshold = 128)
        val subjectOccupancy = if (subjBbox96 == null) 0.0 else max(subjBbox96.width, subjBbox96.height) / ART_SIDE_96
        if (subjectOccupancy < MIN_SUBJECT_OCCUPANCY) {
            errors += "$artKey: G1 <g id=\"subject\"> occupancy %.1f%% is below minimum 55%%".format(subjectOccupancy * 100.0)
        }

        val dark24 = readPixels(
            PlaceArtRasterizer.renderDrawing(drawing, InkState.INKED, 24, darkTheme = true, lod = ArtLod.GLYPH)
        )
        val light24 = readPixels(
            PlaceArtRasterizer.renderDrawing(drawing, InkState.INKED, 24, darkTheme = false, lod = ArtLod.GLYPH)
        )
        val ghost24 = readPixels(
            PlaceArtRasterizer.renderDrawing(drawing, InkState.GHOST, 24, darkTheme = true, lod = ArtLod.GLYPH)
        )

        val solidDark = countAlpha(dark24, 128)
        val faintDark = countAlpha(dark24, 24)
        val solidLight = countAlpha(light24, 128)
        val faintLight = countAlpha(light24, 24)
        if (solidDark !in MIN_SOLID_24..MAX_SOLID_24) {
            errors += "$artKey: G1 dark 24dp solid pixel count $solidDark outside $MIN_SOLID_24..$MAX_SOLID_24"
        }
        if (solidLight !in MIN_SOLID_24..MAX_SOLID_24) {
            errors += "$artKey: G1 light 24dp solid pixel count $solidLight outside $MIN_SOLID_24..$MAX_SOLID_24"
        }
        val crispDark = if (faintDark == 0) 0.0 else solidDark.toDouble() / faintDark.toDouble()
        val crispLight = if (faintLight == 0) 0.0 else solidLight.toDouble() / faintLight.toDouble()
        if (crispDark < MIN_CRISPNESS_24 || crispLight < MIN_CRISPNESS_24) {
            errors += "$artKey: G1 24dp silhouette lacks crisp solid strokes (crispness dark=%.2f light=%.2f)".format(
                crispDark, crispLight
            )
        }

        val contrastDark = contrastShare(dark24, bgRgb = 0x1C2128)
        val contrastLight = contrastShare(light24, bgRgb = 0xF7F4EC)
        if (contrastDark < MIN_CONTRAST_SHARE || contrastLight < MIN_CONTRAST_SHARE) {
            errors += "$artKey: G1 24dp silhouette fails contrast against paper background (dark=%.2f light=%.2f)".format(
                contrastDark, contrastLight
            )
        }

        val bbox24 = computeBBox(dark24, 24, 24, alphaThreshold = 128)
        val artSide24 = 24.0 * (1.0 - 2.0 * 0.04)
        val span24 = if (bbox24 == null) 0.0 else max(bbox24.width, bbox24.height) / artSide24
        val spanPreservation = if (subjectOccupancy <= 0.0) 0.0 else span24 / subjectOccupancy
        if (spanPreservation < MIN_SPAN_PRESERVATION) {
            errors += "$artKey: G1 24dp silhouette loses major-axis span (preservation=%.2f < %.2f)".format(
                spanPreservation, MIN_SPAN_PRESERVATION
            )
        }

        val downsampleIoU = computeDownsampledIoU96to24(px96, dark24)
        if (downsampleIoU < MIN_DOWNSAMPLE_IOU) {
            errors += "$artKey: G1 24dp silhouette diverges from 96dp shape (IoU=%.2f < %.2f)".format(
                downsampleIoU, MIN_DOWNSAMPLE_IOU
            )
        }

        val components24 = countConnectedComponents(dark24, 24, 24, alphaThreshold = 128)
        if (components24 > MAX_COMPONENTS_24) {
            errors += "$artKey: G1 24dp silhouette fragments into $components24 components (max $MAX_COMPONENTS_24)"
        }

        if (subjectLayer != null && subjectLayer.shapes.isNotEmpty()) {
            var survivingShapes = 0
            for (shape in subjectLayer.shapes) {
                val single = drawing.copy(layers = listOf(PlaceArtLayer(PlaceArtLayerId.SUBJECT, listOf(shape))))
                val px = readPixels(
                    PlaceArtRasterizer.renderDrawing(single, InkState.INKED, 24, darkTheme = true, lod = ArtLod.GLYPH)
                )
                if (countAlpha(px, 128) >= 4) survivingShapes++
            }
            val ratio = survivingShapes.toDouble() / subjectLayer.shapes.size.toDouble()
            if (survivingShapes == 0 || ratio < 0.40) {
                errors += "$artKey: G1 only $survivingShapes/${subjectLayer.shapes.size} subject shapes survive at 24dp"
            }
        }

        val ghostPixels = countAlpha(ghost24, 48)
        if (ghostPixels < MIN_GHOST_PIXELS_24) {
            errors += "$artKey: G1 24dp GHOST outline too faint ($ghostPixels pixels < $MIN_GHOST_PIXELS_24)"
        }

        val metrics = G1Metrics(
            occupancyRatio = occupancyRatio,
            subjectOccupancyRatio = subjectOccupancy,
            spanPreservationRatio = spanPreservation,
            downsampleIoU = downsampleIoU,
            solidPixelsDark24 = solidDark,
            solidPixelsLight24 = solidLight,
            connectedComponents24 = components24
        )
        return drawing to G1Result(artKey, errors.isEmpty(), metrics, errors)
    }

    private fun readPixels(bitmap: ImageBitmap): IntArray {
        val out = IntArray(bitmap.width * bitmap.height)
        bitmap.readPixels(out)
        return out
    }

    private data class PixelBBox(val minX: Int, val maxX: Int, val minY: Int, val maxY: Int) {
        val width: Int get() = maxX - minX + 1
        val height: Int get() = maxY - minY + 1
    }

    private fun computeBBox(pixels: IntArray, w: Int, h: Int, alphaThreshold: Int): PixelBBox? {
        var minX = w
        var maxX = -1
        var minY = h
        var maxY = -1
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                val a = (pixels[rowOffset + x] ushr 24) and 0xFF
                if (a >= alphaThreshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX < minX) null else PixelBBox(minX, maxX, minY, maxY)
    }

    private fun countAlpha(pixels: IntArray, threshold: Int): Int {
        var count = 0
        for (px in pixels) {
            if (((px ushr 24) and 0xFF) >= threshold) count++
        }
        return count
    }

    private fun contrastShare(pixels: IntArray, bgRgb: Int): Double {
        val bgR = (bgRgb ushr 16) and 0xFF
        val bgG = (bgRgb ushr 8) and 0xFF
        val bgB = bgRgb and 0xFF
        val bgLuma = luma(bgR.toDouble(), bgG.toDouble(), bgB.toDouble())
        var total = 0
        var passing = 0
        for (px in pixels) {
            val a = (px ushr 24) and 0xFF
            if (a < 128) continue
            total++
            val af = a / 255.0
            val r = ((px ushr 16) and 0xFF) * af + bgR * (1.0 - af)
            val g = ((px ushr 8) and 0xFF) * af + bgG * (1.0 - af)
            val b = (px and 0xFF) * af + bgB * (1.0 - af)
            if (abs(luma(r, g, b) - bgLuma) >= MIN_LUMA_DELTA) passing++
        }
        return if (total == 0) 0.0 else passing.toDouble() / total.toDouble()
    }

    private fun luma(r: Double, g: Double, b: Double): Double = 0.2126 * r + 0.7152 * g + 0.0722 * b

    private fun computeDownsampledIoU96to24(px96: IntArray, px24: IntArray): Double {
        var inter = 0
        var union = 0
        for (y24 in 0 until 24) {
            for (x24 in 0 until 24) {
                var subHits = 0
                for (dy in 0 until 4) {
                    val y96 = y24 * 4 + dy
                    val row = y96 * 96
                    for (dx in 0 until 4) {
                        val x96 = x24 * 4 + dx
                        if (((px96[row + x96] ushr 24) and 0xFF) >= 128) subHits++
                    }
                }
                val expectedSolid = subHits >= 4
                val actualSolid = ((px24[y24 * 24 + x24] ushr 24) and 0xFF) >= 128
                if (expectedSolid && actualSolid) inter++
                if (expectedSolid || actualSolid) union++
            }
        }
        return if (union == 0) 0.0 else inter.toDouble() / union.toDouble()
    }

    private fun countConnectedComponents(pixels: IntArray, w: Int, h: Int, alphaThreshold: Int): Int {
        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var components = 0
        for (i in 0 until w * h) {
            if (visited[i] || ((pixels[i] ushr 24) and 0xFF) < alphaThreshold) continue
            components++
            var head = 0
            var tail = 0
            queue[tail++] = i
            visited[i] = true
            while (head < tail) {
                val cur = queue[head++]
                val x = cur % w
                val y = cur / w
                if (x > 0) {
                    val n = cur - 1
                    if (!visited[n] && ((pixels[n] ushr 24) and 0xFF) >= alphaThreshold) {
                        visited[n] = true; queue[tail++] = n
                    }
                }
                if (x + 1 < w) {
                    val n = cur + 1
                    if (!visited[n] && ((pixels[n] ushr 24) and 0xFF) >= alphaThreshold) {
                        visited[n] = true; queue[tail++] = n
                    }
                }
                if (y > 0) {
                    val n = cur - w
                    if (!visited[n] && ((pixels[n] ushr 24) and 0xFF) >= alphaThreshold) {
                        visited[n] = true; queue[tail++] = n
                    }
                }
                if (y + 1 < h) {
                    val n = cur + w
                    if (!visited[n] && ((pixels[n] ushr 24) and 0xFF) >= alphaThreshold) {
                        visited[n] = true; queue[tail++] = n
                    }
                }
            }
        }
        return components
    }
}

internal object PlaceArtG2Gate {
    const val IOU_THRESHOLD = 0.85
    private const val MIN_ICON_DIFF_RATIO = 0.08
    private val NON_INDEPENDENT_NAMES = setOf("auto", "validator", "bot", "system")

    class SilhouetteMask(val words: LongArray) {
        fun iou(other: SilhouetteMask): Double {
            var inter = 0
            var union = 0
            for (i in words.indices) {
                val a = words[i]
                val b = other.words[i]
                inter += java.lang.Long.bitCount(a and b)
                union += java.lang.Long.bitCount(a or b)
            }
            return if (union == 0) 0.0 else inter.toDouble() / union.toDouble()
        }
    }

    fun silhouetteMask32(drawing: PlaceArtDrawing): SilhouetteMask {
        PlaceArtSkikoBootstrap.ensureInitialized()
        val bmp = PlaceArtRasterizer.renderDrawing(
            drawing = drawing,
            state = InkState.INKED,
            sizePx = 32,
            darkTheme = true,
            lod = ArtLod.GLYPH
        )
        val pixels = IntArray(32 * 32)
        bmp.readPixels(pixels)
        val words = LongArray(16)
        for (i in pixels.indices) {
            if (((pixels[i] ushr 24) and 0xFF) >= 128) {
                words[i ushr 6] = words[i ushr 6] or (1L shl (i and 63))
            }
        }
        return SilhouetteMask(words)
    }

    fun buildSiblingGroups(rows: List<ArtRegistryRow>): Pair<Map<String, String>, List<String>> {
        val errors = mutableListOf<String>()
        val byKey = rows.associateBy { it.artKey }
        val links = linkedMapOf<String, String>()
        for (row in rows) {
            val sib = row.siblingOf.trim()
            if (sib.isEmpty()) continue
            if (sib == row.artKey) {
                errors += "${row.artKey}: sibling_of cannot reference itself"
            } else if (sib !in byKey) {
                errors += "${row.artKey}: sibling_of references unknown artKey '$sib'"
            } else {
                links[row.artKey] = sib
            }
        }
        val parent = rows.associate { it.artKey to it.artKey }.toMutableMap()
        fun find(k: String): String {
            var cur = k
            while (parent.getValue(cur) != cur) {
                cur = parent.getValue(cur)
            }
            var node = k
            while (node != cur) {
                val next = parent.getValue(node)
                parent[node] = cur
                node = next
            }
            return cur
        }
        for (origin in links.keys) {
            val seen = mutableSetOf<String>()
            var cur: String? = origin
            while (cur != null && cur in links) {
                if (!seen.add(cur)) {
                    errors += "$origin: cyclic sibling_of chain"
                    break
                }
                val target = links.getValue(cur)
                val r1 = find(cur)
                val r2 = find(target)
                if (r1 != r2) parent[r1] = r2
                cur = target
            }
        }
        val groups = rows.associate { it.artKey to find(it.artKey) }
        return groups to errors
    }

    fun iconVisualDiffRatio(left: PlaceArtDrawing, right: PlaceArtDrawing, darkTheme: Boolean): Double {
        PlaceArtSkikoBootstrap.ensureInitialized()
        val leftBmp = PlaceArtRasterizer.renderDrawing(left, InkState.INKED, 48, darkTheme = darkTheme, lod = ArtLod.ICON)
        val rightBmp = PlaceArtRasterizer.renderDrawing(right, InkState.INKED, 48, darkTheme = darkTheme, lod = ArtLod.ICON)
        val lp = IntArray(48 * 48).also { leftBmp.readPixels(it) }
        val rp = IntArray(48 * 48).also { rightBmp.readPixels(it) }
        var support = 0
        var changed = 0
        for (i in lp.indices) {
            val lpx = lp[i]
            val rpx = rp[i]
            val la = (lpx ushr 24) and 0xFF
            val ra = (rpx ushr 24) and 0xFF
            if (la < 32 && ra < 32) continue
            support++
            val dr = abs(((lpx ushr 16) and 0xFF) - ((rpx ushr 16) and 0xFF))
            val dg = abs(((lpx ushr 8) and 0xFF) - ((rpx ushr 8) and 0xFF))
            val db = abs((lpx and 0xFF) - (rpx and 0xFF))
            val da = abs(la - ra)
            if (max(max(dr, dg), max(db, da)) >= 24) changed++
        }
        return if (support == 0) 0.0 else changed.toDouble() / support.toDouble()
    }

    fun evaluateTarget(
        targetKey: String,
        targetDrawing: PlaceArtDrawing,
        masksByKey: Map<String, SilhouetteMask>,
        drawingsByKey: Map<String, PlaceArtDrawing>,
        siblingGroups: Map<String, String>,
        artworkReviewsByKey: Map<String, ArtworkReviewEvidence>,
        svgHashesByKey: Map<String, String>,
        rendererVersion: String
    ): Triple<Double, String?, Pair<List<G2PairScore>, List<String>>> {
        val targetMask = masksByKey.getValue(targetKey)
        val errors = mutableListOf<String>()
        val flagged = mutableListOf<G2PairScore>()
        var maxIoU = 0.0
        var nearestKey: String? = null

        for ((peerKey, peerMask) in masksByKey) {
            if (peerKey == targetKey) continue
            val iou = targetMask.iou(peerMask)
            if (iou > maxIoU) {
                maxIoU = iou
                nearestKey = peerKey
            }
            if (iou > IOU_THRESHOLD) {
                val sameFamily = siblingGroups[targetKey] != null && siblingGroups[targetKey] == siblingGroups[peerKey]
                if (!sameFamily) {
                    flagged += G2PairScore(targetKey, peerKey, iou, siblings = false, iconDiffDark = null, iconDiffLight = null)
                    errors += "$targetKey: G2 blocked by unreviewed near-duplicate silhouette with $peerKey (32x32 IoU=%.3f > %.2f)".format(
                        iou, IOU_THRESHOLD
                    )
                } else {
                    val peerDrawing = drawingsByKey.getValue(peerKey)
                    val diffDark = iconVisualDiffRatio(targetDrawing, peerDrawing, darkTheme = true)
                    val diffLight = iconVisualDiffRatio(targetDrawing, peerDrawing, darkTheme = false)
                    flagged += G2PairScore(targetKey, peerKey, iou, siblings = true, iconDiffDark = diffDark, iconDiffLight = diffLight)
                    if (diffDark < MIN_ICON_DIFF_RATIO || diffLight < MIN_ICON_DIFF_RATIO) {
                        errors += "$targetKey: G2 sibling pair with $peerKey (IoU=%.3f) lacks distinguishing ICON features at 48dp (diff dark=%.3f light=%.3f < %.2f)".format(
                            iou, diffDark, diffLight, MIN_ICON_DIFF_RATIO
                        )
                    }
                    if (!hasValidSiblingReview(targetKey, peerKey, artworkReviewsByKey, svgHashesByKey, rendererVersion) &&
                        !hasValidSiblingReview(peerKey, targetKey, artworkReviewsByKey, svgHashesByKey, rendererVersion)
                    ) {
                        errors += "$targetKey: G2 sibling pair with $peerKey (IoU=%.3f) requires independent siblingReviews approval".format(iou)
                    }
                }
            }
        }
        return Triple(maxIoU, nearestKey, flagged to errors)
    }

    private fun hasValidSiblingReview(
        ownerKey: String,
        peerKey: String,
        artworkReviewsByKey: Map<String, ArtworkReviewEvidence>,
        svgHashesByKey: Map<String, String>,
        rendererVersion: String
    ): Boolean {
        val ownerReview = artworkReviewsByKey[ownerKey] ?: return false
        val peerAuthor = artworkReviewsByKey[peerKey]?.author?.trim().orEmpty()
        if (ownerReview.author.isBlank() || peerAuthor.isEmpty()) return false
        return ownerReview.g2.siblingReviews.any { sr ->
            sr.peerArtKey == peerKey &&
                sr.ownerSvgSha256 == svgHashesByKey[ownerKey] &&
                sr.peerSvgSha256 == svgHashesByKey[peerKey] &&
                sr.rendererVersion == rendererVersion &&
                sr.approved &&
                sr.distinguishingIconFeature.isNotBlank() &&
                BriefAndFactualReviewValidator.isStrictIsoDate(sr.reviewedOn) &&
                sr.reviewer.trim().isNotEmpty() &&
                sr.reviewer.trim().lowercase() !in NON_INDEPENDENT_NAMES &&
                !sr.reviewer.trim().equals(ownerReview.author.trim(), ignoreCase = true) &&
                (peerAuthor.isEmpty() || !sr.reviewer.trim().equals(peerAuthor, ignoreCase = true))
        }
    }
}

internal object PlaceArtValidator {
    private val json = Json { ignoreUnknownKeys = false }
    private val SHA256_RE = Regex("^[0-9a-f]{64}$")
    private val NON_INDEPENDENT_NAMES = setOf("auto", "validator", "bot", "system")

    fun validate(
        edition: LoadedEdition,
        mode: ValidateMode,
        expectedRendererVersion: String = PlaceArtRendererIdentity.currentVersion()
    ): ValidationReport {
        if (mode is ValidateMode.Shard && mode.shardName == "pilot") {
            return validatePilot(edition.artRoot)
        }

        val errors = mutableListOf<String>()
        val allRows = edition.shards.values.flatMap { it.registryRows }
        val (siblingGroups, siblingErrors) = PlaceArtG2Gate.buildSiblingGroups(allRows)
        errors += siblingErrors

        val targetRowsByShard: Map<String, List<ArtRegistryRow>> = when (mode) {
            is ValidateMode.Shard -> {
                if (mode.shardName == "golden") {
                    edition.shards.mapValues { (_, s) ->
                        s.registryRows.filter { it.artKey in edition.goldenArtKeys }
                    }.filterValues { it.isNotEmpty() }
                } else {
                    val shardData = edition.shards[mode.shardName]
                        ?: return ValidationReport(mode.shardName, 0, 0, 0, 0, 0, listOf("Unknown shard '${mode.shardName}'"))
                    mapOf(mode.shardName to shardData.registryRows)
                }
            }
            ValidateMode.Final -> {
                val regKeys = allRows.map { it.artKey }.toSet()
                val missing = edition.placesByKey.keys - regKeys
                val extra = regKeys - edition.placesByKey.keys
                if (missing.isNotEmpty() || extra.isNotEmpty()) {
                    errors += "Canonical bijection mismatch in --final: missing=${missing.size}, extra=${extra.size}"
                }
                edition.shards.mapValues { (_, s) -> s.registryRows }
            }
        }

        // A verified, fixture-only renderer transition can retain the original review
        // binding without rewriting reviewer records. Release validation stays strict.
        val equivalentFixtureRenderers = FixtureRendererEquivalence.reviewedVersions(
            edition, mode, expectedRendererVersion
        )

        // Load every valid SVG in the entire edition for whole-edition G2 comparison.
        val drawingsByKey = linkedMapOf<String, PlaceArtDrawing>()
        val masksByKey = linkedMapOf<String, PlaceArtG2Gate.SilhouetteMask>()
        val svgHashesByKey = linkedMapOf<String, String>()
        val artworkReviewsByKey = linkedMapOf<String, ArtworkReviewEvidence>()

        for ((shardName, shardData) in edition.shards) {
            for (row in shardData.registryRows) {
                val svgFile = edition.svgFile(shardName, row.artKey)
                if (svgFile.isFile) {
                    runCatching { PlaceArtAuthoring.parse(row.artKey, svgFile.readText(Charsets.UTF_8)) }
                        .onSuccess { drawing ->
                            svgHashesByKey[row.artKey] = sha256Hex(svgFile)
                            drawingsByKey[row.artKey] = drawing
                            masksByKey[row.artKey] = PlaceArtG2Gate.silhouetteMask32(drawing)
                        }
                }
                val artReviewFile = edition.artworkReviewFile(shardName, row.artKey)
                if (artReviewFile.isFile) {
                    runCatching {
                        json.decodeFromString<ArtworkReviewEvidence>(artReviewFile.readText(Charsets.UTF_8))
                    }.onSuccess { artworkReviewsByKey[row.artKey] = it }
                }
            }
        }

        val g1MetricsByKey = linkedMapOf<String, G1Metrics>()
        val flaggedPairs = mutableListOf<G2PairScore>()
        var total = 0
        var reviewed = 0
        var drawn = 0
        var briefed = 0
        var rejected = 0

        for ((shardName, rows) in targetRowsByShard) {
            val shardData = edition.shards.getValue(shardName)
            val briefsByKey = shardData.briefRows.associateBy { it.artKey }

            if (!(mode is ValidateMode.Shard && mode.shardName == "golden")) {
                val shardSvgDir = File(edition.artRoot, "places/$shardName")
                if (shardSvgDir.isDirectory) {
                    val expectedKeys = shardData.registryRows.map { it.artKey }.toSet()
                    shardSvgDir.listFiles { f -> f.isFile && f.extension.equals("svg", ignoreCase = true) }
                        ?.sortedBy { it.name }
                        ?.forEach { svgFile ->
                            if (svgFile.nameWithoutExtension !in expectedKeys) {
                                errors += "$shardName/${svgFile.name}: orphan SVG not declared in registry"
                            }
                        }
                }
            }

            for (row in rows) {
                total++
                when (row.status) {
                    "REVIEWED" -> reviewed++
                    "DRAWN" -> drawn++
                    "BRIEFED" -> briefed++
                    "REJECTED" -> rejected++
                    else -> errors += "${row.artKey}: invalid registry status '${row.status}'"
                }

                val place = edition.placesByKey[row.artKey]
                val brief = briefsByKey[row.artKey]
                if (place == null) {
                    errors += "${row.artKey}: missing canonical place metadata"
                    continue
                }
                if (brief == null) {
                    errors += "${row.artKey}: missing brief row"
                    continue
                }

                val svgFile = edition.svgFile(shardName, row.artKey)
                val shardSvg = edition.shardSvgFile(shardName, row.artKey)
                if (svgFile != shardSvg && shardSvg.isFile) {
                    errors += "${row.artKey}: approved production drawing already exists; remove duplicate shard SVG"
                }
                when (row.status) {
                    "BRIEFED" -> {
                        if (row.sourceHash.isNotEmpty()) errors += "${row.artKey}: BRIEFED row must not have source_hash"
                        if (shardSvg.isFile) errors += "${row.artKey}: BRIEFED row must not have an SVG file (${shardSvg.path})"
                        if (mode == ValidateMode.Final) errors += "${row.artKey}: --final requires REVIEWED, found BRIEFED"
                    }
                    "REJECTED" -> {
                        if (row.sourceHash.isNotEmpty() && (!SHA256_RE.matches(row.sourceHash) || !svgFile.isFile || sha256Hex(svgFile) != row.sourceHash)) {
                            errors += "${row.artKey}: REJECTED source_hash does not match SVG bytes"
                        }
                        if (mode == ValidateMode.Final) errors += "${row.artKey}: --final cannot pass with REJECTED row"
                    }
                    "DRAWN", "REVIEWED" -> {
                        if (mode == ValidateMode.Final && row.status != "REVIEWED") {
                            errors += "${row.artKey}: --final requires REVIEWED, found ${row.status}"
                        }
                        if (!svgFile.isFile) {
                            errors += "${row.artKey}: ${row.status} requires existing SVG (${svgFile.path})"
                            continue
                        }
                        val actualSvgSha = sha256Hex(svgFile)
                        if (!SHA256_RE.matches(row.sourceHash) || actualSvgSha != row.sourceHash) {
                            errors += "${row.artKey}: registry source_hash does not match SVG bytes"
                        }
                        errors += BriefAndFactualReviewValidator.validateReadyBrief(
                            brief, place, edition.canonicalPalette, edition.goldenArtKeys
                        )
                        val factualReviewFile = edition.factualReviewFile(shardName, row.artKey)
                        errors += BriefAndFactualReviewValidator.validateFactualReview(
                            factualReviewFile, place, brief, edition.goldenArtKeys
                        )

                        val (parsedDrawing, g1Result) = PlaceArtG1Gate.evaluate(row.artKey, svgFile, brief, edition.canonicalPalette)
                        errors += g1Result.errors
                        if (g1Result.metrics != null) g1MetricsByKey[row.artKey] = g1Result.metrics

                        var liveG2Passed = true
                        if (parsedDrawing != null && row.artKey in masksByKey) {
                            val (_, _, g2Out) = PlaceArtG2Gate.evaluateTarget(
                                targetKey = row.artKey,
                                targetDrawing = parsedDrawing,
                                masksByKey = masksByKey,
                                drawingsByKey = drawingsByKey,
                                siblingGroups = siblingGroups,
                                artworkReviewsByKey = artworkReviewsByKey,
                                svgHashesByKey = svgHashesByKey,
                                rendererVersion = expectedRendererVersion
                            )
                            flaggedPairs += g2Out.first
                            errors += g2Out.second
                            liveG2Passed = g2Out.second.isEmpty()
                        } else {
                            liveG2Passed = false
                        }

                        if (row.status == "REVIEWED") {
                            errors += validateReviewedEvidence(
                                edition = edition,
                                shardName = shardName,
                                row = row,
                                place = place,
                                brief = brief,
                                actualSvgSha = actualSvgSha,
                                factualReviewFile = factualReviewFile,
                                expectedRendererVersion = if (shardName == "fixtures/01") {
                                    equivalentFixtureRenderers[row.artKey] ?: expectedRendererVersion
                                } else expectedRendererVersion,
                                liveG1Passed = g1Result.passed,
                                liveG2Passed = liveG2Passed
                            )
                        }
                    }
                }
            }
        }

        val modeLabel = when (mode) {
            is ValidateMode.Shard -> "shard:${mode.shardName}"
            ValidateMode.Final -> "final"
        }
        return ValidationReport(
            modeLabel = modeLabel,
            totalTargetRows = total,
            reviewedCount = reviewed,
            drawnCount = drawn,
            briefedCount = briefed,
            rejectedCount = rejected,
            errors = errors.distinct(),
            g1MetricsByKey = g1MetricsByKey,
            flaggedNearDuplicates = flaggedPairs
        )
    }

    private fun validateReviewedEvidence(
        edition: LoadedEdition,
        shardName: String,
        row: ArtRegistryRow,
        place: ArtPlaceRecord,
        brief: ArtBriefRow,
        actualSvgSha: String,
        factualReviewFile: File,
        expectedRendererVersion: String,
        liveG1Passed: Boolean,
        liveG2Passed: Boolean
    ): List<String> {
        val prefix = "${row.artKey}: "
        val errors = mutableListOf<String>()
        val styleFile = edition.styleGuideFile()
        if (!styleFile.isFile) {
            return listOf(prefix + "REVIEWED requires direction file ${styleFile.path}")
        }
        val reviewFile = edition.artworkReviewFile(shardName, row.artKey)
        if (!reviewFile.isFile) {
            return listOf(prefix + "REVIEWED requires bound artwork review JSON (${reviewFile.path})")
        }
        if (!factualReviewFile.isFile) {
            return listOf(prefix + "REVIEWED requires factual review JSON (${factualReviewFile.path})")
        }
        val evidence = try {
            json.decodeFromString<ArtworkReviewEvidence>(reviewFile.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            return listOf(prefix + "invalid artwork review JSON: ${e.message}")
        }

        if (evidence.schemaVersion != 1) errors += prefix + "artwork review schemaVersion must be 1"
        if (evidence.artKey != row.artKey) errors += prefix + "artwork review artKey mismatch"
        if (evidence.svgSha256 != actualSvgSha) errors += prefix + "artwork review svgSha256 mismatch (stale SVG)"
        if (evidence.placeSha256 != place.placeSha256()) errors += prefix + "artwork review placeSha256 mismatch (stale place)"
        if (evidence.briefSha256 != brief.briefSha256()) errors += prefix + "artwork review briefSha256 mismatch (stale brief)"
        if (evidence.directionSha256 != sha256Hex(styleFile)) {
            errors += prefix + "artwork review directionSha256 mismatch (stale STYLE.md)"
        }
        if (evidence.factualReviewSha256 != sha256Hex(factualReviewFile)) {
            errors += prefix + "artwork review factualReviewSha256 mismatch (stale factual review)"
        }
        if (evidence.rendererVersion != expectedRendererVersion) {
            errors += prefix + "artwork review rendererVersion '${evidence.rendererVersion}' does not match active renderer '$expectedRendererVersion'"
        }
        if (evidence.author.isBlank()) errors += prefix + "artwork review requires non-blank author"

        if (!evidence.g1.passed || !evidence.g1.legibleAt24dp || !liveG1Passed) {
            errors += prefix + "G1 evidence must pass and match live G1 evaluation"
        }
        if (!PlaceArtG1Gate.acceptsOccupancy(row.artKey, actualSvgSha, evidence.g1.occupancyRatio)) {
            errors += prefix + "G1 recorded occupancyRatio ${evidence.g1.occupancyRatio} violates the approved occupancy rule"
        }
        if (!BriefAndFactualReviewValidator.isStrictIsoDate(evidence.g1.checkedOn)) {
            errors += prefix + "G1 checkedOn must be an ISO calendar date"
        }

        if (!evidence.g2.passed) {
            errors += prefix + "G2 evidence must record passed=true"
        }
        if (!liveG2Passed) {
            errors += prefix + "G2 validation did not pass live evaluation"
        }

        val g3Reviewer = evidence.g3.reviewer.trim()
        if (!evidence.g3.passed) errors += prefix + "G3 factual inspection must pass"
        if (evidence.g3.inputBinding != evidence.inputBinding()) errors += prefix + "G3 input binding is stale; independent factual inspection required"
        if (g3Reviewer.isEmpty() || g3Reviewer.lowercase() in NON_INDEPENDENT_NAMES ||
            g3Reviewer.equals(evidence.author.trim(), ignoreCase = true)
        ) {
            errors += prefix + "G3 requires an independent reviewer distinct from author"
        }
        if (!BriefAndFactualReviewValidator.isStrictIsoDate(evidence.g3.reviewedOn)) {
            errors += prefix + "G3 reviewedOn must be an ISO calendar date"
        }
        if (evidence.g3.verifiedFeatures.toSet() != brief.mustShowFeatures.toSet() ||
            evidence.g3.verifiedFeatures.size != brief.mustShowFeatures.size
        ) {
            errors += prefix + "G3 verifiedFeatures must match brief must_show_features"
        }

        val factualAuthor = runCatching {
            json.parseToJsonElement(factualReviewFile.readText(Charsets.UTF_8))
                .jsonObject["author"]?.jsonPrimitive?.content?.trim().orEmpty()
        }.getOrDefault("")
        val g4Reviewer = evidence.g4.reviewer.trim()
        if (!evidence.g4.passed) errors += prefix + "G4 recognition test must pass"
        if (g4Reviewer.equals(g3Reviewer, ignoreCase = true)) errors += prefix + "G4 requires a separate reviewer session from G3"
        if (g4Reviewer.isEmpty() || g4Reviewer.lowercase() in NON_INDEPENDENT_NAMES ||
            g4Reviewer.equals(evidence.author.trim(), ignoreCase = true) ||
            (factualAuthor.isNotEmpty() && g4Reviewer.equals(factualAuthor, ignoreCase = true))
        ) {
            errors += prefix + "G4 requires an independent reviewer distinct from artwork and brief authors"
        }
        if (!BriefAndFactualReviewValidator.isStrictIsoDate(evidence.g4.reviewedOn)) {
            errors += prefix + "G4 reviewedOn must be an ISO calendar date"
        }
        val attempts = evidence.g4.attempts
        if (attempts.isEmpty()) {
            errors += prefix + "G4 requires at least one recorded blind recognition attempt"
        } else {
            for ((idx, attempt) in attempts.withIndex()) {
                if (attempt.attemptNumber != idx + 1) {
                    errors += prefix + "G4 attempt numbering broken at index $idx (got ${attempt.attemptNumber})"
                }
                if (attempt.candidates.size != 5 || attempt.candidates.distinct().size != 5) {
                    errors += prefix + "G4 attempt #${attempt.attemptNumber} must record 5 distinct candidates"
                }
                if (attempt.selectedCandidate !in attempt.candidates) {
                    errors += prefix + "G4 attempt #${attempt.attemptNumber} selectedCandidate is not in candidates"
                }
                if (attempt.promptMode !in setOf("NAME", "MOTIF")) {
                    errors += prefix + "G4 attempt #${attempt.attemptNumber} invalid promptMode '${attempt.promptMode}'"
                }
                if (!BriefAndFactualReviewValidator.isStrictIsoDate(attempt.recordedAt)) {
                    errors += prefix + "G4 attempt #${attempt.attemptNumber} invalid recordedAt date"
                }
                if (attempt.reviewer.isBlank() || attempt.reviewer.trim().lowercase() in NON_INDEPENDENT_NAMES ||
                    attempt.reviewer.trim().equals(evidence.author.trim(), ignoreCase = true) ||
                    attempt.testId.isBlank() || attempt.inputBinding.size != 6 || attempt.expectedAnswer !in attempt.candidates ||
                    (!attempt.correct && !SHA256_RE.matches(attempt.iconSha256))
                ) {
                    errors += prefix + "G4 attempt #${attempt.attemptNumber} lacks immutable review context"
                }
                if (attempt.correct != (attempt.selectedCandidate == attempt.expectedAnswer)) {
                    errors += prefix + "G4 attempt #${attempt.attemptNumber} correct flag does not match selectedCandidate"
                }
            }
            if (attempts.map { it.testId }.distinct().size != attempts.size) {
                errors += prefix + "G4 recognition packet reused"
            }
            val finalAttempt = attempts.last()
            if (finalAttempt.inputBinding != evidence.inputBinding() || finalAttempt.testId != evidence.g4.testId ||
                finalAttempt.reviewer != evidence.g4.reviewer || finalAttempt.recordedAt != evidence.g4.reviewedOn
            ) {
                errors += prefix + "G4 final attempt does not match current input binding and reviewer"
            }
            val failures = attempts.dropLast(1).filterNot { it.correct }
            if (failures.isNotEmpty()) {
                val currentIcon = runCatching {
                    val svg = edition.svgFile(shardName, row.artKey)
                    PlaceArtRecognitionEngine.iconFingerprint(PlaceArtAuthoring.parse(row.artKey, svg.readText(Charsets.UTF_8)))
                }.getOrNull()
                if (currentIcon == null || finalAttempt.iconSha256 != currentIcon || failures.any {
                        it.inputBinding.firstOrNull() == finalAttempt.inputBinding.firstOrNull() ||
                            it.iconSha256 == currentIcon || it.reviewer.equals(finalAttempt.reviewer, ignoreCase = true)
                    }
                ) {
                    errors += prefix + "G4 failed attempt requires revised SVG and a fresh independent reviewer"
                }
            }
            val expectedMode = PlaceArtPromptAnswer.promptModeFor(place, brief)
            if (finalAttempt.promptMode != expectedMode) {
                errors += prefix + "G4 final attempt promptMode '${finalAttempt.promptMode}' must be '$expectedMode'"
            }
            val expectedAnswer = PlaceArtPromptAnswer.expectedAnswer(place, brief, finalAttempt.promptMode)
            if (!finalAttempt.correct || finalAttempt.selectedCandidate != expectedAnswer || finalAttempt.expectedAnswer != expectedAnswer) {
                errors += prefix + "G4 final recorded attempt did not pass for expected answer '$expectedAnswer'"
            }
        }
        return errors
    }

    private fun validatePilot(artRoot: File): ValidationReport {
        val pilotRoot = File(artRoot, "pilot")
        if (!pilotRoot.isDirectory) {
            return ValidationReport("shard:pilot", 0, 0, 0, 0, 0, listOf("Pilot directory not found: ${pilotRoot.path}"))
        }
        val svgs = pilotRoot.walkTopDown()
            .filter { it.isFile && it.extension.equals("svg", ignoreCase = true) }
            .sortedBy { it.invariantSeparatorsPath }
            .toList()
        if (svgs.isEmpty()) {
            return ValidationReport("shard:pilot", 0, 0, 0, 0, 0, listOf("No SVG files found under ${pilotRoot.path}"))
        }
        val errors = mutableListOf<String>()
        val metrics = linkedMapOf<String, G1Metrics>()
        val byDir = svgs.groupBy { it.parentFile.relativeTo(pilotRoot).invariantSeparatorsPath }
        for ((dirName, files) in byDir) {
            val masks = linkedMapOf<String, PlaceArtG2Gate.SilhouetteMask>()
            val drawings = linkedMapOf<String, PlaceArtDrawing>()
            for (file in files) {
                val key = "$dirName/${file.nameWithoutExtension}"
                val (drawing, g1) = PlaceArtG1Gate.evaluate(key, file)
                errors += g1.errors
                if (g1.metrics != null) metrics[key] = g1.metrics
                if (drawing != null) {
                    drawings[key] = drawing
                    masks[key] = PlaceArtG2Gate.silhouetteMask32(drawing)
                }
            }
            for ((k1, m1) in masks) {
                for ((k2, m2) in masks) {
                    if (k1 >= k2) continue
                    val iou = m1.iou(m2)
                    if (iou > PlaceArtG2Gate.IOU_THRESHOLD) {
                        errors += "pilot/$k1 vs $k2: G2 near-duplicate within direction (32x32 IoU=%.3f > %.2f)".format(
                            iou, PlaceArtG2Gate.IOU_THRESHOLD
                        )
                    }
                }
            }
        }
        return ValidationReport(
            modeLabel = "shard:pilot",
            totalTargetRows = svgs.size,
            reviewedCount = 0,
            drawnCount = svgs.size,
            briefedCount = 0,
            rejectedCount = 0,
            errors = errors.distinct(),
            g1MetricsByKey = metrics
        )
    }
}

internal object PlaceArtPromptAnswer {
    fun promptModeFor(place: ArtPlaceRecord, brief: ArtBriefRow): String {
        val notesLower = brief.notes.lowercase()
        val isSerialOrAbstract = place.componentCount > 1 ||
            brief.representativeComponent.isNotBlank() ||
            "representative motif" in notesLower ||
            "abstract" in notesLower
        return if (isSerialOrAbstract) "MOTIF" else "NAME"
    }

    fun expectedAnswer(place: ArtPlaceRecord, brief: ArtBriefRow, promptMode: String): String =
        if (promptMode == "MOTIF") {
            brief.signatureFeature.ifBlank { brief.mustShowFeatures.firstOrNull() ?: brief.subject }
        } else {
            place.nameEn.ifBlank { brief.subject }
        }
}
