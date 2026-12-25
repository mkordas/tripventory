@file:OptIn(ExperimentalSerializationApi::class)

package io.tripventory.shared.domain.motion

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames

/** Redact untrusted JSON property names and decoder details before returning an error to an API caller. */
object MotionErrorPaths {
    fun redactComposition(error: MotionError): MotionError = redact(error, compositionFields)

    internal fun redactPersonalProject(error: MotionError): MotionError = redact(error, projectFields)

    private val pathStep = Regex("""\.([A-Za-z]+)(?=[.\[]|$)|\[[0-9]{1,6}]""")

    private val compositionFields: Set<String> by lazy { schemaFields(MotionComposition.serializer().descriptor) }
    private val projectFields: Set<String> by lazy {
        schemaFields(MotionScript.serializer().descriptor, MotionComposition.serializer().descriptor)
    }

    private fun schemaFields(vararg roots: SerialDescriptor): Set<String> = buildSet {
        add("type")
        // Names alone are not unique: a v1 scene and a v2 node are both called COMPARISON.
        val seen = hashSetOf<Pair<String, List<String>>>()
        fun visit(descriptor: SerialDescriptor) {
            if (!seen.add(descriptor.serialName to descriptor.elementNames.toList()) && descriptor.kind != StructureKind.LIST) return
            if (descriptor.kind == StructureKind.CLASS) addAll(descriptor.elementNames)
            if (descriptor.kind != SerialKind.ENUM) descriptor.elementDescriptors.forEach(::visit)
        }
        roots.forEach(::visit)
    }

    private fun redact(error: MotionError, fields: Set<String>): MotionError {
        var end = 1
        while (end < error.path.length) {
            val step = pathStep.matchAt(error.path, end) ?: break
            val field = step.groupValues[1]
            if (field.isNotEmpty() && field !in fields) break
            end = step.range.last + 1
        }
        return MotionError(error.path.take(end), error.code)
    }
}
