package io.tripventory.compose.motion.host

import io.tripventory.shared.domain.motion.MotionOutputProfile
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CancellationException

/** Encodes [total] frames into a new `<name>.mp4`. An unfinished video never gets that name, and an older one is never replaced. */
internal fun encodeToNewFile(
    encoder: MotionLocalEncoder, profile: MotionOutputProfile, total: Int, outDir: File, name: String, manifest: String,
    cancelled: () -> Boolean, onProgress: (done: Int, total: Int) -> Unit, frame: (n: Int, into: ByteArray) -> Unit,
): MotionHostResult {
    outDir.mkdirs()
    val temp = Files.createTempFile(outDir.toPath(), ".travel-film-", ".part")
    return try {
        Files.newOutputStream(temp).use { out ->
            encoder.encode(profile.width, profile.height, profile.fps, total, { n, pixels ->
                if (cancelled()) throw CancellationException()
                frame(n, pixels)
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
