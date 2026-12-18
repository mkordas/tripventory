package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.options.WaitUntilState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.nio.file.Files

/** Six independently schedulable groups using the existing isolated workers and real UI. */
abstract class AirlineArtworkAuditSupport : WebE2ESupport() {
    private data class MarkFixture(val code: String, val name: String, val asset: String, val date: String = "2026-12-15")

    private val globalMarks = listOf(
        MarkFixture("LH", "Lufthansa", "airline-vectors/220df903291006f6913b9915f50e75aec55880a8.tsv"),
        MarkFixture("LO", "LOT Polish Airlines", "airline-vectors/087b8b898e3875b841d7b3ab79426dc8b8187b15.tsv"),
        MarkFixture("FR", "Ryanair", "airline-vectors/76c048505e5612efd43bbd11318f217012d82eec.tsv"),
        MarkFixture("W6", "Wizz Air", "airline-vectors/c82fc285e5f0853f5090ca6679d873b9a3e1710a.tsv"),
        MarkFixture("EK", "Emirates", "airline-vectors/116e87a2925fabccda5aeacc8bf1852a4a484d3e.tsv"),
        MarkFixture("QR", "Qatar Airways", "airline-vectors/201f69278f64daabd88517b8cca230e83844af61.tsv"),
        MarkFixture("AF", "Air France", "airline-vectors/884d26b0db25c0e252706a831bd1accd2cf87ed5.tsv"),
        MarkFixture("BA", "British Airways", "airline-hd/573b40d68c762415231339f5a59a904040593410.png"),
        MarkFixture("U2", "easyJet", "airline-vectors/cbed9a60064b328aa4d69e59b7005cc14af5fb28.tsv"),
        MarkFixture("NZ", "Air New Zealand", "airline-vectors/e018fff1e7b1dea4f8e8d9433545cccb29e87a27.tsv"),
        MarkFixture("FJ", "Fiji Airways", "airline-vectors/e729109c814e1774f355f482e5bae4d7ca3d46e1.tsv"),
        MarkFixture("WM", "Winair", "airline-vectors/6adcc394af516c65571ab1807803de62bca6c65a.tsv"),
        MarkFixture("GL", "Air Greenland", "airline-vectors/d0b00d5918ed1a4857d2b41cfb1f87c8c0506e2b.tsv"),
        MarkFixture("RC", "Atlantic Airways", "airline-vectors/b120b5eb1f69a30c31b1b552a087259a0f836134.tsv"),
        MarkFixture("VJ", "VietJet Air", "airline-vectors/fa79884ee8c718d431dcc0ffb29a46176313c1fd.tsv"),
        MarkFixture("NK", "Spirit Airlines", "airline-vectors/bfd80712a7dff1d5bd8c806c7668fff93c2fff4d.tsv", "2025-12-01"),
        MarkFixture("AB", "Air Berlin", "airline-vectors/b76096b19e01d51c71cba69dce83bca823b85620.tsv", "2016-05-01"),
        MarkFixture("E4", "Enter Air", "airline-vectors/df7c72a99ab4ce719b979c0fdea2df055c3fd56c.tsv"),
        MarkFixture("GQ", "SKY express", "airline-hd/a6360975ede82f8b392a49598059295e68d4e023.png"),
        MarkFixture("PQ", "SkyUp Airlines", "airline-hd/8c9d852737c8b8559cc10e38fa8c88d2b454e742.png"),
        MarkFixture("RR", "Buzz", "airline-hd/5e42ef7c428c4538ff1762d04f7fb6abdc2cc7a2.png"),
        MarkFixture("QS", "Smartwings", "airline-hd/61141a19b20bdc8ddde2f30abf14a59e3848a186.png"),
        MarkFixture("NO", "Neos", "airline-hd/c91c04a63fa6587486cace0bd5820d4be546f44c.png")
    )
    private val remoteMarks = listOf(
        MarkFixture("3R", "Divi Divi Air", "airline-hd/e2638b66ce99f316d8d4b7f4cd727ecc949da6a8.png"),
        MarkFixture("4Z", "Airlink", "airline-hd/daa2f4556139f58df7f3baa502bdd8f2776fc66d.png"),
        MarkFixture("GZ", "Air Rarotonga", "airline-hd/21ec06a60c9c02e7aa1d987cf5813d067446ee5a.png"),
        MarkFixture("PV", "St Barth Commuter", "airline-hd/61668ecbbefdc26057379da2718201a7f559481f.png"),
        MarkFixture("VT", "Air Tahiti", "airline-hd/bf93be5da6c5eecba830c922c4f63910b4ad8896.png"),
        MarkFixture("NM", "Air Moana", "airline-hd/5dc57e420708d9911bb90c9ad050517b8afb7a95.png"),
        MarkFixture("5M", "FlyMontserrat", "airline-hd/6b8802236273dbc36ab2cf9169137fd8e62043b1.png"),
        MarkFixture("OL", "Samoa Airways", "airline-hd/244cfe08f893ab373d623fc1ce1bb96fb0210da5.png"),
        MarkFixture("TY", "Air Calédonie", "airline-hd/030f901e671c8e0c35c00a6761e3f8447a02b6a7.png"),
        MarkFixture("9K", "Cape Air", "airline-hd/7acc08047ea0c328f55ac845701588cf6266c433.png"),
        MarkFixture("JY", "interCaribbean Airways", "airline-hd/ad4d55c118978d435b87bc095481c54ad1a6c53a.png"),
        MarkFixture("SB", "Aircalin", "airline-hd/b7e4c9858d2c62e7b1590b3cfc2d5370c51dc5cd.png"),
        MarkFixture("3C", "Air Chathams", "airline-hd/9b2b24bc3ac3423aef889ed68d776b27df0024af.png"),
        MarkFixture("Y2", "Air Century", "airline-hd/4d41e61f3166658d6187fb1206bad53e04850767.png"),
        MarkFixture("DO", "SKYhigh Dominicana", "airline-hd/a5a4bf12ed9cc52daa508c3340243c488a97277a.png"),
        MarkFixture("TX", "Air Caraïbes", "airline-hd/3199dd342d733dfe472bc65e65f7a44df7cd4486.png"),
        MarkFixture("SVD", "SVG Air", "airline-hd/f6a8e1649d84245c89075ed8909c58997c7863e4.png")
    )

    private val correctedMarks = listOf(
        MarkFixture("QU", "Skyline Express Airlines", "airline-hd/a08a0830b229a90a3bee55977091b0965fce494f.png"),
        MarkFixture("SVI", "Sky Vision Airlines", "airline-hd/8ef48ac9e71b1700ed5edbcab6c19d0ac3cf9c96.png"),
        MarkFixture("MK", "Air Mauritius", "airline-vectors/8d16205a8020bba00a934b17e73f65917784ee54.tsv"),
        MarkFixture("JL", "Japan Airlines", "airline-vectors/3e24f4080494c00530e219a73543d46fa210de6f.tsv"),
        MarkFixture("FZ", "flydubai", "airline-vectors/6d53b7806208b3ae43f65cb1d08792dcfe4d474a.tsv"),
        MarkFixture("CAT", "Copenhagen AirTaxi", "airline-hd/7a4f2c9e4afd04cc76e120d93c7e5b5b8cc848a8.png"),
        MarkFixture("4Y", "Discover Airlines", "airline-hd/34cc401f6fbbafa54f8d3aa204430e37ac100132.png"),
        MarkFixture("NP", "Nile Air", "airline-hd/fc0b18583c91fd7783b18176638ee6699c5ca558.png"),
        MarkFixture("3M", "Silver Airways", "airline-vectors/d24cc9732d167f139212fc2f750a35352557cf40.tsv", "2025-12-01"),
        MarkFixture("OD", "Batik Air Malaysia", "airline-hd/5513bd985027ffa5c597c2dc1da4f29d8462f9ef.png"),
        MarkFixture("MI", "Freebird Airlines Europe", "airline-hd/15c01c91c72eb480be5555bbf7738adf1421120e.png"),
        MarkFixture("3E", "Electra Airways", "airline-hd/465c6c27b22ade533c31293ce11d7e76d088b9e7.png"),
        MarkFixture("VA", "Virgin Australia", "airline-vectors/ee457f19047e4de61a1e2fb793883a5ee3121b73.tsv"),
        MarkFixture("3U", "Sichuan Airlines", "airline-vectors/64100e02fecc76016801407911d51e883016bf07.tsv"),
        MarkFixture("G3", "Gol Linhas Aéreas", "airline-marks/5d3adb16a29cf9e3d61c880dcd12dc9e84b161c7.png")
    )

    protected fun auditAirlineArtwork(group: String, dpr: Int) {
        val fixtures = when (group) {
            "global" -> globalMarks.also { assertEquals(23, it.size) }
            "remote" -> remoteMarks.also { assertEquals(17, it.size) }
            "corrected" -> correctedMarks.also { assertEquals(15, it.size) }
            else -> error("Unknown airline audit group: $group")
        }
        assertEquals(fixtures.size, fixtures.map { it.asset }.distinct().size, "Each carrier must have distinct reference art")
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(com.microsoft.playwright.options.ColorScheme.DARK))
        assertEquals(dpr.toDouble(), (page.evaluate("window.devicePixelRatio") as Number).toDouble())
        val viewport = requireNotNull(page.viewportSize())
        assertEquals(390, viewport.width)
        assertEquals(844, viewport.height)
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
        }
        val assets = mutableSetOf<String>()
        page.onResponse { response ->
            if (response.ok() && response.url().contains("/airline-")) assets += response.url()
        }
        val failures = mutableListOf<String>()
        val cells = mutableListOf<Pair<String, java.awt.image.BufferedImage>>()
        // Ten 100-minute flights fit on one date with a 20-minute gap.
        // Preserve the reference date, flight number, route and duration.
        // A fresh document per batch bounds cache growth; the actual API
        // and UI render every independently persisted flight.
        for ((batchIndex, batch) in fixtures.chunked(10).withIndex()) {
            page.navigate("about:blank")
            if (batchIndex > 0) resetDemoTravelData()
            val seeded = batch.mapIndexed { index, fixture ->
                val departureHour = (1 + index * 2).toString().padStart(2, '0')
                val arrivalHour = (2 + index * 2).toString().padStart(2, '0')
                val number = fixture.code + "1363"
                val response = seedManualFlight(number, "KRK", "FRA",
                    fixture.date + "T" + departureHour + ":00", fixture.date + "T" + arrivalHour + ":40")
                val id = java.util.UUID.fromString(page.evaluate("raw => JSON.parse(raw).id", response) as String).toString()
                fixture to id
            }
            assertEquals(batch.size, seeded.map { it.second }.distinct().size, "Every audit fixture has its own persisted flight")
            for ((fixture, id) in seeded) {
                val started = System.nanoTime()
                try {
                    assets.clear()
                    val number = fixture.code + "1363"
                    // List navigation is covered separately. Within a batch
                    // this is a fragment-only navigation, not a Wasm restart.
                    val destination = "$webBaseUrl/#/flights/$id"
                    page.navigate(destination, Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED))
                    page.waitForCondition { page.url() == destination }
                    page.locator("#flight-detail-number").waitFor()
                    page.getByText(number, Page.GetByTextOptions().setExact(true)).waitFor()
                    page.getByText("ARRIVED", Page.GetByTextOptions().setExact(true)).waitFor()
                    val badge = page.locator("#flight-detail-airline-logo")
                    val name = page.locator("#flight-detail-airline")
                    page.waitForCondition({ assets.any { it.substringBefore("?").endsWith("/" + fixture.asset) } },
                        Page.WaitForConditionOptions().setTimeout(10000.0))
                    badge.waitFor(Locator.WaitForOptions().setTimeout(10000.0))
                    name.waitFor()
                    assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
                    page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                    val b = requireNotNull(badge.boundingBox())
                    val n = requireNotNull(name.boundingBox())
                    assertTrue(b.width >= 39 && b.height >= 39, "Clipped badge for " + fixture.name)
                    when (fixture.code) {
                        "QU", "SVI" -> assertTrue(b.width >= 79 && b.height >= 55, "Small carrier lockup must have adequate ink")
                        "MK", "FZ" -> assertTrue(b.width >= 143, "Thin wordmark needs its reviewed width")
                        "JL", "3M", "VA", "3U" -> assertTrue(b.width >= 55 && b.height >= 55, "Fine symbol needs larger backing")
                        "CAT", "4Y" -> assertTrue(b.width >= 127, "Reviewed detailed wordmark width")
                        "NP" -> assertTrue(b.width >= 111 && b.height >= 55, "Bilingual wordmark needs more space")
                        "G3" -> assertTrue(b.width >= 47 && b.height >= 47, "GOL mark needs reviewed ink area")
                        "PQ" -> assertTrue(b.width >= 127 && b.height >= 39, "SkyUp needs more space for its thin lettering")
                        "QS" -> assertTrue(b.width >= 143 && b.height >= 39, "Smartwings needs more space for its thin lettering")
                        "GQ" -> assertTrue(b.width >= 55 && b.height >= 47, "SKY express needs more space for its second line")
                        "W6" -> assertTrue(b.width >= 111 && b.height >= 55, "Wizz outline needs its reviewed display area")
                        "OL" -> assertTrue(b.width >= 99 && b.height >= 39, "Official Samoa wordmark needs its reviewed display area")
                        "TY" -> assertTrue(b.width >= 127 && b.height >= 47, "Official horizontal Air Calédonie mark needs wordmark space")
                        "5M" -> assertTrue(b.width >= 127 && b.height >= 47, "FlyMontserrat needs its reviewed display area")
                        "3C" -> assertTrue(b.width >= 111 && b.height >= 47, "Air Chathams needs more space for its details")
                        "4Z" -> assertTrue(b.width >= 127 && b.height >= 47, "Airlink needs more space for its slogan")
                        "GZ" -> assertTrue(b.width >= 127 && b.height >= 39, "Air Rarotonga wordmark needs its reviewed display area")
                    }
                    // Clip at integer CSS pixels, then reproduce the exact original
                    // physical-pixel crop, including fractional DPR-3 boundaries.
                    val scale = dpr.toDouble()
                    val x = kotlin.math.floor((minOf(b.x, n.x) - 6) * scale).toInt().coerceAtLeast(0)
                    val y = kotlin.math.floor((minOf(b.y, n.y) - 6) * scale).toInt().coerceAtLeast(0)
                    val right = kotlin.math.ceil((maxOf(b.x + b.width, n.x + n.width) + 6) * scale).toInt()
                    val bottom = kotlin.math.ceil((maxOf(b.y + b.height, n.y + n.height) + 6) * scale).toInt()
                    assertTrue(right <= viewport.width * dpr && bottom <= viewport.height * dpr,
                        "Brand and name must fit viewport: " + fixture.name)
                    val clipLeft = x / dpr
                    val clipTop = y / dpr
                    val clipRight = (right + dpr - 1) / dpr
                    val clipBottom = (bottom + dpr - 1) / dpr
                    val shot = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(page.screenshot(
                        Page.ScreenshotOptions().setClip(clipLeft.toDouble(), clipTop.toDouble(),
                            (clipRight - clipLeft).toDouble(), (clipBottom - clipTop).toDouble())
                    )))
                    assertEquals((clipRight - clipLeft) * dpr, shot.width, "Screenshot must preserve device pixels")
                    assertEquals((clipBottom - clipTop) * dpr, shot.height, "Screenshot must preserve device pixels")
                    if (dpr == 1 && fixture.code in setOf("PQ", "GQ")) {
                        val assetUrl = assets.first { it.substringBefore("?").endsWith("/" + fixture.asset) }
                        val response = page.request().get(assetUrl)
                        assertTrue(response.ok(), "Exact bundled reference artwork must be available")
                        val source = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(response.body()))
                        assertOneXInkCoverage(source, shot, b, fixture.code, clipLeft, clipTop)
                    }
                    cells += (fixture.code + " · " + fixture.name) to shot.getSubimage(
                        x - clipLeft * dpr, y - clipTop * dpr, right - x, bottom - y
                    )
                } catch (failure: Exception) {
                    failures += fixture.code + " " + fixture.name + ": " + failure.message
                    bestEffortCapture {
                        val target = artifactsDirectory().resolve(currentTestName).resolve("audit-fail-" + fixture.code + ".png")
                        page.screenshot(Page.ScreenshotOptions().setPath(target))
                    }
                } catch (failure: AssertionError) {
                    failures += fixture.code + " " + fixture.name + ": " + failure.message
                    bestEffortCapture {
                        val target = artifactsDirectory().resolve(currentTestName).resolve("audit-fail-" + fixture.code + ".png")
                        page.screenshot(Page.ScreenshotOptions().setPath(target))
                    }
                } finally {
                    println("E2E_AIRLINE_CASE $group ${dpr}x ${fixture.code} ${(System.nanoTime() - started) / 1_000_000}ms")
                }
            }
        }
        if (cells.isNotEmpty()) writeAirlineAuditSheet(cells, group, dpr)
        assertTrue(failures.isEmpty(), "Airline visual sweep failures:\n" + failures.joinToString("\n"))
        assertEquals(fixtures.size, cells.size, "Every configured reference must appear in its contact sheet")
    }

    // Independent area-coverage reference. A direct one-pass point/bilinear sample
    // previously scored ~14 RGB levels for GQ and ~11 for PQ on real 1x captures.
    // Compare the actual badge pixels, allowing a one-pixel placement tolerance.
    private fun assertOneXInkCoverage(
        source: java.awt.image.BufferedImage, shot: java.awt.image.BufferedImage,
        badge: com.microsoft.playwright.options.BoundingBox, code: String, clipLeft: Int, clipTop: Int
    ) {
        val scale = minOf((badge.width - 10) / source.width, (badge.height - 10) / source.height, 1.0)
        val width = kotlin.math.round(source.width * scale).toInt()
        val height = kotlin.math.round(source.height * scale).toInt()
        val background = intArrayOf(241, 243, 247)
        val pixels = source.getRGB(0, 0, source.width, source.height, null, 0, source.width)
        val reference = DoubleArray(width * height * 3)
        for (dy in 0 until height) for (dx in 0 until width) {
            val left = dx.toDouble() * source.width / width
            val right = (dx + 1.0) * source.width / width
            val top = dy.toDouble() * source.height / height
            val bottom = (dy + 1.0) * source.height / height
            val area = (right - left) * (bottom - top)
            for (sy in kotlin.math.floor(top).toInt() until kotlin.math.ceil(bottom).toInt().coerceAtMost(source.height)) {
                for (sx in kotlin.math.floor(left).toInt() until kotlin.math.ceil(right).toInt().coerceAtMost(source.width)) {
                    val weight = (minOf(sx + 1.0, right) - maxOf(sx.toDouble(), left)) *
                        (minOf(sy + 1.0, bottom) - maxOf(sy.toDouble(), top)) / area
                    val pixel = pixels[sy * source.width + sx]
                    val alpha = (pixel ushr 24) / 255.0
                    for (channel in 0..2) {
                        val ink = (pixel ushr (16 - channel * 8)) and 255
                        reference[(dy * width + dx) * 3 + channel] += weight *
                            (ink * alpha + background[channel] * (1 - alpha))
                    }
                }
            }
        }
        val cx = kotlin.math.round(badge.x + (badge.width - width) / 2).toInt() - clipLeft
        val cy = kotlin.math.round(badge.y + (badge.height - height) / 2).toInt() - clipTop
        var best = Double.POSITIVE_INFINITY
        for (oy in -1..1) for (ox in -1..1) {
            var error = 0.0
            for (y in 0 until height) for (x in 0 until width) {
                val actual = shot.getRGB(cx + ox + x, cy + oy + y)
                for (channel in 0..2) {
                    val color = (actual ushr (16 - channel * 8)) and 255
                    error += kotlin.math.abs(color - reference[(y * width + x) * 3 + channel])
                }
            }
            best = minOf(best, error / reference.size)
        }
        val limit = if (code == "GQ") 10.0 else 9.0
        assertTrue(best <= limit, "$code 1x raster mean RGB error $best exceeds $limit")
    }

    private fun writeAirlineAuditSheet(
        cells: List<Pair<String, java.awt.image.BufferedImage>>, group: String, dpr: Int
    ) {
        // Compact contact sheets instead of individual full-page screenshots.
        val padding = 10 * dpr
        val labelHeight = 19 * dpr
        val columnWidth = cells.maxOf { it.second.width } + 2 * padding
        val rowHeight = cells.maxOf { it.second.height } + labelHeight + 2 * padding
        val sheet = java.awt.image.BufferedImage(columnWidth * 2, rowHeight * ((cells.size + 1) / 2),
            java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = sheet.createGraphics()
        try {
            g.color = java.awt.Color(0x101318)
            g.fillRect(0, 0, sheet.width, sheet.height)
            g.font = java.awt.Font("SansSerif", java.awt.Font.PLAIN, 12 * dpr)
            g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            cells.forEachIndexed { index, (label, crop) ->
                val x = index % 2 * columnWidth + padding
                val y = index / 2 * rowHeight + padding
                g.color = java.awt.Color(0xA8B1C0)
                g.drawString(label, x, y + 12 * dpr)
                g.drawImage(crop, x, y + labelHeight, null)
            }
        } finally {
            g.dispose()
        }
        val target = artifactsDirectory().resolve(currentTestName).resolve("evidence")
            .resolve("airline-audit-" + group + "-" + dpr + "x.png")
        Files.createDirectories(target.parent)
        assertTrue(javax.imageio.ImageIO.write(sheet, "png", target.toFile()), "Audit evidence must be written")
    }
}

@Order(Int.MAX_VALUE - 1)
@Tag("smoke")
@Tag("airline-visual")
@Tag("mobile")
@EnabledIfEnvironmentVariable(named = "TRIPVENTORY_AIRLINE_VISUAL_AUDIT", matches = "true")
class AirlineArtworkGlobal1xWebE2ETest : AirlineArtworkAuditSupport() {
    @Test
    fun auditGlobalArtwork() = withFailureArtifact { auditAirlineArtwork("global", 1) }
}

@Order(2)
@Tag("smoke")
@Tag("airline-visual")
@Tag("hidpi")
@EnabledIfEnvironmentVariable(named = "TRIPVENTORY_AIRLINE_VISUAL_AUDIT", matches = "true")
class AirlineArtworkGlobal3xWebE2ETest : AirlineArtworkAuditSupport() {
    @Test
    fun auditGlobalArtwork() = withFailureArtifact { auditAirlineArtwork("global", 3) }
}

@Order(Int.MAX_VALUE - 2)
@Tag("smoke")
@Tag("airline-visual")
@Tag("mobile")
@EnabledIfEnvironmentVariable(named = "TRIPVENTORY_AIRLINE_VISUAL_AUDIT", matches = "true")
class AirlineArtworkRemote1xWebE2ETest : AirlineArtworkAuditSupport() {
    @Test
    fun auditRemoteArtwork() = withFailureArtifact { auditAirlineArtwork("remote", 1) }
}

@Order(3)
@Tag("smoke")
@Tag("airline-visual")
@Tag("hidpi")
@EnabledIfEnvironmentVariable(named = "TRIPVENTORY_AIRLINE_VISUAL_AUDIT", matches = "true")
class AirlineArtworkRemote3xWebE2ETest : AirlineArtworkAuditSupport() {
    @Test
    fun auditRemoteArtwork() = withFailureArtifact { auditAirlineArtwork("remote", 3) }
}

@Order(Int.MAX_VALUE - 3)
@Tag("smoke")
@Tag("airline-visual")
@Tag("mobile")
@EnabledIfEnvironmentVariable(named = "TRIPVENTORY_AIRLINE_VISUAL_AUDIT", matches = "true")
class AirlineArtworkCorrected1xWebE2ETest : AirlineArtworkAuditSupport() {
    @Test
    fun auditCorrectedArtwork() = withFailureArtifact { auditAirlineArtwork("corrected", 1) }
}

@Order(4)
@Tag("smoke")
@Tag("airline-visual")
@Tag("hidpi")
@EnabledIfEnvironmentVariable(named = "TRIPVENTORY_AIRLINE_VISUAL_AUDIT", matches = "true")
class AirlineArtworkCorrected3xWebE2ETest : AirlineArtworkAuditSupport() {
    @Test
    fun auditCorrectedArtwork() = withFailureArtifact { auditAirlineArtwork("corrected", 3) }
}
