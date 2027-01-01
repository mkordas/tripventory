package io.tripventory.roaming

import io.tripventory.countryprofile.CountryProfileCatalogue
import io.tripventory.imports.domain.Rfc4180Parser
import io.tripventory.shared.connect.MobileOffer
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Service
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.Currency

internal data class OfferRow(val channel: String, val offer: MobileOffer)

/** A server-owned approval manifest. A feed or a request body cannot authorize a destination. */
internal object ApprovedOffers {
    const val header = "partner,sku,market,channel,keys,evidence,url,gb,days,hotspot,minor,currency,priceUntil,linkUntil,coverageUntil,availableUntil"
    private val id = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,100}")
    private val param = Regex("[a-zA-Z0-9_~-]+")
    private val channels = setOf("ANDROID", "IOS", "WEB")

    fun parse(
        csv: String, canonical: Set<String>, approvedHosts: Set<String>, priceRights: Set<String>,
        parameters: Set<String>, approvedDestinations: Set<String>,
    ): List<OfferRow> {
        require(csv.length in 1..1_000_000)
        val rows = Rfc4180Parser.parse(csv.removePrefix("\uFEFF"))
        require(rows.size in 2..2001 && rows.first().values == header.split(','))
        val seen = mutableSetOf<Triple<String, Partner, String>>()
        return rows.drop(1).map { record ->
            val fields = record.values
            require(fields.size == 16)
            val partner = Partner.valueOf(fields[0])
            val sku = fields[1]
            val channel = fields[3]
            require(id.matches(sku) && fields[2] == "PL" && channel in channels)
            require(seen.add(Triple(channel, partner, sku)))
            val scope = "$partner.PL.$channel"
            val keys = fields[4].split('|')
            require(keys.all { it in canonical && it != "BES" } && keys.size == keys.distinct().size)
            // Evidence references are explicit per SKU and territory, never inferred from ISO or a partner region.
            val evidence = fields[5].split('|')
            require(evidence.size == keys.size && keys.zip(evidence).all { (key, proof) ->
                proof.startsWith("$sku/$key/") && id.matches(proof.substringAfterLast('/')) && proof.count { it == '/' } == 2
            })
            val raw = fields[6]
            require(raw.length in 1..2048 && raw.all { it.code in 33..126 })
            val uri = URI.create(raw)
            require(uri.scheme == "https" && uri.host != null && uri.rawAuthority == uri.host &&
                uri.rawFragment == null && uri.rawPath.length > 1 && !uri.rawPath.startsWith("//") &&
                "$scope=${uri.host}" in approvedHosts)
            val params = uri.rawQuery?.split('&')?.map { it.substringBefore('=') }.orEmpty()
            require(params.distinct().size == params.size && params.all { param.matches(it) && "$scope=$it" in parameters })
            // Independently pin every complete URL and its scope. Preserve the supplier's original encoded bytes.
            val fingerprint = java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8)))
            require("$scope/$sku=$fingerprint" in approvedDestinations)
            val gb = fields[7].takeIf(String::isNotEmpty)?.toInt()
            val days = fields[8].takeIf(String::isNotEmpty)?.toInt()
            require((gb == null && days == null) || (gb != null && days != null && gb in 1..1000 && days in 1..365))
            val hotspot = fields[9].takeIf(String::isNotEmpty)?.toBooleanStrict()
            val price = fields[10].takeIf(String::isNotEmpty)?.toLong()
            val unit = fields[11].takeIf(String::isNotEmpty)?.let(Currency::getInstance)
            require((price == null && unit == null && fields[12].isEmpty()) ||
                (gb != null && price != null && price in 1..1_000_000_000_000 && unit != null &&
                    unit.defaultFractionDigits in 0..4 && fields[12].isNotEmpty()))
            val publish = "$scope/$sku" in priceRights
            fun deadline(i: Int) = Instant.parse(fields[i]).epochSecond
            OfferRow(channel, MobileOffer(partner.name, sku, keys.toSet(), raw, gb, days, hotspot,
                price.takeIf { publish }, unit?.currencyCode?.takeIf { publish }, unit?.defaultFractionDigits?.takeIf { publish },
                if (price == null) 0 else deadline(12), deadline(13), deadline(14), deadline(15)))
        }
    }
}

@Service
class MobileCatalogue(
    private val countries: CountryProfileCatalogue,
    @Value("\${tripventory.mobile.file:}") private val file: String,
    @Value("\${tripventory.mobile.hosts:}") private val hosts: String,
    @Value("\${tripventory.mobile.parameters:}") private val parameters: String,
    @Value("\${tripventory.mobile.destinations:}") private val destinations: String,
    @Value("\${tripventory.mobile.prices:}") private val prices: String,
    @Value("\${tripventory.mobile.enabled:false}") private val enabled: Boolean,
    @Value("\${tripventory.mobile.block:}") block: String,
) {
    private val denied = block.split(',').map(String::trim).toSet()
    private fun parse(csv: String) = ApprovedOffers.parse(csv, countries.byMapKey.keys, hosts.split(',').toSet(),
        prices.split(',').toSet(), parameters.split(',').toSet(), destinations.split(',').toSet())

    fun preview(csv: String): Map<String, Int> {
        val candidate = parse(csv)
        val before = manifest.rows.associateBy { it.channel to it.offer.id }
        val after = candidate.associateBy { it.channel to it.offer.id }
        return mapOf(
            "added" to (after.keys - before.keys).size,
            "removed" to (before.keys - after.keys).size,
            "changed" to after.count { (key, row) -> key in before && row != before[key] },
            "prices" to candidate.count { it.offer.priceMinor != null },
        )
    }

    private data class Snapshot(val state: String, val checked: Long?, val rows: List<OfferRow> = emptyList())

    private fun load(): Snapshot {
        if (!enabled) return Snapshot("DISABLED", null)
        if (file.isBlank()) return Snapshot("UNCONFIGURED", null)
        val now = Instant.now().epochSecond
        return try {
            val path = Path.of(file)
            require(path.isAbsolute && Files.isRegularFile(path))
            val bytes = Files.newInputStream(path).use { it.readNBytes(1_000_001) }
            require(bytes.size <= 1_000_000)
            Snapshot("LOADED", now, parse(bytes.decodeToString(throwOnInvalidSequence = true)))
        } catch (_: Exception) {
            // A missing or malformed replacement can be an urgent revocation. Never serve stale links.
            Snapshot("INVALID", now)
        }
    }

    @Volatile private var manifest = load()

    @Scheduled(initialDelay = 60_000L, fixedDelay = 60_000L)
    fun refresh() {
        if (enabled && file.isNotBlank()) manifest = load()
    }

    fun status() = manifest.state
    fun lastCheck() = manifest.checked

    fun report(now: Long): Map<String, Any> {
        val snapshot = manifest
        return buildMap {
            put("state", snapshot.state)
            snapshot.checked?.let { put("lastCheckEpochSeconds", it) }
            put("channels", listOf("ANDROID", "IOS", "WEB").associateWith { channel ->
                snapshot.visible(channel, now).groupBy { it.partner }.mapValues { (_, offers) ->
                    mapOf("links" to offers.size, "prices" to offers.count { it.priceMinor != null })
                }
            })
        }
    }

    fun list(channel: String, now: Long) = manifest.visible(channel, now)

    private fun Snapshot.visible(channel: String, now: Long): List<MobileOffer> =
        rows.filter { row ->
            row.channel == channel && "PL" !in denied && channel !in denied && row.offer.partner !in denied &&
                row.offer.id !in denied && row.offer.destinations.none(denied::contains)
        }.mapNotNull { it.offer.current(now) }
}

@RestController
class MobileOffersController(private val catalogue: MobileCatalogue) {
    @GetMapping("/api/v1/countries/mobile-offers")
    fun list(@RequestParam channel: String): ResponseEntity<List<MobileOffer>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(catalogue.list(channel, Instant.now().epochSecond))
}
