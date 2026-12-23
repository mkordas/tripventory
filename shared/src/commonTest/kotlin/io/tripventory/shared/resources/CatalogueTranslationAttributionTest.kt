package io.tripventory.shared.resources

import io.tripventory.shared.api.ExploreMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CatalogueTranslationAttributionTest {
    private val readyPolicy = CatalogueTranslationPolicy(
        context = "attribution-fixture",
        editorial = listOf("en", "pl"),
        publicPrefixes = listOf("fixture.automatic."),
        attributionReady = true
    )

    private val unreadyPolicy = readyPolicy.copy(attributionReady = false)

    private val sampleLocales = mapOf(
        "en" to mapOf(
            "fixture.human.description" to "Alpine ridge trail.",
            "fixture.automatic.description" to "Stone coastal lighthouse.",
            "fixture.fallback.description" to "Terraced limestone amphitheater."
        ),
        "pl" to mapOf(
            "fixture.human.description" to "Górski szlak graniowy.",
            "fixture.automatic.description" to "Kamienna latarnia morska."
        ),
        "de" to mapOf(
            "fixture.human.description" to "Alpiner Gratweg.",
            "fixture.automatic.description" to "Steinerner Küstenleuchtturm."
        )
    )

    private val sampleState = CatalogueTranslationState.parseTsv(
        """
        key	locale	source_sha256	method	checked_on	target_sha256	cache_id
        fixture.human.description	pl	aaa	HUMAN	2026-12-23
        fixture.human.description	de	aaa	HUMAN	2026-12-23
        fixture.automatic.description	pl	bbb	HUMAN	2026-12-23
        fixture.automatic.description	de	bbb	GOOGLE	2026-12-23	ccc	ddd
        """.trimIndent()
    )

    @Test
    fun `lookup preserves human automatic and fallback provenance across locales`() {
        val pack = CatalogueTranslationPack(sampleLocales, sampleState, readyPolicy)

        val deHuman = assertNotNull(pack.lookup("fixture.human.description", "de-DE"))
        assertEquals("Alpiner Gratweg.", deHuman.text)
        assertEquals("de", deHuman.locale)
        assertEquals(TranslationMethod.HUMAN, deHuman.method)
        assertFalse(deHuman.isGoogleTranslated)

        val deAuto = assertNotNull(pack.lookup("fixture.automatic.description", "de"))
        assertEquals("Steinerner Küstenleuchtturm.", deAuto.text)
        assertEquals("de", deAuto.locale)
        assertEquals(TranslationMethod.GOOGLE, deAuto.method)
        assertTrue(deAuto.isGoogleTranslated)

        val plAutoIsHuman = assertNotNull(pack.lookup("fixture.automatic.description", "pl"))
        assertEquals("Kamienna latarnia morska.", plAutoIsHuman.text)
        assertEquals("pl", plAutoIsHuman.locale)
        assertEquals(TranslationMethod.HUMAN, plAutoIsHuman.method)
        assertFalse(plAutoIsHuman.isGoogleTranslated)

        val deFallback = assertNotNull(pack.lookup("fixture.fallback.description", "de"))
        assertEquals("Terraced limestone amphitheater.", deFallback.text)
        assertEquals("en", deFallback.locale)
        assertEquals(TranslationMethod.SOURCE, deFallback.method)
        assertFalse(deFallback.isGoogleTranslated)
        assertTrue(deFallback.isFallbackFor("de"))
    }

    @Test
    fun `unsupported surface or unready policy falls back to authored source instead of unattributed Google text`() {
        val readyPack = CatalogueTranslationPack(sampleLocales, sampleState, readyPolicy)
        val unsupported = assertNotNull(
            readyPack.lookup("fixture.automatic.description", "de", supportsAttribution = false)
        )
        assertEquals("Stone coastal lighthouse.", unsupported.text)
        assertEquals("en", unsupported.locale)
        assertEquals(TranslationMethod.SOURCE, unsupported.method)
        assertFalse(unsupported.isGoogleTranslated)

        val unreadyPack = CatalogueTranslationPack(sampleLocales, sampleState, unreadyPolicy)
        val unready = assertNotNull(unreadyPack.lookup("fixture.automatic.description", "de"))
        assertEquals("Stone coastal lighthouse.", unready.text)
        assertEquals("en", unready.locale)
        assertEquals(TranslationMethod.SOURCE, unready.method)
        assertFalse(unready.isGoogleTranslated)

        // Missing provenance on a machine-scoped prefix also fails closed to authored source.
        val missingProvenancePack = CatalogueTranslationPack(sampleLocales, emptyMap(), readyPolicy)
        val missing = assertNotNull(missingProvenancePack.lookup("fixture.automatic.description", "de"))
        assertEquals("Stone coastal lighthouse.", missing.text)
        assertEquals("en", missing.locale)
        assertEquals(TranslationMethod.SOURCE, missing.method)
    }

    @Test
    fun `indexable html applies Google mtfrom markup only for Google translations and escapes html`() {
        val google = AttributedCatalogueText(
            text = """Harbor <light> & "pier"""",
            locale = "de-DE",
            sourceLocale = "en",
            method = TranslationMethod.GOOGLE
        )
        assertEquals("de-x-mtfrom-en", google.htmlLangTag())
        assertEquals(
            """<span lang="de-x-mtfrom-en">Harbor &lt;light&gt; &amp; &quot;pier&quot;</span>""",
            google.toIndexableHtml("span")
        )

        val unknownGoogle = AttributedCatalogueText("Text", locale = "", sourceLocale = "", method = TranslationMethod.GOOGLE)
        assertEquals("und-x-mtfrom-und", unknownGoogle.htmlLangTag())

        val human = AttributedCatalogueText("Alpiner Gratweg.", locale = "de", sourceLocale = "en", method = TranslationMethod.HUMAN)
        assertEquals("de", human.htmlLangTag())
        assertEquals("""<p lang="de">Alpiner Gratweg.</p>""", human.toIndexableHtml("p"))
    }

    @Test
    fun `policy parser fails closed on malformed input`() {
        assertNull(CatalogueTranslationPolicy.parse("not json"))
        assertNull(CatalogueTranslationPolicy.parse("""{"context":"x","editorial":["pl"],"public_prefixes":["a."],"attribution_ready":true}"""))
        assertNull(CatalogueTranslationPolicy.parse("""{"context":"x","editorial":["en"],"public_prefixes":[],"attribution_ready":true}"""))
        val valid = CatalogueTranslationPolicy.parse(
            """{"context":"places","editorial":["en","pl"],"public_prefixes":["place."],"attribution_ready":false}"""
        )
        assertNotNull(valid)
        assertFalse(valid.attributionReady)
        assertFalse(valid.allowsGoogle("place.desc", "de"))
    }

    @Test
    fun `snapshot metadata and pack fingerprints invalidate when Google provenance changes`() {
        val packHuman = CatalogueTranslationPack(
            sampleLocales,
            sampleState + (("fixture.automatic.description" to "de") to TranslationStateRow(
                "fixture.automatic.description", "de", "bbb", TranslationMethod.HUMAN, "2026-12-23"
            )),
            readyPolicy
        )
        val packGoogle = CatalogueTranslationPack(sampleLocales, sampleState, readyPolicy)
        assertNotEquals(packHuman.canonicalFingerprint(), packGoogle.canonicalFingerprint())

        val packUnready = CatalogueTranslationPack(sampleLocales, sampleState, unreadyPolicy)
        assertNotEquals(packGoogle.canonicalFingerprint(), packUnready.canonicalFingerprint())

        val snapshotHuman = ExploreMetadata(
            prominence = 10,
            localizedDescriptions = mapOf("en" to "Stone coastal lighthouse.", "de" to "Steinerner Küstenleuchtturm."),
            machineTranslatedDescriptionLocales = emptySet()
        )
        val snapshotGoogle = snapshotHuman.copy(machineTranslatedDescriptionLocales = setOf("de"))
        assertNotEquals(snapshotHuman.encoded(), snapshotGoogle.encoded())

        val resolvedSupported = assertNotNull(snapshotGoogle.resolveDescription("de", supportsAttribution = true))
        assertTrue(resolvedSupported.isGoogleTranslated)
        assertEquals("Steinerner Küstenleuchtturm.", resolvedSupported.text)

        val resolvedUnsupported = assertNotNull(snapshotGoogle.resolveDescription("de", supportsAttribution = false))
        assertFalse(resolvedUnsupported.isGoogleTranslated)
        assertEquals("en", resolvedUnsupported.locale)
        assertEquals("Stone coastal lighthouse.", resolvedUnsupported.text)

        val resolvedHuman = assertNotNull(snapshotHuman.resolveDescription("de", supportsAttribution = true))
        assertFalse(resolvedHuman.isGoogleTranslated)
        assertEquals(TranslationMethod.HUMAN, resolvedHuman.method)
    }
}
