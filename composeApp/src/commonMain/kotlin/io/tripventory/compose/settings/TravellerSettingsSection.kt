package io.tripventory.compose.settings

import io.tripventory.compose.platformLanguageTag
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.Alignment
import io.tripventory.compose.countryprofile.travellerDirectory
import io.tripventory.compose.countryprofile.PowerSocketGraphic
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.countryprofile.DeviceVoltageCapability
import io.tripventory.shared.countryprofile.TravellerSettingsDto
import kotlinx.coroutines.launch

/**
 * Canonical Traveller Settings section inside Settings -> Personal Fit.
 * Lets users configure home country, reference currency, passport citizenship (PL / other),
 * saved plug types, and device voltage capability without overwriting explicit selections.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TravellerSettingsSection(
    api: TravelDataApi,
    airportCatalogue: io.tripventory.shared.offline.airports.AirportOfflineCatalogue,
    legacyCurrency: String?,
    onHomeCurrency: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val syncCurrency by rememberUpdatedState(onHomeCurrency)
    var settings by remember(api) { mutableStateOf(TravellerSettingsDto()) }
    var savedBanner by remember { mutableStateOf(false) }

    val directory = travellerDirectory()
    var picker by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(api, attempt) {
        failed = false
        cancellableRunCatching { api.getTravellerSettings() }
            .onSuccess {
                settings = (it ?: TravellerSettingsDto()).migrateLegacyCurrency(legacyCurrency)
                syncCurrency(settings.referenceCurrency)
                ready = true
            }
            .onFailure { failed = true }
    }
    fun change(next: TravellerSettingsDto) {
        settings = if (next.plugProfile != settings.plugProfile) next.copy(deviceConfirmed = true) else next
        savedBanner = false
        failed = false
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth().testTag("traveller-settings-section"),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = strings.text(UiTextCountryProfile.SETTINGS_TITLE),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            if (!ready) {
                if (failed) Button(onClick = { attempt++ }) { Text(strings.text("cp.guide.failed")) }
                return@Column
            }
            HomeAirports(settings, !saving, ::change)
            BaseSuggestions(airportCatalogue, settings, !saving, ::change)
            val passports = settings.passportNationalities
            val activePassport = settings.activePassport(strings.language.code, platformLanguageTag())
            val home = directory.countries.find { it.key == settings.homeCountryKey }
            val code = settings.referenceCurrency
            val unset = strings.text(UiTextCountryProfile.SETTINGS_PASSPORT_UNSET)
            val fields = listOf(
                Triple("home", UiTextCountryProfile.SETTINGS_HOME_COUNTRY, home?.name ?: settings.homeCountryKey ?: unset),
                Triple("currency", UiTextCountryProfile.SETTINGS_CURRENCY, listOfNotNull(code, directory.currencies[code]).joinToString(" · ")),
                Triple("passport", UiTextCountryProfile.SETTINGS_PASSPORT, passports.joinToString(" · ").ifEmpty {
                    activePassport?.let { strings.text("cp.guide.assumed", it) } ?: unset
                }),
                Triple("device", "cp.guide.device", settings.plugProfile.plugTypes.joinToString(" · ").ifEmpty { unset }),
            )
            fields.forEach { (kind, label, value) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !saving) {
                    query = ""
                    picker = if (picker == kind) "" else kind
                }.testTag("ts-field-$kind"), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(strings.text(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text(if (picker == kind) "⌄" else "›", color = Color(0xFFABC0FF))
                }
                if (picker == kind && kind != "device") {
                    OutlinedTextField(query, { query = it }, singleLine = true,
                        label = { Text(strings.text("cp.guide.search")) },
                        modifier = Modifier.fillMaxWidth().testTag("ts-query"))
                    val options = when (kind) {
                        "currency" -> directory.currencies.map { (id, name) -> Triple(id, name, "$id $name") }
                        else -> directory.countries.filter { kind == "home" || it.iso.length == 2 }
                            .map { Triple(if (kind == "home") it.key else it.iso, it.name, it.aliases) }.distinctBy { it.first }
                    }
                    fun select(id: String) {
                        when (kind) {
                            "home" -> directory.countries.find { it.key == id }?.let {
                                change(settings.applyHomeCountrySuggestion(it.key, it.currency, it.zone,
                                    emptyList()))
                            }
                            "currency" -> change(settings.copy(referenceCurrency = id, explicitCurrencyChosen = true))
                            "passport" -> {
                                val next = when {
                                    id == "NONE" -> emptyList()
                                    passports.firstOrNull() == id -> passports.drop(1)
                                    id !in passports && passports.size >= 5 -> passports
                                    else -> (listOf(id) + passports).distinct()
                                }
                                change(settings.copy(passportNationalities = next, passportDeclined = next.isEmpty()))
                            }
                        }
                        picker = ""
                    }
                    if (kind == "passport") Text(strings.text("cp.guide.passports"), style = MaterialTheme.typography.labelSmall)
                    val quick = when (kind) {
                        "home" -> listOf("POL", "DEU", "GBR", "USA")
                        "currency" -> listOf("PLN", "EUR", "USD")
                        else -> (listOf("NONE", "PL") + passports).distinct()
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        quick.forEach { id ->
                            ChoicePill(if (id == "NONE") unset else id,
                                when (kind) {
                                    "home" -> home?.key == id
                                    "currency" -> code == id
                                    else -> (activePassport ?: "NONE") == id
                                }, "ts-$kind-$id") { select(id) }
                        }
                    }
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 212.dp)) {
                        items(options.filter { it.third.contains(query.trim(), ignoreCase = true) }, key = { it.first }) { option ->
                            Text(listOfNotNull(option.second, option.first,
                                if (kind == "passport" && passports.firstOrNull() == option.first) strings.text("cp.guide.active") else null
                            ).joinToString(" · "), modifier = Modifier.fillMaxWidth()
                                .clickable { select(option.first) }.padding(vertical = 12.dp).testTag("ts-option-$kind-${option.first}"))
                        }
                    }
                }
            }
            if (picker == "device") {
                val device = settings.plugProfile
                Text(strings.text("cp.guide.plug"), style = MaterialTheme.typography.labelMedium)
                home?.plugs?.takeIf { it.isNotEmpty() }?.let { suggested ->
                    Text("${home.name} · ${suggested.joinToString(" / ")}", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (home?.plugs.orEmpty() + directory.countries.flatMap { it.plugs }.sorted()).distinct().forEach { plug ->
                        val active = plug in device.plugTypes
                        Column(Modifier.clickable {
                            change(settings.copy(plugProfile = device.copy(plugTypes =
                                if (active) device.plugTypes - plug else device.plugTypes + plug)))
                        }.testTag("ts-plug-$plug"), horizontalAlignment = Alignment.CenterHorizontally) {
                            PowerSocketGraphic(plug, active)
                            Text(if (active) "✓ $plug" else plug)
                        }
                    }
                }
                Text(strings.text("cp.guide.check"), style = MaterialTheme.typography.labelMedium)
                // Device voltage capability
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        DeviceVoltageCapability.DUAL_VOLTAGE_100_240 to "100–240V",
                        DeviceVoltageCapability.FIXED_220_240 to "220–240V",
                        DeviceVoltageCapability.FIXED_100_127 to "100–127V",
                        DeviceVoltageCapability.UNKNOWN to "?",
                    ).forEach { (cap, label) ->
                        ChoicePill(label, settings.plugProfile.voltageCapability == cap, tag = "ts-volt-${cap.name}") {
                            change(settings.copy(deviceConfirmed = true, plugProfile = device.copy(voltageCapability = cap)))
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ChoicePill("50 Hz", device.supports50Hz, "ts-50") {
                        change(settings.copy(plugProfile = device.copy(supports50Hz = !device.supports50Hz)))
                    }
                    ChoicePill("60 Hz", device.supports60Hz, "ts-60") {
                        change(settings.copy(plugProfile = device.copy(supports60Hz = !device.supports60Hz)))
                    }
                    ChoicePill(strings.text("cp.guide.ground"), device.groundingRequired, "ts-ground") {
                        change(settings.copy(plugProfile = device.copy(groundingRequired = !device.groundingRequired)))
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    enabled = !saving,
                    onClick = {
                        failed = false
                        savedBanner = false
                        saving = true
                        picker = ""
                        scope.launch {
                            cancellableRunCatching { api.updateTravellerSettings(settings) }
                                .onSuccess {
                                    settings = it
                                    syncCurrency(it.referenceCurrency)
                                    savedBanner = true
                                }.onFailure { failed = true }
                            saving = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF879CF3), contentColor = Color(0xFF0E1422)),
                    modifier = Modifier.testTag("ts-save"),
                ) {
                    Text(strings.text(UiTextCountryProfile.SETTINGS_SAVE), fontWeight = FontWeight.SemiBold)
                }
                if (failed) Text(strings.text("cp.guide.failed"))
                if (savedBanner) {
                    Text(
                        text = "✓ " + strings.text("cp.guide.saved"),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color(0xFF48B591),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChoicePill(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color(0xFF879CF3).copy(alpha = 0.25f) else Color(0xFF1A2233))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp)
            .testTag(tag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Color(0xFFCBD6FF) else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HomeAirports(settings: TravellerSettingsDto, enabled: Boolean, change: (TravellerSettingsDto) -> Unit) {
    val strings = LocalUiStrings.current
    val airports = settings.homeAirportIatas
    var query by remember { mutableStateOf("") }
    Text(strings.text("deals.home"))
    airports.forEachIndexed { index, code ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(code, Modifier.weight(1f))
            if (index > 0) Button(enabled = enabled, onClick = {
                change(settings.copy(homeAirportIatas = airports.toMutableList().apply {
                    add(index - 1, removeAt(index))
                }))
            }) { Text("↑ $code") }
            Button(enabled = enabled, onClick = {
                change(settings.copy(homeAirportIatas = airports - code))
            }) { Text("− $code") }
        }
    }
    if (airports.size < 10) Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, { query = it.uppercase().filter { ch -> ch in 'A'..'Z' }.take(3) },
            label = { Text("IATA") }, singleLine = true, enabled = enabled, modifier = Modifier.weight(1f))
        Button(enabled = enabled && query.length == 3 && query !in airports, onClick = {
            change(settings.copy(homeAirportIatas = airports + query))
            query = ""
        }) { Text("+ IATA") }
    }
    androidx.compose.material3.FilterChip(
        selected = settings.wizzDiscountClub, enabled = enabled,
        onClick = { change(settings.copy(wizzDiscountClub = !settings.wizzDiscountClub)) },
        label = { Text("Wizz Discount Club") },
    )
}
