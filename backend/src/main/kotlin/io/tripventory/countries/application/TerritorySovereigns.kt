package io.tripventory.countries.application

import io.tripventory.shared.resources.Utf8Properties

/** The country a dependent territory belongs to, from `catalogue/territory-sovereigns.properties` (ISO alpha-2 to ISO alpha-2). */
internal object TerritorySovereigns {
    private const val RESOURCE = "catalogue/territory-sovereigns.properties"

    private val parents: Map<String, String> by lazy {
        val stream = checkNotNull(TerritorySovereigns::class.java.classLoader.getResourceAsStream(RESOURCE)) { "Missing $RESOURCE" }
        Utf8Properties.parseStrict(String(stream.use { it.readBytes() }, Charsets.UTF_8)).mapValues { it.value.trim().uppercase() }
    }

    fun of(isoAlpha2: String?): String? = isoAlpha2?.let { parents[it.uppercase()] }

    fun all(): Map<String, String> = parents
}
