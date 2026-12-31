package io.tripventory.publicweb.catalogue

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.springframework.stereotype.Component
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class WorldMapPathsPayload(
    val source: String,
    val projection: String,
    val viewBox: String,
    val paths: Map<String, String>,
    val centers: Map<String, List<Double>>,
    val bboxes: Map<String, List<Double>>,
)

/**
 * Serves lightweight Robinson-projected SVG paths derived from Tripventory's canonical
 * `world_territories.bin` (Natural Earth 1:10m, 270 territories). Zero WebGL or Wasm required.
 */
@Component
class PublicWorldMapGeometry {
    private val json = Json { ignoreUnknownKeys = true }

    val payload: WorldMapPathsPayload by lazy {
        val stream = javaClass.getResourceAsStream(RESOURCE_PATH)
            ?: error("Missing $RESOURCE_PATH")
        val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = json.parseToJsonElement(text).jsonObject
        val paths = root["paths"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
        val centers = root["centers"]?.jsonObject?.mapValues { (_, v) ->
            v.jsonArray.mapNotNull { it.jsonPrimitive.doubleOrNull }
        }.orEmpty()
        val bboxes = root["bboxes"]?.jsonObject?.mapValues { (_, v) ->
            v.jsonArray.mapNotNull { it.jsonPrimitive.doubleOrNull }
        }.orEmpty()
        WorldMapPathsPayload(
            source = root["source"]?.jsonPrimitive?.content.orEmpty(),
            projection = root["projection"]?.jsonPrimitive?.content.orEmpty(),
            viewBox = root["viewBox"]?.jsonPrimitive?.content.orEmpty(),
            paths = paths,
            centers = centers,
            bboxes = bboxes,
        )
    }

    val rawJsonBytes: ByteArray by lazy {
        val stream = javaClass.getResourceAsStream(RESOURCE_PATH)
            ?: error("Missing $RESOURCE_PATH")
        stream.readAllBytes()
    }

    fun pathFor(mapKey: String): String? = payload.paths[mapKey]

    fun centerFor(mapKey: String): Pair<Double, Double>? {
        val c = payload.centers[mapKey] ?: return null
        return if (c.size >= 2) c[0] to c[1] else null
    }

    fun isMicro(mapKey: String): Boolean {
        val c = payload.centers[mapKey] ?: return false
        return c.size >= 3 && c[2] >= 0.5
    }

    /** Projects geographic WGS-84 coordinates into the `0 0 1000 500` Robinson SVG viewBox. */
    fun projectLonLat(lon: Double, lat: Double): Pair<Double, Double> {
        val alat = min(90.0, max(0.0, abs(lat)))
        val idx = min(17, (alat / 5.0).toInt())
        val t = (alat - idx * 5.0) / 5.0
        val xlen = ROBINSON[idx].second + t * (ROBINSON[idx + 1].second - ROBINSON[idx].second)
        val ypdf = ROBINSON[idx].third + t * (ROBINSON[idx + 1].third - ROBINSON[idx].third)
        val rx = 0.8487 * xlen * (lon * PI / 180.0)
        val ry = 1.3523 * ypdf * if (lat < 0) -1.0 else 1.0
        val x = 500.0 + (rx / (0.8487 * PI)) * 485.0
        val y = 260.0 - (ry / 1.3523) * 230.0
        return x to y
    }

    /** Generates a zoomed SVG silhouette snippet centered on a single territory. */
    fun countrySilhouetteSvg(mapKey: String, label: String, cssClass: String = "country-silhouette"): String {
        val d = payload.paths[mapKey] ?: return ""
        val bbox = payload.bboxes[mapKey] ?: listOf(0.0, 0.0, 1000.0, 500.0)
        val w = max(8.0, bbox[2] - bbox[0])
        val h = max(8.0, bbox[3] - bbox[1])
        val pad = max(w, h) * 0.14
        val vbX = round1(bbox[0] - pad)
        val vbY = round1(bbox[1] - pad)
        val vbW = round1(w + pad * 2)
        val vbH = round1(h + pad * 2)
        val esc = escapeAttr(label)
        return """<svg class="$cssClass" viewBox="$vbX $vbY $vbW $vbH" role="img" aria-label="$esc"><path d="$d" fill="var(--gold)" fill-opacity="0.22" stroke="var(--gold)" stroke-width="${round1(max(w, h) * 0.015)}" stroke-linejoin="round"/></svg>"""
    }

    /**
     * Generates a Champagne Gold top-down circular Travel Fingerprint preview SVG using
     * deterministic territory center placement and canonical silhouettes.
     */
    fun fingerprintPreviewSvg(selectedKeys: List<String>, title: String = "Travel Fingerprint"): String {
        val keys = selectedKeys.distinct().filter { payload.paths.containsKey(it) }
        val esc = escapeAttr(title)
        val sb = StringBuilder()
        sb.append("""<svg class="fp-svg" viewBox="0 0 400 400" role="img" aria-label="$esc">""")
        sb.append("""<defs><radialGradient id="fpGlow" cx="50%" cy="50%" r="50%"><stop offset="0%" stop-color="#D9B978" stop-opacity="0.24"/><stop offset="68%" stop-color="#10283D" stop-opacity="0.18"/><stop offset="100%" stop-color="#08111F" stop-opacity="0"/></radialGradient></defs>""")
        sb.append("""<circle cx="200" cy="200" r="192" fill="url(#fpGlow)"/>""")
        for (r in listOf(58, 102, 144, 178)) {
            sb.append("""<circle cx="200" cy="200" r="$r" fill="none" stroke="#D9B978" stroke-opacity="0.18" stroke-width="1"/>""")
        }
        val count = max(1, keys.size)
        keys.take(48).forEachIndexed { idx, key ->
            val ring = when {
                idx < 6 -> 68.0
                idx < 18 -> 110.0
                else -> 150.0
            }
            val angle = (idx * 2.399963229728653) // golden angle spiral
            val cx = 200.0 + cos(angle) * ring
            val cy = 200.0 + sin(angle) * ring
            val bbox = payload.bboxes[key] ?: listOf(0.0, 0.0, 10.0, 10.0)
            val bw = max(1.0, bbox[2] - bbox[0])
            val bh = max(1.0, bbox[3] - bbox[1])
            val scale = min(32.0 / bw, 32.0 / bh)
            val bx = (bbox[0] + bbox[2]) * 0.5
            val by = (bbox[1] + bbox[3]) * 0.5
            val opacity = round1(0.45 + 0.5 * (1.0 - idx.toDouble() / count))
            val d = payload.paths[key].orEmpty()
            sb.append("""<g transform="translate(${round1(cx)},${round1(cy)}) scale(${round3(scale)}) translate(${round1(-bx)},${round1(-by)})">""")
            sb.append("""<path d="$d" fill="#D9B978" fill-opacity="$opacity" stroke="#F8F7F3" stroke-opacity="0.45" stroke-width="${round3(0.7 / scale)}"/></g>""")
        }
        sb.append("""<circle cx="200" cy="200" r="14" fill="#08111F" stroke="#D9B978" stroke-width="1.5"/>""")
        sb.append("""<text x="200" y="205" text-anchor="middle" fill="#D9B978" font-size="11" font-weight="600">${keys.size}</text>""")
        sb.append("</svg>")
        return sb.toString()
    }

    private fun round1(v: Double): String = ((v * 10.0).toLong() / 10.0).toString()
    private fun round3(v: Double): String = ((v * 1000.0).toLong() / 1000.0).toString()

    private fun escapeAttr(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    companion object {
        private const val RESOURCE_PATH = "/public-web/world-map-paths.json"
        private val ROBINSON = listOf(
            Triple(0, 1.0000, 0.0000), Triple(5, 0.9986, 0.0620), Triple(10, 0.9954, 0.1240),
            Triple(15, 0.9900, 0.1860), Triple(20, 0.9822, 0.2480), Triple(25, 0.9730, 0.3100),
            Triple(30, 0.9600, 0.3720), Triple(35, 0.9427, 0.4340), Triple(40, 0.9216, 0.4958),
            Triple(45, 0.8962, 0.5571), Triple(50, 0.8679, 0.6176), Triple(55, 0.8350, 0.6769),
            Triple(60, 0.7986, 0.7346), Triple(65, 0.7597, 0.7903), Triple(70, 0.7186, 0.8435),
            Triple(75, 0.6732, 0.8936), Triple(80, 0.6213, 0.9394), Triple(85, 0.5722, 0.9761),
            Triple(90, 0.5322, 1.0000),
        )
    }
}
