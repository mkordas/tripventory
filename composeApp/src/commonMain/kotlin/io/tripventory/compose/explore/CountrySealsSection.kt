package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.labelKey
import io.tripventory.compose.accent
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.icons.CountrySealEmblem
import io.tripventory.compose.icons.CountrySealMetadata
import io.tripventory.compose.icons.CountrySealTileState
import io.tripventory.compose.icons.rememberCountrySealCatalog
import io.tripventory.shared.api.CollectionDto
import io.tripventory.shared.api.CollectionMemberDto
import io.tripventory.shared.api.CollectionMembersPageDto
import io.tripventory.shared.api.MemberEvidenceItemDto
import io.tripventory.shared.domain.achievements.CountrySealTier
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal const val COUNTRY_SEAL_CODE_PREFIX = "COUNTRY_SEAL_"
internal const val COUNTRY_SEAL_EDITION = "2026-12-11"
internal const val COUNTRY_SEAL_MEMBER_PAGE_SIZE = 100
private const val COUNTRY_SEAL_MAX_MEMBERS = 249 // Once per canonical ISO-249 territory.

/** Filter modes for the Country Seals compact tile grid (TV-349). */
internal enum class CountrySealFilter { ALL, COMPLETED, WITHIN_REACH, REGIONS }

/** One Country Seal view item joining server progress with bundled emblem/region/scope metadata. */
internal data class CountrySealTileItem(
    val collectionId: String,
    val systemCode: String,
    val slug: String,
    val title: String,
    val collected: Int,
    val total: Int,
    val region: String,
    val scope: String,
    val metadata: CountrySealMetadata?,
    val editionToken: Long? = null,
) {
    val readKey get() = CountrySealReadKey(collectionId, editionToken, total, collected)

    val state: CountrySealTileState
        get() = when {
            total <= 0 -> CountrySealTileState.UNAVAILABLE
            collected >= total -> CountrySealTileState.COMPLETED
            collected > 0 -> CountrySealTileState.IN_PROGRESS
            else -> CountrySealTileState.NOT_STARTED
        }

    val isWithinReach: Boolean get() = total > 0 && collected > 0 && total - collected == 1
    val tier get() = if (total > 0) CountrySealTier.forMemberCount(total) else null
    val tpBonus: Int get() = tier?.trophyBonusTp ?: 0
}

/** Only stable collection identity is retained; mutable summaries are resolved from the current list. */
internal class CountrySealSelection(val collectionId: String, private val apiIdentity: Any) {
    fun resolve(api: Any, items: List<CountrySealTileItem>): CountrySealTileItem? =
        if (apiIdentity !== api) null else items.singleOrNull { it.collectionId == collectionId }
}

/** A changed edition/count invalidates an in-flight member list even for the same seal ID. */
internal data class CountrySealReadKey(
    val collectionId: String,
    val editionToken: Long?,
    val total: Int,
    val collected: Int,
)

/** Adaptive column count: 4 at 360 dp normal font, 3 when narrower or large text, 5–8 on wide desktop. */
internal fun countrySealColumns(maxWidthDp: Float, fontScale: Float): Int = when {
    fontScale >= 1.5f -> if (maxWidthDp >= 640f) 4 else 3
    maxWidthDp >= 960f -> 8
    maxWidthDp >= 800f -> 6
    maxWidthDp >= 640f -> 5
    maxWidthDp >= 320f -> 4
    else -> 3
}

/** Filters and orders seal tiles for the active chip. */
internal fun filterCountrySeals(items: List<CountrySealTileItem>, filter: CountrySealFilter): List<CountrySealTileItem> =
    when (filter) {
        CountrySealFilter.ALL, CountrySealFilter.REGIONS -> items
        CountrySealFilter.COMPLETED -> items.filter { it.state == CountrySealTileState.COMPLETED }
        CountrySealFilter.WITHIN_REACH -> items.filter { it.isWithinReach }
    }

private val REGION_ORDER = listOf("Europe", "Asia", "Africa", "Americas", "Oceania", "World")

private fun regionLabelKey(region: String): String = when (region) {
    "Europe" -> "country_seal.region.europe"
    "Asia" -> "country_seal.region.asia"
    "Africa" -> "country_seal.region.africa"
    "Americas" -> "country_seal.region.americas"
    "Oceania" -> "country_seal.region.oceania"
    else -> "country_seal.region.world"
}

private fun scopeLabelKey(scope: String): String = when (scope) {
    "editorial" -> "country_seal.scope.editorial"
    "geographic" -> "country_seal.scope.geographic"
    "language" -> "country_seal.scope.language"
    "organization" -> "country_seal.scope.organization"
    "sovereign subset" -> "country_seal.scope.sovereign_subset"
    else -> "country_seal.scope.editorial"
}

private fun stateLabelKey(state: CountrySealTileState): String = when (state) {
    CountrySealTileState.COMPLETED -> "country_seal.state.completed"
    CountrySealTileState.IN_PROGRESS -> "country_seal.state.in_progress"
    CountrySealTileState.NOT_STARTED -> "country_seal.state.not_started"
    CountrySealTileState.UNAVAILABLE -> "country_seal.state.unavailable"
}

private fun localizedSealTitle(strings: UiStrings, collection: CollectionDto): String =
    collection.nameKey?.let { key -> strings.text(key).takeIf { it != key } } ?: collection.name

/**
 * Compact adaptive Country Seals grid and detail dialog for Explore -> Collections (TV-349).
 * Reuses the `SYSTEM_SET` collections already fetched by `CollectionsCard` and loads member lists
 * and evidence on demand only when a seal tile is opened.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountrySealsSection(
    collections: List<CollectionDto>,
    api: TravelDataApi,
    modifier: Modifier = Modifier,
) {
    if (collections.isEmpty()) return
    val strings = LocalUiStrings.current
    val catalog = rememberCountrySealCatalog()
    var filter by remember { mutableStateOf(CountrySealFilter.ALL) }

    val items = remember(collections, catalog, strings) {
        collections
            .filter { it.systemCode?.startsWith(COUNTRY_SEAL_CODE_PREFIX) == true }
            .map { col ->
                val code = col.systemCode.orEmpty()
                val slug = code.removePrefix(COUNTRY_SEAL_CODE_PREFIX).lowercase()
                val meta = catalog[slug]
                CountrySealTileItem(
                    collectionId = col.id,
                    systemCode = code,
                    slug = slug,
                    title = localizedSealTitle(strings, col),
                    collected = col.visitedCount,
                    total = col.memberCount,
                    region = meta?.region ?: "World",
                    scope = meta?.scope ?: "editorial",
                    metadata = meta,
                    editionToken = col.editionToken,
                )
            }
            .sortedWith(
                compareBy<CountrySealTileItem> { REGION_ORDER.indexOf(it.region).let { idx -> if (idx < 0) Int.MAX_VALUE else idx } }
                    .thenBy { it.title }
            )
    }
    if (items.isEmpty()) return
    var selection by remember(api) { mutableStateOf<CountrySealSelection?>(null) }
    val currentSelection = selection
    val selectedItem = currentSelection?.resolve(api, items)
    LaunchedEffect(currentSelection, selectedItem) {
        // Clear a withdrawn seal or a retired API selection, never revive it later.
        if (currentSelection != null && selectedItem == null && selection === currentSelection) selection = null
    }
    val sectionFocus = LocalFocusManager.current
    val select: (CountrySealTileItem) -> Unit = {
        sectionFocus.clearFocus(force = true)
        selection = CountrySealSelection(it.collectionId, api)
    }

    val completedCount = remember(items) { items.count { it.state == CountrySealTileState.COMPLETED } }
    val filtered = remember(items, filter) { filterCountrySeals(items, filter) }
    val fontScale = LocalDensity.current.fontScale

    Column(
        modifier = modifier.fillMaxWidth().testTag("country-seals-section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = strings.text("country_seal.title"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = strings.text("country_seal.summary.progress", completedCount, items.size),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("country-seals-progress"),
            )
        }
        Text(
            text = strings.text("country_seal.subtitle"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // At 360 dp the four natural widths leave Regions alone on a second row.
            // Keep a balanced two-by-two rhythm, with labels allowed to wrap at large text.
            val balanced = maxWidth < 340.dp || (fontScale >= 1.5f && maxWidth < 560.dp)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                maxItemsInEachRow = if (balanced) 2 else Int.MAX_VALUE,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val chips = listOf(
                    CountrySealFilter.ALL to "country_seal.filter.all",
                    CountrySealFilter.COMPLETED to "country_seal.filter.completed",
                    CountrySealFilter.WITHIN_REACH to "country_seal.filter.within_reach",
                    CountrySealFilter.REGIONS to "country_seal.filter.regions",
                )
                chips.forEach { (mode, key) ->
                    FilterChip(
                        selected = filter == mode,
                        onClick = { filter = mode },
                        label = { Text(strings.text(key), style = MaterialTheme.typography.labelMedium) },
                        modifier = Modifier.then(if (balanced) Modifier.weight(1f) else Modifier)
                            .testTag("country-seal-filter-${mode.name.lowercase()}"),
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            Text(
                text = strings.text("country_seal.detail.empty_filter"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val columns = countrySealColumns(maxWidth.value, fontScale)
                if (filter == CountrySealFilter.REGIONS) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        REGION_ORDER.forEach { region ->
                            val group = filtered.filter { it.region == region }
                            if (group.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = strings.text(regionLabelKey(region)),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    SealGrid(group, columns, onSelect = select)
                                }
                            }
                        }
                    }
                } else {
                    SealGrid(filtered, columns, onSelect = select)
                }
            }
        }
    }

    selectedItem?.let { item ->
        // The current selection and exact edition/progress own the pending read scope.
        key(currentSelection, item.readKey) {
            CountrySealDetailDialog(
                item = item,
                api = api,
                onDismiss = { selection = null },
            )
        }
    }
}

@Composable
internal fun SealGrid(
    items: List<CountrySealTileItem>,
    columns: Int,
    onSelect: (CountrySealTileItem) -> Unit,
) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(columns).forEach { row ->
            if (largeText) {
                EqualHeightSealRow(row, columns, onSelect)
            } else Row(
                // Match the tallest real title in this row, including uncapped large text.
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                row.forEach { item ->
                    CountrySealTile(
                        item = item,
                        onClick = { onSelect(item) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                repeat(columns - row.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * At large text the intrinsic height can under-measure the actual title/progress.
 * Measure the same natural tile content at its final column width, then place only
 * the displayed tiles at the tallest actual height. No probe exposes an action tag.
 */
@Composable
private fun EqualHeightSealRow(
    items: List<CountrySealTileItem>,
    columns: Int,
    onSelect: (CountrySealTileItem) -> Unit,
) {
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        check(constraints.hasBoundedWidth)
        val gap = 8.dp.roundToPx()
        val available = (constraints.maxWidth - gap * (columns - 1)).coerceAtLeast(0)
        val widths = IntArray(columns) { index -> available / columns + if (index < available % columns) 1 else 0 }
        val naturalHeight = items.indices.maxOf { index ->
            subcompose("measure-$index") {
                CountrySealTile(items[index], onClick = {}, measureOnly = true)
            }.single().measure(Constraints.fixedWidth(widths[index])).height
        }
        val height = naturalHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
        val displayed = items.indices.map { index ->
            subcompose("display-$index") {
                CountrySealTile(items[index], onClick = { onSelect(items[index]) })
            }.single().measure(Constraints.fixed(widths[index], height))
        }
        layout(constraints.maxWidth, height) {
            var x = 0
            displayed.forEachIndexed { index, tile ->
                tile.placeRelative(x, 0)
                x += widths[index] + gap
            }
        }
    }
}

@Composable
private fun CountrySealTile(
    item: CountrySealTileItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    measureOnly: Boolean = false,
) {
    val strings = LocalUiStrings.current
    val state = item.state
    val completed = state == CountrySealTileState.COMPLETED
    val stateText = strings.text(stateLabelKey(state))
    val a11yText = strings.text("country_seal.a11y.tile", item.title, item.collected, item.total, stateText)
    val bgColor = when (state) {
        CountrySealTileState.COMPLETED -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        CountrySealTileState.IN_PROGRESS -> MaterialTheme.colorScheme.surfaceContainerLow
        CountrySealTileState.NOT_STARTED -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.72f)
        CountrySealTileState.UNAVAILABLE -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.45f)
    }
    val borderColor = when (state) {
        CountrySealTileState.COMPLETED -> TripventorySemanticColors.success.copy(alpha = 0.65f)
        CountrySealTileState.IN_PROGRESS -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        CountrySealTileState.NOT_STARTED -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        CountrySealTileState.UNAVAILABLE -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
    }
    val countColor = if (completed) TripventorySemanticColors.success else MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .widthIn(min = 48.dp)
            .heightIn(min = 96.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(if (measureOnly) Modifier.clearAndSetSemantics {} else Modifier
                .clickable(onClick = onClick)
                .testTag("country-seal-tile-${item.slug}")
                .semantics(mergeDescendants = true) {
                    contentDescription = a11yText
                    stateDescription = stateText
                }),
    ) {
        val contentSize = if (measureOnly) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
        Box(modifier = contentSize.padding(horizontal = 4.dp, vertical = 8.dp)) {
            Column(
                modifier = contentSize,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                CountrySealEmblem(
                    metadata = item.metadata,
                    state = state,
                    size = 44.dp,
                )
                val largeText = LocalDensity.current.fontScale >= 1.5f
                Text(
                    text = item.title,
                    // Use the entire admitted column for centered large text, rather
                    // than a narrower intrinsic paragraph. This also keeps semantics'
                    // reconstructed layout and the actual measured width consistent.
                    modifier = if (largeText) Modifier.fillMaxWidth() else Modifier,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = if (largeText) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                // Keep progress at the same baseline even when adjacent names wrap.
                Spacer(if (measureOnly) Modifier.height(0.dp) else Modifier.weight(1f))
                Text(
                    text = if (state == CountrySealTileState.UNAVAILABLE) {
                        strings.text("country_seal.state.unavailable")
                    } else {
                        "${item.collected}/${item.total}"
                    },
                    modifier = if (largeText) Modifier.fillMaxWidth() else Modifier,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = countColor,
                    textAlign = TextAlign.Center,
                )
            }
            if (completed) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(TripventorySemanticColors.success),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

/** One dialog-owned, on-demand read. A retry retires the failure immediately,
 * and no second tap can schedule another request while the first is running. */
internal class CountrySealMemberRead(private val expected: CountrySealReadKey) {
    var members by mutableStateOf<List<CollectionMemberDto>?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    private var reading = false

    fun beginRetry(): Boolean {
        if (reading || !failed) return false
        members = null
        failed = false
        return true
    }

    suspend fun load(read: suspend (cursor: String?) -> CollectionMembersPageDto) {
        if (reading) return
        reading = true
        members = null
        failed = false
        try {
            val result = cancellableRunCatching { readAll(read) }
            // Some transports may return even after their owner has been retired.
            currentCoroutineContext().ensureActive()
            result.onSuccess { loaded -> members = loaded }.onFailure { failed = true }
        } finally {
            reading = false
        }
    }

    private suspend fun readAll(read: suspend (String?) -> CollectionMembersPageDto): List<CollectionMemberDto> {
        require(expected.total in 1..COUNTRY_SEAL_MAX_MEMBERS)
        val maxPages = (expected.total + COUNTRY_SEAL_MEMBER_PAGE_SIZE - 1) / COUNTRY_SEAL_MEMBER_PAGE_SIZE
        val loaded = mutableListOf<CollectionMemberDto>()
        val ids = mutableSetOf<String>()
        val cursors = mutableSetOf<String>()
        var cursor: String? = null
        var edition = expected.editionToken
        repeat(maxPages) {
            val page = read(cursor)
            currentCoroutineContext().ensureActive()
            // Each server page binds row_version and rows in REPEATABLE READ; the
            // cursor also carries that token. Older summaries without a token bind
            // to the first authoritative server page, never mix editions.
            if (edition == null) edition = page.editionToken
            check(page.editionToken == edition)
            check(page.items.isNotEmpty() && page.items.size <= COUNTRY_SEAL_MEMBER_PAGE_SIZE)
            check(page.items.all { ids.add(it.geoEntityId) })
            loaded += page.items
            check(loaded.size <= expected.total)
            val next = page.nextCursor
            if (next == null) {
                check(loaded.size == expected.total && loaded.count { it.visited } == expected.collected)
                return loaded.toList()
            }
            check(page.items.size == COUNTRY_SEAL_MEMBER_PAGE_SIZE && loaded.size < expected.total)
            check(next.isNotBlank() && cursors.add(next))
            cursor = next
        }
        error("Incomplete seal membership")
    }
}

@Composable
private fun CountrySealDetailDialog(
    item: CountrySealTileItem,
    api: TravelDataApi,
    onDismiss: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val memberRead = remember(item.readKey) { CountrySealMemberRead(item.readKey) }
    val members = memberRead.members
    val scope = rememberCoroutineScope()
    var evidenceById by remember(item.collectionId) { mutableStateOf<Map<String, MemberEvidenceItemDto>>(emptyMap()) }
    var showEvidence by remember(item.collectionId) { mutableStateOf(false) }
    var evidenceFailed by remember(item.collectionId) { mutableStateOf(false) }
    var evidenceLoading by remember(item.collectionId) { mutableStateOf(false) }
    var evidenceAttempt by remember(item.collectionId) { mutableStateOf(0) }

    // Largest current seal has 84 members: ordinarily one atomic page. Future
    // larger ISO-249 groups use at most three pages of the same verified edition.
    suspend fun readMembers() = memberRead.load { cursor ->
        api.collectionMembersPage(item.collectionId, cursor = cursor, query = "", limit = COUNTRY_SEAL_MEMBER_PAGE_SIZE)
    }
    LaunchedEffect(memberRead) { readMembers() }
    LaunchedEffect(item.collectionId, showEvidence, members, evidenceAttempt) {
        evidenceById = emptyMap()
        evidenceFailed = false
        evidenceLoading = false
        if (!showEvidence) return@LaunchedEffect
        val visitedIds = members.orEmpty().filter { it.visited }.map { it.geoEntityId }.distinct()
        if (visitedIds.isEmpty()) return@LaunchedEffect
        evidenceLoading = true
        val result = cancellableRunCatching {
            // The evidence endpoint admits at most 50 IDs; the largest published
            // seal has 84 members. Every actual requested ID needs a response.
            visitedIds.chunked(50).flatMap { ids -> api.memberEvidence(ids, seal = true).items }
        }
        currentCoroutineContext().ensureActive()
        result.onSuccess { rows ->
            val returned = rows.associateBy { it.geoEntityId }
            if (rows.size == visitedIds.size && returned.keys == visitedIds.toSet()) evidenceById = returned
            else evidenceFailed = true
        }
            .onFailure { evidenceFailed = true }
        evidenceLoading = false
    }

    val tier = item.tier
    val tierColor = tier?.accent() ?: MaterialTheme.colorScheme.primary
    val completed = item.state == CountrySealTileState.COMPLETED

    val parentFocus = LocalFocusManager.current
    // The app's SelectionContainer and the dialog have distinct layout roots on Web.
    // Registering modal text with the parent selection registrar crashes a real retry
    // click with "layouts are not part of the same hierarchy" (same as BoardRadarDialog).
    DisableSelection { AlertDialog(
        onDismissRequest = { parentFocus.clearFocus(force = true); onDismiss() },
        modifier = Modifier.testTag("country-seal-detail"),
        title = {
            val focus = LocalFocusManager.current
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = { focus.clearFocus(force = true); onDismiss() },
                        modifier = Modifier.size(48.dp).testTag("country-seal-detail-close")) {
                        Icon(Icons.Filled.Close, contentDescription = strings.text("country_seal.detail.close"))
                    }
                }
                CountrySealEmblem(metadata = item.metadata, state = item.state, size = 64.dp)
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                if (tier != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = tierColor.copy(alpha = 0.16f),
                    ) {
                        val tierLabel = strings.text(tier.labelKey())
                        Text(
                            text = strings.text(
                                if (completed) "country_seal.detail.tp_bonus" else "country_seal.detail.tp_on_completion",
                                item.tpBonus,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = tierColor,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag("country-seal-detail-bonus")
                                .semantics { stateDescription = tierLabel },
                        )
                    }
                }
            }
        },
        text = {
            val focus = LocalFocusManager.current
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (completed) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (completed) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                tint = TripventorySemanticColors.success,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = strings.text("country_seal.detail.collected_format", item.collected, item.total),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (completed) TripventorySemanticColors.success else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                Text(
                    text = strings.text(
                        "country_seal.detail.edition_scope",
                        strings.text(scopeLabelKey(item.scope)),
                        COUNTRY_SEAL_EDITION,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider()
                Text(
                    text = strings.text("country_seal.detail.countries_heading"),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                val loaded = members
                if (memberRead.failed) {
                    Text(strings.text(UiText.GENERIC_ERROR), modifier = Modifier.testTag("country-seal-detail-error"))
                    TextButton(
                        onClick = {
                            // Release the dialog's retiring focus target and issue the owner-scoped
                            // read directly, rather than relying on an effect key being recomposed.
                            focus.clearFocus(force = true)
                            if (memberRead.beginRetry()) scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                readMembers()
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("country-seal-detail-retry"),
                    ) { Text(strings.text(UiText.STATE_RETRY)) }
                } else if (loaded == null) {
                    LoadingState(tag = "country-seal-detail-loading")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        loaded.forEach { member ->
                            val evidence = evidenceById[member.geoEntityId]
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (member.visited) TripventorySemanticColors.success
                                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (member.visited) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.surface,
                                            modifier = Modifier.size(13.dp),
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = member.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (member.visited) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                    val detailText = when {
                                        !member.visited -> strings.text("country_seal.detail.missing")
                                        evidence != null -> evidence.primary?.title
                                            ?: strings.text("country_seal.state.unavailable")
                                        else -> null
                                    }
                                    detailText?.let {
                                        Text(
                                            text = it,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (evidenceLoading) LoadingState(tag = "country-seal-evidence-loading")
                    if (evidenceFailed) {
                        Text(strings.text(UiText.GENERIC_ERROR), modifier = Modifier.testTag("country-seal-evidence-error"))
                        TextButton(onClick = { focus.clearFocus(force = true); evidenceAttempt++ },
                            modifier = Modifier.testTag("country-seal-evidence-retry")) {
                            Text(strings.text(UiText.STATE_RETRY))
                        }
                    }
                    if (loaded.any { it.visited } && !showEvidence) {
                        Spacer(modifier = Modifier.height(2.dp))
                        TextButton(
                            onClick = { focus.clearFocus(force = true); showEvidence = true },
                            modifier = Modifier.fillMaxWidth().testTag("country-seal-why-counts"),
                        ) {
                            Text(strings.text("country_seal.detail.why_counts"))
                        }
                    }
                }
            }
        },
        confirmButton = {
            val focus = LocalFocusManager.current
            TextButton(onClick = { focus.clearFocus(force = true); onDismiss() }) {
                Text(strings.text("country_seal.detail.close"))
            }
        },
    ) }
}
