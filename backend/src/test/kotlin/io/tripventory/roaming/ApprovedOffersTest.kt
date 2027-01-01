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
    private fun read(data: String, rights: Boolean = true) = ApprovedOffers.parse(
        ApprovedOffers.header + "\n" + data, setOf("SABA", "BES", "BONAIRE"), hosts,
        if (rights) setOf("AIRALO.PL.WEB/TEST") else emptySet(),
        setOf("AIRALO.PL.WEB=sig", "AIRALO.PL.WEB=lang", "MOBIMATTER.PL.WEB=sig", "MOBIMATTER.PL.WEB=lang"),
        setOf("AIRALO.PL.WEB/TEST=" + pin(url), "MOBIMATTER.PL.WEB/TEST=" + pin(url.replace("airalo.", "mobi."))),
    ).single().offer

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
            "AIRALO.PL.WEB/TEST", enabled, "",
        )
        val now = Instant.parse("2027-01-01T00:00:00Z").epochSecond
        val live = catalogue(true)
        assertEquals("INVALID", live.status())
        java.nio.file.Files.writeString(path, ApprovedOffers.header + "\n" + row)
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
