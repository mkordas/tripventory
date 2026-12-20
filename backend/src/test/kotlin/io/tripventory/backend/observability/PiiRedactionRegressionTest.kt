package io.tripventory.backend.observability

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.stream.Stream

/**
 * Adversarial regression table for the redactor. Each row is raw text plus the secret fragments that must not survive.
 * Synthetic data only: example domains, synthetic booking references, and a made-up share token.
 */
class PiiRedactionRegressionTest {
    @ParameterizedTest(name = "{0}")
    @MethodSource("io.tripventory.backend.observability.PiiRedactionRegressionTest#leakCases")
    fun leakingFormsAreRedacted(input: String, secrets: List<String>) {
        val output = PiiRedactor.redact(input)
        secrets.forEach { secret -> assertFalse(output.contains(secret), "leaked '$secret' in '$output' (input: $input)") }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = [
        "3f1c2a9e-8b7d-4e6f-9a0b-1c2d3e4f5a6b",
        "io.tripventory.visits.VisitRepository.kt:42",
        "at io.tripventory.visits.VisitRepository.load(VisitRepository.kt:42)",
        "latitude is required",
        "1.5 2.25",
        "1,00 2,00",
        "version 2.4.1",
        "GET /api/v1/trips/3f1c2a9e-8b7d-4e6f-9a0b-1c2d3e4f5a6b 200"
    ])
    fun ordinaryTextIsKept(input: String) {
        assertEquals(input, PiiRedactor.redact(input))
    }

    @Test
    fun redactionIsStableUnderConcurrentUse() {
        val inputs = leakCases().map { it.get()[0] as String }.toList()
        val expected = inputs.map(PiiRedactor::redact)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val results = (1..8).map { pool.submit(Callable { inputs.map(PiiRedactor::redact) }) }.map { it.get() }
            results.forEach { assertEquals(expected, it) }
        } finally {
            pool.shutdownNow()
        }
    }

    companion object {
    private const val TOKEN = "Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"

    @JvmStatic
    fun leakCases(): Stream<Arguments> = listOf(
        // E-mail: plain, percent-encoded "@" in paths, Unicode and unusual local parts
        "contact jan.kowalski@example.org" to listOf("jan.kowalski@example.org"),
        "GET /u/john%40example.com/trips" to listOf("john%40example.com"),
        "Jan.Kowalski+tag@Example.COM" to listOf("Jan.Kowalski", "Example.COM"),
        "o'brien@example.com" to listOf("o'brien"),
        "michał.kowalski@przykład.pl" to listOf("michał.kowalski"),
        // Bearer tokens
        "Bearer abc.def.ghi" to listOf("abc.def.ghi"),
        "bearer:abc.def" to listOf("abc.def"),
        "Bearer \"abc.def.ghi\"" to listOf("abc.def.ghi"),
        "Bearer abc%2Bdef" to listOf("abc%2Bdef"),
        // Share tokens: prefixes, cases, separators and percent-encoded underscores
        "tvs_snap_$TOKEN" to listOf(TOKEN),
        "/s/tvs%5Fsnap%5F$TOKEN" to listOf(TOKEN),
        "share_$TOKEN" to listOf(TOKEN),
        "snap_$TOKEN" to listOf(TOKEN),
        "TVS_SNAP_$TOKEN" to listOf(TOKEN),
        "key=$TOKEN" to listOf(TOKEN),
        // Decimal pairs: comma, semicolon, ampersand, space, plus, path, encoded forms, labels, degrees
        "50.0755381,14.4378001" to listOf("50.0755381", "14.4378001"),
        "50.0755381 14.4378001" to listOf("50.0755381", "14.4378001"),
        "50.0755381+14.4378001" to listOf("50.0755381", "14.4378001"),
        "/map/50.0755381/14.4378001" to listOf("50.0755381", "14.4378001"),
        "lat=48.8566&lon=2.3522" to listOf("48.8566", "2.3522"),
        "lat: 50.0755381, lon: 14.4378001" to listOf("50.0755381", "14.4378001"),
        "lat 48.8566 lon 2.3522" to listOf("48.8566", "2.3522"),
        "50.0755381 lat, 14.4378001 lon" to listOf("50.0755381", "14.4378001"),
        "48.8566°N, 2.3522°E" to listOf("48.8566", "2.3522"),
        "48.8566°n, 2.3522°e" to listOf("48.8566", "2.3522"),
        "48.85661%2C2.35222" to listOf("48.85661", "2.35222"),
        "48.85661%2c2.35222" to listOf("48.85661", "2.35222"),
        "48.85661%252C2.35222" to listOf("48.85661", "2.35222"),
        "48.85661%2C%202.35222" to listOf("48.85661", "2.35222"),
        "lat%3D50.0755381" to listOf("50.0755381"),
        // Decimal-comma pairs (four or more decimals)
        "50,0755 14,4378" to listOf("50,0755", "14,4378"),
        "50,0755; 14,4378" to listOf("50,0755", "14,4378"),
        "50,0755, 14,4378" to listOf("50,0755", "14,4378"),
        // Individually labelled values, English and Polish
        "latitude=50.0755381" to listOf("50.0755381"),
        "longitude: 14.4378001" to listOf("14.4378001"),
        "szerokość: 50.0755381" to listOf("50.0755381"),
        "Długość 14.4378001" to listOf("14.4378001"),
        "lat%3D50.0755381" to listOf("50.0755381"),
        // A long run collapsed to "_" between a label and its value must not hide the value
        "lat" + " ".repeat(16) + "50.0755381 end" to listOf("50.0755381"),
        "lat=" + "_".repeat(20) + "50.0755381 end" to listOf("50.0755381"),
        "szerokość" + " ".repeat(16) + "50.0755381 end" to listOf("50.0755381"),
        // Short pair separators that the window does not collapse: encoded and raw forms must still match
        "trip 45.1234%2D12.5678 end" to listOf("45.1234", "12.5678"),
        "trip 45.1234-12.5678 end" to listOf("45.1234", "12.5678"),
        "trip 45.1234%3D12.5678 end" to listOf("45.1234", "12.5678"),
        "trip 45.1234%252D12.5678 end" to listOf("45.1234", "12.5678"),
        "trip 45.1234%252612.5678 end" to listOf("45.1234", "12.5678"),
        // A long separator run inside an e-mail local part must not leave the local part or the domain visible
        "mail synthetic" + "_".repeat(20) + "user@example.com end" to listOf("synthetic", "user@example.com"),
        // Booking references: label words, separators, brackets, quotes, Polish labels, no separator
        "booking PNR%2DABC123 end" to listOf("ABC123"),
        "pair 50%252E0612%252C19%252E9372 end" to listOf("0612", "9372"),
        "booking PNR%2541BC123 end" to listOf("BC123"),
        "mail user%2540example%252Ecom end" to listOf("example"),
        "triple a%252540b.com end" to listOf("b.com"),
        "mail jan&u@example.com end" to listOf("jan&u"),
        "split 1.000 50.0612,19.9372 end" to listOf("19.9372"),
        "dot split 50.0612 .19.9372 end" to listOf("19.9372"),
        "comma pair 50,061 19,937 end" to listOf("50,061", "19,937"),
        "labelled lat=50.12 end" to listOf("50.12"),
        "slash local part mail jan/kowalski@example.com end" to listOf("jan/", "kowalski"),
        "reference booking reference K7Q2MX end" to listOf("K7Q2MX"),
        "reservation reference 9KQ2MXPL end" to listOf("9KQ2MXPL"),
        "booking PNR K7Q2M9Z end" to listOf("K7Q2M9Z"),
        "shared label lat/lon: 50.12, 19.93 end" to listOf("50.12", "19.93"),
        "booking reference ABC-DEF12 end" to listOf("ABC-DEF12"),
        "PNR: ABCDEFGHIJKL end" to listOf("ABCDEFGHIJKL"),
        "booking         reference ABCDE12 end" to listOf("ABCDE12"),
        "mail \"john doe\"@example.com end" to listOf("john doe"),
        "PNR%252DABC123 end" to listOf("ABC123"),
        // A PNR after a long separator run (collapsed to "_") is still redacted
        "trip" + " ".repeat(16) + "PNR ABC123 end" to listOf("ABC123"),
        "PNR ABC123" to listOf("ABC123"),
        "PNR booking ABC123" to listOf("ABC123"),
        "PNR locator ABC123" to listOf("ABC123"),
        // Review round: "_" in domains, chained "@", quoted local parts after a letter, camel-case and unlisted labels,
        // and booking tokens of any length
        "contact john@my_corp.example.org now" to listOf("john", "my_corp.example.org"),
        "contact john@corp@example.com now" to listOf("john@corp", "example.com"),
        "ab\"john\"@example.com end" to listOf("john", "example.com"),
        "userLat=50.12 end" to listOf("50.12"),
        "homeLatitude: 50.12 end" to listOf("50.12"),
        "coordinates: 50.12, 19.93 end" to listOf("50.12", "19.93"),
        "PNR ABCDEFGHIJKLMNOP end" to listOf("ABCDEFGHIJKLMNOP"),
        "booking reference " + "A".repeat(40) + " end" to listOf("A".repeat(40)),
        "PNR confirmation: ABC123" to listOf("ABC123"),
        "PNR reference XYZ789" to listOf("XYZ789"),
        "pnr ref ABC123" to listOf("ABC123"),
        "PNR code ABC123" to listOf("ABC123"),
        "PNR kod ABC123" to listOf("ABC123"),
        "PNR numer: ABC123" to listOf("ABC123"),
        "PNR is ABC123" to listOf("ABC123"),
        "PNR [ABC123]" to listOf("ABC123"),
        "PNR:[ABC123]" to listOf("ABC123"),
        "PNR „ABC123”" to listOf("ABC123"),
        "PNR «ABC123»" to listOf("ABC123"),
        "PNR_ABC123" to listOf("ABC123"),
        "PNRABC123" to listOf("ABC123"),
        "PNR.ABC123" to listOf("ABC123"),
        "PNR%3AABC123" to listOf("ABC123"),
        "PNR(ABC123)" to listOf("ABC123"),
        "PNR ‘ABC123’" to listOf("ABC123"),
        "PNR/ABC123" to listOf("ABC123"),
        "PNR,ABC123" to listOf("ABC123"),
        "PNR; ABC123" to listOf("ABC123"),
        "PNR<ABC123>" to listOf("ABC123"),
        "PNR%7CABC123" to listOf("ABC123"),
        "PNR%2CABC123" to listOf("ABC123"),
        "PNR%3BABC123" to listOf("ABC123"),
        "PNR booking ref ABC123" to listOf("ABC123"),
        "PNR record locator ABC123" to listOf("ABC123"),
        "PNR reservation ABC123" to listOf("ABC123"),
        "PNR kod rezerwacji ABC123" to listOf("ABC123"),
        "Bearer%20abc.def.ghi" to listOf("abc.def.ghi"),
        "Bearer%3Aabc" to listOf("abc"),
        "52.2297%7C21.0122" to listOf("52.2297", "21.0122"),
        "52.2297%3B21.0122" to listOf("52.2297", "21.0122"),
        "52,2297/21,0122" to listOf("52,2297", "21,0122"),
        "52,2297+21,0122" to listOf("52,2297", "21,0122"),
        "52,2297%2C21,0122" to listOf("52,2297", "21,0122"),
        "szerokość geograficzna: 52.2297" to listOf("52.2297"),
        "długość geograficzna 21.0122" to listOf("21.0122"),
        "szer. geogr. 52.2297" to listOf("52.2297"),
        "Dł. 21.0122" to listOf("21.0122"),
        "PNR%2FABC123" to listOf("ABC123"),
        "PNR%23ABC123" to listOf("ABC123"),
        "PNR%0AABC123" to listOf("ABC123"),
        "PNR%09ABC123" to listOf("ABC123"),
        "PNR\u00a0ABC123" to listOf("ABC123"),
        "PNR id ABC123" to listOf("ABC123"),
        "PNR value ABC123" to listOf("ABC123"),
        "PNR referencja ABC123" to listOf("ABC123"),
        "PNR nr rez ABC123" to listOf("ABC123"),
        "PNR rez. ABC123" to listOf("ABC123"),
        "52.2297%3A21.0122" to listOf("52.2297", "21.0122"),
        "52.2297%0A21.0122" to listOf("52.2297", "21.0122"),
        "52.2297%252F21.0122" to listOf("52.2297", "21.0122"),
        "52,2297\u00a021,0122" to listOf("52,2297", "21,0122"),
        "52.2297:21.0122" to listOf("52.2297", "21.0122"),
        "52.2297(21.0122" to listOf("52.2297", "21.0122")
    ).map { (input, secrets) -> Arguments.of(input, secrets) }.stream()
}
}
