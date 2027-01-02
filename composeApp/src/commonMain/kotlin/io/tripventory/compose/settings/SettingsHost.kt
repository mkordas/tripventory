package io.tripventory.compose.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.CountryCountingPreferencesSection
import io.tripventory.compose.GoogleAccount
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiLanguage
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextPrivacy
import io.tripventory.compose.UiTextSettings
import io.tripventory.compose.UiTextTrash
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiTextExperience
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.countingUniverseCount
import io.tripventory.compose.explore.ExperienceFitConstraints
import io.tripventory.compose.explore.ExperienceInterestGrid
import io.tripventory.compose.explore.ExploreStateStore
import io.tripventory.compose.explore.PersonalFitEmblem
import io.tripventory.compose.explore.Segments
import io.tripventory.compose.explore.formatBudgetAmount
import io.tripventory.compose.explore.toggleExperienceInterest
import io.tripventory.compose.rememberOfflineReadCache
import io.tripventory.compose.telemetry.FunnelConsentSettingsCard
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.experience.TravelerInterestPreset
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.telemetry.FunnelCapability
import io.tripventory.shared.telemetry.FunnelConsentState
import kotlinx.coroutines.launch

/** Canonical Settings groups in exact design-audit order (TV-1021). */
internal enum class SettingsGroup(val slug: String) {
    ACCOUNT("account"),
    TRAVEL_COUNTING("travel-counting"),
    PERSONAL_FIT("personal-fit"),
    PRIVACY("privacy"),
    LANGUAGE("language"),
    DATA("data"),
    ABOUT("about"),
    DANGER_ZONE("danger-zone");

    companion object {
        fun fromSlug(slug: String?): SettingsGroup? = entries.firstOrNull { it.slug == slug }
    }
}

/**
 * Full-screen Settings destination (`#/settings` and `#/settings/<group>`, TV-1021).
 *
 * Phone (< 840 dp): full-screen top app bar with Back, group hub at `#/settings` and group detail at `#/settings/<group>`.
 * Wide (>= 840 dp): two-pane layout with a 320 dp group list on the left and the selected group's content on the right.
 */
@Composable
internal fun SettingsHost(
    selectedGroup: SettingsGroup?,
    expandedLayout: Boolean,
    selectedCode: String,
    displayLanguage: UiLanguage,
    strings: UiStrings,
    api: TravelDataApi,
    airportCatalogue: io.tripventory.shared.offline.airports.AirportOfflineCatalogue,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    countryPrefsVersion: Int,
    googleAccount: GoogleAccount?,
    onSignOut: (suspend () -> Unit)?,
    refreshOfflineQueue: suspend () -> Unit,
    onBack: () -> Unit,
    onSelectGroup: (SettingsGroup) -> Unit,
    onOpenTrash: () -> Unit,
    onLanguageSelected: (String) -> Unit,
    onCountryPreferencesChanged: () -> Unit,
    onAccountErased: suspend () -> Unit,
    storyApi: io.tripventory.compose.story.StoryApi? = null,
    appVersion: String = APP_VERSION,
    liveSharingSlot: @Composable () -> Unit = {},
    funnelConsentState: FunnelConsentState = FunnelConsentState.DEFAULT_OFF,
    funnelCapability: FunnelCapability = FunnelCapability(),
    onToggleFunnelConsent: (Boolean) -> Unit = {},
    onShareSnapshotCreated: () -> Unit = {},
) {
    if (io.tripventory.compose.LocalDemoPrivateActionsBlocked.current) {
        Column(Modifier.fillMaxWidth().padding(16.dp).testTag("demo-settings-limited"),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiText.DEMO_MODE), style = MaterialTheme.typography.titleLarge)
            LanguageSettingsList(selectedCode, strings, onLanguageSelected)
            TextButton(onClick = onBack) { Text(strings.text(UiTextTrash.BACK)) }
        }
        return
    }
    val readCache = rememberOfflineReadCache(accountNamespace)
    var countryUniverseCount by remember(accountNamespace) {
        val cached = readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())
        mutableStateOf(cached?.countingUniverseCount())
    }

    LaunchedEffect(api, accountNamespace, countryPrefsVersion) {
        cancellableRunCatching { api.countriesProgress() }
            .onSuccess { progress ->
                countryUniverseCount = progress.countingUniverseCount()
                readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), progress)
            }
    }

    val accountDisplayName = googleAccount?.displayName?.takeIf { it.isNotBlank() }
        ?: googleAccount?.email?.takeIf { it.isNotBlank() }
        ?: strings.text(UiTextSettings.ACCOUNT_LOCAL_SESSION)
    val accountSecondary = googleAccount?.email?.takeIf { it.isNotBlank() && it != accountDisplayName }
    val languageValue = if (selectedCode == UiLanguages.SYSTEM) {
        strings.text(UiText.LANGUAGE_SYSTEM)
    } else {
        displayLanguage.nativeName
    }
    val universeSummary = countryUniverseCount?.let {
        strings.text(UiTextSettings.TRAVEL_COUNTING_UNIVERSE_VALUE, it.toString())
    }.orEmpty()
    val exploreStore = remember(accountNamespace, api, readCache, offlineOutbox) {
        ExploreStateStore(accountNamespace, api, readCache, offlineOutbox)
    }
    var personalInterests by remember(accountNamespace, exploreStore) {
        mutableStateOf(exploreStore.experienceInterests())
    }
    var personalConstraints by remember(accountNamespace, exploreStore) {
        mutableStateOf(exploreStore.experienceFitConstraints())
    }
    val personalFitSummary = buildList {
        if (personalInterests.isNotEmpty()) add(personalInterests.size.toString())
        personalConstraints.admissionCurrency?.let(::add)
    }.joinToString(" · ").ifEmpty { strings.text(UiTextSettings.PERSONAL_FIT_DEFAULT) }

    val activeWideGroup = selectedGroup ?: SettingsGroup.ACCOUNT
    val focusManager = LocalFocusManager.current
    val backFocusRequester = remember { FocusRequester() }
    LaunchedEffect(selectedGroup, expandedLayout) {
        backFocusRequester.requestFocus()
    }
    val handleBack = {
        focusManager.clearFocus(force = true)
        onBack()
    }
    val handleSelectGroup: (SettingsGroup) -> Unit = { group ->
        focusManager.clearFocus(force = true)
        onSelectGroup(group)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("settings-screen")
    ) {
        val headerTitle = if (!expandedLayout && selectedGroup != null) {
            groupTitle(selectedGroup, strings)
        } else {
            strings.text(UiText.SETTINGS_TITLE)
        }
        val isDangerHeader = !expandedLayout && selectedGroup == SettingsGroup.DANGER_ZONE
        val backContentDescription = if (!expandedLayout && selectedGroup != null) {
            strings.text(UiTextSettings.BACK_TO_GROUPS)
        } else {
            strings.text(UiTextTrash.BACK)
        }

        SettingsTopBar(
            title = headerTitle,
            isErrorTitle = isDangerHeader,
            backContentDescription = backContentDescription,
            backFocusRequester = backFocusRequester,
            onBack = handleBack
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        if (expandedLayout) {
            Row(
                modifier = Modifier.fillMaxSize().testTag("settings-two-pane")
            ) {
                Column(
                    modifier = Modifier
                        .width(320.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 16.dp)
                        .selectableGroup()
                        .testTag("settings-group-list"),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SettingsGroup.entries.forEach { group ->
                        if (group == SettingsGroup.DANGER_ZONE) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        }
                        SettingsGroupRow(
                            group = group,
                            title = groupTitle(group, strings),
                            purpose = groupPurpose(group, strings),
                            value = groupValue(group, strings, accountDisplayName, universeSummary, personalFitSummary, languageValue, appVersion),
                            displayLanguageCode = displayLanguage.code,
                            selected = activeWideGroup == group,
                            showChevron = false,
                            showPurpose = false,
                            framed = false,
                            onClick = { handleSelectGroup(group) }
                        )
                    }
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 32.dp, vertical = 24.dp)
                        .testTag("settings-detail-pane"),
                    contentAlignment = Alignment.TopStart
                ) {
                    SettingsGroupDetail(
                    airportCatalogue = airportCatalogue,
                        group = activeWideGroup,
                        strings = strings,
                        api = api,
                        offlineOutbox = offlineOutbox,
                        accountNamespace = accountNamespace,
                        accountDisplayName = accountDisplayName,
                        accountSecondary = accountSecondary,
                        universeSummary = universeSummary,
                        personalInterests = personalInterests,
                        personalConstraints = personalConstraints,
                        onTogglePersonalInterest = { preset ->
                            personalInterests = toggleExperienceInterest(personalInterests, preset, focusManager, exploreStore)
                        },
                        onUpdatePersonalConstraints = { updated ->
                            personalConstraints = updated.sanitized()
                            exploreStore.saveExperienceFitConstraints(personalConstraints)
                        },
                        selectedCode = selectedCode,
                        appVersion = appVersion,
                        onSignOut = onSignOut,
                        refreshOfflineQueue = refreshOfflineQueue,
                        onOpenTrash = onOpenTrash,
                        onLanguageSelected = onLanguageSelected,
                        onCountryPreferencesChanged = onCountryPreferencesChanged,
                        onAccountErased = onAccountErased,
                        liveSharingSlot = liveSharingSlot,
                        funnelConsentState = funnelConsentState,
                        funnelCapability = funnelCapability,
                        onToggleFunnelConsent = onToggleFunnelConsent,
                        onShareSnapshotCreated = onShareSnapshotCreated,
                        storyApi = storyApi,
                        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                    )
                }
            }
        } else if (selectedGroup == null) {
            val coreGroups = remember {
                listOf(
                    SettingsGroup.TRAVEL_COUNTING,
                    SettingsGroup.PRIVACY,
                    SettingsGroup.LANGUAGE,
                    SettingsGroup.DATA,
                    SettingsGroup.ABOUT
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("settings-group-list"),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AccountHubHeaderCard(
                    displayName = accountDisplayName,
                    secondary = accountSecondary,
                    purpose = groupPurpose(SettingsGroup.ACCOUNT, strings),
                    strings = strings,
                    onSignOut = onSignOut,
                    onOpenAccount = { handleSelectGroup(SettingsGroup.ACCOUNT) }
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        coreGroups.forEachIndexed { index, group ->
                            SettingsGroupRow(
                                group = group,
                                title = groupTitle(group, strings),
                                purpose = groupPurpose(group, strings),
                                value = groupValue(group, strings, accountDisplayName, universeSummary, personalFitSummary, languageValue, appVersion),
                                displayLanguageCode = displayLanguage.code,
                                selected = false,
                                showChevron = true,
                                showPurpose = true,
                                framed = false,
                                onClick = { handleSelectGroup(group) }
                            )
                            if (index < coreGroups.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 64.dp, end = 14.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 2.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                SettingsGroupRow(
                    group = SettingsGroup.DANGER_ZONE,
                    title = groupTitle(SettingsGroup.DANGER_ZONE, strings),
                    purpose = groupPurpose(SettingsGroup.DANGER_ZONE, strings),
                    value = groupValue(SettingsGroup.DANGER_ZONE, strings, accountDisplayName, universeSummary, personalFitSummary, languageValue, appVersion),
                    displayLanguageCode = displayLanguage.code,
                    selected = false,
                    showChevron = true,
                    showPurpose = true,
                    framed = true,
                    onClick = { handleSelectGroup(SettingsGroup.DANGER_ZONE) }
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 32.dp)
                    .testTag("settings-detail-pane")
            ) {
                SettingsGroupDetail(
                    airportCatalogue = airportCatalogue,
                    group = selectedGroup,
                    strings = strings,
                    api = api,
                    offlineOutbox = offlineOutbox,
                    accountNamespace = accountNamespace,
                    accountDisplayName = accountDisplayName,
                    accountSecondary = accountSecondary,
                    universeSummary = universeSummary,
                    personalInterests = personalInterests,
                    personalConstraints = personalConstraints,
                    onTogglePersonalInterest = { preset ->
                        personalInterests = toggleExperienceInterest(personalInterests, preset, focusManager, exploreStore)
                    },
                    onUpdatePersonalConstraints = { updated ->
                        personalConstraints = updated.sanitized()
                        exploreStore.saveExperienceFitConstraints(personalConstraints)
                    },
                    selectedCode = selectedCode,
                    appVersion = appVersion,
                    onSignOut = onSignOut,
                    refreshOfflineQueue = refreshOfflineQueue,
                    onOpenTrash = onOpenTrash,
                    onLanguageSelected = onLanguageSelected,
                    onCountryPreferencesChanged = onCountryPreferencesChanged,
                    onAccountErased = onAccountErased,
                    liveSharingSlot = liveSharingSlot,
                    funnelConsentState = funnelConsentState,
                    funnelCapability = funnelCapability,
                    onToggleFunnelConsent = onToggleFunnelConsent,
                    onShareSnapshotCreated = onShareSnapshotCreated,
                    storyApi = storyApi,
                    showGroupTitle = false,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun SettingsTopBar(
    title: String,
    isErrorTitle: Boolean,
    backContentDescription: String,
    backFocusRequester: FocusRequester,
    onBack: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .size(48.dp)
                .focusRequester(backFocusRequester)
                .testTag("settings-back")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = backContentDescription
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = if (isErrorTitle) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() }
                .testTag("settings-heading")
        )
    }
}

@Composable
private fun AccountHubHeaderCard(
    displayName: String,
    secondary: String?,
    purpose: String,
    strings: UiStrings,
    onSignOut: (suspend () -> Unit)?,
    onOpenAccount: () -> Unit
) {
    val scope = rememberCoroutineScope()
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpenAccount)
            .testTag("settings-group-account")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AccountInitialAvatar(displayName = displayName)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = strings.text(UiTextSettings.GROUP_ACCOUNT),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("settings-account-display-name")
                    )
                    if (secondary != null) {
                        Text(
                            text = secondary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = purpose,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (onSignOut != null) {
                OutlinedButton(
                    onClick = { scope.launch { onSignOut() } },
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("settings-sign-out")
                ) {
                    Text(strings.text(UiText.AUTH_SIGN_OUT))
                }
            }
        }
    }
}

@Composable
private fun AccountInitialAvatar(displayName: String) {
    val initial = displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "T"
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}

@Composable
private fun SettingsGroupRow(
    group: SettingsGroup,
    title: String,
    purpose: String,
    value: String,
    displayLanguageCode: String,
    selected: Boolean,
    showChevron: Boolean,
    showPurpose: Boolean = true,
    framed: Boolean = true,
    onClick: () -> Unit
) {
    val isDanger = group == SettingsGroup.DANGER_ZONE
    val containerColor = when {
        isDanger && selected -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
        isDanger && framed -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.14f)
        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        framed -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> Color.Transparent
    }
    val border = when {
        isDanger && (framed || selected) -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
        selected -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        framed -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        else -> null
    }
    val shape = if (framed || selected) MaterialTheme.shapes.medium else RoundedCornerShape(10.dp)
    val titleColor = when {
        isDanger -> MaterialTheme.colorScheme.error
        selected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val valueColor = when {
        isDanger -> MaterialTheme.colorScheme.error
        selected -> MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
        else -> MaterialTheme.colorScheme.primary
    }
    val purposeColor = if (selected && !isDanger) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    val interactionModifier = if (showChevron) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick)
    }

    Surface(
        shape = shape,
        color = containerColor,
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .then(interactionModifier)
            .semantics(mergeDescendants = true) {}
            .testTag("settings-group-${group.slug}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsGroupIcon(
                group = group,
                displayLanguageCode = displayLanguageCode,
                selected = selected,
                tint = titleColor
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = titleColor
                )
                if (showPurpose) {
                    Text(
                        text = purpose,
                        style = MaterialTheme.typography.bodySmall,
                        color = purposeColor
                    )
                }
                if (value.isNotEmpty()) {
                    Text(
                        text = value,
                        style = MaterialTheme.typography.labelMedium,
                        color = valueColor,
                        modifier = Modifier.testTag("settings-group-${group.slug}-value")
                    )
                }
            }
            if (showChevron) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = if (isDanger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SettingsGroupIcon(
    group: SettingsGroup,
    displayLanguageCode: String,
    selected: Boolean,
    tint: Color
) {
    val isDanger = group == SettingsGroup.DANGER_ZONE
    val badgeColor = when {
        isDanger -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
        selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val iconTint = when {
        isDanger -> MaterialTheme.colorScheme.error
        selected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = badgeColor,
        modifier = Modifier.size(36.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (group == SettingsGroup.LANGUAGE) {
                Text(
                    text = displayLanguageCode.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = iconTint,
                    maxLines = 1,
                    softWrap = false
                )
            } else {
                val vector = when (group) {
                    SettingsGroup.ACCOUNT -> Icons.Filled.Person
                    SettingsGroup.TRAVEL_COUNTING -> TripventoryIcons.Public
                    SettingsGroup.PERSONAL_FIT -> PersonalFitEmblem.Mark
                    SettingsGroup.PRIVACY -> Icons.Filled.Lock
                    SettingsGroup.LANGUAGE -> Icons.Filled.Info
                    SettingsGroup.DATA -> Icons.Filled.Delete
                    SettingsGroup.ABOUT -> Icons.Filled.Info
                    SettingsGroup.DANGER_ZONE -> Icons.Filled.Warning
                }
                Icon(
                    imageVector = vector,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingsGroupDetail(
    group: SettingsGroup,
    strings: UiStrings,
    api: TravelDataApi,
    airportCatalogue: io.tripventory.shared.offline.airports.AirportOfflineCatalogue,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    accountDisplayName: String,
    accountSecondary: String?,
    universeSummary: String,
    personalInterests: Set<TravelerInterestPreset>,
    personalConstraints: ExperienceFitConstraints,
    onTogglePersonalInterest: (TravelerInterestPreset) -> Unit,
    onUpdatePersonalConstraints: (ExperienceFitConstraints) -> Unit,
    selectedCode: String,
    appVersion: String,
    onSignOut: (suspend () -> Unit)?,
    refreshOfflineQueue: suspend () -> Unit,
    onOpenTrash: () -> Unit,
    onLanguageSelected: (String) -> Unit,
    onCountryPreferencesChanged: () -> Unit,
    onAccountErased: suspend () -> Unit,
    liveSharingSlot: @Composable () -> Unit,
    funnelConsentState: FunnelConsentState,
    funnelCapability: FunnelCapability,
    onToggleFunnelConsent: (Boolean) -> Unit,
    onShareSnapshotCreated: () -> Unit,
    storyApi: io.tripventory.compose.story.StoryApi?,
    showGroupTitle: Boolean = true,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val isDanger = group == SettingsGroup.DANGER_ZONE

    Column(
        modifier = modifier.testTag("settings-detail-${group.slug}"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (showGroupTitle) {
                Text(
                    text = groupTitle(group, strings),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (isDanger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() }
                )
            }
            Text(
                text = groupPurpose(group, strings),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        when (group) {
            SettingsGroup.ACCOUNT -> {
                DealRadarSection(api)
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth().testTag("settings-account-header")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            AccountInitialAvatar(displayName = accountDisplayName)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = accountDisplayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.testTag("settings-account-display-name")
                                )
                                if (accountSecondary != null) {
                                    Text(
                                        text = accountSecondary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        if (onSignOut != null) {
                            OutlinedButton(
                                onClick = { scope.launch { onSignOut() } },
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("settings-sign-out")
                            ) {
                                Text(strings.text(UiText.AUTH_SIGN_OUT))
                            }
                        }
                    }
                }
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FirstNameSetting(
                        api = api,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            SettingsGroup.TRAVEL_COUNTING -> {
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth().testTag("settings-counting-universe-summary")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.text(UiTextSettings.TRAVEL_COUNTING_UNIVERSE_LABEL),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = universeSummary,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                CountryCountingPreferencesSection(
                    api = api,
                    offlineOutbox = offlineOutbox,
                    accountNamespace = accountNamespace,
                    refreshOfflineQueue = refreshOfflineQueue,
                    onPreferencesUpdated = onCountryPreferencesChanged
                )
            }

            SettingsGroup.PERSONAL_FIT -> {
                io.tripventory.compose.explore.PersonalAvailability(api)
                PersonalFitSettingsSection(
                    strings = strings,
                    interests = personalInterests,
                    constraints = personalConstraints,
                    onToggleInterest = onTogglePersonalInterest,
                    onUpdateConstraints = onUpdatePersonalConstraints,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                TravellerSettingsSection(
                    airportCatalogue = airportCatalogue,
                    api = api,
                    legacyCurrency = personalConstraints.admissionCurrency,
                    onHomeCurrency = { currency ->
                        if (currency != personalConstraints.admissionCurrency) {
                            // A budget is denominated. Never silently turn 30 USD into 30 PLN.
                            onUpdatePersonalConstraints(personalConstraints.copy(
                                admissionCurrency = currency, admissionBudgetMajor = null,
                            ))
                        }
                    },
                )
            }

            SettingsGroup.PRIVACY -> {
                if (storyApi != null) {
                    io.tripventory.compose.story.TravelContextCard(api = storyApi)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
                PrivacySettingsSection(
                    api = api,
                    showSectionTitle = false,
                    onShareSnapshotCreated = onShareSnapshotCreated,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                FunnelConsentSettingsCard(
                    consentState = funnelConsentState,
                    capability = funnelCapability,
                    onToggle = onToggleFunnelConsent,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                LiveSharingSettingsSection(unboundApi = api, accountNamespace = accountNamespace)
                Box(modifier = Modifier.fillMaxWidth().testTag("settings-live-sharing-slot")) {
                    liveSharingSlot()
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ConnectSettingsSection(api = api)
                io.tripventory.compose.settings.gmail.GmailSettingsSection(accountNamespace)
            }

            SettingsGroup.LANGUAGE -> {
                LanguageSettingsList(
                    selectedCode = selectedCode,
                    strings = strings,
                    onSelected = onLanguageSelected
                )
            }

            SettingsGroup.DATA -> {
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = strings.text(UiTextTrash.TITLE),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = strings.text(UiTextSettings.DATA_TRASH_DESC),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = onOpenTrash,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("open-trash")
                        ) {
                            Text(strings.text(UiTextTrash.OPEN))
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                AccountExportSection(api = api)
            }

            SettingsGroup.ABOUT -> {
                SettingsAboutSection(appVersion = appVersion)
            }

            SettingsGroup.DANGER_ZONE -> {
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.22f)
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    AccountDangerZoneSection(
                        api = api,
                        onAccountErased = onAccountErased,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun LanguageSettingsList(
    selectedCode: String,
    strings: UiStrings,
    onSelected: (String) -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().selectableGroup().testTag("settings-language-list")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            LanguageOptionRow(
                code = UiLanguages.SYSTEM,
                label = strings.text(UiText.LANGUAGE_SYSTEM),
                selected = selectedCode == UiLanguages.SYSTEM,
                onClick = { onSelected(UiLanguages.SYSTEM) }
            )
            UiLanguages.supported.forEach { language ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LanguageOptionRow(
                    code = language.code,
                    label = language.nativeName,
                    selected = selectedCode == language.code,
                    onClick = { onSelected(language.code) }
                )
            }
        }
    }
}

@Composable
private fun LanguageOptionRow(
    code: String,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("settings-language-$code"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PersonalFitSettingsSection(
    strings: UiStrings,
    interests: Set<TravelerInterestPreset>,
    constraints: ExperienceFitConstraints,
    onToggleInterest: (TravelerInterestPreset) -> Unit,
    onUpdateConstraints: (ExperienceFitConstraints) -> Unit,
) {
    val focus = LocalFocusManager.current
    val timeOptions = listOf(60, 120, 240, 480)
    val budgetOptions = listOf(0L, 15L, 30L, 60L)
    val activeCurrency = constraints.admissionCurrency
    val budget = constraints.admissionBudgetMajor?.takeIf { activeCurrency != null }

    Column(
        modifier = Modifier.fillMaxWidth().semantics { }.testTag("settings-personal-fit-section"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            strings.text(UiTextExperience.PERSONAL_FIT),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        ExperienceInterestGrid(interests, onToggleInterest)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                strings.text(UiTextExperience.AVAILABLE_TIME),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Segments(
                options = timeOptions.map { it.toString() to strings.text(UiTextExperience.DURATION_HOURS, it / 60) },
                selected = constraints.maxMinutes?.toString(),
                prefix = "settings-fit-time",
                minimum = 64,
            ) { raw ->
                val minutes = raw.toInt()
                val selected = constraints.maxMinutes == minutes
                if (selected) focus.clearFocus(force = true)
                onUpdateConstraints(constraints.copy(maxMinutes = if (selected) null else minutes))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                strings.text(UiTextExperience.ADMISSION_BUDGET) + (activeCurrency?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Segments(
                options = budgetOptions.map { it.toString() to formatBudgetAmount(it, activeCurrency) },
                selected = if (activeCurrency != null) budget?.toString() else null,
                prefix = "settings-fit-budget",
                minimum = 64,
                enabled = activeCurrency != null,
                accessibilityLabel = { id, label -> activeCurrency?.let { "$id $it" } ?: label },
            ) { raw ->
                val amount = raw.toLong()
                val selected = activeCurrency != null && budget == amount
                if (selected) {
                    focus.clearFocus(force = true)
                    onUpdateConstraints(constraints.copy(admissionBudgetMajor = null))
                } else {
                    onUpdateConstraints(constraints.copy(admissionBudgetMajor = amount))
                }
            }
        }
    }
}

private fun groupTitle(group: SettingsGroup, strings: UiStrings): String = when (group) {
    SettingsGroup.ACCOUNT -> strings.text(UiTextSettings.GROUP_ACCOUNT)
    SettingsGroup.TRAVEL_COUNTING -> strings.text(UiTextSettings.GROUP_TRAVEL_COUNTING)
    SettingsGroup.PERSONAL_FIT -> strings.text(UiTextSettings.GROUP_PERSONAL_FIT)
    SettingsGroup.PRIVACY -> strings.text(UiTextSettings.GROUP_PRIVACY)
    SettingsGroup.LANGUAGE -> strings.text(UiTextSettings.GROUP_LANGUAGE)
    SettingsGroup.DATA -> strings.text(UiTextSettings.GROUP_DATA)
    SettingsGroup.ABOUT -> strings.text(UiTextSettings.GROUP_ABOUT)
    SettingsGroup.DANGER_ZONE -> strings.text(UiTextSettings.GROUP_DANGER_ZONE)
}

private fun groupPurpose(group: SettingsGroup, strings: UiStrings): String = when (group) {
    SettingsGroup.ACCOUNT -> strings.text(UiTextSettings.GROUP_ACCOUNT_PURPOSE)
    SettingsGroup.TRAVEL_COUNTING -> strings.text(UiTextSettings.GROUP_TRAVEL_COUNTING_PURPOSE)
    SettingsGroup.PERSONAL_FIT -> strings.text(UiTextSettings.GROUP_PERSONAL_FIT_PURPOSE)
    SettingsGroup.PRIVACY -> strings.text(UiTextSettings.GROUP_PRIVACY_PURPOSE)
    SettingsGroup.LANGUAGE -> strings.text(UiTextSettings.GROUP_LANGUAGE_PURPOSE)
    SettingsGroup.DATA -> strings.text(UiTextSettings.GROUP_DATA_PURPOSE)
    SettingsGroup.ABOUT -> strings.text(UiTextSettings.GROUP_ABOUT_PURPOSE)
    SettingsGroup.DANGER_ZONE -> strings.text(UiTextSettings.GROUP_DANGER_ZONE_PURPOSE)
}

private fun groupValue(
    group: SettingsGroup,
    strings: UiStrings,
    accountDisplayName: String,
    universeSummary: String,
    personalFitSummary: String,
    languageValue: String,
    appVersion: String
): String = when (group) {
    SettingsGroup.ACCOUNT -> accountDisplayName
    SettingsGroup.TRAVEL_COUNTING -> universeSummary
    SettingsGroup.PERSONAL_FIT -> personalFitSummary
    SettingsGroup.PRIVACY -> strings.text(UiTextPrivacy.VISIBILITY_ONLY_ME)
    SettingsGroup.LANGUAGE -> languageValue
    SettingsGroup.DATA -> strings.text(UiTextSettings.DATA_VALUE)
    SettingsGroup.ABOUT -> appVersion
    SettingsGroup.DANGER_ZONE -> strings.text(UiTextSettings.DANGER_ZONE_VALUE)
}
