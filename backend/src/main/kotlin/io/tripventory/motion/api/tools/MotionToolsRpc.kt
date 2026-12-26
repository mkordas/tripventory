package io.tripventory.motion.api.tools

import io.tripventory.connect.domain.MCP_PROTOCOL_VERSION
import io.tripventory.connect.domain.JsonRpcError
import io.tripventory.motion.application.authoring.MotionExternalAuthoringService
import io.tripventory.motion.application.authoring.MotionToolDelegations.AuthorizedRequest
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringCapabilities
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringCreateDraftRequest
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringDraftRevision
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringDraftStatus
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringFactQuery
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringFactQueryResponse
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringLimits
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringOperation
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringResult
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringReviseDraftRequest
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringRevisionOp
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringValidateRequest
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringValidationResponse
import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

private typealias Operation = MotionAuthoringOperation

/** Closed v1 surface. Adding a domain operation never implicitly exposes it on the wire. */
internal class MotionToolsRpc(private val service: MotionExternalAuthoringService) {
    private val json = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build()
    private val tools = mapOf(
        Operation.CAPABILITIES to emptySet<String>(),
        Operation.QUERY_FACTS to setOf("subjects", "locale"),
        Operation.CREATE_DRAFT to setOf("topicRef", "scriptJson", "factSubjects", "idempotencyKey"),
        Operation.VALIDATE_DRAFT to setOf("scriptJson", "factSubjects", "locale"),
        Operation.REVISE_DRAFT to setOf("draftId", "expectedRevision", "expectedScriptHash", "scriptJson", "factSubjects"),
        Operation.GET_STATUS to setOf("draftId"),
    )

    private fun descriptor(operation: Operation): Map<String, Any> {
        val fields = tools.getValue(operation)
        val properties = fields.associateWith {
            when (it) {
                "expectedRevision" -> mapOf("type" to "integer", "minimum" to 1)
                "subjects", "factSubjects" -> mapOf(
                    "type" to "array", "items" to mapOf("type" to "string"), "uniqueItems" to true,
                    "maxItems" to MotionAuthoringLimits.MAX_SUBJECTS_PER_QUERY,
                )
                else -> mapOf("type" to "string")
            }
        }
        return mapOf(
            "name" to operation.name,
            "inputSchema" to mapOf(
                "type" to "object", "properties" to properties, "required" to fields, "additionalProperties" to false,
            ),
        )
    }

    /** Null denotes an accepted notification. Errors never echo arguments or arbitrary message text. */
    fun dispatch(request: AuthorizedRequest, version: String?): ByteArray? {
        val message = try {
            json.readTree(request.body)
        } catch (_: JacksonException) {
            return error(null, JsonRpcError.PARSE_ERROR, "Malformed JSON")
        }
        val id = message.path("id")
        val params = message.path("params")
        val method = message.path("method").asString("")
        if (!message.isObject || !message.only("jsonrpc", "method", "id", "params") ||
            !message.path("jsonrpc").isString || message.path("jsonrpc").asString() != "2.0" || !message.path("method").isString ||
            !(params.isObject || params.isMissingNode) || (version == null && method != "initialize")
        ) return error(null, JsonRpcError.INVALID_REQUEST, "Invalid request")
        if (method == "notifications/initialized" && id.isMissingNode && params.emptyParams()) return null
        if (!(id.isIntegralNumber && id.canConvertToLong()) &&
            !(id.isString && id.asString().matches(Regex("[A-Za-z0-9._-]{1,64}")))
        ) return error(null, JsonRpcError.INVALID_REQUEST, "Invalid id")

        val result = when (method) {
            "initialize" -> {
                if (!params.only("protocolVersion", "capabilities", "clientInfo") ||
                    params.path("protocolVersion").asString("") != MCP_PROTOCOL_VERSION ||
                    !params.path("capabilities").isObject || !params.path("clientInfo").isObject
                ) return invalidParams(id)
                mapOf(
                    "protocolVersion" to MCP_PROTOCOL_VERSION,
                    "serverInfo" to mapOf("name" to "tripventory-motion", "version" to "1"),
                    "capabilities" to mapOf("tools" to emptyMap<String, Any>()),
                )
            }
            "ping" -> if (params.emptyParams()) emptyMap<String, Any>() else return invalidParams(id)
            "tools/list" -> {
                if (!params.emptyParams()) return invalidParams(id)
                mapOf("tools" to tools.keys.filter { it in request.scopes }.map(::descriptor))
            }
            "tools/call" -> {
                if (!params.only("name", "arguments") || !params.path("name").isString) return invalidParams(id)
                val operation = tools.keys.singleOrNull { it.name == params.path("name").asString("") }
                    ?: return invalidParams(id)
                if (operation !in request.scopes) return error(id, JsonRpcError.INSUFFICIENT_SCOPE, "Insufficient scope")
                val args = params.path("arguments")
                val required = tools.getValue(operation)
                if (!args.isObject || args.properties().map { it.key }.toSet() != required ||
                    !args.properties().all { (name, value) -> validField(name, value) }
                ) return invalidParams(id)
                if (args.path("factSubjects").size() > 0 && Operation.QUERY_FACTS !in request.scopes) {
                    return error(id, JsonRpcError.INSUFFICIENT_SCOPE, "Insufficient scope")
                }
                toolResult(invoke(request, operation, args), request.scopes)
            }
            else -> return error(id, JsonRpcError.METHOD_NOT_FOUND, "Unknown method")
        }
        return json.writeValueAsBytes(mapOf("jsonrpc" to "2.0", "id" to id, "result" to result))
    }

    private fun validField(name: String, value: JsonNode): Boolean = when (name) {
        "expectedRevision" -> value.isIntegralNumber && value.canConvertToInt() && value.asInt() > 0
        "subjects", "factSubjects" -> value.isArray && value.size() <= MotionAuthoringLimits.MAX_SUBJECTS_PER_QUERY &&
            value.all { it.isString && it.asString().length <= MotionAuthoringLimits.MAX_SUBJECT_KEY_LENGTH } &&
            value.values().map { it.asString() }.toSet().size == value.size()
        "scriptJson" -> value.isString && value.asString().encodeToByteArray().size <= MotionLimits.MAX_SCRIPT_BYTES
        else -> value.isString && value.asString().length <= 64
    }

    private fun invoke(request: AuthorizedRequest, operation: Operation, args: JsonNode): MotionAuthoringResult<*> {
        val actor = request.actor
        fun text(name: String) = args.path(name).asString()
        fun subjects(name: String): Set<String> = args.path(name).values().map { it.asString() }.toSet()
        return when (operation) {
            Operation.CAPABILITIES -> service.capabilities(actor)
            Operation.QUERY_FACTS -> service.queryFacts(actor, MotionAuthoringFactQuery(subjects("subjects"), text("locale")))
            Operation.CREATE_DRAFT -> service.createDraft(
                actor, MotionAuthoringCreateDraftRequest(
                    text("topicRef"), text("scriptJson"), subjects("factSubjects"), text("idempotencyKey"),
                ),
            )
            Operation.VALIDATE_DRAFT -> service.validateDraft(
                actor, MotionAuthoringValidateRequest(text("scriptJson"), subjects("factSubjects"), text("locale")),
            )
            Operation.REVISE_DRAFT -> service.reviseDraft(
                actor, MotionAuthoringReviseDraftRequest(
                    draftId = text("draftId"),
                    expectedRevision = args.path("expectedRevision").asInt(),
                    expectedScriptHash = text("expectedScriptHash"),
                    operations = listOf(MotionAuthoringRevisionOp.ReplaceScript(text("scriptJson"))),
                    factSubjects = subjects("factSubjects"),
                ),
            )
            Operation.GET_STATUS -> service.getDraftStatus(actor, text("draftId"))
        }
    }

    private fun toolResult(result: MotionAuthoringResult<*>, scopes: Set<Operation>): Map<String, Any> {
        val output = when (result) {
            is MotionAuthoringResult.Denied -> mapOf("code" to result.failure.code.name)
            is MotionAuthoringResult.Success -> when (val value = result.value) {
                is MotionAuthoringCapabilities -> value.copy(allowedOperations = value.allowedOperations.intersect(scopes))
                is MotionAuthoringFactQueryResponse -> mapOf(
                    "snapshot" to json.readTree(MotionFactValidator.canonicalJson(value.snapshot)),
                    "snapshotHash" to value.snapshotHash, "attributions" to value.attributions, "excluded" to value.excluded,
                )
                is MotionAuthoringValidationResponse -> mapOf(
                    "valid" to value.valid, "canonicalHash" to value.canonicalHash,
                    "errorCodes" to value.errors.map { it.code.name }.distinct(),
                    "doctorStatus" to value.doctorReport.status, "factSnapshotHash" to value.factSnapshotHash,
                )
                is MotionAuthoringDraftRevision -> mapOf(
                    "draftId" to value.draftId, "revision" to value.revision, "scriptHash" to value.scriptHash,
                    "approvalState" to value.approvalState, "doctorStatus" to value.doctorReport.status,
                    "renderAllowed" to value.renderAllowed, "publishAllowed" to value.publishAllowed,
                )
                is MotionAuthoringDraftStatus -> value
                else -> throw IllegalStateException("Unsupported authoring response")
            }
        }
        return mapOf(
            "content" to listOf(mapOf("type" to "text", "text" to json.writeValueAsString(output))),
            "structuredContent" to output, "isError" to (result is MotionAuthoringResult.Denied),
        )
    }

    private fun JsonNode.only(vararg names: String) = isObject && properties().all { it.key in names }
    private fun JsonNode.emptyParams() = isMissingNode || (isObject && size() == 0)
    private fun invalidParams(id: JsonNode) = error(id, JsonRpcError.INVALID_PARAMS, "Invalid parameters")
    private fun error(id: JsonNode?, code: Int, message: String) = json.writeValueAsBytes(
        mapOf("jsonrpc" to "2.0", "id" to id, "error" to mapOf("code" to code, "message" to message)),
    )
}
