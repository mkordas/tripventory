package io.tripventory.publicweb.seo

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.springframework.stereotype.Component

data class RouteRegistryEntry(
    val name: String,
    val pattern: String,
    val family: String,
    val intent: String,
    val robots: String,
    val sitemap: Boolean,
    val renderMode: String,
    val cacheClass: String,
    val owner: String,
)

data class RouteRegistryManifest(
    val version: String,
    val locales: List<String>,
    val aliases: Map<String, String>,
    val routes: List<RouteRegistryEntry>,
)

@Component
class PublicRouteRegistry {
    private val json = Json { ignoreUnknownKeys = true }

    val manifest: RouteRegistryManifest by lazy {
        val stream = javaClass.getResourceAsStream("/public-web/route-registry.json")
            ?: error("Missing /public-web/route-registry.json")
        val root = json.parseToJsonElement(stream.bufferedReader(Charsets.UTF_8).use { it.readText() }).jsonObject
        val locales = root["locales"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        val aliases = root["aliases"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
        val routes = root["routes"]?.jsonArray?.mapNotNull { el ->
            val o = el.jsonObject
            RouteRegistryEntry(
                name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                pattern = o["pattern"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                family = o["family"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                intent = o["intent"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                robots = o["robots"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                sitemap = o["sitemap"]?.jsonPrimitive?.booleanOrNull ?: false,
                renderMode = o["renderMode"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                cacheClass = o["cacheClass"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                owner = o["owner"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
        }.orEmpty()
        RouteRegistryManifest(
            version = root["version"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            locales = locales,
            aliases = aliases,
            routes = routes,
        )
    }

    val routesByName: Map<String, RouteRegistryEntry> by lazy { manifest.routes.associateBy { it.name } }

    fun aliasTarget(path: String): String? = manifest.aliases[path]
}
