package io.tripventory.e2e

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * TV-517: Verifies product-owner-only desktop Editorial Reel Studio in Compose Wasm:
 * - Ordinary signed-in user sees zero editorial controls against the real backend.
 * - Configured owner exercises both sourced public fixtures, live local vector playback,
 *   provenance review & approval, and fail-closed data clearing on a denied 403 response.
 */
class EditorialMotionWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    fun `ordinary user sees no editorial Studio controls against the real backend`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#achievements-page #achievements-tp").waitFor()
        val accessResponse = page.waitForResponse(
            { it.request().method() == "GET" && it.url().endsWith("/api/v1/motion/editorial/projects/access") },
            { page.locator("#wrapped-open").clickComposeInMainList() },
        )
        assertEquals(200, accessResponse.status())
        assertEquals("false", accessResponse.text().trim())
        page.locator("#wrapped-studio").waitFor()
        assertThat(page.locator("#wrapped-tab-cards")).isVisible()
        assertThat(page.locator("#wrapped-tab-video")).isVisible()
        assertThat(page.locator("#wrapped-tab-editorial")).hasCount(0)
        assertThat(page.locator("#editorial-studio")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `configured owner authors previews and approves both sourced public fixtures and clears on 403`() = withFailureArtifact {
        var allowOwner = true
        var savedProjectId: String? = null
        var savedTopic = "benelux"
        var savedRevision = 0
        var savedApproved = false
        var savedScript = ""
        var savedSubjects = listOf("set:benelux")
        var savedFactsJson = ""
        var savedAttrsJson = "[]"
        val hash64 = "a".repeat(64)
        val manifest64 = "b".repeat(64)

        fun fixtureFactsPayload(subjects: List<String>, locale: String): Triple<String, String, String> {
            val facts = mutableListOf<String>()
            val attrs = mutableListOf<String>()
            if ("set:benelux" in subjects) {
                val id = "f11111111111111111111"
                facts += """{"evidenceUrl":"https://www.benelux.int/en/","id":"$id","kind":"MEMBERSHIP","label":"Benelux","labelKey":"motion.catalogue.benelux","methodKey":"motion.method.catalogue.setMembers","precision":"EXACT","provenance":{"source":"PUBLIC_CATALOGUE","version":"catalogue-2026.12"},"scope":{"kind":"CURRENT"},"value":{"n":3,"of":3,"type":"COUNT"}}"""
                attrs += """{"factId":"$id","sourceName":"Benelux Union","sourceUrl":"https://www.benelux.int/en/","license":"CC0","credit":"Benelux Union","asOf":"2026-12-01","rightsEvidenceUrl":"https://www.benelux.int/en/","methodology":"Reviewed set membership count","reviewReference":"SYNTH-OD13-BENELUX","rightsNotes":"Public factual count","methodLabel":"Number of members in the reviewed set"}"""
            }
            if ("airport:ZUDC" in subjects) {
                val id = "f22222222222222222222"
                facts += """{"evidenceUrl":"https://ourairports.com/airports/ZUDC/","id":"$id","kind":"RECORD","label":"Daocheng Yading Airport","labelKey":"motion.catalogue.airportZUDC","methodKey":"motion.method.catalogue.airportElevation","precision":"EXACT","provenance":{"source":"PUBLIC_CATALOGUE","version":"catalogue-2026.12"},"scope":{"kind":"LIFETIME"},"value":{"amount":4411,"type":"MEASURE","unit":"m"}}"""
                attrs += """{"factId":"$id","sourceName":"OurAirports","sourceUrl":"https://ourairports.com/airports/ZUDC/","license":"PD","credit":"OurAirports","asOf":"2026-12-01","rightsEvidenceUrl":"https://ourairports.com/data/","methodology":"Rounded airport elevation in metres","reviewReference":"SYNTH-OD13-ZUDC","rightsNotes":"Public domain dataset","methodLabel":"Airport elevation in metres, rounded"}"""
            }
            if ("airport:SLLP" in subjects) {
                val id = "f33333333333333333333"
                facts += """{"evidenceUrl":"https://ourairports.com/airports/SLLP/","id":"$id","kind":"RECORD","label":"El Alto International Airport","labelKey":"motion.catalogue.airportSLLP","methodKey":"motion.method.catalogue.airportElevation","precision":"EXACT","provenance":{"source":"PUBLIC_CATALOGUE","version":"catalogue-2026.12"},"scope":{"kind":"LIFETIME"},"value":{"amount":4061,"type":"MEASURE","unit":"m"}}"""
                attrs += """{"factId":"$id","sourceName":"OurAirports","sourceUrl":"https://ourairports.com/airports/SLLP/","license":"PD","credit":"OurAirports","asOf":"2026-12-01","rightsEvidenceUrl":"https://ourairports.com/data/","methodology":"Rounded airport elevation in metres","reviewReference":"SYNTH-OD13-SLLP","rightsNotes":"Public domain dataset","methodLabel":"Airport elevation in metres, rounded"}"""
            }
            val snapshot = """{"facts":[${facts.joinToString(",")}],"locale":"$locale","privacy":{"preset":"AGGREGATE","showDates":false,"showIdentifiers":false,"showNames":true},"purpose":"EDITORIAL_PUBLIC","schemaVersion":1}"""
            val attrsJson = "[${attrs.joinToString(",")}]"
            val response = """{"snapshot":$snapshot,"factsHash":"$hash64","approvedFactsHash":"$hash64","timeZonePolicy":"UTC","rulesVersion":"rules-2026.12","catalogueVersion":"catalogue-2026.12","attributions":$attrsJson,"excluded":[]}"""
            return Triple(response, snapshot, attrsJson)
        }

        fun revisionJson(): String {
            val id = requireNotNull(savedProjectId)
            val subjectsJson = savedSubjects.joinToString(",") { "\"$it\"" }
            val manifestField = if (savedApproved) "\"$manifest64\"" else "null"
            val approvedAtField = if (savedApproved) "\"2026-12-25T00:05:00Z\"" else "null"
            val scriptEscaped = com.google.gson.Gson().toJson(savedScript)
            val factsEscaped = com.google.gson.Gson().toJson(savedFactsJson)
            return """{"projectId":"$id","topicRef":"$savedTopic","revision":$savedRevision,"currentRevision":$savedRevision,"status":"CURRENT","approved":$savedApproved,"approvedAt":$approvedAtField,"createdAt":"2026-12-25T00:00:00Z","script":$scriptEscaped,"scriptHash":"$hash64","facts":$factsEscaped,"factsHash":"$hash64","approvedFactsHash":"$hash64","factSubjects":[$subjectsJson],"timeZonePolicy":"UTC","rulesVersion":"rules-2026.12","catalogueVersion":"catalogue-2026.12","manifestHash":$manifestField,"attributions":$savedAttrsJson}"""
        }

        val routePattern = "**/api/v1/motion/editorial/projects**"
        page.route(routePattern) { route ->
            val req = route.request()
            val url = req.url()
            val method = req.method()
            if (url.endsWith("/access") && method == "GET") {
                route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(if (allowOwner) "true" else "false"))
                return@route
            }
            if (!allowOwner) {
                route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/problem+json").setBody("""{"detail":"Product owner access required"}"""))
                return@route
            }
            when {
                url.endsWith("/projects") && method == "GET" -> {
                    val items = if (savedProjectId == null) "" else {
                        """{"projectId":"$savedProjectId","topicRef":"$savedTopic","currentRevision":$savedRevision,"approved":$savedApproved,"createdAt":"2026-12-25T00:00:00Z","updatedAt":"2026-12-25T00:00:00Z","schemaVersion":2,"format":"STORY_9_16","locale":"en"}"""
                    }
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody("""{"projects":[$items]}"""))
                }
                url.endsWith("/facts") && method == "POST" -> {
                    val body = JsonParser.parseString(req.postData()).asJsonObject
                    val subjects = body.getAsJsonArray("subjects").map { it.asString }
                    val locale = body.get("locale")?.asString ?: "en"
                    val (resp, snap, attrs) = fixtureFactsPayload(subjects, locale)
                    savedSubjects = subjects
                    savedFactsJson = snap
                    savedAttrsJson = attrs
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(resp))
                }
                url.endsWith("/validate") && method == "POST" -> {
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody("""{"valid":true,"scriptHash":"$hash64","errors":[]}"""))
                }
                url.endsWith("/projects") && method == "POST" -> {
                    val body: JsonObject = JsonParser.parseString(req.postData()).asJsonObject
                    savedProjectId = "11111111-1111-4111-8111-111111111111"
                    savedTopic = body.get("topicRef").asString
                    savedScript = body.get("script").asString
                    savedRevision = 1
                    savedApproved = false
                    route.fulfill(Route.FulfillOptions().setStatus(201).setContentType("application/json").setBody(revisionJson()))
                }
                url.endsWith("/approve") && method == "POST" -> {
                    savedApproved = true
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(revisionJson()))
                }
                else -> route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(revisionJson()))
            }
        }

        try {
            page.navigate("$webBaseUrl/#/achievements")
            page.locator("#achievements-page #achievements-tp").waitFor()
            page.locator("#wrapped-open").clickComposeInMainList()
            page.locator("#wrapped-tab-editorial").waitFor()
            page.locator("#wrapped-tab-editorial").clickComposeInMainList()
            page.locator("#editorial-studio").waitFor()

            // Fixture 1: Benelux — load public facts and verify live vector preview + provenance
            page.locator("#editorial-load-facts").clickComposeInMainList()
            page.locator("#motion-v2-player").waitFor()
            assertThat(page.locator("#motion-preview")).isVisible()
            assertThat(page.locator("#editorial-provenance")).containsText("Benelux Union")

            // Fixture 2: High-altitude airports — switch fixture, load facts, play vector preview
            page.locator("#editorial-preset-airports").clickComposeInMainList()
            assertThat(page.locator("#editorial-provenance")).containsText("OurAirports")
            page.locator("#motion-play").clickComposeInMainList()
            page.locator("#motion-pause").waitFor()
            page.locator("#motion-pause").clickComposeInMainList()
            captureEvidence("editorial-motion-studio-wide", stable = true)

            // Save project, confirm source & rights, approve provenance
            page.locator("#editorial-save").clickComposeInMainList()
            page.locator("#editorial-revision-status").waitFor()
            assertThat(page.locator("#editorial-revision-status")).containsText("Unapproved")
            page.locator("#editorial-rights-confirm").clickComposeInMainList()
            page.locator("#editorial-approve").clickComposeInMainList()
            page.locator("#editorial-manifest-hash").waitFor()
            assertThat(page.locator("#editorial-revision-status")).containsText("Approved")
            captureEvidence("editorial-motion-studio-approved-wide", stable = true)

            // Mid-session 403 denial must clear all project data and show zero project controls
            allowOwner = false
            allowedConsoleErrorFragments.add("403")
            page.locator("#editorial-refresh").clickComposeInMainList()
            page.locator("#editorial-denied").waitFor()
            assertThat(page.locator("#editorial-projects-card")).hasCount(0)
            assertThat(page.locator("#editorial-provenance")).hasCount(0)
            assertThat(page.locator("#motion-v2-player")).hasCount(0)
        } finally {
            page.unroute(routePattern)
        }
    }
}
