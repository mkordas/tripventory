package io.tripventory.compose.art

import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.art.PlaceArtPack
import io.tripventory.shared.art.PlaceArtPackIndex
import io.tripventory.shared.art.PlaceArtAuthoring
import java.io.File
import java.time.LocalDate
import kotlin.system.exitProcess

/**
 * CLI entry point for `:composeApp:placeArt` (`scripts/place-art.sh`).
 * TV-813 implements `pack`; TV-870 adds `validate`, `sheet`, and `recognize`.
 */
fun main(args: Array<String>) {
    val exitCode = runPlaceArtCli(args.toList())
    if (exitCode != 0) exitProcess(exitCode)
}

internal fun runPlaceArtCli(args: List<String>, repoRoot: File = File(".")): Int {
    if (args.isEmpty() || args.first() == "--help" || args.first() == "-h") {
        println(USAGE)
        return if (args.isEmpty()) 2 else 0
    }
    return when (val cmd = args.first()) {
        "pack" -> runPackCommand(args.drop(1), repoRoot)
        "validate" -> runValidateCommand(args.drop(1), repoRoot)
        "sheet" -> runSheetCommand(args.drop(1), repoRoot)
        "recognize" -> runRecognizeCommand(args.drop(1), repoRoot)
        else -> {
            System.err.println("Unknown place-art subcommand '$cmd'.\n$USAGE")
            2
        }
    }
}

internal fun runPackCommand(args: List<String>, repoRoot: File = File(".")): Int {
    val productionSource = File(repoRoot, "catalogue-art/places/production").canonicalFile
    val productionResources = File(repoRoot, "composeApp/src/commonMain/composeResources/files/art").canonicalFile
    var srcDir = productionSource
    var outDir = productionResources
    var maxChunkBytes = PlaceArtPack.DEFAULT_MAX_CHUNK_BYTES

    var i = 0
    while (i < args.size) {
        when (val arg = args[i]) {
            "--src" -> srcDir = File(args.getOrNull(++i) ?: return failArg("Missing value for --src"))
            "--out" -> outDir = File(args.getOrNull(++i) ?: return failArg("Missing value for --out"))
            "--max-chunk-bytes" -> {
                val raw = args.getOrNull(++i) ?: return failArg("Missing value for --max-chunk-bytes")
                maxChunkBytes = raw.toIntOrNull() ?: return failArg("Invalid integer for --max-chunk-bytes: $raw")
            }
            else -> return failArg("Unknown flag '$arg' for pack")
        }
        i++
    }

    if (outDir.canonicalFile == productionResources && srcDir.canonicalFile != productionSource) {
        return failArg("The bundled pack must be compiled from catalogue-art/places/production; use --out for previews")
    }
    if (!srcDir.isDirectory) {
        System.err.println("Place-art source directory not found: ${srcDir.path}")
        return 1
    }

    val svgFiles = if (srcDir.canonicalFile == productionSource) {
        try {
            productionPlaceArtFiles(productionSource)
        } catch (e: Exception) {
            System.err.println("Cannot load production artwork: ${e.message}")
            return 1
        }
    } else {
        srcDir.walkTopDown().filter { it.isFile && it.extension.equals("svg", true) }.toList()
    }.sortedBy { it.invariantSeparatorsPath }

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
            drawings += PlaceArtAuthoring.parse(artKey, source)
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

internal fun runValidateCommand(args: List<String>, repoRoot: File = File(".")): Int {
    var shardArg: String? = null
    var finalMode = false
    var featuredMode = false
    var featuredReleaseMode = false
    var artRootOverride: File? = null

    var i = 0
    while (i < args.size) {
        when (val arg = args[i]) {
            "--shard" -> shardArg = args.getOrNull(++i) ?: return failArg("Missing value for --shard")
            "--final" -> finalMode = true
            "--featured" -> featuredMode = true
            "--featured-release" -> featuredReleaseMode = true
            "--art-root" -> artRootOverride = File(args.getOrNull(++i) ?: return failArg("Missing value for --art-root"))
            else -> return failArg("Unknown flag '$arg' for validate")
        }
        i++
    }

    val selected = listOf(shardArg != null, finalMode, featuredMode, featuredReleaseMode).count { it }
    if (selected != 1) {
        return failArg("validate requires exactly one of --shard <name>, --final, --featured or --featured-release")
    }

    val mode = when {
        finalMode -> ValidateMode.Final
        featuredMode || featuredReleaseMode -> ValidateMode.Featured
        else -> ValidateMode.Shard(shardArg!!)
    }
    val resolvedArtRoot = PlaceArtEditionLoader.resolveArtRoot(repoRoot, artRootOverride, shardArg)
    var runtime: PlaceArtFeaturedEdition.RuntimeCoverage? = null
    val report = try {
        val edition = if (shardArg == "pilot" && !File(resolvedArtRoot, "manifest.json").isFile) {
            LoadedEdition(repoRoot, resolvedArtRoot, emptySet(), emptySet(), emptyMap(), emptyMap())
        } else {
            PlaceArtEditionLoader.load(repoRoot, resolvedArtRoot)
        }
        PlaceArtValidator.validate(edition, mode).also { report ->
            if (mode == ValidateMode.Featured && report.passed) runtime = PlaceArtFeaturedEdition.runtimeCoverage(edition)
        }
    } catch (e: Exception) {
        System.err.println("Place-art validate error: ${e.message}")
        return 1
    }

    if (!report.passed) {
        System.err.println("Place-art validate (${report.modeLabel}) FAILED with ${report.errors.size} error(s):")
        report.errors.forEach { System.err.println("  - $it") }
        return 1
    }

    val denominator = if (mode == ValidateMode.Featured) {
        "${report.reviewedCount}/${PlaceArtFeaturedEdition.DENOMINATOR} reviewed source originals"
    } else {
        "${report.totalTargetRows} place(s)"
    }
    println(
        "OK validate (${report.modeLabel}): $denominator " +
            "[REVIEWED=${report.reviewedCount}, DRAWN=${report.drawnCount}, " +
            "BRIEFED=${report.briefedCount}, REJECTED=${report.rejectedCount}], " +
            "renderer=${PlaceArtRendererIdentity.currentVersion()}"
    )
    runtime?.let { coverage ->
        val count = coverage.verifiedKeys.size
        println("Featured runtime originals: $count/" + PlaceArtFeaturedEdition.DENOMINATOR + " (bundled pack)")
        if (!coverage.releaseReady) {
            System.err.println("TV-817 release BLOCKED: missing reviewed runtime originals=" + coverage.missingKeys)
            coverage.errors.forEach { System.err.println("  - $it") }
            if (featuredReleaseMode) return 1
        } else println("TV-817 runtime coverage verified (release still requires independent qualification)")
    }
    return 0
}

internal fun runSheetCommand(args: List<String>, repoRoot: File = File(".")): Int {
    var shardArg: String? = null
    var outFile: File? = null
    var artRootOverride: File? = null

    var i = 0
    while (i < args.size) {
        when (val arg = args[i]) {
            "--shard" -> shardArg = args.getOrNull(++i) ?: return failArg("Missing value for --shard")
            "--out" -> outFile = File(args.getOrNull(++i) ?: return failArg("Missing value for --out"))
            "--art-root" -> artRootOverride = File(args.getOrNull(++i) ?: return failArg("Missing value for --art-root"))
            else -> return failArg("Unknown flag '$arg' for sheet")
        }
        i++
    }

    val targetShard = shardArg ?: return failArg("sheet requires --shard <name>")
    val slug = targetShard.replace('/', '-')
    val targetOut = outFile ?: File(repoRoot, "build/place-art/sheets/$slug.png")

    if (targetShard == "production") {
        if (artRootOverride != null) return failArg("The production sheet uses the bundled pack and has no --art-root")
        return try {
            val resources = File(repoRoot, "composeApp/src/commonMain/composeResources/files/art")
            val source = InMemoryPlaceArtByteSource(resources.listFiles().orEmpty().filter { it.isFile }
                .associate { it.name to it.readBytes() })
            PlaceArtContactSheetGenerator.generateProduction(source, targetOut)
            println("Generated production contact sheet -> ${targetOut.path}")
            0
        } catch (e: Exception) {
            System.err.println("Production place-art sheet failed: ${e.message}")
            1
        }
    }

    val resolvedArtRoot = PlaceArtEditionLoader.resolveArtRoot(repoRoot, artRootOverride, targetShard)
    return try {
        val edition = if (targetShard == "pilot" && !File(resolvedArtRoot, "manifest.json").isFile) {
            LoadedEdition(repoRoot, resolvedArtRoot, emptySet(), emptySet(), emptyMap(), emptyMap())
        } else {
            PlaceArtEditionLoader.load(repoRoot, resolvedArtRoot)
        }
        val (title, items) = PlaceArtContactSheetGenerator.collectItems(edition, targetShard)
        PlaceArtContactSheetGenerator.generate(title, items, targetOut)
        println("Generated contact sheet (${items.size} place(s)) -> ${targetOut.path}")
        0
    } catch (e: Exception) {
        System.err.println("Place-art sheet failed: ${e.message}")
        1
    }
}

internal fun runRecognizeCommand(args: List<String>, repoRoot: File = File(".")): Int {
    if (args.isEmpty()) return failArg("recognize requires subcommand 'prepare' or 'record'")
    return when (val sub = args.first()) {
        "prepare" -> runRecognizePrepare(args.drop(1), repoRoot)
        "record" -> runRecognizeRecord(args.drop(1), repoRoot)
        else -> failArg("Unknown recognize subcommand '$sub' (expected prepare|record)")
    }
}

private fun runRecognizePrepare(args: List<String>, repoRoot: File): Int {
    var shardArg: String? = null
    var artKeyFilter: String? = null
    var outDir: File? = null
    var seed: String? = null
    var artRootOverride: File? = null

    var i = 0
    while (i < args.size) {
        when (val arg = args[i]) {
            "--shard" -> shardArg = args.getOrNull(++i) ?: return failArg("Missing value for --shard")
            "--art-key" -> artKeyFilter = args.getOrNull(++i) ?: return failArg("Missing value for --art-key")
            "--out" -> outDir = File(args.getOrNull(++i) ?: return failArg("Missing value for --out"))
            "--seed" -> seed = args.getOrNull(++i) ?: return failArg("Missing value for --seed")
            "--art-root" -> artRootOverride = File(args.getOrNull(++i) ?: return failArg("Missing value for --art-root"))
            else -> return failArg("Unknown flag '$arg' for recognize prepare")
        }
        i++
    }

    val targetShard = shardArg ?: return failArg("recognize prepare requires --shard <name>")
    val resolvedArtRoot = PlaceArtEditionLoader.resolveArtRoot(repoRoot, artRootOverride, targetShard)
    val slug = targetShard.replace('/', '-')
    val targetOut = outDir ?: File(repoRoot, "build/place-art/recognition/$slug")

    return try {
        val edition = PlaceArtEditionLoader.load(repoRoot, resolvedArtRoot)
        val res = PlaceArtRecognitionEngine.prepare(
            edition = edition,
            shardArg = targetShard,
            outDir = targetOut,
            artKeyFilter = artKeyFilter,
            seed = seed
        )
        println(
            "Prepared G4 blind recognition packet ${res.testId} (${res.itemCount} item(s)): " +
                "packet=${res.packetFile.path} key=${res.keyFile.path}"
        )
        0
    } catch (e: Exception) {
        System.err.println("Place-art recognize prepare failed: ${e.message}")
        1
    }
}

private fun runRecognizeRecord(args: List<String>, repoRoot: File): Int {
    var keyFile: File? = null
    var answersFile: File? = null
    var reviewer: String? = null
    var authorOverride: String? = null
    var reviewedOn = LocalDate.now().toString()
    var updateRegistry = false
    var artRootOverride: File? = null
    var shardHint: String? = null
    val itemIds = mutableListOf<String>()
    val choices = mutableListOf<String>()

    var i = 0
    while (i < args.size) {
        when (val arg = args[i]) {
            "--key" -> keyFile = File(args.getOrNull(++i) ?: return failArg("Missing value for --key"))
            "--answers" -> answersFile = File(args.getOrNull(++i) ?: return failArg("Missing value for --answers"))
            "--item" -> itemIds += args.getOrNull(++i) ?: return failArg("Missing value for --item")
            "--choice" -> choices += args.getOrNull(++i) ?: return failArg("Missing value for --choice")
            "--reviewer" -> reviewer = args.getOrNull(++i) ?: return failArg("Missing value for --reviewer")
            "--author" -> authorOverride = args.getOrNull(++i) ?: return failArg("Missing value for --author")
            "--date" -> reviewedOn = args.getOrNull(++i) ?: return failArg("Missing value for --date")
            "--update-registry" -> updateRegistry = true
            "--art-root" -> artRootOverride = File(args.getOrNull(++i) ?: return failArg("Missing value for --art-root"))
            "--shard" -> shardHint = args.getOrNull(++i) ?: return failArg("Missing value for --shard")
            else -> return failArg("Unknown flag '$arg' for recognize record")
        }
        i++
    }

    val resolvedKey = keyFile ?: return failArg("recognize record requires --key <answer-key.json>")
    val resolvedReviewer = reviewer ?: return failArg("recognize record requires --reviewer <id>")
    if (itemIds.size != choices.size) {
        return failArg("Each --item must be paired with a --choice")
    }

    val submissions = linkedMapOf<String, String>()
    if (answersFile != null) {
        try {
            submissions.putAll(PlaceArtRecognitionEngine.readSubmissionsFile(answersFile))
        } catch (e: Exception) {
            System.err.println("Cannot read --answers file: ${e.message}")
            return 1
        }
    }
    for (idx in itemIds.indices) {
        submissions[itemIds[idx]] = choices[idx]
    }
    if (submissions.isEmpty()) {
        return failArg("recognize record requires --item/--choice or --answers <file>")
    }

    val effectiveShardHint = shardHint ?: runCatching {
        if (resolvedKey.isFile) {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                .decodeFromString<RecognitionAnswerKey>(resolvedKey.readText(Charsets.UTF_8)).shard
        } else null
    }.getOrNull()
    val resolvedArtRoot = PlaceArtEditionLoader.resolveArtRoot(repoRoot, artRootOverride, effectiveShardHint)
    return try {
        val edition = PlaceArtEditionLoader.load(repoRoot, resolvedArtRoot)
        val res = PlaceArtRecognitionEngine.record(
            edition = edition,
            keyFile = resolvedKey,
            submissions = submissions,
            reviewer = resolvedReviewer,
            authorOverride = authorOverride,
            reviewedOn = reviewedOn,
            updateRegistry = updateRegistry
        )
        for (o in res.outcomes) {
            println(
                "Recorded ${o.artKey} attempt #${o.attemptNumber}: " +
                    "correct=${o.correct}, registryUpdated=${o.registryUpdated}"
            )
        }
        if (!res.passed) {
            System.err.println("Place-art recognize record reported ${res.errors.size} issue(s):")
            res.errors.forEach { System.err.println("  - $it") }
            1
        } else {
            0
        }
    } catch (e: Exception) {
        System.err.println("Place-art recognize record failed: ${e.message}")
        1
    }
}

private fun failArg(message: String): Int {
    System.err.println("$message\n$USAGE")
    return 2
}

private const val USAGE = """Usage: scripts/place-art.sh <subcommand> [options]

Subcommands:
  pack [--src <dir>] [--out <dir>] [--max-chunk-bytes <bytes>]
       Validates every SVG in <src> against the strict place-art subset and compiles
       deterministic <512 KB binary pack chunks + places-index.bin into <out>.
       Defaults to the canonical production source and bundled resource directory.

  validate (--shard <name> | --final | --featured | --featured-release) [--art-root <dir>]
       Runs G1 (structure + 24dp silhouette legibility), G2 (32x32 whole-edition
       silhouette IoU + sibling ICON distinction), factual review checks, and bound
       artwork-review evidence verification (plus rendererVersion).

  sheet --shard <name> [--out <file>] [--art-root <dir>]
       Renders a deterministic PNG contact sheet (24/48/128 dp x ghost/inked x dark/light).
       The production shard reads bundled pack bytes and also renders the 36 dp map glyph.

  recognize prepare --shard <name> [--art-key <key>] [--out <dir>] [--seed <seed>] [--art-root <dir>]
       Emits blind ICON renders + 5 shuffled nearest candidates without answer leakage.

  recognize record --key <answer-key.json> (--item <id> --choice <1..5|text> | --answers <json>)
                   --reviewer <id> [--author <id>] [--date <yyyy-MM-dd>] [--update-registry] [--art-root <dir>]
       Records the independent reviewer's G4 answer in artwork-reviews and optionally promotes
       the registry row to REVIEWED once all G1-G4 checks and bindings pass."""
