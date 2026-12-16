package io.tripventory.shared.art

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Layer order pinned by docs/architecture/EXPLORE_ARCHITECTURE.md#asset-format. */
enum class PlaceArtLayerId(val id: String, val wireId: Int) {
    BACKDROP("backdrop", 0),
    SUBJECT("subject", 1),
    DETAIL("detail", 2),
    ACCENT("accent", 3);

    companion object {
        fun fromId(id: String): PlaceArtLayerId? = entries.firstOrNull { it.id == id }
        fun fromWireId(wireId: Int): PlaceArtLayerId? = entries.firstOrNull { it.wireId == wireId }
    }
}

/** Named colour tokens allowed in place-art SVGs; raw colours are forbidden. */
enum class PlaceArtToken(val className: String, val wireId: Int) {
    INK("t-ink", 1),
    SHADE("t-shade", 2),
    MID("t-mid", 3),
    LIGHT("t-light", 4),
    PAPER("t-paper", 5),
    ACCENT_1("t-a1", 6),
    ACCENT_2("t-a2", 7);

    companion object {
        fun fromClassName(name: String): PlaceArtToken? = entries.firstOrNull { it.className == name }
        fun fromWireId(wireId: Int): PlaceArtToken? = entries.firstOrNull { it.wireId == wireId }
    }
}

/** Allowed stroke widths in the place-art subset (1.5 / 2 / 3 units on the 96x96 viewBox). */
enum class PlaceArtStrokeWidth(val units: Float, val wireId: Int) {
    THIN(1.5f, 1),
    MEDIUM(2f, 2),
    BOLD(3f, 3);

    companion object {
        fun fromAttribute(raw: String): PlaceArtStrokeWidth? = when (raw.trim().toDoubleOrNull()) {
            1.5 -> THIN
            2.0 -> MEDIUM
            3.0 -> BOLD
            else -> null
        }

        fun fromWireId(wireId: Int): PlaceArtStrokeWidth? = entries.firstOrNull { it.wireId == wireId }
    }
}

enum class PlaceArtFillRule(val wireId: Int) {
    NON_ZERO(0),
    EVEN_ODD(1);

    companion object {
        fun fromWireId(wireId: Int): PlaceArtFillRule = if (wireId == 1) EVEN_ODD else NON_ZERO
    }
}

enum class PlaceArtLineCap(val wireId: Int) {
    ROUND(0),
    BUTT(1),
    SQUARE(2);

    companion object {
        fun fromWireId(wireId: Int): PlaceArtLineCap = entries.firstOrNull { it.wireId == wireId } ?: ROUND
    }
}

enum class PlaceArtLineJoin(val wireId: Int) {
    ROUND(0),
    MITER(1),
    BEVEL(2);

    companion object {
        fun fromWireId(wireId: Int): PlaceArtLineJoin = entries.firstOrNull { it.wireId == wireId } ?: ROUND
    }
}

/**
 * Fixed 12-hue atlas palette for place-art accent tokens (`t-a1`, `t-a2`).
 * Each place declares up to two hues from this palette.
 */
enum class PlaceArtAccentHue(val key: String, val wireId: Int, val lightArgb: Long, val darkArgb: Long) {
    TERRACOTTA("terracotta", 0, 0xFFC85A3EL, 0xFFE37D61L),
    OCHRE("ochre", 1, 0xFFC98A2CL, 0xFFE3AA4EL),
    GOLD("gold", 2, 0xFFD4A72CL, 0xFFEDC65AL),
    OLIVE("olive", 3, 0xFF6B8A3EL, 0xFF8FB05EL),
    PINE("pine", 4, 0xFF2F6F58L, 0xFF4F9A7EL),
    TEAL("teal", 5, 0xFF287D8CL, 0xFF4AA5B5L),
    COBALT("cobalt", 6, 0xFF2E63A6L, 0xFF5A8FD1L),
    INDIGO("indigo", 7, 0xFF4A4E99L, 0xFF7B80D1L),
    PLUM("plum", 8, 0xFF84467CL, 0xFFB06DA8L),
    CRIMSON("crimson", 9, 0xFFB83A4BL, 0xFFDE6273L),
    SAND("sand", 10, 0xFFBFA17AL, 0xFFD9BE9AL),
    SLATE("slate", 11, 0xFF5D6D7EL, 0xFF8699ACL),
    AMBER("amber", 12, 0xFFD4881CL, 0xFFF0AD42L),
    FOREST("forest", 13, 0xFF286648L, 0xFF49936EL),
    COPPER("copper", 14, 0xFFB8653BL, 0xFFDA885EL),
    ICE("ice", 15, 0xFF7CA6C4L, 0xFFA8D0EBL),
    UMBER("umber", 16, 0xFF69503EL, 0xFF89715BL),
    BRICK("brick", 17, 0xFF934D3BL, 0xFFC17A60L);

    companion object {
        val CANONICAL_ATLAS_KEYS: Set<String> = setOf(
            "ochre", "terracotta", "crimson", "amber",
            "olive", "forest", "teal", "cobalt",
            "slate", "plum", "copper", "ice"
        )

        fun fromKey(key: String): PlaceArtAccentHue? = entries.firstOrNull { it.key == key.trim().lowercase() }
        fun fromWireId(wireId: Int): PlaceArtAccentHue = entries.firstOrNull { it.wireId == wireId } ?: TERRACOTTA
    }
}

/** Canonical absolute path commands on the 0..96 coordinate grid. */
sealed interface PlaceArtCommand {
    data class MoveTo(val x: Float, val y: Float) : PlaceArtCommand
    data class LineTo(val x: Float, val y: Float) : PlaceArtCommand
    data class QuadTo(val cx: Float, val cy: Float, val x: Float, val y: Float) : PlaceArtCommand
    data class CubicTo(val c1x: Float, val c1y: Float, val c2x: Float, val c2y: Float, val x: Float, val y: Float) : PlaceArtCommand
    data object Close : PlaceArtCommand
}

data class PlaceArtShape(
    val fill: PlaceArtToken?,
    val stroke: PlaceArtToken?,
    val strokeWidth: PlaceArtStrokeWidth?,
    val fillRule: PlaceArtFillRule = PlaceArtFillRule.NON_ZERO,
    val lineCap: PlaceArtLineCap = PlaceArtLineCap.ROUND,
    val lineJoin: PlaceArtLineJoin = PlaceArtLineJoin.ROUND,
    val commands: List<PlaceArtCommand>
)

data class PlaceArtLayer(
    val id: PlaceArtLayerId,
    val shapes: List<PlaceArtShape>
)

data class PlaceArtDrawing(
    val artKey: String,
    val accent1: PlaceArtAccentHue = PlaceArtAccentHue.TERRACOTTA,
    val accent2: PlaceArtAccentHue = PlaceArtAccentHue.COBALT,
    val layers: List<PlaceArtLayer>
) {
    fun layer(id: PlaceArtLayerId): PlaceArtLayer? = layers.firstOrNull { it.id == id }
    val pathCount: Int get() = layers.sumOf { it.shapes.size }
    val commandCount: Int get() = layers.sumOf { layer -> layer.shapes.sumOf { it.commands.size } }
}

data class PlaceArtBudget(
    val maxSourceBytes: Int = 6 * 1024,
    val maxPaths: Int = 60,
    val maxCommands: Int = 1_200
)

class PlaceArtParseException(message: String) : IllegalArgumentException(message)

/**
 * Strict parser for the Tripventory place-art SVG subset (`EXPLORE_ARCHITECTURE.md#asset-format`).
 * Rejects any element, attribute, raw colour, external reference, or budget violation with a precise message.
 */
object PlaceArtSvgSubset {
    const val VIEWBOX_SIZE: Float = 96f
    private const val EXPECTED_VIEWBOX = "0 0 96 96"

    private val allowedRootAttrs = setOf("xmlns", "viewBox", "width", "height", "data-accents")
    private val allowedGroupAttrs = setOf("id")
    private val allowedStyleAttrs = setOf("class", "fill", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin", "fill-rule")
    private val allowedShapeAttrs = mapOf(
        "path" to (allowedStyleAttrs + "d"),
        "rect" to (allowedStyleAttrs + setOf("x", "y", "width", "height", "rx", "ry")),
        "circle" to (allowedStyleAttrs + setOf("cx", "cy", "r")),
        "ellipse" to (allowedStyleAttrs + setOf("cx", "cy", "rx", "ry")),
        "line" to (allowedStyleAttrs + setOf("x1", "y1", "x2", "y2")),
        "polyline" to (allowedStyleAttrs + "points"),
        "polygon" to (allowedStyleAttrs + "points")
    )
    private val forbiddenSubstrings = listOf("<!DOCTYPE", "<!ENTITY", "<![CDATA[", "javascript:", "url(", "http://", "https://", "data:")

    fun parse(artKey: String, svgSource: String, budget: PlaceArtBudget = PlaceArtBudget()): PlaceArtDrawing {
        val cleanKey = artKey.trim()
        if (cleanKey.isEmpty()) fail("artKey must not be blank")
        val byteSize = svgSource.encodeToByteArray().size
        if (byteSize > budget.maxSourceBytes) {
            fail("SVG source for '$cleanKey' is $byteSize bytes, exceeding limit of ${budget.maxSourceBytes} bytes")
        }
        checkForbiddenConstructs(cleanKey, svgSource)

        val reader = XmlScanner(svgSource)
        reader.skipProlog()
        val root = reader.readStartTag() ?: fail("SVG '$cleanKey' is empty or missing root <svg> element")
        if (root.name != "svg") fail("Expected root <svg> element in '$cleanKey', found <${root.name}>")
        if (root.selfClosing) fail("Root <svg> in '$cleanKey' must not be empty")

        for (attrName in root.attributes.keys) {
            if (attrName !in allowedRootAttrs) {
                fail("Disallowed attribute '$attrName' on <svg> in '$cleanKey'")
            }
        }
        val viewBox = root.attributes["viewBox"]?.trim()?.replace(Regex("\\s+"), " ")
        if (viewBox != EXPECTED_VIEWBOX) {
            fail("Root <svg> in '$cleanKey' must declare viewBox=\"$EXPECTED_VIEWBOX\", found '${root.attributes["viewBox"] ?: "<missing>"}'")
        }
        root.attributes["xmlns"]?.let { ns ->
            if (ns != "http://www.w3.org/2000/svg") {
                fail("Unexpected xmlns '$ns' on <svg> in '$cleanKey'")
            }
        }
        val (accent1, accent2) = parseAccents(cleanKey, root.attributes["data-accents"])

        val layers = mutableListOf<PlaceArtLayer>()
        var lastLayerOrdinal = -1
        var totalPaths = 0
        var totalCommands = 0

        while (true) {
            reader.skipWhitespaceAndComments()
            if (reader.peekEndTag("svg")) {
                reader.readEndTag("svg")
                break
            }
            val groupTag = reader.readStartTag()
                ?: fail("Unexpected end of file inside <svg> in '$cleanKey'")
            if (groupTag.name != "g") {
                fail("Direct children of <svg> in '$cleanKey' must be <g> layers, found <${groupTag.name}>")
            }
            for (attrName in groupTag.attributes.keys) {
                if (attrName !in allowedGroupAttrs) {
                    fail("Disallowed attribute '$attrName' on <g> in '$cleanKey'")
                }
            }
            val idRaw = groupTag.attributes["id"] ?: fail("Missing required id attribute on <g> in '$cleanKey'")
            val layerId = PlaceArtLayerId.fromId(idRaw)
                ?: fail("Invalid layer id '$idRaw' in '$cleanKey'; allowed: backdrop, subject, detail, accent")
            if (layerId.ordinal <= lastLayerOrdinal) {
                fail("Layer '${layerId.id}' in '$cleanKey' is duplicated or out of order (required order: backdrop, subject, detail, accent)")
            }
            lastLayerOrdinal = layerId.ordinal

            val shapes = mutableListOf<PlaceArtShape>()
            if (!groupTag.selfClosing) {
                while (true) {
                    reader.skipWhitespaceAndComments()
                    if (reader.peekEndTag("g")) {
                        reader.readEndTag("g")
                        break
                    }
                    val shapeTag = reader.readStartTag()
                        ?: fail("Unclosed <g id=\"${layerId.id}\"> in '$cleanKey'")
                    val shape = parseShape(cleanKey, layerId, shapeTag, reader)
                    totalPaths++
                    if (totalPaths > budget.maxPaths) {
                        fail("SVG '$cleanKey' exceeds path budget ($totalPaths > ${budget.maxPaths})")
                    }
                    totalCommands += shape.commands.size
                    if (totalCommands > budget.maxCommands) {
                        fail("SVG '$cleanKey' exceeds command budget ($totalCommands > ${budget.maxCommands})")
                    }
                    shapes += shape
                }
            }
            if (shapes.isNotEmpty()) {
                layers += PlaceArtLayer(layerId, shapes)
            }
        }

        reader.skipWhitespaceAndComments()
        if (!reader.isEof()) {
            fail("Unexpected trailing content after </svg> in '$cleanKey'")
        }
        val subjectLayer = layers.firstOrNull { it.id == PlaceArtLayerId.SUBJECT }
        if (subjectLayer == null || subjectLayer.shapes.isEmpty()) {
            fail("SVG '$cleanKey' must contain a non-empty <g id=\"subject\"> layer")
        }
        return PlaceArtDrawing(cleanKey, accent1, accent2, layers)
    }

    private fun checkForbiddenConstructs(artKey: String, source: String) {
        // Strip the standard SVG namespace declaration before scanning for http:// references.
        val scrubbed = source.replace("xmlns=\"http://www.w3.org/2000/svg\"", "")
            .replace("xmlns='http://www.w3.org/2000/svg'", "")
        for (token in forbiddenSubstrings) {
            if (scrubbed.contains(token, ignoreCase = true)) {
                fail("Forbidden construct '$token' in '$artKey'")
            }
        }
    }

    private fun parseAccents(artKey: String, raw: String?): Pair<PlaceArtAccentHue, PlaceArtAccentHue> {
        if (raw.isNullOrBlank()) return PlaceArtAccentHue.TERRACOTTA to PlaceArtAccentHue.COBALT
        val parts = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > 2) {
            fail("data-accents in '$artKey' must list 1 or 2 atlas hues, found '$raw'")
        }
        val first = PlaceArtAccentHue.fromKey(parts[0])
            ?: fail("Unknown accent hue '${parts[0]}' in '$artKey'")
        val second = if (parts.size == 2) {
            PlaceArtAccentHue.fromKey(parts[1]) ?: fail("Unknown accent hue '${parts[1]}' in '$artKey'")
        } else {
            first
        }
        return first to second
    }

    private fun parseShape(artKey: String, layerId: PlaceArtLayerId, tag: XmlTag, reader: XmlScanner): PlaceArtShape {
        val allowed = allowedShapeAttrs[tag.name]
            ?: fail("Disallowed element <${tag.name}> inside <g id=\"${layerId.id}\"> in '$artKey'")
        for (attrName in tag.attributes.keys) {
            if (attrName !in allowed) {
                fail("Disallowed attribute '$attrName' on <${tag.name}> in '$artKey'")
            }
        }
        if (!tag.selfClosing) {
            reader.skipWhitespaceAndComments()
            if (!reader.peekEndTag(tag.name)) {
                fail("Shape <${tag.name}> in '$artKey' must not have child content")
            }
            reader.readEndTag(tag.name)
        }

        val (fillToken, strokeToken, strokeWidth) = parsePaint(artKey, tag)
        val fillRule = when (val raw = tag.attributes["fill-rule"]?.trim()) {
            null, "nonzero" -> PlaceArtFillRule.NON_ZERO
            "evenodd" -> PlaceArtFillRule.EVEN_ODD
            else -> fail("Invalid fill-rule '$raw' on <${tag.name}> in '$artKey'")
        }
        val lineCap = when (val raw = tag.attributes["stroke-linecap"]?.trim()) {
            null, "round" -> PlaceArtLineCap.ROUND
            "butt" -> PlaceArtLineCap.BUTT
            "square" -> PlaceArtLineCap.SQUARE
            else -> fail("Invalid stroke-linecap '$raw' on <${tag.name}> in '$artKey'")
        }
        val lineJoin = when (val raw = tag.attributes["stroke-linejoin"]?.trim()) {
            null, "round" -> PlaceArtLineJoin.ROUND
            "miter" -> PlaceArtLineJoin.MITER
            "bevel" -> PlaceArtLineJoin.BEVEL
            else -> fail("Invalid stroke-linejoin '$raw' on <${tag.name}> in '$artKey'")
        }

        val commands = when (tag.name) {
            "path" -> parsePathData(artKey, tag.attributes["d"] ?: fail("Missing 'd' on <path> in '$artKey'"))
            "rect" -> rectToCommands(artKey, tag.attributes)
            "circle" -> circleToCommands(artKey, tag.attributes)
            "ellipse" -> ellipseToCommands(artKey, tag.attributes)
            "line" -> lineToCommands(artKey, tag.attributes)
            "polyline" -> polyToCommands(artKey, tag.attributes, closed = false)
            "polygon" -> polyToCommands(artKey, tag.attributes, closed = true)
            else -> fail("Unsupported element <${tag.name}> in '$artKey'")
        }
        if (commands.isEmpty()) fail("Empty geometry on <${tag.name}> in '$artKey'")
        for (cmd in commands) {
            validateCommandBounds(artKey, cmd)
        }
        return PlaceArtShape(
            fill = fillToken,
            stroke = strokeToken,
            strokeWidth = strokeWidth,
            fillRule = fillRule,
            lineCap = lineCap,
            lineJoin = lineJoin,
            commands = commands
        )
    }

    private fun parsePaint(artKey: String, tag: XmlTag): Triple<PlaceArtToken?, PlaceArtToken?, PlaceArtStrokeWidth?> {
        val fillAttr = tag.attributes["fill"]?.trim()
        if (fillAttr != null && fillAttr != "none") {
            fail("Raw fill '$fillAttr' is forbidden on <${tag.name}> in '$artKey'; use token classes (t-ink..t-a2) or fill=\"none\"")
        }
        val strokeAttr = tag.attributes["stroke"]?.trim()
        if (strokeAttr != null && strokeAttr != "none") {
            fail("Raw stroke '$strokeAttr' is forbidden on <${tag.name}> in '$artKey'; use token classes (t-ink..t-a2) or stroke=\"none\"")
        }
        val strokeWidthAttr = tag.attributes["stroke-width"]
        val strokeWidth = if (strokeWidthAttr != null) {
            PlaceArtStrokeWidth.fromAttribute(strokeWidthAttr)
                ?: fail("Invalid stroke-width '$strokeWidthAttr' on <${tag.name}> in '$artKey'; allowed: 1.5, 2, 3")
        } else {
            null
        }

        val rawClasses = tag.attributes["class"]?.trim().orEmpty()
        if (rawClasses.isEmpty()) {
            fail("Missing required token class on <${tag.name}> in '$artKey'")
        }
        val classes = rawClasses.split(Regex("\\s+")).filter { it.isNotEmpty() }
        var plainToken: PlaceArtToken? = null
        var explicitFill: PlaceArtToken? = null
        var explicitStroke: PlaceArtToken? = null

        for (cls in classes) {
            when {
                cls.startsWith("fill-") -> {
                    val tok = PlaceArtToken.fromClassName(cls.removePrefix("fill-"))
                        ?: fail("Unknown fill token class '$cls' on <${tag.name}> in '$artKey'")
                    if (explicitFill != null) fail("Duplicate fill token class on <${tag.name}> in '$artKey'")
                    explicitFill = tok
                }
                cls.startsWith("stroke-") -> {
                    val tok = PlaceArtToken.fromClassName(cls.removePrefix("stroke-"))
                        ?: fail("Unknown stroke token class '$cls' on <${tag.name}> in '$artKey'")
                    if (explicitStroke != null) fail("Duplicate stroke token class on <${tag.name}> in '$artKey'")
                    explicitStroke = tok
                }
                else -> {
                    val tok = PlaceArtToken.fromClassName(cls)
                        ?: fail("Unknown token class '$cls' on <${tag.name}> in '$artKey'")
                    if (plainToken != null) fail("Multiple bare token classes on <${tag.name}> in '$artKey'; use fill-<token> / stroke-<token>")
                    plainToken = tok
                }
            }
        }

        val isLineLike = tag.name == "line" || tag.name == "polyline"
        val resolvedFill: PlaceArtToken?
        val resolvedStroke: PlaceArtToken?
        if (explicitFill != null || explicitStroke != null) {
            resolvedFill = if (fillAttr == "none") null else (explicitFill ?: plainToken)
            resolvedStroke = if (strokeAttr == "none") null else explicitStroke
        } else {
            // Single bare token class: applies to stroke if fill="none" or line-like with stroke-width, else fill.
            if (fillAttr == "none" || (isLineLike && strokeWidth != null)) {
                resolvedFill = null
                resolvedStroke = if (strokeAttr == "none") null else plainToken
            } else {
                resolvedFill = plainToken
                resolvedStroke = null
            }
        }

        if (resolvedStroke != null && strokeWidth == null) {
            fail("Stroked <${tag.name}> in '$artKey' must declare stroke-width (1.5, 2, or 3)")
        }
        if (resolvedStroke == null && strokeWidth != null) {
            fail("Element <${tag.name}> in '$artKey' declares stroke-width without a stroke token")
        }
        if (resolvedFill == null && resolvedStroke == null) {
            fail("Element <${tag.name}> in '$artKey' has neither fill nor stroke")
        }
        return Triple(resolvedFill, resolvedStroke, strokeWidth)
    }

    private fun validateCommandBounds(artKey: String, cmd: PlaceArtCommand) {
        fun checkCoord(v: Float) {
            if (!v.isFinite() || v < -250f || v > 250f) {
                fail("Coordinate $v out of valid range [-250, 250] in '$artKey'")
            }
        }
        when (cmd) {
            is PlaceArtCommand.MoveTo -> { checkCoord(cmd.x); checkCoord(cmd.y) }
            is PlaceArtCommand.LineTo -> { checkCoord(cmd.x); checkCoord(cmd.y) }
            is PlaceArtCommand.QuadTo -> { checkCoord(cmd.cx); checkCoord(cmd.cy); checkCoord(cmd.x); checkCoord(cmd.y) }
            is PlaceArtCommand.CubicTo -> {
                checkCoord(cmd.c1x); checkCoord(cmd.c1y); checkCoord(cmd.c2x); checkCoord(cmd.c2y)
                checkCoord(cmd.x); checkCoord(cmd.y)
            }
            PlaceArtCommand.Close -> Unit
        }
    }

    private fun rectToCommands(artKey: String, attrs: Map<String, String>): List<PlaceArtCommand> {
        val x = numAttr(artKey, attrs, "x", 0f)
        val y = numAttr(artKey, attrs, "y", 0f)
        val w = reqNumAttr(artKey, attrs, "width")
        val h = reqNumAttr(artKey, attrs, "height")
        if (w <= 0f || h <= 0f) fail("<rect> width and height must be > 0 in '$artKey'")
        val rxRaw = attrs["rx"]?.let { parseNumber(artKey, it, "rx") }
        val ryRaw = attrs["ry"]?.let { parseNumber(artKey, it, "ry") }
        val rx = (rxRaw ?: ryRaw ?: 0f).coerceIn(0f, w / 2f)
        val ry = (ryRaw ?: rxRaw ?: 0f).coerceIn(0f, h / 2f)
        if (rx == 0f || ry == 0f) {
            return listOf(
                PlaceArtCommand.MoveTo(x, y),
                PlaceArtCommand.LineTo(x + w, y),
                PlaceArtCommand.LineTo(x + w, y + h),
                PlaceArtCommand.LineTo(x, y + h),
                PlaceArtCommand.Close
            )
        }
        val kx = rx * KAPPA
        val ky = ry * KAPPA
        return listOf(
            PlaceArtCommand.MoveTo(x + rx, y),
            PlaceArtCommand.LineTo(x + w - rx, y),
            PlaceArtCommand.CubicTo(x + w - rx + kx, y, x + w, y + ry - ky, x + w, y + ry),
            PlaceArtCommand.LineTo(x + w, y + h - ry),
            PlaceArtCommand.CubicTo(x + w, y + h - ry + ky, x + w - rx + kx, y + h, x + w - rx, y + h),
            PlaceArtCommand.LineTo(x + rx, y + h),
            PlaceArtCommand.CubicTo(x + rx - kx, y + h, x, y + h - ry + ky, x, y + h - ry),
            PlaceArtCommand.LineTo(x, y + ry),
            PlaceArtCommand.CubicTo(x, y + ry - ky, x + rx - kx, y, x + rx, y),
            PlaceArtCommand.Close
        )
    }

    private fun circleToCommands(artKey: String, attrs: Map<String, String>): List<PlaceArtCommand> {
        val cx = numAttr(artKey, attrs, "cx", 0f)
        val cy = numAttr(artKey, attrs, "cy", 0f)
        val r = reqNumAttr(artKey, attrs, "r")
        if (r <= 0f) fail("<circle> r must be > 0 in '$artKey'")
        return ellipseCommands(cx, cy, r, r)
    }

    private fun ellipseToCommands(artKey: String, attrs: Map<String, String>): List<PlaceArtCommand> {
        val cx = numAttr(artKey, attrs, "cx", 0f)
        val cy = numAttr(artKey, attrs, "cy", 0f)
        val rx = reqNumAttr(artKey, attrs, "rx")
        val ry = reqNumAttr(artKey, attrs, "ry")
        if (rx <= 0f || ry <= 0f) fail("<ellipse> rx and ry must be > 0 in '$artKey'")
        return ellipseCommands(cx, cy, rx, ry)
    }

    private fun ellipseCommands(cx: Float, cy: Float, rx: Float, ry: Float): List<PlaceArtCommand> {
        val kx = rx * KAPPA
        val ky = ry * KAPPA
        return listOf(
            PlaceArtCommand.MoveTo(cx + rx, cy),
            PlaceArtCommand.CubicTo(cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry),
            PlaceArtCommand.CubicTo(cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy),
            PlaceArtCommand.CubicTo(cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry),
            PlaceArtCommand.CubicTo(cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy),
            PlaceArtCommand.Close
        )
    }

    private fun lineToCommands(artKey: String, attrs: Map<String, String>): List<PlaceArtCommand> {
        val x1 = numAttr(artKey, attrs, "x1", 0f)
        val y1 = numAttr(artKey, attrs, "y1", 0f)
        val x2 = numAttr(artKey, attrs, "x2", 0f)
        val y2 = numAttr(artKey, attrs, "y2", 0f)
        return listOf(PlaceArtCommand.MoveTo(x1, y1), PlaceArtCommand.LineTo(x2, y2))
    }

    private fun polyToCommands(artKey: String, attrs: Map<String, String>, closed: Boolean): List<PlaceArtCommand> {
        val raw = attrs["points"] ?: fail("Missing 'points' on <${if (closed) "polygon" else "polyline"}> in '$artKey'")
        val nums = PathNumberScanner(artKey, raw).readAllNumbers()
        if (nums.size < 4 || nums.size % 2 != 0) {
            fail("Invalid points list in '$artKey': expected even count >= 4 numbers, got ${nums.size}")
        }
        val out = ArrayList<PlaceArtCommand>(nums.size / 2 + if (closed) 1 else 0)
        out += PlaceArtCommand.MoveTo(nums[0], nums[1])
        var i = 2
        while (i < nums.size) {
            out += PlaceArtCommand.LineTo(nums[i], nums[i + 1])
            i += 2
        }
        if (closed) out += PlaceArtCommand.Close
        return out
    }

    private fun parsePathData(artKey: String, d: String): List<PlaceArtCommand> {
        val scanner = PathNumberScanner(artKey, d)
        val out = mutableListOf<PlaceArtCommand>()
        var cx = 0f
        var cy = 0f
        var sx = 0f
        var sy = 0f
        var lastCubicX = 0f
        var lastCubicY = 0f
        var lastQuadX = 0f
        var lastQuadY = 0f
        var lastCmd = ' '
        var activeCmd = ' '

        while (true) {
            scanner.skipSeparators()
            if (scanner.isEof()) break
            val ch = scanner.peek()
            if (ch.isLetter()) {
                activeCmd = scanner.nextChar()
            } else if (activeCmd == ' ') {
                fail("Path data in '$artKey' must start with a command letter, found '$ch'")
            }

            when (activeCmd) {
                'M', 'm' -> {
                    val x = scanner.nextNumber()
                    val y = scanner.nextNumber()
                    val nx = if (activeCmd == 'm') cx + x else x
                    val ny = if (activeCmd == 'm') cy + y else y
                    out += PlaceArtCommand.MoveTo(nx, ny)
                    cx = nx; cy = ny; sx = nx; sy = ny
                    lastCmd = activeCmd
                    activeCmd = if (activeCmd == 'm') 'l' else 'L'
                }
                'L', 'l' -> {
                    val x = scanner.nextNumber()
                    val y = scanner.nextNumber()
                    val nx = if (activeCmd == 'l') cx + x else x
                    val ny = if (activeCmd == 'l') cy + y else y
                    out += PlaceArtCommand.LineTo(nx, ny)
                    cx = nx; cy = ny; lastCmd = activeCmd
                }
                'H', 'h' -> {
                    val x = scanner.nextNumber()
                    val nx = if (activeCmd == 'h') cx + x else x
                    out += PlaceArtCommand.LineTo(nx, cy)
                    cx = nx; lastCmd = activeCmd
                }
                'V', 'v' -> {
                    val y = scanner.nextNumber()
                    val ny = if (activeCmd == 'v') cy + y else y
                    out += PlaceArtCommand.LineTo(cx, ny)
                    cy = ny; lastCmd = activeCmd
                }
                'C', 'c' -> {
                    val x1 = scanner.nextNumber(); val y1 = scanner.nextNumber()
                    val x2 = scanner.nextNumber(); val y2 = scanner.nextNumber()
                    val x = scanner.nextNumber(); val y = scanner.nextNumber()
                    val rel = activeCmd == 'c'
                    val ax1 = if (rel) cx + x1 else x1; val ay1 = if (rel) cy + y1 else y1
                    val ax2 = if (rel) cx + x2 else x2; val ay2 = if (rel) cy + y2 else y2
                    val ax = if (rel) cx + x else x; val ay = if (rel) cy + y else y
                    out += PlaceArtCommand.CubicTo(ax1, ay1, ax2, ay2, ax, ay)
                    lastCubicX = ax2; lastCubicY = ay2; cx = ax; cy = ay; lastCmd = activeCmd
                }
                'S', 's' -> {
                    val x2 = scanner.nextNumber(); val y2 = scanner.nextNumber()
                    val x = scanner.nextNumber(); val y = scanner.nextNumber()
                    val rel = activeCmd == 's'
                    val ax1 = if (lastCmd in "CcSs") 2f * cx - lastCubicX else cx
                    val ay1 = if (lastCmd in "CcSs") 2f * cy - lastCubicY else cy
                    val ax2 = if (rel) cx + x2 else x2; val ay2 = if (rel) cy + y2 else y2
                    val ax = if (rel) cx + x else x; val ay = if (rel) cy + y else y
                    out += PlaceArtCommand.CubicTo(ax1, ay1, ax2, ay2, ax, ay)
                    lastCubicX = ax2; lastCubicY = ay2; cx = ax; cy = ay; lastCmd = activeCmd
                }
                'Q', 'q' -> {
                    val x1 = scanner.nextNumber(); val y1 = scanner.nextNumber()
                    val x = scanner.nextNumber(); val y = scanner.nextNumber()
                    val rel = activeCmd == 'q'
                    val ax1 = if (rel) cx + x1 else x1; val ay1 = if (rel) cy + y1 else y1
                    val ax = if (rel) cx + x else x; val ay = if (rel) cy + y else y
                    out += PlaceArtCommand.QuadTo(ax1, ay1, ax, ay)
                    lastQuadX = ax1; lastQuadY = ay1; cx = ax; cy = ay; lastCmd = activeCmd
                }
                'T', 't' -> {
                    val x = scanner.nextNumber(); val y = scanner.nextNumber()
                    val rel = activeCmd == 't'
                    val ax1 = if (lastCmd in "QqTt") 2f * cx - lastQuadX else cx
                    val ay1 = if (lastCmd in "QqTt") 2f * cy - lastQuadY else cy
                    val ax = if (rel) cx + x else x; val ay = if (rel) cy + y else y
                    out += PlaceArtCommand.QuadTo(ax1, ay1, ax, ay)
                    lastQuadX = ax1; lastQuadY = ay1; cx = ax; cy = ay; lastCmd = activeCmd
                }
                'A', 'a' -> {
                    val rx = scanner.nextNumber(); val ry = scanner.nextNumber()
                    val rot = scanner.nextNumber()
                    val largeArc = scanner.nextFlag()
                    val sweep = scanner.nextFlag()
                    val x = scanner.nextNumber(); val y = scanner.nextNumber()
                    val ax = if (activeCmd == 'a') cx + x else x
                    val ay = if (activeCmd == 'a') cy + y else y
                    arcToCubics(cx.toDouble(), cy.toDouble(), rx.toDouble(), ry.toDouble(), rot.toDouble(), largeArc, sweep, ax.toDouble(), ay.toDouble(), out)
                    cx = ax; cy = ay; lastCmd = activeCmd
                }
                'Z', 'z' -> {
                    out += PlaceArtCommand.Close
                    cx = sx; cy = sy; lastCmd = activeCmd; activeCmd = ' '
                }
                else -> fail("Unsupported SVG path command '$activeCmd' in '$artKey'")
            }
        }
        return out
    }

    private fun arcToCubics(
        x0: Double, y0: Double, rxIn: Double, ryIn: Double, angleDeg: Double,
        largeArc: Boolean, sweep: Boolean, x: Double, y: Double, out: MutableList<PlaceArtCommand>
    ) {
        if (x0 == x && y0 == y) return
        if (rxIn == 0.0 || ryIn == 0.0) {
            out += PlaceArtCommand.LineTo(x.toFloat(), y.toFloat())
            return
        }
        var rx = abs(rxIn)
        var ry = abs(ryIn)
        val phi = angleDeg * PI / 180.0
        val cosPhi = cos(phi)
        val sinPhi = sin(phi)
        val dx2 = (x0 - x) / 2.0
        val dy2 = (y0 - y) / 2.0
        val x1p = cosPhi * dx2 + sinPhi * dy2
        val y1p = -sinPhi * dx2 + cosPhi * dy2
        val lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
        if (lambda > 1.0) {
            val scale = sqrt(lambda)
            rx *= scale
            ry *= scale
        }
        val rxSq = rx * rx
        val rySq = ry * ry
        val x1pSq = x1p * x1p
        val y1pSq = y1p * y1p
        val num = max(0.0, rxSq * rySq - rxSq * y1pSq - rySq * x1pSq)
        val den = rxSq * y1pSq + rySq * x1pSq
        val coef = (if (largeArc == sweep) -1.0 else 1.0) * sqrt(if (den == 0.0) 0.0 else num / den)
        val cxp = coef * (rx * y1p / ry)
        val cyp = coef * -(ry * x1p / rx)
        val cx = cosPhi * cxp - sinPhi * cyp + (x0 + x) / 2.0
        val cy = sinPhi * cxp + cosPhi * cyp + (y0 + y) / 2.0

        fun vecAngle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
            val dot = ux * vx + uy * vy
            val len = sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy))
            val cosVal = (dot / max(len, 1e-12)).coerceIn(-1.0, 1.0)
            val sign = if (ux * vy - uy * vx < 0.0) -1.0 else 1.0
            return sign * acos(cosVal)
        }

        val theta1 = vecAngle(1.0, 0.0, (x1p - cxp) / rx, (y1p - cyp) / ry)
        var dTheta = vecAngle((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
        if (!sweep && dTheta > 0.0) dTheta -= 2.0 * PI
        if (sweep && dTheta < 0.0) dTheta += 2.0 * PI

        val segments = max(1, ceil(abs(dTheta) / (PI / 2.0)).toInt())
        val delta = dTheta / segments
        val alpha = (4.0 / 3.0) * tan(delta / 4.0)

        var t1 = theta1
        for (i in 0 until segments) {
            val t2 = t1 + delta
            val cos1 = cos(t1); val sin1 = sin(t1)
            val cos2 = cos(t2); val sin2 = sin(t2)
            val p1x = cos1 - alpha * sin1; val p1y = sin1 + alpha * cos1
            val p2x = cos2 + alpha * sin2; val p2y = sin2 - alpha * cos2
            fun mapX(ux: Double, uy: Double) = (cosPhi * rx * ux - sinPhi * ry * uy + cx).toFloat()
            fun mapY(ux: Double, uy: Double) = (sinPhi * rx * ux + cosPhi * ry * uy + cy).toFloat()
            out += PlaceArtCommand.CubicTo(
                mapX(p1x, p1y), mapY(p1x, p1y),
                mapX(p2x, p2y), mapY(p2x, p2y),
                mapX(cos2, sin2), mapY(cos2, sin2)
            )
            t1 = t2
        }
    }

    private fun numAttr(artKey: String, attrs: Map<String, String>, name: String, default: Float): Float =
        attrs[name]?.let { parseNumber(artKey, it, name) } ?: default

    private fun reqNumAttr(artKey: String, attrs: Map<String, String>, name: String): Float =
        parseNumber(artKey, attrs[name] ?: fail("Missing required attribute '$name' in '$artKey'"), name)

    private fun parseNumber(artKey: String, raw: String, attrName: String): Float {
        val v = raw.trim().toFloatOrNull()
            ?: fail("Invalid numeric attribute $attrName=\"$raw\" in '$artKey'")
        if (!v.isFinite()) fail("Non-finite numeric attribute $attrName=\"$raw\" in '$artKey'")
        return v
    }

    private fun fail(message: String): Nothing = throw PlaceArtParseException(message)

    private const val KAPPA = 0.55228475f
}

private data class XmlTag(val name: String, val attributes: Map<String, String>, val selfClosing: Boolean)

private class XmlScanner(private val src: String) {
    private var pos = 0

    fun isEof(): Boolean = pos >= src.length

    fun skipProlog() {
        skipWhitespaceAndComments()
        if (src.startsWith("<?xml", pos)) {
            val end = src.indexOf("?>", pos + 5)
            if (end < 0) throw PlaceArtParseException("Unterminated XML declaration")
            pos = end + 2
        }
        skipWhitespaceAndComments()
    }

    fun skipWhitespaceAndComments() {
        while (pos < src.length) {
            when {
                src[pos].isWhitespace() -> pos++
                src.startsWith("<!--", pos) -> {
                    val end = src.indexOf("-->", pos + 4)
                    if (end < 0) throw PlaceArtParseException("Unterminated XML comment")
                    pos = end + 3
                }
                else -> return
            }
        }
    }

    fun peekEndTag(expectedName: String): Boolean {
        if (!src.startsWith("</", pos)) return false
        var i = pos + 2
        while (i < src.length && src[i].isWhitespace()) i++
        val start = i
        while (i < src.length && isNameChar(src[i])) i++
        return src.substring(start, i) == expectedName
    }

    fun readEndTag(expectedName: String) {
        if (!src.startsWith("</", pos)) throw PlaceArtParseException("Expected </$expectedName>")
        pos += 2
        skipSpaces()
        val name = readName()
        if (name != expectedName) throw PlaceArtParseException("Mismatched closing tag </$name>, expected </$expectedName>")
        skipSpaces()
        if (pos >= src.length || src[pos] != '>') throw PlaceArtParseException("Malformed closing tag </$expectedName>")
        pos++
    }

    fun readStartTag(): XmlTag? {
        skipWhitespaceAndComments()
        if (pos >= src.length) return null
        if (src[pos] != '<') throw PlaceArtParseException("Expected '<' at offset $pos, found '${src[pos]}'")
        if (pos + 1 < src.length && src[pos + 1] == '/') return null
        pos++
        val name = readName()
        if (name.isEmpty()) throw PlaceArtParseException("Empty tag name at offset $pos")
        val attrs = LinkedHashMap<String, String>()
        var selfClosing = false
        while (true) {
            skipSpaces()
            if (pos >= src.length) throw PlaceArtParseException("Unterminated tag <$name>")
            if (src[pos] == '>') {
                pos++
                break
            }
            if (src.startsWith("/>", pos)) {
                selfClosing = true
                pos += 2
                break
            }
            val attrName = readName()
            if (attrName.isEmpty()) throw PlaceArtParseException("Invalid attribute in <$name> at offset $pos")
            if (attrs.containsKey(attrName)) throw PlaceArtParseException("Duplicate attribute '$attrName' on <$name>")
            skipSpaces()
            if (pos >= src.length || src[pos] != '=') throw PlaceArtParseException("Expected '=' after attribute '$attrName' on <$name>")
            pos++
            skipSpaces()
            if (pos >= src.length || (src[pos] != '"' && src[pos] != '\'')) {
                throw PlaceArtParseException("Expected quoted value for '$attrName' on <$name>")
            }
            val quote = src[pos++]
            val valStart = pos
            while (pos < src.length && src[pos] != quote) pos++
            if (pos >= src.length) throw PlaceArtParseException("Unterminated attribute value for '$attrName' on <$name>")
            attrs[attrName] = src.substring(valStart, pos)
            pos++
        }
        return XmlTag(name, attrs, selfClosing)
    }

    private fun skipSpaces() {
        while (pos < src.length && src[pos].isWhitespace()) pos++
    }

    private fun readName(): String {
        val start = pos
        while (pos < src.length && isNameChar(src[pos])) pos++
        return src.substring(start, pos)
    }

    private fun isNameChar(c: Char): Boolean = c.isLetterOrDigit() || c == '-' || c == '_' || c == ':'
}

private class PathNumberScanner(private val artKey: String, private val src: String) {
    private var pos = 0

    fun isEof(): Boolean = pos >= src.length
    fun peek(): Char = src[pos]
    fun nextChar(): Char = src[pos++]

    fun skipSeparators() {
        while (pos < src.length && (src[pos].isWhitespace() || src[pos] == ',')) pos++
    }

    fun readAllNumbers(): List<Float> {
        val out = mutableListOf<Float>()
        while (true) {
            skipSeparators()
            if (isEof()) break
            out += nextNumber()
        }
        return out
    }

    fun nextFlag(): Boolean {
        skipSeparators()
        if (isEof()) throw PlaceArtParseException("Unexpected end of path arc flag in '$artKey'")
        return when (val c = src[pos++]) {
            '0' -> false
            '1' -> true
            else -> throw PlaceArtParseException("Invalid arc flag '$c' in '$artKey'; expected 0 or 1")
        }
    }

    fun nextNumber(): Float {
        skipSeparators()
        if (isEof()) throw PlaceArtParseException("Unexpected end of path coordinates in '$artKey'")
        val start = pos
        if (src[pos] == '+' || src[pos] == '-') pos++
        var digits = 0
        while (pos < src.length && src[pos].isDigit()) { pos++; digits++ }
        if (pos < src.length && src[pos] == '.') {
            pos++
            while (pos < src.length && src[pos].isDigit()) { pos++; digits++ }
        }
        if (digits == 0) throw PlaceArtParseException("Expected number at offset $start in path of '$artKey'")
        if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
            pos++
            if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
            var expDigits = 0
            while (pos < src.length && src[pos].isDigit()) { pos++; expDigits++ }
            if (expDigits == 0) throw PlaceArtParseException("Invalid exponent in path of '$artKey'")
        }
        val token = src.substring(start, pos)
        val v = token.toFloatOrNull() ?: throw PlaceArtParseException("Invalid number '$token' in path of '$artKey'")
        if (!v.isFinite()) throw PlaceArtParseException("Non-finite number '$token' in path of '$artKey'")
        return v
    }
}
