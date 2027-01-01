package io.tripventory.roaming

import kotlinx.serialization.json.*
import org.springframework.web.client.RestClient

internal class SupplierDelay(val seconds: Long) : RuntimeException()

private fun RestClient.RequestHeadersSpec<*>.page(): String = requireNotNull(exchange { _, response ->
    if (response.statusCode.value() != 200) {
        val raw = response.headers.getFirst("Retry-After").orEmpty()
        val delay = raw.toLongOrNull() ?: runCatching {
            java.time.ZonedDateTime.parse(raw, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                .toEpochSecond() - java.time.Instant.now().epochSecond
        }.getOrDefault(0L)
        throw SupplierDelay(delay.coerceIn(0, 315360000))
    }
    val bytes = response.body.readNBytes(4_000_001)
    require(bytes.size <= 4_000_000)
    bytes.decodeToString(throwOnInvalidSequence = true)
})

enum class Partner { AIRALO, MOBIMATTER }

/** Supplier codes are hints only. Publication requires independent SKU and map-key evidence. */
data class SupplierProduct(val partner: Partner, val sku: String, val countryHints: Set<String>)

private fun JsonObject.required(key: String) = getValue(key).jsonPrimitive.contentOrNull
    ?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("Missing supplier field")

/** Inject a budget reservation backed by a shared counter. No reservation means no calls. */
class PartnerCatalogue(
    private val http: RestClient,
    private val reserveFreeCall: (Partner) -> Boolean = { false },
) {
    fun airalo(token: String, maxPages: Int): List<SupplierProduct> {
        require(token.isNotBlank() && maxPages in 1..50)
        return airaloPages(maxPages) { page ->
            check(reserveFreeCall(Partner.AIRALO))
            requireNotNull(http.get().uri("https://api.partners.airalo.com/v3/packages?per_page=100&page=$page")
                .headers { it.setBearerAuth(token) }.page())
        }
    }

    fun mobiMatter(apiKey: String, merchant: String): List<SupplierProduct> {
        require(apiKey.isNotBlank() && merchant.isNotBlank())
        check(reserveFreeCall(Partner.MOBIMATTER))
        val response = requireNotNull(http.get().uri("https://api.mobimatter.com/mobimatter/api/v2/products")
            .header("api-key", apiKey).header("MerchantId", merchant).page())
        val root = Json.parseToJsonElement(response)
        return mobiProducts(if (root is JsonArray) root else root.jsonObject.getValue("result").jsonArray)
    }

    companion object {
        internal fun airaloPages(limit: Int, load: (Int) -> String): List<SupplierProduct> {
            val result = mutableListOf<SupplierProduct>()
            val templates = mutableSetOf<String>()
            var expected: Pair<Int, Int>? = null
            for (page in 1..limit) {
                val root = Json.parseToJsonElement(load(page)).jsonObject
                val meta = root.getValue("meta").jsonObject
                val last = meta.required("last_page").toInt()
                val total = meta.required("total").toInt()
                require(meta.required("current_page").toInt() == page && meta.required("per_page") == "100")
                require(last in page..limit && total > 0 && (expected == null || expected == (last to total)))
                expected = last to total
                val data = root.getValue("data").jsonArray
                require(data.isNotEmpty())
                for (entry in data) {
                    val template = entry.jsonObject
                    require(templates.add(template.required("id")))
                    val codes = template.getValue("coverage").jsonArray.map { it.jsonObject.required("country_code") }.toSet()
                    template.getValue("packages").jsonArray.forEach {
                        result.add(SupplierProduct(Partner.AIRALO, it.jsonObject.required("id"), codes))
                    }
                }
                if (page == last) {
                    require(templates.size == total)
                    return validate(result)
                }
            }
            error("Incomplete catalogue")
        }

        internal fun mobiProducts(products: JsonArray) = validate(products.mapNotNull {
            val row = it.jsonObject
            if (row.required("productCategory") != "esim_realtime" ||
                row["sourceAvailable"] != JsonPrimitive(true)) return@mapNotNull null
            SupplierProduct(Partner.MOBIMATTER, row.required("productId"),
                row.getValue("countries").jsonArray.map { code -> code.jsonPrimitive.content }.toSet())
        })

        private fun validate(products: List<SupplierProduct>): List<SupplierProduct> {
            require(products.isNotEmpty() && products.distinctBy { it.sku }.size == products.size)
            require(products.all { it.countryHints.isNotEmpty() && it.countryHints.all { code -> code.matches(Regex("[A-Z]{2}")) } })
            return products
        }
    }
}
