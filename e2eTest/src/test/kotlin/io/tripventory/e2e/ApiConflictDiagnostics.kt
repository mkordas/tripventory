package io.tripventory.e2e

import java.net.URI

/** Local test diagnostic only: bounded labels, never a request URL or payload. */
internal class ApiConflictDiagnostics {
    private val samples = ArrayDeque<String>()

    fun record(method: String, url: String) {
        val path = try {
            URI(url).rawPath
        } catch (_: java.net.URISyntaxException) {
            null
        }
        if (path == null || !path.startsWith("/api/v1/")) return
        val route = when (path) {
            "/api/v1/explore/state/history" -> "explore-history"
            "/api/v1/explore/state" -> "explore-state"
            "/api/v1/sync/mutations" -> "sync-mutations"
            "/api/v1/visits" -> "visits"
            else -> "other-api"
        }
        val safeMethod = when (method) {
            "GET", "POST", "PUT", "PATCH", "DELETE" -> method
            else -> "OTHER"
        }
        if (samples.size == 8) samples.removeFirst()
        samples.addLast("409 $safeMethod $route")
    }

    fun clear() = samples.clear()

    fun suffix(): String = if (samples.isEmpty()) "" else "\nRecent API conflicts: ${samples.joinToString(" | ")}"
}
