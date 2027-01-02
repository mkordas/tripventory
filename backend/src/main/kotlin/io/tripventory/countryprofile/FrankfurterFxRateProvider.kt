package io.tripventory.countryprofile

import io.tripventory.shared.connect.MobileOffer
import io.tripventory.shared.connect.PlnEstimate
import java.math.BigDecimal
import java.math.RoundingMode
import tools.jackson.databind.ObjectMapper
import io.tripventory.shared.countryprofile.FxRateRowDto
import io.tripventory.shared.countryprofile.FxRatesResponseDto
import io.tripventory.shared.countryprofile.MentalFxEngine
import io.tripventory.shared.countryprofile.SupportedFiatCurrencies
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Privacy-safe reference FX provider backed by Frankfurter v2 (`https://api.frankfurter.dev/v2/rates`).
 * - Never sends user IDs, amounts, itineraries, or passport data.
 * - Uses a shared 12h TTL PostgreSQL cache with last-known-good fallback.
 * - Returns same-currency 1.0 immediately without network access.
 * - Supports offline/disabled live fetch mode for deterministic CI and tests.
 */
@Service
class FrankfurterFxRateProvider(
    private val jdbc: JdbcTemplate,
    private val objectMapper: ObjectMapper,
    @Value("\${tripventory.fx.enabled:false}") private val liveFetchEnabled: Boolean = false,
    @Value("\${tripventory.fx.base-url:https://api.frankfurter.dev/v2/rates}") private val baseUrl: String = "https://api.frankfurter.dev/v2/rates",
) {
    @org.springframework.beans.factory.annotation.Autowired
    private lateinit var environment: org.springframework.core.env.Environment

    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(4))
        .build()

    private val ttl = Duration.ofHours(12)
    private val inFlight = ConcurrentHashMap<String, Any>()

    fun getRates(baseCurrency: String, quoteCurrencies: Set<String>, now: Instant = Instant.now()): FxRatesResponseDto {
        val base = baseCurrency.trim().uppercase()
        val quotes = quoteCurrencies.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
        if (!SupportedFiatCurrencies.isSupported(base) || quotes.isEmpty()) {
            return FxRatesResponseDto(base = base, unavailableQuotes = quotes.toList())
        }

        val sameRows = if (base in quotes) {
            listOf(FxRateRowDto(base = base, quote = base, date = now.toString().substring(0, 10), rate = 1.0, provider = "identity"))
        } else emptyList()

        val remoteQuotes = quotes.filter { it != base && SupportedFiatCurrencies.isSupported(it) }.toSet()
        if (remoteQuotes.isEmpty()) {
            return FxRatesResponseDto(base = base, rows = sameRows, retrievedAt = now.toString())
        }

        if (!liveFetchEnabled && this::environment.isInitialized && "local" in environment.activeProfiles) {
            return snapshotRates(base, remoteQuotes, sameRows)
        }
        val cached = loadCached(base, remoteQuotes)
        val freshEnough = remoteQuotes.all { q ->
            val entry = cached[q]
            entry != null && Duration.between(entry.retrievedInstant, now) <= ttl
        }

        if (freshEnough || !liveFetchEnabled) {
            val rows = sameRows + remoteQuotes.mapNotNull { q -> cached[q]?.dto }
            val unavailable = remoteQuotes.filter { it !in cached }
            val anyStale = cached.values.any { Duration.between(it.retrievedInstant, now) > Duration.ofHours(72) }
            return FxRatesResponseDto(
                base = base,
                rows = rows,
                unavailableQuotes = unavailable,
                retrievedAt = cached.values.maxOfOrNull { it.retrievedInstant }?.toString() ?: now.toString(),
                stale = anyStale,
                offlineFallback = !liveFetchEnabled,
            )
        }

        // Coalesce concurrent requests per base currency
        val lock = inFlight.computeIfAbsent(base) { Any() }
        synchronized(lock) {
            try {
                val fetched = fetchFromFrankfurter(base, remoteQuotes, now)
                fetched.forEach { upsertCached(it, now) }
                val merged = cached.mapValues { it.value.dto }.toMutableMap()
                fetched.forEach { merged[it.quote] = it }
                val rows = sameRows + remoteQuotes.mapNotNull { merged[it] }
                val unavailable = remoteQuotes.filter { it !in merged }
                return FxRatesResponseDto(
                    base = base,
                    rows = rows,
                    unavailableQuotes = unavailable,
                    retrievedAt = now.toString(),
                    stale = false,
                    offlineFallback = false,
                )
            } catch (_: Exception) {
                val rows = sameRows + remoteQuotes.mapNotNull { cached[it]?.dto }
                val unavailable = remoteQuotes.filter { it !in cached }
                return FxRatesResponseDto(
                    base = base,
                    rows = rows,
                    unavailableQuotes = unavailable,
                    retrievedAt = cached.values.maxOfOrNull { it.retrievedInstant }?.toString(),
                    stale = true,
                    offlineFallback = true,
                )
            }
        }
    }

    /** Parses Frankfurter v2 JSON rows validating base, quote, date, and positive finite rate. */
    fun parseFrankfurterV2Response(body: String, expectedBase: String, retrievedAt: Instant): List<FxRateRowDto> {
        val node = objectMapper.readTree(body)
        if (!node.isArray) return emptyList()
        val out = mutableListOf<FxRateRowDto>()
        for (item in node) {
            val b = item.path("base").asText("").trim().uppercase()
            val q = item.path("quote").asText("").trim().uppercase()
            val d = item.path("date").asText("").trim()
            val r = item.path("rate").asDouble(Double.NaN)
            if (b != expectedBase || !SupportedFiatCurrencies.isSupported(q) || d.length != 10) continue
            if (!r.isFinite() || r <= 0.0) continue
            out += FxRateRowDto(
                base = b,
                quote = q,
                date = d,
                rate = r,
                provider = "frankfurter-v2",
                retrievedAt = retrievedAt.toString(),
            )
        }
        return out
    }

    private fun fetchFromFrankfurter(base: String, quotes: Set<String>, now: Instant): List<FxRateRowDto> {
        val joined = quotes.sorted().joinToString(",")
        val uri = URI.create("$baseUrl?base=$base&quotes=$joined")
        val req = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(6))
            .header("Accept", "application/json")
            .GET()
            .build()
        val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() != 200) {
            error("Frankfurter v2 returned HTTP ${resp.statusCode()}")
        }
        return parseFrankfurterV2Response(resp.body(), base, now)
    }

    /** Never fetch a quote on a shopping request. Only use fresh, same-day reference quotes. */
    fun withCachedEstimates(offers: List<MobileOffer>, now: Instant): List<MobileOffer> {
        val codes = offers.mapNotNull { it.currency }.toSet() - "PLN"
        if (codes.isEmpty()) return offers
        val rates = try {
            val direct = loadCached("PLN", codes, reverse = true)
            val inverse = loadCached("PLN", codes)
            codes.associateWith { code ->
                listOfNotNull(direct[code], inverse[code]).filter { it.retrievedInstant <= now }
                    .maxByOrNull { it.retrievedInstant }
            }
        } catch (_: org.springframework.dao.DataAccessException) {
            return offers
        }
        return offers.map { offer ->
            val cached = rates[offer.currency] ?: return@map offer
            val quote = cached.dto
            val date = runCatching { java.time.LocalDate.parse(quote.date) }.getOrNull() ?: return@map offer
            val until = minOf(cached.retrievedInstant.plus(ttl), date.plusDays(4).atStartOfDay(java.time.ZoneOffset.UTC).toInstant())
            if (cached.retrievedInstant > now || until <= now || date > now.atZone(java.time.ZoneOffset.UTC).toLocalDate()) return@map offer
            val original = BigDecimal.valueOf(offer.priceMinor ?: return@map offer, offer.decimals ?: return@map offer)
            val rate = BigDecimal.valueOf(quote.rate)
            val scaled = original.movePointRight(2)
            val grosz = if (quote.quote == "PLN") scaled.multiply(rate).setScale(0, RoundingMode.HALF_UP)
                else scaled.divide(rate, 0, RoundingMode.HALF_UP)
            if (grosz.signum() <= 0 || grosz > BigDecimal.valueOf(1_000_000_000_000L)) return@map offer
            offer.copy(estimate = PlnEstimate(grosz.longValueExact(), quote.date, quote.provider, until.epochSecond))
        }
    }

    private data class CachedRate(val dto: FxRateRowDto, val retrievedInstant: Instant)

    private fun loadCached(base: String, quotes: Set<String>, reverse: Boolean = false): Map<String, CachedRate> {
        val placeholders = quotes.joinToString(",") { "?" }
        val fixed = if (reverse) "quote_currency" else "base_currency"
        val varying = if (reverse) "base_currency" else "quote_currency"
        val sql = """
            SELECT base_currency, quote_currency, rate, publication_date, provider, retrieved_at
            FROM fx_reference_rates_cache
            WHERE $fixed = ? AND $varying IN ($placeholders)
        """.trimIndent()
        val params: Array<Any> = (listOf<Any>(base) + quotes).toTypedArray()
        val map = mutableMapOf<String, CachedRate>()
        jdbc.query(
            sql,
            org.springframework.jdbc.core.RowMapper { rs, _ ->
                val retrieved = rs.getTimestamp("retrieved_at").toInstant()
                val q = rs.getString("quote_currency")
                val r = rs.getDouble("rate")
                if (r.isFinite() && r > 0.0) {
                    map[rs.getString(varying)] = CachedRate(
                        dto = FxRateRowDto(
                            base = rs.getString("base_currency"),
                            quote = q,
                            date = rs.getString("publication_date"),
                            rate = r,
                            provider = rs.getString("provider"),
                            retrievedAt = retrieved.toString(),
                        ),
                        retrievedInstant = retrieved,
                    )
                }
            },
            *params,
        )
        return map
    }

    private fun upsertCached(row: FxRateRowDto, now: Instant) {
        jdbc.update(
            """
            INSERT INTO fx_reference_rates_cache (base_currency, quote_currency, rate, publication_date, provider, retrieved_at)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT (base_currency, quote_currency)
            DO UPDATE SET rate = EXCLUDED.rate, publication_date = EXCLUDED.publication_date,
                          provider = EXCLUDED.provider, retrieved_at = EXCLUDED.retrieved_at
            """.trimIndent(),
            row.base, row.quote, row.rate, row.date, row.provider, java.sql.Timestamp.from(now),
        )
    }

    /** Convenience helper computing a same-date cross rate using EUR as pivot when direct quote missing. */
    fun resolveCrossRate(localCurrency: String, homeCurrency: String, now: Instant = Instant.now()): FxRateRowDto? {
        val local = localCurrency.trim().uppercase()
        val home = homeCurrency.trim().uppercase()
        if (local == home) return FxRateRowDto(local, home, now.toString().substring(0, 10), 1.0, "identity")
        val direct = getRates(local, setOf(home), now).rows.firstOrNull { it.quote == home }
        if (direct != null) return direct
        val viaEur = getRates("EUR", setOf(local, home), now).rows.associateBy { it.quote }
        val rLocal = viaEur[local]
        val rHome = viaEur[home]
        val cross = MentalFxEngine.crossRate(rLocal?.rate, rHome?.rate, rLocal?.date, rHome?.date) ?: return null
        return FxRateRowDto(local, home, rHome!!.date, cross, "frankfurter-v2-cross", now.toString())
    }

    // Reference fixture for the local profile only. No account data or remote calls.
    private val reference by lazy {
        checkNotNull(javaClass.getResourceAsStream("/catalogue/country-profile/fx-nbp-2026-12-23.tsv"))
            .bufferedReader().useLines { lines ->
                lines.filterNot { it.startsWith("#") }.associate {
                    it.substringBefore('\t') to it.substringAfter('\t').toDouble()
                }
            }
    }

    internal fun snapshotRates(base: String, quotes: Set<String>, same: List<FxRateRowDto> = emptyList()): FxRatesResponseDto {
        val rows = same + quotes.mapNotNull { quote ->
            val from = reference[base] ?: return@mapNotNull null
            val to = reference[quote] ?: return@mapNotNull null
            FxRateRowDto(base, quote, "2026-12-23", from / to, "NBP fixture")
        }
        return FxRatesResponseDto(base, rows, quotes.filter { q -> rows.none { it.quote == q } }, offlineFallback = true)
    }
}
