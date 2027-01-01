package io.tripventory.compose.countryprofile

import io.tripventory.shared.countryprofile.EntryOutcome
import io.tripventory.compose.UiStrings
import io.tripventory.compose.platformLanguageTag
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.shared.countryprofile.*
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toLocalDateTime

/**
 * Renders the 8 owner sign-off essentials strip, searchable practical guide,
 * pocket-reference FX converter, deadline-sorted checklist, and 1-tap offline landing view.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryEssentialsSection(
    profile: CountryProfileDto,
    travellerSettings: TravellerSettingsDto,
    fxHint: MentalFxHint?,
    onToggleChecklist: (String, Boolean) -> Unit,
    mobile: MobileState,
    modifier: Modifier = Modifier,
    arrival: Boolean = false,
) {
    val strings = LocalUiStrings.current
    val ess = profile.essentials
    val todayIso = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
    val waterVerdict = remember(ess.tapWater, todayIso) {
        CountryEssentialsEvaluators.evaluateTapWater(ess.tapWater, todayIso)
    }
    val powerEval = remember(ess.power, travellerSettings.plugProfile) {
        CountryEssentialsEvaluators.evaluatePower(ess.power, travellerSettings.plugProfile)
    }
    val openSettings = io.tripventory.compose.explore.LocalOpenPersonalFitSettings.current
    val directory = travellerDirectory(mobile.cache)
    val home = directory.countries.find { it.key == travellerSettings.homeCountryKey }
    val differentVoltage = home?.low != null && home.high != null &&
        ((ess.power.voltageMax ?: Int.MAX_VALUE) < home.low || (ess.power.voltageMin ?: 0) > home.high)
    val activePassport = travellerSettings.activePassport(strings.language.code, platformLanguageTag())
    val passportAssumed = activePassport != null && travellerSettings.passportNationalities.isEmpty()
    val sectionFocus = LocalFocusManager.current
    var detail by remember(profile.mapKey) { mutableStateOf("") }
    var expandedList by remember(profile.mapKey) { mutableStateOf(false) }
    val voltage = listOfNotNull(ess.power.voltageMin, ess.power.voltageMax).distinct().joinToString("–")
    val freq = listOfNotNull(ess.power.frequencyHz, ess.power.additionalFrequencyHz).distinct().joinToString("/")
    val mains = listOfNotNull(voltage.takeIf { it.isNotEmpty() }?.let { "$it V" },
        freq.takeIf { it.isNotEmpty() }?.let { "$it Hz" }).joinToString(" · ")
    val drive = strings.text(when (ess.driving.side) {
        DrivingSide.LEFT -> UiTextCountryProfile.DRIVE_LEFT
        DrivingSide.RIGHT -> UiTextCountryProfile.DRIVE_RIGHT
        DrivingSide.UNKNOWN -> UiTextCountryProfile.DRIVE_UNKNOWN
    })
    val entryRule = remember(ess.entryRules, activePassport, todayIso) {
        CountryEssentialsEvaluators.evaluateEntryRule(ess.entryRules, activePassport, todayIso)
    }
    val entryTitle = when {
        activePassport == null -> strings.text("cp.guide.choose")
        entryRule.caveatKey == "BANGLADESH_DAC" -> strings.text("cp.entry.conditional_dac")
        else -> entryLabel(entryRule.outcome, strings)
    }
    val uriHandler = LocalUriHandler.current
    var showConverter by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (arrival) 8.dp else 14.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // 1. Tap water
            EssentialTile(title = waterLabel(waterVerdict, strings), subtitle = waterScope(ess.tapWater.scope, strings)
                ?.takeIf { waterVerdict == ess.tapWater.verdict && ess.tapWater.scope == "DRINKING_SUPPLY_NOT_FOUNTAINS" },
                modifier = Modifier.weight(1f).fillMaxHeight().testTag("cp-tile-water"), onClick = { detail = "water" }) {
                TapWaterGraphic(waterVerdict, waterLabel(waterVerdict, strings))
            }
            // 2. Power sockets + voltage
            EssentialTile(
                title = ess.power.socketTypes.joinToString(" · ").ifEmpty { strings.text(UiTextCountryProfile.UNKNOWN) },
                subtitle = mains,
                modifier = Modifier.weight(1f).fillMaxHeight().testTag("cp-tile-power"), onClick = { detail = "power" },
            ) {
                if (differentVoltage || powerEval.needsVoltageConverter || powerEval.frequencyMismatch &&
                    (travellerSettings.plugProfile.supports50Hz || travellerSettings.plugProfile.supports60Hz)) {
                    Text("⚠ " + strings.text(if (differentVoltage || powerEval.needsVoltageConverter)
                        "cp.guide.voltage" else "cp.guide.check"), style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFFC184), textAlign = TextAlign.Center)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val types = ess.power.socketTypes.take(2)
                    types.forEach { st ->
                        PowerSocketGraphic(st, compatible = st in powerEval.compatibleSocketTypes, modifier = Modifier.size(36.dp))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // 3. Card vs cash
            EssentialTile(title = cardCashLabel(ess.cardCash.band, strings), subtitle = null, modifier = Modifier.weight(1f).fillMaxHeight().testTag("cp-tile-card"), onClick = { detail = "card" }) {
                CardCashGraphic(ess.cardCash.band, cardCashLabel(ess.cardCash.band, strings))
            }
            // 4. Driving side (graphic ONLY on summary; localized semantics attached)
            EssentialTile(title = null, subtitle = null, modifier = Modifier.weight(1f).fillMaxHeight().testTag("cp-tile-driving"), onClick = { detail = "driving" }) {
                DrivingSideGraphic(
                    side = ess.driving.side,
                    modifier = Modifier.size(width = 84.dp, height = 72.dp).testTag("cp-driving-side"),
                    a11yLabel = when (ess.driving.side) {
                        DrivingSide.LEFT -> strings.text(UiTextCountryProfile.DRIVE_LEFT)
                        DrivingSide.RIGHT -> strings.text(UiTextCountryProfile.DRIVE_RIGHT)
                        DrivingSide.UNKNOWN -> strings.text(UiTextCountryProfile.DRIVE_UNKNOWN)
                    },
                )
            }
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // 5. Local clock vs device TZ
            val clockText by produceState(computeLocalClockPair(ess.primaryTimeZoneId, Clock.System.now()), ess.primaryTimeZoneId) {
                while (true) {
                    val now = Clock.System.now()
                    value = computeLocalClockPair(ess.primaryTimeZoneId, now)
                    delay(60_000L - (now.toEpochMilliseconds() % 60_000L))
                }
            }
            EssentialTile(title = clockText.second?.let { durationText(it, strings) }, subtitle = profile.atlas.capital?.takeIf { ess.timeZoneIds.size > 1 }, modifier = Modifier.weight(1f).fillMaxHeight().testTag("cp-tile-clock"), onClick = { detail = "clock" }) {
                Text(
                    text = clockText.first,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF879CF3),
                )
            }
            // An assumed citizenship is labelled in the dialog and replaced by any explicit choice.
            EssentialTile(
                title = entryTitle,
                subtitle = entryRule.caveatKey?.takeUnless {
                    it == "BANGLADESH_DAC" || it in setOf("THAILAND_ENTRY", "OMAN_ENTRY", "PHILIPPINES_RETURN",
                        "KOREA_ETA", "VIETNAM_TOURISM", "MEXICO_ADMISSION", "RUSSIA_EVISA", "TANZANIA_VISA")
                }?.let { entryCaveat(it, strings) },
                modifier = Modifier.weight(1f).fillMaxHeight().testTag("cp-tile-entry"), onClick = { detail = "entry" },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Canvas(Modifier.size(34.dp, 26.dp)) {
                        val ink = Color(0xFF9FB8FF)
                        drawRoundRect(ink, cornerRadius = CornerRadius(4.dp.toPx()))
                        drawCircle(Color(0xFF223052), size.height * .14f, Offset(size.width * .28f, size.height * .4f))
                        drawArc(Color(0xFF223052), 180f, 180f, true, Offset(size.width*.10f,size.height*.59f), Size(size.width*.36f,size.height*.34f))
                        for (y in listOf(.35f,.54f,.73f)) drawLine(Color(0xFF223052), Offset(size.width*.54f,size.height*y),
                            Offset(size.width*.85f,size.height*y), 1.5.dp.toPx())
                    }
                    activePassport?.let {
                        Text(if (passportAssumed) strings.text("cp.entry.assumed_short", it) else it,
                            style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                    }
                }
            }
        }
        if (!arrival) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // 7. Languages, English practicality 1-5 & script specimen
            EssentialTile(
                title = ess.languages.englishPracticalityBand?.let { "${strings.text("cp.guide.english")} · $it/5" }
                    ?: strings.text(UiTextCountryProfile.UNKNOWN),
                subtitle = null,
                modifier = Modifier.weight(1f).fillMaxHeight().testTag("cp-tile-languages"), onClick = { detail = "languages" },
            ) {
                EnglishPracticalityBars(
                    band = ess.languages.englishPracticalityBand,
                    a11yLabel = "${strings.text(UiTextCountryProfile.ENGLISH_BAND_LABEL)} ${ess.languages.englishPracticalityBand ?: "unknown"} / 5",
                )
            }
            // 8. Measurement systems (graphic-only unit symbols)
            EssentialTile(title = null, subtitle = null, modifier = Modifier.weight(1f).fillMaxHeight().testTag("cp-tile-units"), onClick = { detail = "units" },
                separateActionLabel = with(ess.measurements) {
                    listOf(distanceUnit, speedUnit, temperatureUnit, weightUnit, fuelUnit).joinToString(" · ")
                }) {
                MeasurementUnitsStrip(ess.measurements)
            }
        }

        // The app's outer SelectionContainer and this modal use different layout roots on Web.
        // Never register modal text with its parent selection registrar: a real desktop click
        // otherwise throws "layouts are not part of the same hierarchy" before dismissing.
        if (detail.isNotEmpty()) DisableSelection { Dialog(onDismissRequest = {
            sectionFocus.clearFocus(force = true)
            detail = ""
        }) {
            val dialogFocus = LocalFocusManager.current
            fun closeDetail() {
                dialogFocus.clearFocus(force = true)
                detail = ""
            }
            Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp).testTag("cp-detail"),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (detail) {
                        "entry" -> {
                            Text(entryTitle, fontWeight = FontWeight.Bold)
                            val conditions = entryRule.caveatKey?.let { entryCaveat(it, strings) } ?: listOfNotNull(
                                entryRule.stayLimitDays?.let { "$it ${strings.text(UiTextCountryProfile.ENTRY_DAYS)}" },
                                entryRule.stayLimitMonths?.let { "$it ${strings.text(UiTextCountryProfile.ENTRY_MONTHS)}" },
                                entryRule.rollingWindowDays?.let { "/ $it ${strings.text(UiTextCountryProfile.ENTRY_DAYS)}" },
                            ).joinToString(" ").ifBlank { null }
                            conditions?.let { Text(it) }
                            entryRule.minValidityMonths?.takeIf { it > 0 }?.let {
                                Text(strings.text(entryValidityTextKey(entryRule.validityReferenceEvent), strings.text(entryValidityMonthKey(it), it)))
                            }
                            entryRule.provenance?.reviewedAt?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                            val entryDetail = when (entryRule.caveatKey) {
                                "BANGLADESH_DAC" -> "cp.entry.detail.bgd"
                                "ANGOLA_ANNUAL" -> "cp.entry.detail.ago"
                                "CHINA_ORDINARY" -> "cp.entry.detail.chn"
                                "UGANDA_SINGLE" -> "cp.entry.detail.uga"
                                "RWANDA_SINGLE" -> "cp.entry.detail.rwa"
                                "SINGAPORE_PASS" -> "cp.entry.detail.sgp"
                                "GEORGIA_INSURANCE" -> "cp.entry.detail.geo"
                                else -> null
                            }
                            entryDetail?.let { detail ->
                                Text(strings.text(detail), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("country-entry-caveat"))
                            }
                            entryRule.officialPortalUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                                TextButton(onClick = { runCatching { uriHandler.openUri(url) } }, modifier = Modifier.testTag("country-entry-official-source")) {
                                    Text(strings.text(UiTextCountryProfile.ENTRY_SOURCE))
                                }
                            }

                            entryRule.mfaUrl?.takeIf { it.startsWith("https://") && it != entryRule.officialPortalUrl }?.let { url ->
                                TextButton(onClick = { runCatching { uriHandler.openUri(url) } }) {
                                    Text(strings.text("cp.entry.source_more"))
                                }
                            }

                            // Entry rule caveat / conflict warning banner (when applicable)
                            val summaryNote = when {
                                activePassport == null -> strings.text("cp.entry.select_passport")
                                entryRule.outcome == EntryOutcome.UNSUPPORTED_CITIZENSHIP -> strings.text("cp.entry.pl_only")
                                else -> entryRule.summaryNote
                            }
                            if (passportAssumed) Text(
                                strings.text("cp.entry.assumed_passport", activePassport.orEmpty()),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("cp-entry-assumed"),
                            )
                            val hasEntryNotes = !summaryNote.isNullOrBlank() ||
                                !entryRule.regionalCaveat.isNullOrBlank() ||
                                !entryRule.conflictWarning.isNullOrBlank()
                            if (hasEntryNotes) {
                                val isConflict = !entryRule.conflictWarning.isNullOrBlank()
                                val accent = if (isConflict) Color(0xFFFF7A7A) else Color(0xFFFFB96D)
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = accent.copy(alpha = 0.12f),
                                    modifier = Modifier.fillMaxWidth().testTag("cp-entry-caveat"),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        entryRule.conflictWarning?.takeIf { it.isNotBlank() }?.let { warn ->
                                            Text(
                                                text = warn,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFFFF9A9A),
                                            )
                                        }
                                        summaryNote?.takeIf { it.isNotBlank() }?.let { note ->
                                            Text(
                                                text = note,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                        entryRule.regionalCaveat?.takeIf { it.isNotBlank() }?.let { cav ->
                                            Text(
                                                text = cav,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFFFFD19A),
                                            )
                                        }
                                    }
                                }
                            }

                        }
                        "water" -> {
                            Text(waterLabel(waterVerdict, strings), fontWeight = FontWeight.Bold)
                            if (waterVerdict == ess.tapWater.verdict) waterScope(ess.tapWater.scope, strings)?.let { Text(it) }
                            ess.tapWater.advisorySummary?.let { Text(it) }
                        }
                        "power" -> {
                            Text(mains, fontWeight = FontWeight.Bold)
                            FlowRow {
                                ess.power.socketTypes.forEach { type ->
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        PowerSocketGraphic(type, type in powerEval.compatibleSocketTypes)
                                        Text(type)
                                    }
                                }
                            }
                            if (ess.power.socketTypes.any { it == "C" || it == "F" }) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Canvas(Modifier.size(76.dp, 44.dp)) {
                                    val ink = Color(0xFFB4C7F8)
                                    val plug = Color(0xFF627DB4)
                                    val w = size.width
                                    val h = size.height
                                    drawLine(plug, Offset(0f,h/2), Offset(w*.34f,h/2), 5.dp.toPx())
                                    drawRoundRect(plug, Offset(w*.28f,h*.12f), Size(w*.38f,h*.76f), CornerRadius(5.dp.toPx()))
                                    for (y in listOf(.3f,.7f)) drawLine(ink, Offset(w*.66f,h*y), Offset(w*.98f,h*y), 4.dp.toPx())
                                }
                                Text(strings.text("cp.guide.cf"))
                            }
                            Text(if (powerEval.status == PowerCompatibilityStatus.CHECK_DEVICE_LABEL ||
                                powerEval.status == PowerCompatibilityStatus.FREQUENCY_OR_GROUNDING_RISK)
                                strings.text("cp.guide.check") else powerLabel(powerEval.status, strings))
                        }
                        "driving" -> {
                            Text(drive, fontWeight = FontWeight.Bold)
                            ess.driving.tollSystem?.let { Text(it) }
                        }
                        "card" -> {
                            Text(cardCashLabel(ess.cardCash.band, strings), fontWeight = FontWeight.Bold)
                            ess.cardCash.ruralNote?.let { Text(it) }
                            ess.currencies.forEach { Text(directory.currencies[it.code] ?: it.name) }
                        }
                        "clock" -> ess.timeZoneIds.ifEmpty { listOfNotNull(ess.primaryTimeZoneId) }.forEach {
                            Text(it.replace('_', ' ') + " · " + computeLocalClockPair(it, Clock.System.now()).first)
                        }
                        "languages" -> {
                            Text(ess.languages.officialLanguages.joinToString(" · "))
                            ess.languages.scriptSpecimen?.let { Text(countryNativeText(profile.mapKey, it)) }
                            ess.phrases.forEach { phrase ->
                                Text(countryNativeText(profile.mapKey, phrase.nativeText))
                                phraseMeaning(phrase.key, strings)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                phrase.transliteration?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                        "units" -> with(ess.measurements) {
                            Text(listOf(distanceUnit, speedUnit, temperatureUnit, lengthUnit, weightUnit, fuelUnit).joinToString(" · "))
                            var quantity by remember { mutableStateOf("1") }
                            OutlinedTextField(quantity, { quantity = it }, singleLine = true, label = { Text("mi · lb · °F") })
                            quantity.trim().replace(',', '.').replace('−', '-').toDoubleOrNull()?.takeIf { kotlin.math.abs(it) <= 1e9 }?.let {
                                Text("$quantity mi ≈ ${strings.decimal(it * 1.609344, 2)} km")
                                Text("$quantity lb ≈ ${strings.decimal(it * .45359237, 2)} kg")
                                Text("$quantity °F ≈ ${strings.decimal((it - 32) / 1.8)} °C")
                            }
                            Text("0 °C = 32 °F   ·   20 °C = 68 °F")
                        }
                    }
                    if (openSettings != null && detail in setOf("power", "entry") && profile.dataVersion != "offline") {
                        TextButton(onClick = { closeDetail(); openSettings() }) {
                            Text(strings.text(UiTextCountryProfile.SETTINGS_TITLE) + "  ›")
                        }
                    }
                    val source = when (detail) {
                        "power" -> ess.power.provenance
                        "water" -> ess.tapWater.provenance
                        else -> null
                    }
                    source?.sourceUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                        TextButton(onClick = { uriHandler.openUri(url) }) {
                            Text(listOfNotNull(url.substringAfter("://").substringBefore('/'), source.reviewedAt).joinToString(" · "))
                        }
                    }
                    TextButton(onClick = ::closeDetail, modifier = Modifier.testTag("cp-detail-close")) {
                        Text(strings.text("country.close"))
                    }
                }
            }
        } }

        val legs = if (arrival) emptyList() else mobileItinerary(directory)
            .dropWhile { it.transit || it.stop.key != profile.mapKey }.connectedJourney()
        val selectedMobile = if (legs.isEmpty()) mobile else plannedMobileState(legs, mobile.cache)
        val localZone = directory.countries.find { it.key == profile.mapKey }?.zone
        MobileDataCard(
            profile.mapKey, profile.name, selectedMobile, directory,
            itinerary = legs, zone = legs.firstOrNull()?.flight?.let { it.actualArrivalZone ?: it.arrivalZone }
                ?: localZone ?: io.tripventory.compose.platformTimeZoneId(),
            item = profile.checklist.find { it.key == "mobile-data" }, toggle = onToggleChecklist,
        )

        // Pocket-reference FX card
        val localCurr = ess.currencies.firstOrNull()
        if (localCurr != null) {
            val offline = profile.dataVersion == "offline"
            // Bundled arrival data has no exchange quote. Keep the saved home
            // currency visible, but never reuse a stale online rate or offer
            // conversion offline. Equal currency codes need no external quote.
            val pocketHint = if (offline) {
                MentalFxEngine.evaluate(localCurr.code, travellerSettings.referenceCurrency, null)
            } else fxHint
            FxPocketCard(
                localCode = localCurr.code,
                currencyName = directory.currencies[localCurr.code] ?: localCurr.name,
                homeCode = travellerSettings.referenceCurrency,
                fxHint = pocketHint,
                expanded = showConverter && !offline,
                onToggleExpand = { showConverter = !showConverter },
            )
        }

        // Personal checklist
        if (!arrival && profile.checklist.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(strings.text(UiTextCountryProfile.CHECKLIST_TITLE) +
                        "  ${profile.checklist.count { it.completed }}/${profile.checklist.size}   " + if (expandedList) "⌃" else "⌄",
                        modifier = Modifier.fillMaxWidth().clickable { expandedList = !expandedList }
                            .padding(vertical = 8.dp).testTag("cp-checklist-toggle"))
                    if (expandedList) profile.checklist.forEachIndexed { idx, item ->
                        if (idx > 0) HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = item.completed,
                                onCheckedChange = { onToggleChecklist(item.key, it) },
                                modifier = Modifier.testTag("cp-check-${item.key}"),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when (item.key) {
                                        "entry-docs" -> strings.text("cp.check.entry")
                                        "power-adapter" -> strings.text("cp.check.power")
                                        "mobile-data" -> strings.text("cp.net.trip")
                                        "offline-pack" -> strings.text("cp.check.offline")
                                        else -> item.title
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (item.critical) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (item.critical && !item.completed) Color(0xFFFFB96D) else MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = when (item.key) {
                                        "entry-docs" -> entryTitle
                                        "power-adapter" -> strings.text("cp.check.power.hint")
                                        "mobile-data" -> strings.text("cp.net.check")
                                        "offline-pack" -> strings.text("cp.check.offline.hint")
                                        else -> item.actionHint
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (ess.phrases.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(if (arrival) 10.dp else 14.dp),
                    verticalArrangement = Arrangement.spacedBy(if (arrival) 5.dp else 8.dp)) {
                    Text(
                        text = strings.text(UiTextCountryProfile.PHRASES_TITLE),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    var openPhrase by remember(profile.mapKey) { mutableStateOf("") }
                    ess.phrases.forEach { ph ->
                        val meaning = phraseMeaning(ph.key, strings)
                        Column(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clickable(enabled = meaning != null, onClickLabel = strings.text("cp.phrases.show_meaning")) {
                                    openPhrase = if (openPhrase == ph.key) "" else ph.key
                                }.testTag("cp-phrase-${ph.key}"),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(countryNativeText(profile.mapKey, ph.nativeText), modifier = Modifier.weight(1f), style = if (arrival) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                Text(ph.transliteration ?: "", modifier = Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (openPhrase == ph.key && meaning != null) Text(meaning,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.testTag("cp-phrase-meaning"))
                        }
                    }
                }
            }
        }
        if (!arrival) EmergencyNumbersSummary(ess.emergency)
    }
}

@Composable
private fun EssentialTile(
    title: String?,
    subtitle: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    separateActionLabel: String? = null,
    graphic: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.heightIn(min = 108.dp).clip(RoundedCornerShape(16.dp))
            .then(if (separateActionLabel == null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text("›", Modifier.align(Alignment.TopEnd).padding(end = 9.dp, top = 4.dp),
                color = Color(0xFF8A9ABB), style = MaterialTheme.typography.labelMedium)
            Column(
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
            ) {
                graphic()
                if (title != null) {
                    Text(
                        text = title, textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle, textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Keep each displayed unit individually accessible instead of merging the five labels.
            if (separateActionLabel != null) {
                Box(Modifier.matchParentSize().clickable(onClick = onClick)
                    .semantics { contentDescription = separateActionLabel })
            }
        }
    }
}

@Composable
internal fun FxPocketCard(
    localCode: String,
    currencyName: String,
    homeCode: String,
    fxHint: MentalFxHint?,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val hint = fxHint?.takeIf { it.freshness == FxFreshness.FRESH || it.freshness == FxFreshness.DATED }
    val example = hint?.exampleLocal?.toLong()
    var inputText by remember(localCode, homeCode, example) { mutableStateOf((example ?: 100L).toString()) }
    fun number(value: Double): String = strings.decimal(value, if (value % 1.0 == 0.0) 0 else 1)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clickable(
            enabled = hint?.rate != null,
            role = Role.Button,
            onClickLabel = strings.text(if (expanded) "cp.fx.close" else "cp.fx.open"),
            onClick = onToggleExpand,
        ).semantics {
            if (hint?.rate != null) {
                stateDescription = strings.text(if (expanded) "experience.expanded" else "experience.collapsed")
            }
        }.testTag("cp-fx-card"),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(currencyName, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "$localCode → $homeCode",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF879CF3),
                    )
                    val cue = when {
                        fxHint == null || fxHint.freshness == FxFreshness.UNAVAILABLE -> strings.text(UiTextCountryProfile.FX_UNAVAILABLE)
                        fxHint.freshness == FxFreshness.SAME_CURRENCY -> strings.text(UiTextCountryProfile.FX_SAME)
                        fxHint.freshness == FxFreshness.EXPIRED_SUPPRESSED -> listOfNotNull(
                            strings.text(UiTextCountryProfile.FX_DATED), fxHint.provider, fxHint.publicationDate,
                        ).joinToString(" · ")
                        else -> listOfNotNull(
                            if (fxHint.freshness == FxFreshness.DATED) strings.text(UiTextCountryProfile.FX_DATED) else null,
                            fxHint.provider?.takeIf { it.startsWith("NBP") }?.substringBefore(' '), fxHint.publicationDate,
                        ).joinToString(" · ")
                    }
                    if (cue.isNotEmpty()) Text(cue, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (hint != null && hint.op != FxShortcutOp.NONE) {
                    val factor = hint.factor?.let { number(it) }
                    val instruction = when (hint.op) {
                        FxShortcutOp.DIVIDE -> strings.text("cp.fx.divide", factor)
                        FxShortcutOp.MULTIPLY -> strings.text("cp.fx.multiply", factor)
                        FxShortcutOp.ONE_TO_ONE -> "≈ 1 : 1"
                        else -> strings.text("cp.fx.remember")
                    }
                    Column(Modifier.weight(1.25f), horizontalAlignment = Alignment.End) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(instruction, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.End,
                                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false).testTag("cp-fx-rule"))
                            Text(if (expanded) "⌃" else "⌄", style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (example != null && hint.exampleHomeApprox != null) {
                            Text("${strings.integer(example)} $localCode ≈ ${number(checkNotNull(hint.exampleHomeApprox))} $homeCode",
                                textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (expanded && hint?.rate != null) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    label = { Text(localCode) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("cp-fx-input"),
                )
                val parsed = MentalFxEngine.parseLocalizedAmount(
                    inputText, decimalSeparator = if (strings.language.code == "en") '.' else ',',
                )
                val converted = parsed?.let { MentalFxEngine.convert(it, checkNotNull(hint.rate), homeCode) }
                Text(
                    text = if (converted != null) "≈ ${strings.decimal(converted, SupportedFiatCurrencies.decimalsOf(homeCode))} $homeCode" else "—",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF48B591),
                )
            }
        }
    }
}

private fun computeLocalClockPair(zoneId: String?, instant: Instant): Pair<String, String?> {
    val local = io.tripventory.compose.airportLocalTime(instant, zoneId) ?: return "—" to null
    // Named zones may require the browser clock bridge on Wasm. Use the actual target offset
    // and device offset at the same instant, including daylight-saving changes.
    val deviceOffset = runCatching { TimeZone.currentSystemDefault().offsetAt(instant).totalSeconds }.getOrNull()
    return local.time to deviceOffset?.let { countryClockDifference(local.utcOffset, it) }
}

internal fun countryClockDifference(targetUtcOffset: String, deviceOffsetSeconds: Int): String? {
    val target = runCatching {
        UtcOffset.parse(targetUtcOffset.removePrefix("UTC").ifBlank { "Z" }).totalSeconds
    }.getOrNull() ?: return null
    val minutes = (target - deviceOffsetSeconds) / 60
    val absolute = kotlin.math.abs(minutes)
    val sign = if (minutes < 0) "−" else "+"
    return "$sign${absolute / 60}:${(absolute % 60).toString().padStart(2, '0')}"
}

private fun waterLabel(v: TapWaterVerdict, strings: io.tripventory.compose.UiStrings) = when (v) {
    TapWaterVerdict.SAFE_TO_DRINK -> strings.text(UiTextCountryProfile.WATER_SAFE)
    TapWaterVerdict.BOIL_FIRST -> strings.text(UiTextCountryProfile.WATER_BOIL)
    TapWaterVerdict.BOTTLED_ONLY, TapWaterVerdict.DO_NOT_USE -> strings.text(UiTextCountryProfile.WATER_BOTTLED)
    TapWaterVerdict.DEPENDS_ON_REGION -> strings.text(UiTextCountryProfile.WATER_REGION)
    TapWaterVerdict.CHECK_LOCAL_NOTICE -> strings.text(UiTextCountryProfile.WATER_NOTICE)
    TapWaterVerdict.UNKNOWN -> strings.text(UiTextCountryProfile.WATER_UNKNOWN)
}

private fun powerLabel(s: PowerCompatibilityStatus, strings: io.tripventory.compose.UiStrings) = when (s) {
    PowerCompatibilityStatus.DIRECT_FIT -> strings.text(UiTextCountryProfile.POWER_DIRECT)
    PowerCompatibilityStatus.ADAPTER_MAY_BE_NEEDED -> strings.text(UiTextCountryProfile.POWER_ADAPTER_MIXED)
    PowerCompatibilityStatus.ADAPTER_SUFFICIENT -> strings.text(UiTextCountryProfile.POWER_ADAPTER_MIXED)
    PowerCompatibilityStatus.VOLTAGE_CONVERTER_REQUIRED -> strings.text(UiTextCountryProfile.POWER_CONVERTER)
    PowerCompatibilityStatus.FREQUENCY_OR_GROUNDING_RISK, PowerCompatibilityStatus.CHECK_DEVICE_LABEL -> strings.text(UiTextCountryProfile.POWER_CHECK_LABEL)
    PowerCompatibilityStatus.UNKNOWN -> strings.text(UiTextCountryProfile.POWER_UNKNOWN)
}

private fun cardCashLabel(b: CardCashBand, strings: io.tripventory.compose.UiStrings) = when (b) {
    CardCashBand.CARD_USUALLY_ENOUGH -> strings.text(UiTextCountryProfile.PAY_CARD)
    CardCashBand.CARD_PLUS_CASH_BACKUP -> strings.text(UiTextCountryProfile.PAY_CARD_CASH)
    CardCashBand.ALWAYS_CARRY_CASH -> strings.text(UiTextCountryProfile.PAY_CASH)
    CardCashBand.MEASURED -> strings.text(UiTextCountryProfile.PAY_CARD_CASH)
    CardCashBand.UNKNOWN -> strings.text(UiTextCountryProfile.PAY_UNKNOWN)
}

private fun waterScope(scope: String?, strings: io.tripventory.compose.UiStrings): String? =
    when (scope) {
        "COLD_PUBLIC_SUPPLY" -> strings.text("cp.water.scope.cold")
        "PUBLIC_SUPPLY" -> strings.text("cp.water.scope.public")
        "DRINKING_SUPPLY_NOT_FOUNTAINS" -> strings.text("cp.water.scope.drinking_not_fountains")
        "PUBLIC_AND_PRIVATE" -> strings.text("cp.water.scope.private")
        "URBAN_AND_REMOTE" -> strings.text("cp.water.scope.remote")
        "BOILED_OR_BOTTLED" -> strings.text("cp.water.scope.boiled")
        "TREATED_OR_BOTTLED" -> strings.text("cp.water.scope.treated")
        else -> null
    }

private fun entryCaveat(key: String, strings: io.tripventory.compose.UiStrings): String? =
    when (key) {
        "CANADA_TRANSPORT" -> strings.text("cp.entry.caveat.canada")
        "NEW_ZEALAND_CRUISE" -> strings.text("cp.entry.caveat.nz")
        "MONTENEGRO_ID" -> strings.text("cp.entry.caveat.montenegro")
        "NAMIBIA_ANNUAL" -> strings.text("cp.entry.caveat.namibia")
        "ANGOLA_ANNUAL" -> strings.text("cp.entry.caveat.angola")
        "TURKEY_VALIDITY" -> strings.text("cp.entry.caveat.turkey")
        "SERBIA_VALIDITY" -> strings.text("cp.entry.caveat.serbia")
        "BANGLADESH_DAC" -> strings.text("cp.entry.caveat.bgd")
        "CHINA_ORDINARY" -> strings.text("cp.entry.caveat.chn")
        "UGANDA_SINGLE" -> strings.text("cp.entry.caveat.uga")
        "RWANDA_SINGLE" -> strings.text("cp.entry.caveat.rwa")
        "SINGAPORE_PASS" -> strings.text("cp.entry.caveat.sgp")
        "GEORGIA_INSURANCE" -> strings.text("cp.entry.caveat.geo")
        "THAILAND_ENTRY" -> strings.text("cp.entry.caveat.tha")
        "OMAN_ENTRY" -> strings.text("cp.entry.caveat.omn")
        "PHILIPPINES_RETURN" -> strings.text("cp.entry.caveat.phl")
        "KOREA_ETA" -> strings.text("cp.entry.caveat.kor")
        "VIETNAM_TOURISM" -> strings.text("cp.entry.caveat.vnm")
        "MEXICO_ADMISSION" -> strings.text("cp.entry.caveat.mex")
        "RUSSIA_EVISA" -> strings.text("cp.entry.caveat.rus")
        "TANZANIA_VISA" -> strings.text("cp.entry.caveat.tza")
        else -> null
    }

private fun entryLabel(o: EntryOutcome, strings: io.tripventory.compose.UiStrings) = when (o) {
    EntryOutcome.ID_ONLY_OR_PASSPORT -> strings.text(UiTextCountryProfile.ENTRY_ID_OR_PASS)
    EntryOutcome.PASSPORT_VISA_FREE -> strings.text(UiTextCountryProfile.ENTRY_VISA_FREE)
    EntryOutcome.PASSPORT_ETA -> strings.text(UiTextCountryProfile.ENTRY_ETA)
    EntryOutcome.PASSPORT_E_VISA -> strings.text(UiTextCountryProfile.ENTRY_EVISA)
    EntryOutcome.VISA_ON_ARRIVAL -> strings.text(UiTextCountryProfile.ENTRY_VOA)
    EntryOutcome.EMBASSY_VISA_REQUIRED -> strings.text(UiTextCountryProfile.ENTRY_EMBASSY)
    EntryOutcome.RESTRICTED_OR_SPECIAL_PERMIT -> strings.text(UiTextCountryProfile.ENTRY_PERMIT)
    EntryOutcome.UNSUPPORTED_CITIZENSHIP -> strings.text(UiTextCountryProfile.ENTRY_UNSUPPORTED)
    EntryOutcome.UNKNOWN -> strings.text(UiTextCountryProfile.ENTRY_UNKNOWN)
}


/** Both the guide and offline landing view use the same fail-closed contacts. */
@Composable
internal fun EmergencyNumbersSummary(raw: EmergencyNumbersDto) {
    val strings = LocalUiStrings.current
    val uriHandler = LocalUriHandler.current
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
    val numbers = CountryEssentialsEvaluators.emergencyNumbers(raw, today)
    val entries = listOfNotNull(
        numbers.general?.let { Triple("general", strings.text("cp.emergency.general"), it) },
        numbers.police?.takeIf { it != numbers.general }?.let { Triple("police", strings.text("cp.emergency.police"), it) },
        numbers.ambulance?.takeIf { it != numbers.general }?.let { Triple("ambulance", strings.text("cp.emergency.ambulance"), it) },
        numbers.fire?.takeIf { it != numbers.general }?.let { Triple("fire", strings.text("cp.emergency.fire"), it) },
    )
    var showSource by remember(raw) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { showSource = !showSource }.testTag("cp-emergency-numbers").heightIn(min = 48.dp).padding(vertical = 14.dp)) {
        Text(
            text = if (entries.isEmpty()) strings.text("cp.emergency.unverified") else entries.joinToString("  ·  ") { (_, label, number) -> "$label: $number" } + "   ›",
            style = MaterialTheme.typography.labelMedium,
            color = if (entries.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFFFFB96D),
        )
        if (showSource) entries.forEach { (kind, label, number) ->
            val dialable = dialableEmergencyNumber(number)
            if (dialable != null) {
                TextButton(
                    onClick = { runCatching { uriHandler.openUri("tel:$dialable") } },
                    modifier = Modifier.testTag("cp-emergency-dial-$kind"),
                ) { Text("$label: $number") }
            }
        }
        if (showSource) numbers.provenance?.sourceUrl?.let { source ->
            TextButton(onClick = { uriHandler.openUri(source) }) {
                Text(strings.text("cp.emergency.source"))
            }
        }
    }
}

private fun durationText(offset: String, strings: io.tripventory.compose.UiStrings): String {
    val hours = offset.drop(1).substringBefore(':').toInt()
    val minutes = offset.substringAfter(':').toInt()
    if (hours == 0 && minutes == 0) return strings.text("cp.guide.same")
    val unit = strings.text(if (hours == 1) "cp.guide.hour" else "cp.guide.hours")
    return offset.first().toString() + listOfNotNull(
        if (hours > 0) "$hours $unit" else null,
        if (minutes > 0) "$minutes min" else null,
    ).joinToString(" ")
}

private fun phraseMeaning(key: String, strings: UiStrings): String? = when (key) {
    "hello", "greeting" -> strings.text("cp.phrases.hello")
    "thanks" -> strings.text("cp.phrases.thanks")
    "how_much", "price" -> strings.text("cp.phrases.how_much")
    "help" -> strings.text("cp.phrases.help")
    else -> null
}
