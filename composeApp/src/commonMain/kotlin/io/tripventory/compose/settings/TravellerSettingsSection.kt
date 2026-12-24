package io.tripventory.compose.settings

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
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(TravellerSettingsDto()) }
    var savedBanner by remember { mutableStateOf(false) }

    LaunchedEffect(api) {
        cancellableRunCatching { api.getTravellerSettings() }
            .onSuccess { if (it != null) settings = it }
    }

    val currencies = listOf("PLN", "EUR", "USD", "GBP", "CHF", "JPY", "ISK", "CZK", "NOK", "SEK")
    val passports = listOf("PL", "DE", "GB", "US", "FR", "NONE")
    val plugChoices = listOf("C", "E", "F", "G", "A", "B", "I")
    val homeOptions = listOf("POL", "DEU", "GBR", "USA", "JPN", "ISL")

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

            // Home country
            Text(strings.text(UiTextCountryProfile.SETTINGS_HOME_COUNTRY), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                homeOptions.forEach { hc ->
                    val active = settings.homeCountryKey.equals(hc, ignoreCase = true)
                    ChoicePill(hc, active, tag = "ts-home-$hc") {
                        settings = settings.applyHomeCountrySuggestion(hc, null, null, emptyList())
                        savedBanner = false
                    }
                }
            }

            // Reference currency
            Text(strings.text(UiTextCountryProfile.SETTINGS_CURRENCY), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                currencies.forEach { cur ->
                    val active = settings.referenceCurrency.equals(cur, ignoreCase = true)
                    ChoicePill(cur, active, tag = "ts-currency-$cur") {
                        settings = settings.copy(referenceCurrency = cur, explicitCurrencyChosen = true)
                        savedBanner = false
                    }
                }
            }

            // Passport citizenship
            Text(strings.text(UiTextCountryProfile.SETTINGS_PASSPORT), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                passports.forEach { pass ->
                    val current = settings.passportNationalities.firstOrNull() ?: "NONE"
                    val active = current == pass
                    ChoicePill(if (pass == "NONE") strings.text(UiTextCountryProfile.SETTINGS_PASSPORT_UNSET) else pass, active, tag = "ts-passport-$pass") {
                        val next = if (pass == "NONE") emptyList() else listOf(pass)
                        settings = settings.copy(passportNationalities = next)
                        savedBanner = false
                    }
                }
            }

            // Saved plug types
            Text(strings.text(UiTextCountryProfile.SETTINGS_PLUGS), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                plugChoices.forEach { plug ->
                    val active = plug in settings.plugProfile.plugTypes
                    ChoicePill(plug, active, tag = "ts-plug-$plug") {
                        val next = if (active) settings.plugProfile.plugTypes - plug else settings.plugProfile.plugTypes + plug
                        settings = settings.copy(plugProfile = settings.plugProfile.copy(plugTypes = next))
                        savedBanner = false
                    }
                }
            }

            // Device voltage capability
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    DeviceVoltageCapability.DUAL_VOLTAGE_100_240 to "100–240V",
                    DeviceVoltageCapability.FIXED_220_240 to "220–240V",
                    DeviceVoltageCapability.FIXED_100_127 to "100–127V",
                    DeviceVoltageCapability.UNKNOWN to "?",
                ).forEach { (cap, label) ->
                    ChoicePill(label, settings.plugProfile.voltageCapability == cap, tag = "ts-volt-${cap.name}") {
                        settings = settings.copy(plugProfile = settings.plugProfile.copy(voltageCapability = cap))
                        savedBanner = false
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        scope.launch {
                            cancellableRunCatching { api.updateTravellerSettings(settings) }
                                .onSuccess {
                                    settings = it
                                    savedBanner = true
                                }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF879CF3), contentColor = Color(0xFF0E1422)),
                    modifier = Modifier.testTag("ts-save"),
                ) {
                    Text(strings.text(UiTextCountryProfile.SETTINGS_SAVE), fontWeight = FontWeight.SemiBold)
                }
                if (savedBanner) {
                    Text(
                        text = "✓",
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
            .padding(horizontal = 12.dp, vertical = 6.dp)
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
