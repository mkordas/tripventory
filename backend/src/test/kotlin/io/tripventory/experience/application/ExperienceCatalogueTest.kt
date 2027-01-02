package io.tripventory.experience.application

import io.tripventory.shared.api.AlternativeReason
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceVariantLabel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class ExperienceCatalogueTest {
    private val today = LocalDate.of(2026, 12, 22)
    private val locales = ExperienceCatalogue.SHIPPED_LOCALES.associateWith { loc ->
        mapOf("sig.a" to "Signature $loc", "fac.a" to "Factor $loc")
    }

    private fun shard(
        name: String = "anchors",
        profiles: String = "${ExperienceCatalogue.PROFILE_HEADER}\n" +
            "curated:alpha\t4-5,9-10\t7-8\tOPENING\t60-90\tCONSISTENT\tWORLD_JOURNEY\tsig.a\t\t\thttps://example.org/a\t2026-12-01\n",
        factors: String = "${ExperienceCatalogue.FACTOR_HEADER}\n" +
            "curated:alpha\tCROWD_PRESSURE\tDIMINISHES\tHIGH\tfac.a\thttps://example.org/a\t2026-12-01\n",
        localePacks: Map<String, Map<String, String>> = locales,
        alternatives: String = ExperienceCatalogue.ALTERNATIVE_HEADER + "\n",
    ) = ExperienceShardInput(name, profiles, factors, localePacks, alternatives)

    @Test
    fun `Matterhorn preserves sourced short visit and separate unverified owner planning duration`() {
        val guide = requireNotNull(ExperienceCatalogueSource().buildGuide(
            UUID.fromString("d6347f0c-a9dc-8e1b-dc49-837ce4a3035e"), "en", LocalDate.now(ZoneOffset.UTC),
        ))
        assertEquals(180, guide.typicalDuration?.minMinutes)
        assertEquals(360, guide.typicalDuration?.maxMinutes)
        assertNull(guide.multiDayDuration)
        assertEquals("2026-12-21", guide.verifiedOn)
        assertTrue(guide.sourceUrls.isNotEmpty())
        val editorial = requireNotNull(guide.estimatedProfile)
        assertEquals(180, editorial.duration?.minMinutes)
        assertEquals(8640, editorial.duration?.maxMinutes)
        assertTrue(editorial.bestMonths.isEmpty() && editorial.avoidMonths.isEmpty())
        assertNull(editorial.bestTimeOfDay)
        assertNull(editorial.reliability)
        assertNull(editorial.detourWorthiness)
        assertEquals(360, guide.effectiveDuration?.maxMinutes)
    }

    @Test
    fun `shipped anchors shard loads cleanly and serves localized EN and PL guides`() {
        val source = ExperienceCatalogueSource()
        val colosseum = UUID.fromString("a1a0a188-efdc-6a1d-2abe-b9980c45fb1c")
        val shippedToday = LocalDate.now(ZoneOffset.UTC)
        val en = requireNotNull(source.buildGuide(colosseum, "en", shippedToday))
        assertTrue(en.hasFreshContent)
        assertEquals(75, en.typicalDuration?.minMinutes)
        assertTrue(en.factors.any { it.code == ExperienceFactorCode.TIME_LIMIT_INSIDE })
        assertEquals(2, en.variants.size)
        assertEquals(ExperienceVariantLabel.ARENA_ACCESS, en.variants.single { it.variantId == "arena" }.label)
        assertEquals(ExperienceVariantLabel.AMPHITHEATRE_ENTRY, en.variants.single { it.variantId == "standard" }.label)
        assertEquals(90L, en.variants.single { it.variantId == "arena" }.factors.single { it.code == ExperienceFactorCode.TIME_LIMIT_INSIDE }.measurement?.maximum)
        val pl = requireNotNull(source.buildGuide(colosseum, "pl", shippedToday))
        assertTrue(pl.proTip!!.contains("75 minut"))
        assertNull(source.buildGuide(UUID.randomUUID(), "en", shippedToday))
    }

    @Test
    fun `estimates carry planning hints but no verification and no verified wire facts`() {
        val source = ExperienceCatalogueSource()
        val today = LocalDate.now(ZoneOffset.UTC)
        val rows = requireNotNull(javaClass.getResource("/catalogue/experience/estimates.tsv"))
            .readText().lineSequence().drop(1).filter { it.isNotBlank() }.map { it.split('\t') }.toList()
        assertTrue(rows.size >= 1382)
        rows.forEach { row ->
            assertTrue(row[1].isNotEmpty() && row[4].isNotEmpty())
            assertTrue(row[10].isEmpty() && row[11].isEmpty())
            val parsed = requireNotNull(source.catalogue(today).profileOf(row[0]))
            assertNull(parsed.verifiedOn)
        }
        val aconcagua = requireNotNull(source.buildGuide(UUID.fromString("1a9fa232-34f0-652f-6bdd-782001f01171"), "en", today))
        assertNull(aconcagua.verifiedOn)
        assertTrue(aconcagua.sourceUrls.isEmpty() && aconcagua.bestMonths.isEmpty())
        assertNull(aconcagua.typicalDuration)
        assertNull(aconcagua.multiDayDuration)
        assertEquals(20160, aconcagua.estimatedProfile?.duration?.maxMinutes)
        val invalid = "${ExperienceCatalogue.PROFILE_HEADER}\ncurated:alpha\t4-5\t\t\t60-90\t\t\t\t\t\t\t2026-12-01\n"
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parse(listOf(shard(profiles = invalid)), { true }, today)
        }
    }

    @Test
    fun `editorial factors cannot carry verification or leak into sourced variants`() {
        val profiles = ExperienceCatalogue.EXTENDED_PROFILE_HEADER + "\n" +
            "curated:alpha\t4-5\t7-8\tOPENING\t60-90\tCONSISTENT\tWORLD_JOURNEY\tsig.a\t\t\thttps://example.org/a\t2026-12-01\tstandard\tSTANDARD_ENTRY\n"
        val packs = ExperienceCatalogue.SHIPPED_LOCALES.associateWith { mapOf("sig.a" to "Signature") }
        val header = ExperienceCatalogue.VARIANT_FACTOR_HEADER + "\n"
        val row = "curated:alpha\tCROWD_PRESSURE\tDIMINISHES\tHIGH\t\t\t"
        for (tail in listOf("2026-12-01\t\t\t", "\t\t\tstandard", "\tPRESENT\t\t")) {
            assertThrows(IllegalArgumentException::class.java) {
                ExperienceCatalogue.parse(listOf(shard(profiles = profiles, factors = header + row + tail + "\n", localePacks = packs)), { true }, today)
            }
        }
        val parsed = ExperienceCatalogue.parse(listOf(shard(profiles = profiles,
            factors = header + row + "\t\t\t\n", localePacks = packs)), { true }, today)
        assertNull(parsed.factorsOf("curated:alpha").single().verifiedOn)
        assertTrue(parsed.factorsOf("curated:alpha", "standard").isEmpty())
    }

    @Test
    fun `shipped anchors expose independently scoped Eiffel Skocjan and Matterhorn variants`() {
        val source = ExperienceCatalogueSource()
        val today = LocalDate.now(ZoneOffset.UTC)
        val eiffel = requireNotNull(source.buildGuide(UUID.fromString("e2a21283-f9b7-26e7-864c-b426d39a2a7e"), "en", today))
        assertEquals(
            setOf("stairs-second-floor", "lift-second-floor", "summit-lift", "stairs-summit"),
            eiffel.variants.map { it.variantId }.toSet(),
        )
        assertEquals(674L, eiffel.variants.single { it.variantId == "stairs-second-floor" }
            .factors.single { it.code == ExperienceFactorCode.MANY_STAIRS }.measurement?.maximum)
        assertEquals(
            setOf(
                ExperienceVariantLabel.STAIRS_SECOND_FLOOR,
                ExperienceVariantLabel.SECOND_FLOOR_LIFT,
                ExperienceVariantLabel.SUMMIT_LIFT,
                ExperienceVariantLabel.STAIRS_THEN_LIFT,
            ),
            eiffel.variants.map { it.label }.toSet(),
        )
        val lift = eiffel.variants.single { it.variantId == "lift-second-floor" }
        assertEquals(90, lift.typicalDuration?.minMinutes)
        assertEquals(90, lift.typicalDuration?.maxMinutes)
        val partial = lift.factors.single { it.code == ExperienceFactorCode.PARTIAL_STEP_FREE_ACCESS }
        assertTrue(partial.detail!!.contains("lower level"))
        assertTrue(lift.factors.none { it.code == ExperienceFactorCode.STEP_FREE_ACCESS })
        assertEquals(90L, lift.factors.single { it.code == ExperienceFactorCode.LIFT_BOOKING_OPENS_AHEAD }.measurement?.maximum)
        assertTrue(eiffel.variants.none { variant -> variant.factors.any { it.code == ExperienceFactorCode.ADMISSION_PRICE } })
        val skocjan = requireNotNull(source.buildGuide(UUID.fromString("f1b367c8-b64e-36ad-daa2-088da0a4e92c"), "en", today))
        assertEquals(setOf("standard", "extended"), skocjan.variants.map { it.variantId }.toSet())
        val extended = skocjan.variants.single { it.variantId == "extended" }
        assertEquals(150, extended.typicalDuration?.minMinutes)
        assertEquals(180, extended.typicalDuration?.maxMinutes)
        assertTrue(extended.proTip!!.contains("if open"))
        assertTrue(extended.factors.single { it.code == ExperienceFactorCode.GUIDE_REQUIRED }.detail!!.contains("independently"))
        assertTrue(extended.factors.single { it.code == ExperienceFactorCode.PHOTO_RESTRICTED }.detail!!.contains("inside"))
        assertTrue(skocjan.variants.single { it.variantId == "extended" }.factors.any { it.code == ExperienceFactorCode.PHOTO_RESTRICTED })
        assertNull(skocjan.variants.single { it.variantId == "extended" }
            .factors.single { it.code == ExperienceFactorCode.MANY_STAIRS }.measurement)
        val matterhorn = requireNotNull(source.buildGuide(UUID.fromString("d6347f0c-a9dc-8e1b-dc49-837ce4a3035e"), "pl", today))
        assertEquals(setOf("viewing", "hoernli-ascent"), matterhorn.variants.map { it.variantId }.toSet())
        val viewing = matterhorn.variants.single { it.variantId == "viewing" }
        assertTrue(viewing.sourceUrls.any { it.contains("riffelsee") })
        assertTrue(viewing.sourceUrls.any { it.contains("kirchbruecke") })
        assertTrue(viewing.sourceUrls.none { it.contains("gornergrat") || it.contains("Magazinbeitraege") })
        val ascent = matterhorn.variants.single { it.variantId == "hoernli-ascent" }
        assertEquals(listOf(7 to 8), ascent.bestMonths.map { it.startMonth to it.endMonth })
        assertTrue(ascent.proTip!!.contains("połowa września"))
        assertTrue(ascent.proTip!!.contains("Aklimatyzacja konieczna"))
        ExperienceCatalogue.SHIPPED_LOCALES.forEach { locale ->
            val localizedEiffel = requireNotNull(source.buildGuide(UUID.fromString("e2a21283-f9b7-26e7-864c-b426d39a2a7e"), locale, today))
            assertFalse(localizedEiffel.variants.single { it.variantId == "lift-second-floor" }.proTip.isNullOrBlank())
            val localizedSkocjan = requireNotNull(source.buildGuide(UUID.fromString("f1b367c8-b64e-36ad-daa2-088da0a4e92c"), locale, today))
            assertFalse(localizedSkocjan.variants.single { it.variantId == "extended" }.proTip.isNullOrBlank())
        }
        assertTrue(matterhorn.variants.single { it.variantId == "hoernli-ascent" }.factors.none { it.code == ExperienceFactorCode.GUIDE_REQUIRED })
        assertEquals(
            4478L,
            matterhorn.variants.single { it.variantId == "hoernli-ascent" }
                .factors.single { it.code == ExperienceFactorCode.ALTITUDE_EXPOSURE }.measurement?.maximum,
        )
        val trevi = requireNotNull(source.buildGuide(UUID.fromString("4efda03a-e00f-a1c5-67b1-ef8b0f0333be"), "en", today))
        assertEquals(setOf("exterior", "basin"), trevi.variants.map { it.variantId }.toSet())
        val colosseum = requireNotNull(source.buildGuide(UUID.fromString("a1a0a188-efdc-6a1d-2abe-b9980c45fb1c"), "en", today))
        assertEquals(setOf("standard", "arena"), colosseum.variants.map { it.variantId }.toSet())
    }

    @Test
    fun `reusable variant label requires a variant identity and can be its only profile field`() {
        val fields = listOf("curated:alpha") + List(9) { "" } + listOf(
            "https://example.org/a", "2026-12-01", "arena", "SPECIAL_ACCESS", "ARENA_ACCESS",
        )
        val profiles = "${ExperienceCatalogue.LABELED_PROFILE_HEADER}\n" + fields.joinToString("\t") + "\n"
        val catalogue = ExperienceCatalogue.parse(
            listOf(shard(profiles = profiles, factors = ExperienceCatalogue.FACTOR_HEADER + "\n", localePacks = emptyMap())),
            { it == "curated:alpha" },
            today,
        )
        assertEquals(ExperienceVariantLabel.ARENA_ACCESS, catalogue.variantsOf("curated:alpha").single().variantLabel)
        val invalid = profiles.replace("\tarena\tSPECIAL_ACCESS\t", "\t\t\t")
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parse(
                listOf(shard(profiles = invalid, factors = ExperienceCatalogue.FACTOR_HEADER + "\n", localePacks = emptyMap())),
                { it == "curated:alpha" },
                today,
            )
        }
    }

    @Test
    fun `alternatives expire after the inclusive 24 month boundary and never count as authored coverage`() {
        val source = ExperienceCatalogueSource()
        val id = UUID.fromString("a1a0a188-efdc-6a1d-2abe-b9980c45fb1c")
        val boundary = LocalDate.of(2028, 12, 1)
        val guide = requireNotNull(source.buildGuide(id, "en", boundary, includeAlternatives = true))
        assertEquals(AlternativeReason.EASIER_BOOKING, guide.alternatives.single().reason)
        assertTrue(source.buildGuide(id, "en", boundary)?.alternatives.isNullOrEmpty())
        val expired = source.buildGuide(id, "en", boundary.plusDays(1), includeAlternatives = true)
        assertTrue(expired?.alternatives.isNullOrEmpty())
    }

    @Test
    fun `alternative shard loads and missing shard yields no alternatives`() {
        val alternatives = ExperienceCatalogue.ALTERNATIVE_HEADER + "\n" +
            "curated:alpha\tcurated:beta\tBETTER_VALUE\talt.a\thttps://example.org/alt\t2026-12-01\n"
        val localePacks = locales.mapValues { (loc, entries) -> entries + ("alt.a" to "Alternative $loc") }
        val catalogue = ExperienceCatalogue.parse(
            listOf(shard(localePacks = localePacks, alternatives = alternatives)),
            { it == "curated:alpha" || it == "curated:beta" },
            today,
        )
        val record = catalogue.alternativesOf("curated:alpha").single()
        assertEquals("curated:beta", record.alternativePlaceKey)
        assertEquals(AlternativeReason.BETTER_VALUE, record.reason)
        assertTrue(catalogue.alternativesOf("curated:beta").isEmpty())

        val withoutAlternatives = ExperienceCatalogue.parse(
            listOf(shard()),
            { it == "curated:alpha" },
            today,
        )
        assertTrue(withoutAlternatives.alternativesOf("curated:alpha").isEmpty())
    }

    @Test
    fun `alternative parser rejects self-links duplicates missing notes and insecure sources`() {
        fun parse(row: String) = ExperienceCatalogue.parse(
            listOf(shard(alternatives = ExperienceCatalogue.ALTERNATIVE_HEADER + "\n" + row)),
            { it == "curated:alpha" || it == "curated:beta" },
            today,
        )

        assertThrows(IllegalArgumentException::class.java) {
            parse("curated:alpha\tcurated:alpha\tBETTER_VALUE\tfac.a\thttps://example.org/alt\t2026-12-01\n")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parse(
                "curated:alpha\tcurated:beta\tBETTER_VALUE\tfac.a\thttps://example.org/alt\t2026-12-01\n" +
                    "curated:alpha\tcurated:beta\tLOWER_CROWDS\tfac.a\thttps://example.org/alt\t2026-12-01\n",
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            parse("curated:alpha\tcurated:beta\tBETTER_VALUE\t\thttps://example.org/alt\t2026-12-01\n")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parse("curated:alpha\tcurated:beta\tBETTER_VALUE\tfac.a\thttp://insecure.example.org\t2026-12-01\n")
        }
    }

    @Test
    fun `stale renovation factor drops detail while fresh profile remains`() {
        val source = ExperienceCatalogueSource()
        val acropolis = UUID.fromString("405c2e5e-5f5b-6fda-8945-b7ce9916b96f")
        // Validate the shipped catalogue at the actual date before simulating anchor ageing.
        source.catalogue(LocalDate.now(ZoneOffset.UTC))
        // Closure detail expires sooner than the profile.
        val future = LocalDate.of(2027, 5, 1)
        val guide = requireNotNull(source.buildGuide(acropolis, "en", future))
        assertFalse(guide.stale)
        val reno = guide.factors.first { it.code == ExperienceFactorCode.SCAFFOLDING }
        assertTrue(reno.stale)
        assertNull(reno.detail)
        // The profile itself is stale and 60m altitude factor on Matterhorn stays fresh.
        val matterhorn = UUID.fromString("d6347f0c-a9dc-8e1b-dc49-837ce4a3035e")
        val later = LocalDate.of(2030, 2, 1)
        val matGuide = requireNotNull(source.buildGuide(matterhorn, "en", later))
        assertTrue(matGuide.stale)
        assertTrue(matGuide.bestMonths.isEmpty())
        assertTrue(matGuide.freshFactors().any { it.code == ExperienceFactorCode.ALTITUDE_EXPOSURE })
    }

    @Test
    fun `parser rejects overlapping months, bad duration, duplicate factor, missing key, and oversized shard`() {
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parse(
                listOf(shard(profiles = "${ExperienceCatalogue.PROFILE_HEADER}\ncurated:alpha\t4-6\t6-8\tOPENING\t60-90\tCONSISTENT\tWORLD_JOURNEY\tsig.a\t\t\thttps://example.org/a\t2026-12-01\n")),
                isKnownPlaceKey = { it == "curated:alpha" },
                today = today,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parse(
                listOf(shard(profiles = "${ExperienceCatalogue.PROFILE_HEADER}\ncurated:alpha\t4-5\t\tOPENING\t120-60\tCONSISTENT\tWORLD_JOURNEY\tsig.a\t\t\thttps://example.org/a\t2026-12-01\n")),
                isKnownPlaceKey = { it == "curated:alpha" },
                today = today,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parse(
                listOf(
                    shard(
                        factors = "${ExperienceCatalogue.FACTOR_HEADER}\n" +
                            "curated:alpha\tCROWD_PRESSURE\tDIMINISHES\tHIGH\tfac.a\thttps://example.org/a\t2026-12-01\n" +
                            "curated:alpha\tCROWD_PRESSURE\tDIMINISHES\tLOW\tfac.a\thttps://example.org/a\t2026-12-01\n",
                    ),
                ),
                isKnownPlaceKey = { it == "curated:alpha" },
                today = today,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parse(
                listOf(shard(localePacks = locales + ("pl" to mapOf("sig.a" to "Brak fac.a")))),
                isKnownPlaceKey = { it == "curated:alpha" },
                today = today,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parse(
                listOf(shard(profiles = "${ExperienceCatalogue.PROFILE_HEADER}\n" + "x".repeat(ExperienceCatalogue.MAX_SHARD_BYTES + 10))),
                isKnownPlaceKey = { true },
                today = today,
            )
        }
    }

    @Test
    fun `structured-only shard needs no locale packs and rejects prose keys`() {
        val raw = shard(
            profiles = ExperienceCatalogue.PROFILE_HEADER + "\ncurated:alpha\t4-5\t7-8\tOPENING\t60-90\tCONSISTENT\tWORLD_JOURNEY\t\t\t\thttps://example.org/a\t2026-12-01\n",
            factors = ExperienceCatalogue.EXTENDED_FACTOR_HEADER + "\ncurated:alpha\tGUIDE_REQUIRED\tCONDITION\tHIGH\t\thttps://example.org/a\t2026-12-01\tPRESENT\t\n",
            localePacks = emptyMap(),
        )
        val catalogue = ExperienceCatalogue.parse(listOf(raw), { it == "curated:alpha" }, today)
        assertEquals(ExperienceFactorCode.GUIDE_REQUIRED, catalogue.factorsOf("curated:alpha").single().code)
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parse(listOf(shard(localePacks = emptyMap())), { it == "curated:alpha" }, today)
        }
    }

    @Test
    fun `extended factor schema parses explicit state and amount`() {
        val catalogue = ExperienceCatalogue.parse(listOf(shard(factors =
            ExperienceCatalogue.EXTENDED_FACTOR_HEADER + "\ncurated:alpha\tADMISSION_PRICE\tCONDITION\tLOW\tfac.a\thttps://example.org/a\t2026-12-01\tPRESENT\tCURRENCY_MINOR:200:300:USD:2\n"
        )), { it == "curated:alpha" }, today)
        assertEquals(200L, catalogue.factorsOf("curated:alpha").single().measurement?.minimum)
    }

    @Test
    fun `reject measurement unit incompatible with factor code`() {
        val row = "curated:alpha\tADMISSION_PRICE\tCONDITION\tLOW\tfac.a\thttps://example.org/a\t2026-12-01\tPRESENT\tMETRES:10:20\n"
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parse(listOf(shard(factors = ExperienceCatalogue.EXTENDED_FACTOR_HEADER + "\n" + row)),
                { it == "curated:alpha" }, today)
        }
    }

    @Test
    fun `reject non-USD admission price`() {
        val row = "curated:alpha\tADMISSION_PRICE\tCONDITION\tLOW\tfac.a\thttps://example.org/a\t2026-12-01\tPRESENT\tCURRENCY_MINOR:1800:1800:EUR:2\n"
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parse(listOf(shard(factors = ExperienceCatalogue.EXTENDED_FACTOR_HEADER + "\n" + row)),
                { it == "curated:alpha" }, today)
        }
    }

    @Test
    fun `day-bound cache retries content error next day and never caches runtime error`() {
        var calls = 0
        val cache = ShippedExperienceCache { date ->
            calls++
            when (calls) {
                1 -> throw ExperienceContentException("future verified_on on $date")
                2 -> throw RuntimeException("transient db failure")
                else -> ExperienceCatalogue.parse(listOf(shard()), { it == "curated:alpha" }, date)
            }
        }
        assertThrows(ExperienceContentException::class.java) { cache.get(today) }
        assertThrows(ExperienceContentException::class.java) { cache.get(today) }
        assertEquals(1, calls)
        assertThrows(RuntimeException::class.java) { cache.get(today.plusDays(1)) }
        assertEquals(2, calls)
        assertNotNull(cache.get(today.plusDays(1)))
        assertEquals(3, calls)
    }

    @Test
    fun `parseBindings rejects uppercase UUIDs and duplicates`() {
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parseBindings(
                "${ExperienceCatalogue.IDENTITIES_HEADER}\ncurated:alpha\tA1A0A188-EFDC-6A1D-2ABE-B9980C45FB1C\n",
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parseBindings(
                "${ExperienceCatalogue.IDENTITIES_HEADER}\n" +
                    "curated:alpha\ta1a0a188-efdc-6a1d-2abe-b9980c45fb1c\n" +
                    "curated:beta\ta1a0a188-efdc-6a1d-2abe-b9980c45fb1c\n",
            )
        }
    }

    @Test
    fun `loadShipped accepts profile-only extra shard alongside anchors and rejects missing anchors`() {
        val resources = mutableMapOf(
            "catalogue/experience/anchors.tsv" to "${ExperienceCatalogue.PROFILE_HEADER}\n" +
                "curated:alpha\t4-5\t\tOPENING\t60-90\tCONSISTENT\tWORLD_JOURNEY\tsig.a\t\t\thttps://example.org/a\t2026-12-01\n",
            "catalogue/experience-factors/anchors.tsv" to "${ExperienceCatalogue.FACTOR_HEADER}\n" +
                "curated:alpha\tCROWD_PRESSURE\tDIMINISHES\tHIGH\tfac.a\thttps://example.org/a\t2026-12-01\n",
            "catalogue/experience/extra.tsv" to "${ExperienceCatalogue.PROFILE_HEADER}\n" +
                "curated:beta\t6-8\t\tMORNING\t30-60\tSEASONAL\tWORTH_A_STOP\t\t\t\thttps://example.org/b\t2026-12-01\n",
        )
        ExperienceCatalogue.SHIPPED_LOCALES.forEach { loc ->
            resources["catalogue/experience-i18n/anchors/$loc.properties"] = "sig.a=Sig $loc\nfac.a=Fac $loc\n"
        }

        val loaded = ExperienceCatalogue.loadShipped(
            read = resources::get,
            isKnownPlaceKey = { it == "curated:alpha" || it == "curated:beta" },
            today = today,
            shards = listOf("extra", "anchors"),
        )
        assertEquals(setOf("curated:alpha", "curated:beta"), loaded.recordedPlaceKeys)
        assertNotNull(loaded.profileOf("curated:beta"))
        assertTrue(loaded.factorsOf("curated:beta").isEmpty())

        assertThrows(ExperienceContentException::class.java) {
            ExperienceCatalogue.loadShipped(
                read = resources::get,
                isKnownPlaceKey = { true },
                today = today,
                shards = listOf("extra"),
            )
        }
    }

    @Test
    fun `parser rejects orphan locale keys not referenced by shard rows`() {
        val withOrphan = locales.mapValues { (loc, map) -> map + ("unused.key" to "Orphan $loc") }
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceCatalogue.parse(
                listOf(shard(localePacks = withOrphan)),
                isKnownPlaceKey = { it == "curated:alpha" },
                today = today,
            )
        }
    }
}
