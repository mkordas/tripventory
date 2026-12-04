package io.tripventory.geography.imports

import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.nio.file.Path

/** Opt-in local/deployment job; never downloads a multi-hundred-MB dataset during normal startup. */
@Component
@ConditionalOnProperty(name = ["tripventory.geonames.import.enabled"], havingValue = "true")
class GeoNamesImportRunner(
    private val importer: GeoNamesImportService,
    @Value("\${tripventory.geonames.import.all-countries-path:}") private val allCountriesPath: String,
    @Value("\${tripventory.geonames.import.alternate-names-path:}") private val alternateNamesPath: String,
    @Value("\${tripventory.geonames.import.country-info-path:}") private val countryInfoPath: String
) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        require(allCountriesPath.isNotBlank() && alternateNamesPath.isNotBlank() && countryInfoPath.isNotBlank()) {
            "GeoNames import is enabled but one or more source paths are empty"
        }
        val result = importer.importFiles(Path.of(allCountriesPath), Path.of(alternateNamesPath), Path.of(countryInfoPath))
        println("GeoNames import completed: ${result.countriesImported} countries, " +
            "${result.populatedPlacesImported} populated places, ${result.languageNamesProcessed} language names processed")
    }
}
