package io.tripventory.compose.motion.host

import io.tripventory.compose.UiLanguages
import io.tripventory.shared.domain.timeline.TimelineEdits
import io.tripventory.shared.domain.timeline.TimelineLength
import io.tripventory.shared.domain.wrapped.YearMapFilmFile
import java.io.File
import kotlin.system.exitProcess

private const val USAGE = "Usage: runMotionHost --handoff <file> --script <file> --out <dir> --authorize [--fake-encoder]\n" +
    "   or: runMotionHost --film <file> --ffmpeg <program> --out <dir> [--craft <dir>] --authorize\n" +
    "   or: runMotionHost --timeline <Timeline.json|example> [--seconds 60|90] [--language <tag>] --ffmpeg <program> --out <dir> --authorize"

/** Local Motion export host entry point. No secrets in argv: only file paths and flags. */
fun main(args: Array<String>) {
    val flags = args.toList()
    fun value(name: String) = flags.indexOf(name).takeIf { it >= 0 }?.let { flags.getOrNull(it + 1)?.takeUnless { v -> v.startsWith("--") } }
    value("--film")?.let { film -> exitProcess(exportFilm(film, value("--ffmpeg"), value("--out"), "--authorize" in flags, value("--craft"))) }
    value("--timeline")?.let { file -> exitProcess(exportTimeline(file, value("--seconds"), value("--language"), value("--ffmpeg"), value("--out"), "--authorize" in flags)) }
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

/** "example" is the invented history of the public page. */
private fun exportTimeline(file: String, seconds: String?, language: String?, ffmpeg: String?, out: String?, authorized: Boolean): Int {
    val length = TimelineLength.entries.firstOrNull { it.seconds.toString() == (seconds ?: "60") }
    if (length == null || out == null || ffmpeg == null) { System.err.println(USAGE); return 2 }
    val source = if (file == "example") null else File(file)
    if (source?.isFile == false) { System.err.println("Cannot read input file"); return 2 }
    val program = File(ffmpeg)
    if (!program.isFile || !program.canExecute()) { System.err.println("No FFmpeg program at the given path"); return 3 }
    return report(stoppable { stop ->
        TimelineFilmHost(FfmpegMotionEncoder(program)).export(source, TimelineEdits(length = length), UiLanguages.fromTag(language ?: "en"), File(out), authorized, stop, ::progress)
    })
}

private fun progress(done: Int, total: Int) { if (done == total || done % 60 == 0) println("Frame $done of $total (${done * 100L / total}%)") }

/** Ctrl+C stops the export between two frames and waits until the unfinished file is gone. */
private fun stoppable(export: (() -> Boolean) -> MotionHostResult): MotionHostResult {
    val stop = java.util.concurrent.atomic.AtomicBoolean(false)
    val finished = java.util.concurrent.CountDownLatch(1)
    val hook = Thread { stop.set(true); finished.await(20, java.util.concurrent.TimeUnit.SECONDS) }
    Runtime.getRuntime().addShutdownHook(hook)
    val result = try { export(stop::get) } finally { finished.countDown() }
    runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
    return result
}

private fun report(result: MotionHostResult): Int = when (result) {
    is MotionHostResult.Saved -> { println("Saved ${result.file} (${result.frames} frames, manifest ${result.manifestHash.take(12)})"); 0 }
    is MotionHostResult.Refused -> { System.err.println("Refused: ${result.reason} ${result.detail}".trim()); 1 }
}

/** Travel film or "My year on the map": a film file from the Studio, the person's own FFmpeg, and an explicit go-ahead. */
private fun exportFilm(film: String, ffmpeg: String?, out: String?, authorized: Boolean, craft: String?): Int {
    if (ffmpeg == null || out == null) { System.err.println(USAGE); return 2 }
    val program = File(ffmpeg)
    if (!program.isFile || !program.canExecute()) { System.err.println("No FFmpeg program at the given path"); return 3 }
    val pictures = craft?.let(::File)
    if (pictures != null && !File(pictures, "manifest.json").isFile) { System.err.println("No manifest.json in the given --craft folder"); return 3 }
    val text = try { File(film).readText() } catch (e: java.io.IOException) { System.err.println("Cannot read input file"); return 2 }
    return report(stoppable { stop ->
        val encoder = FfmpegMotionEncoder(program)
        if (YearMapFilmFile.decode(text) != null) YearMapFilmHost(encoder).export(text, File(out), authorized, stop, ::progress)
        else TravelFilmHost(encoder, craftDir = pictures).export(text, File(out), authorized, stop, ::progress)
    })
}
