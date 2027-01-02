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
    fun `flight map uses GPS points and keeps the signal break on mobile and desktop`() = withFailureArtifact {
        openFlightTrack()
        val metrics = page.locator("#autopilot-flight-metrics")
        assertThat(metrics).isVisible()
        captureResponsiveEvidence("autopilot-flight-desktop", "autopilot-flight-mobile", metrics,
            phoneBottomInset = 12.0, restoreListGeometry = false)
    }

    private fun openFlightTrack() {
        val startResp = httpClient.send(
            backendRequest("/api/v1/road-trips/recordings")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"title":"Flight GPS","travelMode":"CAR"}"""))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertTrue(startResp.statusCode() in 200..299, "Starting road trip recording failed: ${startResp.statusCode()} ${startResp.body()}")
        val started = com.google.gson.JsonParser.parseString(startResp.body()).asJsonObject
        val tripId = started.get("id").asString
        val startedAt = Instant.parse(started.get("startedAt").asString)
        val sampleInstants = (0..7).map { startedAt.minusSeconds((7 - it) * 5L) }
        val pointsBody = sampleInstants.mapIndexed { i, time ->
            """{"clientSampleId":"${UUID.randomUUID()}","sequenceNo":$i,"recordedAt":"$time",
                "latitude":${44.0 - i * 0.007},"longitude":${9.0 - i * 0.009},
                "altitudeMeters":${7800 + i * 30},"speedMetersPerSecond":220.0,
                "discontinuityBefore":${i == 4},"accuracyMeters":6.0}"""
        }.joinToString(prefix = """{"points":[""", postfix = "]}")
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
        assertEquals(8, accepted.get("accepted").asInt)
        val stopResp = httpClient.send(
            backendRequest("/api/v1/road-trips/$tripId/stop")
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertTrue(stopResp.statusCode() in 200..299, "Stopping road trip recording failed: ${stopResp.statusCode()} ${stopResp.body()}")
        val stopped = com.google.gson.JsonParser.parseString(stopResp.body()).asJsonObject
        assertEquals(8L, stopped.get("trackPointCount").asLong)
        assertTrue(!Instant.parse(stopped.get("endedAt").asString).isBefore(sampleInstants.last()))

        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#autopilot-open-atlas-btn").clickPaintedControl("main-scroll-list", reframeOnShift = true)
        val flight = page.locator("#autopilot-flight-track-0")
        flight.scrollComposeIntoView()
        flight.clickCompose()
        page.locator("#autopilot-flight-metrics").waitFor()
    }

    @Test
    @Tag("performance")
    @org.junit.jupiter.api.Timeout(value = 12, unit = java.util.concurrent.TimeUnit.MINUTES)
    fun `WebM duration geometry and motion match all nine export options`() = withFailureArtifact {
        openFlightTrack()
        val tab = page.locator("#autopilot-tab-3")
        tab.scrollComposeIntoView()
        tab.clickCompose()
        for ((ratio, dimensions) in mapOf("9x16" to "360x640", "1x1" to "480x480", "16x9" to "640x360")) {
            val aspect = page.locator("#autopilot-aspect-$ratio")
            aspect.scrollComposeIntoView()
            aspect.clickCompose()
            for (seconds in listOf(15, 30, 60)) {
                val duration = page.locator("#autopilot-duration-$seconds")
                duration.scrollComposeIntoView()
                duration.clickCompose()
                val export = page.locator("#autopilot-export-btn")
                export.scrollComposeIntoView()
                val download = page.waitForDownload(
                    com.microsoft.playwright.Page.WaitForDownloadOptions().setTimeout((seconds + 20) * 1000.0)
                ) { export.clickCompose() }
                assertTrue(download.suggestedFilename().endsWith(".webm"))
                val file = download.path().toString()
                fun probe(vararg args: String): String {
                    val proc = ProcessBuilder(*args).redirectErrorStream(true).start()
                    val output = proc.inputStream.bufferedReader().use { it.readText() }
                    assertEquals(0, proc.waitFor(), output.takeLast(800))
                    return output
                }
                val meta = probe("ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                    "stream=width,height:format_tags:stream_tags", "-of", "json", file)
                val video = com.google.gson.JsonParser.parseString(meta).asJsonObject
                    .getAsJsonArray("streams").single().asJsonObject
                assertEquals(dimensions, "${video.get("width").asInt}x${video.get("height").asInt}")
                assertTrue(!Regex("location|latitude|longitude|gps|flight gps", RegexOption.IGNORE_CASE).containsMatchIn(meta))
                val pts = probe("ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                    "packet=pts_time", "-of", "default=noprint_wrappers=1:nokey=1", file)
                    .lineSequence().mapNotNull { it.trim().trimEnd(',').toDoubleOrNull() }.toList()
                assertTrue(pts.size >= seconds, "Expected >= $seconds packets in $ratio/${seconds}s, got ${pts.size} (range=${pts.minOrNull()}..${pts.maxOrNull()})")
                assertEquals(seconds.toDouble(), pts.max() - pts.min(), maxOf(0.5, seconds * 0.02))
                // Exclude the progress bar and closing card. Reject a frozen route even if timestamps advance.
                val hashes = probe("ffmpeg", "-v", "error", "-i", file, "-vf",
                    "fps=2,crop=iw:ih-64:0:32,scale=96:96", "-f", "framemd5", "-")
                    .lineSequence().filter { it.startsWith("0,") }.map { it.substringAfterLast(',').trim() }.toList()
                assertTrue(hashes.size >= 2 * seconds - 3, "Expected >= ${2 * seconds - 3} framemd5 entries in $ratio/${seconds}s, got ${hashes.size}")
                for (third in 0..2) {
                    val section = hashes.subList(third * hashes.size / 3, (third + 1) * hashes.size / 3)
                    assertTrue(section.distinct().size > 1, "Frozen route in third $third of $ratio / $seconds")
                }
                download.delete()
            }
        }
    }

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
        val sampleInstants = (0..5).map { startedAt.minusMillis((5 - it).toLong()) }
        val pointsBody = """{"points":[
            {"clientSampleId":"00000000-0000-4000-8000-000000000101","sequenceNo":0,"recordedAt":"${sampleInstants[0]}","latitude":45.765,"longitude":10.810,"accuracyMeters":6.0,"speedMetersPerSecond":4.5,"altitudeMeters":65.0},
            {"clientSampleId":"00000000-0000-4000-8000-000000000102","sequenceNo":1,"recordedAt":"${sampleInstants[1]}","latitude":45.775,"longitude":10.806,"accuracyMeters":6.0,"speedMetersPerSecond":4.5,"altitudeMeters":68.0},
            {"clientSampleId":"00000000-0000-4000-8000-000000000103","sequenceNo":2,"recordedAt":"${sampleInstants[2]}","latitude":45.785,"longitude":10.802,"accuracyMeters":6.0,"speedMetersPerSecond":4.5,"altitudeMeters":71.0},
            {"clientSampleId":"00000000-0000-4000-8000-000000000104","sequenceNo":3,"recordedAt":"${sampleInstants[3]}","latitude":45.795,"longitude":10.798,"accuracyMeters":6.0,"speedMetersPerSecond":4.5,"altitudeMeters":74.0},
            {"clientSampleId":"00000000-0000-4000-8000-000000000105","sequenceNo":4,"recordedAt":"${sampleInstants[4]}","latitude":45.805,"longitude":10.794,"accuracyMeters":6.0,"speedMetersPerSecond":4.5,"altitudeMeters":77.0},
            {"clientSampleId":"00000000-0000-4000-8000-000000000106","sequenceNo":5,"recordedAt":"${sampleInstants[5]}","latitude":45.814,"longitude":10.790,"accuracyMeters":6.0,"speedMetersPerSecond":4.5,"altitudeMeters":80.0}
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
        page.locator("#autopilot-map-3d-toggle").clickPaintedControl("autopilot-live-screen", reframeOnShift = true)
        assertThat(page.locator("#autopilot-map-3d-toggle")).hasText("2D")
        page.locator("#autopilot-map-zoom-in").clickPaintedControl("autopilot-live-screen", reframeOnShift = true)
        page.locator("#autopilot-map-recenter").clickPaintedControl("autopilot-live-screen", reframeOnShift = true)
        page.locator("#autopilot-map-3d-toggle").clickPaintedControl("autopilot-live-screen", reframeOnShift = true)
        assertThat(page.locator("#autopilot-map-3d-toggle")).hasText("3D")
        captureResponsiveEvidence("autopilot-live-3d-desktop", "autopilot-live-3d-mobile", page.locator("#autopilot-back-btn"),
            phoneBottomInset = 12.0, restoreListGeometry = false)

        // 5. Exercise tabs: Segments (2), Replay/Export (3) with real download check, Recap (4), Together (5).
        page.locator("#autopilot-tab-2").apply { scrollComposeIntoView(); clickPaintedControl("autopilot-live-screen", reframeOnShift = true) }
        val segCard = page.locator("#autopilot-seg-$segmentId")
        segCard.scrollComposeIntoView()
        assertThat(segCard).isVisible()
        captureResponsiveEvidence("autopilot-segments-desktop", "autopilot-segments-mobile", segCard,
            phoneBottomInset = 12.0, restoreListGeometry = false)

        page.locator("#autopilot-tab-3").apply { scrollComposeIntoView(); clickPaintedControl("autopilot-live-screen", reframeOnShift = true) }
        val durChip = page.locator("#autopilot-duration-0")
        durChip.scrollComposeIntoView()
        durChip.clickCompose()
        val exportBtn = page.locator("#autopilot-export-btn")
        exportBtn.scrollComposeIntoView()
        captureResponsiveEvidence("autopilot-export-desktop", "autopilot-export-mobile", exportBtn,
            phoneBottomInset = 12.0, restoreListGeometry = false)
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

        page.locator("#autopilot-tab-4").apply { scrollComposeIntoView(); clickPaintedControl("autopilot-live-screen", reframeOnShift = true) }
        val recordsCard = page.locator("#autopilot-records-card")
        recordsCard.scrollComposeIntoView()
        assertThat(recordsCard).isVisible()
        captureResponsiveEvidence("autopilot-recap-desktop", "autopilot-recap-mobile", recordsCard,
            phoneBottomInset = 12.0, restoreListGeometry = false)

        // 6. Travel Together: create expiring invite + QR, verify isolated anonymous guest context,
        // then revoke from owner context and verify a fresh guest gets uniform 404 unavailable.
        page.locator("#autopilot-tab-5").apply { scrollComposeIntoView(); clickPaintedControl("autopilot-live-screen", reframeOnShift = true) }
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
