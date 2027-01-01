package io.tripventory.compose.art

import java.io.File

/** Preserve the three historic pack names. Other originals stay in their reviewed shards. */
internal fun productionPlaceArtFiles(directory: File): List<File> {
    val production = directory.canonicalFile
    val direct = production.walkTopDown().filter { it.isFile && it.extension.equals("svg", true) }.toList()
    val edition = File(production, "edition.tsv")
    if (!edition.exists()) return direct
    require(edition.isFile && edition.canonicalFile == edition)
    val root = production.parentFile
    val additions = edition.readLines().map { line ->
        val columns = line.split('\t')
        require(columns.size == 2) { "Invalid production edition row" }
        val (path, digest) = columns
        val file = File(root, path)
        require(file.isFile && file.extension == "svg" && file.canonicalFile == file && file.startsWith(root)) {
            "Invalid production source: $path"
        }
        require(sha256Hex(file) == digest) { "Unapproved production source: $path" }
        file
    }
    val files = direct + additions
    require(files.size == 1474 && files.map { it.nameWithoutExtension }.toSet().size == files.size) {
        "Expected all 1474 distinct Living Atlas drawings"
    }
    return files
}
