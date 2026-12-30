package io.tripventory.compose.motion.host

import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import java.io.File
import java.security.MessageDigest

/**
 * Turns a film file saved in the Studio into an MP4 on the same computer. The file holds the places of one year, so it is never
 * sent anywhere for approval: the person who saved it starts the export with an explicit flag and an encoder of their own.
 */
class TravelFilmHost(private val encoder: MotionLocalEncoder, /** Folder with the vehicle pictures and their manifest; null draws silhouettes. */ private val craftDir: File? = null,
                     private val profileOf: (TravelFilmFile) -> MotionOutputProfile = { it.output.profile }) {

    /** [cancelled] is asked before every frame. A cancelled or failed export leaves nothing behind. */
    fun export(
        filmText: String, outDir: File, explicitlyAuthorized: Boolean,
        cancelled: () -> Boolean = { false }, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): MotionHostResult {
        if (!explicitlyAuthorized) return MotionHostResult.Refused(MotionHostRefusal.NOT_AUTHORIZED)
        val file = TravelFilmFile.decode(filmText) ?: return MotionHostResult.Refused(MotionHostRefusal.INVALID_SCRIPT, "not a Travel film file")
        val profile = profileOf(file)
        return TravelFilmFrameSource(file, profile.width, profile.height, craftDir = craftDir).use { source ->
            val total = source.frameCount
            if (total !in profile.minFrames..profile.maxFrames) {
                return@use MotionHostResult.Refused(MotionHostRefusal.UNSUPPORTED_PROFILE, "$total frames; the limit is ${profile.maxFrames}")
            }
            val manifest = sha256("tripventory.travel-film.export|${sha256(filmText)}|${profile.pinHash()}|blur=${file.output.motionBlur}|$total${craftDir?.let { "|craft=" + sha256(File(it, "manifest.json").readText()) }.orEmpty()}")
            val name = "tripventory-${file.slug}-${file.output.quality.label}${profile.fps}"
            encodeToNewFile(encoder, profile, total, outDir, name, manifest, cancelled, onProgress, source::frame)
        }
    }

    private fun sha256(text: String) = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }
}
