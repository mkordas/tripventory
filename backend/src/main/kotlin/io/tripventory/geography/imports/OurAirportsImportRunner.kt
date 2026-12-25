package io.tripventory.geography.imports

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path

/** Opt-in local/deployment job (the local demo's one-time airport list); never runs during normal startup. */
@Component
@ConditionalOnProperty(name = ["tripventory.ourairports.import.enabled"], havingValue = "true")
class OurAirportsImportRunner(
    private val importer: OurAirportsImportService,
    @Value("\${tripventory.ourairports.import.airports-path:}") private val airportsPath: String,
    @Value("\${tripventory.ourairports.import.runways-path:}") private val runwaysPath: String
) : ApplicationRunner {
    // Pin independently from the local file. Unpinned legacy files provide ranking facets only.
    @Value("\${tripventory.ourairports.import.runways-sha256:}")
    private lateinit var runwaySha256: String

    override fun run(args: ApplicationArguments) {
        require(airportsPath.isNotBlank()) { "OurAirports import is enabled but the airports path is empty" }
        val commercial = OurAirportsCommercialFilter.commercialAirportsCsv(Files.readString(Path.of(airportsPath)))
        val summary = importer.import(commercial)
        val runwayAirports = if (runwaysPath.isBlank()) 0 else {
            val csv = Files.readString(Path.of(runwaysPath))
            if (runwaySha256.isBlank()) importer.importRunways(csv)
            else importer.importRunwayEdition(csv, runwaySha256)
        }
        println("OurAirports import completed: ${summary.importedAirports} commercial airports imported, " +
            "${summary.skippedRows} rows skipped, $runwayAirports airports given runway data")
    }
}
