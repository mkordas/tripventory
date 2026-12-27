package io.tripventory.compose.motion.host

import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import java.io.File
import java.nio.file.Files
import java.nio.file.FileAlreadyExistsException
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/**
 * Turns a film file saved in the Studio into an MP4 on the same computer. The file holds the places of one year, so it is never
 * sent anywhere for approval: the person who saved it starts the export with an explicit flag and an encoder of their own.
 */
class TravelFilmHost(private val encoder: MotionLocalEncoder, private val profileOf: (TravelFilmFile) -> MotionOutputProfile = { it.output.profile }) {

    /** [cancelled] is asked before every frame. A cancelled or failed export leaves nothing behind. */
    fun export(
        filmText: String, outDir: File, explicitlyAuthorized: Boolean,
        cancelled: () -> Boolean = { false }, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): MotionHostResult {
        if (!explicitlyAuthorized) return MotionHostResult.Refused(MotionHostRefusal.NOT_AUTHORIZED)
        val file = TravelFilmFile.decode(filmText) ?: return MotionHostResult.Refused(MotionHostRefusal.INVALID_SCRIPT, "not a Travel film file")
        val profile = profileOf(file)
        return TravelFilmFrameSource(file, profile.width, profile.height).use { source ->
            val total = source.frameCount
            if (total !in profile.minFrames..profile.maxFrames) {
                return@use MotionHostResult.Refused(MotionHostRefusal.UNSUPPORTED_PROFILE, "$total frames; the limit is ${profile.maxFrames}")
            }
            val manifest = sha256("tripventory.travel-film.export|${sha256(filmText)}|${profile.pinHash()}|blur=${file.output.motionBlur}|$total")
            outDir.mkdirs()
            val name = "tripventory-travel-film-${file.film.year}-${if (file.output.ultraHd) "4k" else "1080p"}${profile.fps}"
            val temp = Files.createTempFile(outDir.toPath(), ".travel-film-", ".part")
            try {
                Files.newOutputStream(temp).use { out ->
                    encoder.encode(profile.width, profile.height, profile.fps, total, { n, pixels ->
                        if (cancelled()) throw CancellationException()
                        source.frame(n, pixels)
                        onProgress(n + 1, total)
                    }, out)
                }
                if (cancelled()) throw CancellationException()
                val target = generateSequence(1) { it + 1 }
                    .map { File(outDir, "$name${if (it == 1) "" else "-$it"}.mp4") }.first { candidate ->
                        // Publish the completed file without replacing a concurrent export.
                        try {
                            Files.createLink(candidate.toPath(), temp)
                            true
                        } catch (_: FileAlreadyExistsException) {
                            false
                        }
                    }
                MotionHostResult.Saved(target, manifest, total, null)
            } catch (_: CancellationException) {
                MotionHostResult.Refused(MotionHostRefusal.CANCELLED)
            } catch (e: Exception) {
                MotionHostResult.Refused(MotionHostRefusal.ENCODE_FAILED, e.message ?: e.javaClass.simpleName)
            } finally {
                Files.deleteIfExists(temp)
            }
        }
    }

    private fun sha256(text: String) = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }
}
