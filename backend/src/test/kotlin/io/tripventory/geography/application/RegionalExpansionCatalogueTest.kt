package io.tripventory.geography.application

import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.footprint.RegionalPresenceEvaluator
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class RegionalExpansionCatalogueTest {
    private val manifest = RegionalExpansionCatalogue.load()
    private val day = LocalDate(2026, 12, 27)
    private val stagedExpansionCodes = listOf(
        "french-footsteps",
        "cantonese-arc",
        "tamil-triangle",
        "papiamento-trio",
        "celtic-six",
    )

    private fun fakeId(target: RegionalExpansionCatalogue.TargetRow): UUID =
        target.expectedId ?: UUID.nameUUIDFromBytes("TEST:ISO:${target.countryAlpha2}".toByteArray())

    private fun resolveStagedEdition(code: String) = RegionalExpansionCatalogue.resolveStagedCriteria(code, manifest) { t, _ ->
        listOf(fakeId(t))
    }

    private fun resolveStaged(code: String) = RegionalExpansionCatalogue.resolveStagedCriteria(code, manifest) { t, _ ->
        listOf(fakeId(t))
    }

    private fun nodesFor(code: String, extra: List<GeoNode> = emptyList()): Map<String, GeoNode> {
        val rows = manifest.targets.filter { it.code == code }
        val countryNodes = rows.map { it.countryAlpha3 }.distinct().map { a3 ->
            val isoTarget = rows.firstOrNull { it.type == GeoType.TERRITORIAL_UNIT && it.countryAlpha3 == a3 }
            GeoNode(isoTarget?.let(::fakeId)?.toString() ?: "COUNTRY:$a3", GeoType.TERRITORIAL_UNIT, countsAsCountry = true)
        }
        val targetNodes = rows.filter { it.type != GeoType.TERRITORIAL_UNIT }.map { t ->
            val countryNodeId = rows.firstOrNull {
                it.type == GeoType.TERRITORIAL_UNIT && it.countryAlpha3 == t.countryAlpha3
            }?.let(::fakeId)?.toString() ?: "COUNTRY:${t.countryAlpha3}"
            GeoNode(fakeId(t).toString(), t.type, territorialUnitIds = listOf(countryNodeId))
        }
        return (countryNodes + targetNodes + extra).associateBy { it.id }
    }

    private fun targetUuid(code: String, key: String): String =
        fakeId(manifest.targets.single { it.code == code && it.key == key }).toString()

    @Test
    fun allowlistCoversAllSeriesUnpublishedWithFixedDenominatorsAndDescriptions() {
        assertEquals(27, manifest.allowlist.size)
        assertTrue(manifest.allowlist.none { it.published })
        assertEquals(
            setOf("catalan-quartet", "cantonese-arc", "papiamento-trio", "tamil-triangle", "celtic-six", "french-footsteps"),
            manifest.allowlist.filter { it.status == RegionalAllowlistStatus.REVIEWED_UNPUBLISHED }.map { it.code }.toSet(),
        )
        assertEquals(6, manifest.descriptions.size)
        assertEquals(23, manifest.scopes.size)
        assertTrue(manifest.scopes.all { it.boundaryReviewed })
        assertEquals(manifest.reviews.map { it.code to it.criterion }.toSet(),
            manifest.scopes.map { it.code to it.criterion }.toSet())
        for (row in manifest.allowlist.filter { it.status == RegionalAllowlistStatus.WITHHELD && it.edition != null }) {
            assertThrows(IllegalArgumentException::class.java) {
                RegionalExpansionCatalogue.resolve(row.code, manifest) { t, _ -> listOf(fakeId(t)) }
            }
        }
        assertTrue(manifest.descriptions.values.all { it.en.isNotBlank() && it.pl.isNotBlank() })
        assertTrue(manifest.labels.values.all { it.size == 7 && it.values.all(String::isNotBlank) })

        val german = manifest.allowlist.single { it.code == "german-trails" }
        assertEquals(RegionalAllowlistStatus.WITHHELD, german.status)
        assertEquals(3, german.denominator)
        assertThrows(IllegalArgumentException::class.java) {
            RegionalExpansionCatalogue.resolve("german-trails", manifest) { t, _ -> listOf(fakeId(t)) }
        }
    }

    @Test
    fun torontoDoesNotQualifyQuebecAndBrusselsAirportDoesNotQualifyWalloniaOrBrussels() {
        val cat = resolveStagedEdition("french-footsteps")
        val nodes = nodesFor(
            "french-footsteps",
            extra = listOf(
                GeoNode("CYYZ", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:CAN")),
                GeoNode("TORONTO", GeoType.CITY, territorialUnitIds = listOf("COUNTRY:CAN")),
                GeoNode("EBBR", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:BEL")),
                GeoNode("ORIGIN", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:POL")),
            ),
        )
        // Toronto + Canada country-only fail Québec
        val torontoFp = FootprintPolicy.evaluate(
            listOf(FlightSegmentFact("f1", "ORIGIN", "CYYZ", FlightPrecision.DATE_ONLY, day, day)),
            emptyList(),
            listOf(DirectVisitFact("t", "TORONTO"), DirectVisitFact("ca", "COUNTRY:CAN")),
            nodes,
        )
        assertTrue(RegionalPresenceEvaluator.evaluate(cat.criteria, torontoFp, emptyList()).none { it.collected })

        // EBBR (Zaventem in Flanders) fails both Wallonia and Brussels
        val ebbrFlights = listOf(FlightSegmentFact("f2", "ORIGIN", "EBBR", FlightPrecision.DATE_ONLY, day, day))
        val ebbrFp = FootprintPolicy.evaluate(ebbrFlights, emptyList(), emptyList(), nodes)
        assertTrue(RegionalPresenceEvaluator.evaluate(cat.criteria, ebbrFp, ebbrFlights).none { it.collected })

        // CYUL STAY qualifies Québec only (not New Brunswick), and never marks Montréal city visited
        val cyul = targetUuid("french-footsteps", "CYUL")
        val cyulFlights = listOf(FlightSegmentFact("f3", "ORIGIN", cyul, FlightPrecision.DATE_ONLY, day, day))
        val cyulFp = FootprintPolicy.evaluate(cyulFlights, emptyList(), emptyList(), nodes)
        assertTrue(cyulFp.cities.isEmpty())
        assertEquals(listOf("quebec"), RegionalPresenceEvaluator.evaluate(cat.criteria, cyulFp, cyulFlights)
            .filter { it.collected }.map { it.criterionId })

        // EBCI STAY qualifies Wallonia only (not Brussels)
        val ebci = targetUuid("french-footsteps", "EBCI")
        val ebciFlights = listOf(FlightSegmentFact("f4", "ORIGIN", ebci, FlightPrecision.DATE_ONLY, day, day))
        val ebciFp = FootprintPolicy.evaluate(ebciFlights, emptyList(), emptyList(), nodes)
        assertEquals(listOf("wallonia"), RegionalPresenceEvaluator.evaluate(cat.criteria, ebciFp, ebciFlights)
            .filter { it.collected }.map { it.criterionId })
    }

    @Test
    fun frederictonDoesNotQualifyGreaterMonctonWhileDieppeStayDoes() {
        val cat = resolveStagedEdition("french-footsteps")
        val cyfc = RegionalExpansionCatalogue.deterministicUuid("OURAIRPORTS:CYFC").toString()
        val nodes = nodesFor("french-footsteps", listOf(
            GeoNode(cyfc, GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:CAN")),
            GeoNode("ORIGIN", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:POL")),
        ))
        val negative = listOf(FlightSegmentFact("f", "ORIGIN", cyfc, FlightPrecision.DATE_ONLY, day, day))
        val negativeFootprint = FootprintPolicy.evaluate(negative, emptyList(), emptyList(), nodes)
        assertTrue(RegionalPresenceEvaluator.evaluate(cat.criteria, negativeFootprint, negative).none { it.collected })
        val cyqm = targetUuid("french-footsteps", "CYQM")
        val positive = listOf(FlightSegmentFact("m", "ORIGIN", cyqm, FlightPrecision.DATE_ONLY, day, day))
        val positiveFootprint = FootprintPolicy.evaluate(positive, emptyList(), emptyList(), nodes)
        assertEquals(listOf("new-brunswick"), RegionalPresenceEvaluator.evaluate(cat.criteria, positiveFootprint, positive)
            .filter { it.collected }.map { it.criterionId })
    }

    @Test
    fun romeDoesNotQualifySouthTyrolWhileBolzanoStayDoes() {
        val staged = resolveStaged("german-trails")
        assertEquals(listOf("south-tyrol", "german-switzerland"), staged.criteria.map { it.id })
        val nodes = nodesFor(
            "german-trails",
            extra = listOf(
                GeoNode("COUNTRY:ITA", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
                GeoNode("LIRF", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:ITA")),
                GeoNode("ROME", GeoType.CITY, territorialUnitIds = listOf("COUNTRY:ITA")),
                GeoNode("ORIGIN", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:DEU")),
            ),
        )
        val romeFlights = listOf(FlightSegmentFact("r1", "ORIGIN", "LIRF", FlightPrecision.DATE_ONLY, day, day))
        val romeFp = FootprintPolicy.evaluate(
            romeFlights, emptyList(), listOf(DirectVisitFact("v", "ROME"), DirectVisitFact("it", "COUNTRY:ITA")), nodes,
        )
        assertTrue(RegionalPresenceEvaluator.evaluate(staged.criteria, romeFp, romeFlights).none { it.collected })

        val lipb = targetUuid("german-trails", "LIPB")
        val bzoFlights = listOf(FlightSegmentFact("b1", "ORIGIN", lipb, FlightPrecision.DATE_ONLY, day, day))
        val bzoFp = FootprintPolicy.evaluate(bzoFlights, emptyList(), emptyList(), nodes)
        assertTrue(bzoFp.cities.isEmpty())
        assertEquals(listOf("south-tyrol"), RegionalPresenceEvaluator.evaluate(staged.criteria, bzoFp, bzoFlights)
            .filter { it.collected }.map { it.criterionId })
    }

    @Test
    fun hongKongDoesNotQualifyGuangdongWhileGuangzhouStayDoes() {
        val cat = resolveStagedEdition("cantonese-arc")
        val hk = targetUuid("cantonese-arc", "HK")
        val hkCity = targetUuid("cantonese-arc", "1819729")
        val vhhh = targetUuid("cantonese-arc", "VHHH")
        val zggg = targetUuid("cantonese-arc", "ZGGG")
        val nodes = nodesFor(
            "cantonese-arc",
            extra = listOf(
                GeoNode("ZBAA", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:CHN")),
                GeoNode("BEIJING", GeoType.CITY, territorialUnitIds = listOf("COUNTRY:CHN")),
                GeoNode("ORIGIN", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:JPN")),
            ),
        )
        // HK + Beijing + China-only never qualify Guangdong
        val hkFlights = listOf(FlightSegmentFact("h1", "ORIGIN", vhhh, FlightPrecision.DATE_ONLY, day, day))
        val hkFp = FootprintPolicy.evaluate(
            hkFlights, emptyList(), listOf(DirectVisitFact("c", hkCity), DirectVisitFact("b", "BEIJING"), DirectVisitFact("cn", "COUNTRY:CHN")), nodes,
        )
        assertEquals(listOf("hong-kong"), RegionalPresenceEvaluator.evaluate(cat.criteria, hkFp, hkFlights)
            .filter { it.collected }.map { it.criterionId })
        // Independent ISO proof for HK qualifies hong-kong only
        val isoFp = FootprintPolicy.evaluate(emptyList(), emptyList(), listOf(DirectVisitFact("d", hk)), nodes)
        assertEquals(emptyList<String>(), RegionalPresenceEvaluator.evaluate(cat.criteria, isoFp, emptyList())
            .filter { it.collected }.map { it.criterionId })
        assertEquals(listOf("hong-kong"), RegionalPresenceEvaluator.evaluate(
            cat.criteria, isoFp, emptyList(), mapOf(hk to isoFp.territorialUnits.getValue(hk)),
        ).filter { it.collected }.map { it.criterionId })

        val gzFlights = listOf(FlightSegmentFact("g1", "ORIGIN", zggg, FlightPrecision.DATE_ONLY, day, day))
        val gzFp = FootprintPolicy.evaluate(gzFlights, emptyList(), emptyList(), nodes)
        assertEquals(listOf("guangdong"), RegionalPresenceEvaluator.evaluate(cat.criteria, gzFp, gzFlights)
            .filter { it.collected }.map { it.criterionId })
    }

    @Test
    fun sabaAndBesNeverQualifyBonaireWhileFlamingoStayDoes() {
        val cat = resolveStagedEdition("papiamento-trio")
        val tncb = targetUuid("papiamento-trio", "TNCB")
        val nodes = nodesFor(
            "papiamento-trio",
            extra = listOf(
                GeoNode("TNCS", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:BES")),
                GeoNode("TNCE", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:BES")),
                GeoNode("ORIGIN", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:NLD")),
            ),
        )
        for (excluded in listOf("TNCS", "TNCE")) {
            val flights = listOf(FlightSegmentFact("f", "ORIGIN", excluded, FlightPrecision.DATE_ONLY, day, day))
            val fp = FootprintPolicy.evaluate(flights, emptyList(), listOf(DirectVisitFact("bq", "COUNTRY:BES")), nodes)
            assertTrue(RegionalPresenceEvaluator.evaluate(cat.criteria, fp, flights).none { it.collected }, excluded)
        }
        val bonFlights = listOf(FlightSegmentFact("bon", "ORIGIN", tncb, FlightPrecision.DATE_ONLY, day, day))
        val bonFp = FootprintPolicy.evaluate(bonFlights, emptyList(), emptyList(), nodes)
        assertEquals(listOf("bonaire"), RegionalPresenceEvaluator.evaluate(cat.criteria, bonFp, bonFlights)
            .filter { it.collected }.map { it.criterionId })
    }

    @Test
    fun newDelhiAndColomboDoNotQualifyTamilSlotsWhileVommAndVccjDo() {
        val cat = resolveStagedEdition("tamil-triangle")
        val nodes = nodesFor(
            "tamil-triangle",
            extra = listOf(
                GeoNode("VIDP", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:IND")),
                GeoNode("DELHI", GeoType.CITY, territorialUnitIds = listOf("COUNTRY:IND")),
                GeoNode("VCBI", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:LKA")),
                GeoNode("COLOMBO", GeoType.CITY, territorialUnitIds = listOf("COUNTRY:LKA")),
                GeoNode("ORIGIN", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:GBR")),
            ),
        )
        val negFlights = listOf(FlightSegmentFact("n1", "ORIGIN", "VIDP", FlightPrecision.DATE_ONLY, day, day))
        val negFp = FootprintPolicy.evaluate(
            negFlights, emptyList(),
            listOf(DirectVisitFact("d", "DELHI"), DirectVisitFact("c", "COLOMBO"), DirectVisitFact("in", "COUNTRY:IND")),
            nodes,
        )
        assertTrue(RegionalPresenceEvaluator.evaluate(cat.criteria, negFp, negFlights).none { it.collected })

        val vomm = targetUuid("tamil-triangle", "VOMM")
        val vccj = targetUuid("tamil-triangle", "VCCJ")
        val flights = listOf(
            FlightSegmentFact("t1", "ORIGIN", vomm, FlightPrecision.DATE_ONLY, day, day),
            FlightSegmentFact("t2", vomm, vccj, FlightPrecision.DATE_ONLY, day.plus(kotlinx.datetime.DatePeriod(days = 2)), day.plus(kotlinx.datetime.DatePeriod(days = 2))),
        )
        val fp = FootprintPolicy.evaluate(flights, emptyList(), emptyList(), nodes)
        assertEquals(listOf("tamil-nadu-puducherry", "sri-lanka-tamil"), RegionalPresenceEvaluator.evaluate(cat.criteria, fp, flights)
            .filter { it.collected }.map { it.criterionId })
    }

    @Test
    fun celticSixRejectsDublinAndLondonAndRequiresStayNeverGroundOnlyOrTransit() {
        val cat = resolveStagedEdition("celtic-six")
        val nodes = nodesFor(
            "celtic-six",
            extra = listOf(
                GeoNode("EIDW", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:IRL")),
                GeoNode("EGLL", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:GBR")),
                GeoNode("LONDON", GeoType.CITY, territorialUnitIds = listOf("COUNTRY:GBR")),
                GeoNode("ORIGIN", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:DEU")),
                GeoNode("DEST", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:ESP")),
            ),
        )
        val negFlights = listOf(
            FlightSegmentFact("d1", "ORIGIN", "EIDW", FlightPrecision.DATE_ONLY, day, day),
            FlightSegmentFact("l1", "ORIGIN", "EGLL", FlightPrecision.DATE_ONLY, day, day),
        )
        val negFp = FootprintPolicy.evaluate(negFlights, emptyList(), listOf(DirectVisitFact("ldn", "LONDON")), nodes)
        assertTrue(RegionalPresenceEvaluator.evaluate(cat.criteria, negFp, negFlights).none { it.collected })

        // Verify every airport across all 5 reviewed expansion editions requires STAY (not TRANSIT or ground-only)
        for (code in stagedExpansionCodes) {
            val edition = resolveStagedEdition(code)
            val editionNodes = nodesFor(
                code,
                extra = listOf(
                    GeoNode("ORIGIN", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:POL")),
                    GeoNode("DEST", GeoType.AIRPORT, territorialUnitIds = listOf("COUNTRY:DEU")),
                ),
            )
            for (target in manifest.targets.filter { it.code == code && it.type == GeoType.AIRPORT }) {
                val id = fakeId(target).toString()
                // Anglesey civil airport is closed; test a genuine historical date, not current travel.
                val evidenceDay = if (target.key in setOf("EGOV", "LIMW")) LocalDate(2019, 6, 15) else day
                val inbound = FlightSegmentFact("in", "ORIGIN", id, FlightPrecision.DATE_ONLY, evidenceDay, evidenceDay)
                val onward = FlightSegmentFact("out", id, "DEST", FlightPrecision.DATE_ONLY, evidenceDay, evidenceDay)

                val stayFp = FootprintPolicy.evaluate(listOf(inbound), emptyList(), emptyList(), editionNodes)
                assertEquals(LandingClass.STAY, stayFp.landings["in"])
                assertTrue(stayFp.cities.isEmpty())
                assertEquals(listOf(target.criterion), RegionalPresenceEvaluator.evaluate(edition.criteria, stayFp, listOf(inbound))
                    .filter { it.collected }.map { it.criterionId }, "$code/${target.key}")

                val transitFp = FootprintPolicy.evaluate(listOf(inbound, onward), emptyList(), emptyList(), editionNodes)
                assertEquals(LandingClass.TRANSIT, transitFp.landings["in"])
                assertFalse(RegionalPresenceEvaluator.evaluate(edition.criteria, transitFp, listOf(inbound, onward))
                    .any { it.criterionId == target.criterion && it.collected }, "TRANSIT must fail for $code/${target.key}")

                val groundFp = FootprintPolicy.evaluate(emptyList(), emptyList(), listOf(DirectVisitFact("g", id)), editionNodes)
                assertTrue(RegionalPresenceEvaluator.evaluate(edition.criteria, groundFp, emptyList()).none { it.collected })
            }
        }
    }

    @Test
    fun malformedExpansionManifestsAreRejected() {
        val allow = RegionalExpansionCatalogue.resource("allowlist")
        val rev = RegionalExpansionCatalogue.resource("expansion-review")
        val tgt = RegionalExpansionCatalogue.resource("expansion-targets")
        val lbl = RegionalExpansionCatalogue.resource("expansion-labels")
        val wh = RegionalExpansionCatalogue.resource("withheld")
        val desc = RegionalExpansionCatalogue.resource("descriptions-en-pl")
        val scopes = RegionalExpansionCatalogue.resource("criterion-scope")

        fun reject(
            a: List<String> = allow,
            r: List<String> = rev,
            t: List<String> = tgt,
            l: List<String> = lbl,
            w: List<String> = wh,
            d: List<String> = desc,
            s: List<String> = scopes,
        ) {
            assertThrows(IllegalArgumentException::class.java) {
                RegionalExpansionCatalogue.load(a, r, t, l, w, d, s)
            }
        }

        // Cannot mark published=true
        reject(a = allow.map { if (it.startsWith("cantonese-arc\t")) it.replace("\tfalse\t", "\ttrue\t") else it })
        // Cannot silently shrink denominator, even by removing the entire review/target block.
        reject(r = rev.filterNot { it.contains("\tguangdong\t") })
        reject(r = rev.filterNot { it.startsWith("cantonese-arc\t") },
            t = tgt.filterNot { it.startsWith("cantonese-arc\t") })
        reject(a = allow.filterNot { it.startsWith("basque-trails\t") })
        reject(a = allow.map { if (it.startsWith("cantonese-arc\t"))
            it.replace("\t3\thong-kong,macau,guangdong\t", "\t2\thong-kong,macau\t") else it },
            r = rev.filterNot { it.contains("\tguangdong\t") },
            t = tgt.filterNot { it.startsWith("cantonese-arc\tguangdong\t") })
        // A canonical country must never stand in for a cultural subregion.
        val badCanada = "french-footsteps\tquebec\tTERRITORIAL_UNIT\tCA\t-\tCA\tCAN\t-\t-\t-\thttps://unstats.un.org/unsd/methodology/m49/overview/"
        reject(r = rev.map { if (it.contains("\tquebec\t")) it.replace("6325494\t", "6325494,CA\t") else it },
            t = tgt + badCanada, l = lbl + "CA\tCanada\tCanada\tCanada\tCanada\tCanada\tCanada\tCanada")
        // Missing or unreviewed scope cannot produce a reviewed edition.
        reject(s = scopes.filterNot { it.startsWith("cantonese-arc\tguangdong\t") })
        reject(s = scopes.map { if (it.startsWith("cantonese-arc\tguangdong\t"))
            it.replace("\ttrue\t", "\tfalse\t") else it })
        reject(s = scopes.map { if (it.startsWith("cantonese-arc\tguangdong\t"))
            it.replace("\tCHN\t", "\tHKG\t") else it })
        // Cannot omit locale label
        reject(l = lbl.dropLast(1))
        // Cannot blank out a label
        reject(l = lbl.map { if (it.startsWith("quebec\t")) it.replace("Québec\t", "\t") else it })
        // Cannot use BES/BQ territorial unit for bonaire
        val badBq = "papiamento-trio\tbonaire\tTERRITORIAL_UNIT\tBQ\t-\tBQ\tBES\t-\t-\t-\thttps://unstats.un.org/unsd/methodology/m49/overview/"
        reject(
            r = rev.map { if (it.contains("\tbonaire\t")) it.replace("TNCB", "TNCB,BQ") else it },
            t = tgt + badBq,
            l = lbl + "BQ\tBonaire\tBonaire\tBonaire\tBonaire\tBonaire\tBonaire\tBonaire",
        )
        // Cannot use non-https source
        reject(t = tgt.map { it.replace("https://ourairports.com/airports/CYUL/", "http://ourairports.com/airports/CYUL/") })
        // Cannot use invalid legal status
        reject(r = rev.map { it.replace("OFFICIAL_REGION", "MAJORITY_AREA") })
        // Cannot omit withheld rationale
        reject(w = wh.filterNot { it.startsWith("kurdish-arc\t") })
        // Cannot omit EN/PL description
        reject(d = desc.filterNot { it.startsWith("celtic-six\t") })
    }
}
