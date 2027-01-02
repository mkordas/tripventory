package io.tripventory.roaming

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant

class ApprovedOffersTest {
    private val hosts = setOf("AIRALO.PL.WEB=airalo.example", "MOBIMATTER.PL.WEB=mobi.example")
    private val url = "https://airalo.example/test?sig=AB%2FC%3D&lang=pl"
    private val row = "AIRALO,TEST,PL,WEB,SABA,TEST/SABA/EXAMPLE,$url,1,3,true,1234,PLN," +
        "2027-01-02T00:00:00Z,2027-01-05T00:00:00Z,2027-01-04T00:00:00Z,2027-01-06T00:00:00Z"
    private fun pin(raw: String) = java.util.HexFormat.of().formatHex(
        java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()))
    private val other = row.replace("AIRALO", "MOBIMATTER").replace("airalo.example", "mobi.example")
    private fun proof(data: String) = ApprovedOffers.rowPin(data.split(','))
    private fun read(data: String, rights: Boolean = true, approved: String = row) = ApprovedOffers.parse(
        ApprovedOffers.header + "\n" + data, setOf("SABA", "BES", "BONAIRE"), hosts,
        if (rights) setOf("AIRALO.PL.WEB/TEST") else emptySet(),
        setOf("AIRALO.PL.WEB=sig", "AIRALO.PL.WEB=lang", "MOBIMATTER.PL.WEB=sig", "MOBIMATTER.PL.WEB=lang"),
        setOf("AIRALO.PL.WEB/TEST=" + pin(url), "MOBIMATTER.PL.WEB/TEST=" + pin(url.replace("airalo.", "mobi."))),
        setOf(proof(approved), proof(other)),
    ).single().offer

    @Test fun offlineReviewMatchesBackend() {
        assertEquals("bfb38881e38fcca615efecdeb02fc73c0d58c059df02b661b7a62180cf47b4fb", proof(row))
        assertEquals("052e5328902a899683eca0b4d6f9e4001acca34d402c920e1fe5f4a4c37eac82", pin(url))
    }

    @Test fun repeatAndPricePermissionsRequireExactChannelAndProduct() {
        for (source in listOf(row, other)) for (channel in listOf("WEB", "ANDROID", "IOS")) {
            val candidate = source.replace(",WEB,", ",$channel,")
            val target = candidate.split(',')[6]
            val scope = "${candidate.substringBefore(',')}.PL.$channel"
            val product = "$scope/TEST"
            fun parse(repeatPin: String) = ApprovedOffers.parse(
                ApprovedOffers.header + "\n" + candidate, setOf("SABA"),
                setOf("$scope=${java.net.URI.create(target).host}"), setOf(product),
                setOf("$scope=sig", "$scope=lang"), setOf("$product=${pin(target)}"),
                setOf(proof(candidate)), setOf(repeatPin),
            ).single()
            val approved = parse(proof(candidate))
            assertEquals(channel, approved.channel)
            assertEquals(target, approved.offer.url)
            assertTrue(approved.offer.repeatable)
            assertFalse(parse(proof(candidate.replace("1234", "1111"))).offer.repeatable)
        }
    }

    @Test fun changingAnIslandAndInventingEvidenceCannotReuseAnApprovedLink() {
        val bonaire = row.replace("SABA", "BONAIRE")
        assertEquals(setOf("BONAIRE"), read(bonaire, approved = bonaire).destinations)
        assertThrows(IllegalArgumentException::class.java) { read(row, approved = bonaire) }
        assertThrows(IllegalArgumentException::class.java) { read(row.replace("2027", "2030")) }
        assertThrows(IllegalArgumentException::class.java) { read(row.replace("1234", "9999")) }
    }

    @Test fun rightsAndExpiry() {
        val offer = read(row)
        assertEquals(1234L, offer.priceMinor)
        assertEquals(url, offer.url)
        assertNull(read(row, false).priceMinor)
        assertNull(offer.current(Instant.parse("2027-01-02T00:00:00Z").epochSecond)!!.priceMinor)
        assertNull(offer.current(Instant.parse("2027-01-04T00:00:00Z").epochSecond))
        val mobi = read(row.replace("AIRALO", "MOBIMATTER").replace("airalo.example", "mobi.example"))
        assertNull(mobi.priceMinor)
        assertEquals("MOBIMATTER", mobi.partner)
    }

    @Test fun rejectUnapprovedTargetsAndCoverage() {
        for (invalid in listOf(row.replace("TEST/SABA", "TEST/BONAIRE"), row.replace("SABA", "BES"),
            row.replace("SABA", "SYNTH"), row.replace("https:", "http:"), row.replace("PL,WEB", "PL,IOS"),
            row.replace("airalo.example", "airalo.example.evil.example"), row.replace("airalo.example", "user@airalo.example"),
            row.replace("airalo.example", "airalo.example:8443"), row.replace("lang=", "sig="), row.replace("lang=pl", "lang=en"), row.replace("lang=", "other="), "$row\n$row")) {
            assertThrows(IllegalArgumentException::class.java) { read(invalid) }
        }
    }

    @Test fun replacementRevocationAndRecovery(@org.junit.jupiter.api.io.TempDir dir: java.nio.file.Path) {
        val path = dir.resolve("approved.csv")
        fun catalogue(enabled: Boolean) = MobileCatalogue(
            io.tripventory.countryprofile.CountryProfileCatalogue(), path.toString(), hosts.joinToString(","),
            "AIRALO.PL.WEB=sig,AIRALO.PL.WEB=lang", "AIRALO.PL.WEB/TEST=" + pin(url),
            "AIRALO.PL.WEB/TEST", enabled, "", proof(row),
        )
        val now = Instant.parse("2027-01-01T00:00:00Z").epochSecond
        val live = catalogue(true)
        assertEquals("INVALID", live.status())
        java.nio.file.Files.writeString(path, ApprovedOffers.header + "\n" + row)
        val manager = MobilePublication(live, path.toString(), true)
        val original = ApprovedOffers.header + "\n" + row
        live.refresh()
        val peer = catalogue(true)
        repeat(10_000) { assertEquals(1, live.list("WEB", now).size) }
        assertThrows(IllegalArgumentException::class.java) {
            manager.update("publish", original.replace("SABA", "BONAIRE"))
        }
        assertEquals("STOPPED", manager.update("disable", key = "SABA"))
        assertTrue(live.list("WEB", now).isEmpty())
        assertTrue(peer.verify("WEB", now).isEmpty())
        assertEquals("LOADED", manager.update("rollback"))
        assertEquals(1, peer.verify("WEB", now).size)
        assertEquals("STOPPED", manager.update("stop"))
        assertEquals("LOADED", manager.update("publish", original))
        assertEquals("STOPPED", manager.update("rollback"))
        assertEquals("LOADED", manager.update("rollback"))
        assertThrows(IllegalArgumentException::class.java) {
            MobilePublication(live, path.toString(), false).update("stop")
        }
        java.nio.file.Files.write(path, byteArrayOf(0x80.toByte()))
        assertEquals("STOPPED", manager.update("stop"))
        assertTrue(peer.verify("WEB", now).isEmpty())
        assertEquals("LOADED", manager.update("publish", original))
        val disabled = catalogue(false)
        disabled.refresh()
        assertTrue(disabled.list("WEB", now).isEmpty())
        assertNull(disabled.lastCheck())
        repeat(2) {
            live.refresh()
            assertEquals(1234L, live.list("WEB", now).single().priceMinor)
            assertNotNull(live.lastCheck())
            java.nio.file.Files.writeString(path, "invalid")
            live.refresh()
            assertTrue(live.list("WEB", now).isEmpty())
            assertEquals("INVALID", live.status())
            java.nio.file.Files.writeString(path, ApprovedOffers.header + "\n" + row)
        }
    }
}
