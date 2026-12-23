package io.tripventory.explore.application

import org.springframework.core.io.support.PathMatchingResourcePatternResolver

/**
 * Reads a catalogue TSV together with its optional shard directory as one table.
 * Shards are applied after the main file in file-name order; every file must share the same header,
 * and a key may appear in only one file.
 */
internal object CatalogueShards {
    fun readTable(
        resource: String,
        shardDir: String,
        header: String,
        keyOf: (String) -> String,
    ): List<String> {
        val resolver = PathMatchingResourcePatternResolver()
        val main = resolver.getResource("classpath:$resource").inputStream
            .bufferedReader(Charsets.UTF_8).use { it.readLines() }
        val shards = resolver.getResources("classpath*:$shardDir/*.tsv")
            .sortedBy { it.filename.orEmpty() }
            .map { shard ->
                "$shardDir/${shard.filename.orEmpty()}" to shard.inputStream
                    .bufferedReader(Charsets.UTF_8).use { it.readLines() }
            }
        return merge(resource, main, shards, header, keyOf)
    }

    internal fun merge(
        resource: String,
        main: List<String>,
        shards: List<Pair<String, List<String>>>,
        header: String,
        keyOf: (String) -> String,
    ): List<String> {
        require(main.firstOrNull() == header) { "Bad header in $resource" }
        val owners = mutableMapOf<String, String>()
        main.drop(1).forEach { owners.putIfAbsent(keyOf(it), resource) }
        val rows = main.toMutableList()
        for ((name, lines) in shards) {
            require(lines.firstOrNull() == header) { "Bad header in $name" }
            for (line in lines.drop(1)) {
                val key = keyOf(line)
                val first = owners.putIfAbsent(key, name)
                require(first == null || first == name) { "Duplicate key '$key' in $first and $name" }
                rows += line
            }
        }
        return rows
    }
}
