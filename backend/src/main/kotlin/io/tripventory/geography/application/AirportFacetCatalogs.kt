package io.tripventory.geography.application

import io.tripventory.shared.domain.RarityTier
import java.time.LocalDate

/** A permanently closed commercial airport kept in the Vault with a historical rarity (FP-01). */
data class AirportVaultEntry(val ident: String, val name: String, val closedOn: LocalDate, val tier: RarityTier, val source: String)

/** A distinctive approach or operating profile of an airport, an input to Aviation Traits (TV-221). */
data class AirportSpecialApproach(val ident: String, val code: String, val source: String)

/** Strict TSV parsing shared by the facet catalogues: `#` comments, a required header, loud failures with real line numbers. */
internal fun tsvRows(file: String, text: String, header: List<String>): List<Pair<Int, List<String>>> {
    val lines = text.lineSequence().mapIndexed { i, line -> (i + 1) to line.trimEnd('\r') }
        .filter { it.second.isNotBlank() && !it.second.startsWith("#") }.toList()
    if (lines.isEmpty()) return emptyList()
    require(lines.first().second.split('\t') == header) { "Unexpected $file header" }
    return lines.drop(1).map { (no, line) ->
        val row = line.split('\t').map(String::trim)
        require(row.size == header.size) { "$file row $no: expected ${header.size} columns" }
        require(row.all(String::isNotEmpty)) { "$file row $no: empty value" }
        no to row
    }
}

// OurAirports also assigns synthetic country-prefixed identifiers to some closed airfields.
internal val historicAirportIdent = Regex("(?:[A-Z0-9]{3,8}|[A-Z]{2}-[0-9]{4})")

object AirportVaultCatalog {
    private const val FILE = "airport-historic-vault.tsv"
    fun parse(text: String): List<AirportVaultEntry> {
        val seen = mutableSetOf<String>()
        return tsvRows(FILE, text, listOf("ident", "name", "closed_on", "tier", "source")).map { (no, r) ->
            val ident = r[0].uppercase()
            require(historicAirportIdent.matches(ident)) { "$FILE row $no: bad ident" }
            require(seen.add(ident)) { "$FILE row $no: duplicate $ident" }
            val closed = runCatching { LocalDate.parse(r[2]) }.getOrNull()
                ?.takeIf { !it.isAfter(LocalDate.now()) }
                ?: throw IllegalArgumentException("$FILE row $no: closed_on must be a past ISO date")
            val tier = RarityTier.entries.firstOrNull { it.name == r[3] }
                ?: throw IllegalArgumentException("$FILE row $no: unknown tier ${r[3]}")
            AirportVaultEntry(ident, r[1], closed, tier, r[4])
        }
    }
}

object AirportSpecialApproachCatalog {
    private const val FILE = "airport-special-approaches.tsv"
    fun parse(text: String): List<AirportSpecialApproach> {
        val seen = mutableSetOf<String>()
        return tsvRows(FILE, text, listOf("ident", "code", "source")).map { (no, r) ->
            val ident = r[0].uppercase()
            require(Regex("[A-Z0-9]{3,8}").matches(ident)) { "$FILE row $no: bad ident" }
            require(seen.add(ident)) { "$FILE row $no: duplicate $ident" }
            require(Regex("[A-Z][A-Z0-9_]{2,39}").matches(r[1])) { "$FILE row $no: bad approach code" }
            AirportSpecialApproach(ident, r[1], r[2])
        }
    }
}
