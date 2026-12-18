@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package io.tripventory.shared.domain.motion

import io.tripventory.shared.domain.motion.MotionCompositionLimits as Limits
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Machine-readable draft capabilities and JSON Schema generated from the same serializers as the decoder. */
object MotionAuthoringPack {
    private val schemaId = "urn:tripventory:motion:${Limits.CAPABILITY_VERSION}"
    private val authoringSerializer = MotionComposition.serializer()

    fun schemaJson(): String = MotionCanonical.render(CompositionSchema().generate(authoringSerializer.descriptor, schemaId))

    fun capabilitiesJson(): String = MotionCanonical.render(buildJsonObject {
        put("schemaId", schemaId)
        put("schemaVersion", Limits.SCHEMA_VERSION)
        put("capabilityVersion", Limits.CAPABILITY_VERSION)
        put("renderCapabilityVersion", kotlinx.serialization.json.JsonNull)
        put("fps", MotionOutputProfile.NATIVE_FPS)
        put("formats", strings(MotionFormat.entries.map { it.name }))
        put("locales", strings(MotionLimits.locales.sorted()))
        put("nodes", tags(MotionNodeContent.serializer().descriptor))
        put("spans", tags(MotionTextSpan.serializer().descriptor))
        put("geometries", tags(MotionGeometry.serializer().descriptor))
        put("pathCommands", tags(MotionPathCommand.serializer().descriptor))
        put("trackValues", tags(MotionTrackValue.serializer().descriptor))
        put("trackProperties", strings(MotionTrackProperty.entries.map { it.name }))
        put("transitions", strings(MotionTransition.entries.map { it.name }))
        put("easing", strings(MotionEasing.entries.map { it.name }))
        put("limits", buildJsonObject {
            put("scriptBytes", MotionLimits.MAX_SCRIPT_BYTES)
            put("jsonDepth", MotionLimits.MAX_JSON_DEPTH)
            put("scenes", MotionLimits.MAX_SCENES)
            put("minFrames", MotionOutputProfile.NATIVE_MIN_FRAMES)
            put("maxFrames", MotionOutputProfile.NATIVE_MAX_FRAMES)
            put("nodesPerScene", Limits.MAX_NODES_PER_SCENE)
            put("groupDepth", Limits.MAX_GROUP_DEPTH)
            put("tracksPerScene", Limits.MAX_TRACKS_PER_SCENE)
            put("keyframesPerTrack", Limits.MAX_KEYFRAMES_PER_TRACK)
            put("spansPerText", Limits.MAX_SPANS_PER_TEXT)
            put("literalCharsPerSpan", Limits.MAX_LITERAL_CHARS_PER_SPAN)
            put("geometryItemsPerShape", Limits.MAX_GEOMETRY_PER_SHAPE)
            put("claims", Limits.MAX_CLAIMS)
            put("nodes", Limits.MAX_NODES)
            put("keyframes", Limits.MAX_KEYFRAMES)
            put("geometryUnits", Limits.MAX_GEOMETRY)
            put("spans", Limits.MAX_SPANS)
            put("literalChars", Limits.MAX_LITERAL_CHARS)
            put("uniqueAssets", Limits.MAX_ASSETS)
            put("factSlots", Limits.MAX_FACT_SLOTS)
            put("countriesPerMap", Limits.MAX_COUNTRIES_PER_MAP)
            put("routesPerMap", Limits.MAX_ROUTES_PER_MAP)
            put("weightedDrawOperations", Limits.MAX_DRAW_OPERATIONS)
        })
    })

    private fun tags(descriptor: SerialDescriptor): JsonArray =
        strings(descriptor.getElementDescriptor(1).elementDescriptors.map { it.serialName }.sorted().toList())
}

private class CompositionSchema {
    private val definitions = linkedMapOf<String, JsonObject>()

    fun generate(root: SerialDescriptor, id: String): JsonObject {
        val rootRef = schema(root)
        return buildJsonObject {
            put("\$schema", "https://json-schema.org/draft/2020-12/schema")
            put("\$id", id)
            put("\$ref", rootRef.getValue("\$ref"))
            put("\$defs", JsonObject(definitions))
        }
    }

    private fun schema(descriptor: SerialDescriptor): JsonObject {
        val concrete = when (descriptor.kind) {
            StructureKind.CLASS, StructureKind.OBJECT, PolymorphicKind.SEALED -> reference(descriptor)
            StructureKind.LIST -> buildJsonObject {
                put("type", "array")
                put("items", schema(descriptor.getElementDescriptor(0)))
            }
            SerialKind.ENUM -> buildJsonObject {
                put("enum", strings((0 until descriptor.elementsCount).map(descriptor::getElementName)))
            }
            PrimitiveKind.STRING -> type("string")
            PrimitiveKind.BOOLEAN -> type("boolean")
            PrimitiveKind.INT -> integer(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
            PrimitiveKind.LONG -> type("integer")
            else -> error("Unsupported schema descriptor ${descriptor.serialName}")
        }
        if (!descriptor.isNullable) return concrete
        return buildJsonObject { put("anyOf", JsonArray(listOf(concrete, type("null")))) }
    }

    private fun reference(descriptor: SerialDescriptor, tag: String? = null): JsonObject {
        val name = descriptor.serialName.removeSuffix("?")
        if (name !in definitions) {
            definitions[name] = if (descriptor.kind == PolymorphicKind.SEALED) {
                val choices = descriptor.getElementDescriptor(1).elementDescriptors.map { reference(it, it.serialName) }.toList()
                buildJsonObject { put("oneOf", JsonArray(choices)) }
            } else objectSchema(descriptor, tag)
        }
        return buildJsonObject { put("\$ref", "#/\$defs/$name") }
    }

    private fun objectSchema(descriptor: SerialDescriptor, tag: String?): JsonObject {
        val required = mutableListOf<String>()
        val properties = buildJsonObject {
            if (tag != null) {
                put("type", constant(JsonPrimitive(tag)))
                required += "type"
            }
            for (i in 0 until descriptor.elementsCount) {
                val field = descriptor.getElementName(i)
                if (!descriptor.isElementOptional(i)) required += field
                val fieldSchema = schema(descriptor.getElementDescriptor(i))
                put(field, JsonObject(fieldSchema + constraints(descriptor.serialName.removeSuffix("?").substringAfterLast('.'), field)))
            }
        }
        return buildJsonObject {
            put("type", "object")
            put("required", strings(required))
            put("properties", properties)
            put("additionalProperties", false)
        }
    }

    private fun constraints(owner: String, field: String): JsonObject = buildJsonObject {
        when ("$owner.$field") {
            "MotionComposition.schemaVersion" -> put("const", Limits.SCHEMA_VERSION)
            "MotionComposition.capabilityVersion" -> put("const", Limits.CAPABILITY_VERSION)
            "MotionComposition.fps" -> put("const", MotionOutputProfile.NATIVE_FPS)
            "MotionComposition.revision" -> put("minimum", 1)
            "MotionComposition.seed" -> {
                put("minimum", 0)
                put("maximum", MotionLimits.MAX_SEED)
            }
            "MotionComposition.locale" -> put("enum", strings(MotionLimits.locales.sorted()))
            "MotionComposition.scenes" -> itemCount(1, MotionLimits.MAX_SCENES)
            "MotionComposition.claimRefs" -> itemCount(0, Limits.MAX_CLAIMS)
            "MotionCompositionScene.frames" -> {
                put("minimum", Limits.MIN_SCENE_FRAMES)
                put("maximum", Limits.MAX_SCENE_FRAMES)
            }
            "MotionCompositionScene.nodes" -> itemCount(1, Limits.MAX_NODES_PER_SCENE)
            "MotionCompositionScene.tracks" -> itemCount(0, Limits.MAX_TRACKS_PER_SCENE)
            "MotionCompositionScene.id", "MotionNode.id", "MotionTrack.nodeId" ->
                put("pattern", "^" + MotionLimits.sceneIdPattern.pattern + "$")
            "MotionTrack.keyframes" -> itemCount(1, Limits.MAX_KEYFRAMES_PER_TRACK)
            "MotionPrivacyPolicy.showIdentifiers" -> put("const", false)
            "TEXT.spans" -> itemCount(1, Limits.MAX_SPANS_PER_TEXT)
            "EDITORIAL.text" -> {
                put("minLength", 1)
                put("maxLength", Limits.MAX_LITERAL_CHARS_PER_SPAN)
            }
            "MotionRankedRoute.originLabel", "MotionRankedRoute.destinationLabel",
            "STAT_CARD.label", "STAT_CARD.unit", "STAT_CARD.method", "FLAG_LABEL.label", "MotionCounterValue.unit",
            -> {
                put("minLength", 1)
                put("maxLength", Limits.MAX_LITERAL_CHARS_PER_SPAN)
            }
            "KEY.key" -> put("pattern", "^" + MotionFactLimits.keyPattern.pattern + "$")
            "FACT.factId", "PROGRESS.factId" -> put("pattern", "^" + MotionFactLimits.idPattern.pattern + "$")
            "ASSET.assetId", "FLAG_LABEL.assetId" -> put("pattern", "^" + MotionLimits.refPattern.pattern + "$")
            "COMPARISON.equalityKey" -> put("pattern", "^" + MotionFactLimits.keyPattern.pattern + "$")
            "MAP_BACKGROUND.countries", "RANKED_ROUTE_MAP.countries" -> {
                itemCount(1, Limits.MAX_COUNTRIES_PER_MAP)
                put("items", buildJsonObject {
                    put("type", "string")
                    put("pattern", "^" + MotionLimits.refPattern.pattern + "$")
                })
            }
            "RANKED_ROUTE_MAP.routes" -> itemCount(1, Limits.MAX_ROUTES_PER_MAP)
            "MotionRankedRoute.id", "MotionRankedRoute.tieGroup" -> put("pattern", "^" + MotionLimits.refPattern.pattern + "$")
            "RANK_BADGE.rank", "MotionRankedRoute.rank" -> {
                put("minimum", 1)
                put("maximum", 999)
            }
            "STAT_CARD.value", "MotionCounterValue.amount" -> {
                put("minimum", 0)
                put("maximum", 1_000_000)
            }
            "MotionRankedRoute.distanceKm" -> {
                put("minimum", 1)
                put("maximum", 1_000_000)
            }
            "MotionGeoCoordinate.latitudeMicroDegrees" -> {
                put("minimum", -90_000_000)
                put("maximum", 90_000_000)
            }
            "MotionGeoCoordinate.longitudeMicroDegrees" -> {
                put("minimum", -180_000_000)
                put("maximum", 180_000_000)
            }
            "PATH.commands" -> itemCount(1, Limits.MAX_GEOMETRY_PER_SHAPE)
            "POLYGON.points" -> itemCount(3, Limits.MAX_GEOMETRY_PER_SHAPE)
        }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.itemCount(min: Int, max: Int) {
        put("minItems", min)
        put("maxItems", max)
    }
}

private fun strings(values: List<String>): JsonArray = JsonArray(values.map(::JsonPrimitive))
private fun type(name: String): JsonObject = buildJsonObject { put("type", name) }
private fun constant(value: JsonElement): JsonObject = buildJsonObject { put("const", value) }
private fun integer(min: Long, max: Long): JsonObject = buildJsonObject {
    put("type", "integer")
    put("minimum", min)
    put("maximum", max)
}
