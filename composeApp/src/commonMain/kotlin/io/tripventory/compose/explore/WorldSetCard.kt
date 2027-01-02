package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilledTonalIconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.CountryFlag
import io.tripventory.shared.api.CountryItemDto
import kotlin.math.roundToInt
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextEvidence
import io.tripventory.compose.UiTextExperience
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.accent
import io.tripventory.compose.platformIsDevEnvironment
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.api.EvidenceTargetDto
import io.tripventory.shared.api.MemberEvidenceItemDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.experience.ExperienceFitEvaluator
import io.tripventory.shared.experience.TravelerInterestPreset
import io.tripventory.shared.experience.evaluateCombined
import io.tripventory.shared.explore.UnescoKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/** One member preview row inside an expanded [WorldSetCard]. */
internal data class WorldSetMemberPreview(
    val label: String,
    val detail: String? = null,
    val visited: Boolean = false,
    /** Canonical entity id; when set (and the card has `onOpenMember`) the row opens its entity card with 1-tap check-in. */
    val entityId: String? = null,
    val unescoKind: UnescoKind? = null,
    val artKey: String? = null,
    val categoryCode: String? = null,
    val worldSetCodes: List<String> = emptyList(),
    val entityType: String = "ATTRACTION",
    val thumbnailCategoryCode: String? = null,
    val rank: Int? = null,
    val relatedUnescoKind: UnescoKind? = null,
    val relatedUnescoRefs: List<String> = emptyList(),
    val relatedUnescoLabels: Map<String, String> = emptyMap(),
    val countryName: String? = null,
    val score: io.tripventory.shared.api.SightScore? = null,
)

/** Summary model for a curated collectible World Set card on Explore. */
internal data class WorldSetSummary(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val collected: Int,
    val total: Int,
    val category: CollectibleCategory,
    val accentTier: RarityTier? = null,
    val members: List<WorldSetMemberPreview> = emptyList(),
    val actionLabel: String? = null,
    val progressPartial: Boolean = false,
) {
    fun fraction(): Float = if (total <= 0) 0f else (collected.toFloat() / total).coerceIn(0f, 1f)
}

/** Members shown per page in an expanded [WorldSetCard]; larger sets (UNESCO, 1,273) page with *Show more*. */
internal const val WORLD_SET_PAGE_SIZE = 30

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorldSetCard(
    summary: WorldSetSummary,
    onAction: (() -> Unit)? = null,
    onOpenMember: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    onBrowseUnesco: ((UnescoKind?) -> Unit)? = null,
    countriesByName: Map<String, CountryItemDto> = emptyMap(),
    onBrowseSystemSet: ((SetMemberFilter) -> Unit)? = null,
    personalInterests: Set<TravelerInterestPreset> = emptySet(),
    preferredCurrency: String? = null,
    onTogglePersonalInterest: ((TravelerInterestPreset) -> Unit)? = null,
    api: TravelDataApi? = null,
    collectionId: String? = null,
    evidenceReloadKey: Int = 0,
    evidenceReturnMemory: EvidenceReturnMemory? = null,
    onOpenEvidenceTarget: ((EvidenceTargetDto, EvidenceReturnContext) -> Unit)? = null,
    returnRoute: AppRoute? = null,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var expanded by remember(summary.id) { mutableStateOf(false) }
    // Dev-only fixed public set IDs and boolean state, no user/catalogue payloads.
    val traceDisclosure = platformIsDevEnvironment() &&
        (summary.id == "unesco-sights" || summary.id == "unesco-heritage")
    if (traceDisclosure) {
        LaunchedEffect(summary.id, expanded) {
            println("TV_WORLD_DISCLOSURE_STATE ${summary.id} expanded=$expanded")
        }
    }
    var pageIndex by remember(summary.id) { mutableStateOf(0) }
    val restoredSheet = remember(summary.id) { BringIntoViewRequester() }
    var restoreMember by remember(summary.id) { mutableStateOf<String?>(null) }
    val pageStart = remember(summary.id) { BringIntoViewRequester() }
    var scrollToPage by remember(summary.id) { mutableStateOf(false) }
    var selectedKind by remember(summary.id) { mutableStateOf<UnescoKind?>(null) }
    val classified = summary.id == "unesco-heritage" && summary.members.any { it.unescoKind != null }
    val filteredMembers = remember(summary.members, selectedKind) {
        if (selectedKind == null) summary.members else summary.members.filter { it.unescoKind == selectedKind }
    }
    val currentPage = pageIndex.coerceIn(0, (filteredMembers.size - 1).coerceAtLeast(0) / WORLD_SET_PAGE_SIZE)
    val offset = currentPage * WORLD_SET_PAGE_SIZE
    val pageMembers = remember(filteredMembers, offset) {
        filteredMembers.subList(offset, (offset + WORLD_SET_PAGE_SIZE).coerceAtMost(filteredMembers.size))
    }
    var relatedExpandedId by remember(summary.id, currentPage, selectedKind, expanded) { mutableStateOf<String?>(null) }
    var evidenceOpenId by remember(summary.id) { mutableStateOf<String?>(null) }
    var evidenceByEntity by remember(summary.id, api, evidenceReloadKey) { mutableStateOf<Map<String, MemberEvidenceItemDto>>(emptyMap()) }
    var evidenceLoading by remember(summary.id, api) { mutableStateOf(false) }
    var evidenceFailed by remember(summary.id, api) { mutableStateOf(false) }
    var evidenceRetry by remember(summary.id) { mutableStateOf(0) }
    var otherSourcesExpandedFor by remember(summary.id, evidenceReloadKey) { mutableStateOf<Set<String>>(emptySet()) }
    var loadingOthersFor by remember(summary.id) { mutableStateOf<String?>(null) }
    var receiptOpen by remember(summary.id) { mutableStateOf(false) }
    var fitDialogMember by remember(summary.id) { mutableStateOf<WorldSetMemberPreview?>(null) }
    var fitDialogGlobal by remember(summary.id) { mutableStateOf(false) }
    val toggleRelated: (String) -> Unit = { id ->
        relatedExpandedId = if (relatedExpandedId == id) null else id
    }
    val visibleVisitedIds = remember(pageMembers) {
        pageMembers.filter { it.visited }.mapNotNull { it.entityId }.distinct()
    }
    LaunchedEffect(summary.id, evidenceReturnMemory, filteredMembers) {
        val context = evidenceReturnMemory?.peekRestore() ?: return@LaunchedEffect
        if (context.setId != summary.id) return@LaunchedEffect
        if (evidenceReturnMemory.consumeReceiptForSet(summary.id)) {
            receiptOpen = true
            return@LaunchedEffect
        }
        val memberIdx = filteredMembers.indexOfFirst { it.entityId == context.memberEntityId }
        if (memberIdx < 0) return@LaunchedEffect
        val restored = evidenceReturnMemory.consumeRestoreForSet(summary.id) ?: return@LaunchedEffect
        expanded = true
        evidenceOpenId = restored
        restoreMember = restored
        pageIndex = memberIdx / WORLD_SET_PAGE_SIZE
    }
    LaunchedEffect(api, summary.id, expanded, visibleVisitedIds, evidenceReloadKey, evidenceRetry) {
        if (!expanded || api == null || visibleVisitedIds.isEmpty()) return@LaunchedEffect
        evidenceLoading = true
        evidenceFailed = false
        try {
            val response = api.memberEvidence(visibleVisitedIds)
            currentCoroutineContext().ensureActive()
            evidenceByEntity = evidenceByEntity + response.items.associateBy { it.geoEntityId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            evidenceFailed = true
        }
        evidenceLoading = false
    }
    LaunchedEffect(currentPage, expanded, scrollToPage) {
        if (expanded && scrollToPage && pageMembers.isNotEmpty()) {
            pageStart.bringIntoView()
            scrollToPage = false
        }
    }
    val tint = summary.accentTier?.accent() ?: MaterialTheme.colorScheme.primary

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = modifier.fillMaxWidth().testTag("world-set-${summary.id}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(tint.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (summary.id == "unesco-sights") {
                        Icon(CollectibleEmblems.WorldIcons, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                    } else {
                        CollectibleEmblem(
                            category = summary.category,
                            tint = tint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Text(
                    text = summary.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (summary.members.isNotEmpty()) {
                    val actionLabel = strings.text(if (expanded) UiTextWorld.EXPLORE_SET_HIDE_MEMBERS else UiTextWorld.EXPLORE_SET_SHOW_MEMBERS)
                    IconButton(
                        onClick = {
                            if (traceDisclosure) println("TV_WORLD_DISCLOSURE_CALLBACK ${summary.id} before=$expanded")
                            focus.clearFocus(force = true)
                            expanded = !expanded
                            if (traceDisclosure) println("TV_WORLD_DISCLOSURE_CALLBACK ${summary.id} after=$expanded")
                        },
                        modifier = Modifier.testTag("world-set-toggle-${summary.id}").semantics {
                            contentDescription = actionLabel
                        }
                    ) {
                        Icon(
                            if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            summary.subtitle?.let { subtitle ->
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().testTag("world-set-description-${summary.id}"))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                val countStyle = MaterialTheme.typography.headlineSmall
                val count = buildAnnotatedString {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface,
                        fontSize = countStyle.fontSize, fontWeight = FontWeight.Bold)) { append(summary.collected.toString()) }
                    append(" / ${summary.total}")
                }
                val progressDescription = if (summary.progressPartial)
                    strings.text(io.tripventory.compose.UiTextAviation.CROWN_KNOWN_PROGRESS, summary.collected, summary.total)
                else strings.text(UiTextWorld.EXPLORE_SET_PROGRESS, summary.collected, summary.total)
                Text(if (summary.progressPartial) androidx.compose.ui.text.AnnotatedString(progressDescription) else count,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics {
                        stateDescription = progressDescription
                    }.testTag("world-set-progress-${summary.id}"))
                if (!summary.progressPartial) Text("${(summary.fraction() * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (summary.collected == 0) MaterialTheme.colorScheme.onSurfaceVariant else tint)
            }
            if (!summary.progressPartial) WorldSetProgressBar(summary.fraction(), tint)
            io.tripventory.compose.wrapped.MotionShareAction(
                visible = io.tripventory.shared.domain.motion.MotionShareEligibility.setProgress(
                    summary.collected, summary.id, collectionId,
                ),
                labelKey = io.tripventory.compose.wrapped.MotionShareLabels.SET,
                testTag = "world-set-share-${summary.id}",
                launch = io.tripventory.compose.wrapped.setStory(collectionId ?: summary.id),
            )

            if (classified && expanded) {
                val counts = remember(summary.members) {
                    summary.members.groupBy { it.unescoKind }.mapValues { (_, rows) -> rows.count { it.visited } to rows.size }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val normalFont = LocalDensity.current.fontScale <= 1.3f
                    val compact = normalFont && maxWidth >= 280.dp && maxWidth < 640.dp
                    val columns = if (normalFont && maxWidth >= 280.dp) 3 else 1
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        UnescoKind.entries.chunked(columns).forEach { group ->
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp)) {
                                group.forEach { kind ->
                                    val (collected, total) = counts[kind] ?: (0 to 0)
                                    val selected = selectedKind == kind
                                    val color = kind.tint()
                                    Surface(
                                        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .selectable(selected = selected, role = Role.Tab) {
                                                focus.clearFocus(force = true)
                                                selectedKind = if (selected) null else kind
                                                expanded = true
                                                pageIndex = 0
                                            }.testTag("unesco-filter-${kind.name.lowercase()}"),
                                        color = color.copy(alpha = if (selected) 0.18f else 0.06f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = if (selected) BorderStroke(1.dp, color.copy(alpha = 0.75f)) else null
                                    ) {
                                        Column(Modifier.padding(horizontal = if (compact) 6.dp else 10.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                            horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start) {
                                            if (compact) {
                                                UnescoKindIcon(kind, Modifier.size(18.dp))
                                                Text(strings.text(kind.labelKey()), style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                                Text("$collected / $total", style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            } else {
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    UnescoKindIcon(kind, Modifier.size(20.dp))
                                                    Text(strings.text(kind.labelKey()), modifier = Modifier.weight(1f),
                                                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                                    Text("$collected / $total", style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant, softWrap = false)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                val unknownCount = counts[null]?.second ?: 0
                if (unknownCount > 0) Text("${strings.text(UiTextWorld.UNESCO_UNKNOWN)} · $unknownCount", style = MaterialTheme.typography.labelSmall)
            }
            if (onBrowseSystemSet != null) {
                ExploreSetMapActions(summary.id, onBrowseSystemSet)
            }
            val canShowReceipt = api != null && collectionId != null && summary.total > 0 && summary.collected == summary.total
            val hasActions = (classified && ((expanded && selectedKind != null) || onBrowseUnesco != null)) ||
                (onAction != null && summary.actionLabel != null) ||
                onTogglePersonalInterest != null || canShowReceipt
            val showTopPager = expanded && filteredMembers.size > WORLD_SET_PAGE_SIZE
            val topPager: @Composable (Modifier) -> Unit = { pagerModifier ->
                CollectionPageControls(
                    offset = offset,
                    count = pageMembers.size,
                    total = filteredMembers.size,
                    previousTag = "world-set-previous-${summary.id}",
                    nextTag = "world-set-more-${summary.id}",
                    onPrevious = if (currentPage > 0) ({
                        focus.clearFocus(force = true)
                        pageIndex = currentPage - 1
                        scrollToPage = false
                    }) else null,
                    modifier = pagerModifier,
                    onNext = if (offset + pageMembers.size < filteredMembers.size) ({
                        focus.clearFocus(force = true)
                        pageIndex = currentPage + 1
                        scrollToPage = false
                    }) else null
                )
            }
            if (hasActions) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.Start),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (classified && expanded && selectedKind != null) TextButton(
                        onClick = { focus.clearFocus(force = true); selectedKind = null; pageIndex = 0 }
                    ) { Text(strings.text(UiTextWorld.UNESCO_ALL)) }
                    if (classified && onBrowseUnesco != null) TextButton(
                        onClick = { focus.clearFocus(force = true); onBrowseUnesco(if (expanded) selectedKind else null) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.testTag("unesco-browse-explore")
                    ) { Text(strings.text(UiTextWorld.UNESCO_BROWSE), style = MaterialTheme.typography.labelMedium) }
                    if (onAction != null && summary.actionLabel != null) TextButton(
                        onClick = onAction,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.testTag("world-set-action-${summary.id}")
                    ) { Text(summary.actionLabel, style = MaterialTheme.typography.labelMedium) }
                    if (onTogglePersonalInterest != null) PersonalFitAdjustEmblem(
                        activeCount = personalInterests.size,
                        tag = "world-set-personal-fit-${summary.id}",
                    ) { fitDialogGlobal = true }
                    if (canShowReceipt) TextButton(
                        onClick = { focus.clearFocus(force = true); receiptOpen = !receiptOpen },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("world-set-receipt-${summary.id}"),
                    ) { Text(strings.text(UiTextEvidence.RECEIPT_OPEN), style = MaterialTheme.typography.labelMedium) }
                    if (showTopPager) topPager(Modifier)
                }
            }
            if (receiptOpen && canShowReceipt && api != null && collectionId != null) {
                SetCompletionReceiptSheet(
                    api = api,
                    collectionId = collectionId,
                    setTitle = summary.title,
                    reloadKey = evidenceReloadKey,
                    onOpenTarget = { target ->
                        onOpenEvidenceTarget?.invoke(
                            target,
                            EvidenceReturnContext(returnRoute ?: AppRoute.Explore("collections"), setId = summary.id),
                        )
                    },
                    onClose = { receiptOpen = false },
                )
            }

            if (expanded && summary.members.isNotEmpty()) {
                if (!hasActions) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                if (!hasActions && showTopPager) topPager(Modifier.fillMaxWidth())
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= 840.dp) 2 else 1
                    // SubcomposeLayout cannot answer the parent row’s intrinsic height query.
                    val compactRelatedLayout = (if (columns == 2) (maxWidth - 8.dp) / 2 else maxWidth) < 460.dp
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        pageMembers.chunked(columns).forEachIndexed { index, group ->
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).let { if (index == 0) it.bringIntoViewRequester(pageStart) else it },
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                group.forEach { member ->
                                    key(member.entityId ?: member.label) {
                                        WorldSetMemberRow(
                                            member, summary, onOpenMember, Modifier.weight(1f).fillMaxHeight(),
                                            relatedExpanded = member.entityId != null && member.entityId == relatedExpandedId,
                                            onToggleRelated = { member.entityId?.let(toggleRelated) },
                                            countriesByName = countriesByName,
                                            personalInterests = personalInterests,
                                            onOpenPersonalFit = if (onTogglePersonalInterest != null && member.score != null) {
                                                { fitDialogMember = member }
                                            } else null,
                                            compactRelatedLayout = compactRelatedLayout,
                                            evidenceOpen = member.entityId != null && member.entityId == evidenceOpenId,
                                            onToggleEvidence = if (api != null && member.visited && member.entityId != null) {
                                                {
                                                    focus.clearFocus(force = true)
                                                    val id = member.entityId
                                                    evidenceOpenId = if (evidenceOpenId == id) null else id
                                                }
                                            } else null,
                                        )
                                    }
                                }
                                if (group.size < columns) Box(Modifier.weight(1f))
                            }
                            group.firstOrNull { it.entityId != null && it.entityId == relatedExpandedId &&
                                it.unescoKind == null && it.relatedUnescoKind != null && it.relatedUnescoRefs.isNotEmpty() }?.let { member ->
                                RelatedUnescoDetails(
                                    member.label, member.relatedUnescoRefs, member.relatedUnescoLabels,
                                    "world-${summary.id}-${member.entityId}",
                                    onClose = { toggleRelated(requireNotNull(member.entityId)) },
                                    kind = member.relatedUnescoKind
                                )
                            }
                            group.firstOrNull { it.entityId != null && it.entityId == evidenceOpenId }?.let { member ->
                                val memberId = requireNotNull(member.entityId)
                                LaunchedEffect(memberId, restoreMember, evidenceByEntity[memberId], evidenceFailed) {
                                    if (restoreMember == memberId && (memberId in evidenceByEntity || evidenceFailed)) {
                                        restoredSheet.bringIntoView()
                                        restoreMember = null
                                    }
                                }
                                MemberEvidenceSheet(
                                    modifier = Modifier.bringIntoViewRequester(restoredSheet),
                                    memberName = member.label,
                                    entityId = memberId,
                                    evidence = evidenceByEntity[memberId],
                                    loading = evidenceLoading && evidenceByEntity[memberId] == null,
                                    failed = evidenceFailed && evidenceByEntity[memberId] == null,
                                    otherSourcesExpanded = memberId in otherSourcesExpandedFor,
                                    loadingOthers = loadingOthersFor == memberId,
                                    onLoadOtherSources = {
                                        otherSourcesExpandedFor = otherSourcesExpandedFor + memberId
                                        if (api != null && evidenceByEntity[memberId]?.otherSources.isNullOrEmpty()) {
                                            scope.launch {
                                                loadingOthersFor = memberId
                                                try {
                                                    val detailed = api.memberEvidence(listOf(memberId), includeOtherSources = true)
                                                    detailed.items.firstOrNull { it.geoEntityId == memberId }?.let { updated ->
                                                        evidenceByEntity = evidenceByEntity + (memberId to updated)
                                                    }
                                                } catch (cancelled: CancellationException) {
                                                    throw cancelled
                                                } catch (_: Exception) {
                                                    // Keep existing primary evidence visible if loading alternates fails.
                                                }
                                                if (loadingOthersFor == memberId) loadingOthersFor = null
                                            }
                                        }
                                    },
                                    onRetry = { evidenceRetry++ },
                                    onOpenTarget = { target ->
                                        onOpenEvidenceTarget?.invoke(
                                            target,
                                            EvidenceReturnContext(
                                                returnRoute = returnRoute ?: AppRoute.Explore("collections"),
                                                setId = summary.id,
                                                memberEntityId = memberId,
                                            ),
                                        )
                                    },
                                    onClose = { evidenceOpenId = null },
                                )
                            }
                        }
                    }
                }
                if (pageMembers.isEmpty()) Text(strings.text(UiText.STATE_EMPTY), style = MaterialTheme.typography.bodyMedium)
                if (filteredMembers.size > WORLD_SET_PAGE_SIZE) CollectionPageControls(
                    offset = offset,
                    count = pageMembers.size,
                    total = filteredMembers.size,
                    previousTag = "world-set-previous-footer-${summary.id}",
                    nextTag = "world-set-more-footer-${summary.id}",
                    onPrevious = if (currentPage > 0) ({
                        focus.clearFocus(force = true)
                        pageIndex = currentPage - 1
                        scrollToPage = true
                    }) else null,
                    onNext = if (offset + pageMembers.size < filteredMembers.size) ({
                        focus.clearFocus(force = true)
                        pageIndex = currentPage + 1
                        scrollToPage = true
                    }) else null
                )
            }
        }
    }
    if ((fitDialogGlobal || fitDialogMember != null) && onTogglePersonalInterest != null) {
        val target = fitDialogMember
        PersonalFitDetailDialog(
            title = target?.label,
            score = target?.score,
            personalInterests = personalInterests,
            preferredCurrency = preferredCurrency,
            onToggleInterest = onTogglePersonalInterest,
            onDismiss = { fitDialogGlobal = false; fitDialogMember = null },
        )
    }
}

@Composable
private fun WorldSetMemberRow(
    member: WorldSetMemberPreview,
    summary: WorldSetSummary,
    onOpenMember: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    relatedExpanded: Boolean = false,
    onToggleRelated: () -> Unit = {},
    countriesByName: Map<String, CountryItemDto> = emptyMap(),
    personalInterests: Set<TravelerInterestPreset> = emptySet(),
    onOpenPersonalFit: (() -> Unit)? = null,
    compactRelatedLayout: Boolean,
    evidenceOpen: Boolean = false,
    onToggleEvidence: (() -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val memberId = member.entityId
    val status = strings.text(if (member.visited) UiText.VISITED else UiText.NOT_VISITED)
    var published by remember(member.artKey) { mutableStateOf(false) }
    val relatedKind = member.relatedUnescoKind.takeIf { memberId != null && member.unescoKind == null && member.relatedUnescoRefs.isNotEmpty() }
    Box(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (member.visited) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                else MaterialTheme.colorScheme.surfaceContainer),
    ) {
        val stackRelated = relatedKind != null && compactRelatedLayout
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).heightIn(min = 64.dp)
                        .let {
                            if (memberId != null && onOpenMember != null) {
                                it.clickable(role = Role.Button) { focus.clearFocus(force = true); onOpenMember(memberId) }
                                    .testTag("world-set-member-${summary.id}-$memberId${if (published) "-published" else ""}")
                            } else it
                        }.semantics { stateDescription = status }.padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CollectionArtwork(member.artKey, member.categoryCode, member.unescoKind ?: member.relatedUnescoKind, member.visited,
                        member.entityType, summary.category, onPublishedArt = { published = it },
                        thumbnailCategoryCode = member.thumbnailCategoryCode)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = member.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (member.visited) FontWeight.SemiBold else FontWeight.Medium
                        )
                        val kindLabel = member.unescoKind?.let {
                            if (summary.id == "unesco-heritage") strings.text(it.labelKey())
                            else "UNESCO · ${strings.text(it.labelKey())}"
                        }
                        CollectionMemberMetadata(
                            detail = listOfNotNull(member.detail, kindLabel).joinToString(" · ").ifBlank { null },
                            countryName = member.countryName,
                            countriesByName = countriesByName
                        )
                        member.score?.let { score ->
                            PersonalScorePill(
                                score = score,
                                personalInterests = personalInterests,
                                tag = "world-set-member-personal-fit-${memberId ?: member.label}",
                                modifier = Modifier.padding(top = 2.dp),
                                onClick = onOpenPersonalFit,
                            )
                        }
                        // Cross-listed sets belong on the full entity card; keep metadata here only without a detail destination.
                        if (memberId == null || onOpenMember == null) member.unescoKind?.let {
                            UnescoAttractionMetadata(member.categoryCode?.takeUnless { code -> code == "LANDMARK" },
                                member.worldSetCodes.filterNot { code -> summary.id == "unesco-sights" && code == "WORLD_ICONS_250" })
                        }
                    }
                    if (member.rank != null || member.visited) {
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            member.rank?.let { rank ->
                                Text("#$rank", style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium)
                            }
                            if (member.visited) {
                                if (onToggleEvidence != null && memberId != null) {
                                    Surface(
                                        shape = RoundedCornerShape(24.dp),
                                        color = if (evidenceOpen) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                        border = if (evidenceOpen) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)) else null,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(24.dp))
                                            .clickable(role = Role.Button, onClick = onToggleEvidence)
                                            .testTag("world-set-member-evidence-${summary.id}-$memberId"),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(Icons.Filled.Check, contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                                            Text(
                                                strings.text(UiTextEvidence.WHY_IT_COUNTS),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                } else {
                                    CollectionVisitMark()
                                }
                            }
                        }
                    } else if (relatedKind == null && memberId != null && onOpenMember != null) {
                        Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
                if (!stackRelated) {
                    relatedKind?.let { kind ->
                        RelatedUnescoLabel(kind, member.relatedUnescoRefs, relatedExpanded,
                            "world-${summary.id}-$memberId", onToggleRelated,
                            modifier = Modifier.padding(end = 8.dp, top = 4.dp, bottom = 4.dp).widthIn(max = 112.dp))
                    }
                }
            }
            if (stackRelated) {
                relatedKind?.let { kind ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 66.dp, end = 8.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        RelatedUnescoLabel(kind, member.relatedUnescoRefs, relatedExpanded,
                            "world-${summary.id}-$memberId", onToggleRelated)
                    }
                }
            }
        }
    }
}

/** A fixed window keeps the composed row count bounded even after browsing the entire set. */
@Composable
internal fun CollectionPageControls(
    offset: Int,
    count: Int,
    total: Int?,
    previousTag: String,
    nextTag: String,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    val strings = LocalUiStrings.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = { onPrevious?.invoke() }, enabled = onPrevious != null,
            modifier = Modifier.testTag(previousTag)) {
            Icon(Icons.Filled.KeyboardArrowLeft,
                contentDescription = strings.text(UiTextWorld.EXPLORE_SET_PREVIOUS_PAGE), modifier = Modifier.size(28.dp))
        }
        val range = if (count == 0) "0" else "${offset + 1}–${offset + count}"
        Text(if (total != null) "$range / $total" else range,
            modifier = Modifier.padding(horizontal = 6.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalIconButton(onClick = { onNext?.invoke() }, enabled = onNext != null,
            modifier = Modifier.testTag(nextTag)) {
            Icon(Icons.Filled.KeyboardArrowRight,
                contentDescription = strings.text(UiTextWorld.EXPLORE_SET_NEXT_PAGE), modifier = Modifier.size(28.dp))
        }
    }
}

/** Geographic association, not a collected UNESCO property. Stable trigger stays mounted on collapse. */
@Composable
internal fun RelatedUnescoLabel(
    kind: UnescoKind,
    refs: List<String>,
    expanded: Boolean,
    scope: String,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val count = if (refs.size > 1) " · ${refs.size}" else ""
    val description = "UNESCO · ${strings.text(kind.labelKey())}" +
        if (refs.size > 1) " · ${strings.text(UiTextWorld.UNESCO_RELATED_COUNT, refs.size)}" else ""
    val shape = RoundedCornerShape(24.dp)
    Surface(
        modifier = modifier.heightIn(min = 48.dp).clip(shape)
            .clickable(role = Role.Button,
                onClickLabel = strings.text(if (expanded) UiTextWorld.UNESCO_RELATED_HIDE else UiTextWorld.UNESCO_RELATED_SHOW),
                onClick = onToggle)
            .semantics { stateDescription = description }
            .testTag("related-unesco-${refs.joinToString("-")}-$scope"),
        shape = shape,
        color = if (expanded) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("UNESCO$count",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1, softWrap = false,
                color = if (expanded) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f, fill = false))
            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null, tint = kind.tint(), modifier = Modifier.size(16.dp))
        }
    }
}

/** Inline sibling of the navigation row: no modal overlay or click-through into the entity. */
@Composable
internal fun RelatedUnescoDetails(
    subject: String,
    refs: List<String>,
    labels: Map<String, String>,
    scope: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    kind: UnescoKind? = null
) {
    val strings = LocalUiStrings.current
    val uriHandler = LocalUriHandler.current
    Surface(
        modifier = modifier.fillMaxWidth().testTag("related-unesco-details-$scope"),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(subject, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(strings.text(UiTextWorld.UNESCO_RELATED_TITLE),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                androidx.compose.material3.FilledTonalButton(onClick = onClose, modifier = Modifier.testTag("related-unesco-done-$scope")) {
                    Text(strings.text(UiText.DONE))
                }
            }
            kind?.let { Text("UNESCO · ${strings.text(it.labelKey())}",
                style = MaterialTheme.typography.labelMedium, color = it.tint()) }
            Text(strings.text(UiTextWorld.UNESCO_RELATED_EXPLANATION),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            refs.filter { it.isNotEmpty() && it.all(Char::isDigit) }.forEach { ref ->
                Surface(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { runCatching { uriHandler.openUri("https://whc.unesco.org/en/list/$ref/") } }
                        .testTag("related-unesco-property-$ref-$scope"),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            labels[ref]?.let { Text(it, style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface) }
                            Text("UNESCO #$ref", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

/** Use only unique names from the localized country catalogue. Unknown or ambiguous geography stays text-only. */
internal fun collectionCountriesByName(countries: List<CountryItemDto>): Map<String, CountryItemDto> =
    countries.groupBy { it.name.trim() }.mapNotNull { (name, matches) ->
        matches.singleOrNull()?.let { name to it }
    }.toMap()

@Composable
internal fun CollectionMemberMetadata(
    detail: String?,
    countryName: String?,
    countriesByName: Map<String, CountryItemDto>
) {
    if (detail.isNullOrBlank()) return
    val flags = remember(countryName, countriesByName) {
        val name = countryName?.trim().orEmpty()
        val exact = countriesByName[name]
        if (exact != null) listOf(exact)
        else {
            val names = name.split(",").map(String::trim)
            val matches = names.mapNotNull(countriesByName::get)
            if (names.size in 2..3 && matches.size == names.size && matches.distinctBy { it.geoEntityId }.size == matches.size)
                matches else emptyList()
        }
    }
    // Scale text independently of the flag artwork, including custom vector flags.
    val flagSize = with(LocalDensity.current) { 18.dp.toSp() }
    val artwork: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            flags.forEach { item ->
                CountryFlag(item, modifier = Modifier.width(26.dp).height(22.dp), emojiSize = flagSize)
            }
        }
    }
    val caption: @Composable (Modifier) -> Unit = { modifier ->
        Text(detail, modifier = modifier,
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (flags.isEmpty()) {
        caption(Modifier)
    } else if (LocalDensity.current.fontScale > 1.3f || flags.size > 1) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            artwork()
            caption(Modifier)
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            artwork()
            caption(Modifier.weight(1f, fill = false))
        }
    }
}

/** A collected place is distinct even when its individual illustration is still pending. */
@Composable
internal fun CollectionVisitMark() {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.17f)) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Check, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        }
    }
}

/** Shared accessible progress treatment for World Sets and the entity card. */
@Composable
internal fun WorldSetProgressBar(fraction: Float, tint: Color) {
    val progress = fraction.coerceIn(0f, 1f)
    Box(
        Modifier.fillMaxWidth().height(4.dp).progressSemantics(progress)
            .clip(RoundedCornerShape(50)).background(tint.copy(alpha = 0.14f))
    ) {
        if (progress > 0f) Box(Modifier.fillMaxWidth(progress).height(4.dp).background(tint))
    }
}
