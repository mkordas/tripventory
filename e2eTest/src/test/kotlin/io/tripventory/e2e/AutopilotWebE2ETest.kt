package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Full interactive E2E & responsive screenshot coverage for Tripventory Autopilot
 * (AP02, AP08, AP14, AP15, AP17, AP18, AP19).
 */
class AutopilotWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `autopilot full-screen cockpit, interactive 2D-3D map, export, travel together guest and offline packs`() = withFailureArtifact {
        // Seed a real synthetic historical road trip + segment via the local backend API.
        val createTripBody = """{"title":"Synthetic Garda Loop","captureMode":"HISTORICAL_ROUTE","travelMode":"CAR","startsOn":"2026-07-10","endsOn":"2026-07-10"}"""
        val tripResp = httpClient.send(
            backendRequest("/api/v1/road-trips/historical")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(createTripBody))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertTrue(tripResp.statusCode() in 200..299, "Seeding road trip failed: ${tripResp.statusCode()} ${tripResp.body()}")
        val tripId = com.google.gson.JsonParser.parseString(tripResp.body()).asJsonObject.get("id").asString
        val segBody = """{"segments":[{"id":"e2e-seg-1","tripId":"$tripId","mode":"FERRY","confidence":0.95,"reason":"PORT_TO_PORT","rulesVersion":"autopilot-rules-v1","provenance":"OBSERVED","startEpochMillis":1783670400000,"endEpochMillis":1783671600000,"startZoneId":"UTC","endZoneId":"UTC","startLocalDate":"2026-07-10","endLocalDate":"2026-07-10","startSequenceNo":0,"endSequenceNo":5,"distanceMeters":4600.0,"elevationGainMeters":0.0,"isPrivate":false,"isTransit":false,"manualOverride":false,"rowVersion":1}]}"""
        val segResp = httpClient.send(
            backendRequest("/api/v1/road-trips/$tripId/segments")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(segBody))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, segResp.statusCode(), "Seeding road trip segments failed: ${segResp.body()}")

        // 1. Trips hub + responsive evidence (desktop & phone).
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        val hub = page.locator("#autopilot-hub-card")
        hub.scrollComposeIntoView()
        hub.waitFor()
        assertThat(page.locator("#autopilot-web-notice")).isVisible()
        val start = page.locator("#autopilot-start-btn")
        assertThat(start).isVisible()
        captureResponsiveEvidence("autopilot-trips-desktop", "autopilot-trips-mobile", start, phoneBottomInset = 96.0)

        // 2. Open inline consent (zero Dialogs), toggle consent, save honestly on web.
        start.clickComposeInMainList()
        page.locator("#autopilot-consent-inline").waitFor()
        page.locator("#autopilot-consent-foreground").clickComposeInMainList()
        page.locator("#autopilot-save-consents-btn").clickComposeInMainList()
        assertThat(page.locator("#autopilot-web-notice")).isVisible()

        // 3. Open full-screen Live Cockpit overlay and capture desktop & mobile evidence.
        page.locator("#autopilot-open-atlas-btn").clickComposeInMainList()
        val liveScreen = page.locator("#autopilot-live-screen")
        liveScreen.waitFor()
        assertThat(page.locator("#autopilot-live-map")).isVisible()
        assertThat(page.locator("#autopilot-map-attribution")).isVisible()
        captureResponsiveEvidence("autopilot-live-desktop", "autopilot-live-mobile", page.locator("#autopilot-back-btn"), phoneBottomInset = 12.0)

        // 4. Interactive map controls: toggle 2D/3D, zoom in, recenter.
        page.locator("#autopilot-map-3d-toggle").clickCompose()
        page.locator("#autopilot-map-zoom-in").clickCompose()
        page.locator("#autopilot-map-recenter").clickCompose()

        // 5. Exercise tabs: Discoveries (0), Radar (1), Segments (2), Replay/Export (3), Recap (4), Together (5).
        page.locator("#autopilot-tab-2").clickCompose()
        assertThat(page.locator("#autopilot-seg-e2e-seg-1")).isVisible()
        page.locator("#autopilot-tab-3").clickCompose()
        page.locator("#autopilot-duration-0").clickCompose()
        page.locator("#autopilot-export-btn").clickCompose()
        page.locator("#autopilot-export-status").waitFor()
        page.locator("#autopilot-tab-4").clickCompose()
        assertThat(page.locator("#autopilot-records-card")).isVisible()

        // 6. Travel Together: create expiring invite + QR, verify guest route works, then revoke and verify uniform unavailable!
        page.locator("#autopilot-tab-5").clickCompose()
        page.locator("#autopilot-together-create").clickCompose()
        page.locator("#autopilot-together-qr").waitFor()
        val inviteText = page.locator("#autopilot-together-invite-card").textContent() ?: ""
        val tokenMatch = Regex("#/together/([A-Za-z0-9_-]+)").find(inviteText)
        assertTrue(tokenMatch != null, "Expected real #/together/<token> link in invite card: $inviteText")
        val token = tokenMatch!!.groupValues[1]

        val guestPage = context.newPage()
        try {
            guestPage.navigate("$webBaseUrl/#/together/$token")
            guestPage.locator("#together-guest-ready").waitFor()
        } finally {
            guestPage.close()
        }

        // Revoke share from owner cockpit -> guest sees uniform unavailable state.
        page.locator("[data-testid^='autopilot-share-revoke-'], [id^='autopilot-share-revoke-']").first().clickCompose()
        val guestRevokedPage = context.newPage()
        try {
            guestRevokedPage.navigate("$webBaseUrl/#/together/$token")
            guestRevokedPage.locator("#together-guest-unavailable").waitFor()
        } finally {
            guestRevokedPage.close()
        }

        // 7. Settings Privacy & Offline Region Packs (zero CARTO tiles).
        page.locator("#autopilot-back-btn").clickCompose()
        page.locator("#navigation-settings").clickCompose()
        val settings = page.locator("#autopilot-settings-section")
        settings.scrollComposeIntoView()
        settings.waitFor()
        captureEvidence("autopilot-settings-desktop", stable = true)
        page.locator("#autopilot-pack-install-eu-alps-garda").clickComposeInMainList()
        page.locator("#autopilot-pack-remove-eu-alps-garda").waitFor()
        page.locator("#autopilot-pack-remove-eu-alps-garda").clickComposeInMainList()
        page.locator("#autopilot-pack-install-eu-alps-garda").waitFor()
    }
}
