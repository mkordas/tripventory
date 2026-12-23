package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.google_translate_powered_by_white
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.resources.AttributedCatalogueText
import io.tripventory.shared.resources.CatalogueTranslationPack
import io.tripventory.shared.resources.CatalogueTranslationPolicy
import io.tripventory.shared.resources.CatalogueTranslationState
import io.tripventory.shared.resources.GoogleTranslateAttribution
import io.tripventory.shared.resources.Utf8Properties
import org.jetbrains.compose.resources.painterResource

private const val ATTRIBUTION_FIXTURE_ROOT = "files/catalogue/attribution-fixture-i18n"
private const val GOOGLE_BADGE_ASPECT_RATIO = 176f / 16f
internal const val FIXTURE_KEY_HUMAN = "fixture.human.description"
internal const val FIXTURE_KEY_AUTOMATIC = "fixture.automatic.description"
internal const val FIXTURE_KEY_FALLBACK = "fixture.fallback.description"

/**
 * Shared Compose renderer for localized catalogue text with provenance (TV-1163).
 *
 * - For [AttributedCatalogueText.isGoogleTranslated] text on a supported surface, renders the official
 *   unaltered "powered by Google Translate" badge adjacent to the text, linked to Google Translate with
 *   accessible semantics and a 48 dp touch target.
 * - For human, editorial, legacy, or source-fallback text, renders only the text and never attributes it to Google.
 * - On an unsupported surface (`supportsAttribution = false`), falls back to [authoredSourceFallback].
 */
@Composable
internal fun AttributedCatalogueTextView(
    content: AttributedCatalogueText,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    tagPrefix: String = "catalogue-text",
    supportsAttribution: Boolean = true,
    authoredSourceFallback: String? = null,
    onOpenLink: ((String) -> Unit)? = null
) {
    val strings = LocalUiStrings.current
    val uriHandler = LocalUriHandler.current
    val effective = content.forSurface(supportsAttribution, authoredSourceFallback)
    if (effective.text.isBlank()) return

    val openLink: (String) -> Unit = onOpenLink ?: { url -> uriHandler.openUri(url) }

    Column(
        modifier = modifier.fillMaxWidth().testTag(tagPrefix),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = effective.text,
            style = textStyle,
            color = textColor,
            modifier = Modifier.testTag("$tagPrefix-body")
        )
        if (effective.isGoogleTranslated) {
            GoogleTranslateAttributionBadge(
                contentDescription = strings.text(UiTextSettings.ABOUT_GOOGLE_BADGE_A11Y),
                tag = "$tagPrefix-google-badge",
                onClick = { openLink(GoogleTranslateAttribution.GOOGLE_TRANSLATE_URL) }
            )
        }
    }
}

/**
 * Official unaltered "powered by Google Translate" white badge for dark surfaces, linked to Google Translate.
 * Preserves the official 176:16 aspect ratio without distortion, tinting or cropping, and keeps a 48 dp target.
 */
@Composable
internal fun GoogleTranslateAttributionBadge(
    contentDescription: String,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    val badgeHeight = (16f * fontScale).dp
    val shape = RoundedCornerShape(10.dp)

    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(max = 260.dp)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
            .testTag(tag)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Image(
                painter = painterResource(Res.drawable.google_translate_powered_by_white),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .height(badgeHeight)
                    .aspectRatio(GOOGLE_BADGE_ASPECT_RATIO)
            )
        }
    }
}

/** Loads the bundled seven-locale offline attribution fixture without any network requests. */
internal suspend fun loadOfflineAttributionFixturePack(): CatalogueTranslationPack? = runCatching {
    val locales = LinkedHashMap<String, Map<String, String>>()
    for (loc in GoogleTranslateAttribution.SUPPORTED_LOCALES) {
        val raw = readBundledResourceBytes("$ATTRIBUTION_FIXTURE_ROOT/$loc.properties").decodeToString()
        locales[loc] = Utf8Properties.parseStrict(raw)
    }
    val stateRaw = readBundledResourceBytes("$ATTRIBUTION_FIXTURE_ROOT/translation-state.tsv").decodeToString()
    val policyRaw = readBundledResourceBytes("$ATTRIBUTION_FIXTURE_ROOT/translation-policy.json").decodeToString()
    CatalogueTranslationPack(
        locales = locales,
        state = CatalogueTranslationState.parseTsv(stateRaw),
        policy = CatalogueTranslationPolicy.parse(policyRaw)
    )
}.getOrNull()

/**
 * Offline verification card in Settings -> About displaying mixed human, automatic and fallback copy
 * resolved strictly from bundled seven-locale resources.
 */
@Composable
internal fun OfflineCatalogueAttributionFixtureCard(
    strings: UiStrings,
    modifier: Modifier = Modifier,
    onOpenLink: ((String) -> Unit)? = null
) {
    var pack by remember { mutableStateOf<CatalogueTranslationPack?>(null) }

    LaunchedEffect(Unit) {
        pack = loadOfflineAttributionFixturePack()
    }

    val loaded = pack ?: return
    val locale = strings.language.code
    val entries = remember(loaded, locale) {
        listOf(
            Triple(
                "catalogue-fixture-human",
                UiTextSettings.ABOUT_TRANSLATIONS_KIND_HUMAN,
                loaded.lookup(FIXTURE_KEY_HUMAN, locale, supportsAttribution = true)
            ),
            Triple(
                "catalogue-fixture-automatic",
                UiTextSettings.ABOUT_TRANSLATIONS_KIND_AUTOMATIC,
                loaded.lookup(FIXTURE_KEY_AUTOMATIC, locale, supportsAttribution = true)
            ),
            Triple(
                "catalogue-fixture-fallback",
                UiTextSettings.ABOUT_TRANSLATIONS_KIND_FALLBACK,
                loaded.lookup(FIXTURE_KEY_FALLBACK, locale, supportsAttribution = true)
            )
        )
    }

    Column(
        modifier = modifier.fillMaxWidth().testTag("catalogue-attribution-sample"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = strings.text(UiTextSettings.ABOUT_TRANSLATIONS_SAMPLE_TITLE),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = strings.text(UiTextSettings.ABOUT_TRANSLATIONS_SAMPLE_INTRO),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                entries.forEachIndexed { index, (tagPrefix, kindKey, item) ->
                    if (item != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = strings.text(kindKey),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (item.isGoogleTranslated) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                                ) {
                                    Text(
                                        text = item.locale.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                            .testTag("$tagPrefix-locale")
                                    )
                                }
                            }
                            AttributedCatalogueTextView(
                                content = item,
                                tagPrefix = tagPrefix,
                                onOpenLink = onOpenLink
                            )
                        }
                        if (index < entries.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        }
    }
}
