package io.tripventory.geography.application

import io.tripventory.shared.domain.RarityTier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.charset.StandardCharsets
import java.time.LocalDate

class AirportFacetCatalogsTest {
    private val vaultHeader = "ident\tname\tclosed_on\ttier\tsource\n"
    private val approachHeader = "ident\tcode\tsource\n"

    private fun resource(name: String) = javaClass.getResourceAsStream("/catalogue/$name")!!.readBytes().toString(StandardCharsets.UTF_8)

    @Test
    fun `shipped manifests parse and the vault covers the reviewed closures`() {
        val vault = AirportVaultCatalog.parse(resource("airport-historic-vault.tsv"))
        assertEquals(setOf("VHHX", "EDDI", "EDDT", "LGAT", "KDEN", "ENFB", "IL-0021", "KH-0003", "SEQU", "VC-0001", "MS-0001"), vault.map { it.ident }.toSet())
        assertTrue(vault.all { it.closedOn.isBefore(LocalDate.now()) })
        assertTrue(AirportSpecialApproachCatalog.parse(resource("airport-special-approaches.tsv")).isNotEmpty())
    }

    @Test
    fun `vault rows are normalised and validated`() {
        val row = AirportVaultCatalog.parse(vaultHeader + "vhhx\tKai Tak\t1998-07-06\tMYTHIC\tsrc\n").single()
        assertEquals("VHHX", row.ident)
        assertEquals(RarityTier.MYTHIC, row.tier)
        listOf(
            "VHHX\tKai Tak\t2999-01-01\tMYTHIC\tsrc",   // closure in the future
            "VHHX\tKai Tak\t1998-13-45\tMYTHIC\tsrc",   // not a date
            "VHHX\tKai Tak\t1998-07-06\tLEGEND\tsrc",   // unknown tier
            "VHHX\tKai Tak\t1998-07-06\tMYTHIC\t",      // missing source
            "VHHX\tKai Tak\t1998-07-06\tMYTHIC",        // too few columns
            "V!\tKai Tak\t1998-07-06\tMYTHIC\tsrc"      // bad ident
        ).forEach { assertThrows<IllegalArgumentException>(it) { AirportVaultCatalog.parse(vaultHeader + it + "\n") } }
        assertThrows<IllegalArgumentException> {
            AirportVaultCatalog.parse(vaultHeader + "VHHX\ta\t1998-07-06\tMYTHIC\ts\nvhhx\tb\t1998-07-06\tMYTHIC\ts\n")
        }
        assertThrows<IllegalArgumentException> { AirportVaultCatalog.parse("ident\tname\n") }
    }

    @Test
    fun `special approach rows are validated and comments are ignored`() {
        val rows = AirportSpecialApproachCatalog.parse("# note\n" + approachHeader + "lxgb\tRUNWAY_CROSSES_ROAD\tsrc\n")
        assertEquals(AirportSpecialApproach("LXGB", "RUNWAY_CROSSES_ROAD", "src"), rows.single())
        assertThrows<IllegalArgumentException> { AirportSpecialApproachCatalog.parse(approachHeader + "LXGB\tlower case\tsrc\n") }
        assertThrows<IllegalArgumentException> { AirportSpecialApproachCatalog.parse(approachHeader + "LXGB\tA_B\tsrc\nLXGB\tC_D\tsrc\n") }
        assertTrue(AirportSpecialApproachCatalog.parse("").isEmpty())
    }
}
