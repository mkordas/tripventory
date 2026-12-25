package io.tripventory.compose.countryprofile

/** Only render a validity reference that is explicitly established by the entry source. */
internal fun entryValidityTextKey(event: String?): String = when (event) {
    "at entry", "from entry" -> "cp.guide.validity.entry"
    "from planned entry" -> "cp.guide.validity.planned_entry"
    "from departure", "from exit" -> "cp.guide.validity.departure"
    "after planned departure", "from planned departure" -> "cp.guide.validity.planned_departure"
    "after intended stay" -> "cp.guide.validity.after_stay"
    "from e-visa application" -> "cp.guide.validity.evisa_application"
    "before visa application" -> "cp.guide.validity.before_application"
    "after expiry of entry permit" -> "cp.guide.validity.permit_expiry"
    else -> "cp.guide.validity"
}

internal fun entryValidityMonthKey(months: Int): String =
    if (months == 1) "cp.guide.validity.month.one" else "cp.guide.validity.month.many"
