package io.tripventory.compose.countryprofile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.CountryFlag
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TravelSafetyBadge
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.accent
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.countryprofile.*
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.TravelSafety
import kotlinx.coroutines.launch

/**
 * Adaptive Country Profile screen (`#/country/<key>` and `#/country/<key>/<section>`).
 * - Phone (360–430 dp): slim top bar, flag + identity + score, 248 dp edge-to-edge cartography,
 *   expressive editorial line, compact decision line, anchored sections.
 * - Wide desktop (>= 840 dp): 43% sticky map & highlight spread + 57% scrolling narrative.
 * - Preserves back navigation, clears focus before removing nodes, dark-only TripventoryTheme.
 */
@Composable
internal fun CountryProfileScreen(
    api: TravelDataApi,
    countryKey: String,
    initialSection: String?,
    onBack: () -> Unit,
    onOpenCountry: (String) -> Unit,
    onSectionChanged: (String?) -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var profile by remember(countryKey) { mutableStateOf<CountryProfileDto?>(null) }
    var traveller by remember { mutableStateOf(TravellerSettingsDto()) }
    var fxHint by remember(countryKey) { mutableStateOf<MentalFxHint?>(null) }
    var loading by remember(countryKey) { mutableStateOf(true) }
    var errorMsg by remember(countryKey) { mutableStateOf<String?>(null) }
    var activeSection by remember(countryKey, initialSection) {
        mutableStateOf(initialSection?.lowercase() ?: "overview")
    }
    var reloadNonce by remember { mutableStateOf(0) }

    LaunchedEffect(countryKey, reloadNonce) {
        loading = true
        errorMsg = null
        cancellableRunCatching { api.getTravellerSettings() }
            .onSuccess { if (it != null) traveller = it }
        cancellableRunCatching { api.countryProfile(countryKey) }
            .onSuccess { loaded ->
                profile = loaded
                loading = false
                if (loaded == null) {
                    errorMsg = "Destination not found: $countryKey"
                } else {
                    val localCode = loaded.essentials.currencies.firstOrNull()?.code
                    val homeCode = traveller.referenceCurrency
                    if (localCode != null) {
                        if (localCode.equals(homeCode, ignoreCase = true)) {
                            fxHint = MentalFxEngine.evaluate(localCode, homeCode, 1.0)
                        } else {
                            cancellableRunCatching { api.fxRates(localCode, setOf(homeCode)) }
                                .onSuccess { fx ->
                                    val row = fx?.rows?.firstOrNull { it.quote.equals(homeCode, ignoreCase = true) }
                                    fxHint = MentalFxEngine.evaluate(
                                        localCurrency = localCode,
                                        homeCurrency = homeCode,
                                        rateHomePerLocal = row?.rate,
                                        publicationDate = row?.date,
                                        provider = row?.provider,
                                    )
                                }
                        }
                    }
                }
            }
            .onFailure {
                loading = false
                errorMsg = it.message ?: "Unable to load country profile"
            }
    }

    Surface(
        color = Color(0xFF101522),
        modifier = Modifier.fillMaxWidth().testTag("country-profile-screen"),
    ) {
        when {
            loading -> LoadingState()
            errorMsg != null || profile == null -> RetryState(
                error = io.tripventory.compose.common.UserFacingError(errorMsg ?: strings.text(UiTextCountryProfile.UNKNOWN)),
                onRetry = { reloadNonce++ },
            )
            else -> {
                val p = profile!!
                val selectSection: (String) -> Unit = { sec ->
                    focusManager.clearFocus(force = true)
                    activeSection = sec
                    onSectionChanged(sec.takeUnless { it == "overview" })
                }
                val toggleSaved: () -> Unit = {
                    val next = !p.saved
                    profile = p.copy(saved = next)
                    scope.launch {
                        cancellableRunCatching { api.setCountrySaved(p.mapKey, next) }
                    }
                }
                val toggleCheck: (String, Boolean) -> Unit = { itemKey, checked ->
                    profile = p.copy(
                        checklist = p.checklist.map { if (it.key == itemKey) it.copy(completed = checked) else it }
                    )
                    scope.launch {
                        cancellableRunCatching { api.setCountryChecklistItem(p.mapKey, itemKey, checked) }
                    }
                }

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val isWide = maxWidth >= 840.dp
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Slim 52 dp top bar
                        Row(
                            modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = {
                                    focusManager.clearFocus(force = true)
                                    onBack()
                                },
                                modifier = Modifier.testTag("cp-back-button"),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                            Text(
                                text = p.atlas.regionName ?: p.atlas.continentCode ?: "",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = toggleSaved,
                                modifier = Modifier.testTag("cp-save-button"),
                            ) {
                                Icon(
                                    imageVector = if (p.saved) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                    contentDescription = if (p.saved) "Saved" else "Save",
                                    tint = if (p.saved) Color(0xFF879CF3) else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (isWide) {
                            // Desktop editorial spread: 43% map & identity / 57% narrative
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(24.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column(
                                    modifier = Modifier.weight(0.43f),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    CountryIdentityBlock(p)
                                    CountryProfileCartography(
                                        profile = p,
                                        compareKey = traveller.homeCountryKey?.takeIf { !it.equals(p.mapKey, ignoreCase = true) },
                                        heightDp = 380,
                                    )
                                    p.headline?.let {
                                        Text(
                                            text = it,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = Color(0xFFDCE4F4),
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(0.57f),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    SectionTabsRow(activeSection, selectSection)
                                    CountryBodyContent(
                                        profile = p,
                                        section = activeSection,
                                        traveller = traveller,
                                        fxHint = fxHint,
                                        onToggleChecklist = toggleCheck,
                                        onSelectSection = selectSection,
                                    )
                                    Spacer(Modifier.height(24.dp))
                                }
                            }
                        } else {
                            // Phone / compact layout
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CountryIdentityBlock(p)
                                CountryProfileCartography(
                                    profile = p,
                                    heightDp = 244,
                                )
                                p.headline?.let {
                                    Text(
                                        text = it,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = Color(0xFFDCE4F4),
                                    )
                                }
                                DecisionLine(p, onClickPlan = { selectSection("plan") })
                                SectionTabsRow(activeSection, selectSection)
                                CountryBodyContent(
                                    profile = p,
                                    section = activeSection,
                                    traveller = traveller,
                                    fxHint = fxHint,
                                    onToggleChecklist = toggleCheck,
                                    onSelectSection = selectSection,
                                )
                                Spacer(Modifier.height(32.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CountryIdentityBlock(profile: CountryProfileDto) {
    val strings = LocalUiStrings.current
    val rarity = CountryRarity.of(profile.annualVisitors)
    val flagDto = remember(profile) {
        CountryItemDto(
            geoEntityId = profile.geoEntityId,
            name = profile.name,
            isoAlpha2 = profile.isoAlpha2,
            isoAlpha3 = profile.isoAlpha3,
            mapKey = profile.mapKey,
            flagEmoji = profile.flagEmoji,
            flagAssetKey = profile.flagAssetKey,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(modifier = Modifier
                .border(1.dp, rarity?.tier?.accent() ?: Color.Transparent, RoundedCornerShape(8.dp))
                .padding(3.dp)) {
                CountryFlag(flagDto, Modifier.size(width = 40.dp, height = 28.dp), emojiSize = 26.sp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (profile.visited) {
                    Text("✓ ${strings.text("cp.visited")}",
                        style = MaterialTheme.typography.labelMedium, color = Color(0xFF48B591))
                }
            }
            // Trailing numeric Destination Score
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = DestinationScoreEngine.formatDisplay(profile.score.total),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (profile.score.total != null) Color(0xFF879CF3) else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("cp-score-value"),
                )
                Text(
                    text = if (profile.score.total != null) {
                        strings.text(UiTextCountryProfile.SCORE_DEST)
                    } else {
                        strings.text(UiTextCountryProfile.SCORE_UNRATED)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // Prominent warning directly beneath identity when safety tier is elevated (>= CAUTION / 3)
        val safety = TravelSafety.of(profile.safetyLevel)
        if (safety != null && safety.level >= 3) {
            TravelSafetyBadge(safety = safety)
        }
    }
}

@Composable
private fun DecisionLine(profile: CountryProfileDto, onClickPlan: () -> Unit) {
    val strings = LocalUiStrings.current
    val sc = profile.score
    val range = if (sc.recommendedDaysMin != null && sc.recommendedDaysMax != null) {
        "${sc.recommendedDaysMin}–${sc.recommendedDaysMax} days"
    } else "—"
    val summary = buildList {
        add(range)
        if (sc.count90Plus > 0) add("${sc.count90Plus} (9+)")
        if (sc.count95Plus > 0) add("${sc.count95Plus} (9.5+)")
    }.joinToString("  ·  ")
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = summary,
            style = MaterialTheme.typography.labelLarge,
            color = Color(0xFFCBD6FF),
        )
        Button(
            onClick = onClickPlan,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF879CF3), contentColor = Color(0xFF0E1422)),
            shape = RoundedCornerShape(50),
            modifier = Modifier.testTag("cp-plan-cta"),
        ) {
            Text(text = strings.text(UiTextCountryProfile.NAV_PLAN), fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SectionTabsRow(active: String, onSelect: (String) -> Unit) {
    val strings = LocalUiStrings.current
    val tabs = listOf(
        "overview" to strings.text(UiTextCountryProfile.NAV_OVERVIEW),
        "plan" to strings.text(UiTextCountryProfile.NAV_PLAN),
        "essentials" to strings.text(UiTextCountryProfile.NAV_ESSENTIALS),
        "atlas" to strings.text(UiTextCountryProfile.NAV_ATLAS),
        "my-story" to strings.text(UiTextCountryProfile.NAV_MY_STORY),
        "landing" to strings.text(UiTextCountryProfile.LANDING_PACK),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Wrap instead of hiding destinations off-screen. Equal-width compact rows remain tappable at large text sizes.
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup().testTag("cp-tabs"),
            maxItemsInEachRow = if (maxWidth < 560.dp) 3 else 6,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            tabs.forEach { (key, label) ->
                val selected = active == key
                Box(
                    modifier = Modifier.weight(1f)
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) Color(0xFF879CF3).copy(alpha = 0.24f) else Color(0xFF202A3C))
                        .selectable(selected = selected, role = Role.Tab) { onSelect(key) }
                        .padding(horizontal = 8.dp, vertical = 7.dp)
                        .testTag("cp-tab-$key"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) Color(0xFFCBD6FF) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CountryBodyContent(
    profile: CountryProfileDto,
    section: String,
    traveller: TravellerSettingsDto,
    fxHint: MentalFxHint?,
    onToggleChecklist: (String, Boolean) -> Unit,
    onSelectSection: (String) -> Unit,
) {
    when (section) {
        "plan" -> CountryPlanSection(profile)
        "essentials" -> CountryEssentialsSection(
            profile = profile,
            travellerSettings = traveller,
            fxHint = fxHint,
            onToggleChecklist = onToggleChecklist,
            onOpenLandingView = { onSelectSection("landing") },
        )
        "atlas" -> CountryAtlasSection(profile)
        "my-story" -> CountryStorySection(profile)
        "landing" -> CountryLandingView(profile, traveller, fxHint)
        else -> {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                CountryEssentialsSection(
                    profile = profile,
                    travellerSettings = traveller,
                    fxHint = fxHint,
                    onToggleChecklist = onToggleChecklist,
                    onOpenLandingView = { onSelectSection("landing") },
                )
                CountryPlanSection(profile)
                CountryAtlasSection(profile)
                CountryStorySection(profile)
            }
        }
    }
}

/** 1-tap offline "Po wylądowaniu" view combining time, cash/FX, phrase, and emergency numbers. */
@Composable
private fun CountryLandingView(
    profile: CountryProfileDto,
    traveller: TravellerSettingsDto,
    fxHint: MentalFxHint?,
) {
    val strings = LocalUiStrings.current
    val ess = profile.essentials
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFF1A2233),
        modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp).testTag("cp-landing-view"),
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "${strings.text(UiTextCountryProfile.LANDING_PACK)} · ${profile.name}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF879CF3),
            )
            ess.currencies.firstOrNull()?.let { cur ->
                Text(
                    text = "${cur.code} → ${traveller.referenceCurrency}: ${fxHint?.symbolLabel?.ifEmpty { strings.text(UiTextCountryProfile.FX_UNAVAILABLE) } ?: strings.text(UiTextCountryProfile.FX_UNAVAILABLE)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            EmergencyNumbersSummary(ess.emergency)
            ess.phrases.firstOrNull()?.let { ph ->
                Text(ph.nativeText, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                ph.transliteration?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                text = strings.text("cp.landing.reference"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
