package io.tripventory.compose.wrapped

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.BinaryFile
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.StepDateRangeField
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.UiTextPrivacy
import io.tripventory.compose.UiTextTravelFilm
import io.tripventory.compose.UiTextYearMap
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.encodePng
import io.tripventory.compose.motion.CollectorPreviewContent
import io.tripventory.compose.motion.collectorFontFamily
import io.tripventory.compose.motion.editorial.EditorialMotionStudioPanel
import io.tripventory.compose.motion.export.WrappedMotionExportEnvironment
import io.tripventory.compose.platformCopyTextConfirmed
import io.tripventory.compose.platformWebBaseUrl
import io.tripventory.compose.rememberSaveBinaryFile
import io.tripventory.compose.rememberSaveBinaryFiles
import io.tripventory.compose.wrapped.film.TravelFilmPanel
import io.tripventory.compose.wrapped.film.YearMapPanel
import io.tripventory.shared.api.CreateRedactedSnapshotRequestDto
import io.tripventory.shared.api.CreatedRedactedSnapshotDto
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacyVisibilityDto
import io.tripventory.shared.domain.wrapped.AtlasRingDomain
import io.tripventory.shared.domain.wrapped.WrappedDeckBuilder
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.domain.wrapped.WrappedRedaction
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Travel Wrapped studio (TV-270): pick the period and the 9:16 or 4:5 format, switch redactions on, browse the cards (buttons, or the
 * arrow keys) and save or share the current one as a PNG. Slides are rebuilt from [input] on every change and never stored.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WrappedStudioScreen(
    input: WrappedInput, api: TravelDataApi, onBack: () -> Unit, initialRange: WrappedRange? = null, initialKind: WrappedSlideKind? = null,
    placeCatalogue: PlaceOfflineCatalogue? = null,
    accountNamespace: String = "local",
    exportEnvironment: WrappedMotionExportEnvironment? = null,
    hostExportController: io.tripventory.compose.motion.export.WrappedMotionExportController? = null,
    exploreStore: io.tripventory.compose.explore.ExploreStateStore? = null,
    initialStory: io.tripventory.shared.domain.wrapped.WrappedStoryLaunch? = null,
    travelFilms: io.tripventory.shared.domain.wrapped.TravelFilmHistory? = input.travelFilms,
    filmSourceCurrent: () -> Boolean = { travelFilms != null },
    filmCanSave: () -> Boolean = { false },
) {
    val demoRestricted = io.tripventory.compose.LocalDemoPrivateActionsBlocked.current
    val strings = LocalUiStrings.current
    val measurer = rememberTextMeasurer()
    val fonts = collectorFontFamily()
    var year by remember { mutableStateOf(initialStory?.year) }
    val hasSelection = initialStory?.kind?.needsRef == true && initialStory.from == null
    var useSelection by remember(initialStory) { mutableStateOf(hasSelection) }
    // A journey deck (TV-375): the Journey chip shows a date-range picker; a prefilled range (from the Logbook) opens it already set.
    var rangeMode by remember { mutableStateOf(initialRange != null || (initialStory?.from != null && initialStory.to != null)) }
    var rangeFrom by remember { mutableStateOf(initialRange?.start?.toString() ?: initialStory?.from.orEmpty()) }
    var rangeTo by remember { mutableStateOf(initialRange?.end?.toString() ?: initialStory?.to.orEmpty()) }
    val range = if (rangeMode) WrappedRange.parse(rangeFrom, rangeTo) else null
    val selectedPeriod = year?.toString() ?: range?.let { "${it.start}-to-${it.end}" } ?: if (rangeMode) "journey" else "all-time"
    var format by remember { mutableStateOf(WrappedFormat.STORY_9_16) }
    var redaction by remember { mutableStateOf(WrappedRedaction()) }
    val period = if (redaction.hideDates || redaction.numbersOnly) "private" else selectedPeriod
    var index by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    // Optional title of the Worldmark templates: lives in this session only, is never saved, and "Figures only" removes it.
    var displayName by remember { mutableStateOf("") }
    var typing by remember { mutableStateOf(false) }
    var coverDomains by remember(input) { mutableStateOf<Set<AtlasRingDomain>?>(null) }
    var pendingKind by remember { mutableStateOf(initialKind) }
    var studioTab by remember(api, accountNamespace) { mutableStateOf(if (initialStory != null) WrappedStudioTab.VIDEO else WrappedStudioTab.CARDS) }
    var travelFilm by remember(api, accountNamespace) { mutableStateOf(false) }
    // "My year on the map": the countries of one year. Never open together with the Travel film.
    var yearMap by remember(api, accountNamespace) { mutableStateOf(false) }
    val yearMapShelf = remember(api, accountNamespace) { io.tripventory.compose.wrapped.film.YearMapShelf() }
    val selectionVisible = useSelection && studioTab == WrappedStudioTab.VIDEO && !travelFilm && !yearMap && year == null && !rangeMode
    var videoPreferences by remember(input) { mutableStateOf(WrappedVideoPreferences()) }
    var linkBusy by remember { mutableStateOf(false) }
    var sharedSnapshot by remember { mutableStateOf<CreatedRedactedSnapshotDto?>(null) }
    var sharedLinkYear by remember { mutableStateOf<Int?>(null) }
    val saveFile = rememberSaveBinaryFile()
    val saveFiles = rememberSaveBinaryFiles()
    val webBaseUrl = sharedSnapshotOrigin(platformWebBaseUrl())
    // Returning to the same selection creates new UI state; responses must target that exact instance.
    val shareSelection = remember(year, rangeMode, studioTab) { Any() }
    val currentShareSelection by rememberUpdatedState(shareSelection)
    var preparedShareLink by remember(year, rangeMode, studioTab) { mutableStateOf<String?>(null) }
    var showManualShareLink by remember(year, rangeMode, studioTab) { mutableStateOf(false) }
    var shareMessage by remember(year, rangeMode, studioTab) { mutableStateOf<String?>(null) }
    var sharingMenuExpanded by remember(year, rangeMode, studioTab) { mutableStateOf(false) }
    var shareLinkPanelVisible by remember(year, rangeMode, studioTab) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val atlas = rememberWrappedAtlas(placeCatalogue, exploreStore, accountNamespace, strings.language.code)
    val atlasYears = if (studioTab == WrappedStudioTab.CARDS) atlas.input?.years.orEmpty() else emptyList()
    val filmMode = studioTab == WrappedStudioTab.VIDEO && travelFilm
    val yearMapMode = studioTab == WrappedStudioTab.VIDEO && yearMap
    val years = remember(input, atlasYears, filmMode, travelFilms) {
        val available = if (filmMode) travelFilms?.films?.keys.orEmpty() else
            input.flights.map { it.year } + input.places.mapNotNull { it.year } + input.trips.mapNotNull { it.year } +
                input.countries.mapNotNull { country -> country.lastVisitedOn?.let { date ->
                    runCatching { kotlinx.datetime.LocalDate.parse(date).year }.getOrNull()
                } } + input.videoFlightCountsByYear?.keys.orEmpty() + input.annualByYear.keys + atlasYears
        available.filter { it in 1900..2100 }.distinct().sortedDescending()
    }
    LaunchedEffect(filmMode, yearMapMode, years) {
        if (filmMode || yearMapMode) {
            if (years.none { it == year }) year = years.firstOrNull()
            rangeMode = false
        }
    }
    // The local studio can have fewer activities than the server's logbook.
    val enoughForJourney = remember(input, range) {
        range != null && input.flights.count { range.contains(it.span) } +
            input.trips.count { range.contains(it.span) } + input.places.count { range.contains(it.span) } >= 2
    }
    val effectiveInput = rememberAnnualWrappedInputs(
        input,
        year.takeIf { !rangeMode && studioTab == WrappedStudioTab.CARDS },
        api,
        accountNamespace
    )
    val baseSlides = remember(effectiveInput, year, range, rangeMode, studioTab) {
        // Journey chip without valid dates yet: nothing to show (never the all-time deck under a Journey label).
        if (studioTab != WrappedStudioTab.CARDS || (rangeMode && !enoughForJourney)) emptyList()
        else WrappedDeckBuilder.build(effectiveInput, year, WrappedRedaction(), range)
    }
    val rawSlides = remember(baseSlides, atlas.input, year, range, rangeMode, enoughForJourney, studioTab) {
        if (studioTab != WrappedStudioTab.CARDS || (rangeMode && !enoughForJourney)) baseSlides
        else baseSlides + atlas.input?.slides(year, range).orEmpty()
    }
    val indexedSlides = remember(rawSlides, redaction) { redactedEntries(rawSlides, redaction) }
    val slides = indexedSlides.map { it.second }
    LaunchedEffect(slides) {
        if (studioTab == WrappedStudioTab.CARDS) {
            pendingKind?.let { kind -> slides.indexOfFirst { it.kind == kind }.takeIf { it >= 0 }?.let { index = it }; pendingKind = null }
        }
    }
    val current = index.coerceIn(0, (slides.size - 1).coerceAtLeast(0))
    val shownName = displayName.takeUnless { redaction.numbersOnly }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // Keep the arrow keys working after a click on a period chip or a card change by taking the focus back.
    LaunchedEffect(year, rangeMode, index, studioTab) {
        if (studioTab == WrappedStudioTab.CARDS) runCatching { focus.requestFocus() }
    }

    fun go(to: Int) {
        index = to.coerceIn(0, (slides.size - 1).coerceAtLeast(0))
        message = null
    }

    fun changePrivacy(next: WrappedRedaction) {
        val source = indexedSlides.getOrNull(current)?.first
        val newEntries = redactedEntries(rawSlides, next)
        index = newEntries.indexOfFirst { it.first == source }.takeIf { it >= 0 }
            ?: newEntries.indexOfFirst { it.second.kind == WrappedSlideKind.EXPLORE }
                .takeIf { it >= 0 && slides.getOrNull(current)?.kind == WrappedSlideKind.STAMP_SHEET }
            ?: newEntries.indexOfFirst { source != null && it.first > source }.takeIf { it >= 0 }
            ?: (newEntries.size - 1).coerceAtLeast(0)
        redaction = next
        message = null
    }

    @Composable
    fun Periods() {
        WrappedFilterGroup(strings.text(UiTextWrapped.GROUP_PERIOD)) {
            if (hasSelection && studioTab == WrappedStudioTab.VIDEO && !travelFilm && !yearMap) {
                WrappedChip(strings.text("motion.story.hook.selection"), null, selectionVisible, "wrapped-period-selection") {
                    year = null; rangeMode = false; useSelection = true; go(0)
                }
            }
            // A film always tells one year.
            if (studioTab != WrappedStudioTab.VIDEO || !(travelFilm || yearMap)) WrappedChip(strings.text(UiTextWrapped.LIFETIME), null, year == null && !rangeMode && !selectionVisible, "wrapped-period-lifetime") { useSelection = false; year = null; rangeMode = false; go(0) }
            years.forEach { y -> WrappedChip(strings.text(UiTextWrapped.YEAR, y), null, year == y, "wrapped-period-$y") { year = y; rangeMode = false; go(0) } }
            if (!filmMode && !yearMapMode && (studioTab == WrappedStudioTab.CARDS || rangeMode)) {
                WrappedChip(strings.text(UiTextWrapped.RANGE_CHIP), null, rangeMode, "wrapped-period-range") { year = null; rangeMode = true; go(0) }
            }
        }
        if (rangeMode && !filmMode && !yearMapMode) {
            StepDateRangeField(
                from = rangeFrom, to = rangeTo, onChange = { f, t -> rangeFrom = f; rangeTo = t; go(0) },
                label = strings.text(UiTextWrapped.RANGE_LABEL), tag = "wrapped-range", modifier = Modifier.fillMaxWidth()
            )
        }
    }

    @Composable
    fun PeriodAndFormat() {
        @Composable
        fun Groups() {
            Periods()
            WrappedFilterGroup(strings.text(UiTextWrapped.GROUP_FORMAT)) {
                WrappedChip(strings.text(UiTextWrapped.FORMAT_STORY), null, format == WrappedFormat.STORY_9_16, "wrapped-format-story") { format = WrappedFormat.STORY_9_16; message = null }
                WrappedChip(strings.text(UiTextWrapped.FORMAT_PORTRAIT), null, format == WrappedFormat.PORTRAIT_4_5, "wrapped-format-portrait") { format = WrappedFormat.PORTRAIT_4_5; message = null }
            }
            if (studioTab == WrappedStudioTab.CARDS) {
                val on = listOf(redaction.hideDates, redaction.hideFlightNumbers, redaction.numbersOnly).count { it }
                WrappedFilterGroup(strings.text(UiTextWrapped.GROUP_PRIVACY), "$on/3", on > 0) {
                    WrappedChip(strings.text(UiTextWrapped.HIDE_DATES), null, redaction.hideDates, "wrapped-hide-dates") { changePrivacy(redaction.copy(hideDates = !redaction.hideDates)) }
                    WrappedChip(strings.text(UiTextWrapped.HIDE_FLIGHT_NUMBERS), null, redaction.hideFlightNumbers, "wrapped-hide-flight-numbers") { changePrivacy(redaction.copy(hideFlightNumbers = !redaction.hideFlightNumbers)) }
                    WrappedChip(strings.text(UiTextWrapped.FIGURES_ONLY), null, redaction.numbersOnly, "wrapped-figures-only") { changePrivacy(redaction.copy(numbersOnly = !redaction.numbersOnly)) }
                }
            }
        }
        if (studioTab == WrappedStudioTab.CARDS) {
            WrappedFilterCard(Modifier.testTag("wrapped-controls")) { Groups() }
        } else Groups()
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val isDesktopWidth = maxWidth >= 760.dp
        var editorialAccess by remember(api, accountNamespace, isDesktopWidth) { mutableStateOf(false) }
        var editorialRevoked by remember(api, accountNamespace) { mutableStateOf(false) }
        LaunchedEffect(api, accountNamespace, isDesktopWidth) {
            editorialAccess = if (!demoRestricted && isDesktopWidth) {
                cancellableRunCatching { api.editorialMotionAccess() }.getOrNull() == true
            } else {
                false
            }
            if (editorialAccess) editorialRevoked = false
        }
        LaunchedEffect(editorialAccess, isDesktopWidth) {
            if ((!editorialAccess || !isDesktopWidth) && studioTab == WrappedStudioTab.EDITORIAL) {
                studioTab = WrappedStudioTab.CARDS
            }
        }

        Column(
            // The key handler sits before (outside) focusable(), so it also sees keys while the Column itself holds the focus.
            Modifier.fillMaxWidth().testTag("wrapped-studio")
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape &&
                        (sharingMenuExpanded || shareLinkPanelVisible)
                    ) {
                        sharingMenuExpanded = false
                        shareLinkPanelVisible = false
                        true
                    } else false
                }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    if (typing) return@onKeyEvent false
                    if (studioTab != WrappedStudioTab.CARDS) return@onKeyEvent false
                    if (slides.isEmpty()) return@onKeyEvent false
                    when (event.key) {
                        Key.DirectionRight, Key.PageDown -> { go(current + 1); true }
                        Key.DirectionLeft, Key.PageUp -> { go(current - 1); true }
                        Key.MoveHome -> { go(0); true }
                        Key.MoveEnd -> { go(slides.size - 1); true }
                        else -> false
                    }
                }
                // Only the keys need this focus. focusable() would also scroll the tall page and hide its title.
                .focusRequester(focus).focusTarget(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            StudioHeader(strings.text(UiTextWrapped.INTRO).takeIf { studioTab == WrappedStudioTab.CARDS }, onBack)
            fun open(tab: WrappedStudioTab) {
                focusManager.clearFocus(force = true)
                typing = false
                studioTab = tab
            }
            @Composable
            fun Styles() {
                FlowRow(Modifier.semantics { contentDescription = strings.text(UiTextTravelFilm.STYLE_GROUP) }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WrappedChip(strings.text(UiTextTravelFilm.STYLE_RECAP), StatIcons.Timer, !travelFilm && !yearMap, "wrapped-video-recap") { travelFilm = false; yearMap = false }
                    WrappedChip(strings.text(UiTextYearMap.TITLE), TripventoryIcons.Public, yearMap, "wrapped-video-year-map") {
                        focusManager.clearFocus(force = true)
                        travelFilm = false
                        yearMap = true
                    }
                    WrappedChip(strings.text(UiTextTravelFilm.STYLE_FILM), TripventoryIcons.Flight, travelFilm, "wrapped-video-travel-film") {
                        focusManager.clearFocus(force = true)
                        yearMap = false
                        travelFilm = true
                        // A film always tells one year; start with the latest that has journeys.
                        if (year == null) travelFilms?.films?.keys?.maxOrNull()?.let { year = it; rangeMode = false }
                    }
                    WrappedChip(strings.text("timeline.ui.entry_wrapped"), StatIcons.Timeline, false, "wrapped-video-timeline") { io.tripventory.compose.timelinefilm.openTimeline() }
                }
            }
            @Composable
            fun Modes(modifier: Modifier) = StudioSegments(listOfNotNull(
                StudioSegment(strings.text(UiTextMotion.TAB_CARDS), TripventoryIcons.Dashboard, studioTab == WrappedStudioTab.CARDS, "wrapped-tab-cards") { open(WrappedStudioTab.CARDS) },
                StudioSegment(strings.text(UiTextMotion.TAB_VIDEO), Icons.Filled.PlayArrow, studioTab == WrappedStudioTab.VIDEO, "wrapped-tab-video") { open(WrappedStudioTab.VIDEO) },
                StudioSegment(strings.text(UiTextMotion.TAB_EDITORIAL), StatIcons.Shield, studioTab == WrappedStudioTab.EDITORIAL, "wrapped-tab-editorial") { open(WrappedStudioTab.EDITORIAL) }
                    .takeIf { editorialAccess && isDesktopWidth },
            ), modifier)
            if (isDesktopWidth && studioTab == WrappedStudioTab.VIDEO) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Modes(Modifier.weight(1f, fill = false).widthIn(max = 420.dp))
                Styles()
            } else Modes(Modifier.widthIn(max = 420.dp))

            if (editorialRevoked) {
                Text(
                    strings.text(UiTextMotion.EDITORIAL_DENIED),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("editorial-denied").semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            @Composable
            fun CardSettings() {
                PeriodAndFormat()
                atlas.notice?.let { notice ->
                    FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                        Text(strings.text(notice), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        atlas.retry?.let { retry ->
                            TextButton(
                                onClick = { focusManager.clearFocus(force = true); retry() },
                                modifier = Modifier.testTag("wrapped-atlas-retry"),
                            ) {
                                Text(strings.text(io.tripventory.compose.UiText.STATE_RETRY))
                            }
                        }
                    }
                }
                val selectedYear = year
                if (selectedYear != null && !redaction.hideDates && !redaction.numbersOnly && placeCatalogue != null) {
                    WrappedEditorialScorePanel(input.places, selectedYear, placeCatalogue)
                }
            }

            if (studioTab == WrappedStudioTab.EDITORIAL && editorialAccess && isDesktopWidth) {
                androidx.compose.runtime.key(api, accountNamespace, strings.language.code) { EditorialMotionStudioPanel(
                    api = api,
                    accountNamespace = accountNamespace,
                    onAccessDenied = { editorialRevoked = true; editorialAccess = false; studioTab = WrappedStudioTab.CARDS },
                ) }
            } else if (studioTab == WrappedStudioTab.VIDEO) {
                if (!isDesktopWidth) Styles()
                if (yearMap) androidx.compose.runtime.key(api, accountNamespace) {
                    YearMapPanel(
                        api = api, year = year?.takeIf { it in years }, periods = { Periods() }, shelf = yearMapShelf,
                        saveFile = { name, mime, bytes, share -> !demoRestricted && saveFile(name, mime, bytes, share) },
                    )
                } else if (travelFilm) TravelFilmPanel(
                    history = travelFilms, year = year?.takeIf { it in years }, periods = { Periods() },
                    saveFilmFile = { name, bytes -> !demoRestricted && filmCanSave() && saveFile(name, "application/json", bytes, false) },
                    sourceCurrent = filmSourceCurrent,
                    canSave = { !demoRestricted && filmCanSave() },
                ) else WrappedVideoPanel(
                    input = input, year = year, format = format, rangeMode = rangeMode,
                    explorerRankEnabled = false,
                    preferences = videoPreferences,
                    onPreferencesChange = { videoPreferences = it },
                    settings = { PeriodAndFormat() },
                    accountNamespace = accountNamespace,
                    exportEnvironment = exportEnvironment.takeUnless { demoRestricted },
                    hostExportController = hostExportController.takeUnless { demoRestricted },
                    saveExportFile = { name, mime, bytes, share -> !demoRestricted && saveFile(name, mime, bytes, share) },
                    storyApi = api,
                    storyContext = when {
                        year != null -> null
                        rangeMode && range != null && initialStory?.from != null ->
                            periodStory(range.start.toString(), range.end.toString()).toContext()
                        rangeMode || initialStory?.from != null -> null
                        selectionVisible -> initialStory?.toContext()
                        else -> null
                    },
                )
            } else if (slides.isEmpty()) {
            Text(strings.text(if (rangeMode) UiTextWrapped.EMPTY_RANGE else UiTextWrapped.EMPTY), modifier = Modifier.testTag("wrapped-empty"))
            CardSettings()
        } else {
            val slide = slides[current]
            val artStore = io.tripventory.compose.art.LocalPlaceArtStore.current
            val baseModel = remember(slide, strings, shownName, coverDomains) { slide.toRenderModel(strings, shownName, coverDomains) }
            var resolved by remember(baseModel, artStore) { mutableStateOf(baseModel.takeIf { it.stamps.isEmpty() }) }
            LaunchedEffect(baseModel, artStore) {
                if (resolved == null) resolved = baseModel.resolveArt(artStore)
            }
            val model = resolved ?: baseModel
            val archiveScope = androidx.compose.runtime.key(slides, format, redaction, shownName, coverDomains, strings) {
                rememberCoroutineScope()
            }
            @Composable
            fun Pager(modifier: Modifier) = Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClick = { go(current - 1) }, enabled = current > 0, modifier = Modifier.size(48.dp).testTag("wrapped-prev")) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = strings.text(UiTextWrapped.PREV))
                }
                Text(strings.text(UiTextWrapped.COUNTER, current + 1, slides.size), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("wrapped-counter"))
                FilledTonalIconButton(onClick = { go(current + 1) }, enabled = current < slides.size - 1, modifier = Modifier.size(48.dp).testTag("wrapped-next")) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = strings.text(UiTextWrapped.NEXT))
                }
            }
            @Composable
            fun CardOptions() {
                val atlasIndex = slides.indexOfFirst { it.kind == WrappedSlideKind.EXPLORE }
                if (atlasIndex >= 0) WrappedChip(strings.text(WrappedSlideKind.EXPLORE.titleKey()), StatIcons.Explore, current == atlasIndex, "wrapped-atlas") { go(atlasIndex) }
                if (slide.rings.isNotEmpty() && !redaction.numbersOnly) {
                    OutlinedTextField(
                        value = displayName, onValueChange = { displayName = limitWorldmarkName(it); message = null }, singleLine = true,
                        label = { Text(strings.text(UiTextWrapped.DISPLAY_NAME)) }, modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp).onFocusChanged { typing = it.isFocused }.testTag("wrapped-display-name")
                    )
                }
                if (slide.rings.isNotEmpty()) WorldmarkControls(slide, coverDomains) { coverDomains = it; message = null }
                CardSettings()
            }
            fun save(share: Boolean) {
                if (demoRestricted) return
                val bytes = encodePng(renderWrappedBitmap(model, format, measurer, fonts))
                val name = "tripventory-wrapped-${slide.kind.name.lowercase().replace('_', '-')}-$period-${current + 1}-${format.widthPx}x${format.heightPx}.png"
                val ok = bytes != null && saveFile(name, "image/png", bytes, share)
                message = if (ok) strings.text(UiTextWrapped.SAVED, name) else strings.text(UiTextWrapped.SAVE_FAILED)
            }
            // Every slide of the current deck, rendered from the same redacted slides, in one ZIP (web) or one share sheet (Android, iOS).
            var savingArchive by remember(archiveScope) { mutableStateOf(false) }
            suspend fun saveAll() {
                if (demoRestricted) return
                val files = slides.mapIndexedNotNull { i, s ->
                    val card = s.toRenderModel(strings, shownName, coverDomains).resolveArt(artStore)
                    currentCoroutineContext().ensureActive()
                    val png = encodePng(renderWrappedBitmap(card, format, measurer, fonts)) ?: return@mapIndexedNotNull null
                    val n = (i + 1).toString().padStart(2, '0')
                    BinaryFile("tripventory-wrapped-$n-${s.kind.name.lowercase().replace('_', '-')}-$period-${format.widthPx}x${format.heightPx}.png", png)
                }
                val archive = "tripventory-wrapped-$period-${format.widthPx}x${format.heightPx}.zip"
                val ok = files.size == slides.size && saveFiles(files, "image/png", archive)
                message = if (ok) strings.text(UiTextWrapped.SAVED_ALL, files.size) else strings.text(UiTextWrapped.SAVE_FAILED)
            }
            fun prepareLink(allowCreate: Boolean) {
                if (demoRestricted) return
                if (linkBusy || webBaseUrl == null || rangeMode) return
                val requestedYear = year
                val openSelection = shareSelection
                linkBusy = true
                shareMessage = null
                showManualShareLink = false
                preparedShareLink = null
                scope.launch {
                    try {
                        val settings = cancellableRunCatching { api.getPrivacySettings() }.getOrElse {
                            if (currentShareSelection === openSelection) shareMessage = strings.text(UiTextPrivacy.LOAD_FAILED)
                            return@launch
                        }
                        if (currentShareSelection !== openSelection) return@launch
                        val scopeSetting = settings.scopes.firstOrNull { it.scope == PrivacyScopeDto.WRAPPED_SUMMARY }
                        if (scopeSetting?.visibility != PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT) {
                            sharedSnapshot = null
                            shareMessage = strings.text(UiTextPrivacy.LINK_ONLY_ME)
                            return@launch
                        }
                        val reusableSnapshot = sharedSnapshot?.takeIf { snapshot ->
                            sharedLinkYear == requestedYear && settings.activeSnapshots.any { it.id == snapshot.snapshot.id }
                        }
                        if (reusableSnapshot == null && !allowCreate) {
                            sharedSnapshot = null
                            shareMessage = strings.text(UiTextPrivacy.WRAPPED_LINK_INACTIVE)
                            return@launch
                        }
                        val shareToken = reusableSnapshot?.shareToken ?: cancellableRunCatching {
                            api.createWrappedStudioSnapshot(
                                CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.WRAPPED_SUMMARY, year = requestedYear)
                            )
                        }.getOrNull()?.also { created ->
                            sharedSnapshot = created
                            sharedLinkYear = requestedYear
                        }?.shareToken
                        if (currentShareSelection !== openSelection) return@launch
                        val link = shareToken?.let { sharedSnapshotLink(webBaseUrl, it) }
                        preparedShareLink = link
                        shareMessage = strings.text(if (link == null) UiTextPrivacy.CREATE_LINK_FAILED else UiTextPrivacy.NEW_LINK_READY)
                    } finally {
                        linkBusy = false
                    }
                }
            }
            fun copyPreparedLink() {
                if (demoRestricted) return
                val link = preparedShareLink ?: return
                if (linkBusy || rangeMode) return
                val openSelection = shareSelection
                linkBusy = true
                // The platform invokes navigator.clipboard before the first suspension, inside this click's activation.
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        val copied = platformCopyTextConfirmed(link) ?:
                            runCatching { clipboard.setText(AnnotatedString(link)); true }.getOrDefault(false)
                        if (currentShareSelection === openSelection) {
                            showManualShareLink = !copied
                            shareMessage = strings.text(if (copied) UiTextPrivacy.LINK_COPIED else UiTextPrivacy.COPY_LINK_FAILED)
                        }
                    } finally {
                        linkBusy = false
                    }
                }
            }
            @Composable
            fun CardActions(modifier: Modifier = Modifier) {
                if (demoRestricted) return
                Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(onClick = { save(true) }, enabled = resolved != null, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("wrapped-share")) { Text(strings.text(UiTextWrapped.SHARE)) }
                        FilledTonalIconButton(
                            onClick = {
                                shareLinkPanelVisible = false
                                sharingMenuExpanded = !sharingMenuExpanded
                            },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            modifier = Modifier.size(48.dp).testTag("wrapped-share-options"),
                        ) {
                            Icon(Icons.Filled.MoreVert, contentDescription = strings.text(UiTextWrapped.MORE_SHARING_OPTIONS))
                        }
                    }
                    // Inline disclosure deliberately shares the main Compose canvas. Web popup
                    // items can be visible and hit-tested correctly yet never receive the pointer.
                    if (sharingMenuExpanded) {
                        Surface(
                            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedButton(
                                    onClick = { focus.requestFocus(); sharingMenuExpanded = false; save(false) },
                                    enabled = resolved != null,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("wrapped-save"),
                                ) { Text(strings.text(UiTextWrapped.SAVE)) }
                                OutlinedButton(
                                    enabled = !savingArchive,
                                    onClick = {
                                        focus.requestFocus()
                                        sharingMenuExpanded = false
                                        archiveScope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            savingArchive = true
                                            try { saveAll() } finally { savingArchive = false }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("wrapped-save-all"),
                                ) { Text(strings.text(UiTextWrapped.SAVE_ALL)) }
                                if (webBaseUrl != null && !rangeMode) {
                                    OutlinedButton(
                                        onClick = {
                                            // The focused menu item disappears when the inline panel opens.
                                            // Move focus to the Studio before removing it so Escape has a target.
                                            focus.requestFocus()
                                            sharingMenuExpanded = false
                                            shareLinkPanelVisible = true
                                        },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("wrapped-share-by-link"),
                                    ) { Text(strings.text(UiTextWrapped.SHARE_BY_LINK)) }
                                }
                            }
                        }
                    }
                    if (shareLinkPanelVisible && webBaseUrl != null && !rangeMode) {
                        val shareGroup = remember { BringIntoViewRequester() }
                        LaunchedEffect(shareLinkPanelVisible) {
                            if (shareLinkPanelVisible) {
                                withFrameNanos { }
                                shareGroup.bringIntoView()
                            }
                        }
                        LaunchedEffect(shareMessage) {
                            if (shareMessage != null) {
                                withFrameNanos { }
                                shareGroup.bringIntoView()
                            }
                        }
                        Surface(
                            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()
                                .bringIntoViewRequester(shareGroup)
                                .testTag("wrapped-share-group")
                                .semantics { isTraversalGroup = true },
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(StatIcons.Public, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Text(
                                        strings.text(UiTextPrivacy.WRAPPED_LINK_TITLE),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f).testTag("wrapped-share-title"),
                                    )
                                    IconButton(
                                        onClick = { focus.requestFocus(); shareLinkPanelVisible = false },
                                        modifier = Modifier.size(48.dp).testTag("wrapped-share-close"),
                                    ) {
                                        Icon(Icons.Filled.Close, contentDescription = strings.text(UiText.DISMISS))
                                    }
                                }
                                Text(
                                    strings.text(UiTextPrivacy.WRAPPED_LINK_DISCLOSURE),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("wrapped-share-disclosure"),
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (preparedShareLink != null) {
                                        Button(
                                            onClick = { copyPreparedLink() },
                                            enabled = !linkBusy,
                                            modifier = Modifier.testTag("wrapped-copy-link")
                                        ) { Text(strings.text(UiTextPrivacy.COPY_LINK)) }
                                    }
                                    if (preparedShareLink == null) {
                                        Button(
                                            onClick = { prepareLink(allowCreate = true) },
                                            enabled = !linkBusy,
                                            modifier = Modifier.testTag("wrapped-prepare-link"),
                                        ) {
                                            Text(strings.text(if (linkBusy) UiTextPrivacy.CREATING_LINK else UiTextPrivacy.CREATE_WRAPPED_LINK))
                                        }
                                    } else {
                                        TextButton(
                                            onClick = { prepareLink(allowCreate = false) },
                                            enabled = !linkBusy,
                                            modifier = Modifier.testTag("wrapped-check-link"),
                                        ) { Text(strings.text(UiTextPrivacy.CHECK_WRAPPED_LINK)) }
                                    }
                                }
                                shareMessage?.let { feedback ->
                                    val confirmed = preparedShareLink != null && !showManualShareLink
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (confirmed) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = if (confirmed) MaterialTheme.colorScheme.onPrimaryContainer
                                            else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            feedback,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                .testTag("wrapped-share-message").semantics { liveRegion = LiveRegionMode.Polite },
                                        )
                                    }
                                }
                                preparedShareLink?.takeIf { showManualShareLink }?.let { link ->
                                    OutlinedTextField(
                                        value = link, onValueChange = {}, readOnly = true, singleLine = true,
                                        label = { Text(strings.text(UiTextPrivacy.COPY_LINK)) },
                                        modifier = Modifier.fillMaxWidth().testTag("wrapped-share-link-fallback"),
                                    )
                                }
                            }
                        }
                    }
                    if (slide.rings.isNotEmpty()) {
                        OutlinedButton(onClick = {
                            val name = "tripventory-worldmark-1080.png"
                            val bytes = encodePng(renderWorldmarkBitmap(slide.rings))
                            val ok = bytes != null && saveFile(name, "image/png", bytes, false)
                            message = if (ok) strings.text(UiTextWrapped.SAVED, name) else strings.text(UiTextWrapped.SAVE_FAILED)
                        }, modifier = Modifier.testTag("wrapped-save-emblem")) { Text(strings.text(UiTextWrapped.WORLDMARK_SAVE_EMBLEM)) }
                    }
                    message?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("wrapped-message").semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val width = if (maxWidth < 480.dp) 280.dp else 360.dp
                if (maxWidth >= 760.dp) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    StudioStage(340.dp) {
                        Text(strings.text(UiTextWrapped.KEYS_HINT), Modifier.fillMaxWidth().testTag("wrapped-cards-keyboard-tip"), textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        WrappedPreview(model, format, fonts, Modifier.fillMaxWidth().testTag("wrapped-preview"))
                        Pager(Modifier)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        CardActions()
                        CardOptions()
                    }
                } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    StudioStage(null) {
                        Pager(Modifier.widthIn(max = width))
                        WrappedPreview(model, format, fonts, Modifier.widthIn(max = width).fillMaxWidth().testTag("wrapped-preview"))
                    }
                    CardActions(Modifier.fillMaxWidth())
                    CardOptions()
                }
            }
        }
        }
    }
}

/**
 * The slide on screen: shapes on a canvas and the same placed text drawn as real, selectable text on top of it, so the words on the
 * card can be selected and copied. The PNG export draws the identical layout (text included) onto a bitmap.
 */
@Composable
internal fun WrappedPreview(model: WrappedRenderModel, format: WrappedFormat, fonts: FontFamily, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    BoxWithConstraints(modifier.aspectRatio(format.widthPx.toFloat() / format.heightPx).clip(MaterialTheme.shapes.large)) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val layout = remember(model, w, h, fonts, density, direction) { layoutWrappedSlide(model, measurer, w, h, density, direction, fonts) }
        CollectorPreviewContent(model.palette, layout)
    }
}
