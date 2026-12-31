package io.tripventory.compose.countryprofile

import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.time.Clock
import kotlin.time.Instant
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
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
import io.tripventory.compose.CUSTOM_FLAGS
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.countryFlagArtworkKey
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.countryprofile.*
import io.tripventory.shared.domain.TravelSafety
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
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
    legacyCurrency: String?,
    initialSection: String?,
    onBack: () -> Unit,
    onSectionChanged: (String?) -> Unit = {},
    backLabel: String? = null,
    focusBackOnArrival: Boolean = false,
    /** Increases after a visit changes, to refresh the visited state without rebuilding the page. */
    visitRevision: Int = 0,
    collector: CountryCollectorSlots? = null,
    onProfileLoaded: (CountryProfileDto) -> Unit = {},
    /** Called instead of showing an error when this territory has no profile. */
    onUnavailable: (() -> Unit)? = null,
    readCache: OfflineReadCache? = null,
    offlineOutbox: OfflineOutbox? = null,
    airportCatalogue: AirportOfflineCatalogue? = null,
    accountNamespace: String = "",
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var profile by remember(countryKey) { mutableStateOf<CountryProfileDto?>(null) }
    var traveller by remember(api, legacyCurrency) { mutableStateOf(TravellerSettingsDto().migrateLegacyCurrency(legacyCurrency)) }
    var fxHint by remember(countryKey) { mutableStateOf<MentalFxHint?>(null) }
    var loading by remember(countryKey) { mutableStateOf(true) }
    var errorMsg by remember(countryKey) { mutableStateOf<String?>(null) }
    var activeSection by remember(countryKey, initialSection) {
        mutableStateOf(initialSection?.lowercase() ?: "overview")
    }
    var reloadNonce by remember { mutableStateOf(0) }

    val savePassport: suspend (String) -> Unit = { iso ->
        // Read before writing so a failed initial load cannot reset unrelated preferences.
        val current = api.getTravellerSettings() ?: TravellerSettingsDto()
        val next = (listOf(iso) + current.passportNationalities).distinct()
        // The server truncates to five. Never silently evict a saved passport.
        check(next.size <= 5)
        val saved = api.updateTravellerSettings(current.copy(
            passportNationalities = next, passportDeclined = false,
        ))
        traveller = saved.migrateLegacyCurrency(legacyCurrency)
    }
    LaunchedEffect(api, countryKey, reloadNonce, strings.language.code, legacyCurrency) {
        loading = true
        errorMsg = null
        fxHint = null
        traveller = TravellerSettingsDto().migrateLegacyCurrency(legacyCurrency)
        cancellableRunCatching { api.getTravellerSettings() }
            .onSuccess { traveller = (it ?: TravellerSettingsDto()).migrateLegacyCurrency(legacyCurrency) }
        cancellableRunCatching {
            cancellableRunCatching { api.countryProfile(countryKey) }.getOrNull()
                ?: bundledArrival(countryKey)?.copy(dataVersion = "offline")
        }
            .onSuccess { loaded ->
                profile = loaded
                loading = false
                if (loaded != null) onProfileLoaded(loaded)
                if (loaded == null) {
                    onUnavailable?.invoke()
                    errorMsg = "Destination not found: $countryKey"
                } else {
                    val localCode = loaded.essentials.currencies.firstOrNull()?.code
                    val homeCode = traveller.referenceCurrency
                    if (localCode != null && loaded.dataVersion != "offline") {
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
                                        ageHours = row?.let { quoteAge(it, fx?.stale == true, Clock.System.now()) },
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

    LaunchedEffect(visitRevision) {
        if (visitRevision == 0) return@LaunchedEffect
        cancellableRunCatching { api.countryProfile(countryKey) }.getOrNull()?.let { fresh ->
            profile = profile?.copy(visited = fresh.visited, story = fresh.story, allowManualCountryMarking = fresh.allowManualCountryMarking)
        }
    }

    Surface(
        color = Color(0xFF101522),
        modifier = Modifier.fillMaxWidth().testTag("country-profile-screen"),
    ) {
        when {
            loading -> Column {
                CountryBackButton(backLabel, focusBackOnArrival, onBack)
                LoadingState()
            }
            errorMsg != null || profile == null -> Column {
                CountryBackButton(backLabel, focusBackOnArrival, onBack)
                RetryState(
                    error = io.tripventory.compose.common.UserFacingError(errorMsg ?: strings.text(UiTextCountryProfile.UNKNOWN)),
                    onRetry = { reloadNonce++ },
                )
            }
            else -> {
                val p = profile!!
                val offline = p.dataVersion == "offline"
                val landing = offline || activeSection == "landing"
                // A live refusal is authoritative. Only the bundled offline profile can
                // consult the current owner's previously stored consent.
                var manualAllowed by remember(api, readCache, countryKey, p.allowManualCountryMarking, offline) {
                    mutableStateOf(
                        if (!offline) p.allowManualCountryMarking
                        else readCache?.takeUnless { it.privateReadDenied(OfflineReadCache.KEY_COUNTRIES_PROGRESS) }
                            ?.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())
                            ?.allowManualCountryMarking == true
                    )
                }
                var visitComposerOpen by remember(accountNamespace, countryKey) { mutableStateOf(false) }
                val activeCollector = collector?.takeIf { it.entityId == p.geoEntityId }
                val hasQuickVisit = activeCollector != null && offlineOutbox != null && !landing && accountNamespace.isNotBlank()
                val selectSection: (String) -> Unit = { sec ->
                    focusManager.clearFocus(force = true)
                    activeSection = sec
                    onSectionChanged(sec.takeUnless { it == "overview" })
                }
                var saving by remember(api, countryKey) { mutableStateOf(false) }
                val toggleSaved: () -> Unit = {
                    val next = !p.saved
                    saving = true
                    profile = p.copy(saved = next)
                    scope.launch {
                        val result = cancellableRunCatching { api.setCountrySaved(p.mapKey, next) }
                        profile = profile?.copy(saved = result.getOrDefault(p.saved))
                        saving = false
                    }
                }
                val toggleCheck: (String, Boolean) -> Unit = { itemKey, checked ->
                    profile = p.copy(
                        checklist = p.checklist.map { if (it.key == itemKey) it.copy(completed = checked) else it }
                    )
                    scope.launch {
                        cancellableRunCatching { api.setCountryChecklistItem(p.mapKey, itemKey, checked) }
                            .onFailure {
                                profile = profile?.let { current ->
                                    current.copy(checklist = current.checklist.map {
                                        if (it.key == itemKey && it.completed == checked) it.copy(completed = !checked) else it
                                    })
                                }
                            }
                    }
                }

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val isWide = maxWidth >= 840.dp
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Slim 52 dp top bar
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CountryBackButton(backLabel.takeUnless { landing }, focusBackOnArrival) {
                                if (landing && !offline) selectSection("overview") else onBack()
                            }
                            Text(
                                text = p.atlas.regionName ?: p.atlas.continentCode ?: "",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (!landing) IconButton(
                                onClick = { selectSection("landing") },
                                modifier = Modifier.testTag("cp-open-landing"),
                            ) {
                                val description = strings.text(UiTextCountryProfile.LANDING_PACK)
                                Canvas(Modifier.size(24.dp).semantics { contentDescription = description }) {
                                    val ink = Color(0xFFB8C8FF)
                                    val path = androidx.compose.ui.graphics.Path().apply {
                                        moveTo(0f, size.height * .26f)
                                        for ((x,y) in listOf(.12f to .28f,.22f to .43f,.43f to .48f,.28f to .04f,
                                            .40f to .07f,.67f to .54f,.91f to .60f,.99f to .70f,.92f to .75f,.08f to .54f)) {
                                            lineTo(size.width*x,size.height*y)
                                        }
                                        close()
                                    }
                                    drawPath(path, ink)
                                    drawLine(ink, Offset(0f,size.height*.91f), Offset(size.width,size.height*.91f), 1.6.dp.toPx())
                                }
                            }
                            if (!landing) IconButton(
                                enabled = !saving,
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

                        if (landing) {
                            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp), contentAlignment = Alignment.TopCenter) {
                                CountryLandingView(p, traveller, savePassport, fxHint)
                            }
                        } else if (isWide) {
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
                                    CountryIdentityBlock(p) { selectSection("plan") }
                                    activeCollector?.header?.invoke(!hasQuickVisit)
                                    CountryProfileCartography(
                                        profile = p,
                                        compareKey = traveller.homeCountryKey?.takeIf { !it.equals(p.mapKey, ignoreCase = true) },
                                        heightDp = 380,
                                    )
                                    (if (p.mapKey == "ISL") strings.text("cp.guide.isl") else p.headline)?.let {
                                        Text(
                                            text = it,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = Color(0xFFDCE4F4),
                                        )
                                    }
                                    if (p.machineTranslated) CountryTranslationBadge()
                                    DecisionLine(p) { selectSection("plan") }
                                    if (hasQuickVisit && activeCollector?.checkInOpen == false) CountryProfileVisitBar(
                                        profile = p,
                                        api = api,
                                        readCache = readCache,
                                        offlineOutbox = requireNotNull(offlineOutbox),
                                        manualAllowed = manualAllowed,
                                        onManualAllowedChanged = { manualAllowed = it },
                                        accountNamespace = accountNamespace,
                                        currentInk = requireNotNull(activeCollector).currentInk,
                                        onCommitted = requireNotNull(activeCollector).onQuickVisitSaved,
                                        onQueued = requireNotNull(activeCollector).onQuickVisitQueued,
                                        expanded = visitComposerOpen,
                                        onExpandedChange = { visitComposerOpen = it },
                                    )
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
                                        savePassport = savePassport,
                                        fxHint = fxHint,
                                        onToggleChecklist = toggleCheck,
                                        collector = activeCollector,
                                        airportCatalogue = airportCatalogue,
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
                                CountryIdentityBlock(p) { selectSection("plan") }
                                activeCollector?.header?.invoke(!hasQuickVisit)
                                CountryProfileCartography(
                                    profile = p,
                                    heightDp = 208,
                                )
                                (if (p.mapKey == "ISL") strings.text("cp.guide.isl") else p.headline)?.let {
                                    Text(
                                        text = it,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = Color(0xFFDCE4F4),
                                    )
                                }
                                if (p.machineTranslated) CountryTranslationBadge()
                                DecisionLine(p, onClickPlan = { selectSection("plan") })
                                if (hasQuickVisit && activeCollector?.checkInOpen == false) CountryProfileVisitBar(
                                    profile = p,
                                    api = api,
                                    readCache = readCache,
                                    offlineOutbox = requireNotNull(offlineOutbox),
                                    manualAllowed = manualAllowed,
                                    onManualAllowedChanged = { manualAllowed = it },
                                    accountNamespace = accountNamespace,
                                    currentInk = requireNotNull(activeCollector).currentInk,
                                    onCommitted = requireNotNull(activeCollector).onQuickVisitSaved,
                                    onQueued = requireNotNull(activeCollector).onQuickVisitQueued,
                                    expanded = visitComposerOpen,
                                    onExpandedChange = { visitComposerOpen = it },
                                )
                                SectionTabsRow(activeSection, selectSection)
                                CountryBodyContent(
                                    profile = p,
                                    section = activeSection,
                                    traveller = traveller,
                                    savePassport = savePassport,
                                    fxHint = fxHint,
                                    onToggleChecklist = toggleCheck,
                                    collector = activeCollector,
                                    airportCatalogue = airportCatalogue,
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
private fun CountryIdentityBlock(profile: CountryProfileDto, onScore: () -> Unit) {
    val strings = LocalUiStrings.current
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
            val flag = Modifier.size(42.dp, when (profile.mapKey) { "ISL" -> 30.dp; "BGD" -> 25.dp; else -> 28.dp })
                .clip(RoundedCornerShape(4.dp))
            when (profile.mapKey) {
                "ISL" -> Canvas(flag) {
                    drawRect(Color(0xFF02529C))
                    val u = size.width / 25f
                    val v = size.height / 18f
                    for ((half, ink) in listOf(2f to Color.White, 1f to Color(0xFFDC1E35))) {
                        drawRect(ink, Offset((9f-half)*u,0f), Size(2f*half*u,size.height))
                        drawRect(ink, Offset(0f,(9f-half)*v), Size(size.width,2f*half*v))
                    }
                }
                "JPN" -> Canvas(flag) { drawRect(Color.White); drawCircle(Color(0xFFBC002D), size.height * .3f) }
                "BGD" -> Canvas(flag) {
                    drawRect(Color(0xFF006A4E))
                    drawCircle(Color(0xFFF42A41), size.width * .2f, Offset(size.width * .45f, size.height / 2))
                }
                else -> Box(contentAlignment = Alignment.Center) {
                    // Drawn flags have no intrinsic size; emoji flags keep their own.
                    val drawn = (countryFlagArtworkKey(flagDto.mapKey, flagDto.flagAssetKey) ?: flagDto.mapKey) in CUSTOM_FLAGS
                    CountryFlag(flagDto, if (drawn) flag else Modifier, emojiSize = 26.sp)
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = profile.name,
                    modifier = Modifier.testTag("cp-name"),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                profile.atlas.endonym?.takeIf { it.isNotBlank() && it != profile.name }?.let {
                    Text(countryNativeText(profile.mapKey, it), modifier = Modifier.testTag("cp-native-name"),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (profile.visited) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color(0xFF48B591))
                        val visited = listOfNotNull(strings.text("cp.visited"), profile.story.lastVisitedOn?.let(strings::date))
                        Text(visited.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = Color(0xFF48B591))
                    }
                }
            }
            // Trailing numeric Destination Score
            Column(Modifier.testTag("cp-score-value").clickable(onClick = onScore).widthIn(max = 112.dp), horizontalAlignment = Alignment.End) {
                Text(
                    text = DestinationScoreEngine.formatDisplay(profile.score.total),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (profile.score.total != null) Color(0xFF879CF3) else MaterialTheme.colorScheme.onSurfaceVariant,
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
        val population = profile.population ?: profile.atlas.population
        if (population != null || profile.annualVisitors != null) {
            io.tripventory.compose.CountryFactsRow(population, profile.annualVisitors,
                MaterialTheme.colorScheme.primary, tagPrefix = "cp-country")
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
        "${sc.recommendedDaysMin}–${sc.recommendedDaysMax} ${strings.text(UiTextCountryProfile.ENTRY_DAYS)}"
    } else "—"
    val summary = buildList {
        add(range)
        if (sc.count90Plus > 0) add(strings.text("cp.score.sights_90", sc.count90Plus))
        if (sc.count95Plus > 0) add(strings.text("cp.score.sights_95", sc.count95Plus))
    }.joinToString("  ·  ")
    Text(summary, modifier = Modifier.testTag("cp-decision-line").clickable(onClick = onClickPlan).padding(vertical = 4.dp),
        style = MaterialTheme.typography.labelLarge, color = Color(0xFFCBD6FF))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SectionTabsRow(active: String, onSelect: (String) -> Unit) {
    val strings = LocalUiStrings.current
    val tabs = listOf(
        "overview" to strings.text(UiTextCountryProfile.NAV_OVERVIEW),
        "plan" to strings.text(UiTextCountryProfile.NAV_PLAN),
        "atlas" to strings.text(UiTextCountryProfile.NAV_ATLAS),
        "my-story" to strings.text(UiTextCountryProfile.NAV_MY_STORY),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Wrap instead of hiding destinations off-screen. Equal-width compact rows remain tappable at large text sizes.
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup().testTag("cp-tabs"),
            maxItemsInEachRow = if (maxWidth < 285.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.4f) 2 else 4,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            tabs.forEach { (key, label) ->
                val selected = active == key || (active == "essentials" && key == "overview")
                Box(
                    modifier = Modifier.weight(1f)
                        .heightIn(min = 44.dp)
                        .drawBehind {
                            if (selected) drawLine(Color(0xFF9AACFF), Offset(0f, size.height), Offset(size.width, size.height), 4.dp.toPx())
                        }
                        .selectable(selected = selected, role = Role.Tab) { onSelect(key) }
                        .padding(horizontal = 1.dp, vertical = 6.dp)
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
    savePassport: suspend (String) -> Unit,
    fxHint: MentalFxHint?,
    onToggleChecklist: (String, Boolean) -> Unit,
    collector: CountryCollectorSlots?,
    airportCatalogue: AirportOfflineCatalogue? = null,
) {
    when (section) {
        "plan" -> CountryPlanSection(profile, airportCatalogue = airportCatalogue)
        "atlas" -> CountryAtlasSection(profile)
        // Real visits replace the summary; it stays only while they are unavailable (offline).
        "my-story" -> if (collector != null) collector.story() else CountryStorySection(profile)
        else -> {
            CountryEssentialsSection(profile, traveller, savePassport, fxHint, onToggleChecklist)
            collector?.places?.invoke()
        }
    }
}

@Composable
private fun CountryLandingView(
    profile: CountryProfileDto,
    traveller: TravellerSettingsDto,
    savePassport: suspend (String) -> Unit,
    fxHint: MentalFxHint?,
) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFF1A2233),
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().testTag("cp-landing-view"),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "${strings.text(UiTextCountryProfile.LANDING_PACK)} · ${profile.name}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF879CF3),
            )
            if (profile.dataVersion == "offline") Text(strings.text("cp.guide.offline"))
            CountryEssentialsSection(profile, traveller, savePassport, fxHint, { _, _ -> }, arrival = true)
            EmergencyNumbersSummary(profile.essentials.emergency)
        }
    }
}

internal fun quoteAge(row: FxRateRowDto, stale: Boolean, now: Instant): Long {
    val published = runCatching { Instant.parse("${row.date}T00:00:00Z") }.getOrNull() ?: return Long.MAX_VALUE
    if (published > now) return Long.MAX_VALUE
    val age = (now - published).inWholeHours
    return if (stale) maxOf(age, MentalFxEngine.FRESH_HOURS + 1) else age
}
