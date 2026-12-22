package io.tripventory.connect.domain

/** JSON-RPC 2.0 & MCP 2025-11-25 wire models. */
data class JsonRpcError(
    val code: Int,
    val message: String,
    val data: Any? = null
) {
    companion object {
        const val PARSE_ERROR = -32700
        const val INVALID_REQUEST = -32600
        const val METHOD_NOT_FOUND = -32601
        const val INVALID_PARAMS = -32602
        const val INTERNAL_ERROR = -32603
        const val RESOURCE_NOT_FOUND = -32002
        const val INSUFFICIENT_SCOPE = -32003
    }
}

data class JsonRpcResponse(
    val jsonrpc: String = "2.0",
    val id: Any?,
    val result: Any? = null,
    val error: JsonRpcError? = null
)

data class McpToolAnnotations(
    val readOnlyHint: Boolean = true,
    val destructiveHint: Boolean = false,
    val idempotentHint: Boolean = true,
    val openWorldHint: Boolean = false
)

data class McpToolDefinition(
    val name: String,
    val title: String,
    val description: String,
    val inputSchema: Map<String, Any>,
    val outputSchema: Map<String, Any>? = null,
    val annotations: McpToolAnnotations = McpToolAnnotations(),
    val securitySchemes: List<Map<String, Any>> = emptyList(),
    val _meta: Map<String, Any>? = null
)

data class McpTextContent(
    val type: String = "text",
    val text: String
)

data class McpCallToolResult(
    val content: List<McpTextContent>,
    val structuredContent: Any? = null,
    val isError: Boolean = false,
    val _meta: Map<String, Any>? = null
) {
    companion object {
        fun success(text: String, structured: Any? = null, meta: Map<String, Any>? = null): McpCallToolResult =
            McpCallToolResult(
                content = listOf(McpTextContent(text = text)),
                structuredContent = structured,
                isError = false,
                _meta = meta
            )

        fun error(code: String, message: String, details: Map<String, Any?> = emptyMap()): McpCallToolResult {
            val payload = buildMap<String, Any?> {
                put("errorCode", code)
                put("message", message)
                if (details.isNotEmpty()) put("details", details)
            }
            return McpCallToolResult(
                content = listOf(McpTextContent(text = "$code: $message")),
                structuredContent = payload,
                isError = true
            )
        }
    }
}

data class McpResourceDescriptor(
    val uri: String,
    val name: String,
    val description: String,
    val mimeType: String,
    val _meta: Map<String, Any>? = null
)

data class McpResourceContent(
    val uri: String,
    val mimeType: String,
    val text: String,
    val _meta: Map<String, Any>? = null
)

data class McpPromptArgument(
    val name: String,
    val description: String,
    val required: Boolean = false
)

data class McpPromptDescriptor(
    val name: String,
    val description: String,
    val arguments: List<McpPromptArgument> = emptyList()
)

data class McpPromptMessage(
    val role: String,
    val content: McpTextContent
)
