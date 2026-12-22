package io.tripventory.backend.observability

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.yaml.snakeyaml.Yaml

/** Checks which profile turns on ECS JSON, without starting a context (logging state is JVM-global). */
class LoggingProfileContractTest {
    private fun documents(resource: String): List<Map<String, Any?>> =
        Yaml().loadAll(javaClass.classLoader.getResourceAsStream(resource)!!.reader(Charsets.UTF_8))
            .map { @Suppress("UNCHECKED_CAST") (it as Map<String, Any?>) }

    @Suppress("UNCHECKED_CAST")
    private fun consoleFormat(doc: Map<String, Any?>): Any? =
        (((doc["logging"] as? Map<String, Any?>)?.get("structured") as? Map<String, Any?>)?.get("format") as? Map<String, Any?>)?.get("console")

    private fun profileOf(doc: Map<String, Any?>): String? =
        ((doc["spring"] as? Map<String, Any?>)?.get("config") as? Map<String, Any?>)
            ?.let { it["activate"] as? Map<String, Any?> }?.get("on-profile") as? String

    @Test
    fun ecsIsSwitchedOnOnlyByTheProdProfileDocument() {
        val docs = documents("application.yml")
        val ecsDocs = docs.filter { consoleFormat(it) != null }
        assertEquals(1, ecsDocs.size)
        assertEquals("prod", profileOf(ecsDocs.single()))
        assertEquals("ecs", consoleFormat(ecsDocs.single()))
        assertNull(consoleFormat(docs.first()), "the default document must keep the readable pattern")
    }

    @Test
    fun localProfileNeverSetsEcs() {
        documents("application-local.yml").forEach { assertNull(consoleFormat(it)) }
    }
}
