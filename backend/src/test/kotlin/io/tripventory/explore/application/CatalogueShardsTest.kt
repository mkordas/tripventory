package io.tripventory.explore.application

import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CatalogueShardsTest {
    private val header = "key\tvalue"
    private val keyOf: (String) -> String = { it.substringBefore('\t') }
    private val main = "catalogue/main.tsv"

    @Test
    fun `no shards leaves the main table byte-for-byte unchanged`() {
        val lines = listOf(header, "a\t1", "b\t2")
        assertEquals(lines, CatalogueShards.merge(main, lines, emptyList(), header, keyOf))
    }

    @Test
    fun `shards are appended after the main file in the order given`() {
        val merged = CatalogueShards.merge(
            main,
            listOf(header, "a\t1"),
            listOf(
                "catalogue/dir/a-first.tsv" to listOf(header, "b\t2", "c\t3"),
                "catalogue/dir/b-second.tsv" to listOf(header, "d\t4"),
            ),
            header,
            keyOf,
        )
        assertEquals(listOf(header, "a\t1", "b\t2", "c\t3", "d\t4"), merged)
    }

    @Test
    fun `a key repeated across shards names both files`() {
        val error = assertFailsWith<IllegalArgumentException> {
            CatalogueShards.merge(
                main,
                listOf(header),
                listOf(
                    "catalogue/dir/a.tsv" to listOf(header, "x\t1"),
                    "catalogue/dir/b.tsv" to listOf(header, "x\t2"),
                ),
                header,
                keyOf,
            )
        }
        assertTrue("catalogue/dir/a.tsv" in error.message!! && "catalogue/dir/b.tsv" in error.message!!)
    }

    @Test
    fun `a key repeated between the main file and a shard names both files`() {
        val error = assertFailsWith<IllegalArgumentException> {
            CatalogueShards.merge(
                main,
                listOf(header, "x\t1"),
                listOf("catalogue/dir/a.tsv" to listOf(header, "x\t2")),
                header,
                keyOf,
            )
        }
        assertTrue(main in error.message!! && "catalogue/dir/a.tsv" in error.message!!)
    }

    @Test
    fun `a shard with a mismatched header fails and names the file`() {
        val error = assertFailsWith<IllegalArgumentException> {
            CatalogueShards.merge(
                main,
                listOf(header),
                listOf("catalogue/dir/bad.tsv" to listOf("key\tother", "x\t1")),
                header,
                keyOf,
            )
        }
        assertTrue("catalogue/dir/bad.tsv" in error.message!!)
    }

    @Test
    fun `a directory without shards reads exactly like the main file`() {
        val resource = "catalogue/official-sight-points.tsv"
        val expected = ClassPathResource(resource).inputStream.bufferedReader(Charsets.UTF_8).use { it.readLines() }
        val actual = CatalogueShards.readTable(resource, "catalogue/no-such-shard-dir", expected.first(), keyOf)
        assertEquals(expected, actual)
    }

    @Test
    fun `classpath resolver reads actual UTF-8 shards in filename order`() {
        val root = "fixtures/catalogue-shards"
        assertEquals(
            listOf(header, "a\tŁódź", "b\tMünchen", "c\t京都"),
            CatalogueShards.readTable("$root/main.tsv", "$root/ordered", header, keyOf),
        )
    }

    @Test
    fun `classpath resolver rejects duplicates across actual shard resources`() {
        val root = "fixtures/catalogue-shards"
        val error = assertFailsWith<IllegalArgumentException> {
            CatalogueShards.readTable("$root/main.tsv", "$root/duplicate", header, keyOf)
        }
        assertTrue("duplicate/first.tsv" in error.message.orEmpty())
        assertTrue("duplicate/second.tsv" in error.message.orEmpty())
    }

    @Test
    fun `classpath resolver rejects a wrong header in an actual shard`() {
        val root = "fixtures/catalogue-shards"
        val error = assertFailsWith<IllegalArgumentException> {
            CatalogueShards.readTable("$root/main.tsv", "$root/bad", header, keyOf)
        }
        assertTrue("bad/wrong.tsv" in error.message.orEmpty())
    }

    @Test
    fun `every catalogue TSV stays under the 512 KB data budget`() {
        val limit = 512L * 1024
        val files = PathMatchingResourcePatternResolver().getResources("classpath*:catalogue/**/*.tsv")
        assertTrue(files.isNotEmpty())
        val oversized = files.filter { it.contentLength() >= limit }.map { it.filename }
        assertTrue(oversized.isEmpty(), "Catalogue TSV over 512 KB: $oversized")
    }
}
