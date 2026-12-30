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
        val startJson = com.google.gson.JsonParser.parseString(startResp.body()).asJsonObject
        val tripId = startJson.get("id").asString
        val startedAt = startJson.get("startedAt")?.takeIf { !it.isJsonNull }?.asString
            ?.let { java.time.Instant.parse(it) } ?: java.time.Instant.now()
        val baseTime = startedAt.minusSeconds(30)
        val t0 = baseTime
        val t1 = baseTime.plusSeconds(5)
        val t2 = baseTime.plusSeconds(10)
        val t3 = baseTime.plusSeconds(15)
        val t4 = baseTime.plusSeconds(20)
        val t5 = baseTime.plusSeconds(25)
        val localDate = t0.atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()
        val pointsBody = """{"points":[
            {"clientSampleId":"00000000-0000-4000-8000-000000000101","sequenceNo":0,"recordedAt":"$t0","latitude":45.765,"longitude":10.810,"accuracyMeters":6.0,"speedMetersPerSecond":4.5},
            {"clientSampleId":"00000000-0000-4000-8000-000000000102","sequenceNo":1,"recordedAt":"$t1","latitude":45.775,"longitude":10.806,"accuracyMeters":6.0,"speedMetersPerSecond":4.5},
            {"clientSampleId":"00000000-0000-4000-8000-000000000103","sequenceNo":2,"recordedAt":"$t2","latitude":45.785,"longitude":10.802,"accuracyMeters":6.0,"speedMetersPerSecond":4.5},
            {"clientSampleId":"00000000-0000-4000-8000-000000000104","sequenceNo":3,"recordedAt":"$t3","latitude":45.795,"longitude":10.798,"accuracyMeters":6.0,"speedMetersPerSecond":4.5},
            {"clientSampleId":"00000000-0000-4000-8000-000000000105","sequenceNo":4,"recordedAt":"$t4","latitude":45.805,"longitude":10.794,"accuracyMeters":6.0,"speedMetersPerSecond":4.5},
            {"clientSampleId":"00000000-0000-4000-8000-000000000106","sequenceNo":5,"recordedAt":"$t5","latitude":45.814,"longitude":10.790,"accuracyMeters":6.0,"speedMetersPerSecond":4.5}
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
        val stopResp = httpClient.send(
            backendRequest("/api/v1/road-trips/$tripId/stop")
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertTrue(stopResp.statusCode() in 200..299, "Stopping road trip recording failed: ${stopResp.statusCode()} ${stopResp.body()}")
        val segBody = """{"segments":[{"id":"e2e-seg-1","tripId":"$tripId","mode":"FERRY","confidence":0.95,"reason":"PORT_TO_PORT","rulesVersion":"autopilot-rules-v1","provenance":"OBSERVED","startEpochMillis":${t0.toEpochMilli()},"endEpochMillis":${t5.toEpochMilli()},"startZoneId":"UTC","endZoneId":"UTC","startLocalDate":"$localDate","endLocalDate":"$localDate","startSequenceNo":0,"endSequenceNo":5,"distanceMeters":5700.0,"elevationGainMeters":0.0,"isPrivate":false,"isTransit":false,"manualOverride":false,"rowVersion":1}]}"""
        val segResp = httpClient.send(
            backendRequest("/api/v1/road-trips/$tripId/segments")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(segBody))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, segResp.statusCode(), "Seeding road trip segments failed: ${segResp.body()}")
        // Confirm the trip actually persists all 6 GPS track points before taking screenshots.
        val verifyResp = httpClient.send(
            backendRequest("/api/v1/road-trips/$tripId")
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, verifyResp.statusCode(), "Reading seeded trip failed: ${verifyResp.body()}")
        val seededCount = com.google.gson.JsonParser.parseString(verifyResp.body()).asJsonObject
            .getAsJsonArray("trackPoints")?.size() ?: 0
        assertEquals(6, seededCount, "Expected 6 persisted GPS points in seeded Garda trip")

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
        captureResponsiveEvidence("autopilot-live-desktop", "autopilot-live-mobile", page.locator("#autopilot-back-btn"), phoneBottomInset = 12.0, restoreListGeometry = false)

        // 4. Interactive map controls: toggle 2D/3D, zoom in, recenter + capture 3D state.
        page.locator("#autopilot-map-3d-toggle").clickCompose()
        page.locator("#autopilot-map-zoom-in").clickCompose()
        page.locator("#autopilot-map-recenter").clickCompose()
        captureEvidence("autopilot-live-3d-desktop", stable = true)

        // 5. Exercise tabs: Segments (2), Replay/Export (3) with real download check, Recap (4), Together (5).
        page.locator("#autopilot-tab-2").clickCompose()
        val segCard = page.locator("#autopilot-seg-e2e-seg-1")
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

        // 6. Travel Together: create expiring invite + QR, verify ISOLATED anonymous guest context,
        // then revoke from Owner context and verify Guest loses access on reload!
        page.locator("#autopilot-tab-5").clickCompose()
        val createBtn = page.locator("#autopilot-together-create")
        createBtn.scrollComposeIntoView()
        createBtn.clickCompose()
        page.locator("#autopilot-together-qr").waitFor()
        val urlLoc = page.locator("#autopilot-together-invite-url")
        urlLoc.waitFor()
        val inviteText = (urlLoc.getAttribute("aria-label").orEmpty() + " " + urlLoc.textContent().orEmpty())
        val tokenMatch = Regex("#/together/([A-Za-z0-9_-]+)").find(inviteText)
        assertTrue(tokenMatch != null, "Expected real #/together/<token> link in invite card: $inviteText")
        val token = tokenMatch!!.groupValues[1]

        val ownerVp = page.viewportSize()
        val guestContext = context.browser()!!.newContext(
            com.microsoft.playwright.Browser.NewContextOptions()
                .setViewportSize(ownerVp?.width ?: 1440, ownerVp?.height ?: 900)
        )
        try {
            val guestPage = guestContext.newPage()
            guestPage.navigate("$webBaseUrl/#/together/$token")
            guestPage.locator("#together-guest-ready").waitFor()
            val prevPage = page
            try {
                if (evidenceRequested("autopilot-together-guest-desktop")) {
                    val dir = java.nio.file.Paths.get(requireNotNull(System.getenv("TRIPVENTORY_SCREENSHOT_DIR")))
                    java.nio.file.Files.createDirectories(dir)
                    guestPage.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                    guestPage.screenshot(
                        com.microsoft.playwright.Page.ScreenshotOptions()
                            .setPath(dir.resolve("autopilot-together-guest-desktop.png"))
                    )
                }
            } finally {
                prevPage.bringToFront()
            }

            // Revoke share from Owner context -> reload Guest context -> uniform unavailable!
            val revokeBtn = page.locator("[id^='autopilot-share-revoke-']").first()
            revokeBtn.waitFor()
            revokeBtn.scrollComposeIntoView()
            revokeBtn.clickCompose()

            guestPage.reload()
            guestPage.locator("#together-guest-unavailable").waitFor()
            if (evidenceRequested("autopilot-together-revoked-desktop")) {
                val dir = java.nio.file.Paths.get(requireNotNull(System.getenv("TRIPVENTORY_SCREENSHOT_DIR")))
                java.nio.file.Files.createDirectories(dir)
                guestPage.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                guestPage.screenshot(
                    com.microsoft.playwright.Page.ScreenshotOptions()
                        .setPath(dir.resolve("autopilot-together-revoked-desktop.png"))
                )
            }
        } finally {
            guestContext.close()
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
