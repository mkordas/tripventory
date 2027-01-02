package io.tripventory.e2e

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.microsoft.playwright.Route
import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * TV-1300. The score comes from the real server. The founder's pages are not published there, so the browser route serves them
 * with the Studio drafts in their real length. Countries, comparison and stops are test patterns, not his history.
 * Studio uses an isolated synthetic authorization/read fixture; never an owner credential or a published write.
 */
class FounderWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `one score names its author and the profile returns to the same place`() = withFailureArtifact {
        serveFounder("", profile())
        page.route({ it.substringBefore('?').endsWith("/api/v1/founder/compare") }) { route -> route.json(comparison()) }
        openPlace(ratedSight("Petra"))
        val place = page.url()
        val byline = page.locator("#founder-byline")
        byline.requireStablePaintedBounds(minimumTargetHeight = 48.0, allowStableNotice = true, reframeOnShift = true, paintReady = { founderLabelInk(it, 0xDEB878) })
        assertThat(byline).hasCount(1)
        assertThat(page.locator("#entity-hero-score")).hasCount(1)
        captureEvidence("founder-score-wide", stable = true)

        byline.clickFounderControl(0xDEB878)
        assertThat(page.locator("#founder-author-sheet")).isVisible()
        page.locator("#founder-author-profile").clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        assertThat(page.getByText(biography.first())).isVisible()
        assertTrue(page.url().endsWith("#/michal"))
        captureEvidence("founder-profile-wide", stable = true)

        page.locator("#founder-compare-open").clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        assertThat(page.locator("#founder-compare-shared")).containsText("Poland")
        assertTrue(page.url().endsWith("#/michal/compare"))
        assertThat(page.locator("#founder-compare-yours")).containsText("Spain")
        assertThat(page.locator("#founder-compare-founder")).containsText("Japan")
        assertThat(page.getByText("Only you see this comparison.", com.microsoft.playwright.Page.GetByTextOptions().setExact(false))).isVisible()
        captureEvidence("founder-compare-wide", stable = true)
        page.locator("#founder-back").clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        page.locator("#founder-compare-open").waitFor()
        assertTrue(page.url().endsWith("#/michal"))
        page.locator("#founder-back").clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        page.locator("#entity-name").waitFor()
        assertEquals(place, page.url(), "Closing the profile returns to the same place")
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `phone shows the founder note once and opens the rest in place`() = withFailureArtifact {
        page.route("**/api/v1/public/web/founder/places/**") { route ->
            val id = route.request().url().substringBefore('?').substringAfterLast('/')
            route.json(json("geoEntityId" to id, "locale" to "en", "texts" to draft("cima-capi"),
                "marks" to list(json("kind" to "FOUNDERS_PICK", "editorial" to true))))
        }
        openPlace(FERRATA)
        val note = page.locator("#founder-take")
        note.scrollComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        note.requireStablePaintedBounds(browserBottomInset = 88.0, allowStableNotice = true, reframeOnShift = true)
        assertThat(note).hasCount(1)
        assertThat(page.getByText(draftText("cima-capi", "VERDICT"))).isVisible()
        assertThat(page.getByText(draftText("cima-capi", "BEST_FOR"))).hasCount(0)
        captureEvidence("founder-note-phone", stable = true)
        val url = page.url()
        page.locator("#founder-take-more").clickFounderControl(0x879CF3, browserBottomInset = 88.0)
        assertThat(page.getByText(draftText("cima-capi", "BEST_FOR"))).hasCount(1)
        assertEquals(url, page.url(), "More text opens without leaving the place")
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `a journey that changed is shown again and only the new choice is copied`() = withFailureArtifact {
        var published = "v1"
        serveFounder("/journeys/lake-garda") { journey(published) }
        val sent = mutableListOf<JsonObject>()
        page.route({ it.substringBefore('?').endsWith("/api/v1/founder/journeys/lake-garda/copy") }) { route ->
            if (route.request().method() != "POST") route.fallback()
            else {
                sent += JsonParser.parseString(route.request().postData()).asJsonObject
                if (sent.size == 1) {
                    published = "v2"
                    route.json(json("message" to "This journey changed.", "conflict" to "FOUNDER_GUIDE_CHANGED"), status = 409)
                } else route.json(json("id" to PLAN, "title" to JOURNEY, "startsOn" to "2027-05-01", "stops" to JsonArray()))
            }
        }
        page.navigate("$webBaseUrl/#/michal/journey/lake-garda")
        assertThat(page.getByText(JOURNEY)).isVisible()
        assertThat(page.getByText("Riva del Garda").first()).isVisible()
        captureEvidence("founder-journey-phone", stable = true)

        page.locator("#founder-copy").clickCompose(minimumStableMillis = 350L)
        page.selectDate("founder-copy-start", "${java.time.Year.now().value + 1}-05-01")
        page.locator("#founder-copy-confirm").clickCompose(minimumStableMillis = 350L)
        page.locator("#founder-copy-changed").waitFor()
        // The browser reports the refusal this test asked for.
        assertTrue(consoleErrors.remove("Failed to load resource: the server responded with a status of 409 (Conflict)"))
        assertThat(page.getByText("Malcesine").first()).isVisible()
        assertEquals("v1", sent.single().get("version").asString, "The server is told which list was on the screen")
        assertEquals(4, sent.single().getAsJsonArray("positions").size())
        assertThat(page.locator("#founder-copy-confirm")).isDisabled()
        page.locator("#founder-copy-changed").scrollComposeIntoView(bottomInset = 0.0, minimumStableMillis = 350L)
        captureEvidence("founder-copy-changed-phone", stable = true)

        page.locator("#founder-copy-stop-2").clickCompose(minimumStableMillis = 350L)
        page.locator("#founder-copy-confirm").clickCompose(minimumStableMillis = 350L)
        page.locator("#founder-copy-done").waitFor()
        assertEquals("v2", sent.last().get("version").asString)
        assertEquals("[2]", sent.last().getAsJsonArray("positions").toString(), "Nothing chosen from the old list is copied")
        assertNotEquals(sent.first().get("requestId"), sent.last().get("requestId"), "A new choice is a new plan")
    }

    @Test
    @Tag("smoke")
    fun `synthetic Studio authorization opens a private draft and local voice controls without writing`() = withFailureArtifact {
        var allowed = false
        var studioReads = 0
        val unexpected = mutableListOf<String>()
        val studioPath = "/api/v1/founder/studio"
        page.route({ it.substringBefore('?').contains(studioPath) }) { route ->
            val path = java.net.URI(route.request().url()).path
            val method = route.request().method()
            when {
                method == "OPTIONS" -> route.resume()
                method == "GET" && path == "$studioPath/access" -> route.json(com.google.gson.JsonPrimitive(allowed))
                method == "GET" && allowed && path == studioPath -> { studioReads++; route.json(studio()) }
                else -> { unexpected += "$method $path"; route.abort() }
            }
        }
        page.navigate("$webBaseUrl/#/michal/studio")
        assertThat(page.locator("#founder-studio-denied")).isVisible()
        assertThat(page.locator("#founder-studio")).hasCount(0)
        assertEquals(0, studioReads)
        allowed = true // Test-only authorization; the real backend is never asked for private owner data.
        page.reload()
        assertThat(page.locator("#founder-studio")).isVisible()
        assertTrue(studioReads > 0)
        assertThat(page.getByText("Everything here is private until you approve and publish it.")).isVisible()
        page.locator("#founder-page-screenshot-draft").clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        assertThat(page.locator("#founder-editor")).isVisible()
        assertThat(page.locator("#founder-field-title")).isVisible()
        assertThat(page.locator("#founder-save")).isDisabled()
        captureEvidence("founder-studio-editor-wide", stable = true)

        // Check the actual browser capability without asking for microphone permission or recording anyone.
        val supported = page.evaluate("""() => {
            if (!globalThis.isSecureContext || typeof MediaRecorder === 'undefined' || !navigator.mediaDevices ||
                typeof navigator.mediaDevices.getUserMedia !== 'function') return false;
            return typeof MediaRecorder.isTypeSupported !== 'function' ||
                ['audio/webm;codecs=opus','audio/mp4','audio/ogg;codecs=opus','audio/webm'].some(x=>MediaRecorder.isTypeSupported(x));
        }""") == true
        if (evidenceRequested("founder-voice-editor-wide")) assertTrue(supported, "Voice evidence requires an actual capable browser")
        if (supported) {
            val voice = page.locator("#founder-voice")
            voice.scrollComposeIntoView(bottomInset = 0.0, minimumStableMillis = 350L)
            assertThat(page.locator("#founder-voice-record")).isVisible()
            assertThat(voice).containsText("The recording stays on this device and is never published.")
            captureEvidence("founder-voice-editor-wide", stable = true)
        } else assertThat(page.locator("#founder-voice")).hasCount(0)
        assertTrue(unexpected.isEmpty(), "Studio fixture must not perform writes or request private owner records: $unexpected")
    }

    @Test
    @Tag("smoke")
    fun `without a published profile the score still explains itself and Explore offers no founder labels`() = withFailureArtifact {
        openPlace(ratedSight("Petra"))
        // The real server has no published founder. The new sheet asks whether a profile
        // exists before showing the link; register only that expected 404, never all 404s.
        page.route({ it.substringBefore('?').endsWith("/api/v1/public/web/founder") }) { route ->
            if (route.request().method() == "GET") expectedNotFoundResourceUrls += route.request().url()
            route.fallback()
        }
        val missing = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/public/web/founder") },
            { page.locator("#founder-byline").clickFounderControl(0xDEB878) },
        )
        assertEquals(404, missing.status())
        assertThat(page.locator("#founder-author-sheet")).isVisible()
        assertThat(page.locator("#founder-author-profile")).hasCount(0)
        page.locator("#founder-author-close").clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        assertThat(page.locator("#founder-take")).hasCount(0)
        page.navigate("$webBaseUrl/#/explore")
        page.locator("#explore-map-screen").waitFor()
        assertThat(page.locator("#founder-filter-strip")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `a shared journey link survives signing in and opens the copy form`() = withFailureArtifact {
        val origin = webBaseUrl.trimEnd('/')
        // The fixture server knows one local traveller and no sign-in, so it gets the requests without the synthetic session.
        page.route({ it.startsWith("$backendBaseUrl/api/") }) { route ->
            route.resume(Route.ResumeOptions().setHeaders(route.request().headers().filterKeys { it != "authorization" }))
        }
        serveFounder("/journeys/lake-garda") { journey("v1") }
        // A synthetic sign-in client turns on the real gate. The page itself still comes from its server.
        page.addInitScript("""new MutationObserver((_, seen) => {
            const client = document.querySelector('meta[name="google-signin-client_id"]');
            if (client) { client.content = 'SYNTH-FOUNDER'; seen.disconnect(); }
        }).observe(document, {childList: true, subtree: true})""")
        var signedIn = false
        page.route("$origin/api/v1/auth/sessions/demo") { route ->
            if (route.request().method() == "POST") signedIn = true
            route.json(json("enabled" to true).apply {
                if (signedIn) {
                    addProperty("accountId", "44444444-4444-4444-8444-444444444444")
                    addProperty("sessionBinding", "55555555-5555-4555-8555-555555555555")
                }
            })
        }
        page.route("**/api/v1/auth/sessions/refresh") { route ->
            if (route.request().method() == "POST") expectedForbiddenResourceUrls += route.request().url()
            route.json(JsonObject(), if (route.request().method() == "POST") 403 else 200)
        }
        page.navigate("$origin/#/michal/journey/lake-garda")
        assertThat(page.locator("#google-sign-in-button")).isVisible()
        assertThat(page.locator("#founder-copy")).hasCount(0)
        page.locator("#demo-code-entry").clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        page.locator("#private-demo-code").fill("synthetic")
        page.locator("#private-demo-dialog button[type=submit]").click()

        assertThat(page.getByText(JOURNEY)).isVisible()
        page.locator("#founder-copy").clickCompose(minimumStableMillis = 350L)
        assertThat(page.locator("#founder-copy-start")).isVisible()
    }

    /** Match the actual labelled action, not merely a stable stale accessibility rectangle. */
    private fun founderLabelInk(image: java.awt.image.BufferedImage, color: Int): Boolean {
        fun matches(value: Int): Boolean = listOf(0, 8, 16).all { shift ->
            kotlin.math.abs(((value shr shift) and 255) - ((color shr shift) and 255)) <= 10
        }
        val width = image.width
        val height = image.height
        // The monogram lives at the very left of the byline. Require the text colour in
        // the middle of the action, across several rows, so a nearby icon is insufficient.
        val rows = (height / 4 until height * 3 / 4).map { y ->
            (width / 5 until width * 4 / 5).count { x -> matches(image.getRGB(x, y)) }
        }
        return rows.count { it >= 2 } >= 4 && rows.sum() >= 16
    }

    private fun Locator.clickFounderControl(color: Int, browserBottomInset: Double = 0.0) {
        check(isEnabled()) { "Founder control is disabled: $this" }
        val target = requireStablePaintedBounds(
            browserBottomInset = browserBottomInset,
            verticalInset = 0.0,
            minimumTargetHeight = 48.0,
            allowStableNotice = true,
            reframeOnShift = true,
            paintReady = { founderLabelInk(it, color) },
        )
        page.mouse().click(target.x + target.width / 2.0, target.y + target.height / 2.0)
    }

    private fun openPlace(id: String) {
        page.navigate("$webBaseUrl/#/explore/$id")
        page.locator("#entity-name").waitFor()
    }

    private fun ratedSight(name: String): String {
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/sights/top-1000") },
        ) { page.navigate(webBaseUrl) }
        val sights = JsonParser.parseString(response.text()).asJsonArray.map { it.asJsonObject }
        return sights.first { it.get("name").asString == name }.get("geoEntityId").asString
    }

    private fun serveFounder(path: String, body: JsonObject) = serveFounder(path) { body }
    private fun serveFounder(path: String, body: () -> JsonObject) =
        page.route({ it.substringBefore('?').endsWith("/api/v1/public/web/founder$path") }) { it.json(body()) }

    private fun Route.json(body: com.google.gson.JsonElement, status: Int = 200) = fulfill(Route.FulfillOptions().setStatus(status).setContentType("application/json")
        .setHeaders(mapOf("Access-Control-Allow-Origin" to webBaseUrl, "Access-Control-Allow-Credentials" to "true",
            "Access-Control-Allow-Headers" to "Authorization, Content-Type, X-Tripventory-Session")).setBody(body.toString()))

    private companion object {
        /** Catalogue identity of Cima Capi, the place the shipped note is about. */
        const val FERRATA = "e8f78341-fcd3-4324-dbd0-c64262c43869"
        const val JOURNEY = "Four days at Lake Garda"
        const val PLAN = "33333333-3333-4333-8333-333333333333"
        val folder = File("../backend/src/main/resources/founder")
        val items = JsonParser.parseString(folder.resolve("draft-pack.json").readText()).asJsonObject.getAsJsonArray("items").map { it.asJsonObject }
        val biography = folder.resolve("starter-biography-en.txt").readText().trim().split("\n\n")

        fun draft(item: String): JsonArray = items.first { it.get("id").asString == item }.getAsJsonObject("texts").getAsJsonArray("en")
        fun draftText(item: String, field: String): String = draft(item).map { it.asJsonObject }.first { it.get("field").asString == field }.get("body").asString

        fun list(vararg items: JsonObject) = JsonArray().apply { items.forEach(::add) }
        fun json(vararg fields: Pair<String, Any>) = JsonObject().apply {
            fields.forEach { (name, value) ->
                when (value) {
                    is Number -> addProperty(name, value)
                    is Boolean -> addProperty(name, value)
                    is com.google.gson.JsonElement -> add(name, value)
                    else -> addProperty(name, value.toString())
                }
            }
        }

        fun profile() = json(
            "locale" to "en",
            "texts" to list(
                json("field" to "HEADLINE", "body" to biography.first()), json("field" to "INTRO", "body" to biography[1]),
                json("field" to "STORY", "body" to biography.subList(2, biography.size - 1).joinToString("\n\n")), json("field" to "CLOSING", "body" to biography.last()),
            ),
            "countries" to list(*listOf("POL" to "Poland", "ITA" to "Italy", "BRA" to "Brazil", "AUS" to "Australia", "JPN" to "Japan", "ZAF" to "South Africa")
                .map { (key, name) -> json("mapKey" to key, "name" to name) }.toTypedArray()),
            "collections" to list(listing("worth-the-detour"), listing("garda-from-above")),
            "stories" to list(listing("three-hours-in-milan")),
        )

        /** The same six public demo map entries, compared with an independent synthetic traveller. */
        fun comparison(): JsonObject {
            fun country(key: String, name: String) = json("mapKey" to key, "name" to name)
            return json(
                "shared" to list(country("POL", "Poland"), country("ITA", "Italy")),
                "onlyYours" to list(country("ESP", "Spain")),
                "onlyFounders" to list(country("AUS", "Australia"), country("BRA", "Brazil"), country("JPN", "Japan"), country("ZAF", "South Africa")),
            )
        }

        /** Read-only test subject; no owner history, credential, attestation or actual draft. */
        fun studio() = json(
            "subjects" to list(json("id" to "77777777-7777-4777-8777-777777777777", "kind" to "STORY", "slug" to "screenshot-draft",
                "revisions" to list(json("id" to "88888888-8888-4888-8888-888888888888", "locale" to "en", "revision" to 1,
                    "state" to "DRAFT", "rowVersion" to 1, "texts" to list(
                        json("field" to "TITLE", "body" to "Synthetic draft — test only"),
                        json("field" to "INTRO", "body" to "A private editing fixture, not a founder statement."),
                        json("field" to "STORY", "body" to "This draft is not published or attached to a real account.")
                    ))))),
            "visitedWithoutTake" to JsonArray(), "visitedWithoutRating" to JsonArray(), "expiringFacts" to JsonArray(),
            "metrics" to JsonArray(), "canPublish" to true,
        )

        private fun listing(item: String) = json("slug" to item, "locale" to "en", "title" to draftText(item, "TITLE"), "intro" to draftText(item, "INTRO"))

        /** The second version has one more town and one place fewer. */
        fun journey(version: String): JsonObject {
            val riva = stop(1, "Riva del Garda", 1, 45.885, 10.843, "1")
            val capi = stop(2, "Cima Capi", 1, 45.874, 10.815, "2")
            val stops = if (version == "v1") arrayOf(riva, capi, stop(3, "Limone sul Garda", 2, 45.813, 10.792, "3"), stop(4, "Madonna della Corona", 4, 45.654, 10.855, "4"))
                else arrayOf(riva, capi, stop(3, "Malcesine", 3, 45.764, 10.809, "5"), stop(4, "Madonna della Corona", 4, 45.654, 10.855, "4"))
            return json("slug" to "lake-garda", "locale" to "en", "title" to JOURNEY, "texts" to JsonArray(), "stops" to list(*stops), "version" to version)
        }

        private fun stop(position: Int, name: String, day: Int, lat: Double, lon: Double, id: String) = json(
            "position" to position, "geoEntityId" to "11111111-1111-4111-8111-11111111111$id", "entityType" to "CITY", "name" to name, "day" to day,
            "point" to json("latitude" to lat, "longitude" to lon),
        )
    }
}
