package io.tripventory.e2e

import com.google.gson.JsonObject
import io.tripventory.shared.domain.motion.MotionFactValidator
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
 * - Mocked owner HTTP fixture exercises both sourced public fixtures, live local vector playback,
 *   provenance review & approval, and fail-closed data clearing on a denied 403 response.
 * Real owner authorization and persistence are covered separately by MotionEditorialProjectIntegrationTest.
 */
class EditorialMotionWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone keeps personal playback without owner authoring controls`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#wrapped-open").clickComposeInMainList()
        page.locator("#wrapped-studio").waitFor()
        val video = page.locator("#wrapped-tab-video")
        video.scrollComposeInMainList(verticalInset = 160.0)
        page.waitForCondition {
            val tab = video.boundingBox()
            val navigation = page.locator("#navigation-achievements").boundingBox()
            tab != null && navigation != null && tab.y >= 0 && tab.y + tab.height < navigation.y
        }
        assertThat(page.locator("#wrapped-tab-editorial, #editorial-studio")).hasCount(0)
        captureEvidence("editorial-motion-studio-phone", stable = true)
    }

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
        assertThat(page.locator("#editorial-denied")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `mock owner authors previews and approves both sourced public fixtures and clears on 403`() = withFailureArtifact {
        var allowOwner = true
        var savedProjectId: String? = null
        var deleteCalls = 0
        var savedTopic = "benelux"
        var savedRevision = 0
        var savedApproved = false
        var savedScript = ""
        var savedSubjects = listOf("set:benelux")
        var savedFactsJson = ""
        var savedFactsHash = ""
        var savedAttrsJson = "[]"
        val archivedRevisions = mutableMapOf<Int, JsonObject>()
        val revisionBarriers = mutableListOf<Int>()
        val historicalReads = mutableListOf<Int>()
        var currentReads = 0
        var factReads = 0
        val hash64 = "a".repeat(64) // Synthetic approved-facts identity, not a script hash.
        fun scriptHash(script: String): String = java.security.MessageDigest.getInstance("SHA-256")
            .digest(script.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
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
            val factsHash = MotionFactValidator.hash(MotionFactValidator.decodeCanonical(snapshot))
            val response = """{"snapshot":$snapshot,"factsHash":"$factsHash","approvedFactsHash":"$hash64","timeZonePolicy":"UTC","rulesVersion":"rules-2026.12","catalogueVersion":"catalogue-2026.12","attributions":$attrsJson,"excluded":[]}"""
            return Triple(response, snapshot, attrsJson)
        }

        fun revisionJson(): String {
            val id = requireNotNull(savedProjectId)
            val subjectsJson = savedSubjects.joinToString(",") { "\"$it\"" }
            val manifestField = if (savedApproved) "\"$manifest64\"" else "null"
            val approvedAtField = if (savedApproved) "\"2026-12-25T00:05:00Z\"" else "null"
            val scriptEscaped = com.google.gson.Gson().toJson(savedScript)
            val factsEscaped = com.google.gson.Gson().toJson(savedFactsJson)
            return """{"projectId":"$id","topicRef":"$savedTopic","revision":$savedRevision,"currentRevision":$savedRevision,"status":"CURRENT","approved":$savedApproved,"approvedAt":$approvedAtField,"createdAt":"2026-12-25T00:00:00Z","script":$scriptEscaped,"scriptHash":"${scriptHash(savedScript)}","facts":$factsEscaped,"factsHash":"$savedFactsHash","approvedFactsHash":"$hash64","factSubjects":[$subjectsJson],"timeZonePolicy":"UTC","rulesVersion":"rules-2026.12","catalogueVersion":"catalogue-2026.12","manifestHash":$manifestField,"attributions":$savedAttrsJson}"""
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
                    factReads++
                    val body = JsonParser.parseString(req.postData()).asJsonObject
                    val subjects = body.getAsJsonArray("subjects").map { it.asString }
                    val locale = body.get("locale")?.asString ?: "en"
                    val (resp, snap, attrs) = fixtureFactsPayload(subjects, locale)
                    savedSubjects = subjects
                    savedFactsJson = snap
                    savedFactsHash = MotionFactValidator.hash(MotionFactValidator.decodeCanonical(snap))
                    savedAttrsJson = attrs
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(resp))
                }
                url.endsWith("/validate") && method == "POST" -> {
                    val body = JsonParser.parseString(req.postData()).asJsonObject
                    val hash = scriptHash(body.get("script").asString)
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody("""{"valid":true,"scriptHash":"$hash","errors":[]}"""))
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
                method == "POST" && url.endsWith("/projects/${savedProjectId}/revisions") -> {
                    val body = JsonParser.parseString(req.postData()).asJsonObject
                    val expected = body.get("expectedRevision").asInt
                    revisionBarriers += expected
                    if (expected != savedRevision || body.get("approvedFactsHash").asString != hash64) {
                        route.fulfill(Route.FulfillOptions().setStatus(409).setContentType("application/problem+json")
                            .setBody("""{"detail":"Revision or source changed"}"""))
                        return@route
                    }
                    archivedRevisions[savedRevision] = JsonParser.parseString(revisionJson()).asJsonObject
                    savedScript = body.get("script").asString
                    savedSubjects = body.getAsJsonArray("factSubjects").map { it.asString }
                    savedRevision++
                    savedApproved = false
                    route.fulfill(Route.FulfillOptions().setStatus(201).setContentType("application/json").setBody(revisionJson()))
                }
                method == "GET" && url.endsWith("/projects/${savedProjectId}") -> {
                    currentReads++
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(revisionJson()))
                }
                method == "GET" && url.contains("/projects/${savedProjectId}/revisions/") -> {
                    val revision = url.substringAfterLast('/').toInt()
                    historicalReads += revision
                    val archived = checkNotNull(archivedRevisions[revision]).deepCopy()
                    archived.addProperty("currentRevision", savedRevision)
                    archived.addProperty("status", "SUPERSEDED")
                    archived.add("manifestHash", com.google.gson.JsonNull.INSTANCE)
                    archived.add("attributions", com.google.gson.JsonArray())
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(archived.toString()))
                }
                method == "DELETE" && url.endsWith("/projects/${savedProjectId}") -> {
                    deleteCalls++
                    savedProjectId = null
                    route.fulfill(Route.FulfillOptions().setStatus(204))
                }
                url.endsWith("/approve") && method == "POST" -> {
                    val body = JsonParser.parseString(req.postData()).asJsonObject
                    check(url.endsWith("/revisions/$savedRevision/approve"))
                    check(body.get("expectedScriptHash").asString == scriptHash(savedScript) && body.get("approvedFactsHash").asString == hash64)
                    savedApproved = true
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(revisionJson()))
                }
                else -> error("Unexpected editorial fixture route: $method $url")
            }
        }

        try {
            page.navigate("$webBaseUrl/#/achievements")
            page.locator("#achievements-page #achievements-tp").waitFor()
            page.locator("#wrapped-open").clickComposeInMainList()
            page.locator("#wrapped-tab-editorial").waitFor()
            page.locator("#wrapped-tab-editorial").clickComposeInMainList()
            page.locator("#editorial-studio").waitFor()

            fun revealAuthoring(tag: String): com.microsoft.playwright.options.BoundingBox {
                val target = page.locator("#$tag")
                val pane = page.locator("#editorial-authoring-scroll")
                target.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
                val deadline = System.nanoTime() + 15_000_000_000L
                val viewport = requireNotNull(page.viewportSize())
                fun same(a: com.microsoft.playwright.options.BoundingBox, b: com.microsoft.playwright.options.BoundingBox) =
                    kotlin.math.abs(a.x - b.x) < 1 && kotlin.math.abs(a.y - b.y) < 1 &&
                        kotlin.math.abs(a.width - b.width) < 1 && kotlin.math.abs(a.height - b.height) < 1
                fun fits(t: com.microsoft.playwright.options.BoundingBox, bounds: com.microsoft.playwright.options.BoundingBox) =
                    t.width > 0 && t.height > 0 && t.x >= bounds.x && t.x + t.width <= bounds.x + bounds.width &&
                        t.y >= bounds.y && t.y + t.height <= bounds.y + bounds.height &&
                        t.x >= 0 && t.y >= 0 && t.x + t.width <= viewport.width && t.y + t.height <= viewport.height - 16
                while (System.nanoTime() < deadline) {
                    val bounds = requireNotNull(pane.boundingBox())
                    val t = target.boundingBox()
                    if (t != null && fits(t, bounds)) {
                        val stableSince = System.nanoTime()
                        while (System.nanoTime() < deadline) {
                            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                            val currentPane = pane.boundingBox()
                            val currentTarget = target.boundingBox()
                            if (currentPane == null || currentTarget == null || !fits(currentTarget, currentPane) ||
                                !same(bounds, currentPane) || !same(t, currentTarget)
                            ) break
                            if (System.nanoTime() - stableSince >= 350_000_000L) return currentTarget
                        }
                        continue
                    }
                    val insideY = (bounds.y + bounds.height / 2).coerceIn(20.0, viewport.height - 20.0)
                    page.mouse().move(bounds.x + bounds.width / 2, insideY)
                    page.mouse().wheel(0.0, if (t != null && t.y < maxOf(bounds.y, 0.0)) -350.0 else 350.0)
                    runCatching {
                        page.waitForCondition(
                            {
                                val next = target.boundingBox()
                                val nextPane = pane.boundingBox()
                                (next != null && (t == null || !same(t, next))) ||
                                    (nextPane != null && !same(bounds, nextPane))
                            },
                            com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(650.0),
                        )
                    }
                }
                error("Could not reach authoring control: $tag")
            }
            fun clickAuthoring(tag: String, afterReveal: (() -> Unit)? = null) {
                val control = page.locator("#$tag")
                assertThat(control).isEnabled()
                val t = revealAuthoring(tag)
                afterReveal?.invoke()
                assertThat(control).isEnabled()
                val current = if (afterReveal == null) t else requireNotNull(control.boundingBox()).also { now ->
                    // The extra state witness must not silently relocate the physical target.
                    assertTrue(kotlin.math.abs(t.x - now.x) < 1 && kotlin.math.abs(t.y - now.y) < 1 &&
                        kotlin.math.abs(t.width - now.width) < 1 && kotlin.math.abs(t.height - now.height) < 1,
                        "Authoring target moved after framing: $tag")
                }
                page.mouse().click(current.x + current.width / 2, current.y + current.height / 2)
            }

            fun assertStoryboardWorkspace(reopened: Boolean) {
                val viewport = requireNotNull(page.viewportSize())
                val pane = page.locator("#editorial-authoring-scroll")
                val authoringTags = listOf("editorial-scene-0", "editorial-scene-1", "editorial-earlier",
                    "editorial-later", "editorial-remove") + (4..8).map { "editorial-duration-$it" } +
                    if (reopened) listOf("editorial-revision-status", "editorial-undo") else emptyList()
                val playerTags = listOf("motion-preview", "motion-play", "motion-scrub", "motion-details-toggle")
                fun whole(tag: String, insideAuthoring: Boolean): Boolean {
                    val bounds = page.locator("#$tag").boundingBox() ?: return false
                    val container = pane.boundingBox() ?: return false
                    val top = if (insideAuthoring) maxOf(0.0, container.y) else 0.0
                    val bottom = if (insideAuthoring) minOf(viewport.height.toDouble(), container.y + container.height)
                        else viewport.height.toDouble()
                    val left = if (insideAuthoring) maxOf(0.0, container.x) else 0.0
                    val right = if (insideAuthoring) minOf(viewport.width.toDouble(), container.x + container.width)
                        else viewport.width.toDouble()
                    return bounds.x >= left - 1.0 && bounds.x + bounds.width <= right + 1.0 &&
                        bounds.y >= top - 1.0 && bounds.y + bounds.height <= bottom + 1.0
                }
                page.waitForCondition {
                    authoringTags.all { whole(it, true) } && playerTags.all { whole(it, false) }
                }
                val canvas = requireNotNull(page.locator("#motion-preview").boundingBox())
                assertTrue(canvas.height >= 330.0, "Compact preview must remain useful for reviewing the actual script")
                assertTrue(kotlin.math.abs(canvas.width / canvas.height - 9.0 / 16.0) < 0.015,
                    "Compact preview must keep the actual story aspect ratio")
            }

            // Fixture 1: Benelux — load public facts and verify live vector preview + provenance
            clickAuthoring("editorial-load-facts")
            page.locator("#motion-v2-player").waitFor()
            assertThat(page.locator("#editorial-import-panel")).isVisible()
            assertThat(page.locator("#editorial-download-pack")).isVisible()
            assertThat(page.locator("#editorial-import-file")).isVisible()
            assertThat(page.locator("#editorial-paste-script")).isVisible()
            context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
            val packExample = listOf(
                java.io.File("docs/api/motion/editorial.motion.json"),
                java.io.File("../docs/api/motion/editorial.motion.json"),
            ).first { it.isFile }.readText()
            page.evaluate("value => navigator.clipboard.writeText(value)", packExample)
            clickAuthoring("editorial-paste-script")
            val topicField = page.locator("#editorial-topic-ref")
            if (topicField.evaluate("element => element instanceof HTMLInputElement || element instanceof HTMLTextAreaElement") == true) {
                assertThat(topicField).hasValue("synthetic-ranked-route-reel")
            } else {
                assertThat(topicField).containsText("synthetic-ranked-route-reel")
            }
            clickAuthoring("editorial-dry-run")
            page.locator("#motion-preview").waitFor()
            // The first frame has no text or pins yet. Its upper half must already contain the atlas.
            val preview = page.locator("#motion-preview")
            assertThat(page.locator("#motion-counter")).hasText("0:00 / 0:45")
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            val bounds = requireNotNull(preview.boundingBox())
            val clip = com.microsoft.playwright.Page.ScreenshotOptions().setClip(
                bounds.x + 2, bounds.y + 2, bounds.width - 4, bounds.height / 2 - 4,
            )
            val opening = javax.imageio.ImageIO.read(page.screenshot(clip).inputStream())
            val pixels = opening.getRGB(0, 0, opening.width, opening.height, null, 0, opening.width)
            assertTrue(pixels.count { it != pixels.first() } > pixels.size / 100, "Imported map is blank")
            page.locator("#motion-scrub").clickCompose(requireWholeBounds = true)
            assertThat(page.locator("#motion-counter")).hasText(java.util.regex.Pattern.compile("0:2[12] / 0:45"))
            assertThat(preview).hasAccessibleName(java.util.regex.Pattern.compile("Synthetic data"))
            captureEvidence("editorial-motion-import-wide", stable = true)
            assertThat(page.locator("#motion-preview")).isVisible()
            assertThat(page.locator("#motion-no-export")).hasCount(0)
            assertThat(page.locator("#editorial-preview-note")).containsText("Saving images or video is not available yet.")
            assertThat(page.locator("#editorial-provenance")).containsText("Benelux Union")

            // Fixture 2: High-altitude airports — switch fixture, load facts, play vector preview
            clickAuthoring("editorial-preset-airports")
            assertThat(page.locator("#editorial-provenance")).containsText("OurAirports")
            page.locator("#motion-play").clickComposeInMainList()
            page.locator("#motion-pause").waitFor()
            page.locator("#motion-pause").clickComposeInMainList()
            captureEvidence("editorial-motion-studio-wide", stable = true)

            clickAuthoring("editorial-language")
            assertThat(page.locator("#editorial-language-pl")).containsText("Polski")
            page.keyboard().press("Space")
            assertThat(page.locator("#editorial-language-pl")).hasCount(0)
            clickAuthoring("editorial-later")
            assertThat(page.locator("#editorial-scene-0")).containsText("El Alto")
            clickAuthoring("editorial-duration-6")
            assertThat(page.locator("#editorial-scene-1")).containsText("6 s")
            revealAuthoring("editorial-scene-0")
            assertStoryboardWorkspace(reopened = false)
            captureEvidence("editorial-motion-storyboard-wide", stable = true)
            clickAuthoring("editorial-duration-4")
            clickAuthoring("editorial-earlier")
            assertThat(page.locator("#editorial-scene-0")).containsText("Daocheng Yading")

            // Real modal pointer actions: cancel custom conversion preserves the entered draft,
            // then confirm explicitly replaces it with the template and restores preview.
            clickAuthoring("editorial-script-toggle")
            revealAuthoring("editorial-script-json")
            page.fillCompose("Custom script", "custom draft", testTagOverride = "editorial-script-json")
            clickAuthoring("editorial-template-convert")
            assertThat(page.locator("#editorial-template-dialog")).isVisible()
            page.locator("#editorial-template-cancel").clickCompose(requireWholeBounds = true)
            assertThat(page.locator("#editorial-template-dialog")).hasCount(0)
            val customField = page.locator("#editorial-script-json")
            if (customField.evaluate("element => element instanceof HTMLInputElement || element instanceof HTMLTextAreaElement") == true) {
                assertThat(customField).hasValue("custom draft")
            } else {
                assertThat(customField).containsText("custom draft")
            }
            clickAuthoring("editorial-template-convert")
            page.locator("#editorial-template-confirm").clickCompose(requireWholeBounds = true)
            assertThat(page.locator("#editorial-template-dialog")).hasCount(0)
            assertThat(page.locator("#editorial-template-convert")).hasCount(0)
            assertThat(page.locator("#motion-preview")).isVisible()
            clickAuthoring("editorial-script-toggle")

            // Save project, confirm source & rights, approve provenance
            clickAuthoring("editorial-save")
            page.locator("#editorial-revision-status").waitFor()
            assertThat(page.locator("#editorial-revision-status")).containsText("Unapproved")
            clickAuthoring("editorial-rights-confirm")
            clickAuthoring("editorial-approve")
            page.locator("#editorial-manifest-hash").waitFor()
            assertThat(page.locator("#editorial-revision-status")).containsText("Approved")
            val canvas = requireNotNull(page.locator("#motion-preview").boundingBox())
            val approval = revealAuthoring("editorial-manifest-hash")
            val viewport = requireNotNull(page.viewportSize())
            assertTrue(canvas.y >= 0 && canvas.y + canvas.height <= viewport.height.toDouble())
            assertTrue(approval.y >= 0 && approval.y + approval.height <= viewport.height.toDouble())
            captureEvidence("editorial-motion-studio-approved-wide", stable = true)
            page.locator("#motion-details-toggle").clickComposeInMainList()
            page.locator("#motion-scrub").clickComposeInMainList(horizontalFraction = 0.39)
            assertThat(page.locator("#motion-scene-details")).containsText("Daocheng Yading")
            captureEvidence("editorial-motion-studio-fact-wide", stable = true)
            page.locator("#motion-scrub").clickComposeInMainList(horizontalFraction = 0.91)
            assertThat(page.locator("#motion-scene-details")).containsText("OurAirports")
            captureEvidence("editorial-motion-studio-credits-wide", stable = true)
            // Persist an actual reordered revision. Snapshot the initial saved script so the
            // immutable historical response and Undo are tested against bytes from revision 1.
            val originalScript = JsonParser.parseString(savedScript).asJsonObject
            val originalHash = scriptHash(savedScript)
            fun checkStory(script: JsonObject, revision: Int, first: String, second: String, firstFrames: Int, secondFrames: Int) {
                val scenes = script.getAsJsonArray("scenes")
                assertEquals(revision, script.get("revision").asInt)
                assertEquals(4, scenes.size())
                assertTrue(scenes[1].toString().contains(first), "First fact scene must be $first")
                assertTrue(scenes[2].toString().contains(second), "Second fact scene must be $second")
                assertEquals(firstFrames, scenes[1].asJsonObject.get("frames").asInt)
                assertEquals(secondFrames, scenes[2].asJsonObject.get("frames").asInt)
            }
            val daocheng = "f22222222222222222222"
            val elAlto = "f33333333333333333333"
            checkStory(originalScript, 1, daocheng, elAlto, 240, 240)
            val scene0 = page.locator("#editorial-scene-0")
            val scene1 = page.locator("#editorial-scene-1")
            val earlier = page.locator("#editorial-earlier")
            val later = page.locator("#editorial-later")
            val counter = page.locator("#motion-counter")
            assertThat(scene0).containsText("Daocheng Yading")
            clickAuthoring("editorial-scene-0")
            assertThat(earlier).isDisabled()
            assertThat(later).isEnabled()
            clickAuthoring("editorial-later")
            assertThat(scene0).containsText("El Alto")
            assertThat(scene1).containsText("Daocheng Yading")
            assertThat(earlier).isEnabled()
            assertThat(later).isDisabled()
            clickAuthoring("editorial-duration-6")
            assertThat(scene1).containsText("6 s")
            assertThat(counter).containsText("/ 0:16")
            // A real edited composition must survive moving the authoring pane
            // to Save. Never infer draft state from an offscreen enabled node alone.
            clickAuthoring("editorial-save") {
                assertThat(counter).containsText("/ 0:16")
            }
            assertThat(page.locator("#editorial-revision-status")).containsText("Unapproved")
            assertThat(page.locator("#editorial-revision-status")).containsText("v2")
            assertEquals(listOf(1), revisionBarriers)
            checkStory(JsonParser.parseString(savedScript).asJsonObject, 2, elAlto, daocheng, 240, 360)
            val revisedHash = scriptHash(savedScript)
            assertTrue(originalHash != revisedHash)
            assertEquals(originalHash, archivedRevisions.getValue(1).get("scriptHash").asString)
            assertEquals(originalScript, JsonParser.parseString(archivedRevisions.getValue(1).get("script").asString).asJsonObject)

            // Clear the in-memory draft, then reopen through the project list and actual GET.
            val readsBefore = currentReads
            val newProject = page.locator("#editorial-new-project")
            assertThat(newProject).isEnabled()
            newProject.clickComposeInMainList()
            assertThat(page.locator("#editorial-revision-status")).hasCount(0)
            clickAuthoring("editorial-project-${requireNotNull(savedProjectId)}")
            assertThat(page.locator("#editorial-revision-status")).containsText("v2")
            assertEquals(readsBefore + 1, currentReads)
            assertThat(page.locator("#editorial-scene-0")).containsText("El Alto")
            assertThat(page.locator("#editorial-scene-1")).containsText("Daocheng Yading")
            assertThat(page.locator("#editorial-scene-1")).containsText("6 s")
            revealAuthoring("editorial-scene-0")
            assertStoryboardWorkspace(reopened = true)
            captureEvidence("editorial-motion-reopened-storyboard-wide", stable = true)

            // Undo is an immutable historical read plus fresh rights, not a server-side rollback.
            val factsBeforeUndo = factReads
            // A shorter, still-supported desktop uses the same real scroll and Undo control.
            page.setViewportSize(1280, 800)
            assertThat(page.locator("#editorial-studio")).isVisible()
            clickAuthoring("editorial-undo")
            assertThat(page.locator("#editorial-scene-0")).containsText("Daocheng Yading")
            assertThat(page.locator("#editorial-scene-1")).containsText("El Alto")
            assertThat(page.locator("#editorial-scene-1")).containsText("4 s")
            assertEquals(listOf(1), historicalReads)
            assertEquals(factsBeforeUndo + 1, factReads)
            assertEquals(2, savedRevision)
            page.setViewportSize(1440, 1000)
            clickAuthoring("editorial-save")
            assertThat(page.locator("#editorial-revision-status")).containsText("v3")
            assertThat(page.locator("#editorial-revision-status")).containsText("Unapproved")
            assertEquals(listOf(1, 2), revisionBarriers)
            val restoredScript = JsonParser.parseString(savedScript).asJsonObject
            checkStory(restoredScript, 3, daocheng, elAlto, 240, 240)
            // Undo changes only revision identity in the immutable script payload. Revision
            // is hashed canonically, so equal storyboard content is a distinct v3 document.
            val expectedRestored = originalScript.deepCopy().apply { addProperty("revision", 3) }
            assertEquals(expectedRestored, restoredScript)
            val restoredHash = scriptHash(savedScript)
            assertEquals(3, setOf(originalHash, revisedHash, restoredHash).size)
            assertEquals(revisedHash, archivedRevisions.getValue(2).get("scriptHash").asString)
            checkStory(JsonParser.parseString(archivedRevisions.getValue(2).get("script").asString).asJsonObject, 2, elAlto, daocheng, 240, 360)
            clickAuthoring("editorial-rights-confirm")
            clickAuthoring("editorial-approve")
            assertThat(page.locator("#editorial-revision-status")).containsText("Approved")

            // Cancel is non-destructive; only confirmation makes one DELETE request.
            clickAuthoring("editorial-delete-project")
            assertThat(page.locator("#editorial-delete-dialog")).containsText("high-altitude-airports")
            page.locator("#editorial-delete-cancel").clickCompose(requireWholeBounds = true)
            assertThat(page.locator("#editorial-delete-dialog")).hasCount(0)
            assertEquals(0, deleteCalls)
            assertThat(page.locator("#editorial-revision-status")).containsText("Approved")
            clickAuthoring("editorial-delete-project")
            page.locator("#editorial-delete-confirm").clickCompose(requireWholeBounds = true)
            assertThat(page.locator("#editorial-delete-dialog")).hasCount(0)
            assertThat(page.locator("#editorial-revision-status")).hasCount(0)
            assertEquals(1, deleteCalls)
            assertThat(page.locator("#motion-v2-player")).hasCount(0)
            page.setViewportSize(600, 800)
            assertThat(page.locator("#wrapped-tab-editorial")).hasCount(0)
            assertThat(page.locator("#editorial-studio")).hasCount(0)
            page.setViewportSize(1440, 1000)
            page.locator("#wrapped-tab-editorial").clickComposeInMainList()
            page.locator("#editorial-studio").waitFor()

            clickAuthoring("editorial-load-facts")
            assertThat(page.locator("#motion-preview")).isVisible()

            // Mid-session 403 denial must clear all project data and show zero project controls
            allowOwner = false
            allowedConsoleErrorFragments.add("403")
            page.locator("#editorial-refresh").clickComposeInMainList()
            assertThat(page.locator("#editorial-denied")).isVisible()
            assertThat(page.locator("#wrapped-tab-editorial")).hasCount(0)
            assertThat(page.locator("#editorial-studio")).hasCount(0)
            assertThat(page.locator("#editorial-projects-card")).hasCount(0)
            assertThat(page.locator("#editorial-provenance")).hasCount(0)
            assertThat(page.locator("#motion-v2-player")).hasCount(0)
        } finally {
            page.unroute(routePattern)
        }
    }
}
