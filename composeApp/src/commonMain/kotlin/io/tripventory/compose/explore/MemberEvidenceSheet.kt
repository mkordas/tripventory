package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextEvidence
import io.tripventory.shared.api.CollectionReceiptPageDto
import io.tripventory.shared.api.EvidencePathStepDto
import io.tripventory.shared.api.EvidenceReasonDto
import io.tripventory.shared.api.EvidenceTargetDto
import io.tripventory.shared.api.MemberEvidenceItemDto
import io.tripventory.shared.api.ReceiptGroupDto
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Session-only return memory so opening a flight, trip, visit or checklist from an evidence sheet
 * returns the user to the exact same Explore set and member after editing (TV-334).
 */
internal data class EvidenceReturnContext(
    val returnRoute: AppRoute,
    val setId: String? = null,
    val memberEntityId: String? = null,
)

internal class EvidenceReturnMemory {
    private var pendingTarget: AppRoute? = null
    private var pendingContext: EvidenceReturnContext? = null
    private var restoreContext: EvidenceReturnContext? = null

    fun opener(navigate: (AppRoute) -> Unit): (EvidenceTargetDto, EvidenceReturnContext) -> Unit = { target, context ->
        val destination = target.toAppRoute()
        if (destination != null) {
            recordNavigation(destination, context)
            navigate(destination)
        }
    }

    fun recordNavigation(target: AppRoute, context: EvidenceReturnContext) {
        pendingTarget = target
        pendingContext = context
        restoreContext = null
    }

    fun consumeBackFrom(current: AppRoute): AppRoute? {
        val target = pendingTarget ?: return null
        val context = pendingContext ?: return null
        if (!matchesTarget(current, target)) return null
        pendingTarget = null
        pendingContext = null
        restoreContext = context
        return context.returnRoute
    }

    fun peekRestore(): EvidenceReturnContext? = restoreContext

    fun consumeReceiptForSet(setId: String): Boolean {
        val ctx = restoreContext ?: return false
        if (ctx.setId != setId || ctx.memberEntityId != null) return false
        restoreContext = null
        return true
    }

    fun consumeRestoreForSet(setId: String): String? {
        val ctx = restoreContext ?: return null
        if (ctx.setId != setId || ctx.memberEntityId == null) return null
        restoreContext = null
        return ctx.memberEntityId
    }

    fun clear() {
        pendingTarget = null
        pendingContext = null
        restoreContext = null
    }

    private fun matchesTarget(current: AppRoute, target: AppRoute): Boolean = when {
        current is AppRoute.FlightDetail && target is AppRoute.FlightDetail -> current.flightId == target.flightId
        current is AppRoute.RoadTripDetail && target is AppRoute.RoadTripDetail -> current.tripId == target.tripId
        current is AppRoute.EntityCard && target is AppRoute.EntityCard -> current.entityId == target.entityId
        else -> current == target
    }
}

internal fun EvidenceTargetDto.toAppRoute(): AppRoute? = when (kind) {
    "FLIGHT" -> id.takeIf { it.isNotBlank() }?.let(AppRoute::FlightDetail)
    "TRIP" -> id.takeIf { it.isNotBlank() }?.let(AppRoute::RoadTripDetail)
    "VISIT" -> entityId?.takeIf { it.isNotBlank() }?.let { AppRoute.EntityCard(it, focusVisitId = id) }
    "ATTRACTION_CHECKLIST" -> entityId?.takeIf { it.isNotBlank() }?.let { AppRoute.EntityCard(it, focusChecklist = true) }
    else -> null
}

/**
 * Reusable owner-scoped evidence sheet explaining why a collected member counts (TV-334).
 * Designed as an inline sibling panel so Compose Web focus and phone viewports remain stable.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MemberEvidenceSheet(
    memberName: String,
    entityId: String,
    evidence: MemberEvidenceItemDto?,
    loading: Boolean,
    failed: Boolean,
    otherSourcesExpanded: Boolean,
    loadingOthers: Boolean,
    onLoadOtherSources: () -> Unit,
    onRetry: () -> Unit,
    onOpenTarget: (EvidenceTargetDto) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    Surface(
        modifier = modifier.fillMaxWidth().testTag("evidence-sheet"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            strings.text(UiTextEvidence.SHEET_TITLE),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                strings.text(UiTextEvidence.PRIVATE_NOTE),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        memberName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("evidence-sheet-member-$entityId"),
                    )
                }
                FilledTonalButton(
                    onClick = { focus.clearFocus(force = true); onClose() },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("evidence-sheet-close"),
                ) {
                    Text(strings.text(UiTextEvidence.CLOSE))
                }
            }

            val primaryReason = evidence?.primary
            when {
                loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.testTag("evidence-sheet-loading"),
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            strings.text(UiTextEvidence.LOADING),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                failed -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.testTag("evidence-sheet-error"),
                    ) {
                        Text(
                            strings.text(UiTextEvidence.LOAD_FAILED),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(
                            onClick = { focus.clearFocus(force = true); onRetry() },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("evidence-sheet-retry"),
                        ) {
                            Text(strings.text(UiTextEvidence.RETRY))
                        }
                    }
                }
                evidence == null || evidence.status != "AVAILABLE" || primaryReason == null -> {
                    UnavailableEvidenceCard(
                        reason = evidence?.unavailableReason,
                        strings = strings,
                        modifier = Modifier.testTag("evidence-sheet-unavailable"),
                    )
                }
                else -> {
                    EvidenceReasonCard(
                        reason = primaryReason,
                        strings = strings,
                        onOpenTarget = { target -> focus.clearFocus(force = true); onOpenTarget(target) },
                        openTag = "evidence-open-source",
                        modifier = Modifier.testTag("evidence-primary-reason"),
                    )

                    if (evidence.otherSourceCount > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        if (!otherSourcesExpanded) {
                            TextButton(
                                onClick = { focus.clearFocus(force = true); onLoadOtherSources() },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("evidence-other-sources-toggle"),
                            ) {
                                Text(strings.text(UiTextEvidence.OTHER_SOURCES_SHOW, evidence.otherSourceCount))
                            }
                        } else if (loadingOthers) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text(
                                    strings.text(UiTextEvidence.LOADING),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else if (evidence.otherSources.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    strings.text(UiTextEvidence.OTHER_SOURCES_TITLE),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                evidence.otherSources.forEach { other ->
                                    EvidenceReasonCard(
                                        reason = other,
                                        strings = strings,
                                        onOpenTarget = { target -> focus.clearFocus(force = true); onOpenTarget(target) },
                                        openTag = "evidence-open-other-${other.sourceId}",
                                        modifier = Modifier.testTag("evidence-other-source-${other.sourceId}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EvidenceReasonCard(
    reason: EvidenceReasonDto,
    strings: UiStrings,
    onOpenTarget: (EvidenceTargetDto) -> Unit,
    openTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                ) {
                    Text(
                        sourceKindLabel(reason.sourceKind, strings),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Text(
                        precisionLabel(reason.precision, strings),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp).testTag("evidence-precision"),
                    )
                }
                reason.airportRole?.let { role ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            airportRoleLabel(role, strings),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    reason.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val dateText = formatEvidenceDate(reason.occurredOn, reason.endedOn, strings)
                val meta = listOfNotNull(reason.subtitle?.takeIf { it.isNotBlank() }, dateText).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (reason.path.isNotEmpty()) {
                EvidencePathRow(reason.path, strings)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                FilledTonalButton(
                    onClick = { onOpenTarget(reason.target) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag(openTag),
                ) {
                    Text(openTargetLabel(reason.target.kind, strings))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EvidencePathRow(path: List<EvidencePathStepDto>, strings: UiStrings) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("evidence-path")) {
        Text(
            strings.text(UiTextEvidence.PATH_LABEL),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            path.forEachIndexed { index, step ->
                if (index > 0) {
                    Text(
                        "→",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Text(
                        step.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun UnavailableEvidenceCard(
    reason: String?,
    strings: UiStrings,
    modifier: Modifier = Modifier,
) {
    val detailKey = when (reason) {
        "SOURCE_UNAVAILABLE" -> UiTextEvidence.UNAVAILABLE_SOURCE
        "NOT_COLLECTED" -> UiTextEvidence.UNAVAILABLE_NOT_COLLECTED
        else -> UiTextEvidence.UNAVAILABLE_INCOMPLETE
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                strings.text(UiTextEvidence.UNAVAILABLE_TITLE),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                strings.text(detailKey),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Owner-scoped paged receipt grouped by shared source for a completed set (TV-334).
 * Never public and never runs per-member requests.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SetCompletionReceiptSheet(
    api: TravelDataApi,
    collectionId: String,
    setTitle: String,
    reloadKey: Int,
    onOpenTarget: (EvidenceTargetDto) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var groups by remember(api, collectionId, reloadKey) { mutableStateOf<List<ReceiptGroupDto>>(emptyList()) }
    var unavailable by remember(api, collectionId, reloadKey) {
        mutableStateOf<List<io.tripventory.shared.api.UnavailableReceiptMemberDto>>(emptyList())
    }
    var pageMeta by remember(api, collectionId, reloadKey) { mutableStateOf<CollectionReceiptPageDto?>(null) }
    var cursorToLoad by remember(api, collectionId, reloadKey) { mutableStateOf<String?>(null) }
    var requestSeq by remember(api, collectionId, reloadKey) { mutableStateOf(0) }
    var loading by remember(api, collectionId, reloadKey) { mutableStateOf(true) }
    var failed by remember(api, collectionId, reloadKey) { mutableStateOf(false) }

    LaunchedEffect(api, collectionId, reloadKey, requestSeq) {
        loading = true
        failed = false
        try {
            val page = api.collectionReceipt(collectionId, cursor = cursorToLoad, limit = 15)
            currentCoroutineContext().ensureActive()
            if (page == null) {
                failed = true
            } else {
                pageMeta = page
                if (cursorToLoad == null) {
                    groups = page.groups
                    unavailable = page.unavailableMembers
                } else {
                    groups = groups + page.groups
                    unavailable = unavailable + page.unavailableMembers
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            failed = true
        }
        loading = false
    }

    Surface(
        modifier = modifier.fillMaxWidth().testTag("receipt-sheet"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                StatIcons.Check,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.tertiary,
                            )
                            Text(
                                strings.text(UiTextEvidence.RECEIPT_TITLE),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                strings.text(UiTextEvidence.PRIVATE_NOTE),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(setTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    pageMeta?.let { meta ->
                        Text(
                            strings.text(UiTextEvidence.RECEIPT_SUBTITLE, meta.collectedMembers, meta.totalMembers),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                FilledTonalButton(
                    onClick = { focus.clearFocus(force = true); onClose() },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("receipt-sheet-close"),
                ) {
                    Text(strings.text(UiTextEvidence.CLOSE))
                }
            }

            if (failed) {
                Text(strings.text(UiTextEvidence.LOAD_FAILED), color = MaterialTheme.colorScheme.error)
                TextButton(
                    onClick = { focus.clearFocus(force = true); requestSeq++ },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("receipt-sheet-retry"),
                ) { Text(strings.text(UiTextEvidence.RETRY)) }
            }

            groups.forEach { group ->
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("receipt-group-${group.source.target.id}"),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${sourceKindLabel(group.source.sourceKind, strings)} · ${group.source.title}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val subtitle = listOfNotNull(
                                group.source.subtitle?.takeIf { it.isNotBlank() },
                                formatEvidenceDate(group.source.occurredOn, group.source.endedOn, strings),
                                precisionLabel(group.source.precision, strings),
                            ).joinToString(" · ")
                            if (subtitle.isNotBlank()) {
                                Text(
                                    subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (group.members.size > 1) {
                            Text(
                                strings.text(UiTextEvidence.RECEIPT_MEMBER_COUNT, group.members.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            group.members.forEach { member ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    modifier = Modifier.testTag("receipt-member-${member.geoEntityId}"),
                                ) {
                                    Text(
                                        member.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            FilledTonalButton(
                                onClick = { focus.clearFocus(force = true); onOpenTarget(group.source.target) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("receipt-open-source-${group.source.target.id}"),
                            ) {
                                Text(openTargetLabel(group.source.target.kind, strings))
                            }
                        }
                    }
                }
            }

            if (unavailable.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("receipt-unavailable"),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            strings.text(UiTextEvidence.RECEIPT_UNAVAILABLE_SECTION),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        unavailable.forEach { item ->
                            Text(
                                "${item.name} · ${strings.text(UiTextEvidence.UNAVAILABLE_TITLE)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("receipt-unavailable-${item.geoEntityId}"),
                            )
                        }
                    }
                }
            }

            if (loading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.testTag("receipt-sheet-loading"),
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(strings.text(UiTextEvidence.LOADING), style = MaterialTheme.typography.bodySmall)
                }
            } else if (pageMeta?.nextCursor != null) {
                TextButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        cursorToLoad = pageMeta?.nextCursor
                        requestSeq++
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("receipt-show-more"),
                ) {
                    Text(strings.text(UiTextEvidence.RECEIPT_SHOW_MORE))
                }
            }
        }
    }
}

private fun sourceKindLabel(kind: String, strings: UiStrings): String = when (kind) {
    "FLIGHT" -> strings.text(UiTextEvidence.KIND_FLIGHT)
    "TRIP_STOP" -> strings.text(UiTextEvidence.KIND_TRIP)
    "ATTRACTION_ACHIEVEMENT" -> strings.text(UiTextEvidence.KIND_CHECKLIST)
    else -> strings.text(UiTextEvidence.KIND_VISIT)
}

private fun precisionLabel(precision: String, strings: UiStrings): String = when (precision) {
    "TIMED" -> strings.text(UiTextEvidence.PRECISION_TIMED)
    "EXACT_DAY" -> strings.text(UiTextEvidence.PRECISION_EXACT_DAY)
    "DATE_ONLY" -> strings.text(UiTextEvidence.PRECISION_DATE_ONLY)
    "DATE_RANGE" -> strings.text(UiTextEvidence.PRECISION_DATE_RANGE)
    "MONTH" -> strings.text(UiTextEvidence.PRECISION_MONTH)
    "YEAR" -> strings.text(UiTextEvidence.PRECISION_YEAR)
    else -> strings.text(UiTextEvidence.PRECISION_UNDATED)
}

private fun airportRoleLabel(role: String, strings: UiStrings): String = when (role) {
    "ARRIVAL_STAY" -> strings.text(UiTextEvidence.ROLE_ARRIVAL_STAY)
    "ARRIVAL_TRANSIT" -> strings.text(UiTextEvidence.ROLE_ARRIVAL_TRANSIT)
    "DEPARTURE" -> strings.text(UiTextEvidence.ROLE_DEPARTURE)
    else -> strings.text(UiTextEvidence.ROLE_GROUND_VISIT)
}

private fun openTargetLabel(kind: String, strings: UiStrings): String = when (kind) {
    "FLIGHT" -> strings.text(UiTextEvidence.OPEN_FLIGHT)
    "TRIP" -> strings.text(UiTextEvidence.OPEN_TRIP)
    "ATTRACTION_CHECKLIST" -> strings.text(UiTextEvidence.OPEN_CHECKLIST)
    else -> strings.text(UiTextEvidence.OPEN_VISIT)
}

private fun formatEvidenceDate(occurredOn: String?, endedOn: String?, strings: UiStrings): String = when {
    occurredOn.isNullOrBlank() -> strings.text(UiTextEvidence.PRECISION_UNDATED)
    endedOn.isNullOrBlank() || endedOn == occurredOn -> occurredOn
    else -> "$occurredOn – $endedOn"
}
