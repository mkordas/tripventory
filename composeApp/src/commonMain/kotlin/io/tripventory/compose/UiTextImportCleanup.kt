package io.tripventory.compose

/** TV-040 keys for removing broken rows/flights and for duplicate-import feedback (kept apart from `UiText`, `UiTextAviation` and `UiTextWorld` so each stays under its size budget). */
object UiTextImportCleanup {
    const val REMOVE_FROM_IMPORT = "csv.remove_from_import"
    const val REUSED_PREVIEW = "csv.reused_preview"
    const val ALL_ALREADY_IMPORTED = "csv.all_already_imported"
    const val IMPLAUSIBLE_DURATION = "csv.implausible_duration"
    const val REMOVE_FLIGHT = "quality_inbox.remove_flight"
    const val REMOVED_NOTICE = "quality_inbox.removed_notice"
}
