package io.tripventory.compose.art

import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.art.PlaceArtPack
import io.tripventory.shared.art.PlaceArtPackIndex
import io.tripventory.shared.art.PlaceArtSvgSubset
import java.io.File
import kotlin.system.exitProcess

/**
 * CLI entry point for `:composeApp:placeArt` (`scripts/place-art.sh`).
 * TV-813 implements `pack`; TV-870 extends this CLI with `validate` and `sheet`.
 */
fun main(args: Array<String>) {
    val exitCode = runPlaceArtCli(args.toList())
    if (exitCode != 0) exitProcess(exitCode)
}

internal fun runPlaceArtCli(args: List<String>): Int {
    if (args.isEmpty() || args.first() == "--help" || args.first() == "-h") {
        println(USAGE)
        return if (args.isEmpty()) 2 else 0
    }
    return when (val cmd = args.first()) {
        "pack" -> runPackCommand(args.drop(1))
        else -> {
            System.err.println("Unknown place-art subcommand '$cmd'.\n$USAGE")
            2
        }
    }
}

internal fun runPackCommand(args: List<String>): Int {
    var srcDir = File("catalogue-art/places")
    var outDir = File("composeApp/src/commonMain/composeResources/files/art")
    var maxChunkBytes = PlaceArtPack.DEFAULT_MAX_CHUNK_BYTES

    var i = 0
    while (i < args.size) {
        when (val arg = args[i]) {
            "--src" -> {
                srcDir = File(args.getOrNull(++i) ?: return failArg("Missing value for --src"))
            }
            "--out" -> {
                outDir = File(args.getOrNull(++i) ?: return failArg("Missing value for --out"))
            }
            "--max-chunk-bytes" -> {
                val raw = args.getOrNull(++i) ?: return failArg("Missing value for --max-chunk-bytes")
                maxChunkBytes = raw.toIntOrNull() ?: return failArg("Invalid integer for --max-chunk-bytes: $raw")
            }
            else -> return failArg("Unknown flag '$arg' for pack")
        }
        i++
    }

    if (!srcDir.isDirectory) {
        System.err.println("Place-art source directory not found: ${srcDir.path}")
        return 1
    }

    val svgFiles = srcDir.walkTopDown()
        .filter { it.isFile && it.extension.equals("svg", ignoreCase = true) }
        .sortedBy { it.invariantSeparatorsPath }
        .toList()

    if (svgFiles.isEmpty()) {
        System.err.println("No .svg files found under ${srcDir.path}")
        return 1
    }

    val drawings = mutableListOf<PlaceArtDrawing>()
    val errors = mutableListOf<String>()
    for (file in svgFiles) {
        val artKey = file.nameWithoutExtension
        try {
            val source = file.readText(Charsets.UTF_8)
            drawings += PlaceArtSvgSubset.parse(artKey, source)
        } catch (e: Exception) {
            errors += "${file.invariantSeparatorsPath}: ${e.message}"
        }
    }

    if (errors.isNotEmpty()) {
        System.err.println("Place-art pack failed with ${errors.size} error(s):")
        errors.forEach { System.err.println("  - $it") }
        return 1
    }

    val compiled = try {
        PlaceArtPack.write(drawings, maxChunkBytes = maxChunkBytes)
    } catch (e: Exception) {
        System.err.println("Place-art pack compilation failed: ${e.message}")
        return 1
    }

    outDir.mkdirs()
    outDir.listFiles { f -> f.isFile && f.name.startsWith("places-") && f.name.endsWith(".bin") }
        ?.forEach { it.delete() }

    val indexFile = File(outDir, PlaceArtPackIndex.INDEX_FILE_NAME)
    indexFile.writeBytes(compiled.indexBytes)
    for (chunk in compiled.chunks) {
        File(outDir, chunk.fileName).writeBytes(chunk.bytes)
    }

    val totalChunkBytes = compiled.chunks.sumOf { it.bytes.size }
    println(
        "Packed ${drawings.size} place-art drawings into ${compiled.chunks.size} chunk(s) " +
            "($totalChunkBytes bytes, index ${compiled.indexBytes.size} bytes) -> ${outDir.path}"
    )
    return 0
}

private fun failArg(message: String): Int {
    System.err.println("$message\n$USAGE")
    return 2
}

private const val USAGE = """Usage: scripts/place-art.sh <subcommand> [options]

Subcommands:
  pack [--src <dir>] [--out <dir>] [--max-chunk-bytes <bytes>]
       Validates every SVG in <src> against the strict place-art subset and compiles
       deterministic <512 KB binary pack chunks + places-index.bin into <out>."""
