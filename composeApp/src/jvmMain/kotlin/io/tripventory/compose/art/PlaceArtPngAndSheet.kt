package io.tripventory.compose.art

import androidx.compose.ui.graphics.ImageBitmap
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.art.PlaceArtPackIndex
import io.tripventory.shared.art.PlaceArtAuthoring
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.HexFormat
import javax.imageio.ImageIO
import kotlin.math.max

internal data class ContactSheetItem(
    val key: String,
    val statusLabel: String,
    val drawing: PlaceArtDrawing?,
    val category: CollectibleCategory? = null
)

internal object PlaceArtPngWriter {
    fun toBufferedImage(bitmap: ImageBitmap): BufferedImage {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.readPixels(pixels)
        return BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
            setRGB(0, 0, w, h, pixels, 0, w)
        }
    }

    fun writePng(image: BufferedImage, outFile: File) {
        outFile.parentFile?.mkdirs()
        val tmp = Files.createTempFile(outFile.parentFile.toPath(), ".png-", ".tmp").toFile()
        try {
            val wrote = ImageIO.write(image, "png", tmp)
            check(wrote) { "No PNG ImageIO writer available for ${outFile.path}" }
            Files.move(tmp.toPath(), outFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: UnsupportedOperationException) {
            Files.move(tmp.toPath(), outFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    fun blendPixel(dst: BufferedImage, x: Int, y: Int, srcArgb: Int) {
        if (x !in 0 until dst.width || y !in 0 until dst.height) return
        val sa = (srcArgb ushr 24) and 0xFF
        if (sa == 0) return
        if (sa == 255) {
            dst.setRGB(x, y, srcArgb)
            return
        }
        val bg = dst.getRGB(x, y)
        val inv = 255 - sa
        val r = (((srcArgb ushr 16) and 0xFF) * sa + ((bg ushr 16) and 0xFF) * inv + 127) / 255
        val g = (((srcArgb ushr 8) and 0xFF) * sa + ((bg ushr 8) and 0xFF) * inv + 127) / 255
        val b = ((srcArgb and 0xFF) * sa + (bg and 0xFF) * inv + 127) / 255
        dst.setRGB(x, y, (0xFF shl 24) or (r shl 16) or (g shl 8) or b)
    }

    fun drawImageBlended(dst: BufferedImage, src: BufferedImage, dstX: Int, dstY: Int) {
        for (sy in 0 until src.height) {
            for (sx in 0 until src.width) {
                blendPixel(dst, dstX + sx, dstY + sy, src.getRGB(sx, sy))
            }
        }
    }

    fun fillRect(img: BufferedImage, x: Int, y: Int, w: Int, h: Int, argb: Int) {
        val x0 = x.coerceIn(0, img.width)
        val y0 = y.coerceIn(0, img.height)
        val x1 = (x + w).coerceIn(0, img.width)
        val y1 = (y + h).coerceIn(0, img.height)
        for (py in y0 until y1) {
            for (px in x0 until x1) {
                img.setRGB(px, py, argb)
            }
        }
    }

    fun drawRectBorder(img: BufferedImage, x: Int, y: Int, w: Int, h: Int, argb: Int) {
        if (w <= 0 || h <= 0) return
        for (px in x until x + w) {
            if (px in 0 until img.width) {
                if (y in 0 until img.height) img.setRGB(px, y, argb)
                if (y + h - 1 in 0 until img.height) img.setRGB(px, y + h - 1, argb)
            }
        }
        for (py in y until y + h) {
            if (py in 0 until img.height) {
                if (x in 0 until img.width) img.setRGB(x, py, argb)
                if (x + w - 1 in 0 until img.width) img.setRGB(x + w - 1, py, argb)
            }
        }
    }
}

internal object PlaceArtContactSheetGenerator {
    private data class SheetColumn(
        val label: String,
        val lod: ArtLod,
        val sizePx: Int,
        val state: InkState,
        val darkTheme: Boolean
    ) {
        val boxSizePx: Int get() = sizePx + 8
    }

    private val COLUMNS = listOf(
        SheetColumn("24 G D", ArtLod.GLYPH, 24, InkState.GHOST, true),
        SheetColumn("24 G L", ArtLod.GLYPH, 24, InkState.GHOST, false),
        SheetColumn("24 I D", ArtLod.GLYPH, 24, InkState.INKED, true),
        SheetColumn("24 I L", ArtLod.GLYPH, 24, InkState.INKED, false),
        SheetColumn("48 G D", ArtLod.ICON, 48, InkState.GHOST, true),
        SheetColumn("48 G L", ArtLod.ICON, 48, InkState.GHOST, false),
        SheetColumn("48 I D", ArtLod.ICON, 48, InkState.INKED, true),
        SheetColumn("48 I L", ArtLod.ICON, 48, InkState.INKED, false),
        SheetColumn("128 G D", ArtLod.PLATE, 128, InkState.GHOST, true),
        SheetColumn("128 G L", ArtLod.PLATE, 128, InkState.GHOST, false),
        SheetColumn("128 I D", ArtLod.PLATE, 128, InkState.INKED, true),
        SheetColumn("128 I L", ArtLod.PLATE, 128, InkState.INKED, false)
    )

    private const val SHEET_BG = 0xFF11161D.toInt()
    private const val HEADER_BG = 0xFF18202B.toInt()
    private const val DARK_TILE_BG = 0xFF1C2128.toInt()
    private const val LIGHT_TILE_BG = 0xFFF7F4EC.toInt()
    private const val BORDER_DARK = 0xFF334155.toInt()
    private const val BORDER_LIGHT = 0xFFCBD5E1.toInt()
    private const val TEXT_PRIMARY = 0xFFF0EDE6.toInt()
    private const val TEXT_MUTED = 0xFF94A3B8.toInt()

    private const val PADDING = 12
    private const val COL_GAP = 8
    private const val ROW_GAP = 8
    private const val LABEL_WIDTH = 240
    private const val BANNER_HEIGHT = 44
    private const val ROW_HEIGHT = 140

    fun collectItems(edition: LoadedEdition, shardArg: String): Pair<String, List<ContactSheetItem>> {
        if (shardArg == "pilot") {
            val pilotDir = File(edition.artRoot, "pilot")
            require(pilotDir.isDirectory) { "Pilot directory not found: ${pilotDir.path}" }
            val items = pilotDir.walkTopDown()
                .filter { it.isFile && it.extension.equals("svg", ignoreCase = true) }
                .sortedBy { it.invariantSeparatorsPath }
                .map { svg ->
                    val rel = svg.relativeTo(pilotDir).invariantSeparatorsPath.removeSuffix(".svg")
                    val drawing = PlaceArtAuthoring.parse(rel, svg.readText(Charsets.UTF_8))
                    ContactSheetItem(key = rel, statusLabel = "PILOT", drawing = drawing)
                }
                .toList()
            require(items.isNotEmpty()) { "No pilot SVG files found under ${pilotDir.path}" }
            return "pilot" to items
        }

        val rowsByShard: List<Pair<String, ArtRegistryRow>> = if (shardArg == "golden") {
            edition.shards.entries.flatMap { (shardName, shardData) ->
                shardData.registryRows
                    .filter { it.artKey in edition.goldenArtKeys }
                    .map { shardName to it }
            }
        } else {
            val shardData = edition.shards[shardArg]
                ?: throw IllegalArgumentException("Unknown shard '$shardArg'")
            shardData.registryRows.map { shardArg to it }
        }

        val items = rowsByShard.map { (shardName, row) ->
            val svgFile = edition.svgFile(shardName, row.artKey)
            val drawing = if (svgFile.isFile) {
                PlaceArtAuthoring.parse(row.artKey, svgFile.readText(Charsets.UTF_8))
            } else {
                null
            }
            val category = edition.placesByKey[row.artKey]?.category?.let { CollectibleCategory.fromPlaceCode(it) }
            ContactSheetItem(
                key = row.artKey,
                statusLabel = when {
                    edition.approvedSvgFile(row.artKey) != null -> "OWNER APPROVED / ${row.status}"
                    row.siblingOf.isNotEmpty() -> "${row.status} (${row.siblingOf})"
                    else -> row.status
                },
                drawing = drawing,
                category = category
            )
        }
        return shardArg to items
    }

    /** SHA-256 of each complete row, in scanline RGBA byte order, without PNG encoding.
     * Keep the layout contract synchronized with scripts/fixture_sheet_rows.py. */
    fun rowHashes(sheet: File, keys: List<String>): Map<String, String> {
        val image = requireNotNull(ImageIO.read(sheet))
        require(keys.distinct().size == keys.size)
        require(image.height == PADDING * 2 + BANNER_HEIGHT + max(1, keys.size) * (ROW_HEIGHT + ROW_GAP))
        return keys.mapIndexed { index, key ->
            val startY = PADDING + BANNER_HEIGHT + index * (ROW_HEIGHT + ROW_GAP)
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = ByteArray(image.width * 4)
            for (y in startY until startY + ROW_HEIGHT) {
                for (x in 0 until image.width) {
                    val argb = image.getRGB(x, y)
                    val offset = x * 4
                    bytes[offset] = (argb ushr 16).toByte()
                    bytes[offset + 1] = (argb ushr 8).toByte()
                    bytes[offset + 2] = argb.toByte()
                    bytes[offset + 3] = (argb ushr 24).toByte()
                }
                digest.update(bytes)
            }
            key to HexFormat.of().formatHex(digest.digest())
        }.toMap()
    }

    fun generateProduction(source: PlaceArtByteSource, outFile: File) {
        val index = PlaceArtPackIndex.decode(
            requireNotNull(source.readBytesSyncOrNull(PlaceArtPackIndex.INDEX_FILE_NAME)) {
                "Missing production artwork index"
            }
        )
        val store = PlaceArtStore(source)
        val items = index.artKeys().map { key ->
            ContactSheetItem(key, "PRODUCTION", requireNotNull(store.getSyncOrNull(key)) {
                "Missing production drawing for $key"
            })
        }
        require(items.isNotEmpty()) { "Production artwork pack is empty" }
        // Bound canvas memory and keep every row legible at catalogue scale.
        val pages = items.chunked(40)
        pages.forEachIndexed { index, page ->
            val file = if (index == 0) outFile else {
                val suffix = (index + 1).toString().padStart(2, '0')
                File(outFile.parentFile, "${outFile.nameWithoutExtension}-$suffix.png")
            }
            generate("production ${index + 1}/${pages.size}", page, file, includeMapGlyph = true)
        }
    }

    fun generate(
        title: String,
        items: List<ContactSheetItem>,
        outFile: File,
        includeMapGlyph: Boolean = false
    ) {
        PlaceArtSkikoBootstrap.ensureInitialized()
        val columns = if (includeMapGlyph) {
            COLUMNS.take(4) + COLUMNS.take(4).map { it.copy(label = "36" + it.label.drop(2), sizePx = 36) } +
                COLUMNS.drop(4)
        } else {
            COLUMNS
        }
        val colsWidth = columns.sumOf { max(it.boxSizePx, 52) } + (columns.size - 1) * COL_GAP
        val totalWidth = PADDING * 2 + LABEL_WIDTH + COL_GAP + colsWidth
        val totalHeight = PADDING * 2 + BANNER_HEIGHT + max(1, items.size) * (ROW_HEIGHT + ROW_GAP)

        val canvas = BufferedImage(totalWidth, totalHeight, BufferedImage.TYPE_INT_ARGB)
        PlaceArtPngWriter.fillRect(canvas, 0, 0, totalWidth, totalHeight, SHEET_BG)
        PlaceArtPngWriter.fillRect(canvas, 0, 0, totalWidth, BANNER_HEIGHT + PADDING, HEADER_BG)

        PixelFont5x7.drawText(
            canvas,
            PADDING,
            PADDING + 2,
            "TRIPVENTORY PLACE-ART SHEET | $title | ${items.size} PLACES",
            TEXT_PRIMARY,
            scale = 1
        )

        var colX = PADDING + LABEL_WIDTH + COL_GAP
        val colPositions = IntArray(columns.size)
        val colWidths = IntArray(columns.size)
        for (c in columns.indices) {
            val col = columns[c]
            val cw = max(col.boxSizePx, 52)
            colPositions[c] = colX
            colWidths[c] = cw
            PixelFont5x7.drawText(canvas, colX + 2, PADDING + 22, col.label, TEXT_MUTED, scale = 1)
            colX += cw + COL_GAP
        }

        var rowY = PADDING + BANNER_HEIGHT
        for (item in items) {
            PlaceArtPngWriter.fillRect(canvas, PADDING, rowY, totalWidth - PADDING * 2, ROW_HEIGHT, HEADER_BG)
            PlaceArtPngWriter.drawRectBorder(canvas, PADDING, rowY, totalWidth - PADDING * 2, ROW_HEIGHT, BORDER_DARK)

            PixelFont5x7.drawText(canvas, PADDING + 10, rowY + 46, item.key.take(36), TEXT_PRIMARY, scale = 1)
            PixelFont5x7.drawText(canvas, PADDING + 10, rowY + 62, item.statusLabel.take(36), TEXT_MUTED, scale = 1)

            for (c in columns.indices) {
                val col = columns[c]
                val cellX = colPositions[c] + (colWidths[c] - col.boxSizePx) / 2
                val cellY = rowY + (ROW_HEIGHT - col.boxSizePx) / 2
                val tileBg = if (col.darkTheme) DARK_TILE_BG else LIGHT_TILE_BG
                val border = if (col.darkTheme) BORDER_DARK else BORDER_LIGHT
                PlaceArtPngWriter.fillRect(canvas, cellX, cellY, col.boxSizePx, col.boxSizePx, tileBg)
                PlaceArtPngWriter.drawRectBorder(canvas, cellX, cellY, col.boxSizePx, col.boxSizePx, border)

                val bmp = PlaceArtRasterizer.renderDrawing(
                    drawing = item.drawing,
                    state = col.state,
                    sizePx = col.sizePx,
                    darkTheme = col.darkTheme,
                    lod = col.lod,
                    category = item.category
                )
                val rendered = PlaceArtPngWriter.toBufferedImage(bmp)
                PlaceArtPngWriter.drawImageBlended(canvas, rendered, cellX + 4, cellY + 4)
            }
            rowY += ROW_HEIGHT + ROW_GAP
        }

        PlaceArtPngWriter.writePng(canvas, outFile)
    }
}

/** Deterministic 5x7 ASCII bitmap font with zero OS/runtime font dependencies. */
internal object PixelFont5x7 {
    private val GLYPHS: Map<Char, IntArray> = mapOf(
        ' ' to intArrayOf(0, 0, 0, 0, 0, 0, 0),
        '-' to intArrayOf(0, 0, 0, 0b11111, 0, 0, 0),
        '_' to intArrayOf(0, 0, 0, 0, 0, 0, 0b11111),
        '.' to intArrayOf(0, 0, 0, 0, 0, 0b01100, 0b01100),
        ',' to intArrayOf(0, 0, 0, 0, 0b00100, 0b00100, 0b01000),
        ':' to intArrayOf(0, 0b01100, 0b01100, 0, 0b01100, 0b01100, 0),
        '/' to intArrayOf(0b00001, 0b00010, 0b00100, 0b00100, 0b01000, 0b10000, 0),
        '|' to intArrayOf(0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100),
        '(' to intArrayOf(0b00010, 0b00100, 0b01000, 0b01000, 0b01000, 0b00100, 0b00010),
        ')' to intArrayOf(0b01000, 0b00100, 0b00010, 0b00010, 0b00010, 0b00100, 0b01000),
        '+' to intArrayOf(0, 0b00100, 0b00100, 0b11111, 0b00100, 0b00100, 0),
        '0' to intArrayOf(0b01110, 0b10001, 0b10011, 0b10101, 0b11001, 0b10001, 0b01110),
        '1' to intArrayOf(0b00100, 0b01100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110),
        '2' to intArrayOf(0b01110, 0b10001, 0b00001, 0b00010, 0b00100, 0b01000, 0b11111),
        '3' to intArrayOf(0b11110, 0b00001, 0b00001, 0b01110, 0b00001, 0b00001, 0b11110),
        '4' to intArrayOf(0b00010, 0b00110, 0b01010, 0b10010, 0b11111, 0b00010, 0b00010),
        '5' to intArrayOf(0b11111, 0b10000, 0b11110, 0b00001, 0b00001, 0b10001, 0b01110),
        '6' to intArrayOf(0b00110, 0b01000, 0b10000, 0b11110, 0b10001, 0b10001, 0b01110),
        '7' to intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b01000, 0b01000),
        '8' to intArrayOf(0b01110, 0b10001, 0b10001, 0b01110, 0b10001, 0b10001, 0b01110),
        '9' to intArrayOf(0b01110, 0b10001, 0b10001, 0b01111, 0b00001, 0b00010, 0b01100),
        'A' to intArrayOf(0b01110, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001),
        'B' to intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10001, 0b10001, 0b11110),
        'C' to intArrayOf(0b01110, 0b10001, 0b10000, 0b10000, 0b10000, 0b10001, 0b01110),
        'D' to intArrayOf(0b11100, 0b10010, 0b10001, 0b10001, 0b10001, 0b10010, 0b11100),
        'E' to intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b11111),
        'F' to intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b10000),
        'G' to intArrayOf(0b01110, 0b10001, 0b10000, 0b10111, 0b10001, 0b10001, 0b01110),
        'H' to intArrayOf(0b10001, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001),
        'I' to intArrayOf(0b01110, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110),
        'J' to intArrayOf(0b00111, 0b00010, 0b00010, 0b00010, 0b10010, 0b10010, 0b01100),
        'K' to intArrayOf(0b10001, 0b10010, 0b10100, 0b11000, 0b10100, 0b10010, 0b10001),
        'L' to intArrayOf(0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b11111),
        'M' to intArrayOf(0b10001, 0b11011, 0b10101, 0b10101, 0b10001, 0b10001, 0b10001),
        'N' to intArrayOf(0b10001, 0b11001, 0b10101, 0b10011, 0b10001, 0b10001, 0b10001),
        'O' to intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110),
        'P' to intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10000, 0b10000, 0b10000),
        'Q' to intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10101, 0b10010, 0b01101),
        'R' to intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10100, 0b10010, 0b10001),
        'S' to intArrayOf(0b01111, 0b10000, 0b10000, 0b01110, 0b00001, 0b00001, 0b11110),
        'T' to intArrayOf(0b11111, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100),
        'U' to intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110),
        'V' to intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01010, 0b00100),
        'W' to intArrayOf(0b10001, 0b10001, 0b10001, 0b10101, 0b10101, 0b11011, 0b10001),
        'X' to intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b01010, 0b10001, 0b10001),
        'Y' to intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b00100, 0b00100, 0b00100),
        'Z' to intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b10000, 0b11111)
    )

    private val FALLBACK = intArrayOf(0b01110, 0b10001, 0b00010, 0b00100, 0b00100, 0, 0b00100)

    fun drawText(img: BufferedImage, x: Int, y: Int, text: String, argb: Int, scale: Int = 1) {
        var cx = x
        val upper = text.uppercase()
        for (ch in upper) {
            val rows = GLYPHS[ch] ?: FALLBACK
            for (ry in 0 until 7) {
                val bits = rows[ry]
                for (rx in 0 until 5) {
                    if ((bits and (1 shl (4 - rx))) != 0) {
                        PlaceArtPngWriter.fillRect(img, cx + rx * scale, y + ry * scale, scale, scale, argb)
                    }
                }
            }
            cx += 6 * scale
        }
    }
}
