package io.tripventory.publicweb.seo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Generates Schema.org JSON-LD from the same public view model rendered in HTML.
 * Never fabricates AggregateRating, Review, Offers, addresses, or prices.
 * Escapes `<`, `>`, `&`, `\u2028`, `\u2029` so malicious catalogue strings cannot break out of `<script>`.
 */
object JsonLdBuilder {
    fun escapeForScript(rawJson: String): String =
        rawJson
            .replace("&", "\\u0026")
            .replace("<", "\\u003c")
            .replace(">", "\\u003e")
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")

    fun wrapScriptTag(element: JsonElement): String =
        """<script type="application/ld+json">${escapeForScript(element.toString())}</script>"""

    fun graph(vararg nodes: JsonObject): String =
        wrapScriptTag(
            buildJsonObject {
                put("@context", "https://schema.org")
                put("@graph", JsonArray(nodes.toList()))
            }
        )

    fun webSite(baseUrl: String, name: String, searchUrlTemplate: String): JsonObject = buildJsonObject {
        put("@type", "WebSite")
        put("@id", "$baseUrl/#website")
        put("url", "$baseUrl/")
        put("name", name)
        putJsonObject("potentialAction") {
            put("@type", "SearchAction")
            put("target", searchUrlTemplate)
            put("query-input", "required name=q")
        }
    }

    fun organization(baseUrl: String, name: String): JsonObject = buildJsonObject {
        put("@type", "Organization")
        put("@id", "$baseUrl/#organization")
        put("name", name)
        put("url", "$baseUrl/")
    }

    fun person(url: String, name: String, sameAs: String): JsonObject = buildJsonObject {
        put("@type", "Person")
        put("@id", "$url#person")
        put("name", name)
        put("url", url)
        put("sameAs", sameAs)
    }

    fun breadcrumb(items: List<Pair<String, String>>): JsonObject = buildJsonObject {
        put("@type", "BreadcrumbList")
        put(
            "itemListElement",
            buildJsonArray {
                items.forEachIndexed { idx, (label, url) ->
                    add(
                        buildJsonObject {
                            put("@type", "ListItem")
                            put("position", idx + 1)
                            put("name", label)
                            put("item", url)
                        }
                    )
                }
            }
        )
    }

    fun itemList(name: String, items: List<Pair<String, String>>): JsonObject = buildJsonObject {
        put("@type", "ItemList")
        put("name", name)
        put("numberOfItems", items.size)
        put(
            "itemListElement",
            buildJsonArray {
                items.forEachIndexed { idx, (label, url) ->
                    add(
                        buildJsonObject {
                            put("@type", "ListItem")
                            put("position", idx + 1)
                            put("name", label)
                            put("url", url)
                        }
                    )
                }
            }
        )
    }

    fun country(canonicalUrl: String, name: String, isoAlpha2: String?): JsonObject = buildJsonObject {
        put("@type", "Country")
        put("@id", "$canonicalUrl#country")
        put("name", name)
        put("url", canonicalUrl)
        if (!isoAlpha2.isNullOrBlank()) put("identifier", isoAlpha2)
    }

    fun touristAttraction(
        canonicalUrl: String,
        name: String,
        description: String?,
        lat: Double,
        lon: Double,
    ): JsonObject = buildJsonObject {
        put("@type", "TouristAttraction")
        put("@id", "$canonicalUrl#attraction")
        put("name", name)
        put("url", canonicalUrl)
        if (!description.isNullOrBlank()) put("description", description)
        putJsonObject("geo") {
            put("@type", "GeoCoordinates")
            put("latitude", lat)
            put("longitude", lon)
        }
    }

    fun airport(canonicalUrl: String, name: String, iata: String): JsonObject = buildJsonObject {
        put("@type", "Airport")
        put("@id", "$canonicalUrl#airport")
        put("name", name)
        put("url", canonicalUrl)
        put("iataCode", iata)
    }

    fun airline(canonicalUrl: String, name: String, iata: String, icao: String): JsonObject = buildJsonObject {
        put("@type", "Airline")
        put("@id", "$canonicalUrl#airline")
        put("name", name)
        put("url", canonicalUrl)
        if (iata.isNotBlank()) put("iataCode", iata)
        if (icao.isNotBlank()) put("icaoCode", icao)
    }

    fun softwareApplication(baseUrl: String, name: String, description: String): JsonObject = buildJsonObject {
        put("@type", "SoftwareApplication")
        put("@id", "$baseUrl/#app")
        put("name", name)
        put("description", description)
        put("applicationCategory", "TravelApplication")
        put("operatingSystem", "Web, Android, iOS")
        put("url", "$baseUrl/")
    }

    @Suppress("unused")
    fun safeString(s: String): JsonPrimitive = JsonPrimitive(s)
}
