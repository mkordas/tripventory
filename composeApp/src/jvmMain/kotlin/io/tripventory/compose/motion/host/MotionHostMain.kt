package io.tripventory.compose.motion.host

import java.io.File
import kotlin.system.exitProcess

private const val USAGE = "Usage: runMotionHost --handoff <file> --script <file> --out <dir> --authorize [--fake-encoder]"

/** Local Motion export host entry point. No secrets in argv: only file paths and flags. */
fun main(args: Array<String>) {
    val flags = args.toList()
    fun value(name: String) = flags.indexOf(name).takeIf { it >= 0 }?.let { flags.getOrNull(it + 1)?.takeUnless { v -> v.startsWith("--") } }
    val handoffFile = value("--handoff")
    val scriptFile = value("--script")
    val outDir = value("--out")
    if (handoffFile == null || scriptFile == null || outDir == null) { System.err.println(USAGE); exitProcess(2) }
    fun read(path: String) = try { File(path).readText() } catch (e: java.io.IOException) { System.err.println("Cannot read input file"); exitProcess(2) }
    val handoff = MotionHostHandoff.parse(read(handoffFile)).getOrElse { System.err.println(it.message); exitProcess(2) }
    if ("--fake-encoder" !in flags) {
        System.err.println("No production encoder installed (TV-514); use --fake-encoder with synthetic fixtures."); exitProcess(3)
    }
    when (val r = MotionHostEngine(FakeMotionEncoder()).export(handoff, read(scriptFile), File(outDir), "--authorize" in flags)) {
        is MotionHostResult.Saved -> println("Saved ${r.file} (${r.frames} frames, manifest ${r.manifestHash.take(12)})")
        is MotionHostResult.Refused -> { System.err.println("Refused: ${r.reason} ${r.detail}".trim()); exitProcess(1) }
    }
}
