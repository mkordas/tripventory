package io.tripventory.countryprofile

import io.tripventory.shared.countryprofile.CountryAtlasDto
import io.tripventory.shared.countryprofile.CountryEssentialsDto
import io.tripventory.shared.resources.Utf8Properties

data class LocalizedGuide(
    val headline: String?,
    val atlas: CountryAtlasDto,
    val essentials: CountryEssentialsDto,
    val machineTranslated: Boolean,
)

/**
 * Public country copy in the traveller's language. English and Polish are authored;
 * other languages come only from published Google packs. A translation applies only
 * while its English source still matches the shipped fact.
 */
internal class CountryGuideTranslations(private val root: String = "/catalogue/country-headlines-i18n/guide") {
    data class Text(val value: String, val machine: Boolean = false)

    private val english by lazy { load("editorial-en") }
    private val polish by lazy { load("editorial-pl") }
    private val published by lazy { listOf("de", "es", "fr", "it", "pt").associateWith { load(it) } }
    private val publishedEnglish by lazy { load("en") }

    private fun load(name: String): Map<String, String> =
        javaClass.getResourceAsStream("$root/$name.properties")?.bufferedReader()?.use {
            Utf8Properties.parseStrict(it.readText())
        }.orEmpty()

    fun text(languageTag: String?, key: String, source: String): Text {
        val language = languageTag?.take(2)?.lowercase()
        if (language == "pl") {
            return Text(polish[key]?.takeIf { it.isNotBlank() && english[key] == source } ?: source)
        }
        val translated = published[language]?.get(key)?.takeIf { it.isNotBlank() && publishedEnglish[key] == source }
        return if (translated != null) Text(translated, machine = true) else Text(source)
    }

    fun localize(entry: CountryProfileCatalogue.RawEntry, languageTag: String?): LocalizedGuide {
        var machine = false
        fun value(key: String, source: String): String =
            text(languageTag, key, source).also { machine = machine || it.machine }.value
        fun shared(kind: String, source: String): String = value("guide.$kind.${slug(source)}", source)

        val key = entry.mapKey
        val atlas = entry.atlas
        val essentials = entry.essentials
        val localizedAtlas = atlas.copy(
            capital = atlas.capital?.let { value("guide.capital.$key", it) },
            highestPointName = atlas.highestPointName?.let { value("guide.highest.$key", it) },
            memorableFact = atlas.memorableFact?.let { value("guide.fact.$key", it) },
        )
        val localizedEssentials = essentials.copy(
            languages = essentials.languages.copy(
                officialLanguages = essentials.languages.officialLanguages.map { shared("language", it) },
                commonlySpoken = essentials.languages.commonlySpoken.map { shared("language", it) },
            ),
            driving = essentials.driving.copy(
                tollSystem = essentials.driving.tollSystem?.let { shared("toll", it) },
                idpConvention = essentials.driving.idpConvention?.let { shared("idp", it) },
            ),
        )
        val headline = entry.headline?.let { value("guide.headline.$key", it) }
        return LocalizedGuide(headline, localizedAtlas, localizedEssentials, machine)
    }

    companion object {
        fun slug(value: String): String = value.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    }
}
