package io.tripventory.shared.domain

/**
 * What kind of entity a catalogue country is, for the label on its popup. Derived from the category codes the backend reports.
 * These are travel-log definitions, not statements about sovereignty or recognition. Listed in the order they are shown.
 */
enum class CountryStatus {
    UN_MEMBER,
    UN_OBSERVER,
    DE_FACTO,
    UK_CONSTITUENT,
    CROWN_DEPENDENCY,
    ASSOCIATED_STATE,
    SPECIAL_ADMIN_REGION,
    DEPENDENT,
    DISPUTED,
    SPECIAL_AREA;

    companion object {
        /** The statuses that apply to [categoryCodes], in display order; empty when none is known (for example an old cache). */
        fun of(categoryCodes: Collection<String>): List<CountryStatus> {
            val found = mutableSetOf<CountryStatus>()
            categoryCodes.forEach { code ->
                when {
                    code == "UN_MEMBER_STATE" -> found += UN_MEMBER
                    code == "UN_OBSERVER_STATE" -> found += UN_OBSERVER
                    code.startsWith("DE_FACTO") -> found += DE_FACTO
                    code == "UK_CONSTITUENT_COUNTRY" -> found += UK_CONSTITUENT
                    code == "CROWN_DEPENDENCY" -> found += CROWN_DEPENDENCY
                    code == "ASSOCIATED_STATE" -> found += ASSOCIATED_STATE
                    code == "SPECIAL_ADMINISTRATIVE_REGION" -> found += SPECIAL_ADMIN_REGION
                    code == "DEPENDENT_TERRITORY" -> found += DEPENDENT
                    code == "DISPUTED_AREA" -> found += DISPUTED
                    code == "SPECIAL_AREA" -> found += SPECIAL_AREA
                }
            }
            return entries.filter { it in found }
        }
    }
}
