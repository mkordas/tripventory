package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** End-to-end Web verification for the interactive Country Profile (`#/country/<key>`). */
class CountryProfileWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `Polish compact phone keeps Como warning separate from Italian roaming`() = withFailureArtifact {
        page.setViewportSize(360, 800)
        page.clock().setFixedTime("2027-01-01T12:00:00Z")
        page.navigate("$webBaseUrl/#/settings/language")
        page.locator("#settings-language-pl").tapCompose(bottomInset = 72.0, minimumStableMillis = 300L)
        page.navigate("$webBaseUrl/#/country/ITA")
        val data = page.locator("#cp-mobile")
        assertThat(data).containsText("Internet mobilny", com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(30_000.0))
        data.tapCompose(bottomInset = 96.0, minimumStableMillis = 350L)
        page.locator("#cp-mobile-pl").tapCompose(bottomInset = 32.0, minimumStableMillis = 350L)
        val details = page.locator("#cp-mobile-details")
        assertThat(details).containsText("Zwykle w pakiecie")
        assertThat(details).containsText("W okolicy Como")
        assertThat(page.locator("#cp-mobile-compare")).hasCount(0)
        captureEvidence("country-profile-mobile-como-pl-360", stable = true)
    }

    private val revoked = java.util.concurrent.atomic.AtomicBoolean()
    private val reads = java.util.concurrent.atomic.AtomicInteger()
    private var heldVerification: (() -> Unit)? = null

    private fun openSabaOffers(seller: String = "AIRALO", compare: Boolean = false, japanLink: Boolean = false,
        holdVerification: Boolean = false,
    ) {
        page.clock().setFixedTime("2027-01-01T12:00:00Z")
        page.route("**/api/v1/countries/mobile-offers*") { route ->
            reads.incrementAndGet()
            if (revoked.get()) {
                route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody("[]"))
                return@route
            }
            val until = java.time.Instant.parse("2027-01-02T00:00:00Z").epochSecond
            fun offer(key: String, partner: String) = """
                {"partner":"$partner","sku":"TEST-$key","destinations":["$key"],
                 "url":"https://supplier.example/TEST-$key?lang=pl&sig=A%2FB","gb":3,"days":7,"hotspot":true,
                 "priceMinor":1234,"currency":"PLN","decimals":2,"priceUntil":$until,
                 "linkUntil":$until,"coverageUntil":$until,"availableUntil":$until}
            """.trimIndent()
            val response = Route.FulfillOptions().setContentType("application/json")
                .setBody(listOfNotNull(offer("BONAIRE", "MOBIMATTER"),
                    if (japanLink && reads.get() > 1) null else offer("SABA", seller),
                    if (japanLink) """{"partner":"MOBIMATTER","sku":"TEST-JPN","destinations":["JPN"],
                        "url":"https://supplier.example/TEST-JPN","gb":null,"days":null,"hotspot":null,
                        "priceMinor":null,"currency":null,"decimals":null,"priceUntil":0,
                        "linkUntil":$until,"coverageUntil":$until,"availableUntil":$until}""" else null,
                    if (compare) offer("SABA", "MOBIMATTER").replace("1234,", "1399,") else null)
                    .joinToString(prefix = "[", postfix = "]"))
            if (holdVerification && route.request().url().contains("verify=true")) {
                check(heldVerification == null) { "Concurrent verification requests" }
                heldVerification = { route.fulfill(response) }
            } else route.fulfill(response)
        }
        page.navigate("$webBaseUrl/#/country/SABA")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `a destination link does not count as a second matched package`() = withFailureArtifact {
        val targets = mutableListOf<String>()
        context.route("https://supplier.example/**") { route ->
            targets.add(route.request().url())
            route.fulfill(Route.FulfillOptions().setContentType("text/plain").setBody("Local test destination"))
        }
        openSabaOffers(japanLink = true, holdVerification = true)
        tapMobile("")
        tapMobile("-pl")
        tapMobile("-esim-yes")
        assertThat(page.locator("#cp-mobile-open-AIRALO")).containsText("Airalo")
        tapMobile("-route")
        page.locator("#cp-mobile-add").scrollComposeIntoView(bottomInset = 96.0)
        page.fillCompose("Add destination", "Japan", testTagOverride = "cp-mobile-add")
        tapMobile("-add-JPN")
        assertThat(page.locator("#cp-mobile-link-MOBIMATTER-JPN")).containsText("Japan")
        assertThat(page.locator("#cp-mobile-matched")).containsText("1/2")
        assertThat(page.locator("#cp-mobile-gaps")).containsText("Japan")
        assertThat(page.locator("#cp-mobile-open-AIRALO")).containsText("Saba")
        tapMobile("-ready-1")
        assertThat(page.locator("#cp-mobile-matched")).containsText("2/2")
        assertThat(page.locator("#cp-mobile-link-MOBIMATTER-JPN")).hasCount(0)
        assertThat(page.locator("#cp-mobile-gaps")).hasCount(0)
        tapMobile("-ready-1")
        assertThat(page.locator("#cp-mobile-matched")).containsText("1/2")
        assertThat(page.locator("#cp-mobile-link-MOBIMATTER-JPN")).containsText("Japan")
        check(reads.get() == 1)
        tapMobile("-link-MOBIMATTER-JPN")
        page.waitForCondition { heldVerification != null }
        try {
            assertThat(page.locator("#cp-mobile-open-AIRALO")).isDisabled()
            assertThat(page.locator("#cp-mobile-link-MOBIMATTER-JPN")).isDisabled()
            check(reads.get() == 2 && targets.isEmpty())
        } finally {
            heldVerification?.invoke()
            heldVerification = null
        }
        page.waitForCondition { targets.isNotEmpty() }
        check(targets == listOf("https://supplier.example/TEST-JPN"))
        assertThat(page.locator("#cp-mobile-open-AIRALO")).hasCount(0)
        assertThat(page.locator("#cp-mobile-gaps")).containsText("Saba")
        assertThat(page.locator("#cp-mobile-link-MOBIMATTER-JPN")).containsText("Japan")
        check(reads.get() == 2)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `Saba compares two approved sellers in PLN without a second fetch`() = withFailureArtifact {
        openSabaOffers(compare = true)
        tapMobile("")
        tapMobile("-pl")
        tapMobile("-esim-yes")
        assertThat(page.locator("#cp-mobile-open-AIRALO")).containsText("Airalo")
        assertThat(page.locator("#cp-mobile-choice-1")).containsText("13.99 PLN")
        tapMobile("-choice-1")
        assertThat(page.locator("#cp-mobile-open-MOBIMATTER")).containsText("MobiMatter")
        assertThat(page.locator("#cp-mobile-open-AIRALO")).hasCount(0)
        check(reads.get() == 1)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `Saba verifies and opens only the original signed web destination`() = withFailureArtifact {
        val targets = mutableListOf<String>()
        context.route("https://supplier.example/**") { route ->
            targets.add(route.request().url())
            route.fulfill(Route.FulfillOptions().setContentType("text/plain").setBody("Local test destination"))
        }
        openSabaOffers("MOBIMATTER")
        tapMobile("")
        tapMobile("-pl")
        tapMobile("-esim-yes")
        assertThat(page.locator("#cp-mobile-open-MOBIMATTER")).containsText("MobiMatter")
        check(targets.isEmpty())
        tapMobile("-open-MOBIMATTER")
        page.waitForCondition { targets.isNotEmpty() }
        check(targets == listOf("https://supplier.example/TEST-SABA?lang=pl&sig=A%2FB"))
        check(reads.get() == 2)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `planned data shows destination arrival before departure`() = withFailureArtifact {
        page.clock().setFixedTime("2027-01-01T12:00:00Z")
        val day = LocalDate.of(2027, 1, 21)
        val flight = seedManualFlight("LH1363", "KRK", "FRA", "${day.minusDays(1)}T22:30", "${day}T00:10", status = "PLANNED")
        val id = JsonParser.parseString(flight).asJsonObject.get("id").asString
        page.navigate("$webBaseUrl/#/flights/$id")
        tapMobile("")
        tapMobile("-pl")
        val details = page.locator("#cp-mobile-details")
        assertThat(details).containsText("Germany")
        assertThat(details).containsText(day.format(java.time.format.DateTimeFormatter.ofPattern("MMMM d, uuuu", java.util.Locale.ENGLISH)))
        assertThat(details).containsText("Usually included")
        assertThat(page.locator("#cp-mobile-open-AIRALO")).hasCount(0)
        captureEvidence("mobile-planned-flight-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `counted recent landing shows arrival advice and transit removes it`() = withFailureArtifact {
        page.clock().setFixedTime("2027-01-02T12:00:00Z")
        val day = LocalDate.of(2027, 1, 1)
        val flight = seedManualFlight("LH1363", "KRK", "FRA", "${day.minusDays(1)}T22:30", "${day}T00:10")
        val id = JsonParser.parseString(flight).asJsonObject.get("id").asString
        val path = "/api/v1/flights/$id/country-stay"
        val stay = page.waitForResponse({ response ->
            response.request().method() == "GET" && response.url().substringBefore('?').endsWith(path)
        }) { page.navigate("$webBaseUrl/#/flights/$id") }
        check(stay.ok())
        val landing = JsonParser.parseString(stay.text()).asJsonObject
        check(landing.get("counted").asBoolean && landing.get("countryMapKey").asString == "DEU")
        check(landing.get("arrivedOn").asString == day.toString())
        assertThat(page.locator("#flight-detail-stay-counted")).containsText("Germany")
        tapMobile("")
        tapMobile("-pl")
        val details = page.locator("#cp-mobile-details")
        assertThat(details).containsText("Germany")
        assertThat(details).containsText(day.format(java.time.format.DateTimeFormatter.ofPattern("MMMM d, uuuu", java.util.Locale.ENGLISH)))
        assertThat(details).containsText("Usually included")
        assertThat(page.locator("#cp-mobile-open-AIRALO")).hasCount(0)
        captureEvidence("mobile-completed-arrival-phone", stable = true)
        page.keyboard().press("Escape")
        assertThat(details).hasCount(0)
        val transit = page.locator("#flight-stay-override-transit")
        transit.scrollComposeIntoView(bottomInset = 96.0, minimumStableMillis = 350L)
        val changed = page.waitForResponse({ response ->
            response.request().method() == "PUT" && response.url().substringBefore('?').endsWith(path)
        }) { transit.clickCompose(requireWholeBounds = true) }
        check(changed.ok())
        assertThat(page.locator("#flight-detail-stay-counted")).hasCount(0)
        assertThat(page.locator("#cp-mobile")).hasCount(0)
        val reset = page.locator("#flight-stay-override-auto")
        reset.scrollComposeIntoView(bottomInset = 96.0, minimumStableMillis = 350L)
        reset.clickCompose(requireWholeBounds = true)
        assertThat(page.locator("#flight-detail-stay-counted")).isVisible()
        assertThat(page.locator("#cp-mobile")).isVisible()
        // A genuine older counted landing remains in history, but is no longer an arrival prompt.
        page.clock().setFixedTime("2027-01-03T12:00:00Z")
        page.reload()
        assertThat(page.locator("#flight-detail-stay-counted")).isVisible()
        assertThat(page.locator("#cp-mobile")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `public Saba profile keeps Polish warnings readable with double text`() = withFailureArtifact {
        page.setViewportSize(360, 800)
        page.navigate("$backendBaseUrl/pl/countries")
        page.locator("a[href='/pl/countries/saba']").first().click()
        val advice = page.locator("section.story-section:has(h2:text('Internet mobilny'))")
        assertThat(advice).containsText("Bonaire")
        assertThat(advice.locator("a")).hasCount(1)
        advice.evaluate("""section => {
            const elements = Array.from(section.querySelectorAll('h2,p,a'))
            const sizes = elements.map(e => parseFloat(getComputedStyle(e).fontSize))
            elements.forEach((e,i) => { e.style.fontSize = (sizes[i]*2)+'px' })
            window.scrollTo({top:window.scrollY+section.getBoundingClientRect().top-80,behavior:'instant'})
        }""")
        check(advice.evaluate("e => e.scrollWidth <= e.clientWidth && parseFloat(getComputedStyle(e.querySelector('p')).fontSize) >= 26") == true)
        captureEvidence("mobile-public-saba-pl-360", stable = true)
    }

    private fun tapMobile(tag: String) {
        val control = page.locator("#cp-mobile$tag")
        control.scrollComposeIntoView(bottomInset = 88.0, minimumStableMillis = 350L)
        control.clickCompose(requireWholeBounds = true)
    }

    private fun assertVisibleOffer(height: Int) {
        val cta = page.locator("#cp-mobile-open-AIRALO")
        val disclosure = requireNotNull(page.locator("#cp-mobile-disclosure-AIRALO").boundingBox())
        val box = requireNotNull(cta.boundingBox())
        check(disclosure.y >= 0 && disclosure.height > 0 && disclosure.y + disclosure.height <= box.y + 1)
        check(box.height > 0 && box.y + box.height <= height - 48)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `Saba keeps the affiliate disclosure and action above the compact phone fold`() = withFailureArtifact {
        page.setViewportSize(360, 800)
        openSabaOffers()
        tapMobile("")
        tapMobile("-pl")
        assertThat(page.locator("#cp-mobile-details")).containsText("Bonaire alone is insufficient")
        tapMobile("-esim-yes")
        assertThat(page.locator("#cp-mobile-open-AIRALO")).containsText("Airalo")
        assertThat(page.locator("#cp-mobile-disclosure-AIRALO")).containsText("commission")
        assertVisibleOffer(800)
        captureEvidence("country-profile-mobile-first-360", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `Saba requires explicit product evidence and a compatible device`() = withFailureArtifact {
        openSabaOffers()
        tapMobile("")
        tapMobile("-pl")
        val details = page.locator("#cp-mobile-details")
        assertThat(details).containsText("Bonaire alone is insufficient")
        captureEvidence("country-profile-mobile-risk-phone", stable = true)
        tapMobile("-esim-no")
        assertThat(page.locator("#cp-mobile-compare")).hasCount(0)
        check(reads.get() == 0)
        tapMobile("-esim-yes")
        val cta = page.locator("#cp-mobile-open-AIRALO")
        assertThat(cta).containsText("Airalo")
        assertThat(details).containsText("3 GB · 7 days")
        assertThat(page.locator("#cp-mobile-open-MOBIMATTER")).hasCount(0)
        assertThat(page.locator("#cp-mobile-details")).containsText("12.34 PLN")
        check(reads.get() == 1)
        cta.scrollComposeIntoView(bottomInset = 96.0, minimumStableMillis = 250L)
        captureEvidence("country-profile-mobile-saba-phone", stable = true)
        tapMobile("-route")
        page.locator("#cp-mobile-add").scrollComposeIntoView(bottomInset = 96.0)
        page.fillCompose("Add destination", "Japan", testTagOverride = "cp-mobile-add")
        tapMobile("-add-JPN")
        val gap = page.locator("#cp-mobile-gaps")
        assertThat(gap).containsText("No verified offer for Japan")
        assertThat(cta).containsText("Saba")
        val summary = page.locator("#cp-mobile-matched")
        assertThat(summary).containsText("1/2")
        page.locator("#cp-mobile-sim").scrollComposeIntoView(minimumStableMillis = 300L)
        cta.scrollComposeIntoView(bottomInset = 96.0, minimumStableMillis = 300L)
        check(requireNotNull(summary.boundingBox()).y >= 0)
        check(requireNotNull(gap.boundingBox()).y >= 0)
        assertVisibleOffer(844)
        captureEvidence("country-profile-mobile-partial-phone", stable = true)
        tapMobile("-gb-5")
        assertThat(cta).hasCount(0)
        check(reads.get() == 1)
        tapMobile("-gb-1")
        assertThat(cta).containsText("Airalo")
        revoked.set(true)
        tapMobile("-open-AIRALO")
        assertThat(cta).hasCount(0)
        assertThat(details).containsText("No verified match")
        check(reads.get() == 2)
        page.locator("#cp-mobile-sim").scrollComposeIntoView()
        captureEvidence("country-profile-mobile-revoked-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `Saba without a partner keeps the itinerary editable`() = withFailureArtifact {
        page.clock().setFixedTime("2027-01-01T12:00:00Z")
        page.navigate("$webBaseUrl/#/country/SABA")
        val card = page.locator("#cp-mobile")
        card.scrollComposeIntoView(bottomInset = 96.0)
        card.clickCompose(requireWholeBounds = true)
        page.locator("#cp-mobile-pl").clickCompose(requireWholeBounds = true)
        page.locator("#cp-mobile-esim-yes").clickCompose(requireWholeBounds = true)
        assertThat(page.locator("#cp-mobile-details")).containsText("No verified match")
        captureEvidence("country-profile-mobile-no-partner-phone", stable = true)
        page.locator("#cp-mobile-route").clickCompose(requireWholeBounds = true)
        assertThat(page.locator("#cp-mobile-add")).hasCount(1)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `country profile opens directly on phone, switches tabs, toggles checklist and opens landing view`() = withFailureArtifact {
        stubFreshFxFixture()
        page.navigate("$webBaseUrl/#/country/ISL")
        val screen = page.locator("#country-profile-screen")
        screen.waitFor()
        assertThat(page.locator("#cp-score-value")).isVisible()
        assertThat(screen).containsText("4–14 days")
        assertThat(page.locator("#cp-plan-cta")).hasCount(0)
        assertThat(page.locator("#cp-tile-power")).containsText("230 V")
        captureEvidence("country-profile-isl-phone")

        val tabs = page.locator("#cp-tabs")
        tabs.scrollComposeIntoView(bottomInset = 32.0)
        val container = checkNotNull(tabs.boundingBox())
        for (key in listOf("overview", "plan", "atlas", "my-story")) {
            val tab = page.locator("#cp-tab-$key")
            assertThat(tab).isVisible()
            val bounds = checkNotNull(tab.boundingBox())
            check(bounds.x >= container.x - 1 && bounds.x + bounds.width <= container.x + container.width + 1 && bounds.height >= 43.0) {
                "Country navigation tab $key is clipped or too small"
            }
        }
        page.locator("#cp-tab-plan").clickCompose()
        assertThat(page.locator("#cp-tile-entry")).hasCount(0)
        page.locator("#cp-tab-overview").clickCompose()
        assertThat(page.locator("#cp-fx-card")).isVisible()
        // en-GB browser: citizenship is assumed until the traveller chooses one.
        assertThat(page.locator("#cp-tile-entry")).containsText("Assumed GB")

        val water = page.locator("#cp-tile-water")
        water.clickCompose(requireWholeBounds = true)
        assertThat(page.locator("#cp-detail")).containsText("Cold mains water")
        val close = page.locator("#cp-detail-close")
        assertThat(close).isVisible()
        page.keyboard().press("Escape")
        assertThat(page.locator("#cp-detail")).hasCount(0)
        val mobile = page.locator("#cp-mobile")
        mobile.scrollComposeIntoView(bottomInset = 96.0)
        mobile.clickCompose(requireWholeBounds = true)
        val polish = page.locator("#cp-mobile-pl")
        polish.clickCompose(requireWholeBounds = true)
        val expectedMobile = if (LocalDate.now(ZoneOffset.UTC).plusDays(2) > LocalDate.of(2027, 3, 31))
            "Rules need updating" else "Usually included"
        assertThat(page.locator("#cp-mobile-details")).containsText(expectedMobile)
        captureEvidence("country-profile-mobile-isl-phone", stable = true)
        page.keyboard().press("Escape")
        assertThat(page.locator("#cp-mobile-details")).hasCount(0)
        assertThat(mobile).containsText(expectedMobile)
        val checklist = page.locator("#cp-checklist-toggle")
        checklist.scrollComposeIntoView(bottomInset = 32.0)
        checklist.clickCompose()
        val entryCheck = page.locator("#cp-check-entry-docs")
        entryCheck.scrollComposeIntoView(bottomInset = 32.0)
        val before = entryCheck.getAttribute("aria-checked")
        val response = page.waitForResponse({ it.url().endsWith("/checklist/entry-docs") && it.request().method() == "PUT" }) {
            entryCheck.clickCompose()
        }
        check(response.ok()) { "Checklist save failed: ${response.status()}" }
        val after = if (before == "true") "false" else "true"
        assertThat(entryCheck).hasAttribute("aria-checked", after)
        page.reload()
        assertThat(page.locator("#country-profile-screen")).isVisible()
        checklist.scrollComposeIntoView(bottomInset = 32.0)
        checklist.clickCompose()
        assertThat(page.locator("#cp-check-entry-docs")).hasAttribute("aria-checked", after)

        page.locator("#cp-open-landing").scrollComposeIntoView(bottomInset = 32.0)
        page.locator("#cp-open-landing").clickCompose(requireWholeBounds = true, minimumStableMillis = 250L)
        page.waitForCondition { page.url().endsWith("#/country/ISL/landing") }
        assertThat(page.locator("#cp-landing-view")).isVisible()
        assertThat(page.locator("#cp-emergency-numbers")).containsText("112")
        assertThat(page.locator("#cp-tabs")).hasCount(0)
        assertThat(page.locator("#cp-fx-card")).containsText("NBP")
        assertThat(page.locator("#cp-fx-card")).containsText("Divide by 30")
        assertThat(page.locator("#cp-fx-card")).containsText("300 ISK ≈ 10 PLN")
        captureEvidence("country-profile-landing-phone")
        val fxToggle = page.locator("#cp-fx-card")
        assertThat(fxToggle).hasAttribute("role", "button")
        // Real activation establishes Compose focus; DOM .focus() alone does not.
        fxToggle.clickCompose(requireWholeBounds = true)
        assertThat(fxToggle).containsText("9.81 PLN")
        page.locator("#cp-fx-card").scrollComposeIntoView(bottomInset = 32.0, minimumStableMillis = 250L)
        captureEvidence("country-profile-currency-phone")
        page.keyboard().press("Space")
        assertThat(page.locator("#cp-fx-input")).hasCount(0)
        page.keyboard().press("Enter")
        assertThat(page.locator("#cp-fx-input")).isVisible()
        assertThat(fxToggle).containsText("9.81 PLN")
        page.locator("#cp-emergency-numbers").scrollComposeIntoView(bottomInset = 32.0)
        page.locator("#cp-emergency-numbers").clickCompose()
        assertThat(page.locator("#cp-emergency-numbers")).containsText("Official emergency guidance")
        page.locator("#cp-emergency-numbers").scrollComposeIntoView(bottomInset = 32.0, minimumStableMillis = 250L)
        captureEvidence("country-profile-emergency-phone")

    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `country quick visit consent preserves preferences changed in another session`() = withFailureArtifact {
        fun preferences(json: String): com.google.gson.JsonObject {
            val response = httpClient.send(
                backendRequest("/api/v1/countries/preferences").header("Content-Type", "application/json")
                    .PUT(java.net.http.HttpRequest.BodyPublishers.ofString(json)).build(),
                java.net.http.HttpResponse.BodyHandlers.ofString(),
            )
            check(response.statusCode() == 200) { "Could not set fixture preferences: ${response.statusCode()}" }
            return com.google.gson.JsonParser.parseString(response.body()).asJsonObject
        }
        fun selected(progress: com.google.gson.JsonObject) = progress.getAsJsonArray("categoryProgress")
            .map { it.asJsonObject }.filter { it["included"].asBoolean }.map { it["code"].asString }.toSet()

        preferences("""{"includedCategoryCodes":["UN_MEMBER_STATE"],"allowManualCountryMarking":false}""")
        page.navigate("$webBaseUrl/#/country/ISL")
        assertThat(page.locator("#country-profile-screen")).isVisible()
        val toggle = page.locator("#cp-add-visit-toggle")
        toggle.scrollComposeInMainList(browserBottomInset = 72.0, minimumStableMillis = 350L)
        toggle.tapComposeInMainList(browserBottomInset = 72.0, minimumStableMillis = 350L)
        val consent = page.locator("#cp-visit-enable-manual")
        consent.scrollComposeInMainList(browserBottomInset = 72.0, minimumStableMillis = 350L)
        assertThat(consent).isVisible()
        // The date is visible before consent; cancelling must not grant or log anything.
        val whenField = page.locator("#cp-visit-when")
        assertThat(whenField).containsText("Some time in the past")
        val close = page.locator("#cp-visit-close")
        val beforeConsent = mutableListOf<String>()
        page.onRequest { request ->
            if ((request.method() == "PUT" && request.url().endsWith("/api/v1/countries/preferences")) ||
                (request.method() == "POST" && request.url().substringBefore('?').endsWith("/api/v1/visits"))) beforeConsent += request.method()
        }
        close.tapComposeInMainList(browserBottomInset = 72.0, minimumStableMillis = 350L)
        assertThat(page.locator("#cp-visit-composer")).hasCount(0)
        check(beforeConsent.isEmpty()) { "Cancel must never grant consent or create a visit" }
        toggle.tapComposeInMainList(browserBottomInset = 72.0, minimumStableMillis = 350L)
        assertThat(whenField).containsText("Some time in the past")
        consent.scrollComposeInMainList(browserBottomInset = 72.0, minimumStableMillis = 350L)
        captureEvidence("country-profile-visit-consent-phone", stable = true)

        // Another session changes the counting universe while the consent UI is already open.
        val current = preferences("""{"includedCategoryCodes":["UN_MEMBER_STATE","UK_CONSTITUENT_COUNTRY"],"transitThresholdMinutes":180}""")
        val visitBodies = mutableListOf<com.google.gson.JsonObject>()
        val visitOperationIds = mutableListOf<String>()
        val visitResponses = mutableListOf<Int>()
        page.onResponse { response ->
            if (response.request().method() == "POST" && response.url().substringBefore('?').endsWith("/api/v1/visits")) {
                visitResponses += response.status()
            }
        }
        page.onRequest { request ->
            if (request.method() == "POST" && request.url().substringBefore('?').endsWith("/api/v1/visits")) {
                visitBodies += com.google.gson.JsonParser.parseString(request.postData()).asJsonObject
                visitOperationIds += java.net.URI(request.url()).rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("clientMutationId=") }.orEmpty().substringAfter('=', "")
            }
        }
        val response = page.waitForResponse({ it.request().method() == "PUT" && it.url().endsWith("/api/v1/countries/preferences") }) {
            consent.tapComposeInMainList(browserBottomInset = 72.0, minimumStableMillis = 350L)
        }
        check(response.ok()) { "Manual marking consent failed: ${response.status()}" }
        val payload = com.google.gson.JsonParser.parseString(response.request().postData()).asJsonObject
        check(!payload.has("includedCategoryCodes") || payload["includedCategoryCodes"].isJsonNull)
        val saved = com.google.gson.JsonParser.parseString(response.text()).asJsonObject
        check(saved["allowManualCountryMarking"].asBoolean && selected(saved) == selected(current))
        check(saved["transitThresholdMinutes"].asInt == 180)
        page.waitForCondition { visitResponses.isNotEmpty() }
        check(visitResponses.size == 1 && visitResponses.single() in 200..299)
        check(visitBodies.size == 1 && visitBodies.single()["precision"].asString == "UNKNOWN")
        check(visitOperationIds.single().isNotBlank()) { "Manual country visit must carry a durable operation ID" }
        assertThat(page.locator("#cp-visit-composer")).hasCount(0)
        assertThat(page.locator("#cp-add-visit-toggle")).containsText("Add another visit")
        page.reload()
        assertThat(page.locator("#cp-add-visit-toggle")).containsText("Add another visit")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `Pitcairn police contact expands to a formatted dial action without inventing ambulance or fire contacts`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/country/PCN/landing")
        assertThat(page.locator("#cp-landing-view")).isVisible()
        val emergency = page.locator("#cp-emergency-numbers")
        assertThat(emergency).containsText("Police: 984 0141")
        val police = page.locator("#cp-emergency-dial-police")
        assertThat(police).hasCount(0)
        emergency.scrollComposeIntoView(bottomInset = 32.0)
        emergency.clickCompose(requireWholeBounds = true)
        assertThat(police).isVisible()
        assertThat(police).hasText("Police: 984 0141")
        assertThat(police).hasAttribute("role", "button")
        assertThat(page.locator("#cp-emergency-dial-general")).hasCount(0)
        assertThat(page.locator("#cp-emergency-dial-ambulance")).hasCount(0)
        assertThat(page.locator("#cp-emergency-dial-fire")).hasCount(0)
        police.scrollComposeIntoView(bottomInset = 32.0, minimumStableMillis = 250L)
        // Never activate an emergency dial action in an automated browser test.
        captureEvidence("country-profile-pcn-emergency-phone")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `Japan shows the local electrical supply and separate emergency services`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/country/JPN")
        assertThat(page.locator("#country-profile-screen")).containsText("Japan")
        assertThat(page.locator("#cp-score-value")).isVisible()
        assertThat(page.locator("#cp-tile-power")).containsText("100 V")
        assertThat(page.locator("#cp-native-name")).hasText("日本")
        assertThat(page.locator("#cp-decision-line")).containsText("Sights rated 9+: 2")
        captureEvidence("country-profile-jpn-phone", stable = true)
        val languages = page.locator("#cp-tile-languages")
        languages.scrollComposeInMainList(browserBottomInset = 32.0, minimumStableMillis = 350L)
        val painted = languages.requireStablePaintedBounds(browserBottomInset = 32.0, verticalInset = 0.0,
            allowStableNotice = true, reframeOnShift = true, paintReady = ::hasPaintedLanguageBars)
        check(languages.isEnabled()) { "The language tile must be enabled" }
        page.mouse().click(painted.x + painted.width / 2.0, painted.y + painted.height / 2.0)
        val languageDetail = page.locator("#cp-detail")
        assertThat(languageDetail).containsText("こんにちは")
        assertThat(languageDetail).containsText("助けてください")
        captureEvidence("country-profile-jpn-native-phrase-phone", stable = true)
        page.keyboard().press("Escape")
        assertThat(languageDetail).hasCount(0)
        val emergency = page.locator("#cp-emergency-numbers")
        emergency.scrollComposeIntoView(bottomInset = 32.0)
        assertThat(emergency).containsText("Police: 110")
        assertThat(emergency).containsText("Ambulance: 119")
        assertThat(emergency).containsText("Fire: 119")

    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `citizenship enables conditional Dhaka advice only after saving`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/settings/personal-fit")
        val traveller = page.locator("#traveller-settings-section")
        assertThat(page.locator("#settings-fit-currency-usd")).hasCount(0)
        assertThat(page.locator("#ts-field-currency")).containsText("Home currency")
        val home = page.locator("#ts-field-home")
        home.clickCompose(requireWholeBounds = true, minimumStableMillis = 250L)
        page.locator("#ts-home-POL").clickCompose(requireWholeBounds = true)
        assertThat(home).containsText("Poland")
        val citizenship = page.locator("#ts-field-passport")
        citizenship.scrollComposeIntoView(bottomInset = 32.0)
        assertThat(citizenship).containsText("GB · default")
        traveller.scrollComposeIntoView(bottomInset = 32.0)
        captureEvidence("country-profile-settings-phone")
        citizenship.clickCompose()
        val polish = page.locator("#ts-passport-PL")
        polish.scrollComposeIntoView(bottomInset = 32.0)
        polish.clickCompose()
        val save = page.locator("#ts-save")
        save.scrollComposeIntoView(bottomInset = 32.0)
        save.clickCompose()
        assertThat(traveller).containsText("✓ Saved")
        save.scrollComposeIntoView(bottomInset = 32.0, minimumStableMillis = 250L)
        captureEvidence("country-profile-settings-saved-phone")

        // Citizenship is explicitly selected before testing the conditional rule.
        page.navigate("$webBaseUrl/#/country/BGD")
        assertThat(page.locator("#country-profile-screen")).containsText("Bangladesh")
        assertThat(page.locator("#cp-fx-card")).containsText("NBP")
        val entry = page.locator("#cp-tile-entry")
        entry.scrollComposeIntoView(bottomInset = 32.0)
        assertThat(entry).containsText("Dhaka")
        assertThat(entry).containsText("PL")
        assertThat(entry).not().containsText("Assumed")
        val clockBounds = checkNotNull(page.locator("#cp-tile-clock").boundingBox())
        val visaBounds = checkNotNull(entry.boundingBox())
        check(kotlin.math.abs(clockBounds.height - visaBounds.height) < 1.0)
        assertThat(page.locator("#country-entry-caveat")).hasCount(0)
        val units = page.locator("#cp-measurement-units")
        units.scrollComposeIntoView(bottomInset = 32.0)
        val stripBounds = checkNotNull(units.boundingBox())
        repeat(5) { index ->
            val unit = page.locator("#cp-unit-$index")
            assertThat(unit).isVisible()
            val bounds = checkNotNull(unit.boundingBox())
            check(bounds.x >= stripBounds.x - 1 && bounds.x + bounds.width <= stripBounds.x + stripBounds.width + 1) {
                "Unit $index overflows the measurement strip"
            }
        }
        entry.scrollComposeIntoView(bottomInset = 32.0)
        captureEvidence("country-profile-bgd-entry-phone")
        entry.clickCompose(requireWholeBounds = true, minimumStableMillis = 250L)
        assertThat(page.locator("#country-entry-caveat")).containsText("Dhaka")
        val source = page.locator("#country-entry-official-source")
        assertThat(source).isVisible()
        source.scrollComposeIntoView(bottomInset = 32.0, minimumStableMillis = 250L)
        captureEvidence("country-profile-bgd-detail-phone")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `offline country arrival preserves the last saved non-PLN home currency`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/settings/personal-fit")
        val traveller = page.locator("#traveller-settings-section")
        val currency = page.locator("#ts-field-currency")
        currency.scrollComposeIntoView(bottomInset = 32.0)
        currency.clickCompose(requireWholeBounds = true, minimumStableMillis = 250L)
        val euro = page.locator("#ts-currency-EUR")
        euro.scrollComposeIntoView(bottomInset = 32.0)
        euro.clickCompose(requireWholeBounds = true)
        assertThat(currency).containsText("EUR")
        val save = page.locator("#ts-save")
        save.scrollComposeIntoView(bottomInset = 32.0)
        save.clickCompose()
        assertThat(traveller).containsText("✓ Saved")
        assertThat(page.locator("#settings-personal-fit-section")).containsText("Entry budget · EUR")

        // Simulate unavailable authenticated settings and profile without touching
        // the packaged public arrival resources or persisted local preferences.
        val offlinePaths = listOf("/api/v1/settings/traveller", "/api/v1/countries/ISL/profile")
        val expectedUrls = mutableListOf<String>()
        val expectedConsole = "Failed to load resource: net::ERR_INTERNET_DISCONNECTED"
        val consoleBeforeOffline = consoleErrors.count { it == expectedConsole }
        val disconnectedConsoleUrls = mutableListOf<String>()
        page.onConsoleMessage { message ->
            if (message.type() == "error" && message.text() == expectedConsole) {
                disconnectedConsoleUrls += message.location().replace(Regex(":\\d+:\\d+$"), "")
            }
        }
        for (path in offlinePaths) {
            page.route("**$path") { route ->
                check(route.request().method() == "GET") { "Offline test must not intercept mutations" }
                expectedUrls += route.request().url()
                route.abort("internetdisconnected")
            }
        }
        var offlineFxRequests = 0
        page.route("**/api/v1/countries/fx/rates*") { route ->
            offlineFxRequests += 1
            if (route.request().method() == "GET") route.abort("internetdisconnected") else route.resume()
        }
        page.navigate("$webBaseUrl/#/country/ISL/landing")
        assertThat(page.locator("#cp-landing-view")).containsText("Offline · bundled data")
        val fx = page.locator("#cp-fx-card")
        assertThat(fx).containsText("ISK → EUR")
        assertThat(fx).containsText("Rate unavailable")
        assertThat(page.locator("#cp-fx-rule")).hasCount(0)
        assertThat(page.locator("#cp-fx-input")).hasCount(0)
        fx.scrollComposeIntoView(bottomInset = 32.0, minimumStableMillis = 250L)
        captureEvidence("country-profile-offline-currency-phone")
        val data = page.locator("#cp-mobile")
        data.scrollComposeIntoView(bottomInset = 96.0, minimumStableMillis = 250L)
        assertThat(data).containsText("Keep data roaming off")
        captureEvidence("country-profile-mobile-offline-phone", stable = true)
        check(offlineFxRequests == 0) { "Offline arrival attempted an FX request" }

        // These are deliberate failed GETs, not browser regressions. Require
        // exact request diagnostics and console source URLs must match;
        // never allow unrelated network, page or console failures.
        page.waitForCondition {
            offlinePaths.all { path -> expectedUrls.any { it.endsWith(path) } } &&
                expectedUrls.groupingBy { it }.eachCount().all { (url, count) ->
                    failedApiRequests.count { it == "GET $url: net::ERR_INTERNET_DISCONNECTED" } == count &&
                        disconnectedConsoleUrls.count { it == url } == count
                } &&
                consoleErrors.count { it == expectedConsole } >= consoleBeforeOffline + expectedUrls.size
        }
        check(offlineFxRequests == 0) { "Offline arrival attempted an FX request" }
        for (url in expectedUrls) {
            val failure = "GET $url: net::ERR_INTERNET_DISCONNECTED"
            check(failedApiRequests.remove(failure)) { "Missing intentional request failure" }
            val index = consoleErrors.indexOfLast { it == expectedConsole }
            check(index >= 0) { "Missing intentional browser network error" }
            consoleErrors.removeAt(index)
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `country opened as a place shows the same premium profile with TP, places and check-in`() = withFailureArtifact {
        enableManualCountryMarking()
        val countries = httpClient.send(
            backendRequest("/api/v1/countries").header("Accept-Language", "en").GET().build(),
            java.net.http.HttpResponse.BodyHandlers.ofString(),
        )
        val id = com.google.gson.JsonParser.parseString(countries.body()).asJsonObject.getAsJsonArray("countries")
            .map { it.asJsonObject }.single { it["mapKey"].asString == "SABA" }["geoEntityId"].asString

        fun openSaba(key: String, action: () -> Unit) {
            val response = page.waitForResponse(
                { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/countries/$key/profile") },
                { action() },
            )
            check(response.ok()) { "Saba profile failed: ${response.status()}" }
            val profile = JsonParser.parseString(response.text()).asJsonObject
            check(profile["mapKey"].asString == "SABA" && profile["geoEntityId"].asString == id) {
                "Both Saba routes must resolve to the same country"
            }
        }
        openSaba(id) { page.navigate("$webBaseUrl/#/explore/$id?overviewRoot=$id") }
        assertThat(page.locator("#country-profile-screen")).isVisible()
        assertThat(page.locator("#cp-name")).hasText("Saba")
        assertThat(page.locator("#cp-back-button")).hasText("Overview")
        assertThat(page.locator("#entity-tp")).containsText("TP")
        assertThat(page.locator("#entity-card")).hasCount(0)
        assertThat(page.locator("#cp-tile-power")).isVisible()
        assertThat(page.locator("#cp-tile-water")).isVisible()
        captureEvidence("country-profile-saba-phone")
        val parents = page.locator("#entity-parents")
        parents.scrollComposeIntoView(bottomInset = 32.0)
        assertThat(parents).containsText("Netherlands")
        captureEvidence("country-profile-saba-places-phone")

        assertThat(page.locator("#entity-mark-visited")).hasCount(0)
        page.locator("#cp-add-visit-toggle").clickComposeInMainList()
        val receipt = page.waitForResponse({ it.request().method() == "POST" && it.url().substringBefore('?').endsWith("/api/v1/visits") }) {
            // The opening composer scrolls itself into view after a pause, which could move the button away from the pointer.
            page.locator("#cp-visit-save").clickComposeInMainList(minimumStableMillis = 350L)
        }
        check(receipt.ok()) { "Country visit failed: ${receipt.status()}" }
        val moment = page.locator("#ink-in-moment")
        assertThat(page.locator("#entity-notice")).isVisible()
        if (moment.count() > 0) moment.locator("#ink-in-continue").clickCompose()
        assertThat(page.locator("#cp-add-visit-toggle")).containsText("Add another visit")
        page.locator("#cp-tab-my-story").clickComposeInMainList()
        assertThat(page.locator("#entity-visit")).hasCount(1)
        assertThat(page.locator("#entity-share-video")).hasCount(1)
        captureEvidence("country-profile-saba-story-phone")

        // Leave the current entity route first so the 250 ms hash poller applies
        // /country/SABA/my-story before assertions and clicks run.
        page.navigate("$webBaseUrl/#/overview")
        assertThat(page.locator("#entity-share-video")).hasCount(0)
        // The keyed address is the same page over the same visits.
        openSaba("SABA") { page.navigate("$webBaseUrl/#/country/SABA/my-story") }
        // The entity route also has the same visit and share controls. Wait for the keyed profile.
        assertThat(page.locator("#cp-back-button")).hasAccessibleName("Back")
        page.locator("#cp-tab-my-story[aria-selected=true]").waitFor()
        assertThat(page.locator("#entity-tp")).isVisible()
        assertThat(page.locator("#entity-visit")).hasCount(1)
        val share = page.locator("#entity-share-video")
        assertThat(share).hasCount(1)
        // On the keyed route, the mirror can expose the share action while the actual
        // phone canvas is still at the profile header. Confirm a real gutter scroll
        // changed the painted page and the semantic rectangle before admitting the click.
        share.advancePaintedList(320.0)
        val target = share.requirePaintedStoryShare()
        val facts = page.waitForResponse(
            { it.request().method() == "GET" && "/api/v1/motion/export-facts?" in it.url() && "ref=$id" in it.url() },
            { page.touchscreen().tap(target.x + target.width / 2.0, target.y + target.height / 2.0) },
        )
        check(facts.ok()) { "Country story facts returned HTTP ${facts.status()}" }
        val selection = com.google.gson.JsonParser.parseString(facts.text()).asJsonObject.getAsJsonObject("snapshot").getAsJsonArray("facts")
        check(selection.size() == 1 && selection[0].asJsonObject["labelKey"].asString == "motion.fact.selectedPlaces" &&
            selection[0].asJsonObject.getAsJsonObject("value")["n"].asInt == 1) { "Story must contain only the selected country" }
        page.locator("#wrapped-tab-video[aria-selected=true]").waitFor()
        page.locator("#motion-play").waitFor()
        openSaba("SABA") { page.locator("#wrapped-back").tapComposeInMainList(minimumStableMillis = 250L) }
        page.waitForCondition { page.url().endsWith("#/country/SABA/my-story") }
        assertThat(page.locator("#entity-visit")).hasCount(1)
    }

    @Test
    @Tag("smoke")
    fun `country profile renders wide editorial split layout on desktop`() = withFailureArtifact {
        stubFreshFxFixture()
        page.navigate("$webBaseUrl/#/country/ISL")
        assertThat(page.locator("#country-profile-screen")).isVisible()
        assertThat(page.locator("#cp-score-value")).isVisible()
        assertThat(page.locator("#cp-fx-card")).containsText("NBP")
        captureEvidence("country-profile-isl-wide")
        val data = page.locator("#cp-mobile")
        data.scrollComposeIntoView()
        data.clickCompose(requireWholeBounds = true)
        page.locator("#cp-mobile-pl").clickCompose(requireWholeBounds = true)
        page.locator("#cp-mobile-onboard").clickCompose(requireWholeBounds = true)
        assertThat(page.locator("#cp-mobile-details")).containsText("flight mode")
        assertThat(page.locator("#cp-mobile-esim-yes")).hasCount(0)
        captureEvidence("country-profile-mobile-onboard-wide", stable = true)
        page.locator("#cp-mobile-sim").clickCompose(requireWholeBounds = true)
        page.locator("#cp-mobile-reset").clickCompose(requireWholeBounds = true)
        assertThat(page.locator("#cp-mobile-details")).containsText("Do you use a Polish SIM?")
        page.keyboard().press("Escape")
        assertThat(page.locator("#cp-mobile-details")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `water safety shows the Vatican caveat and regional uncertainty on a phone`() = withFailureArtifact {
        // Pin only the browser's evaluation date inside the reviewed guidance window.
        // The real source-backed catalogue response remains unmodified.
        page.clock().setFixedTime("2026-12-31T12:00:00Z")
        check((page.evaluate("() => navigator.maxTouchPoints") as Number).toInt() > 0) {
            "The phone water safety scenario must use actual mobile touch emulation"
        }
        val vatReviewedAt = openWaterGuidance("VAT", "SAFE_TO_DRINK", "DRINKING_SUPPLY_NOT_FOUNTAINS", VATICAN_WATER_SOURCE)
        captureEvidence("country-profile-water-vatican-phone", stable = true)
        openWaterDetail("Safe to drink", "Drinking-water taps only, not decorative fountains.", "vaticanstate.va", vatReviewedAt, touch = true)
        captureEvidence("country-profile-water-vatican-detail-phone", stable = true)
        closeWaterDetail("VAT", touch = true)

        val bhsReviewedAt = openWaterGuidance("BHS", "DEPENDS_ON_REGION", "URBAN_AND_REMOTE", BAHAMAS_WATER_SOURCE)
        captureEvidence("country-profile-water-regional-phone", stable = true)
        openWaterDetail("Depends on region", "Cities generally safe; check remote areas", "travel.state.gov", bhsReviewedAt, touch = true)
        captureEvidence("country-profile-water-regional-detail-phone", stable = true)
        closeWaterDetail("BHS", touch = true)
    }

    @Test
    @Tag("smoke")
    fun `water safety shows the Vatican caveat and regional uncertainty on desktop`() = withFailureArtifact {
        page.clock().setFixedTime("2026-12-31T12:00:00Z")
        val vatReviewedAt = openWaterGuidance("VAT", "SAFE_TO_DRINK", "DRINKING_SUPPLY_NOT_FOUNTAINS", VATICAN_WATER_SOURCE)
        captureEvidence("country-profile-water-vatican-wide", stable = true)
        openWaterDetail("Safe to drink", "Drinking-water taps only, not decorative fountains.", "vaticanstate.va", vatReviewedAt)
        captureEvidence("country-profile-water-vatican-detail-wide", stable = true)
        closeWaterDetail("VAT")

        val bhsReviewedAt = openWaterGuidance("BHS", "DEPENDS_ON_REGION", "URBAN_AND_REMOTE", BAHAMAS_WATER_SOURCE)
        captureEvidence("country-profile-water-regional-wide", stable = true)
        openWaterDetail("Depends on region", "Cities generally safe; check remote areas", "travel.state.gov", bhsReviewedAt)
        captureEvidence("country-profile-water-regional-detail-wide", stable = true)
        closeWaterDetail("BHS")
    }

    private fun openWaterGuidance(key: String, verdict: String, scope: String, source: String): String {
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/countries/$key/profile") },
            { page.navigate("$webBaseUrl/#/country/$key") },
        )
        check(response.ok()) { "Country profile $key failed: ${response.status()}" }
        val profile = JsonParser.parseString(response.text()).asJsonObject
        check(profile["mapKey"].asString == key)
        val water = profile.getAsJsonObject("essentials").getAsJsonObject("tapWater")
        check(water["verdict"].asString == verdict && water["scope"].asString == scope)
        val provenance = water.getAsJsonObject("provenance")
        check(provenance["sourceUrl"].asString == source && provenance["state"].asString == "VERIFIED")
        val reviewedAt = provenance["reviewedAt"].asString
        check(reviewedAt == "2026-12-24" && water["validUntil"].asString == "2027-01-29")
        assertThat(page.locator("#country-profile-screen")).isVisible()
        assertThat(page.locator("#cp-name")).hasText(profile["name"].asString)
        check(page.url().endsWith("#/country/$key"))
        val tile = page.locator("#cp-tile-water")
        tile.scrollComposeIntoView(bottomInset = 32.0, minimumStableMillis = 350L)
        if (key == "VAT") {
            assertThat(tile).containsText("Safe to drink")
            assertThat(tile).containsText("Drinking-water taps only, not decorative fountains.")
        } else {
            assertThat(tile).containsText("Depends on region")
        }
        // Both words of the caveat must be framed by the actual accessible tile,
        // not hidden beneath fixed bars. The screenshot records the painted result.
        requireWaterFrame(tile, 32.0)
        return reviewedAt
    }

    private fun openWaterDetail(label: String, scope: String, sourceDomain: String, reviewedAt: String, touch: Boolean = false) {
        val tile = page.locator("#cp-tile-water")
        if (touch) tile.tapCompose(bottomInset = 32.0, minimumStableMillis = 350L)
        else tile.clickCompose(bottomInset = 32.0, requireWholeBounds = true, minimumStableMillis = 350L)
        val detail = page.locator("#cp-detail")
        assertThat(detail).containsText(label)
        assertThat(detail).containsText(scope)
        assertThat(detail).containsText(sourceDomain)
        val source = detail.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            com.microsoft.playwright.Locator.GetByRoleOptions().setName("$sourceDomain · $reviewedAt").setExact(true))
        assertThat(source).hasText("$sourceDomain · $reviewedAt")
        assertThat(source).isEnabled()
        requireWaterFrame(detail, 8.0)
        requireWaterFrame(source, 8.0)
        requireWaterFrame(detail.locator("#cp-detail-close"), 8.0)
    }

    private fun closeWaterDetail(key: String, touch: Boolean = false) {
        val close = page.locator("#cp-detail #cp-detail-close")
        if (touch) close.tapCompose(bottomInset = 8.0, minimumStableMillis = 350L)
        else close.clickCompose(bottomInset = 8.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(page.locator("#cp-detail")).hasCount(0)
        check(pageErrors.isEmpty()) { "Country detail close produced a browser error: ${pageErrors.joinToString()}" }
        check(page.url().endsWith("#/country/$key"))
        assertThat(page.locator("#cp-tile-water")).isVisible()
    }

    private fun requireWaterFrame(target: com.microsoft.playwright.Locator, bottomInset: Double) {
        page.waitForCondition {
            val rect = target.boundingBox() ?: return@waitForCondition false
            val viewport = requireNotNull(page.viewportSize())
            val navigation = page.locator("#main-bottom-navigation")
            val nav = if (navigation.count() == 1) navigation.boundingBox() else null
            val bottom = minOf(viewport.height.toDouble() - bottomInset, nav?.y?.minus(8.0) ?: viewport.height.toDouble())
            rect.width > 0 && rect.height > 0 && rect.x >= 0 && rect.y >= 0 &&
                rect.x + rect.width <= viewport.width && rect.y + rect.height <= bottom
        }
    }

    private companion object {
        const val VATICAN_WATER_SOURCE =
            "https://vaticanstate.va/en/component/content/article/caring-for-water-safeguarding-the-vaticans-water-infrastructure.html?Itemid=216&catid=50"
        const val BAHAMAS_WATER_SOURCE =
            "https://travel.state.gov/en/international-travel/travel-advisories/the-bahamas.html"
    }

    // Refresh only the offline NBP fixture quote date so staleness suppression stays honest in production
    // while this test deterministically covers the active FX shortcut and calculator.
    private fun stubFreshFxFixture() {
        val today = LocalDate.now(ZoneOffset.UTC).toString()
        page.route("**/api/v1/countries/fx/rates*") { route ->
            if (route.request().method() != "GET") {
                route.resume()
                return@route
            }
            val response = route.fetch()
            if (!response.ok()) {
                route.fulfill(Route.FulfillOptions().setResponse(response))
                return@route
            }
            val json = JsonParser.parseString(response.text()).asJsonObject
            json.getAsJsonArray("rows")?.forEach { row ->
                row.asJsonObject.addProperty("date", today)
            }
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(json.toString()))
        }
    }
}
