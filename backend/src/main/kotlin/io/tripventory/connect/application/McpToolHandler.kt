package io.tripventory.connect.application

import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.MCP_APPS_EXTENSION_ID
import io.tripventory.connect.domain.McpCallToolResult
import io.tripventory.connect.domain.McpToolAnnotations
import io.tripventory.connect.domain.McpToolDefinition

/** Provider-neutral interface implemented by every Tripventory Connect MCP tool. */
interface McpToolHandler {
    val name: String
    val title: String
    val description: String
    val requiredScopes: Set<String>
    val inputSchema: Map<String, Any>
    val outputSchema: Map<String, Any>? get() = null
    val annotations: McpToolAnnotations get() = McpToolAnnotations()
    val uiResourceUri: String? get() = null
    val extraMeta: Map<String, Any> get() = emptyMap()

    fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult

    fun toDefinition(): McpToolDefinition {
        val meta = buildMap<String, Any> {
            putAll(extraMeta)
            uiResourceUri?.let { uri ->
                put("ui", mapOf("resourceUri" to uri))
                put("openai/outputTemplate", uri)
                put(MCP_APPS_EXTENSION_ID, mapOf("resourceUri" to uri))
            }
        }.ifEmpty { null }
        return McpToolDefinition(
            name = name,
            title = title,
            description = description,
            inputSchema = inputSchema,
            outputSchema = outputSchema,
            annotations = annotations,
            securitySchemes = listOf(mapOf("type" to "oauth2", "scopes" to requiredScopes.toList())),
            _meta = meta
        )
    }
}

/** Argument validation helpers protecting tools from oversized, malformed, or injection-shaped inputs. */
object McpArgs {
    const val MAX_STRING_LEN = 256
    const val MAX_TEXT_BLOCK_LEN = 16_000
    const val DEFAULT_LIMIT = 20
    const val MAX_LIMIT = 50

    fun string(args: Map<String, Any?>, key: String, maxLen: Int = MAX_STRING_LEN): String? {
        val raw = args[key] ?: return null
        val text = raw as? String ?: throw IllegalArgumentException("Argument '$key' must be a string")
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.length > maxLen) throw IllegalArgumentException("Argument '$key' exceeds max length $maxLen")
        return trimmed
    }

    fun requireString(args: Map<String, Any?>, key: String, maxLen: Int = MAX_STRING_LEN): String =
        string(args, key, maxLen) ?: throw IllegalArgumentException("Argument '$key' is required")

    fun int(args: Map<String, Any?>, key: String, default: Int? = null, min: Int = Int.MIN_VALUE, max: Int = Int.MAX_VALUE): Int? {
        val raw = args[key] ?: return default
        val value = when (raw) {
            is Number -> raw.toInt()
            is String -> raw.toIntOrNull() ?: throw IllegalArgumentException("Argument '$key' must be an integer")
            else -> throw IllegalArgumentException("Argument '$key' must be an integer")
        }
        if (value !in min..max) throw IllegalArgumentException("Argument '$key' must be between $min and $max")
        return value
    }

    fun double(args: Map<String, Any?>, key: String, min: Double = -1e9, max: Double = 1e9): Double? {
        val raw = args[key] ?: return null
        val value = when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.toDoubleOrNull() ?: throw IllegalArgumentException("Argument '$key' must be a number")
            else -> throw IllegalArgumentException("Argument '$key' must be a number")
        }
        if (value.isNaN() || value < min || value > max) {
            throw IllegalArgumentException("Argument '$key' must be between $min and $max")
        }
        return value
    }

    fun boolean(args: Map<String, Any?>, key: String, default: Boolean = false): Boolean {
        val raw = args[key] ?: return default
        return raw as? Boolean ?: throw IllegalArgumentException("Argument '$key' must be a boolean")
    }

    fun stringList(args: Map<String, Any?>, key: String, maxItems: Int = 20, maxItemLen: Int = 64): List<String> {
        val raw = args[key] ?: return emptyList()
        val list = raw as? List<*> ?: throw IllegalArgumentException("Argument '$key' must be an array of strings")
        if (list.size > maxItems) throw IllegalArgumentException("Argument '$key' accepts at most $maxItems items")
        return list.mapNotNull { item ->
            val str = (item as? String)?.trim() ?: throw IllegalArgumentException("Items in '$key' must be strings")
            if (str.isEmpty()) null else str.take(maxItemLen)
        }
    }

    fun limit(args: Map<String, Any?>, default: Int = DEFAULT_LIMIT, max: Int = MAX_LIMIT): Int =
        int(args, "limit", default = default, min = 1, max = max) ?: default

    fun offset(args: Map<String, Any?>): Int =
        int(args, "offset", default = 0, min = 0, max = 10_000) ?: 0
}
