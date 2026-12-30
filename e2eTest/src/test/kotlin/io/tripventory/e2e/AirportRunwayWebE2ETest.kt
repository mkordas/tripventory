package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.sin

class AirportRunwayWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `airport runways highlight a chosen direction on desktop`() = withFailureArtifact {
        chooseAndResetDirection()
        frameRunways()
        captureEvidence("airport-runway-wide", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `airport runways highlight a chosen direction on phone`() = withFailureArtifact {
        chooseAndResetDirection()
        frameRunways()
        captureEvidence("airport-runway-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `airport runways switch to synthetic aerial imagery without refitting on desktop`() = withFailureArtifact {
        val externalRequests = installSyntheticEarthFixture(mode = "full")
        openKrakowWithSyntheticRunways()
        enableSyntheticImageryAndVerify(externalRequests)
        frameRunwaysWithLayer()
        captureEvidence("airport-runway-imagery-wide", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `airport runways switch to synthetic aerial imagery without refitting on phone`() = withFailureArtifact {
        val externalRequests = installSyntheticEarthFixture(mode = "full")
        openKrakowWithSyntheticRunways()
        enableSyntheticImageryAndVerify(externalRequests)
        frameRunwaysWithLayer()
        captureEvidence("airport-runway-imagery-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `airport runways suppress misregistered overlay beyond source uncertainty`() = withFailureArtifact {
        val externalRequests = installSyntheticEarthFixture(mode = "misaligned")
        openKrakowWithSyntheticRunways()
        val layerContainer = page.locator("#airport-runway-layer")
        layerContainer.scrollComposeInMainList(verticalInset = 88.0)
        assertThat(layerContainer).isVisible()

        page.locator("#explore-layer-satellite").clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#earth-layer-confirm").clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)

        val misaligned = page.locator("#airport-runway-misaligned")
        misaligned.scrollComposeInMainList(verticalInset = 88.0)
        assertThat(misaligned).isVisible()
        assertThat(misaligned).containsText("42 m")
        assertThat(misaligned).containsText("15 m")
        assertTrue(externalRequests.isEmpty(), "Synthetic imagery must never contact an external provider: $externalRequests")
        captureEvidence("airport-runway-misaligned-wide", stable = true)
    }

    private fun enableSyntheticImageryAndVerify(externalRequests: Set<String>) {
        val map = page.locator("#airport-runway-map")
        map.scrollComposeInMainList(verticalInset = 88.0)
        assertThat(map).isVisible()
        val layerContainer = page.locator("#airport-runway-layer")
        layerContainer.scrollComposeInMainList(verticalInset = 88.0)
        assertThat(layerContainer).isVisible()
        assertThat(page.locator("#explore-layer-atlas")).hasAttribute("aria-selected", "true")
        assertTrue(externalRequests.isEmpty(), "Cold open must make zero external tile requests: $externalRequests")

        // Switch to Hybrid imagery after disclosure consent; camera stays at the same runway framing.
        page.locator("#explore-layer-hybrid").clickComposeInMainList(minimumStableMillis = 350L)
        val confirm = page.locator("#earth-layer-confirm")
        assertThat(confirm).isVisible()
        confirm.clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(page.locator("#explore-layer-hybrid")).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#earth-synthetic-label")).isVisible()
        assertThat(page.locator("#airport-runway-misaligned")).hasCount(0)

        val credit = page.locator("#earth-credit")
        credit.scrollComposeInMainList(verticalInset = 88.0)
        assertThat(credit).isVisible()

        // Selecting a runway end still works cleanly over imagery.
        val end = page.locator("#airport-runway-end-07")
        end.scrollComposeInMainList(verticalInset = 88.0)
        end.clickComposeInMainList()
        assertThat(page.locator("#airport-runway-direction")).containsText("From 07 towards 25")
        assertTrue(externalRequests.isEmpty(), "Synthetic imagery must never contact an external provider: $externalRequests")
    }

    private fun chooseAndResetDirection() {
        openKrakowWithSyntheticRunways()
        val map = page.locator("#airport-runway-map")
        map.scrollComposeInMainList(verticalInset = 88.0)
        assertThat(map).isVisible()
        assertThat(page.locator("#airport-runway-missing")).containsText("Hidden runways (position unknown): 1")

        // Tap the eastern label on the synthetic 07/25 strip, then reverse via the list.
        val diagram = checkNotNull(map.boundingBox())
        page.mouse().click(diagram.x + diagram.width - 28.0, diagram.y + diagram.height * 0.32)
        assertThat(page.locator("#airport-runway-direction")).containsText("From 25 towards 07")
        val end = page.locator("#airport-runway-end-07")
        end.scrollComposeInMainList(verticalInset = 88.0)
        end.clickComposeInMainList()
        assertThat(page.locator("#airport-runway-direction")).containsText("From 07 towards 25")
        assertThat(page.locator("#airport-runway-simulated-note")).containsText("Simulated")

        val reset = page.locator("#airport-runway-reset")
        reset.clickComposeInMainList()
        assertThat(page.locator("#airport-runway-direction")).hasCount(0)

        end.clickComposeInMainList()
        assertThat(page.locator("#airport-runway-direction")).containsText("From 07 towards 25")
    }

    /** Frames the diagram with the chosen direction above the phone navigation. */
    private fun frameRunways() {
        page.locator("#airport-runways").scrollComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
        val note = checkNotNull(page.locator("#airport-runway-missing").boundingBox())
        check(note.y + note.height <= checkNotNull(page.viewportSize()).height - 96.0)
    }

    /** Frames the runway map and layer/credit controls above the phone navigation bar. */
    private fun frameRunwaysWithLayer() {
        val creditLocator = page.locator("#earth-credit")
        creditLocator.scrollComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
        assertThat(page.locator("#airport-runway-map")).isVisible()
        val credit = checkNotNull(creditLocator.boundingBox())
        check(credit.y + credit.height <= checkNotNull(page.viewportSize()).height - 96.0)
    }

    private fun installSyntheticEarthFixture(mode: String): Set<String> {
        val externalRequests = mutableSetOf<String>()
        val loopbacks = listOf(URI(webBaseUrl), URI(backendBaseUrl))
        fun origin(uri: URI) = Triple(uri.scheme, uri.host, if (uri.port != -1) uri.port else if (uri.scheme == "https") 443 else 80)
        val allowed = loopbacks.map(::origin).toSet()
        fun permitted(uri: URI) = uri.userInfo == null && origin(uri) in allowed
        fun syntheticWeather(uri: URI, method: String) =
            method == "GET" && origin(uri) == Triple("https", "api.open-meteo.com", 443) &&
                uri.userInfo == null && uri.path == "/v1/forecast"
        context.route("**/*") { route ->
            val uri = URI(route.request().url())
            when {
                permitted(uri) -> route.resume()
                syntheticWeather(uri, route.request().method()) -> route.fulfill(
                    Route.FulfillOptions().setStatus(200).setContentType("application/json")
                        .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                        .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""),
                )
                uri.scheme in setOf("http", "https") -> {
                    externalRequests += "${uri.scheme}://${uri.host}${uri.path}"
                    route.abort()
                }
                else -> route.resume()
            }
        }
        context.addInitScript(
            "window.TRIPVENTORY_SYNTHETIC_EARTH={marker:'TV-1229-SYNTHETIC',jpeg:'${generatedAerialJpeg()}',mode:'$mode'};",
        )
        return externalRequests
    }

    private fun generatedAerialJpeg(): String {
        val bitmap = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 256) for (x in 0 until 256) {
            val ridge = sin(x * 0.045 + sin(y * 0.04) * 2.0) * cos(y * 0.029) + sin((x + y) * 0.12) * 0.16
            val shade = (ridge * 14.0).toInt()
            val color = Color((74 + shade).coerceIn(0, 255), (122 + shade).coerceIn(0, 255), (84 + shade).coerceIn(0, 255))
            bitmap.setRGB(x, y, color.rgb)
        }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(bitmap, "jpeg", it) }.toByteArray()
        return Base64.getEncoder().encodeToString(bytes)
    }

    // The E2E catalogue has no runway rows, so add synthetic intersecting strips to the real profile.
    private fun openKrakowWithSyntheticRunways() {
        page.route("**/api/v1/airports/KRK") { route ->
            val response = route.fetch()
            check(response.ok()) { "The real airport fixture must load before adding runways" }
            val profile = JsonParser.parseString(response.text()).asJsonObject
            profile.add("runways", JsonParser.parseString(SYNTHETIC_RUNWAYS))
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(profile.toString()))
        }
        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        page.locator("#flight-history-header").waitFor()
        page.fillCompose("Search airports", "EPKK", inMainList = true)
        val result = page.locator("#airport-result-KRK")
        assertThat(result).isVisible()
        val profile = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK") },
            { result.clickComposeInMainList(minimumStableMillis = 350L) },
        )
        check(profile.ok()) { "Kraków passport must load successfully" }
        assertThat(page.locator("#airport-passport-header")).containsText("Kraków")
    }

    private companion object {
        val SYNTHETIC_RUNWAYS = """[
            {"runwayId":"TEST-1","sourceEdition":"TEST","lengthMeters":2550,"widthMeters":60,
             "le":{"designator":"07","latitude":50.0745,"longitude":19.7700},
             "he":{"designator":"25","latitude":50.0810,"longitude":19.8040}},
            {"runwayId":"TEST-2","sourceEdition":"TEST","lengthMeters":1200,"widthMeters":30,
             "le":{"designator":"15","latitude":50.0825,"longitude":19.7830},
             "he":{"designator":"33","latitude":50.0725,"longitude":19.7910}},
            {"runwayId":"TEST-3","sourceEdition":"TEST",
             "le":{"designator":"11"},"he":{"designator":"29"}}
        ]"""
    }
}
