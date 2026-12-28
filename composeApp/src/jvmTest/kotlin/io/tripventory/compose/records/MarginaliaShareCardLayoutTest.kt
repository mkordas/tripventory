package io.tripventory.compose.records

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.wrapped.layoutWrappedSlide
import io.tripventory.shared.marginalia.EvidenceKind
import io.tripventory.shared.marginalia.MarginEvidence
import io.tripventory.shared.marginalia.MarginFact
import io.tripventory.shared.marginalia.MarginGroup
import io.tripventory.shared.marginalia.MarginNote
import io.tripventory.shared.marginalia.MarginValue
import io.tripventory.shared.marginalia.MarginaliaEngine
import io.tripventory.shared.resources.Utf8Properties
import io.tripventory.shared.domain.wrapped.WrappedFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Every shipped template, in every locale and both export formats, must fit its card without clipping or overlap. */
@OptIn(InternalComposeUiApi::class)
class MarginaliaShareCardLayoutTest {
    private val density = Density(1f, 1f)
    private val measurer by lazy { TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr) }

    @BeforeTest fun registerDrawingBackend() = registerSkikoComposeImplementation()
    @AfterTest fun clearDrawingBackend() = clearSkikoComposeImplementation()
    private val placeholder = Regex("\\{([A-Za-z]+)\\}")

    // Deliberately long values: a full airport name, a list of rare types and the longest letter list.
    private fun sample(name: String): MarginValue = when (name) {
        "airport", "oldName" -> MarginValue.Text("Amsterdam Airport Schiphol Internationaal")
        "type", "types" -> MarginValue.Text("Aérospatiale/BAC Concorde, Ilyushin Il-62, Vickers VC10")
        "letters" -> MarginValue.Text("B, F, H, I, J, N, O, Q, U, V, W, X, Y, Z")
        "route", "pair" -> MarginValue.Text("KRK / FRA")
        "date" -> MarginValue.Date(kotlinx.datetime.LocalDate(2024, 9, 28))
        "weekday" -> MarginValue.Weekday(3)
        "km" -> MarginValue.Distance(1_234_567.0)
        "range", "low", "high" -> MarginValue.Meters(4411)
        "year", "code", "word" -> MarginValue.Text("2024")
        else -> MarginValue.Number(123_456.0)
    }

    @Test fun everyTemplateFitsBothFormatsInSevenLocales() {
        val dir = File("src/commonMain/composeResources/files/catalogue/marginalia-i18n")
        for (locale in listOf("en", "pl", "de", "es", "fr", "it", "pt")) {
            val templates = Utf8Properties.parseStrict(File(dir, "$locale.properties").readText())
            val strings = UiStrings(UiLanguages.fromTag(locale))
            val facts = templates.keys.filter { key -> MarginaliaEngine.SPEC.any { key == "marginalia.${it.first}" || key.startsWith("marginalia.${it.first}.") } }
                .map { key ->
                    val parts = key.removePrefix("marginalia.").split('.')
                    MarginFact(
                        parts.first(), MarginGroup.DISTANCE,
                        placeholder.findAll(templates.getValue(key)).associate { it.groupValues[1] to sample(it.groupValues[1]) },
                        listOf(MarginEvidence(EvidenceKind.FLIGHT, "f1")), parts.getOrNull(1),
                        listOf(MarginNote("timedShare", 12, 345)),
                    )
                }
            val notes = marginNotes(facts, templates, strings)
            assertTrue(notes.size >= 47, "$locale renders every template")
            for (note in notes) for (format in WrappedFormat.entries) {
                val width = format.widthPx.toFloat()
                val height = format.heightPx.toFloat()
                val layout = layoutWrappedSlide(note.toRenderModel(strings), measurer, width, height, density, LayoutDirection.Ltr, null)
                val where = "$locale ${note.fact.templateKey} $format"
                var previousBottom = 0f
                for (text in layout.texts.sortedBy { it.y }) {
                    assertFalse(text.layout.hasVisualOverflow, "$where clips: ${text.text}")
                    for (line in 0 until text.layout.lineCount - 1) {
                        val end = text.layout.getLineEnd(line)
                        assertFalse(
                            text.text[end - 1].isLetter() && text.text.getOrNull(end)?.isLetter() == true,
                            "$where splits a word: ${text.text}",
                        )
                    }
                    assertTrue(text.y + text.layout.size.height <= height - 40f, "$where leaves the frame: ${text.text}")
                    // The brand and its logo letter share one header row.
                    if (text.y > 250f) {
                        assertTrue(text.y + 1f >= previousBottom, "$where overlaps: ${text.text}")
                        previousBottom = text.y + text.layout.size.height
                    }
                }
            }
        }
    }
}
