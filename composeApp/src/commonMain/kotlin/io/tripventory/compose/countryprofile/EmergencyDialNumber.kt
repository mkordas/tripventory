package io.tripventory.compose.countryprofile

private val emergencyDialFormat = Regex("[0-9]+(?: [0-9]+)*")

/** Normalize one source-verified phone number; short emergency codes must be ungrouped. */
internal fun dialableEmergencyNumber(number: String): String? {
    if (!emergencyDialFormat.matches(number)) return null
    val digits = number.replace(" ", "")
    if (digits.length > 15 || (' ' in number && digits.length < 7)) return null
    return digits
}
