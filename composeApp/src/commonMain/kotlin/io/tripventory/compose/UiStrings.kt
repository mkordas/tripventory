package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.shared.resources.Utf8Properties

/** UI languages shipped with the app. Names are intentionally shown in their native language. */
data class UiLanguage(
    val code: String,
    val tag: String,
    val nativeName: String,
    val isRtl: Boolean = false
)

object UiLanguages {
    val supported: List<UiLanguage> = listOf(
        UiLanguage("en", "en", "English"),
        UiLanguage("pl", "pl", "Polski"),
        UiLanguage("de", "de", "Deutsch"),
        UiLanguage("es", "es", "Español"),
        UiLanguage("fr", "fr", "Français"),
        UiLanguage("it", "it", "Italiano"),
        UiLanguage("pt", "pt", "Português")
    )

    fun fromTag(tag: String): UiLanguage {
        val normalized = tag.trim().replace('_', '-').lowercase()
        val language = normalized.substringBefore('-')
        return supported.firstOrNull { it.code == language } ?: supported.first()
    }

    fun fromCode(code: String, systemTag: String): UiLanguage =
        if (code == SYSTEM) fromTag(systemTag) else supported.firstOrNull { it.code == code } ?: fromTag(systemTag)

    /** Keeps regional tags for supported languages and avoids mismatched OS languages on fallback. */
    fun supportedTagOrEnglish(tag: String): String {
        val normalized = tag.trim().replace('_', '-')
        val languageCode = normalized.substringBefore('-').lowercase()
        return if (supported.any { it.code == languageCode }) normalized else supported.first().tag
    }

    const val SYSTEM = "system"
}

object UiText {
    const val APP_TAGLINE = "app.tagline"
    const val APP_DESCRIPTION = "app.description"
    const val AUTH_SIGN_IN = "auth.sign_in"
    const val AUTH_DESCRIPTION = "auth.description"
    const val AUTH_CONTINUE_GOOGLE = "auth.continue_google"
    const val AUTH_WEB_TITLE = "auth.web_title"
    const val AUTH_CANCEL = "auth.cancel"
    const val AUTH_FAILED = "auth.failed"
    const val AUTH_SIGN_OUT = "auth.sign_out"
    const val AUTH_GOOGLE_ACCOUNT = "auth.google_account"
    const val AUTH_RESTORING = "auth.restoring"
    const val AUTH_SESSION_EXPIRED = "auth.session_expired"
    const val TRAVEL_LOG = "app.travel_log"
    const val FLIGHT_COUNT = "app.flight_count"
    const val FLIGHT_ADDED = "flight.added"
    const val PLANNED_HINT = "app.planned_hint"
    const val OFFLINE_QUEUED = "offline.queued"
    const val SYNC_NOW = "offline.sync_now"
    const val OFFLINE_CONFLICT = "offline.conflict"
    const val CONFLICT_REVIEW = "offline.conflict_review"
    const val DISCARD_QUEUED = "offline.discard"
    const val SYNC_CONFLICTS = "offline.sync_conflicts"
    const val SYNC_APPLIED = "offline.sync_applied"
    const val SYNC_REMAINING = "offline.sync_remaining"
    const val SYNC_DONE = "offline.sync_done"
    const val FLIGHT_ADD = "flight.add"
    const val FLIGHT_HELP = "flight.help"
    const val ORIGIN_AIRPORT = "flight.origin"
    const val DESTINATION_AIRPORT = "flight.destination"
    const val AIRPORT_SEARCH = "flight.airport_search"
    const val DEPARTURE_DATE = "flight.departure_date"
    const val DATE_ISO = "date.iso"
    const val SEARCH_FLIGHTS = "flight.search"
    const val NO_FLIGHTS = "flight.empty"
    const val MATCHING_FLIGHTS = "flight.matches"
    const val MY_FLIGHTS = "flight.mine"
    const val SHARED_UI_NOTE = "app.shared_ui_note"
    const val GEO_CREDIT = "app.geo_credit"
    const val DEMO_DATA = "flight.demo_data"
    const val NOT_REAL_SCHEDULE = "flight.not_real_schedule"
    const val ADDING = "common.adding"
    const val ADD_FLIGHT_TO_LOG = "flight.add_to_log"
    const val ACTUAL_DETAILS_OPEN = "flight.actual_details_open"
    const val ACTUAL_DETAILS_CLOSE = "flight.actual_details_close"
    const val FLIGHT_DETAIL_SCHEDULED = "flight.detail_scheduled"
    const val FLIGHT_DETAIL_ACTUAL = "flight.detail_actual"
    const val FLIGHT_DETAIL_NOT_RECORDED = "flight.detail_not_recorded"
    const val FLIGHT_DETAIL_DEPARTURE = "flight.detail_departure"
    const val FLIGHT_DETAIL_ARRIVAL = "flight.detail_arrival"
    const val FLIGHT_DETAIL_AIRCRAFT = "flight.detail_aircraft"
    const val FLIGHT_DETAIL_DESTINATION = "flight.detail_destination"
    const val FLIGHT_DETAIL_SOURCE = "flight.detail_source"
    const val FLIGHT_SOURCE_PROVIDER = "flight.source_provider"
    const val FLIGHT_SOURCE_CSV_IMPORT = "flight.source_csv_import"
    const val FLIGHT_SOURCE_MANUAL_USER = "flight.source_manual_user"
    const val FLIGHT_DETAIL_CORRECTED_AT = "flight.detail_corrected_at"
    const val ACTUAL_DEPARTURE = "flight.actual_departure"
    const val LOCAL_DEPARTURE_FORMAT = "flight.local_departure_format"
    const val UTC_OFFSET = "flight.utc_offset"
    const val ACTUAL_ARRIVAL = "flight.actual_arrival"
    const val LOCAL_ARRIVAL_FORMAT = "flight.local_arrival_format"
    const val AIRCRAFT_OPTIONAL = "flight.aircraft_optional"
    const val DIVERTED_IATA = "flight.diverted_iata"
    const val SAVE_COMPLETED = "flight.save_completed"
    const val SAVE_DIVERTED = "flight.save_diverted"
    const val MARK_CANCELLED = "flight.mark_cancelled"
    const val DISMISS = "common.dismiss"
    const val GENERIC_ERROR = "error.generic"
    const val SELECT_ORIGIN = "error.select_origin"
    const val SELECT_DESTINATION = "error.select_destination"
    const val CHECK_SEARCH = "error.check_search"
    const val FLIGHT_CORRECTION_SAVED = "message.flight_correction_saved"
    const val FLIGHT_CORRECTION_QUEUED = "message.flight_correction_queued"
    const val FLIGHT_CANCELLED = "message.flight_cancelled"
    const val FLIGHT_CANCELLATION_QUEUED = "message.flight_cancellation_queued"
    const val ROAD_TITLE = "road.title"
    const val ROAD_DESCRIPTION = "road.description"
    const val TRAVEL_MODE = "road.travel_mode"
    const val RECORD_CURRENT = "road.record_current"
    const val RECORDING_MODE = "road.recording_mode"
    const val RECORD_GPS = "road.record_gps"
    const val GPS_MOBILE_ONLY = "road.gps_mobile_only"
    const val WEB_PAST_ONLY = "road.web_past_only"
    const val RECORDING_ACTIVE = "road.recording_active"
    const val RESUME_GPS = "road.resume_gps"
    const val STOP_SAVE = "road.stop_save"
    const val TRAVEL_STATS = "road.travel_stats"
    const val COUNTRY_DISTANCE = "road.country_distance"
    const val CITY_TRIPS = "road.city_trips"
    const val DISTANCE_NOTE = "road.distance_note"
    const val ADD_PAST_TRIP = "road.add_past_trip"
    const val TRIP_NAME = "road.trip_name"
    const val FROM_DATE = "road.from_date"
    const val TO_DATE = "road.to_date"
    const val CITY_SEARCH = "road.city_search"
    const val CITY_ORDER_HELP = "road.city_order_help"
    const val ADD_CITY = "road.add_city"
    const val STOP_ORDER = "road.stop_order"
    const val REMOVE = "common.remove"
    const val SAVE_PAST_TRIP = "road.save_past_trip"
    const val MY_TRIPS = "road.my_trips"
    const val COUNTRIES = "road.countries"
    const val DELETE_TRIP = "road.delete_trip"
    const val GPS_SAMPLE_QUEUED = "road.gps_sample_queued"
    const val GPS_CONFLICT = "road.gps_conflict"
    const val GPS_QUEUE_WAITING = "road.gps_queue_waiting"
    const val GPS_TRACK_SAVED = "road.gps_track_saved"
    const val GPS_UNAVAILABLE_WEB = "road.gps_unavailable_web"
    const val RECORDING_STARTED = "road.recording_started"
    const val LOAD_TRIPS_FAILED = "road.load_trips_failed"
    const val CITY_SEARCH_FAILED = "road.city_search_failed"
    const val GPS_SYNC_FAILED = "road.gps_sync_failed"
    const val GPS_STORE_FAILED = "road.gps_store_failed"
    const val START_RECORDING_FAILED = "road.start_recording_failed"
    const val STOP_RECORDING_FAILED = "road.stop_recording_failed"
    const val SAVE_TRIP_FAILED = "road.save_trip_failed"
    const val DELETE_TRIP_FAILED = "road.delete_trip_failed"
    const val TRIP_SAVED = "road.trip_saved"
    const val IMPORT_FLIGHTS = "data.import_flights"
    const val CSV_INTRO = "data.csv_intro"
    const val CSV_REQUIRED = "data.csv_required"
    const val CSV_CONTENT = "data.csv_content"
    const val BATCH = "data.batch"
    const val ROW = "data.row"
    const val NO_FLIGHT_NUMBER = "data.no_flight_number"
    const val KEEP_ROW = "data.keep_row"
    const val SKIP_ROW = "data.skip_row"
    const val IMPORT_REVIEWED = "data.import_reviewed"
    const val PREVIEW_CSV = "data.preview_csv"
    const val PREVIEW_CREATED = "data.preview_created"
    const val PREVIEW_FAILED = "data.preview_failed"
    const val IMPORT_COMMITTED = "data.import_committed"
    const val IMPORT_FAILED = "data.import_failed"
    const val VISIT_HISTORY = "data.visit_history"
    const val VISIT_INTRO = "data.visit_intro"
    const val SEARCH_PLACE = "data.search_place"
    const val SELECTED = "data.selected"
    const val DATE_PRECISION = "data.date_precision"
    const val EXACT_DAY = "data.exact_day"
    const val DATE_RANGE = "data.date_range"
    const val MONTH = "data.month"
    const val YEAR = "data.year"
    const val UNKNOWN_DATE = "data.unknown_date"
    const val COUNTRY_VISIT_YEAR = "country.visit_year"
    const val COUNTRY_VISIT_MONTH = "country.visit_month"
    const val COUNTRY_VISIT_DAY = "country.visit_day"
    const val COUNTRY_VISIT_DATE_HINT = "country.visit_date_hint"
    const val COUNTRY_VISIT_DATE_INVALID = "country.visit_date_invalid"
    const val COUNTRY_SUGGEST_AUTO_TITLE = "country.suggest_auto_title"
    const val COUNTRY_SUGGEST_AUTO_BODY = "country.suggest_auto_body"
    const val COUNTRY_SUGGEST_RECORD_TRIP = "country.suggest_record_trip"
    const val COUNTRY_SUGGEST_IMPORT_FLIGHTS = "country.suggest_import_flights"
    const val COUNTRY_MAP_ZOOM_IN = "country.map_zoom_in"
    const val COUNTRY_MAP_ZOOM_OUT = "country.map_zoom_out"
    const val COUNTRY_MAP_ZOOM_RESET = "country.map_zoom_reset"
    const val COUNTRY_MAP_LEGEND_VISITED = "country.map_legend_visited"
    const val COUNTRY_MAP_LEGEND_SELECTED = "country.map_legend_selected"
    const val COUNTRY_MAP_LEGEND_UNVISITED = "country.map_legend_unvisited"
    const val COUNTRY_OFFLINE_SYNC_NEEDED = "country.offline_sync_needed"
    const val COUNTRY_INTEGRAL_OVERSEAS_RULE = "country.integral_overseas_rule"
    const val COUNTRY_INTEGRAL_OVERSEAS_RULE_DESC = "country.integral_overseas_rule_desc"
    const val COUNTRY_NOT_COUNTED_NOTE = "country.not_counted_note"
    const val START_DATE = "data.start_date"
    const val END_DATE = "data.end_date"
    const val STAY_GROUP_ID = "data.stay_group_id"
    const val STAY_GROUP_HELP = "data.stay_group_help"
    const val NEW_STAY_GROUP = "data.new_stay_group"
    const val SAVE_VISIT = "data.save_visit"
    const val SAVING = "common.saving"
    const val SETTINGS_TITLE = "settings.title"
    const val ADVANCED_OPTIONS = "data.advanced"
    const val COMMON_OK = "common.ok"
    const val COMMON_CANCEL = "common.cancel"
    const val EDIT = "common.edit"
    const val ROAD_DATES_OPTIONAL = "road.dates_optional"
    const val ROAD_DATE_FROM = "road.date_from"
    const val ROAD_DATE_TO = "road.date_to"
    const val ROAD_UNDATED = "road.undated"
    const val ROAD_SHARE = "road.share"
    const val ROAD_SHARE_TITLE = "road.share_title"
    const val ROAD_COPIED = "road.copied"
    const val ROAD_FIRST_TIME = "road.first_trip"
    const val ROAD_HL_LONGEST = "road.hl_longest"
    const val ROAD_HL_MODE = "road.hl_mode"
    const val ROAD_HL_MODE_VALUE = "road.hl_mode_value"
    const val ROAD_HL_YEAR = "road.hl_year"
    const val ROAD_HL_YEAR_VALUE = "road.hl_year_value"
    const val ROAD_MAP_NOTE = "road.map_note"
    const val ROAD_MAP_GPS = "road.map_gps"
    const val ROAD_NOT_FOUND = "road.detail_not_found"
    const val ROAD_PLACES = "road.detail_places"
    const val ROAD_DONE = "road.done"
    const val TRIP_NAME_OPTIONAL = "road.trip_name_optional"
    const val UNDO = "road.undo"
    const val TRIP_DELETED = "road.trip_deleted"
    const val PILL_RECORDING = "road.pill_recording"
    const val VISITS_COUNT = "data.visits_count"
    const val COLLECTIONS = "data.collections"
    const val COLLECTIONS_INTRO = "data.collections_intro"
    const val NEW_COLLECTION = "data.new_collection"
    const val CREATE = "common.create"
    const val COLLECTION_CREATED = "data.collection_created"
    const val ADD_PLACE = "data.add_place"
    const val MOVE_STOP_UP = "accessibility.move_stop_up"
    const val MOVE_STOP_DOWN = "accessibility.move_stop_down"
    const val VISITED = "accessibility.visited"
    const val NOT_VISITED = "accessibility.not_visited"
    const val PLACE_ADDED = "data.place_added"
    const val COLLECTION_PROGRESS = "data.collection_progress"
    const val VISIT_SAVED = "data.visit_saved"
    const val VISIT_SAVED_PARENT = "data.visit_saved_parent"
    const val VISIT_SAVED_OFFLINE = "data.visit_saved_offline"
    const val VISIT_OFFLINE_FAILED = "data.visit_offline_failed"
    const val LOAD_VISITS_FAILED = "data.load_visits_failed"
    const val LOAD_COLLECTIONS_FAILED = "data.load_collections_failed"
    const val LOAD_MEMBERS_FAILED = "data.load_members_failed"
    const val CREATE_COLLECTION_FAILED = "data.create_collection_failed"
    const val ADD_MEMBER_FAILED = "data.add_member_failed"
    const val REMOVE_MEMBER_FAILED = "data.remove_member_failed"
    const val CSV_MISSING_FLIGHT = "csv.missing_flight"
    const val CSV_INVALID_ORIGIN = "csv.invalid_origin"
    const val CSV_INVALID_DESTINATION = "csv.invalid_destination"
    const val CSV_UNKNOWN_ORIGIN = "csv.unknown_origin"
    const val CSV_UNKNOWN_DESTINATION = "csv.unknown_destination"
    const val CSV_INVALID_ROUTE_TIME = "csv.invalid_route_time"
    const val CSV_INVALID_DEPARTURE = "csv.invalid_departure"
    const val CSV_INVALID_ARRIVAL = "csv.invalid_arrival"
    const val CSV_DUPLICATE = "csv.duplicate"
    const val CSV_ALREADY_IMPORTED = "csv.already_imported"
    const val CSV_AMBIGUOUS = "csv.ambiguous"
    const val CSV_OVERLAP = "csv.overlap"
    const val LANGUAGE = "language.label"
    const val LANGUAGE_SYSTEM = "language.system"
    const val MODE_CAR = "mode.car"
    const val MODE_MOTORCYCLE = "mode.motorcycle"
    const val MODE_CAMPER = "mode.camper"
    const val MODE_TRAIN = "mode.train"
    const val MODE_BUS = "mode.bus"
    const val MODE_FERRY = "mode.ferry"
    const val MODE_BICYCLE = "mode.bicycle"
    const val MODE_WALKING = "mode.walking"
    const val MODE_HIKING = "mode.hiking"
    const val MODE_OTHER = "mode.other"
    const val STATUS_PLANNED = "status.planned"
    const val STATUS_CONFIRMED = "status.confirmed"
    const val STATUS_COMPLETED = "status.completed"
    const val STATUS_CANCELLED = "status.cancelled"
    const val STATUS_DIVERTED = "status.diverted"
    const val STATUS_UNCONFIRMED = "status.unconfirmed"
    const val WORKING = "common.working"
    const val ROAD_GPS_INFO = "road.gps_info"
    const val CSV_STATUS_REVIEW = "csv.status_review"
    const val CSV_STATUS_READY = "csv.status_ready"
    const val CSV_STATUS_COMMITTED = "csv.status_committed"
    const val VISIT_SOURCE_MANUAL = "visit.source_manual"
    const val VISIT_SOURCE_DERIVED = "visit.source_derived"
    const val ENTITY_CITY = "entity.city"
    const val ENTITY_ATTRACTION = "entity.attraction"
    const val ENTITY_PLACE = "entity.place"
    const val ENTITY_COUNTRY = "entity.country"
    const val KEEP_ROW_FAILED = "data.keep_row_failed"
    const val SKIP_ROW_FAILED = "data.skip_row_failed"
    const val DISTANCE_STRAIGHT = "road.distance_straight"
    const val DISTANCE_GPS = "road.distance_gps"
    const val DISTANCE_UNAVAILABLE = "road.distance_unavailable"
    const val GPS_POINTS_SAVED = "road.gps_points_saved"
    const val GPS_PRECISE_REQUIRED = "road.gps_precise_required"
    const val ANDROID_GPS_BACKGROUND_DENIED = "road.android_gps_background_denied"
    const val IOS_LOCATION_ALWAYS_DENIED = "road.ios_location_always_denied"
    const val IOS_LOCATION_ALWAYS_REQUIRED = "road.ios_location_always_required"
    const val GPS_DISABLED = "road.gps_disabled"
    const val GPS_PERMISSION_REVOKED = "road.gps_permission_revoked"
    const val GPS_PROVIDER_UNAVAILABLE = "road.gps_provider_unavailable"
    const val GPS_NATIVE_ERROR = "road.gps_native_error"
    const val GPS_NOTIFICATION_CHANNEL = "road.gps_notification_channel"
    const val GPS_NOTIFICATION_TITLE = "road.gps_notification_title"
    const val GPS_NOTIFICATION_TEXT = "road.gps_notification_text"
    const val COUNTRY_FLAG = "country.flag"
    const val COUNTRY_LOG = "country.title"
    const val COUNTRY_INTRO = "country.intro"
    const val COUNTRY_TOTAL = "country.total"
    const val COUNTRY_DEFINITIONS = "country.definitions"
    const val COUNTRY_MAP = "country.map"
    const val COUNTRY_LIST = "country.list"
    const val COUNTRY_SEARCH = "country.search"
    const val COUNTRY_MAP_HELP = "country.map_help"
    const val COUNTRY_SEARCH_EMPTY = "country.search_empty"
    const val COUNTRY_VISIT_FROM = "country.visit_from"
    const val COUNTRY_VISIT_TO = "country.visit_to"
    const val COUNTRY_MARK_VISITED = "country.mark_visited"
    const val COUNTRY_ADD_ANOTHER = "country.add_another"
    const val COUNTRY_SAVED = "country.saved"
    const val COUNTRY_SAVE_FAILED = "country.save_failed"
    const val COUNTRY_LOAD_FAILED = "country.load_failed"
    const val COUNTRY_PREFERENCES_FAILED = "country.preferences_failed"
    const val COUNTRY_ALREADY_VISITED = "country.already_visited"
    const val COUNTRY_CATEGORY_UN_MEMBER = "country.category.un_member"
    const val COUNTRY_CATEGORY_UN_MEMBER_DESC = "country.category.un_member_desc"
    const val COUNTRY_CATEGORY_UN_OBSERVER = "country.category.un_observer"
    const val COUNTRY_CATEGORY_UN_OBSERVER_DESC = "country.category.un_observer_desc"
    const val COUNTRY_CATEGORY_SOVEREIGN = "country.category.sovereign"
    const val COUNTRY_CATEGORY_SOVEREIGN_DESC = "country.category.sovereign_desc"
    const val COUNTRY_CATEGORY_ISO = "country.category.iso"
    const val COUNTRY_CATEGORY_ISO_DESC = "country.category.iso_desc"
    const val COUNTRY_CATEGORY_DEPENDENT = "country.category.dependent"
    const val COUNTRY_CATEGORY_DEPENDENT_DESC = "country.category.dependent_desc"
    const val COUNTRY_CATEGORY_DE_FACTO = "country.category.de_facto"
    const val COUNTRY_CATEGORY_DE_FACTO_DESC = "country.category.de_facto_desc"
    const val COUNTRY_CATEGORY_DISPUTED = "country.category.disputed"
    const val COUNTRY_CATEGORY_DISPUTED_DESC = "country.category.disputed_desc"
    const val COUNTRY_CATEGORY_SPECIAL = "country.category.special"
    const val COUNTRY_CATEGORY_SPECIAL_DESC = "country.category.special_desc"
    const val COUNTRY_CATEGORY_CROWN_DEPENDENCY = "country.category.crown_dependency"
    const val COUNTRY_CATEGORY_CROWN_DEPENDENCY_DESC = "country.category.crown_dependency_desc"
    const val COUNTRY_CATEGORY_ASSOCIATED_STATE = "country.category.associated_state"
    const val COUNTRY_CATEGORY_ASSOCIATED_STATE_DESC = "country.category.associated_state_desc"
    const val COUNTRY_CATEGORY_SPECIAL_ADMIN = "country.category.special_admin"
    const val COUNTRY_CATEGORY_SPECIAL_ADMIN_DESC = "country.category.special_admin_desc"
    const val COUNTRY_CATEGORY_UK_CONSTITUENT = "country.category.uk_constituent"
    const val COUNTRY_CATEGORY_UK_CONSTITUENT_DESC = "country.category.uk_constituent_desc"
    const val COUNTRY_CATEGORY_ISO_EXPANDED = "country.category.iso_expanded"
    const val COUNTRY_CATEGORY_ISO_EXPANDED_DESC = "country.category.iso_expanded_desc"
    const val COUNTRY_ISO_EXPANDED_OPEN = "country.iso_expanded_open"
    const val COUNTRY_ISO_EXPANDED_CLOSE = "country.iso_expanded_close"
    const val COUNTRY_SETTINGS = "country.settings"
    const val COUNTRY_SETTINGS_HELP = "country.settings_help"
    const val COUNTRY_WESTERN_SAHARA_CITY_RULE = "country.western_sahara_city_rule"
    const val COUNTRY_WESTERN_SAHARA_CITY_RULE_DESC = "country.western_sahara_city_rule_desc"
    const val COUNTRY_CLOSE = "country.close"
    const val FLIGHT_STATS_TITLE = "flight.stats.title"
    const val FLIGHT_STATS_CURRENT_YEAR = "flight.stats.current_year"
    const val FLIGHT_STATS_ALL_TIME = "flight.stats.all_time"
    const val FLIGHT_STATS_KM_VALUE = "flight.stats.km_value"
    const val FLIGHT_STATS_COMPLETED_SUMMARY = "flight.stats.completed_summary"
    const val FLIGHT_STATS_DIVERTED_NOTE = "flight.stats.diverted_note"
    const val FLIGHT_STATS_PLANNED_LINE = "flight.stats.planned_line"
    const val FLIGHT_STATS_UNCONFIRMED_LINE = "flight.stats.unconfirmed_line"
    const val FLIGHT_STATS_CANCELLED_LINE = "flight.stats.cancelled_line"
    const val FLIGHT_STATS_EMPTY = "flight.stats.empty"
    const val FLIGHT_STATS_LOADING = "flight.stats.loading"
    const val FLIGHT_STATS_ERROR = "flight.stats.error"
    const val FLIGHT_STATS_REFRESH_ERROR = "flight.stats.refresh_error"
    const val FLIGHT_STATS_RETRY = "flight.stats.retry"
    const val FLIGHT_STATS_PARTIAL_NOTE = "flight.stats.partial_note"
    const val FLIGHT_STATS_METHODOLOGY_TOGGLE = "flight.stats.methodology_toggle"
    const val FLIGHT_STATS_METHODOLOGY_DETAIL = "flight.stats.methodology_detail"
    const val FLIGHT_TIMELINE_TITLE = "flight.timeline.title"
    const val FLIGHT_TIMELINE_SUBTITLE = "flight.timeline.subtitle"
    const val FLIGHT_TIMELINE_FILTER_YEAR = "flight.timeline.filter.year"
    const val FLIGHT_TIMELINE_FILTER_AIRLINE = "flight.timeline.filter.airline"
    const val FLIGHT_TIMELINE_FILTER_AIRPORT = "flight.timeline.filter.airport"
    const val FLIGHT_TIMELINE_FILTER_STATUS = "flight.timeline.filter.status"
    const val FLIGHT_FILTER_SEARCH = "flight.filter.search"
    const val FLIGHT_FILTER_FROM = "flight.filter.from"
    const val FLIGHT_FILTER_TO = "flight.filter.to"
    const val FLIGHT_FILTER_COUNTRY = "flight.filter.country"
    const val FLIGHT_FILTER_AIRCRAFT = "flight.filter.aircraft"
    const val FLIGHT_TIMELINE_FILTER_ALL = "flight.timeline.filter.all"
    const val FLIGHT_TIMELINE_CLEAR_FILTERS = "flight.timeline.filter.clear"
    const val FLIGHT_TIMELINE_EMPTY = "flight.timeline.empty"
    const val FLIGHT_TIMELINE_EMPTY_FILTERED = "flight.timeline.empty_filtered"
    const val FLIGHT_TIMELINE_LOAD_MORE = "flight.timeline.load_more"
    const val FLIGHT_TIMELINE_COUNT_SUMMARY = "flight.timeline.count_summary"
    const val FLIGHT_TIMELINE_PROVENANCE_SCHEDULE = "flight.timeline.provenance.schedule"
    const val FLIGHT_TIMELINE_PROVENANCE_ACTUAL = "flight.timeline.provenance.actual"
    const val FLIGHT_TIMELINE_DIVERTED_TO = "flight.timeline.diverted_to"
    const val FLIGHT_TIMELINE_ACTUAL_LABEL = "flight.timeline.actual_label"
    const val FLIGHT_TIMELINE_SCHEDULED_LABEL = "flight.timeline.scheduled_label"
    const val FLIGHT_TIMELINE_ERROR = "flight.timeline.error"
    const val DASHBOARD_FOOTPRINT_TITLE = "dashboard.footprint.title"
    const val DASHBOARD_VISITED_COUNTRIES = "dashboard.footprint.visited_countries"
    const val DASHBOARD_VISITED_PLACES = "dashboard.footprint.visited_places"
    const val DASHBOARD_OPEN_PLACES = "dashboard.footprint.open_places"
    const val DASHBOARD_OPEN_FLIGHTS = "dashboard.footprint.open_flights"
    const val DASHBOARD_LOADING = "dashboard.state.loading"
    const val DASHBOARD_ERROR = "dashboard.state.error"
    const val DASHBOARD_REFRESH_ERROR = "dashboard.state.refresh_error"
    const val DASHBOARD_RETRY = "dashboard.state.retry"
    const val DASHBOARD_EMPTY_TITLE = "dashboard.empty.title"
    const val DASHBOARD_EMPTY_BODY = "dashboard.empty.body"
    const val DASHBOARD_PARTIAL_BANNER = "dashboard.partial.banner"
    const val DASHBOARD_TRANSPORT_TITLE = "dashboard.transport.title"
    const val DASHBOARD_TRANSPORT_SECONDARY_BADGE = "dashboard.transport.secondary_badge"
    const val DASHBOARD_TRANSPORT_OPTIONAL_INVITATION = "dashboard.transport.optional_invitation"
    const val DASHBOARD_TRANSPORT_RECORDED_SUMMARY = "dashboard.transport.recorded_summary"
    const val DASHBOARD_TRANSPORT_ACTIVE_RECORDINGS = "dashboard.transport.active_recordings"
    const val DASHBOARD_TRANSPORT_GPS_DISTANCE = "dashboard.transport.gps_distance"
    const val DASHBOARD_TRANSPORT_SEPARATE_NOTE = "dashboard.transport.separate_note"
    const val DASHBOARD_TRANSPORT_OPEN = "dashboard.transport.open"
    const val RECAP_TITLE = "recap.title"
    const val RECAP_PREV_YEAR = "recap.prev_year"
    const val RECAP_NEXT_YEAR = "recap.next_year"
    const val RECAP_CURRENT_YEAR_BTN = "recap.current_year_btn"
    const val RECAP_SUMMARY_LINE = "recap.summary_line"
    const val RECAP_PLANNED_NOTE = "recap.planned_note"
    const val RECAP_PARTIAL_CAVEAT = "recap.partial_caveat"
    const val RECAP_EMPTY_YEAR = "recap.empty_year"
    const val MONTHLY_CHART_TITLE = "monthly.chart.title"
    const val MONTHLY_CHART_A11Y_SUMMARY = "monthly.chart.a11y_summary"
    const val MONTHLY_CHART_MONTH_A11Y = "monthly.chart.month_a11y"
    const val MONTH_SHORT_1 = "month.short.1"
    const val MONTH_SHORT_2 = "month.short.2"
    const val MONTH_SHORT_3 = "month.short.3"
    const val MONTH_SHORT_4 = "month.short.4"
    const val MONTH_SHORT_5 = "month.short.5"
    const val MONTH_SHORT_6 = "month.short.6"
    const val MONTH_SHORT_7 = "month.short.7"
    const val MONTH_SHORT_8 = "month.short.8"
    const val MONTH_SHORT_9 = "month.short.9"
    const val MONTH_SHORT_10 = "month.short.10"
    const val MONTH_SHORT_11 = "month.short.11"
    const val MONTH_SHORT_12 = "month.short.12"
    const val NAV_OVERVIEW = "nav.overview"
    const val NAV_FLIGHTS = "nav.flights"
    const val NAV_ROAD_TRIPS = "nav.road_trips"
    const val NAV_PLACES = "nav.places"
    const val AIRPORT_INTELLIGENCE = "airport.intelligence"
    const val AIRPORT_INTELLIGENCE_INTRO = "airport.intelligence_intro"
    const val AIRPORT_QUERY = "airport.query"
    const val AIRPORT_PROFILE = "airport.profile"
    const val AIRPORT_MAP = "airport.map"
    const val AIRPORT_WEBSITE = "airport.website"
    const val AIRPORT_WIKIPEDIA = "airport.wikipedia"
    const val AIRPORT_BACK = "airport.back"
    const val AIRPORT_LOADING = "airport.loading"
    const val AIRPORT_LOAD_FAILED = "airport.load_failed"
    const val AIRPORT_WEATHER = "airport.weather"
    const val AIRPORT_WEATHER_UNAVAILABLE = "airport.weather_unavailable"
    const val AIRPORT_WIND = "airport.wind"
    const val AIRPORT_VISIBILITY = "airport.visibility"
    const val AIRPORT_OBSERVED = "airport.observed"
    const val AIRPORT_DELAY_INDEX = "airport.delay_index"
    const val AIRPORT_DELAY_LOW = "airport.delay_low"
    const val AIRPORT_DELAY_MODERATE = "airport.delay_moderate"
    const val AIRPORT_DELAY_HIGH = "airport.delay_high"
    const val AIRPORT_DELAY_UNAVAILABLE = "airport.delay_unavailable"
    const val AIRPORT_DELAY_SUMMARY = "airport.delay_summary"
    const val AIRPORT_AVERAGE_DELAY = "airport.average_delay"
    const val AIRPORT_FLIGHT_BOARD = "airport.flight_board"
    const val AIRPORT_DEPARTURES = "airport.departures"
    const val AIRPORT_ARRIVALS = "airport.arrivals"
    const val AIRPORT_BOARD_UNAVAILABLE = "airport.board_unavailable"
    const val AIRPORT_BOARD_EMPTY = "airport.board_empty"
    const val AIRPORT_SOURCE_NOTE = "airport.source_note"
    const val AIRPORT_TERMINAL = "airport.terminal"
    const val AIRPORT_GATE = "airport.gate"
    const val AIRPORT_UNKNOWN = "airport.unknown"
    const val AIRPORT_STATUS_ACTIVE = "airport.status.active"
    const val AIRPORT_STATUS_CLOSED = "airport.status.closed"
    const val AIRPORT_STATUS_HISTORICAL = "airport.status.historical"
    const val HOME_VISITED_COUNTRIES_TITLE = "home.visited_countries.title"
    const val HOME_TOP_SIGHTS_TITLE = "home.top_sights.title"
    const val HOME_SIGHTS_DIALOG_TITLE = "home.top_sights.dialog_title"
    const val HOME_SIGHTS_PROGRESS = "home.top_sights.progress"
    const val HOME_SIGHTS_BROWSE_ALL = "home.top_sights.browse_all"
    const val HOME_SIGHTS_EMPTY = "home.top_sights.empty"
    const val HOME_SIGHTS_FILTER_ALL = "home.top_sights.filter.all"
    const val HOME_SIGHTS_FILTER_VISITED = "home.top_sights.filter.visited"
    const val HOME_SIGHTS_CATEGORY_CULTURAL = "home.top_sights.category.cultural"
    const val HOME_SIGHTS_CATEGORY_NATURAL = "home.top_sights.category.natural"
    const val HOME_COLLECTIONS_ERROR = "home.collections.error"
    const val MF_TITLE = "manual_flight.title"
    const val MF_INTRO = "manual_flight.intro"
    const val MF_NO_CATALOGUE = "manual_flight.no_catalogue"
    const val MF_ORIGIN = "manual_flight.origin"
    const val MF_DESTINATION = "manual_flight.destination"
    const val MF_FLIGHT_NUMBER = "manual_flight.flight_number"
    const val MF_DEPARTURE_DATE = "manual_flight.departure_date"
    const val MF_DEPARTURE_TIME = "manual_flight.departure_time"
    const val MF_ARRIVAL_DATE = "manual_flight.arrival_date"
    const val MF_ARRIVAL_TIME = "manual_flight.arrival_time"
    const val MF_OFFSET = "manual_flight.offset"
    const val MF_SAVE = "manual_flight.save"
    const val MF_SAVED_QUEUED = "manual_flight.saved_queued"
    const val MF_STATUS_COMPLETED = "manual_flight.status_completed"
    const val MF_STATUS_PLANNED = "manual_flight.status_planned"
    const val MF_END_DEPARTURE = "manual_flight.end_departure"
    const val MF_END_ARRIVAL = "manual_flight.end_arrival"
    const val MF_P_NUMBER = "manual_flight.p_number"
    const val MF_P_ORIGIN = "manual_flight.p_origin"
    const val MF_P_DESTINATION = "manual_flight.p_destination"
    const val MF_P_SAME = "manual_flight.p_same"
    const val MF_P_ZONE = "manual_flight.p_zone"
    const val MF_P_FORMAT = "manual_flight.p_format"
    const val MF_P_MISSING = "manual_flight.p_missing"
    const val MF_P_NONEXISTENT = "manual_flight.p_nonexistent"
    const val MF_P_AMBIGUOUS = "manual_flight.p_ambiguous"
    const val MF_P_OFFSET = "manual_flight.p_offset"
    const val MF_P_ORDER = "manual_flight.p_order"
    const val MF_P_LONG = "manual_flight.p_long"
    const val MF_SEARCH_HINT = "manual_flight.search_hint"
    const val MF_NO_MATCH = "manual_flight.no_match"
    const val MF_CLEAR = "manual_flight.clear"
    const val MF_VISIT_TITLE = "manual_flight.visit_title"
    const val MF_VISIT_INTRO = "manual_flight.visit_intro"
    const val MF_VISIT_DATE = "manual_flight.visit_date"
    const val MF_VISIT_SAVE = "manual_flight.visit_save"
    const val MF_VISIT_SAVED_QUEUED = "manual_flight.visit_saved_queued"
    const val MF_VISIT_PICK = "manual_flight.visit_pick"
    const val RT_BEGINS_AT = "road_trip.begins_at"
    const val RT_ENDS_AT = "road_trip.ends_at"
    const val ROAD_TIMES_OPTIONAL = "road.times_optional"
    const val GM_TITLE = "global_map.title"
    const val GM_INTRO = "global_map.intro"
    const val FM_SHOW = "flight_map.show"
    const val FM_HIDE = "flight_map.hide"
    const val DISTANCE_INFO = "road.distance_info"
    const val COUNTRY_DERIVED_NOTE = "country.derived_note"
    const val COUNTRY_ADD_DATE = "country.add_date"
    const val SETTINGS_TRANSIT_TITLE = "settings.transit_title"
    const val SETTINGS_TRANSIT_DESC = "settings.transit_desc"
    const val SETTINGS_TRANSIT_LESS = "settings.transit_less"
    const val SETTINGS_TRANSIT_MORE = "settings.transit_more"
    const val SETTINGS_MANUAL_MARKING_TITLE = "settings.manual_marking_title"
    const val SETTINGS_MANUAL_MARKING_DESC = "settings.manual_marking_desc"
    const val STOP_TRANSIT = "road_trip.stop_transit"
    const val STOP_TRANSIT_DESC = "road_trip.stop_transit_desc"
    const val FM_POPUP_COMPLETED = "flight_map.popup.completed"
    const val FM_POPUP_PLANNED = "flight_map.popup.planned"
    const val FM_POPUP_UNCONFIRMED = "flight_map.popup.unconfirmed"
    const val FM_POPUP_DETAIL = "flight_map.popup.detail"
    const val FM_POPUP_ORIGIN = "flight_map.popup.origin"
    const val FM_POPUP_DESTINATION = "flight_map.popup.destination"
    const val FM_POPUP_AIRPORT = "flight_map.popup.airport"
    const val FM_POPUP_DESCRIPTION = "flight_map.popup.description"
    const val FM_TITLE = "flight_map.title"
    const val FM_INTRO = "flight_map.intro"
    const val FM_EMPTY = "flight_map.empty"
    const val FM_SUMMARY = "flight_map.summary"
    const val FM_LEGEND = "flight_map.legend"
    const val FM_UNPLOTTABLE = "flight_map.unplottable"
    const val UV_TITLE = "unvisited.title"
    const val UV_INTRO = "unvisited.intro"
    const val UV_NO_DATA = "unvisited.no_data"
    const val UV_ALL_VISITED = "unvisited.all_visited"
    const val UV_PASSENGERS = "unvisited.passengers"
    const val UV_SHOW_TOP = "unvisited.show_top"
    const val FLIGHT_PILL_ARRIVED = "flight.pill_arrived"
    const val FLIGHT_PILL_SCHEDULED = "flight.pill_scheduled"
    const val FLIGHTD_BOOKING_EDIT = "flightd.booking_edit"
    const val WEEKDAY_MON = "weekday.mon"
    const val WEEKDAY_TUE = "weekday.tue"
    const val WEEKDAY_WED = "weekday.wed"
    const val WEEKDAY_THU = "weekday.thu"
    const val WEEKDAY_FRI = "weekday.fri"
    const val WEEKDAY_SAT = "weekday.sat"
    const val WEEKDAY_SUN = "weekday.sun"
    const val FLIGHTD_BACK = "flightd.back"
    const val FLIGHTD_IN_DAYS = "flightd.in_days"
    const val FLIGHTD_TOMORROW = "flightd.tomorrow"
    const val FLIGHTD_TODAY = "flightd.today"
    const val FLIGHTD_YESTERDAY = "flightd.yesterday"
    const val FLIGHTD_DAYS_AGO = "flightd.days_ago"
    const val FLIGHTD_AIRLINE = "flightd.airline"
    const val FLIGHTD_BOOKING = "flightd.booking"
    const val FLIGHTD_BOOKING_ADD = "flightd.booking_add"
    const val FLIGHTD_BOOKING_HINT = "flightd.booking_hint"
    const val FLIGHTD_SAVE = "flightd.save"
    const val FLIGHTD_DURATION = "flightd.duration"
    const val FLIGHTD_TZ_TITLE = "flightd.tz_title"
    const val FLIGHTD_TZ_LINE = "flightd.tz_line"
    const val FLIGHTD_TZ_SAME = "flightd.tz_same"
    const val FLIGHTD_TZ_AHEAD = "flightd.tz_ahead"
    const val FLIGHTD_TZ_BEHIND = "flightd.tz_behind"
    const val FLIGHTD_PLANE_TITLE = "flightd.plane_title"
    const val FLIGHTD_PLANE_TYPE = "flightd.plane_type"
    const val FLIGHTD_PLANE_REGISTRATION = "flightd.plane_registration"
    const val FLIGHTD_PLANE_UNKNOWN = "flightd.plane_unknown"
    const val FLIGHTD_WEATHER_TITLE = "flightd.weather_title"
    const val FLIGHTD_WEATHER_NOTE = "flightd.weather_note"
    const val FLIGHTD_WEATHER_LOADING = "flightd.weather_loading"
    const val FLIGHTD_WEATHER_UNAVAILABLE = "flightd.weather_unavailable"
    const val FLIGHTD_WEATHER_LINE = "flightd.weather_line"
    const val WEATHER_CLEAR = "weather.clear"
    const val WEATHER_CLOUDY = "weather.cloudy"
    const val WEATHER_FOG = "weather.fog"
    const val WEATHER_DRIZZLE = "weather.drizzle"
    const val WEATHER_RAIN = "weather.rain"
    const val WEATHER_SNOW = "weather.snow"
    const val WEATHER_THUNDER = "weather.thunder"
    const val FLIGHTD_REMOVE = "flightd.remove"
    const val FLIGHTD_REMOVE_TITLE = "flightd.remove_title"
    const val FLIGHTD_REMOVE_BODY = "flightd.remove_body"
    const val FLIGHTD_REMOVE_CONFIRM = "flightd.remove_confirm"
    const val FLIGHTD_KEEP = "flightd.keep"
    const val FLIGHTD_REMOVED = "flightd.removed"
    const val FLIGHTD_SHARE = "flightd.share"
    const val FLIGHTD_COPIED = "flightd.copied"
    const val FLIGHTD_SHARE_TITLE = "flightd.share_title"
    const val FLIGHTD_CLOSE = "flightd.close"
    const val FLIGHTD_CALENDAR = "flightd.calendar"
    const val FLIGHTD_CALENDAR_SAVED = "flightd.calendar_saved"
    const val FLIGHTD_CALENDAR_UNAVAILABLE = "flightd.calendar_unavailable"
    const val FLIGHTD_NOT_FOUND = "flightd.not_found"
    const val FLIGHTD_STAY_TITLE = "flightd.stay_title"
    const val FLIGHTD_STAY_COUNTED = "flightd.stay_counted"
    const val FLIGHTD_STAY_TRANSIT = "flightd.stay_transit"
    const val FLIGHTD_STAY_LONG = "flightd.stay_long"
    const val FLIGHTD_STAY_NO_ONWARD = "flightd.stay_no_onward"
    const val FLIGHTD_OVERRIDE_FORCED_COUNT = "flightd.override_forced_count"
    const val FLIGHTD_OVERRIDE_FORCED_TRANSIT = "flightd.override_forced_transit"
    const val FLIGHTD_OVERRIDE_COUNT = "flightd.override_count"
    const val FLIGHTD_OVERRIDE_TRANSIT = "flightd.override_transit"
    const val FLIGHTD_OVERRIDE_AUTO = "flightd.override_auto"
    const val FLIGHTD_STAY_NOT_COMPLETED = "flightd.stay_not_completed"
    const val IMPACT_TITLE = "impact.title"
    const val IMPACT_NONE = "impact.none"
    const val IMPACT_GAIN = "impact.gain"
    const val IMPACT_LOSE = "impact.lose"
    const val IMPACT_LOSE_CAUSE = "impact.lose_cause"
    const val IMPACT_KEEP = "impact.keep"
    const val IMPACT_OVERRIDE_NOTE = "impact.override_note"
    const val IMPACT_THIS_TRANSIT = "impact.this_transit"
    const val IMPACT_UNAVAILABLE = "impact.unavailable"
    const val IMPACT_CHECKING = "impact.checking"
    const val COUNTRIES_REASON_FLIGHT = "countries.reason_flight"
    const val COUNTRIES_REASON_MORE = "countries.reason_more"
    const val COUNTRIES_REASON_OTHER = "countries.reason_other"
    const val COUNTRY_CATEGORY_DE_FACTO_KOSOVO = "country.category.de_facto_kosovo"
    const val COUNTRY_CATEGORY_DE_FACTO_KOSOVO_DESC = "country.category.de_facto_kosovo_desc"
    const val COUNTRY_CATEGORY_DE_FACTO_NORTHERN_CYPRUS = "country.category.de_facto_northern_cyprus"
    const val COUNTRY_CATEGORY_DE_FACTO_NORTHERN_CYPRUS_DESC = "country.category.de_facto_northern_cyprus_desc"
    const val COUNTRY_CATEGORY_DE_FACTO_CAUCASUS = "country.category.de_facto_caucasus"
    const val COUNTRY_CATEGORY_DE_FACTO_CAUCASUS_DESC = "country.category.de_facto_caucasus_desc"
    const val COUNTRY_CATEGORY_DE_FACTO_TAIWAN = "country.category.de_facto_taiwan"
    const val COUNTRY_CATEGORY_DE_FACTO_TAIWAN_DESC = "country.category.de_facto_taiwan_desc"
    const val COUNTRY_CATEGORY_DE_FACTO_TRANSNISTRIA = "country.category.de_facto_transnistria"
    const val COUNTRY_CATEGORY_DE_FACTO_TRANSNISTRIA_DESC = "country.category.de_facto_transnistria_desc"
    const val COUNTRY_CATEGORY_DE_FACTO_SOMALILAND = "country.category.de_facto_somaliland"
    const val COUNTRY_CATEGORY_DE_FACTO_SOMALILAND_DESC = "country.category.de_facto_somaliland_desc"
    const val COUNTRY_DE_FACTO_SECTION = "country.de_facto_section"
    const val SETTINGS_RULE_ADDS = "settings.rule_adds"
    const val SETTINGS_RULE_REMOVES = "settings.rule_removes"
    const val SETTINGS_RULE_REPLACES_NOTE = "settings.rule_replaces_note"
    const val SETTINGS_RULE_NET = "settings.rule_net"
    const val OVERVIEW_OPEN_SETTINGS = "overview.open_settings"
    const val OVERVIEW_STATS_TITLE = "overview.stats_title"
    const val OVERVIEW_STATS_ALL_TIME = "overview.stats_all_time"
    const val OVERVIEW_STATS_WORLD = "overview.stats_world"
    const val OVERVIEW_STATS_COUNTRIES_OF = "overview.stats_countries_of"
    const val OVERVIEW_STATS_FLIGHTS = "overview.stats_flights"
    const val OVERVIEW_STATS_DISTANCE = "overview.stats_distance"
    const val OVERVIEW_STATS_AIRPORTS = "overview.stats_airports"
    const val OVERVIEW_STATS_TIME_IN_AIR = "overview.stats_time_in_air"
    const val OVERVIEW_STATS_AIRLINES = "overview.stats_airlines"
    const val OVERVIEW_STATS_KM = "overview.stats_km"
    const val OVERVIEW_STATS_DURATION_HM = "overview.stats_duration_hm"
    const val OVERVIEW_STATS_DURATION_DH = "overview.stats_duration_dh"
    const val FLIGHT_ORIGIN_SEARCH = "flight.origin_search"
    const val FLIGHT_NUMBER_MODE_HINT = "flight.number_mode_hint"
}

/**
 * Complete, offline UI copy packs loaded from UTF-8 `.properties` files under
 * `composeResources/files/i18n/<lang>.properties`.
 *
 * The application deliberately does not rely on a remote translation service:
 * every shipped screen remains usable when offline, while Web/Wasm fetches only
 * the active locale (plus English fallback) instead of compiling all 7 languages
 * into Kotlin bytecode.
 */
class UiStrings(val language: UiLanguage) {
    fun text(key: String, vararg args: Any?): String {
        val template = packFor(language.code)[key] ?: packFor(DEFAULT_LANGUAGE_CODE)[key] ?: key
        return args.foldIndexed(template) { index, result, value ->
            result.replace("{$index}", value?.toString() ?: "")
        }
    }

    fun shortMonthName(month: Int): String = when (month) {
        1 -> text(UiText.MONTH_SHORT_1)
        2 -> text(UiText.MONTH_SHORT_2)
        3 -> text(UiText.MONTH_SHORT_3)
        4 -> text(UiText.MONTH_SHORT_4)
        5 -> text(UiText.MONTH_SHORT_5)
        6 -> text(UiText.MONTH_SHORT_6)
        7 -> text(UiText.MONTH_SHORT_7)
        8 -> text(UiText.MONTH_SHORT_8)
        9 -> text(UiText.MONTH_SHORT_9)
        10 -> text(UiText.MONTH_SHORT_10)
        11 -> text(UiText.MONTH_SHORT_11)
        12 -> text(UiText.MONTH_SHORT_12)
        else -> month.toString()
    }

    fun decimal(value: Double, decimals: Int = 1): String {
        val safeDecimals = decimals.coerceIn(0, 3)
        val scale = when (safeDecimals) { 0 -> 1L; 1 -> 10L; 2 -> 100L; else -> 1000L }
        val scaled = kotlin.math.round(value * scale.toDouble()).toLong()
        val sign = if (scaled < 0L) "-" else ""
        val absScaled = kotlin.math.abs(scaled)
        val whole = grouped(absScaled / scale)
        if (safeDecimals == 0) return sign + whole
        val fraction = (absScaled % scale).toString().padStart(safeDecimals, '0')
        return "$sign$whole${if (language.code == "en") '.' else ','}$fraction"
    }

    /** A whole number with thousands separators for the display language (12,345 / 12.345 / 12 345). */
    fun integer(value: Long): String = (if (value < 0) "-" else "") + grouped(kotlin.math.abs(value))

    private fun grouped(value: Long): String {
        val digits = value.toString()
        if (digits.length <= 3) return digits
        val separator = when (language.code) { "en" -> ','; "de", "es", "it" -> '.'; else -> '\u00A0' }
        return digits.reversed().chunked(3).joinToString(separator.toString()).reversed()
    }

    /** Formats a stored ISO date for display. Inputs and API payloads remain ISO-8601. */
    fun date(isoDate: String): String {
        val parts = dateParts(isoDate) ?: return isoDate
        val (year, month, day) = parts
        val dd = day.toString().padStart(2, '0')
        val mm = month.toString().padStart(2, '0')
        return when (language.code) {
            "en" -> "${ENGLISH_MONTHS[month - 1]} $day, $year"
            "de", "pl" -> "$dd.$mm.$year"
            else -> "$dd/$mm/$year"
        }
    }

    /** Keeps the event's local clock time and zone, changing only the human-readable date order. */
    fun dateTime(isoLocalDateTime: String): String {
        if ('T' !in isoLocalDateTime) return date(isoLocalDateTime)
        val datePart = isoLocalDateTime.substringBefore('T')
        val timePart = isoLocalDateTime.substringAfter('T').take(5)
        return if (timePart.length == 5) "${date(datePart)} · $timePart" else isoLocalDateTime
    }

    private fun dateParts(value: String): List<Int>? {
        val parts = value.substringBefore('T').take(10).split('-').mapNotNull { it.toIntOrNull() }
        if (parts.size != 3) return null
        val (year, month, day) = parts
        if (year !in 1..9999 || month !in 1..12 || day !in 1..31) return null
        return parts
    }

    companion object {
        private const val DEFAULT_LANGUAGE_CODE = "en"
        private val ENGLISH_MONTHS = listOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )

        private val loadedPacks: MutableMap<String, Map<String, String>> = linkedMapOf()

        fun isLoaded(language: UiLanguage): Boolean = isLoaded(language.code)

        fun isLoaded(code: String): Boolean = code in loadedPacks

        suspend fun ensureLoaded(language: UiLanguage) {
            ensureLoaded(language.code)
        }

        suspend fun ensureLoaded(code: String) {
            if (code !in loadedPacks) {
                loadedPacks[code] = parsePack(readBundledResourceBytes(resourcePath(code)))
            }
            if (code != DEFAULT_LANGUAGE_CODE && DEFAULT_LANGUAGE_CODE !in loadedPacks) {
                loadedPacks[DEFAULT_LANGUAGE_CODE] = parsePack(readBundledResourceBytes(resourcePath(DEFAULT_LANGUAGE_CODE)))
            }
        }

        private fun packFor(code: String): Map<String, String> {
            loadedPacks[code]?.let { return it }
            val bytes = readBundledResourceBytesSyncOrNull(resourcePath(code)) ?: return emptyMap()
            return parsePack(bytes).also { loadedPacks[code] = it }
        }

        private fun resourcePath(code: String): String = "files/i18n/$code.properties"

        private fun parsePack(bytes: ByteArray): Map<String, String> =
            Utf8Properties.parseStrict(bytes.decodeToString())

        val requiredKeys: Set<String>
            get() = packFor(DEFAULT_LANGUAGE_CODE).keys

        fun csvIssue(strings: UiStrings, code: String, fallbackMessage: String): String = when (code) {
            "MISSING_FLIGHT_NUMBER" -> strings.text(UiText.CSV_MISSING_FLIGHT)
            "INVALID_ORIGIN" -> strings.text(UiText.CSV_INVALID_ORIGIN)
            "INVALID_DESTINATION" -> strings.text(UiText.CSV_INVALID_DESTINATION)
            "UNKNOWN_ORIGIN" -> strings.text(UiText.CSV_UNKNOWN_ORIGIN)
            "UNKNOWN_DESTINATION" -> strings.text(UiText.CSV_UNKNOWN_DESTINATION)
            "INVALID_ROUTE_TIME" -> strings.text(UiText.CSV_INVALID_ROUTE_TIME)
            "INVALID_DEPARTURE_TIME" -> strings.text(UiText.CSV_INVALID_DEPARTURE)
            "INVALID_ARRIVAL_TIME" -> strings.text(UiText.CSV_INVALID_ARRIVAL)
            "DUPLICATE_IN_FILE" -> strings.text(UiText.CSV_DUPLICATE, fallbackMessage.substringAfterLast(' ').trimEnd('.'))
            "ALREADY_IMPORTED" -> strings.text(UiText.CSV_ALREADY_IMPORTED)
            "AMBIGUOUS_EXISTING_FLIGHT" -> strings.text(UiText.CSV_AMBIGUOUS)
            "TIMELINE_OVERLAP" -> strings.text(UiText.CSV_OVERLAP)
            else -> strings.text(UiText.GENERIC_ERROR)
        }
    }
}

val LocalUiStrings = staticCompositionLocalOf { UiStrings(UiLanguages.supported.first()) }

@Composable
fun uiText(key: String, vararg args: Any?): String = LocalUiStrings.current.text(key, *args)

fun localizedTravelMode(strings: UiStrings, mode: io.tripventory.shared.domain.TravelMode): String =
    strings.text(when (mode) {
        io.tripventory.shared.domain.TravelMode.CAR -> UiText.MODE_CAR
        io.tripventory.shared.domain.TravelMode.MOTORCYCLE -> UiText.MODE_MOTORCYCLE
        io.tripventory.shared.domain.TravelMode.CAMPER -> UiText.MODE_CAMPER
        io.tripventory.shared.domain.TravelMode.TRAIN -> UiText.MODE_TRAIN
        io.tripventory.shared.domain.TravelMode.BUS -> UiText.MODE_BUS
        io.tripventory.shared.domain.TravelMode.FERRY -> UiText.MODE_FERRY
        io.tripventory.shared.domain.TravelMode.BICYCLE -> UiText.MODE_BICYCLE
        io.tripventory.shared.domain.TravelMode.WALKING -> UiText.MODE_WALKING
        io.tripventory.shared.domain.TravelMode.HIKING -> UiText.MODE_HIKING
        io.tripventory.shared.domain.TravelMode.OTHER -> UiText.MODE_OTHER
    })

fun localizedFlightStatus(strings: UiStrings, status: String): String =
    strings.text(when (status.uppercase()) {
        "PLANNED" -> UiText.STATUS_PLANNED
        "CONFIRMED" -> UiText.STATUS_CONFIRMED
        "COMPLETED" -> UiText.STATUS_COMPLETED
        "CANCELLED" -> UiText.STATUS_CANCELLED
        "DIVERTED" -> UiText.STATUS_DIVERTED
        "UNCONFIRMED" -> UiText.STATUS_UNCONFIRMED
        else -> UiText.GENERIC_ERROR
    })

fun localizedDatePrecision(strings: UiStrings, precision: String): String = strings.text(when (precision.uppercase()) {
    "EXACT_DAY" -> UiText.EXACT_DAY
    "DATE_RANGE" -> UiText.DATE_RANGE
    "MONTH" -> UiText.MONTH
    "YEAR" -> UiText.YEAR
    "UNKNOWN" -> UiText.UNKNOWN_DATE
    else -> UiText.DATE_PRECISION
})

fun localizedCsvStatus(strings: UiStrings, status: String): String = strings.text(when (status.uppercase()) {
    "REQUIRES_REVIEW" -> UiText.CSV_STATUS_REVIEW
    "READY" -> UiText.CSV_STATUS_READY
    "COMMITTED" -> UiText.CSV_STATUS_COMMITTED
    else -> UiText.GENERIC_ERROR
})

fun localizedVisitSource(strings: UiStrings, source: String): String = strings.text(when (source.uppercase()) {
    "DERIVED_PROPAGATION" -> UiText.VISIT_SOURCE_DERIVED
    "MANUAL", "USER" -> UiText.VISIT_SOURCE_MANUAL
    else -> UiText.VISIT_SOURCE_MANUAL
})

fun localizedEntityType(strings: UiStrings, entityType: String): String = strings.text(when (entityType.uppercase()) {
    "CITY", "PPL", "PPLA", "PPLC", "PPLG" -> UiText.ENTITY_CITY
    "ATTRACTION", "UNESCO_SITE", "POI", "POINT_OF_INTEREST" -> UiText.ENTITY_ATTRACTION
    "COUNTRY", "SOVEREIGN_STATE", "DEPENDENT_TERRITORY" -> UiText.ENTITY_COUNTRY
    "PLACE", "GEOGRAPHIC_FEATURE" -> UiText.ENTITY_PLACE
    else -> UiText.ENTITY_PLACE
})

fun localizedTripDistance(strings: UiStrings, captureMode: String): String = strings.text(
    if (captureMode == "GPS_RECORDING") UiText.DISTANCE_GPS else UiText.DISTANCE_STRAIGHT
)

fun localizedLocationError(strings: UiStrings, error: DeviceLocationError): String = strings.text(when (error) {
    DeviceLocationError.PRECISE_LOCATION_REQUIRED -> UiText.GPS_PRECISE_REQUIRED
    DeviceLocationError.ANDROID_BACKGROUND_RECORDING_DENIED -> UiText.ANDROID_GPS_BACKGROUND_DENIED
    DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED -> UiText.IOS_LOCATION_ALWAYS_DENIED
    DeviceLocationError.IOS_LOCATION_ALWAYS_REQUIRED -> UiText.IOS_LOCATION_ALWAYS_REQUIRED
    DeviceLocationError.GPS_DISABLED -> UiText.GPS_DISABLED
    DeviceLocationError.LOCATION_PERMISSION_REVOKED -> UiText.GPS_PERMISSION_REVOKED
    DeviceLocationError.GPS_PROVIDER_UNAVAILABLE -> UiText.GPS_PROVIDER_UNAVAILABLE
    DeviceLocationError.PLATFORM_ERROR -> UiText.GPS_NATIVE_ERROR
})

fun localizedAirportLifecycleStatus(strings: UiStrings, status: String): String = strings.text(when (status.uppercase()) {
    "ACTIVE" -> UiText.AIRPORT_STATUS_ACTIVE
    "CLOSED" -> UiText.AIRPORT_STATUS_CLOSED
    "HISTORICAL" -> UiText.AIRPORT_STATUS_HISTORICAL
    else -> UiText.AIRPORT_UNKNOWN
})
