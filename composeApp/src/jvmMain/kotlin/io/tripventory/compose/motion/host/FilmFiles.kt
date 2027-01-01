package io.tripventory.compose.motion.host

import io.tripventory.shared.domain.motion.MotionOutputProfile
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CancellationException

/** Frames of a finished film in order, as RGBA. */
internal interface FilmFrames : AutoCloseable {
    val frameCount: Int
    fun frame(n: Int, into: ByteArray)
}

/** The part that every personal film shares: frames go one by one to the encoder, and only a complete file gets its name. */
internal object FilmFiles {
    fun encode(
        encoder: MotionLocalEncoder, source: FilmFrames, profile: MotionOutputProfile, outDir: File, name: String, manifest: String,
        cancelled: () -> Boolean, onProgress: (done: Int, total: Int) -> Unit,
    ): MotionHostResult {
        val total = source.frameCount
        outDir.mkdirs()
        val temp = Files.createTempFile(outDir.toPath(), ".film-", ".part")
        return try {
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
                    // Reserve the name first, so a concurrent export picks another one. Hard links
                    // would do this in one step, but exFAT and some network drives have none.
                    try {
                        Files.createFile(candidate.toPath())
                        true
                    } catch (_: FileAlreadyExistsException) {
                        false
                    }
                }
            try {
                Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: Exception) {
                Files.deleteIfExists(target.toPath())
                throw e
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
