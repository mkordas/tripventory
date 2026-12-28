package io.tripventory.compose.motion.host

import io.tripventory.shared.domain.motion.MotionDecodeResult
import io.tripventory.shared.domain.motion.MotionProfileResolution
import io.tripventory.shared.domain.motion.MotionProfileResolver
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.MotionTimebase
import io.tripventory.shared.domain.motion.MotionLegacyResampler
import io.tripventory.shared.domain.motion.MotionTimelineCompiler
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Server authority port: the real adapter calls the signed-in backend; this ticket ships no network client. */
fun interface MotionServerAuthority {
    fun verify(handoff: MotionHostHandoff): AuthorityVerdict
}

enum class AuthorityVerdict { VERIFIED, UNAVAILABLE, STALE }

/** Authority used when none is configured: always explicit, never assumed valid. */
object UnavailableAuthority : MotionServerAuthority {
    override fun verify(handoff: MotionHostHandoff) = AuthorityVerdict.UNAVAILABLE
}

/** Encoder port (TV-514 supplies the real one). Frames stream through a single reusable buffer. */
interface MotionLocalEncoder {
    val synthetic: Boolean
    fun encode(width: Int, height: Int, fps: Int, frameCount: Int, frames: (Int, ByteArray) -> Unit, out: OutputStream)
}

/** Fake encoder: writes a tiny text container describing frames. Only ever renders synthetic fixture content. */
class FakeMotionEncoder : MotionLocalEncoder {
    override val synthetic = true
    override fun encode(width: Int, height: Int, fps: Int, frameCount: Int, frames: (Int, ByteArray) -> Unit, out: OutputStream) {
        val buffer = ByteArray(256)
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val digest = StringBuilder()
        for (n in 0 until frameCount) {
            frames(n, buffer)
            md.update(buffer)
            if (n % 60 == 0 || n == frameCount - 1) digest.append(md.digest().take(4).joinToString("") { "%02x".format(it) }).append(' ')
        }
        out.write("FAKE-MP4 ${width}x$height fps=$fps frames=$frameCount\n$digest\n".encodeToByteArray())
    }
}

sealed class MotionHostResult {
    data class Saved(val file: File, val manifestHash: String, val frames: Int, val disclosure: String?) : MotionHostResult()
    data class Refused(val reason: MotionHostRefusal, val detail: String = "") : MotionHostResult()
}

enum class MotionHostRefusal {
    NOT_AUTHORIZED, INVALID_SCRIPT, UNSUPPORTED_PROFILE, NEEDS_LEGACY_CHOICE, STALE_MANIFEST,
    AUTHORIZATION_EXPIRED, SERVER_UNAVAILABLE, SERVER_STALE, ENCODER_NOT_ALLOWED, ENCODE_FAILED, CANCELLED,
}

class MotionHostEngine(
    private val encoder: MotionLocalEncoder,
    private val authority: MotionServerAuthority = UnavailableAuthority,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** [explicitlyAuthorized] must come from a deliberate user action (CLI flag), never a default. */
    fun export(handoff: MotionHostHandoff, scriptText: String, outDir: File, explicitlyAuthorized: Boolean): MotionHostResult {
        if (!explicitlyAuthorized) return MotionHostResult.Refused(MotionHostRefusal.NOT_AUTHORIZED)
        if (nowMs() > handoff.authorizedUntilMs) return MotionHostResult.Refused(MotionHostRefusal.AUTHORIZATION_EXPIRED)
        if (handoff.synthetic) {
            if (!encoder.synthetic) return MotionHostResult.Refused(MotionHostRefusal.ENCODER_NOT_ALLOWED, "synthetic handoff needs fake encoder")
        } else {
            if (encoder.synthetic) return MotionHostResult.Refused(MotionHostRefusal.ENCODER_NOT_ALLOWED, "fake encoder renders synthetic fixtures only")
            when (authority.verify(handoff)) {
                AuthorityVerdict.VERIFIED -> Unit
                AuthorityVerdict.UNAVAILABLE -> return MotionHostResult.Refused(MotionHostRefusal.SERVER_UNAVAILABLE)
                AuthorityVerdict.STALE -> return MotionHostResult.Refused(MotionHostRefusal.SERVER_STALE)
            }
        }
        val script = when (val d = MotionScriptDecoder.decode(scriptText)) {
            is MotionDecodeResult.Success -> d.script
            is MotionDecodeResult.Failure -> return MotionHostResult.Refused(MotionHostRefusal.INVALID_SCRIPT, d.errors.first().code.name)
        }
        val resolved = when (val r = MotionProfileResolver.resolve(script, handoff.acceptLegacyResample)) {
            is MotionProfileResolution.Resolved -> r
            is MotionProfileResolution.NeedsExplicitChoice -> return MotionHostResult.Refused(MotionHostRefusal.NEEDS_LEGACY_CHOICE, r.disclosure)
            is MotionProfileResolution.Unsupported -> return MotionHostResult.Refused(MotionHostRefusal.UNSUPPORTED_PROFILE, r.issue.name)
        }
        if (nowMs() > handoff.authorizedUntilMs) return MotionHostResult.Refused(MotionHostRefusal.AUTHORIZATION_EXPIRED)
        if (resolved.manifestHash != handoff.manifestHash) return MotionHostResult.Refused(MotionHostRefusal.STALE_MANIFEST)

        val timeline = MotionTimelineCompiler.compile(script)
        val base = MotionTimebase(script.fps, resolved.profile.fps)
        val native = resolved.claimsNativeCadence
        outDir.mkdirs()
        var target = File(outDir, "motion-${handoff.revisionId}-r${handoff.revisionNumber}.mp4")
        var copy = 1
        while (target.exists()) target = File(outDir, "motion-${handoff.revisionId}-r${handoff.revisionNumber}-${++copy}.mp4")
        val temp = Files.createTempFile(outDir.toPath(), ".motion-", ".part")
        return try {
            Files.newOutputStream(temp).use { out ->
                encoder.encode(resolved.profile.width, resolved.profile.height, resolved.profile.fps, resolved.outputFrames, { n, buf ->
                    val scenes = if (native) timeline.activeAt(n).map { it.timelineScene.index to it.progressPermille }
                    else MotionLegacyResampler.at(timeline, base, n).map { it.timelineScene.index to it.progressPermille }
                    val line = scenes.joinToString(",") { "${it.first}:${it.second}" }.encodeToByteArray()
                    buf.fill(0); line.copyInto(buf, 0, 0, minOf(line.size, buf.size))
                }, out)
            }
            if (nowMs() > handoff.authorizedUntilMs) {
                Files.deleteIfExists(temp)
                return MotionHostResult.Refused(MotionHostRefusal.AUTHORIZATION_EXPIRED)
            }
            Files.move(temp, target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            MotionHostResult.Saved(target, resolved.manifestHash, resolved.outputFrames, resolved.disclosure)
        } catch (e: Exception) {
            Files.deleteIfExists(temp)
            MotionHostResult.Refused(MotionHostRefusal.ENCODE_FAILED, e.javaClass.simpleName)
        }
    }
}
