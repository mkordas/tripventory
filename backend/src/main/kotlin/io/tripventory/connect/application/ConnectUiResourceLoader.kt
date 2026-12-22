package io.tripventory.connect.application

import io.tripventory.connect.domain.MCP_APP_MIME_TYPE
import io.tripventory.connect.domain.McpResourceContent
import io.tripventory.connect.domain.McpResourceDescriptor
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets

/** Loads self-contained, dark-themed MCP Apps HTML UI views from `classpath:connect/ui/`. */
@Component
class ConnectUiResourceLoader {
    data class UiViewSpec(
        val uri: String,
        val fileName: String,
        val name: String,
        val description: String
    )

    private val views = listOf(
        UiViewSpec(
            uri = "ui://tripventory/travel-overview",
            fileName = "travel-overview.html",
            name = "Tripventory Travel Overview",
            description = "Interactive travel statistics, country coverage progress, and rarest finds."
        ),
        UiViewSpec(
            uri = "ui://tripventory/flight-log",
            fileName = "flight-log.html",
            name = "Tripventory Flight Log",
            description = "Interactive flight history, aircraft breakdown, distances, and routes."
        ),
        UiViewSpec(
            uri = "ui://tripventory/recommendations",
            fileName = "recommendations.html",
            name = "Tripventory Recommendations",
            description = "Curated high-value destination cards with experience scores, drawbacks, and seasons."
        ),
        UiViewSpec(
            uri = "ui://tripventory/import-preview",
            fileName = "import-preview.html",
            name = "Tripventory Flight Import Preview",
            description = "Structured flight import preview with duplicate detection and confirmation status."
        ),
        UiViewSpec(
            uri = "ui://tripventory/achievements-wrapped",
            fileName = "achievements-wrapped.html",
            name = "Tripventory Achievements & Wrapped",
            description = "Achievement progress bars and annual Travel Wrapped summary highlights."
        )
    )

    private val byUri = views.associateBy { it.uri }
    private val htmlCache = mutableMapOf<String, String>()

    fun listDescriptors(): List<McpResourceDescriptor> = views.map {
        McpResourceDescriptor(
            uri = it.uri,
            name = it.name,
            description = it.description,
            mimeType = MCP_APP_MIME_TYPE,
            _meta = mapOf(
                "ui" to mapOf(
                    "csp" to mapOf(
                        "connectDomains" to emptyList<String>(),
                        "resourceDomains" to emptyList<String>()
                    )
                )
            )
        )
    }

    fun read(uri: String): McpResourceContent? {
        val spec = byUri[uri] ?: return null
        val html = synchronized(htmlCache) {
            htmlCache.getOrPut(spec.uri) {
                val res = ClassPathResource("connect/ui/${spec.fileName}")
                if (res.exists()) {
                    res.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                } else {
                    "<!doctype html><html><body><p>UI view unavailable: ${spec.name}</p></body></html>"
                }
            }
        }
        return McpResourceContent(
            uri = spec.uri,
            mimeType = MCP_APP_MIME_TYPE,
            text = html,
            _meta = mapOf(
                "ui" to mapOf(
                    "prefersBorder" to true,
                    "csp" to mapOf(
                        "connectDomains" to emptyList<String>(),
                        "resourceDomains" to emptyList<String>()
                    )
                )
            )
        )
    }
}
