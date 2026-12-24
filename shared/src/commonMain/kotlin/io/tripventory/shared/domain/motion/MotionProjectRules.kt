package io.tripventory.shared.domain.motion

/** What a stored project needs to know about a script, whichever schema version it uses. */
class MotionProjectScript internal constructor(
    val schemaVersion: Int,
    val format: MotionFormat,
    val locale: String,
    /** Null for a lifetime story. */
    val year: Int?,
    val canonicalJson: String,
    val hash: String,
)

sealed interface MotionProjectScriptResult {
    class Valid internal constructor(val script: MotionProjectScript) : MotionProjectScriptResult
    data class Invalid(val errors: List<MotionError>) : MotionProjectScriptResult
}

/**
 * Rules for a script saved in a personal project (TV-513), on top of [MotionScriptDecoder].
 *
 * The decoder already refuses literal text in personal scripts. It still accepts figures, ranks, countries and
 * coordinates typed straight into a v2 scene. In a personal film these would look like the owner's verified history,
 * so here every figure has to be a reference to an approved fact. No asset is approved for personal projects yet.
 */
object MotionProjectRules {
    /** Longer than any catalogue key; keeps a key from carrying a sentence. */
    const val MAX_KEY_CHARS = 96

    /** [snapshot] is the approved facts. Without it only the rules that do not depend on facts are checked. */
    fun check(text: String, snapshot: MotionFactSnapshot? = null): MotionProjectScriptResult {
        val kinds = snapshot?.facts?.filter { it.value != MotionFactValue.Unknown }?.associate { it.id to it.kind }
        val errors = ArrayList<MotionError>()
        fun err(path: String, code: MotionErrorCode, detail: String) {
            if (errors.size < MotionLimits.MAX_ERRORS) errors += MotionError(path, code, detail)
        }
        fun shared(purpose: MotionPurpose, context: StoryContext, locale: String, privacy: MotionPrivacyPolicy) {
            if (purpose != MotionPurpose.PERSONAL_PRIVATE) {
                err("$.purpose", MotionErrorCode.INVALID_CONTEXT, "personal projects only")
            } else if (context.kind != StoryContextKind.LIFETIME && context.kind != StoryContextKind.YEAR) {
                err("$.context.kind", MotionErrorCode.INVALID_CONTEXT, "LIFETIME or YEAR required")
            }
            if (snapshot == null) return
            if (locale != snapshot.locale) err("$.locale", MotionErrorCode.INVALID_CONTEXT, "approved facts use another locale")
            if (privacy != snapshot.privacy) err("$.privacy", MotionErrorCode.PRIVACY_VIOLATION, "approved facts use another policy")
        }

        val script = when (val decoded = MotionScriptDecoder.decodeVersioned(text, kinds?.keys, MotionCompositionBindings(facts = kinds))) {
            is MotionDocumentResult.Failure -> return MotionProjectScriptResult.Invalid(decoded.errors)
            is MotionDocumentResult.Legacy -> with(decoded.result.script) {
                shared(purpose, context, locale, privacy)
                scenes.forEachIndexed { i, scene ->
                    val keys = listOfNotNull(
                        scene.headlineKeyOrNull,
                        (scene as? MotionScene.Comparison)?.methodKey,
                        (scene as? MotionScene.FlagGrid)?.creditKey,
                    )
                    if (keys.any { it.length > MAX_KEY_CHARS }) err("$.scenes[$i]", MotionErrorCode.INVALID_HEADLINE_KEY, "key too long")
                }
                MotionProjectScript(schemaVersion, format, locale, context.year, decoded.result.canonicalJson, decoded.result.hash)
            }
            is MotionDocumentResult.Composition -> with(decoded.script) {
                shared(purpose, context, locale, privacy)
                scenes.forEachIndexed { i, scene ->
                    scene.nodes.forEachIndexed { j, node -> checkNode(node.content, "$.scenes[$i].nodes[$j].content", ::err) }
                }
                MotionProjectScript(schemaVersion, format, locale, context.year, decoded.canonicalJson, decoded.hash)
            }
        }
        return if (errors.isEmpty()) MotionProjectScriptResult.Valid(script) else MotionProjectScriptResult.Invalid(errors)
    }

    /** No `else`: a new kind of content must be classified here before a personal project can store it. */
    private fun checkNode(content: MotionNodeContent, path: String, err: (String, MotionErrorCode, String) -> Unit) = when (content) {
        is MotionNodeContent.Counter, is MotionNodeContent.Comparison, is MotionNodeContent.RankBadge,
        is MotionNodeContent.StatCard, is MotionNodeContent.MapBackground, is MotionNodeContent.RankedRouteMap ->
            err(path, MotionErrorCode.PRIVACY_VIOLATION, "personal figures and places must come from approved facts")
        is MotionNodeContent.Asset, is MotionNodeContent.FlagLabel ->
            err(path, MotionErrorCode.UNKNOWN_ASSET_REF, "no asset is approved for personal projects")
        is MotionNodeContent.Text -> content.spans.forEachIndexed { i, span ->
            if (span is MotionTextSpan.Key && span.key.length > MAX_KEY_CHARS) {
                err("$path.spans[$i].key", MotionErrorCode.INVALID_HEADLINE_KEY, "key too long")
            }
        }
        is MotionNodeContent.Group, is MotionNodeContent.Shape, is MotionNodeContent.Progress -> Unit
    }
}

/** The one hash that pins an authorized revision. The server issues it; a device recomputes it before local export. */
object MotionProjectManifest {
    fun hash(
        projectId: String,
        revision: Int,
        scriptHash: String,
        approvedFactsHash: String,
        timeZonePolicy: String,
        rulesVersion: String,
        catalogueVersion: String,
        format: MotionFormat,
    ): String = Sha256.hex(
        listOf(
            "tripventory.motion.project", projectId, revision, scriptHash, approvedFactsHash,
            timeZonePolicy, rulesVersion, catalogueVersion, MotionOutputProfile.native(format).pinHash(),
        ).joinToString("|").encodeToByteArray(),
    )
}

/** Checks stored canonical text against the hash saved with it. */
object MotionTextHash {
    fun matches(text: String, hash: String): Boolean = Sha256.hex(text.encodeToByteArray()) == hash
}
