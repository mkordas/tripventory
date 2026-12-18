package io.tripventory.shared.domain.motion

import io.tripventory.shared.domain.motion.MotionCompositionLimits as Limits

internal class MotionCompositionValidator(
    private val script: MotionComposition,
    private val bindings: MotionCompositionBindings,
) {
    private val errors = mutableListOf<MotionError>()
    private var nodes = 0
    private var keyframes = 0
    private var geometry = 0
    private var spans = 0
    private var literalChars = 0
    private var factSlots = 0
    private var operations = 0L
    private val assets = hashSetOf<String>()
    private val placedScenes = mutableListOf<MotionPlacedCompositionScene>()
    private var lastEnd = 0

    fun validate(): List<MotionError> {
        if (script.capabilityVersion != Limits.CAPABILITY_VERSION) {
            error("$.capabilityVersion", MotionErrorCode.UNSUPPORTED_CAPABILITY, Limits.CAPABILITY_VERSION)
        }
        val profile = MotionOutputProfile.native(script.format)
        if (script.fps != profile.fps) error("$.fps", MotionErrorCode.UNSUPPORTED_FPS, "60 required")
        if (script.locale !in MotionLimits.locales) error("$.locale", MotionErrorCode.UNSUPPORTED_LOCALE)
        inRange(script.revision, 1..Int.MAX_VALUE, "$.revision")
        if (script.seed !in 0..MotionLimits.MAX_SEED) error("$.seed", MotionErrorCode.OUT_OF_RANGE)
        MotionValidator.validateContext(script.purpose, script.context, ::error)
        MotionValidator.validatePrivacy(script.purpose, script.privacy, ::error, "identifiers are prohibited")
        checkClaims()
        checkSize(script.scenes.size, 1, MotionLimits.MAX_SCENES, "$.scenes")
        val ids = hashSetOf<String>()
        var total = 0L
        var previousFrames: Int? = null
        script.scenes.take(MotionLimits.MAX_SCENES).forEachIndexed { index, scene ->
            val path = "$.scenes[$index]"
            id(scene.id, "$path.id", ids)
            inRange(scene.frames, Limits.MIN_SCENE_FRAMES..Limits.MAX_SCENE_FRAMES, "$path.frames")
            checkTransition(scene, previousFrames, path)
            previousFrames = scene.frames
            total += scene.frames.toLong() - scene.transitionFrames
            checkScene(scene, path)
        }
        if (total !in profile.minFrames.toLong()..profile.maxFrames.toLong()) {
            error("$.scenes", MotionErrorCode.OUT_OF_RANGE, "timeline requires ${profile.minFrames}..${profile.maxFrames} frames")
        }
        checkSize(nodes, 1, Limits.MAX_NODES, "$.scenes", "nodes")
        checkSize(keyframes, 0, Limits.MAX_KEYFRAMES, "$.scenes", "keyframes")
        checkSize(geometry, 0, Limits.MAX_GEOMETRY, "$.scenes", "geometry units")
        checkSize(spans, 0, Limits.MAX_SPANS, "$.scenes", "text spans")
        checkSize(literalChars, 0, Limits.MAX_LITERAL_CHARS, "$.scenes", "literal text units")
        checkSize(assets.size, 0, Limits.MAX_ASSETS, "$.scenes", "unique local assets")
        checkSize(factSlots, 0, Limits.MAX_FACT_SLOTS, "$.scenes", "fact slots")
        if (operations > Limits.MAX_DRAW_OPERATIONS) {
            error("$.scenes", MotionErrorCode.TOO_MANY, "max ${Limits.MAX_DRAW_OPERATIONS} weighted draw operations")
        }
        return errors
    }

    fun timeline(): MotionCompositionTimeline {
        check(errors.isEmpty() && placedScenes.size == script.scenes.size)
        return MotionCompositionTimeline(placedScenes.toList(), lastEnd)
    }

    private fun checkClaims() {
        checkSize(script.claimRefs.size, 0, Limits.MAX_CLAIMS, "$.claimRefs")
        if (script.purpose == MotionPurpose.PERSONAL_PRIVATE && script.claimRefs.isNotEmpty()) {
            error("$.claimRefs", MotionErrorCode.PRIVACY_VIOLATION, "claims require editorial purpose")
        }
        val ids = hashSetOf<String>()
        script.claimRefs.take(Limits.MAX_CLAIMS).forEachIndexed { i, claim ->
            val path = "$.claimRefs[$i]"
            when {
                !MotionLimits.refPattern.matches(claim) -> error(path, MotionErrorCode.UNSAFE_REFERENCE)
                !ids.add(claim) -> error(path, MotionErrorCode.DUPLICATE_REF)
                bindings.claimIds?.contains(claim) == false -> error(path, MotionErrorCode.UNKNOWN_CLAIM_REF)
            }
        }
    }

    private fun checkTransition(scene: MotionCompositionScene, previous: Int?, path: String) {
        val cap = if (scene.transition == MotionTransition.CUT) 0 else
            minOf(Limits.MAX_TRANSITION_FRAMES, scene.frames / 2, (previous ?: 0) / 2)
        val minimum = if (scene.transition == MotionTransition.CUT) 0 else 1
        if (scene.transitionFrames !in minimum..cap) {
            error("$path.transitionFrames", MotionErrorCode.INVALID_TRANSITION, "CUT uses 0; FADE requires 1..$cap and a preceding scene")
        }
    }

    private fun checkScene(scene: MotionCompositionScene, path: String) {
        val before = errors.size
        checkSize(scene.nodes.size, 1, Limits.MAX_NODES_PER_SCENE, "$path.nodes")
        checkSize(scene.tracks.size, 0, Limits.MAX_TRACKS_PER_SCENE, "$path.tracks")
        nodes += scene.nodes.size
        val ids = hashSetOf<String>()
        val byId = mutableMapOf<String, MotionNode>()
        scene.nodes.take(Limits.MAX_NODES_PER_SCENE).forEachIndexed { i, node ->
            val p = "$path.nodes[$i]"
            id(node.id, "$p.id", ids)
            byId[node.id] = node
            val end = node.endFrame ?: scene.frames
            if (node.startFrame !in 0 until end || end !in 1..scene.frames) {
                error(p, MotionErrorCode.INVALID_INTERVAL, "node needs a nonempty half-open interval within the scene")
            }
            inRange(node.z, -64..64, "$p.z")
            node.placement?.let {
                inRange(it.width, 1..1000, "$p.placement.width")
                inRange(it.height, 1..1000, "$p.placement.height")
                inRange(it.x, -1000..1000, "$p.placement.x")
                inRange(it.y, -1000..1000, "$p.placement.y")
            }
            val weight = checkContent(node.content, scene.frames, "$p.content")
            operations += weight * (end.toLong() - node.startFrame).coerceIn(0L, Limits.MAX_SCENE_FRAMES.toLong())
        }
        val trackIds = hashSetOf<Pair<String, MotionTrackProperty>>()
        scene.tracks.take(Limits.MAX_TRACKS_PER_SCENE).forEachIndexed { i, track ->
            checkTrack(track, byId[track.nodeId], scene.frames, "$path.tracks[$i]", trackIds)
        }
        if (errors.size == before && before < MotionLimits.MAX_ERRORS) {
            val placed = MotionCompositionLayout.resolve(scene, script.format, path, ::error)
            val paths = scene.nodes.mapIndexed { index, node -> node.id to "$path.nodes[$index].content" }.toMap()
            checkAnimationWindows(placed, 0, scene.frames, scene.frames, paths)
            val start = lastEnd - scene.transitionFrames
            lastEnd = start + scene.frames
            placedScenes += MotionPlacedCompositionScene(scene, start, lastEnd, placed, scene.tracks.groupBy { it.nodeId })
        }
    }

    private fun checkContent(content: MotionNodeContent, sceneFrames: Int, path: String): Int = when (content) {
        is MotionNodeContent.Group -> {
            inRange(content.padding, 0..450, "$path.padding")
            inRange(content.gap, 0..500, "$path.gap")
            val columns = if (content.flow == MotionFlow.GRID) 1..8 else 1..1
            inRange(content.columns, columns, "$path.columns")
            if (content.flow == MotionFlow.FREE && content.gap != 0) error("$path.gap", MotionErrorCode.INVALID_LAYOUT)
            1
        }
        is MotionNodeContent.Text -> {
            checkSize(content.spans.size, 1, Limits.MAX_SPANS_PER_TEXT, "$path.spans")
            spans += content.spans.size
            content.spans.take(Limits.MAX_SPANS_PER_TEXT).forEachIndexed { i, span ->
                val p = "$path.spans[$i]"
                when (span) {
                    is MotionTextSpan.Key -> if (!MotionFactLimits.keyPattern.matches(span.key)) {
                        error("$p.key", MotionErrorCode.INVALID_HEADLINE_KEY)
                    }
                    is MotionTextSpan.Fact -> checkFact(span.factId, span.kind, "$p.factId")
                    is MotionTextSpan.Editorial -> checkLiteral(span.text, "$p.text")
                }
            }
            content.spans.size + 1
        }
        is MotionNodeContent.Shape -> checkGeometry(content.geometry, "$path.geometry")
        is MotionNodeContent.Asset -> {
            assets += content.assetId
            when {
                !MotionLimits.refPattern.matches(content.assetId) -> error("$path.assetId", MotionErrorCode.UNSAFE_REFERENCE)
                bindings.assets[content.assetId] != content.kind -> error("$path.assetId", MotionErrorCode.UNKNOWN_ASSET_REF)
            }
            8
        }
        is MotionNodeContent.Progress -> {
            checkFact(content.factId, MotionFactKind.SET_PROGRESS, "$path.factId")
            4
        }
        is MotionNodeContent.MapBackground -> {
            checkCountries(content.countries, "$path.countries")
            16
        }
        is MotionNodeContent.RankedRouteMap -> {
            checkCountries(content.countries, "$path.countries")
            checkRoutes(content.routes, sceneFrames, "$path.routes")
            64
        }
        is MotionNodeContent.RankBadge -> {
            inRange(content.rank, 1..999, "$path.rank")
            3
        }
        is MotionNodeContent.StatCard -> {
            checkLiteral(content.label, "$path.label")
            content.unit?.let { checkLiteral(it, "$path.unit") }
            content.method?.let { checkLiteral(it, "$path.method") }
            inRange(content.value, 0..1_000_000, "$path.value")
            5
        }
        is MotionNodeContent.Counter -> {
            checkCounter(content.value, sceneFrames, "$path")
            4
        }
        is MotionNodeContent.Comparison -> {
            checkCounter(content.left, sceneFrames, "$path.left")
            checkCounter(content.right, sceneFrames, "$path.right")
            content.equalityKey?.let {
                if (!MotionFactLimits.keyPattern.matches(it)) error("$path.equalityKey", MotionErrorCode.INVALID_HEADLINE_KEY)
                if (content.left.amount != content.right.amount || content.left.unit != content.right.unit) {
                    error("$path.equalityKey", MotionErrorCode.OUT_OF_RANGE, "equality requires equal amounts and units")
                }
            }
            8
        }
        is MotionNodeContent.FlagLabel -> {
            assets += content.assetId
            when {
                !MotionLimits.refPattern.matches(content.assetId) -> error("$path.assetId", MotionErrorCode.UNSAFE_REFERENCE)
                bindings.assets[content.assetId] != MotionAssetKind.FLAG -> error("$path.assetId", MotionErrorCode.UNKNOWN_ASSET_REF)
            }
            checkLiteral(content.label, "$path.label")
            10
        }
    }

    private fun checkAnimationWindows(
        placed: List<MotionPlacedNode>,
        parentStart: Int,
        parentEnd: Int,
        sceneFrames: Int,
        paths: Map<String, String>,
    ) {
        for (item in placed) {
            val node = item.node
            val start = maxOf(parentStart, node.startFrame)
            val end = minOf(parentEnd, node.endFrame ?: sceneFrames)
            val path = paths.getValue(node.id)
            fun checkWindow(first: Int, duration: Int, field: String) {
                if (first < start || first.toLong() + duration >= end) {
                    error(field, MotionErrorCode.INVALID_INTERVAL, "animation must begin and finish while its node is visible")
                }
            }
            when (val value = node.content) {
                is MotionNodeContent.Counter -> checkWindow(value.value.startFrame, value.value.durationFrames, path)
                is MotionNodeContent.Comparison -> {
                    checkWindow(value.left.startFrame, value.left.durationFrames, "$path.left")
                    checkWindow(value.right.startFrame, value.right.durationFrames, "$path.right")
                }
                is MotionNodeContent.RankedRouteMap -> value.routes.forEachIndexed { index, route ->
                    // A zero-duration route may be complete before the map appears, or deliberately
                    // absent from this scene (startFrame == sceneFrames).
                    if (route.durationFrames > 0) {
                        checkWindow(route.startFrame, route.durationFrames, "$path.routes[$index]")
                    }
                }
                else -> Unit
            }
            checkAnimationWindows(item.children, start, end, sceneFrames, paths)
        }
    }

    private fun checkCountries(countries: List<String>, path: String) {
        checkSize(countries.size, 1, Limits.MAX_COUNTRIES_PER_MAP, path)
        countries.take(Limits.MAX_COUNTRIES_PER_MAP).forEachIndexed { index, key ->
            if (!MotionLimits.refPattern.matches(key)) error("$path[$index]", MotionErrorCode.UNSAFE_REFERENCE)
        }
    }

    private fun checkRoutes(routes: List<MotionRankedRoute>, sceneFrames: Int, path: String) {
        checkSize(routes.size, 1, Limits.MAX_ROUTES_PER_MAP, path)
        val ids = hashSetOf<String>()
        val ranks = hashSetOf<Int>()
        routes.take(Limits.MAX_ROUTES_PER_MAP).forEachIndexed { index, route ->
            val p = "$path[$index]"
            if (!MotionLimits.refPattern.matches(route.id) || !ids.add(route.id)) error("$p.id", MotionErrorCode.UNSAFE_REFERENCE)
            if (!ranks.add(route.rank)) error("$p.rank", MotionErrorCode.OUT_OF_RANGE, "ranks must be unique")
            inRange(route.rank, 1..999, "$p.rank")
            inRange(route.distanceKm, 1..1_000_000, "$p.distanceKm")
            checkLiteral(route.originLabel, "$p.originLabel")
            checkLiteral(route.destinationLabel, "$p.destinationLabel")
            checkCoordinate(route.origin, "$p.origin")
            checkCoordinate(route.destination, "$p.destination")
            inRange(route.startFrame, 0..sceneFrames, "$p.startFrame")
            inRange(route.durationFrames, 0..sceneFrames, "$p.durationFrames")
            if (route.startFrame + route.durationFrames > sceneFrames) {
                error(p, MotionErrorCode.INVALID_INTERVAL, "route does not fit the scene")
            }
            route.tieGroup?.let {
                if (!MotionLimits.refPattern.matches(it)) error("$p.tieGroup", MotionErrorCode.UNSAFE_REFERENCE)
            }
        }
        routes.groupBy { it.tieGroup }.forEach { (group, members) ->
            if (group != null) {
                if (members.size < 2) error("$path", MotionErrorCode.OUT_OF_RANGE, "a tie group needs two routes")
                if (members.map { it.distanceKm }.distinct().size != 1) {
                    error("$path", MotionErrorCode.OUT_OF_RANGE, "routes in a tie group must share one distance")
                }
            }
        }
    }

    private fun checkCoordinate(coordinate: MotionGeoCoordinate, path: String) {
        inRange(coordinate.latitudeMicroDegrees, -90_000_000..90_000_000, "$path.latitudeMicroDegrees")
        inRange(coordinate.longitudeMicroDegrees, -180_000_000..180_000_000, "$path.longitudeMicroDegrees")
    }

    private fun checkCounter(value: MotionCounterValue, sceneFrames: Int, path: String) {
        inRange(value.amount, 0..1_000_000, "$path.amount")
        inRange(value.startFrame, 0 until sceneFrames, "$path.startFrame")
        inRange(value.durationFrames, 1..sceneFrames, "$path.durationFrames")
        if (value.startFrame + value.durationFrames > sceneFrames) {
            error(path, MotionErrorCode.INVALID_INTERVAL, "counter does not fit the scene")
        }
        value.unit?.let { checkLiteral(it, "$path.unit") }
    }

    private fun checkLiteral(text: String, path: String) {
        literalChars += text.length
        when {
            script.purpose != MotionPurpose.EDITORIAL_PUBLIC -> error(path, MotionErrorCode.PRIVACY_VIOLATION, "literal text requires editorial purpose")
            text.isBlank() || text.length > Limits.MAX_LITERAL_CHARS_PER_SPAN -> error(path, MotionErrorCode.OUT_OF_RANGE)
            !isPlainText(text) -> error(path, MotionErrorCode.UNSAFE_REFERENCE, "plain Unicode text expected")
        }
    }

    private fun isPlainText(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val char = text[index++]
            if (char.isHighSurrogate()) {
                if (index == text.length || !text[index++].isLowSurrogate()) return false
            } else if (char.isLowSurrogate() || char.isISOControl() || char == '<' || char == '>') return false
        }
        return true
    }

    private fun checkFact(id: String, kind: MotionFactKind, path: String) {
        factSlots++
        when {
            !MotionFactLimits.idPattern.matches(id) -> error(path, MotionErrorCode.UNSAFE_REFERENCE, "derived fact id expected")
            bindings.facts != null && id !in bindings.facts -> error(path, MotionErrorCode.UNKNOWN_FACT_REF)
            bindings.facts != null && bindings.facts[id] != kind -> error(path, MotionErrorCode.INCOMPATIBLE_FACT_KIND)
        }
    }

    private fun checkGeometry(shape: MotionGeometry, path: String): Int {
        fun point(point: MotionPoint, p: String) {
            inRange(point.x, 0..1000, "$p.x")
            inRange(point.y, 0..1000, "$p.y")
        }
        val units = when (shape) {
            is MotionGeometry.Rect -> {
                inRange(shape.radius, 0..500, "$path.radius")
                1
            }
            MotionGeometry.Ellipse -> 1
            is MotionGeometry.Line -> {
                point(shape.from, "$path.from")
                point(shape.to, "$path.to")
                2
            }
            is MotionGeometry.Polygon -> {
                checkSize(shape.points.size, 3, Limits.MAX_GEOMETRY_PER_SHAPE, "$path.points")
                shape.points.take(Limits.MAX_GEOMETRY_PER_SHAPE).forEachIndexed { i, p -> point(p, "$path.points[$i]") }
                shape.points.size
            }
            is MotionGeometry.Path -> {
                point(shape.start, "$path.start")
                checkSize(shape.commands.size, 1, Limits.MAX_GEOMETRY_PER_SHAPE, "$path.commands")
                var cost = 1
                shape.commands.take(Limits.MAX_GEOMETRY_PER_SHAPE).forEachIndexed { i, c ->
                    val p = "$path.commands[$i]"
                    when (c) {
                        is MotionPathCommand.LineTo -> {
                            point(c.to, "$p.to")
                            cost++
                        }
                        is MotionPathCommand.QuadTo -> {
                            point(c.control, "$p.control")
                            point(c.to, "$p.to")
                            cost += 2
                        }
                    }
                }
                cost
            }
        }
        geometry += units
        return units
    }

    private fun checkTrack(
        track: MotionTrack,
        node: MotionNode?,
        frames: Int,
        path: String,
        ids: MutableSet<Pair<String, MotionTrackProperty>>,
    ) {
        if (node == null) error("$path.nodeId", MotionErrorCode.MISSING_NODE)
        else if (!track.property.accepts(node.content)) error("$path.property", MotionErrorCode.INVALID_TRACK)
        if (!ids.add(track.nodeId to track.property)) error("$path.property", MotionErrorCode.DUPLICATE_TRACK)
        checkSize(track.keyframes.size, 1, Limits.MAX_KEYFRAMES_PER_TRACK, "$path.keyframes")
        keyframes += track.keyframes.size
        var previous: Int? = null
        track.keyframes.take(Limits.MAX_KEYFRAMES_PER_TRACK).forEachIndexed { i, key ->
            val p = "$path.keyframes[$i]"
            if (key.frame !in (node?.startFrame ?: 0) until (node?.endFrame ?: frames) ||
                previous?.let { key.frame <= it } == true
            ) error("$p.frame", MotionErrorCode.INVALID_TRACK, "strictly increasing frames inside node interval required")
            if (!track.property.accepts(key.value)) error("$p.value", MotionErrorCode.INVALID_TRACK, "value type or range does not fit property")
            previous = key.frame
        }
    }

    private fun id(value: String, path: String, ids: MutableSet<String>) {
        if (!MotionLimits.sceneIdPattern.matches(value)) error(path, MotionErrorCode.INVALID_ID)
        else if (!ids.add(value)) error(path, MotionErrorCode.DUPLICATE_ID)
    }

    private fun inRange(value: Int, range: IntRange, path: String) {
        if (value !in range) error(path, MotionErrorCode.OUT_OF_RANGE, range.toString())
    }

    private fun checkSize(size: Int, min: Int, max: Int, path: String, unit: String = "items") {
        if (size < min) error(path, MotionErrorCode.TOO_FEW, "min $min $unit")
        if (size > max) error(path, MotionErrorCode.TOO_MANY, "max $max $unit")
    }

    private fun error(path: String, code: MotionErrorCode, detail: String = "") {
        if (errors.size < MotionLimits.MAX_ERRORS) errors += MotionError(path, code, detail)
    }
}
