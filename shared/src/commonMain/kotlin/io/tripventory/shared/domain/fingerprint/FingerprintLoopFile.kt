package io.tripventory.shared.domain.fingerprint

import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Carries one Travel Fingerprint loop from the app to the exporter on the same person's computer. It names the countries
 * by their map key in order of discovery and nothing else: no dates, visits, routes or record identifiers. Unknown keys
 * are refused, so nothing else can ride along.
 */
@Serializable
data class FingerprintLoopFile(
    val schema: String = SCHEMA,
    val locale: String,
    val countries: List<String>,
    val continents: Int,
    val material: String,
    val fps: Int = 60,
) {
    val profile: MotionOutputProfile get() = MotionOutputProfile.travelFilm(label = "1080p", width = 1080, fps = fps)

    companion object {
        const val SCHEMA = "tripventory.travel-fingerprint.v1"
        private const val MAX_COUNTRIES = 400
        private val strict = Json { ignoreUnknownKeys = false; isLenient = false; encodeDefaults = true }
        private val LOCALES = setOf("en", "pl", "de", "fr", "es", "pt", "it")
        private val KEY = Regex("[A-Z0-9_-]{2,40}")

        fun encode(file: FingerprintLoopFile): String = strict.encodeToString(serializer(), file)

        fun decode(text: String): FingerprintLoopFile? = try {
            strict.decodeFromString(serializer(), text).takeIf { file ->
                file.schema == SCHEMA && file.locale in LOCALES && (file.fps == 30 || file.fps == 60) &&
                    file.countries.size in 1..MAX_COUNTRIES && file.countries.all(KEY::matches) &&
                    file.countries.toSet().size == file.countries.size && file.continents in 0..7
            }
        } catch (_: SerializationException) { null } catch (_: IllegalArgumentException) { null }
    }
}
