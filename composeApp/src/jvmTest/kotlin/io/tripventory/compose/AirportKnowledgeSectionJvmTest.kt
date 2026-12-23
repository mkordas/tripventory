package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.tripventory.shared.api.AirportFactDto
import io.tripventory.shared.api.AirportKnowledgeDto
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class AirportKnowledgeSectionJvmTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun emptyGroupsRenderNothing() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val scene = ImageComposeScene(width = 390, height = 400, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    AirportPassportKnowledge(groups = emptyList(), onOpenUrl = {})
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            assertNull(findByTag(scene, "airport-passport-knowledge"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun allSixGroupsRenderInOrderAndSourcesExpandToOpenSafeUrl() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val dto = AirportKnowledgeDto(
            facts = listOf(
                AirportFactDto("WATER_REFILL", "YES", listOf("https://example.test/water"), "2026-12-20", stale = false),
                AirportFactDto("SIGNATURE_AMENITY", "changi.jewel", listOf("https://example.test/jewel"), "2026-11-15", stale = false, localizedText = "Jewel Rain Vortex"),
                AirportFactDto("CITY_RAIL_MIN", "28", listOf("https://example.test/rail"), "2026-10-01", stale = false),
                AirportFactDto("AIRSIDE_LOUNGES", "3", listOf("https://example.test/lounges"), "2026-09-10", stale = false),
                AirportFactDto("OPEN_24H", "NO", listOf("https://example.test/hours"), "2026-08-05", stale = false),
                AirportFactDto("TRANSIT_VISA_REQUIRED", "YES", listOf("https://example.test/visa"), "2026-07-01", stale = false),
            ),
        )
        val groups = buildAirportKnowledgeGroups(dto, strings)
        val openedUrls = mutableListOf<String>()
        val scene = ImageComposeScene(width = 480, height = 1600, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    AirportPassportKnowledge(groups = groups, onOpenUrl = { openedUrls += it })
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val expectedOrder = listOf("transit", "rest", "lounges", "getting_there", "highlights", "practical")
            val tops = expectedOrder.map { key ->
                assertNotNull(findByTag(scene, "airport-knowledge-group-$key"), "Missing group $key").boundsInRoot.top
            }
            assertEquals(tops.sorted(), tops)

            val visa = assertNotNull(findByTag(scene, "airport-knowledge-fact-transit_visa_required"))
            assertTrue(semanticText(visa).contains("Yes"))

            assertNull(findByTag(scene, "airport-knowledge-sources-transit"))
            val toggle = assertNotNull(findByTag(scene, "airport-knowledge-sources-toggle-transit"))
            assertTrue(toggle.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(64_000_000L).close()
            scene.render(96_000_000L).close()

            val sources = assertNotNull(findByTag(scene, "airport-knowledge-sources-transit"))
            assertTrue(semanticText(sources).contains("Checked July 2026"))
            val link = findFirstClickable(sources)
            assertNotNull(link, "Expected clickable source link")
            assertTrue(link.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            assertEquals(listOf("https://example.test/visa"), openedUrls)
        } finally {
            scene.close()
        }
    }

    @Test
    fun narrow360dpAt200PercentScaleStacksFactRowAndKeepsLongSourceLinkBounded() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val dto = AirportKnowledgeDto(
            facts = listOf(
                AirportFactDto(
                    code = "TRANSIT_VISA_REQUIRED",
                    value = "YES",
                    sourceUrls = listOf(
                        "https://very-long-airport-information-domain.example.test/facilities/very-long-path-for-transit-visa-guidance-and-border-requirements",
                        "https://very-long-airport-information-domain.example.test/facilities/second-very-long-path-for-transit-connections-and-passport-control",
                    ),
                    verifiedOn = "2026-12-01",
                    stale = false,
                ),
            ),
        )
        val groups = buildAirportKnowledgeGroups(dto, strings)
        val density = Density(1f, fontScale = 2f)
        val scene = ImageComposeScene(width = 360, height = 1200, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(
                    LocalUiStrings provides strings,
                    LocalDensity provides density,
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        AirportPassportKnowledge(groups = groups, onOpenUrl = {})
                    }
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val fact = assertNotNull(findByTag(scene, "airport-knowledge-fact-transit_visa_required"))
            assertTrue(fact.boundsInRoot.width > 0f && fact.boundsInRoot.right <= 360f)

            val toggle = assertNotNull(findByTag(scene, "airport-knowledge-sources-toggle-transit"))
            assertTrue(toggle.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(64_000_000L).close()
            scene.render(96_000_000L).close()

            val sources = assertNotNull(findByTag(scene, "airport-knowledge-sources-transit"))
            val link = assertNotNull(findFirstClickable(sources))
            assertTrue(link.boundsInRoot.width > 0f && link.boundsInRoot.right <= 360f)
        } finally {
            scene.close()
        }
    }

    private fun semanticText(node: SemanticsNode): String =
        (node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text } +
            " " + node.children.joinToString(" ") { semanticText(it) }).trim()

    private fun findFirstClickable(node: SemanticsNode): SemanticsNode? {
        if (node.config.getOrNull(SemanticsActions.OnClick) != null) return node
        for (child in node.children) {
            findFirstClickable(child)?.let { return it }
        }
        return null
    }

    private fun findByTag(scene: ImageComposeScene, tag: String): SemanticsNode? =
        scene.semanticsOwners.firstNotNullOfOrNull { findByTag(it.unmergedRootSemanticsNode, tag) }

    private fun findByTag(node: SemanticsNode, tag: String): SemanticsNode? {
        if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
        for (child in node.children) {
            findByTag(child, tag)?.let { return it }
        }
        return null
    }
}
