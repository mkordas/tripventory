package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.DevReloadState
import io.tripventory.shared.api.DevStatusDto
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json

private val devStatusJson = Json { ignoreUnknownKeys = true }
private val codespacesPreviewOrigin = Regex("https://[a-z0-9-]+-8081[.]app[.]github[.]dev(?:/preview/p[0-9]+-[a-f0-9]{40}-[a-f0-9]{32})?")
private val scopedPreviewUrl = Regex("https://[a-z0-9-]+-8081[.]app[.]github[.]dev/preview/(p[0-9]+-[a-f0-9]{40}-[a-f0-9]{32})")

internal fun isCodespacesPreviewUrl(baseUrl: String): Boolean =
    codespacesPreviewOrigin.matches(baseUrl.trimEnd('/'))

/** A generation belongs to exactly one deployed revision. Never reuse a previous tab's outbox. */
internal fun previewAccountNamespace(baseUrl: String): String? =
    scopedPreviewUrl.matchEntire(baseUrl.trimEnd('/'))?.groupValues?.get(1)?.let { "preview-$it" }

internal fun previewReferenceStorage(storage: io.tripventory.shared.offline.OfflineCacheStorage): io.tripventory.shared.offline.OfflineCacheStorage {
    val namespace = previewAccountNamespace(platformApiBaseUrl()) ?: return storage
    return object : io.tripventory.shared.offline.OfflineCacheStorage {
        override fun getStringOrNull(key: String) = storage.getStringOrNull("$namespace.$key")
        override fun putString(key: String, value: String) = storage.putString("$namespace.$key", value)
        override fun remove(key: String) = storage.remove("$namespace.$key")
    }
}

internal fun formatDevBuildLabel(status: DevStatusDto, maxBranchLength: Int = 28): String {
    val cleanBranch = status.branch.trim().ifEmpty { "local" }
    val branchDisplay = if (cleanBranch.length > maxBranchLength) {
        cleanBranch.take(maxBranchLength - 1) + "…"
    } else {
        cleanBranch
    }
    val rev = status.revision.trim().ifEmpty { "dev" }
    val dirtyMark = if (status.dirty) "*" else ""
    return "$branchDisplay @ $rev$dirtyMark"
}

internal fun shouldTriggerDevReload(initialBuildId: String?, incoming: DevStatusDto): Boolean =
    incoming.status == DevReloadState.READY &&
        !initialBuildId.isNullOrBlank() &&
        incoming.buildId.isNotBlank() &&
        incoming.buildId != initialBuildId

internal fun decodeDevStatusOrNull(rawJson: String): DevStatusDto? =
    runCatching { devStatusJson.decodeFromString<DevStatusDto>(rawJson) }.getOrNull()

private suspend fun fetchDevStatus(client: HttpClient, baseUrl: String): DevStatusDto? =
    runCatching { client.get("${baseUrl.trimEnd('/')}/api/v1/dev/status").body<DevStatusDto>() }.getOrNull()

/** Developer-only badge: its English labels are intentionally not localized (never shown to end users). */
@Composable
internal fun DevBuildBadge(
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    if (!enabled) return

    val baseUrl = remember { platformApiBaseUrl().trimEnd('/') }
    val isPreview = remember(baseUrl) { isCodespacesPreviewUrl(baseUrl) }
    val uriHandler = LocalUriHandler.current
    val httpClient = remember {
        HttpClient {
            install(HttpTimeout) { requestTimeoutMillis = 3000 }
            install(ContentNegotiation) {
                json(devStatusJson)
            }
        }
    }
    DisposableEffect(httpClient) { onDispose { httpClient.close() } }

    var status by remember { mutableStateOf<DevStatusDto?>(null) }
    var initialBuildId by remember { mutableStateOf<String?>(null) }
    var reconnecting by remember { mutableStateOf(false) }
    var reloading by remember { mutableStateOf(false) }
    var showErrorDialog by remember { mutableStateOf(false) }

    fun applyIncoming(next: DevStatusDto) {
        if (initialBuildId == null && next.buildId.isNotBlank()) {
            initialBuildId = next.buildId
        }
        status = next
        if (next.liveReloadEnabled && !reloading && shouldTriggerDevReload(initialBuildId, next)) {
            reloading = true
            platformReloadPage()
        }
    }

    val liveReloadEnabled = !isPreview && status?.liveReloadEnabled == true
    DisposableEffect(baseUrl, liveReloadEnabled, reloading) {
        if (!liveReloadEnabled || reloading) {
            onDispose { }
        } else {
            val close = platformSubscribeDevEvents(
                url = "$baseUrl/api/v1/dev/events",
                onMessage = { raw ->
                    decodeDevStatusOrNull(raw)?.let { incoming ->
                        reconnecting = false
                        applyIncoming(incoming)
                    }
                },
                onDisconnected = {
                    if (!reloading) reconnecting = true
                }
            )
            onDispose { close() }
        }
    }

    // Keep checking status even if a stream misses the restart or the next build event.
    LaunchedEffect(baseUrl, isPreview) {
        if (isPreview) {
            // Static, explicitly requested preview: no retries, polling or persistent event stream.
            fetchDevStatus(httpClient, baseUrl)?.let { status = it }
            return@LaunchedEffect
        }
        while (!reloading && status?.liveReloadEnabled != false) {
            val previous = status
            val polled = fetchDevStatus(httpClient, baseUrl)
            // Prefer a stream update that arrived while this request was in flight.
            if (previous === status && !reloading) {
                if (polled != null) {
                    reconnecting = false
                    applyIncoming(polled)
                } else if (previous != null) {
                    reconnecting = true
                }
            }
            delay(1500)
        }
    }

    val current = status ?: run {
        // Even when the backend is offline, let the owner reach the native stop control.
        if (isPreview) {
            TextButton(
                onClick = { uriHandler.openUri("https://github.com/codespaces") },
                modifier = modifier.testTag("manage-preview")
            ) { Text("Manage / stop") }
        }
        return
    }
    val isBusy = reloading || reconnecting || current.status == DevReloadState.REBUILDING
    val isError = !isBusy && current.status == DevReloadState.ERROR
    val dotColor = when {
        isError -> Color(0xFFC62828)
        isBusy -> Color(0xFFED6C02)
        else -> Color(0xFF2E7D32)
    }
    val statusSuffix = when {
        reloading -> "Reloading…"
        reconnecting -> "Reconnecting…"
        current.status == DevReloadState.REBUILDING -> current.message?.takeIf(String::isNotBlank) ?: "Rebuilding…"
        isError -> "Build failed"
        else -> null
    }
    val containerColor = when {
        isError -> MaterialTheme.colorScheme.errorContainer
        isBusy -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when {
        isError -> MaterialTheme.colorScheme.onErrorContainer
        isBusy -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.weight(1f, fill = false)
                .testTag("dev-build-badge")
                .then(
                    if (isError && !current.message.isNullOrBlank()) {
                        Modifier.clickable { showErrorDialog = true }
                    } else {
                        Modifier
                    }
                ),
            shape = RoundedCornerShape(999.dp),
            color = containerColor,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(10.dp),
                        strokeWidth = 1.5.dp,
                        color = dotColor
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
                Text(
                    text = "DEV",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = contentColor
                )
                Text(
                    text = formatDevBuildLabel(if (isPreview) current.copy(revision = current.revision.take(12)) else current),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (statusSuffix != null) {
                    Text(
                        text = "· $statusSuffix",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (isPreview) {
            TextButton(
                onClick = { uriHandler.openUri("https://github.com/codespaces") },
                modifier = Modifier.testTag("manage-preview")
            ) { Text("Manage / stop", style = MaterialTheme.typography.labelMedium) }
        }
    }

    if (showErrorDialog) {
        AlertDialog(
            onDismissRequest = { showErrorDialog = false },
            title = { Text("Local dev rebuild failed") },
            text = {
                Text(
                    text = current.message ?: "Check .local/demo/logs/ for build output.",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(onClick = { showErrorDialog = false }) { Text("Close") }
            }
        )
    }
}
