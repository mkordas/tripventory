package io.tripventory.compose

/** TV-257 keys for the detected CSV export layout, date-only rows and paged review of large batches. */
object UiTextCsvLayouts {
    const val LAYOUT_DETECTED = "csv.layout_detected"
    const val LAYOUT_NATIVE = "csv.layout.native"
    const val LAYOUT_MYFLIGHTRADAR24 = "csv.layout.myflightradar24"
    const val LAYOUT_OPENFLIGHTS = "csv.layout.openflights"
    const val DATE_ONLY_ROW = "csv.date_only_row"
    const val DATE_ONLY_COUNT = "csv.date_only_count"
    const val TIMES_NOT_USED = "csv.times_not_used"
    const val INVALID_DATE = "csv.invalid_date"
    const val INVALID_FLIGHT_NUMBER = "csv.invalid_flight_number"
    const val FUTURE_DATE_ONLY = "csv.future_date_only"
    const val ORIGIN_NOT_VALID_ON_DATE = "csv.origin_not_valid_on_date"
    const val DESTINATION_NOT_VALID_ON_DATE = "csv.destination_not_valid_on_date"
    const val PAGE_RANGE = "csv.page_range"
    const val PAGE_PREVIOUS = "csv.page_previous"
    const val PAGE_NEXT = "csv.page_next"
}
