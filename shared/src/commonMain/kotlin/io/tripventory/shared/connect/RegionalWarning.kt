package io.tripventory.shared.connect

/** A prompt to verify the serving network. It never rewrites the tariff for the whole destination. */
enum class RegionalWarning(val label: String, val source: String, val reviewed: String, val publisher: String) {
    COMO("como", "https://www.play.pl/roaming/szwajcaria", "2027-01-01", "Play"),
    AEGEAN("greece", "https://www.play.pl/roaming/grecja", "2027-01-01", "Play"),
    CYPRUS("cyprus", "https://www.play.pl/roaming/cypr", "2027-01-01", "Play"),
    SAINT_MARTIN("martin", OCT_SOURCE, CHECKED, "European Commission");

    companion object {
        fun forDestination(key: String) = when (key) {
            "ITA" -> COMO
            "GRC" -> AEGEAN
            "CYP", "NORTHERN_CYPRUS" -> CYPRUS
            "SXM", "MAF" -> SAINT_MARTIN
            else -> null
        }
    }
}
