package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/**
 * Full interactive E2E & responsive screenshot coverage for Tripventory Autopilot
 * (AP02, AP08, AP14, AP15, AP17, AP18, AP19).
 */
class AutopilotWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `autopilot full-screen cockpit, interactive 2D-3D map, export, travel together guest and offline packs`() = withFailureArtifact {
        // Seed a real synthetic recorded road trip with Lake Garda GPS points + segment via the local backend API.
        val startResp = httpClient.send(
            backendRequest("/api/v1/road-trips/recordings")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"title":"Synthetic Garda Loop","travelMode":"CAR"}"""))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertTrue(startResp.statusCode() in 200..299, "Starting road trip recording failed: ${startResp.statusCode()} ${startResp.body()}")
        val started = com.google.gson.JsonParser.parseString(startResp.body()).asJsonObject
        val tripId = started.get("id").asString
        val startedAt = Instant.parse(started.get("startedAt").asString)
        // Compress the synthetic timestamps around the real server recording start;
        // the production clock-skew guard must remain unchanged.
        val sampleInstants = (0..5).map { startedAt.plusMillis(it.toLong()) }
        val pointsBody = """{"points":[
            {"clientSampleId":"00000000-0000-4000-8000-000000000101","sequenceNo":0,"recordedAt":"${sampleInstants[0]}","latitude":45.765,"longitude":10.810,"accuracyMeters":6.0,"speedMetersPerSecond":4.5},
            {"clientSampleId":"00000000-0000-4000-8000-000000000102","sequenceNo":1,"recordedAt":"${sampleInstants[1]}","latitude":45.775,"longitude":10.806,"accuracyMeters":6.0,"speedMetersPerSecond":4.5},
            {"clientSampleId":"00000000-0000-4000-8000-000000000103","sequenceNo":2,"recordedAt":"${sampleInstants[2]}","latitude":45.785,"longitude":10.802,"accuracyMeters":6.0,"speedMetersPerSecond":4.5},
            {"clientSampleId":"00000000-0000-4000-8000-000000000104","sequenceNo":3,"recordedAt":"${sampleInstants[3]}","latitude":45.795,"longitude":10.798,"accuracyMeters":6.0,"speedMetersPerSecond":4.5},
            {"clientSampleId":"00000000-0000-4000-8000-000000000105","sequenceNo":4,"recordedAt":"${sampleInstants[4]}","latitude":45.805,"longitude":10.794,"accuracyMeters":6.0,"speedMetersPerSecond":4.5},
            {"clientSampleId":"00000000-0000-4000-8000-000000000106","sequenceNo":5,"recordedAt":"${sampleInstants[5]}","latitude":45.814,"longitude":10.790,"accuracyMeters":6.0,"speedMetersPerSecond":4.5}
        ]}"""
        val ptsResp = httpClient.send(
            backendRequest("/api/v1/road-trips/$tripId/points")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(pointsBody))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, ptsResp.statusCode(), "Seeding road trip points failed: ${ptsResp.body()}")
        val accepted = com.google.gson.JsonParser.parseString(ptsResp.body()).asJsonObject
        assertEquals(6, accepted.get("accepted").asInt)
        val stopResp = httpClient.send(
            backendRequest("/api/v1/road-trips/$tripId/stop")
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertTrue(stopResp.statusCode() in 200..299, "Stopping road trip recording failed: ${stopResp.statusCode()} ${stopResp.body()}")
        val stopped = com.google.gson.JsonParser.parseString(stopResp.body()).asJsonObject
        assertEquals(6L, stopped.get("trackPointCount").asLong)
        assertTrue(!Instant.parse(stopped.get("endedAt").asString).isBefore(sampleInstants.last()))
        val segmentId = UUID.randomUUID().toString()
        val firstDate = sampleInstants.first().atOffset(ZoneOffset.UTC).toLocalDate()
        val lastDate = sampleInstants.last().atOffset(ZoneOffset.UTC).toLocalDate()
        val segBody = """{"segments":[{"id":"$segmentId","tripId":"$tripId","mode":"FERRY","confidence":0.95,"reason":"PORT_TO_PORT","rulesVersion":"autopilot-rules-v1","provenance":"OBSERVED","startEpochMillis":${sampleInstants.first().toEpochMilli()},"endEpochMillis":${sampleInstants.last().toEpochMilli()},"startZoneId":"UTC","endZoneId":"UTC","startLocalDate":"$firstDate","endLocalDate":"$lastDate","startSequenceNo":0,"endSequenceNo":5,"distanceMeters":5700.0,"elevationGainMeters":0.0,"isPrivate":false,"isTransit":false,"manualOverride":false,"rowVersion":1}]}"""
        val segResp = httpClient.send(
            backendRequest("/api/v1/road-trips/$tripId/segments")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(segBody))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, segResp.statusCode(), "Seeding road trip segments failed: ${segResp.body()}")
        val segment = com.google.gson.JsonParser.parseString(segResp.body()).asJsonArray.single().asJsonObject
        assertEquals(segmentId, segment.get("id").asString)
        assertEquals(tripId, segment.get("tripId").asString)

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
        // Saving collapses a Compose AnimatedVisibility panel. Its semantics can
        // disappear before the underlying Trips canvas has settled.
        page.locator("#autopilot-consent-inline").waitFor(
            com.microsoft.playwright.Locator.WaitForOptions()
                .setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN)
        )
        assertThat(page.locator("#autopilot-web-notice")).isVisible()

        // 3. Open full-screen Live Cockpit overlay and capture desktop & mobile evidence.
        // Reacquire the real, fully painted button after the consent transition.
        // Do not retry the click or bypass the web-only consent/capture policy.
        page.locator("#autopilot-open-atlas-btn").clickPaintedControl("main-scroll-list", reframeOnShift = true)
        val liveScreen = page.locator("#autopilot-live-screen")
        liveScreen.waitFor()
        assertThat(page.locator("#autopilot-live-map")).isVisible()
        assertThat(page.locator("#autopilot-map-attribution")).isVisible()
        captureResponsiveEvidence("autopilot-live-desktop", "autopilot-live-mobile", page.locator("#autopilot-back-btn"), phoneBottomInset = 12.0, restoreListGeometry = false)

        // 4. Interactive map controls: toggle 2D/3D, zoom in, recenter + capture 3D state.
        page.locator("#autopilot-map-3d-toggle").clickCompose()
        page.locator("#autopilot-map-zoom-in").clickCompose()
        page.locator("#autopilot-map-recenter").clickCompose()
        captureEvidence("autopilot-live-3d-desktop", stable = true)

        // 5. Exercise tabs: Segments (2), Replay/Export (3) with real download check, Recap (4), Together (5).
        page.locator("#autopilot-tab-2").clickCompose()
        val segCard = page.locator("#autopilot-seg-$segmentId")
        segCard.scrollComposeIntoView()
        assertThat(segCard).isVisible()
        captureEvidence("autopilot-segments-desktop", stable = true)

        page.locator("#autopilot-tab-3").clickCompose()
        val durChip = page.locator("#autopilot-duration-0")
        durChip.scrollComposeIntoView()
        durChip.clickCompose()
        val exportBtn = page.locator("#autopilot-export-btn")
        exportBtn.scrollComposeIntoView()
        val download = page.waitForDownload { exportBtn.clickCompose() }
        val dlPath = download.path()
        val dlBytes = java.nio.file.Files.readAllBytes(dlPath)
        assertTrue(
            dlBytes.size > 1000 && dlBytes[0] == 0x89.toByte() && dlBytes[1] == 0x50.toByte() &&
                dlBytes[2] == 0x4E.toByte() && dlBytes[3] == 0x47.toByte(),
            "Expected downloaded PNG poster with valid PNG magic header, got ${dlBytes.size} bytes"
        )
        page.locator("#autopilot-export-status").waitFor()

        page.locator("#autopilot-tab-4").clickCompose()
        val recordsCard = page.locator("#autopilot-records-card")
        recordsCard.scrollComposeIntoView()
        assertThat(recordsCard).isVisible()
        captureEvidence("autopilot-recap-desktop", stable = true)

        // 6. Travel Together: create expiring invite + QR, verify isolated anonymous guest context,
        // then revoke from owner context and verify a fresh guest gets uniform 404 unavailable.
        page.locator("#autopilot-tab-5").clickCompose()
        val createBtn = page.locator("#autopilot-together-create")
        createBtn.scrollComposeIntoView()
        createBtn.clickCompose()
        page.locator("#autopilot-together-qr").waitFor()
        val urlLoc = page.locator("#autopilot-together-invite-url")
        urlLoc.waitFor()
        val inviteText = (urlLoc.getAttribute("aria-label").orEmpty() + " " + urlLoc.textContent().orEmpty())
        val tokenMatch = Regex("#/together/([A-Za-z0-9_-]+)").find(inviteText)
        assertTrue(tokenMatch != null, "Expected real #/together/<token> link in invite card")
        val token = tokenMatch!!.groupValues[1]

        fun openGuest(expectedStatus: Int, expectedState: String, onReady: (com.microsoft.playwright.Page) -> Unit) {
            val ownerVp = page.viewportSize()
            val guest = checkNotNull(context.browser()).newContext(
                com.microsoft.playwright.Browser.NewContextOptions()
                    .setViewportSize(ownerVp?.width ?: 1440, ownerVp?.height ?: 1000)
                    .setDeviceScaleFactor(1.0)
                    .setLocale("en-GB")
                    .setTimezoneId("Europe/Warsaw")
            )
            try {
                val guestPage = guest.newPage()
                val response = guestPage.waitForResponse(
                    { it.url().substringBefore('?').endsWith("/api/v1/public/travel-together") },
                    { guestPage.navigate("$webBaseUrl/#/together/$token") },
                )
                assertEquals(expectedStatus, response.status())
                assertTrue(
                    response.request().headers().keys.none { it.equals("Authorization", ignoreCase = true) },
                    "Guest must not inherit owner authorization"
                )
                guestPage.locator(expectedState).waitFor()
                onReady(guestPage)
            } finally {
                guest.close()
            }
        }
        openGuest(200, "#together-guest-ready") { guestPage ->
            val prevPage = page
            page = guestPage
            try {
                captureEvidence("autopilot-together-guest-desktop", stable = true)
            } finally {
                page = prevPage
            }
        }

        // Revoke share from owner cockpit; wait for its durable HTTP receipt before a fresh guest.
        val revokeBtn = page.locator("[id^='autopilot-share-revoke-']").first()
        revokeBtn.waitFor()
        revokeBtn.scrollComposeIntoView()
        val revoke = page.waitForResponse(
            { it.request().method() == "DELETE" && "/api/v1/travel-together/shares/" in it.url() },
            { revokeBtn.clickCompose() },
        )
        assertEquals(204, revoke.status())
        openGuest(404, "#together-guest-unavailable") { guestPage ->
            val prevPage = page
            page = guestPage
            try {
                captureEvidence("autopilot-together-revoked-desktop", stable = true)
            } finally {
                page = prevPage
            }
        }

        // 7. Settings Privacy & Offline Region Packs (zero CARTO tiles) — desktop & mobile.
        page.locator("#autopilot-back-btn").clickCompose()
        page.navigate("$webBaseUrl/#/settings/privacy")
        val settings = page.locator("#autopilot-settings-section")
        settings.waitFor()
        settings.scrollComposeIntoView()
        captureResponsiveEvidence("autopilot-settings-desktop", "autopilot-settings-mobile", settings, phoneBottomInset = 96.0)
        val installPack = page.locator("#autopilot-pack-install-eu-alps-garda")
        installPack.scrollComposeIntoView()
        installPack.clickCompose()
        val removePack = page.locator("#autopilot-pack-remove-eu-alps-garda")
        removePack.waitFor()
        removePack.scrollComposeIntoView()
        removePack.clickCompose()
        page.locator("#autopilot-pack-install-eu-alps-garda").waitFor()
    }
}
