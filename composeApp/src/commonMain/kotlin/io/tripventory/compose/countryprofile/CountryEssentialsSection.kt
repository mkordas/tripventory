package io.tripventory.compose.countryprofile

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
    onOpenLandingView: () -> Unit,
    modifier: Modifier = Modifier,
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
    val activePassport = travellerSettings.passportNationalities.firstOrNull() ?: "PL"
    val entryRule = remember(ess.entryRules, activePassport, todayIso) {
        CountryEssentialsEvaluators.evaluateEntryRule(ess.entryRules, activePassport, todayIso)
    }
    val uriHandler = LocalUriHandler.current
    var showConverter by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 8-essential owner sign-off summary grid
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            maxItemsInEachRow = 2,
        ) {
            // 1. Tap water
            EssentialTile(title = waterLabel(waterVerdict, strings), subtitle = if (waterVerdict == ess.tapWater.verdict) waterScope(ess.tapWater.scope, strings) else null, modifier = Modifier.weight(1f)) {
                TapWaterGraphic(waterVerdict, waterLabel(waterVerdict, strings))
            }
            // 2. Power sockets + voltage
            EssentialTile(
                title = powerLabel(powerEval.status, strings),
                subtitle = if (ess.power.socketTypes.isNotEmpty()) {
                    val voltage = listOfNotNull(ess.power.voltageMin, ess.power.voltageMax).distinct().joinToString("–").ifBlank { "?" }
                    val freq = listOfNotNull(ess.power.frequencyHz, ess.power.additionalFrequencyHz).distinct().joinToString("/").ifBlank { "?" }
                    "${ess.power.socketTypes.joinToString("/")} · ${voltage}V · ${freq}Hz"
                } else null,
                modifier = Modifier.weight(1f),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val types = (powerEval.compatibleSocketTypes + ess.power.socketTypes).distinct().take(2).ifEmpty { listOf("?") }
                    types.forEach { st ->
                        PowerSocketGraphic(st, compatible = st in powerEval.compatibleSocketTypes)
                    }
                }
            }
            // 3. Card vs cash
            EssentialTile(title = cardCashLabel(ess.cardCash.band, strings), subtitle = ess.cardCash.ruralNote, modifier = Modifier.weight(1f)) {
                CardCashGraphic(ess.cardCash.band, cardCashLabel(ess.cardCash.band, strings))
            }
            // 4. Driving side (graphic ONLY on summary; localized semantics attached)
            EssentialTile(title = null, subtitle = null, modifier = Modifier.weight(1f)) {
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
            // 5. Local clock vs device TZ
            val clockText by produceState(computeLocalClockPair(ess.primaryTimeZoneId, Clock.System.now()), ess.primaryTimeZoneId) {
                while (true) {
                    val now = Clock.System.now()
                    value = computeLocalClockPair(ess.primaryTimeZoneId, now)
                    delay(60_000L - (now.toEpochMilliseconds() % 60_000L))
                }
            }
            EssentialTile(title = strings.text(UiTextCountryProfile.TIME_NOW), subtitle = clockText.second?.let { strings.text("cp.time.difference", it) }, modifier = Modifier.weight(1f)) {
                Text(
                    text = clockText.first,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF879CF3),
                )
            }
            // 6. Entry documents (Polish citizens only in v1)
            EssentialTile(
                title = if (entryRule.caveatKey == "BANGLADESH_DAC") strings.text("cp.entry.conditional_dac") else entryLabel(entryRule.outcome, strings),
                subtitle = entryRule.caveatKey?.let { entryCaveat(it, strings) } ?: listOfNotNull(
                    entryRule.stayLimitDays?.let { "$it ${strings.text(UiTextCountryProfile.ENTRY_DAYS)}" },
                    entryRule.stayLimitMonths?.let { "$it ${strings.text(UiTextCountryProfile.ENTRY_MONTHS)}" },
                    entryRule.rollingWindowDays?.let { "/ $it ${strings.text(UiTextCountryProfile.ENTRY_DAYS)}" },
                ).joinToString(" ").ifBlank { null },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = if (activePassport == "PL") "PL" else activePassport,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = when (entryRule.outcome) {
                        EntryOutcome.ID_ONLY_OR_PASSPORT, EntryOutcome.PASSPORT_VISA_FREE -> Color(0xFF48B591)
                        EntryOutcome.UNSUPPORTED_CITIZENSHIP, EntryOutcome.UNKNOWN -> Color(0xFFFFB96D)
                        else -> Color(0xFF879CF3)
                    },
                )
            }
            // 7. Languages, English practicality 1-5 & script specimen
            EssentialTile(
                title = ess.languages.englishPracticalityBand?.let { "${strings.text(UiTextCountryProfile.ENGLISH_BAND_LABEL)}: $it/5" }
                    ?: strings.text(UiTextCountryProfile.UNKNOWN),
                subtitle = ess.languages.scriptSpecimen,
                modifier = Modifier.weight(1f),
            ) {
                EnglishPracticalityBars(
                    band = ess.languages.englishPracticalityBand,
                    a11yLabel = "${strings.text(UiTextCountryProfile.ENGLISH_BAND_LABEL)} ${ess.languages.englishPracticalityBand ?: "unknown"} / 5",
                )
            }
            // 8. Measurement systems (graphic-only unit symbols)
            EssentialTile(title = null, subtitle = null, modifier = Modifier.weight(1f)) {
                MeasurementUnitsStrip(ess.measurements)
            }
        }

        val entryDetail = when (entryRule.caveatKey) {
            "BANGLADESH_DAC" -> "cp.entry.detail.bgd"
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
        val hasEntryNotes = !entryRule.summaryNote.isNullOrBlank() ||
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
                    entryRule.summaryNote?.takeIf { it.isNotBlank() }?.let { note ->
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

        // Pocket-reference FX card
        val localCurr = ess.currencies.firstOrNull()
        if (localCurr != null) {
            FxPocketCard(
                localCode = localCurr.code,
                homeCode = travellerSettings.referenceCurrency,
                fxHint = fxHint,
                expanded = showConverter,
                onToggleExpand = { showConverter = !showConverter },
            )
        }

        // Personal checklist
        if (profile.checklist.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = strings.text(UiTextCountryProfile.CHECKLIST_TITLE),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(
                            onClick = onOpenLandingView,
                            modifier = Modifier.testTag("cp-open-landing"),
                        ) {
                            Text(strings.text(UiTextCountryProfile.LANDING_PACK))
                        }
                    }
                    profile.checklist.forEachIndexed { idx, item ->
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
                                        "offline-pack" -> strings.text("cp.check.offline")
                                        else -> item.title
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (item.critical) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (item.critical && !item.completed) Color(0xFFFFB96D) else MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = when (item.key) {
                                        "entry-docs" -> entryLabel(entryRule.outcome, strings)
                                        "power-adapter" -> strings.text("cp.check.power.hint")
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

        // Key phrases + emergency numbers
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.text(UiTextCountryProfile.EMERGENCY_TITLE),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                EmergencyNumbersSummary(ess.emergency)
                if (ess.phrases.isNotEmpty()) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                    Text(
                        text = strings.text(UiTextCountryProfile.PHRASES_TITLE),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    ess.phrases.forEach { ph ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(ph.nativeText, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(ph.transliteration ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EssentialTile(
    title: String?,
    subtitle: String?,
    modifier: Modifier = Modifier,
    graphic: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.heightIn(min = 112.dp),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (title == null && subtitle.isNullOrBlank()) {
                Box(Modifier.fillMaxWidth().heightIn(min = 88.dp), contentAlignment = Alignment.Center) { graphic() }
            } else {
                graphic()
            }
            if (title != null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun FxPocketCard(
    localCode: String,
    homeCode: String,
    fxHint: MentalFxHint?,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val strings = LocalUiStrings.current
    var inputText by remember(localCode) { mutableStateOf("100") }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clickable { onToggleExpand() }.testTag("cp-fx-card"),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "$localCode → $homeCode",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF879CF3),
                    )
                    val cue = when {
                        fxHint == null || fxHint.freshness == FxFreshness.UNAVAILABLE -> strings.text(UiTextCountryProfile.FX_UNAVAILABLE)
                        fxHint.freshness == FxFreshness.SAME_CURRENCY -> strings.text(UiTextCountryProfile.FX_SAME)
                        fxHint.freshness == FxFreshness.EXPIRED_SUPPRESSED -> "${strings.text(UiTextCountryProfile.FX_DATED)} · ${fxHint.publicationDate ?: ""}"
                        else -> listOfNotNull(
                            fxHint.publicationDate,
                            if (fxHint.nearParityCue && fxHint.op != FxShortcutOp.ONE_TO_ONE) strings.text(UiTextCountryProfile.FX_NEAR_PARITY) else null,
                        ).joinToString(" · ")
                    }
                    Text(cue, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                fxHint?.symbolLabel?.takeIf { it.isNotBlank() }?.let { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            if (expanded && fxHint?.rate != null && fxHint.freshness != FxFreshness.SAME_CURRENCY) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    label = { Text(localCode) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("cp-fx-input"),
                )
                val parsed = MentalFxEngine.parseLocalizedAmount(inputText)
                val converted = parsed?.let { MentalFxEngine.convert(it, fxHint.rate!!, homeCode) }
                Text(
                    text = if (converted != null) "≈ $converted $homeCode" else "—",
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
    PowerCompatibilityStatus.ADAPTER_SUFFICIENT -> strings.text(UiTextCountryProfile.POWER_ADAPTER)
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
        "TURKEY_VALIDITY" -> strings.text("cp.entry.caveat.turkey")
        "SERBIA_VALIDITY" -> strings.text("cp.entry.caveat.serbia")
        "BANGLADESH_DAC" -> strings.text("cp.entry.caveat.bgd")
        "CHINA_ORDINARY" -> strings.text("cp.entry.caveat.chn")
        "UGANDA_SINGLE" -> strings.text("cp.entry.caveat.uga")
        "RWANDA_SINGLE" -> strings.text("cp.entry.caveat.rwa")
        "SINGAPORE_PASS" -> strings.text("cp.entry.caveat.sgp")
        "GEORGIA_INSURANCE" -> strings.text("cp.entry.caveat.geo")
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
        numbers.general?.let { "${strings.text("cp.emergency.general")}: $it" },
        numbers.police?.takeIf { it != numbers.general }?.let { "${strings.text("cp.emergency.police")}: $it" },
        numbers.ambulance?.takeIf { it != numbers.general }?.let { "${strings.text("cp.emergency.ambulance")}: $it" },
        numbers.fire?.takeIf { it != numbers.general }?.let { "${strings.text("cp.emergency.fire")}: $it" },
    )
    Column(Modifier.fillMaxWidth().testTag("cp-emergency-numbers")) {
        Text(
            text = if (entries.isEmpty()) strings.text("cp.emergency.unverified") else entries.joinToString("  ·  "),
            style = MaterialTheme.typography.bodyMedium,
            color = if (entries.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFFFFB96D),
        )
        numbers.provenance?.sourceUrl?.let { source ->
            TextButton(onClick = { uriHandler.openUri(source) }) {
                Text(strings.text("cp.emergency.source"))
            }
        }
    }
}
