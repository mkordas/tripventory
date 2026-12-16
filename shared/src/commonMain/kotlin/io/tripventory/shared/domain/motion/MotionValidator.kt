package io.tripventory.shared.domain.motion

/** Semantic rules over an already structurally valid [MotionScript]; collects every problem (bounded). */
object MotionValidator {
    /**
     * @param knownFactIds when non-null, every fact reference must be in it (resolver-approved snapshot ids);
     * null skips the membership check (shape checks still apply).
     */
    fun validate(script: MotionScript, knownFactIds: Set<String>? = null): List<MotionError> {
        val errors = ArrayList<MotionError>()
        fun err(path: String, code: MotionErrorCode, detail: String = "") {
            if (errors.size < MotionLimits.MAX_ERRORS) errors += MotionError(path, code, detail)
        }

        if (script.schemaVersion !in MotionSchemaRegistry.supportedVersions) {
            err("$.schemaVersion", MotionErrorCode.UNSUPPORTED_VERSION, "${script.schemaVersion}")
            return errors // nothing else can be interpreted safely
        }
        if (script.fps != MotionLimits.FPS) err("$.fps", MotionErrorCode.UNSUPPORTED_FPS, "${script.fps}")
        if (script.locale !in MotionLimits.locales) err("$.locale", MotionErrorCode.UNSUPPORTED_LOCALE, script.locale)
        if (script.seed !in 0..MotionLimits.MAX_SEED) err("$.seed", MotionErrorCode.OUT_OF_RANGE, "0..${MotionLimits.MAX_SEED}")
        validateContext(script.purpose, script.context, ::err)
        validatePrivacy(script.purpose, script.privacy, ::err)

        if (script.scenes.isEmpty() || script.scenes.size > MotionLimits.MAX_SCENES) {
            err("$.scenes", MotionErrorCode.TOO_MANY, "1..${MotionLimits.MAX_SCENES} scenes")
        }
        val ids = HashSet<String>()
        script.scenes.take(MotionLimits.MAX_SCENES).forEachIndexed { i, scene ->
            validateScene(script, scene, i, script.scenes.getOrNull(i - 1), ids, knownFactIds, ::err)
        }

        if (errors.none { it.path.startsWith("$.scenes") }) {
            val total = MotionTimelineCompiler.totalFrames(script.scenes)
            if (total !in MotionLimits.MIN_TOTAL_FRAMES..MotionLimits.MAX_TOTAL_FRAMES) {
                err("$.scenes", MotionErrorCode.OUT_OF_RANGE, "total $total frames, allowed ${MotionLimits.MIN_TOTAL_FRAMES}..${MotionLimits.MAX_TOTAL_FRAMES}")
            }
        }
        return errors
    }

    internal fun validateContext(purpose: MotionPurpose, c: StoryContext, err: (String, MotionErrorCode, String) -> Unit) {
        val kind = c.kind
        if (kind.personal != (purpose == MotionPurpose.PERSONAL_PRIVATE)) {
            err("$.context.kind", MotionErrorCode.INVALID_CONTEXT, "$kind does not fit purpose $purpose")
        }
        if (kind.needsYear) {
            if (c.year == null || c.year !in 1900..2100) err("$.context.year", MotionErrorCode.INVALID_CONTEXT, "year 1900..2100 required")
        } else if (c.year != null) err("$.context.year", MotionErrorCode.INVALID_CONTEXT, "not allowed for $kind")
        if (kind.needsRef) {
            if (c.ref == null || !MotionLimits.refPattern.matches(c.ref)) err("$.context.ref", MotionErrorCode.INVALID_CONTEXT, "opaque id required")
        } else if (c.ref != null) err("$.context.ref", MotionErrorCode.INVALID_CONTEXT, "not allowed for $kind")
    }

    internal fun validatePrivacy(
        purpose: MotionPurpose,
        p: MotionPrivacyPolicy,
        err: (String, MotionErrorCode, String) -> Unit,
        identifierError: String = "identifiers are never allowed in v1",
    ) {
        if (p.showIdentifiers) err("$.privacy.showIdentifiers", MotionErrorCode.PRIVACY_VIOLATION, identifierError)
        when (purpose) {
            MotionPurpose.EDITORIAL_PUBLIC -> {
                if (p.preset != MotionPrivacyPreset.AGGREGATE) err("$.privacy.preset", MotionErrorCode.PRIVACY_VIOLATION, "editorial uses AGGREGATE")
                if (p.showDates) err("$.privacy.showDates", MotionErrorCode.PRIVACY_VIOLATION, "no personal dates in editorial")
            }
            MotionPurpose.PERSONAL_PRIVATE -> if (p.preset == MotionPrivacyPreset.AGGREGATE) {
                if (p.showNames) err("$.privacy.showNames", MotionErrorCode.PRIVACY_VIOLATION, "names need PRIVATE_PREVIEW")
                if (p.showDates) err("$.privacy.showDates", MotionErrorCode.PRIVACY_VIOLATION, "dates need PRIVATE_PREVIEW")
            }
        }
    }

    private fun validateScene(
        script: MotionScript,
        scene: MotionScene,
        index: Int,
        previous: MotionScene?,
        ids: MutableSet<String>,
        known: Set<String>?,
        err: (String, MotionErrorCode, String) -> Unit,
    ) {
        val base = "$.scenes[$index]"
        val spec = MotionSchemaRegistry.specFor(script.schemaVersion, scene)
        if (!MotionLimits.sceneIdPattern.matches(scene.id)) err("$base.id", MotionErrorCode.INVALID_ID, "must match ${MotionLimits.sceneIdPattern.pattern}")
        else if (!ids.add(scene.id)) err("$base.id", MotionErrorCode.DUPLICATE_ID, scene.id)

        val minF = spec?.minFrames ?: MotionLimits.MIN_SCENE_FRAMES
        val maxF = spec?.maxFrames ?: MotionLimits.MAX_SCENE_FRAMES
        if (scene.frames !in minF..maxF) err("$base.frames", MotionErrorCode.OUT_OF_RANGE, "$minF..$maxF")

        when (scene.transition) {
            MotionTransition.CUT -> if (scene.transitionFrames != 0) err("$base.transitionFrames", MotionErrorCode.INVALID_TRANSITION, "CUT needs 0")
            MotionTransition.FADE -> {
                val cap = minOf(MotionLimits.MAX_TRANSITION_FRAMES, scene.frames / 2, (previous?.frames ?: 0) / 2)
                if (previous == null) err("$base.transition", MotionErrorCode.INVALID_TRANSITION, "first scene cannot fade in")
                else if (scene.transitionFrames !in 1..cap) err("$base.transitionFrames", MotionErrorCode.INVALID_TRANSITION, "1..$cap")
            }
        }

        scene.headlineKeyOrNull?.let { key ->
            if (!MotionLimits.headlineKeyPattern.matches(key)) err("$base.headlineKey", MotionErrorCode.INVALID_HEADLINE_KEY, "locale key motion.* required")
        }
        if (scene is MotionScene.CollectionReveal && scene.particles !in 0..MotionLimits.MAX_PARTICLES) {
            err("$base.particles", MotionErrorCode.OUT_OF_RANGE, "0..${MotionLimits.MAX_PARTICLES}")
        }
        if (scene is MotionScene.Comparison) {
            if (!MotionLimits.headlineKeyPattern.matches(scene.methodKey)) {
                err("$base.methodKey", MotionErrorCode.INVALID_HEADLINE_KEY, "locale key motion.* required")
            }
            fun route(startField: String, durationField: String, start: Int, duration: Int) {
                if (start !in 0 until scene.frames) {
                    err("$base.$startField", MotionErrorCode.OUT_OF_RANGE, "start 0..${scene.frames - 1}")
                    return
                }
                val remaining = scene.frames - start
                if (duration < 0 || duration > remaining) {
                    err("$base.$durationField", MotionErrorCode.OUT_OF_RANGE, "duration 0..$remaining")
                }
            }
            route("leftStart", "leftDuration", scene.leftStart, scene.leftDuration)
            route("rightStart", "rightDuration", scene.rightStart, scene.rightDuration)
        }
        if (scene is MotionScene.FlagGrid) {
            scene.creditKey?.let { key ->
                if (!MotionLimits.headlineKeyPattern.matches(key)) {
                    err("$base.creditKey", MotionErrorCode.INVALID_HEADLINE_KEY, "locale key motion.* required")
                }
            }
        }

        val refs = scene.factRefList
        if (spec != null && refs.size !in spec.minFacts..spec.maxFacts) {
            val code = if (refs.size < spec.minFacts) MotionErrorCode.TOO_FEW else MotionErrorCode.TOO_MANY
            err("$base.factRefs", code, "${spec.minFacts}..${spec.maxFacts} refs")
        }
        val seen = HashSet<String>()
        refs.take(MotionLimits.MAX_FACT_REFS_PER_SCENE).forEachIndexed { r, ref ->
            val p = "$base.factRefs[$r]"
            when {
                !MotionLimits.refPattern.matches(ref) -> err(p, MotionErrorCode.UNSAFE_REFERENCE, "opaque id expected")
                !seen.add(ref) -> err(p, MotionErrorCode.DUPLICATE_REF, ref)
                known != null && ref !in known -> err(p, MotionErrorCode.UNKNOWN_FACT_REF, ref)
            }
        }
    }
}
