package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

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
    const val START_DATE = "data.start_date"
    const val END_DATE = "data.end_date"
    const val STAY_GROUP_ID = "data.stay_group_id"
    const val STAY_GROUP_HELP = "data.stay_group_help"
    const val NEW_STAY_GROUP = "data.new_stay_group"
    const val SAVE_VISIT = "data.save_visit"
    const val SAVING = "common.saving"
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
}

/**
 * Complete, offline UI copy packs. The application deliberately does not rely on a remote
 * translation service: every shipped screen remains usable when offline.
 */
class UiStrings(val language: UiLanguage) {
    fun text(key: String, vararg args: Any?): String {
        val template = PACKS[language.code]?.get(key) ?: ENGLISH[key] ?: key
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
        val raw = if (safeDecimals == 0) {
            scaled.toString()
        } else {
            val sign = if (scaled < 0L) "-" else ""
            val absScaled = kotlin.math.abs(scaled)
            val whole = absScaled / scale
            val fraction = (absScaled % scale).toString().padStart(safeDecimals, '0')
            "$sign$whole.$fraction"
        }
        val separator = if (language.code == "en") '.' else ','
        return if (separator == '.') raw else raw.replace('.', separator)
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
        private val ENGLISH_MONTHS = listOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )

        private val COUNTRY_ENGLISH = mapOf(
            UiText.COUNTRY_FLAG to "{0} flag",
            UiText.COUNTRY_LOG to "Countries and territories",
            UiText.COUNTRY_INTRO to "Add countries you have visited from the world map or by searching the catalogue. You choose which definitions count toward your total.",
            UiText.COUNTRY_TOTAL to "Countries counted with your definitions: {0}",
            UiText.COUNTRY_DEFINITIONS to "What counts as a country for me",
            UiText.COUNTRY_SETTINGS to "Configure counting",
            UiText.COUNTRY_SETTINGS_HELP to "Choose definitions independently. Each category has its own statistics here; the main screen shows only your combined total.",
            UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE to "Count city visits (for example, Dakhla)",
            UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE_DESC to "When disabled, a city visit alone does not count Western Sahara; add a direct territory visit instead. Passing through without a stop never counts.",
            UiText.COUNTRY_CLOSE to "Close",
            UiText.COUNTRY_MAP to "Map",
            UiText.COUNTRY_LIST to "Search list",
            UiText.COUNTRY_SEARCH to "Search country or territory",
            UiText.COUNTRY_MAP_HELP to "Tap a country on the map. Small islands and disputed areas can be easier to find using search.",
            UiText.COUNTRY_SEARCH_EMPTY to "No matching countries or territories",
            UiText.COUNTRY_VISIT_FROM to "Visited from · YYYY-MM-DD",
            UiText.COUNTRY_VISIT_TO to "Visited to · optional, YYYY-MM-DD",
            UiText.COUNTRY_MARK_VISITED to "Add visit to history",
            UiText.COUNTRY_ADD_ANOTHER to "Add another visit",
            UiText.COUNTRY_SAVED to "Country visit saved",
            UiText.COUNTRY_SAVE_FAILED to "Could not save this country visit",
            UiText.COUNTRY_LOAD_FAILED to "Could not load the country catalogue",
            UiText.COUNTRY_PREFERENCES_FAILED to "Could not save country definitions",
            UiText.COUNTRY_ALREADY_VISITED to "Already counted in your selected definitions. Last visit: {0}",
            UiText.COUNTRY_CATEGORY_UN_MEMBER to "UN member states",
            UiText.COUNTRY_CATEGORY_UN_MEMBER_DESC to "The 193 member states of the United Nations.",
            UiText.COUNTRY_CATEGORY_UN_OBSERVER to "UN observer states",
            UiText.COUNTRY_CATEGORY_UN_OBSERVER_DESC to "The Holy See and the State of Palestine, which have non-member observer state status.",
            UiText.COUNTRY_CATEGORY_SOVEREIGN to "Sovereign states",
            UiText.COUNTRY_CATEGORY_SOVEREIGN_DESC to "UN member states plus the two UN observer states in this catalogue.",
            UiText.COUNTRY_CATEGORY_ISO to "ISO 3166-1 entities",
            UiText.COUNTRY_CATEGORY_ISO_DESC to "Entities with an ISO 3166-1 country or territory code, including dependencies.",
            UiText.COUNTRY_CATEGORY_UK_CONSTITUENT to "UK constituent parts",
            UiText.COUNTRY_CATEGORY_UK_CONSTITUENT_DESC to "England, Scotland, Wales and Northern Ireland are listed separately from the United Kingdom.",
            UiText.COUNTRY_CATEGORY_ISO_EXPANDED to "ISO Expanded",
            UiText.COUNTRY_CATEGORY_ISO_EXPANDED_DESC to "Splits selected composite ISO entries into separately visitable units, for example Bonaire, Sint Eustatius and Saba.",
            UiText.COUNTRY_CATEGORY_DEPENDENT to "Dependent territories",
            UiText.COUNTRY_CATEGORY_DEPENDENT_DESC to "Overseas, dependent and associated territories. This overlaps with ISO 3166-1.",
            UiText.COUNTRY_CATEGORY_DE_FACTO to "De facto entities",
            UiText.COUNTRY_CATEGORY_DE_FACTO_DESC to "Entities with their own administration but without broad international recognition.",
            UiText.COUNTRY_CATEGORY_DISPUTED to "Disputed areas",
            UiText.COUNTRY_CATEGORY_DISPUTED_DESC to "Territories whose sovereignty or status is disputed. These can overlap with other groups.",
            UiText.COUNTRY_CATEGORY_SPECIAL to "Special areas",
            UiText.COUNTRY_CATEGORY_SPECIAL_DESC to "Specially treated geographic areas and islands that are not sovereign states, for example Antarctica or Saba.",
            UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY to "Crown dependencies",
            UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY_DESC to "The Crown Dependencies: Jersey, Guernsey and the Isle of Man.",
            UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE to "Associated states",
            UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE_DESC to "Self-governing states in free association, such as the Cook Islands and Niue.",
            UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN to "Special administrative regions",
            UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN_DESC to "Territories with a distinct special administrative status, such as Hong Kong and Macao.",
        )

        private val HOME_COLLECTIONS_ENGLISH = mapOf(
            UiText.HOME_VISITED_COUNTRIES_TITLE to "Visited countries",
            UiText.HOME_TOP_SIGHTS_TITLE to "Top Sights Collection",
            UiText.HOME_SIGHTS_DIALOG_TITLE to "Curated Top Sights",
            UiText.HOME_SIGHTS_PROGRESS to "{0} / {1} visited",
            UiText.HOME_SIGHTS_BROWSE_ALL to "Browse all",
            UiText.HOME_SIGHTS_EMPTY to "No curated sights logged yet. Explore all {0} starter sights or log a visit in Places.",
            UiText.HOME_SIGHTS_FILTER_ALL to "All",
            UiText.HOME_SIGHTS_FILTER_VISITED to "Visited",
            UiText.HOME_SIGHTS_CATEGORY_CULTURAL to "Cultural",
            UiText.HOME_SIGHTS_CATEGORY_NATURAL to "Natural",
            UiText.HOME_COLLECTIONS_ERROR to "Could not refresh your world collections right now."
        )

        private val ENGLISH = COUNTRY_ENGLISH + HOME_COLLECTIONS_ENGLISH + mapOf(
            UiText.APP_TAGLINE to "Collect the world.",
            UiText.APP_DESCRIPTION to "Your travel history, places and flights in one place.",
            UiText.AUTH_SIGN_IN to "Sign in",
            UiText.AUTH_DESCRIPTION to "Sign in with Google to keep your travel history synced across your devices.",
            UiText.AUTH_CONTINUE_GOOGLE to "Continue with Google",
            UiText.AUTH_WEB_TITLE to "Sign in to Tripventory",
            UiText.AUTH_CANCEL to "Cancel",
            UiText.AUTH_FAILED to "Google sign-in failed. Please try again.",
            UiText.AUTH_SIGN_OUT to "Sign out",
            UiText.AUTH_GOOGLE_ACCOUNT to "Google account",
            UiText.AUTH_RESTORING to "Restoring your session…",
            UiText.AUTH_SESSION_EXPIRED to "Your session expired. Sign in with Google again.",
            UiText.TRAVEL_LOG to "Your travel log",
            UiText.FLIGHT_COUNT to "Flights in your history: {0}",
            UiText.FLIGHT_ADDED to "Flight {0} added to your travel log",
            UiText.PLANNED_HINT to "Planned flights stay separate from completed travel statistics.",
            UiText.OFFLINE_QUEUED to "Offline sync · {0} queued",
            UiText.SYNC_NOW to "Sync now",
            UiText.OFFLINE_CONFLICT to "Conflict {0}: {1}",
            UiText.CONFLICT_REVIEW to "Review this edit",
            UiText.DISCARD_QUEUED to "Discard queued edit",
            UiText.SYNC_CONFLICTS to "{0} offline edit(s) need your review",
            UiText.SYNC_APPLIED to "Synced {0} offline edit(s)",
            UiText.SYNC_REMAINING to "{0} offline edit(s) remain queued",
            UiText.SYNC_DONE to "Everything is synced",
            UiText.FLIGHT_ADD to "Add a flight",
            UiText.FLIGHT_HELP to "Choose airports, pick a date and select your flight from the results.",
            UiText.ORIGIN_AIRPORT to "Origin airport",
            UiText.DESTINATION_AIRPORT to "Destination airport",
            UiText.AIRPORT_SEARCH to "Search city, airport or IATA code",
            UiText.AIRPORT_INTELLIGENCE to "Airport information",
            UiText.AIRPORT_INTELLIGENCE_INTRO to "Search any airport worldwide by name, city, IATA, ICAO or OurAirports identifier.",
            UiText.AIRPORT_QUERY to "Search airports",
            UiText.AIRPORT_PROFILE to "Airport profile",
            UiText.AIRPORT_MAP to "Map",
            UiText.AIRPORT_WEBSITE to "Official website",
            UiText.AIRPORT_WIKIPEDIA to "Wikipedia",
            UiText.AIRPORT_BACK to "Change airport",
            UiText.AIRPORT_LOADING to "Loading airport information…",
            UiText.AIRPORT_LOAD_FAILED to "Could not load airport information.",
            UiText.AIRPORT_WEATHER to "Aviation weather",
            UiText.AIRPORT_WEATHER_UNAVAILABLE to "No recent METAR or TAF is available for this airport.",
            UiText.AIRPORT_WIND to "Wind",
            UiText.AIRPORT_VISIBILITY to "Visibility",
            UiText.AIRPORT_OBSERVED to "Observed",
            UiText.AIRPORT_DELAY_INDEX to "Delay index",
            UiText.AIRPORT_DELAY_LOW to "Low disruption",
            UiText.AIRPORT_DELAY_MODERATE to "Moderate disruption",
            UiText.AIRPORT_DELAY_HIGH to "High disruption",
            UiText.AIRPORT_DELAY_UNAVAILABLE to "Not enough operational status data to calculate a delay index.",
            UiText.AIRPORT_DELAY_SUMMARY to "{0}% disrupted · {1} of {2} flights",
            UiText.AIRPORT_AVERAGE_DELAY to "Average reported delay: {0} min",
            UiText.AIRPORT_FLIGHT_BOARD to "Flight board",
            UiText.AIRPORT_DEPARTURES to "Departures",
            UiText.AIRPORT_ARRIVALS to "Arrivals",
            UiText.AIRPORT_BOARD_UNAVAILABLE to "Live flight board is unavailable. Configure the optional AeroDataBox provider to enable it.",
            UiText.AIRPORT_BOARD_EMPTY to "No flights returned for this time window.",
            UiText.AIRPORT_SOURCE_NOTE to "Source: {0} · refreshed {1}",
            UiText.AIRPORT_TERMINAL to "Terminal",
            UiText.AIRPORT_GATE to "Gate",
            UiText.AIRPORT_UNKNOWN to "Unknown",
            UiText.AIRPORT_STATUS_ACTIVE to "Active",
            UiText.AIRPORT_STATUS_CLOSED to "Closed",
            UiText.AIRPORT_STATUS_HISTORICAL to "Historical",
            UiText.DEPARTURE_DATE to "Departure date",
            UiText.DATE_ISO to "YYYY-MM-DD",
            UiText.SEARCH_FLIGHTS to "Search flights",
            UiText.NO_FLIGHTS to "No matching flights found. Try another date or route.",
            UiText.MATCHING_FLIGHTS to "Matching flights",
            UiText.MY_FLIGHTS to "My flights",
            UiText.SHARED_UI_NOTE to "The same app powers Android, iOS and web.",
            UiText.GEO_CREDIT to "Geographic data: GeoNames · CC BY 4.0",
            UiText.DEMO_DATA to "DEMO DATA",
            UiText.NOT_REAL_SCHEDULE to "Not a real flight schedule",
            UiText.ADDING to "Adding…",
            UiText.ADD_FLIGHT_TO_LOG to "Add {0} to my flights",
            UiText.ACTUAL_DETAILS_OPEN to "Enter actual flight details",
            UiText.ACTUAL_DETAILS_CLOSE to "Close actual flight details",
            UiText.ACTUAL_DEPARTURE to "Actual departure · {0}",
            UiText.LOCAL_DEPARTURE_FORMAT to "Local departure YYYY-MM-DDTHH:mm",
            UiText.UTC_OFFSET to "UTC offset, e.g. +01:00",
            UiText.ACTUAL_ARRIVAL to "Actual arrival · {0}",
            UiText.LOCAL_ARRIVAL_FORMAT to "Local arrival YYYY-MM-DDTHH:mm",
            UiText.AIRCRAFT_OPTIONAL to "Aircraft registration (optional)",
            UiText.DIVERTED_IATA to "Actual destination IATA, only if diverted",
            UiText.SAVE_COMPLETED to "Save as completed",
            UiText.SAVE_DIVERTED to "Save as diverted",
            UiText.MARK_CANCELLED to "Mark cancelled",
            UiText.DISMISS to "Dismiss",
            UiText.GENERIC_ERROR to "Something went wrong. Please try again.",
            UiText.SELECT_ORIGIN to "Select an origin airport from the suggestions",
            UiText.SELECT_DESTINATION to "Select a destination airport from the suggestions",
            UiText.CHECK_SEARCH to "Check your search details",
            UiText.FLIGHT_CORRECTION_SAVED to "Flight correction saved",
            UiText.FLIGHT_CORRECTION_QUEUED to "Correction saved on this device. It will sync when the connection returns.",
            UiText.FLIGHT_CANCELLED to "Flight cancelled",
            UiText.FLIGHT_CANCELLATION_QUEUED to "Cancellation queued on this device",
            UiText.ROAD_TITLE to "Trips",
            UiText.ROAD_DESCRIPTION to "Keep a record of journeys you have already taken. No route planning or navigation.",
            UiText.TRAVEL_MODE to "Travel mode for this trip",
            UiText.RECORD_CURRENT to "Record a current trip",
            UiText.RECORDING_MODE to "Recording mode: {0}. It is fixed for this recording.",
            UiText.RECORD_GPS to "Record GPS track",
            UiText.GPS_MOBILE_ONLY to "GPS capture is available in the Android and iOS apps.",
            UiText.WEB_PAST_ONLY to "Use the web app to add trips you have already taken.",
            UiText.RECORDING_ACTIVE to "Recording is active. Saved samples: {0}",
            UiText.RESUME_GPS to "Resume GPS capture",
            UiText.STOP_SAVE to "Stop and save recording",
            UiText.TRAVEL_STATS to "Your travel stats",
            UiText.COUNTRY_DISTANCE to "{0} countries · {1} known km",
            UiText.CITY_TRIPS to "{0} cities · {1} saved trips · distance available for {2} trips",
            UiText.DISTANCE_NOTE to "Countries and dependent territories are counted from canonical city-to-country links. Historical trip kilometres are straight-line estimates between GeoNames place points, not road distances. GPS kilometres come from recorded points; GPS country detection is not inferred.",
            UiText.ADD_PAST_TRIP to "Add a past trip",
            UiText.TRIP_NAME to "Trip name",
            UiText.FROM_DATE to "From (YYYY-MM-DD)",
            UiText.TO_DATE to "To (YYYY-MM-DD)",
            UiText.CITY_SEARCH to "Search a city you visited",
            UiText.CITY_ORDER_HELP to "Add cities in the order you visited them",
            UiText.ADD_CITY to "Add city",
            UiText.STOP_ORDER to "Your order of stops",
            UiText.REMOVE to "Remove",
            UiText.SAVE_PAST_TRIP to "Save past trip",
            UiText.MY_TRIPS to "My trips",
            UiText.COUNTRIES to "Countries: {0}",
            UiText.DELETE_TRIP to "Delete trip",
            UiText.MOVE_STOP_UP to "Move stop up",
            UiText.MOVE_STOP_DOWN to "Move stop down",
            UiText.VISITED to "Visited",
            UiText.NOT_VISITED to "Not visited",
            UiText.GPS_SAMPLE_QUEUED to "GPS sample saved on this device. It will sync when the connection returns.",
            UiText.GPS_CONFLICT to "An offline sync conflict blocks the queue. Recording is paused; review the queued edit before resuming.",
            UiText.GPS_QUEUE_WAITING to "GPS samples are safely queued on this device and will sync when possible.",
            UiText.GPS_TRACK_SAVED to "GPS track saved",
            UiText.GPS_UNAVAILABLE_WEB to "Live GPS recording is available in the Android and iOS apps. Historical city trips can also be added on web.",
            UiText.RECORDING_STARTED to "Recording started. GPS is collected while the recording is active.",
            UiText.LOAD_TRIPS_FAILED to "Could not load trips",
            UiText.CITY_SEARCH_FAILED to "City search failed",
            UiText.GPS_SYNC_FAILED to "GPS sample is stored locally, but sync could not run: {0}",
            UiText.GPS_STORE_FAILED to "GPS sample could not be stored on this device: {0}",
            UiText.START_RECORDING_FAILED to "Could not start recording",
            UiText.STOP_RECORDING_FAILED to "Could not stop recording",
            UiText.SAVE_TRIP_FAILED to "Could not save past trip",
            UiText.DELETE_TRIP_FAILED to "Could not delete trip",
            UiText.TRIP_SAVED to "Past trip saved",
            UiText.IMPORT_FLIGHTS to "Import flight history",
            UiText.CSV_INTRO to "Paste a CSV export. Nothing enters your timeline until you review the rows and commit them.",
            UiText.CSV_REQUIRED to "Required columns: flight_number, origin_iata, destination_iata, scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset",
            UiText.CSV_CONTENT to "CSV content",
            UiText.BATCH to "Batch {0} · {1}",
            UiText.ROW to "Row {0} · {1} · {2}",
            UiText.NO_FLIGHT_NUMBER to "No flight number",
            UiText.KEEP_ROW to "Keep row",
            UiText.SKIP_ROW to "Skip row",
            UiText.IMPORT_REVIEWED to "Import {0} reviewed row(s)",
            UiText.PREVIEW_CSV to "Preview CSV",
            UiText.PREVIEW_CREATED to "Preview created. Review every row before importing.",
            UiText.PREVIEW_FAILED to "Could not preview CSV",
            UiText.IMPORT_COMMITTED to "Import committed. Imported flights remain unconfirmed until you verify them.",
            UiText.IMPORT_FAILED to "Could not import CSV",
            UiText.VISIT_HISTORY to "Visit history",
            UiText.VISIT_INTRO to "Record places you actually visited. Approximate dates stay approximate; an airport visit never silently becomes a city or country visit.",
            UiText.SEARCH_PLACE to "Search a city, attraction or place",
            UiText.SELECTED to "Selected: {0}",
            UiText.DATE_PRECISION to "Date precision",
            UiText.EXACT_DAY to "Exact day",
            UiText.DATE_RANGE to "Date range",
            UiText.MONTH to "Month",
            UiText.YEAR to "Year",
            UiText.START_DATE to "Start date (YYYY-MM-DD)",
            UiText.END_DATE to "End date (same as start for exact day)",
            UiText.STAY_GROUP_ID to "Stay group ID",
            UiText.STAY_GROUP_HELP to "Use the same stay group for several attractions during one continuous stay. Start a new group when you return on another trip.",
            UiText.NEW_STAY_GROUP to "New stay group",
            UiText.SAVE_VISIT to "Save visit",
            UiText.SAVING to "Saving…",
            UiText.VISITS_COUNT to "Your recorded visits · {0}",
            UiText.COLLECTIONS to "Collections",
            UiText.COLLECTIONS_INTRO to "Build your own lists of places. Progress reflects the visit history you have recorded.",
            UiText.NEW_COLLECTION to "New collection",
            UiText.CREATE to "Create",
            UiText.COLLECTION_CREATED to "Collection created",
            UiText.ADD_PLACE to "Add a place",
            UiText.PLACE_ADDED to "{0} added",
            UiText.COLLECTION_PROGRESS to "{0} · {1}/{2} visited",
            UiText.VISIT_SAVED to "Visit saved",
            UiText.VISIT_SAVED_PARENT to "Visit saved with an explicit parent visit",
            UiText.VISIT_SAVED_OFFLINE to "Visit saved on this device. It will sync when the connection returns.",
            UiText.VISIT_OFFLINE_FAILED to "Could not save visit offline",
            UiText.LOAD_VISITS_FAILED to "Could not load visits",
            UiText.LOAD_COLLECTIONS_FAILED to "Could not load collections",
            UiText.LOAD_MEMBERS_FAILED to "Could not load collection members",
            UiText.CREATE_COLLECTION_FAILED to "Could not create collection",
            UiText.ADD_MEMBER_FAILED to "Could not add member",
            UiText.REMOVE_MEMBER_FAILED to "Could not remove member",
            UiText.CSV_MISSING_FLIGHT to "Flight number is required",
            UiText.CSV_INVALID_ORIGIN to "Origin must be a three-character IATA code",
            UiText.CSV_INVALID_DESTINATION to "Destination must be a different three-character IATA code",
            UiText.CSV_UNKNOWN_ORIGIN to "Origin airport is not in the catalogue",
            UiText.CSV_UNKNOWN_DESTINATION to "Destination airport is not in the catalogue",
            UiText.CSV_INVALID_ROUTE_TIME to "Arrival must be after departure",
            UiText.CSV_INVALID_DEPARTURE to "Departure local time, IANA zone and offset must be valid and consistent",
            UiText.CSV_INVALID_ARRIVAL to "Arrival local time, IANA zone and offset must be valid and consistent",
            UiText.CSV_DUPLICATE to "Exact duplicate of CSV row {0}",
            UiText.CSV_ALREADY_IMPORTED to "An exact matching flight already exists in this travel log",
            UiText.CSV_AMBIGUOUS to "A flight with this number and route already exists on this local date",
            UiText.CSV_OVERLAP to "This flight overlaps an existing or earlier imported activity",
            UiText.LANGUAGE to "Language",
            UiText.LANGUAGE_SYSTEM to "System default",
            UiText.MODE_CAR to "Car",
            UiText.MODE_MOTORCYCLE to "Motorcycle",
            UiText.MODE_CAMPER to "Campervan",
            UiText.MODE_TRAIN to "Train",
            UiText.MODE_BUS to "Bus",
            UiText.MODE_FERRY to "Ferry",
            UiText.MODE_BICYCLE to "Bicycle",
            UiText.MODE_WALKING to "On foot",
            UiText.MODE_HIKING to "Hiking",
            UiText.MODE_OTHER to "Other",
            UiText.STATUS_PLANNED to "Planned",
            UiText.STATUS_CONFIRMED to "Confirmed",
            UiText.STATUS_COMPLETED to "Completed",
            UiText.STATUS_CANCELLED to "Cancelled",
            UiText.STATUS_DIVERTED to "Diverted",
            UiText.STATUS_UNCONFIRMED to "Unconfirmed",
            UiText.WORKING to "Working…",
            UiText.ROAD_GPS_INFO to "GPS points saved: {0}",
            UiText.CSV_STATUS_REVIEW to "Needs review",
            UiText.CSV_STATUS_READY to "Ready",
            UiText.CSV_STATUS_COMMITTED to "Imported",
            UiText.VISIT_SOURCE_MANUAL to "Manual",
            UiText.VISIT_SOURCE_DERIVED to "Derived from parent visit",
            UiText.ENTITY_CITY to "City",
            UiText.ENTITY_ATTRACTION to "Attraction",
            UiText.ENTITY_PLACE to "Place",
            UiText.ENTITY_COUNTRY to "Country",
            UiText.KEEP_ROW_FAILED to "Could not keep row",
            UiText.SKIP_ROW_FAILED to "Could not skip row",
            UiText.DISTANCE_STRAIGHT to "Straight-line estimate, not road distance",
            UiText.DISTANCE_GPS to "Distance calculated from the recorded GPS track",
            UiText.DISTANCE_UNAVAILABLE to "Distance unavailable",
            UiText.GPS_POINTS_SAVED to "GPS points saved: {0}",
            UiText.GPS_PRECISE_REQUIRED to "Precise location is required for a useful GPS track. Allow precise location, then tap Record again.",
            UiText.ANDROID_GPS_BACKGROUND_DENIED to "Android did not allow background GPS recording. Check location and notification permissions.",
            UiText.IOS_LOCATION_ALWAYS_DENIED to "Always location permission was denied. Allow location access in iOS Settings to record a trip in the background.",
            UiText.IOS_LOCATION_ALWAYS_REQUIRED to "Always location permission is required to record a trip in the background.",
            UiText.GPS_DISABLED to "GPS is disabled. Enable location services to continue recording.",
            UiText.GPS_PERMISSION_REVOKED to "Location permission was revoked. Recording stopped.",
            UiText.GPS_PROVIDER_UNAVAILABLE to "The GPS provider is unavailable.",
            UiText.GPS_NATIVE_ERROR to "The device could not continue GPS recording.",
            UiText.GPS_NOTIFICATION_CHANNEL to "Trip recording",
            UiText.GPS_NOTIFICATION_TITLE to "Tripventory is recording your journey",
            UiText.GPS_NOTIFICATION_TEXT to "GPS recording is active. Tap Stop in Tripventory to finish.",
            UiText.FLIGHT_STATS_TITLE to "Air travel statistics",
            UiText.FLIGHT_STATS_CURRENT_YEAR to "{0} air distance",
            UiText.FLIGHT_STATS_ALL_TIME to "All-time air distance",
            UiText.FLIGHT_STATS_KM_VALUE to "{0} km",
            UiText.FLIGHT_STATS_COMPLETED_SUMMARY to "Completed flights: {0}",
            UiText.FLIGHT_STATS_DIVERTED_NOTE to "Includes {0} diverted flight(s) measured to actual destination",
            UiText.FLIGHT_STATS_PLANNED_LINE to "Planned: {0} flight(s) · {1} km (excluded from flown total)",
            UiText.FLIGHT_STATS_UNCONFIRMED_LINE to "Unconfirmed imports: {0} flight(s) · {1} km (excluded until confirmed)",
            UiText.FLIGHT_STATS_CANCELLED_LINE to "Cancelled: {0} flight(s) (excluded from distance)",
            UiText.FLIGHT_STATS_EMPTY to "No flights recorded yet. Add or import flights to see your current-year and all-time air distance.",
            UiText.FLIGHT_STATS_LOADING to "Calculating air travel statistics…",
            UiText.FLIGHT_STATS_ERROR to "Could not load air travel statistics. Your travel history is not zero.",
            UiText.FLIGHT_STATS_REFRESH_ERROR to "Could not refresh air travel statistics. Showing last loaded values.",
            UiText.FLIGHT_STATS_RETRY to "Retry",
            UiText.FLIGHT_STATS_PARTIAL_NOTE to "Partial estimate: {0} flight segment(s) are missing canonical airport coordinates.",
            UiText.FLIGHT_STATS_METHODOLOGY_TOGGLE to "Distance methodology",
            UiText.FLIGHT_STATS_METHODOLOGY_DETAIL to "Airport-to-airport great-circle estimate (Haversine, R = 6,371.0 km), not actual flown GPS distance. Calendar year {0} uses effective departure time in {1}.",
            UiText.FLIGHT_TIMELINE_TITLE to "Flight history timeline",
            UiText.FLIGHT_TIMELINE_SUBTITLE to "Chronological flight segments grouped by local departure date",
            UiText.FLIGHT_TIMELINE_FILTER_YEAR to "Year",
            UiText.FLIGHT_TIMELINE_FILTER_AIRLINE to "Airline",
            UiText.FLIGHT_TIMELINE_FILTER_AIRPORT to "Airport",
            UiText.FLIGHT_TIMELINE_FILTER_STATUS to "Status",
            UiText.FLIGHT_TIMELINE_FILTER_ALL to "All",
            UiText.FLIGHT_TIMELINE_CLEAR_FILTERS to "Clear filters",
            UiText.FLIGHT_TIMELINE_EMPTY to "No flights in your history yet.",
            UiText.FLIGHT_TIMELINE_EMPTY_FILTERED to "No flights match the selected filters.",
            UiText.FLIGHT_TIMELINE_LOAD_MORE to "Load more flights",
            UiText.FLIGHT_TIMELINE_COUNT_SUMMARY to "Showing {0} of {1} flight(s)",
            UiText.FLIGHT_TIMELINE_PROVENANCE_SCHEDULE to "Schedule source: {0}",
            UiText.FLIGHT_TIMELINE_PROVENANCE_ACTUAL to "Actuals: {0}",
            UiText.FLIGHT_TIMELINE_DIVERTED_TO to "Diverted to {0}",
            UiText.FLIGHT_TIMELINE_ACTUAL_LABEL to "Actual",
            UiText.FLIGHT_TIMELINE_SCHEDULED_LABEL to "Scheduled",
            UiText.FLIGHT_TIMELINE_ERROR to "Could not load flight timeline.",
            UiText.DASHBOARD_FOOTPRINT_TITLE to "Your travel footprint",
            UiText.DASHBOARD_VISITED_COUNTRIES to "Visited countries & territories",
            UiText.DASHBOARD_VISITED_PLACES to "Visited places",
            UiText.DASHBOARD_OPEN_PLACES to "Explore places & countries",
            UiText.DASHBOARD_OPEN_FLIGHTS to "Open flights",
            UiText.DASHBOARD_LOADING to "Loading your travel summary…",
            UiText.DASHBOARD_ERROR to "Could not load your travel summary. Your travel history is not zero.",
            UiText.DASHBOARD_REFRESH_ERROR to "Could not refresh your travel summary. Showing last loaded values.",
            UiText.DASHBOARD_RETRY to "Retry",
            UiText.DASHBOARD_EMPTY_TITLE to "Start your travel logbook",
            UiText.DASHBOARD_EMPTY_BODY to "Add a flight or mark countries and places you have visited. Your footprint and air distance will appear here.",
            UiText.DASHBOARD_PARTIAL_BANNER to "Partial air distance: {0} flight segment(s) are missing canonical airport coordinates.",
            UiText.DASHBOARD_TRANSPORT_TITLE to "Transport activities",
            UiText.DASHBOARD_TRANSPORT_SECONDARY_BADGE to "Optional · Separate from air distance",
            UiText.DASHBOARD_TRANSPORT_OPTIONAL_INVITATION to "No transport activities recorded yet. You can optionally log past journeys by cities visited or record a GPS track when you choose.",
            UiText.DASHBOARD_TRANSPORT_RECORDED_SUMMARY to "Recorded activities: {0} ({1} completed)",
            UiText.DASHBOARD_TRANSPORT_ACTIVE_RECORDINGS to "Active GPS recording(s): {0}",
            UiText.DASHBOARD_TRANSPORT_GPS_DISTANCE to "GPS-recorded distance: {0} km",
            UiText.DASHBOARD_TRANSPORT_SEPARATE_NOTE to "Transport-activity distance is kept separate from air distance.",
            UiText.DASHBOARD_TRANSPORT_OPEN to "Open transport activities",
            UiText.RECAP_TITLE to "Yearly travel recap · {0}",
            UiText.RECAP_PREV_YEAR to "Previous year",
            UiText.RECAP_NEXT_YEAR to "Next year",
            UiText.RECAP_CURRENT_YEAR_BTN to "This year",
            UiText.RECAP_SUMMARY_LINE to "{0} completed flight(s) · {1} km estimated air distance",
            UiText.RECAP_PLANNED_NOTE to "Planned in {0}: {1} flight(s) (excluded from flown totals)",
            UiText.RECAP_PARTIAL_CAVEAT to "Partial year data: {0} flown segment(s) lack airport coordinates.",
            UiText.RECAP_EMPTY_YEAR to "No completed flights recorded in {0}.",
            UiText.MONTHLY_CHART_TITLE to "Monthly flight activity ({0})",
            UiText.MONTHLY_CHART_A11Y_SUMMARY to "Monthly flight activity for {0}: {1} completed flight(s), {2} km total estimated air distance across 12 months.",
            UiText.MONTHLY_CHART_MONTH_A11Y to "{0}: {1} completed flight(s), {2} km",
            UiText.MONTH_SHORT_1 to "Jan",
            UiText.MONTH_SHORT_2 to "Feb",
            UiText.MONTH_SHORT_3 to "Mar",
            UiText.MONTH_SHORT_4 to "Apr",
            UiText.MONTH_SHORT_5 to "May",
            UiText.MONTH_SHORT_6 to "Jun",
            UiText.MONTH_SHORT_7 to "Jul",
            UiText.MONTH_SHORT_8 to "Aug",
            UiText.MONTH_SHORT_9 to "Sep",
            UiText.MONTH_SHORT_10 to "Oct",
            UiText.MONTH_SHORT_11 to "Nov",
            UiText.MONTH_SHORT_12 to "Dec"
        )

        private val POLISH = mapOf(
            UiText.APP_TAGLINE to "Odkrywaj świat.", UiText.APP_DESCRIPTION to "Twoje podróże, odwiedzone miejsca i loty w jednym miejscu.",
            UiText.AUTH_SIGN_IN to "Zaloguj się", UiText.AUTH_DESCRIPTION to "Zaloguj się przez Google, aby synchronizować historię podróży między urządzeniami.",
            UiText.AUTH_CONTINUE_GOOGLE to "Kontynuuj przez Google", UiText.AUTH_WEB_TITLE to "Zaloguj się do Tripventory", UiText.AUTH_CANCEL to "Anuluj", UiText.AUTH_FAILED to "Logowanie przez Google nie powiodło się. Spróbuj ponownie.",
            UiText.AUTH_SIGN_OUT to "Wyloguj się", UiText.AUTH_GOOGLE_ACCOUNT to "Konto Google", UiText.AUTH_RESTORING to "Przywracanie sesji…", UiText.AUTH_SESSION_EXPIRED to "Twoja sesja wygasła. Zaloguj się ponownie przez Google.", UiText.TRAVEL_LOG to "Dziennik podróży",
            UiText.FLIGHT_COUNT to "Loty w historii: {0}", UiText.FLIGHT_ADDED to "Dodano lot {0} do historii podróży", UiText.PLANNED_HINT to "Zaplanowane loty są oddzielone od statystyk zrealizowanych podróży.",
            UiText.OFFLINE_QUEUED to "Synchronizacja offline · w kolejce: {0}", UiText.SYNC_NOW to "Synchronizuj teraz", UiText.OFFLINE_CONFLICT to "Konflikt {0}: {1}",
            UiText.CONFLICT_REVIEW to "Sprawdź tę zmianę", UiText.DISCARD_QUEUED to "Usuń zmianę z kolejki", UiText.SYNC_CONFLICTS to "Zmiany offline wymagające sprawdzenia: {0}",
            UiText.SYNC_APPLIED to "Zsynchronizowane zmiany offline: {0}", UiText.SYNC_REMAINING to "Zmiany offline pozostałe w kolejce: {0}", UiText.SYNC_DONE to "Wszystko jest zsynchronizowane",
            UiText.FLIGHT_ADD to "Dodaj lot", UiText.FLIGHT_HELP to "Wybierz lotniska, datę i lot z listy wyników.", UiText.ORIGIN_AIRPORT to "Lotnisko wylotu",
            UiText.DESTINATION_AIRPORT to "Lotnisko przylotu", UiText.AIRPORT_SEARCH to "Szukaj miasta, lotniska lub kodu IATA", UiText.DEPARTURE_DATE to "Data wylotu",
            UiText.DATE_ISO to "RRRR-MM-DD", UiText.SEARCH_FLIGHTS to "Szukaj lotów", UiText.NO_FLIGHTS to "Nie znaleziono pasujących lotów. Spróbuj innej daty lub trasy.",
            UiText.MATCHING_FLIGHTS to "Pasujące loty", UiText.MY_FLIGHTS to "Moje loty", UiText.SHARED_UI_NOTE to "Ta sama aplikacja działa na Androidzie, iOS i w przeglądarce.",
            UiText.GEO_CREDIT to "Dane geograficzne: GeoNames · CC BY 4.0", UiText.DEMO_DATA to "DANE DEMO", UiText.NOT_REAL_SCHEDULE to "To nie jest rzeczywisty rozkład lotów",
            UiText.ADDING to "Dodawanie…", UiText.ADD_FLIGHT_TO_LOG to "Dodaj lot {0} do mojej historii", UiText.ACTUAL_DETAILS_OPEN to "Wprowadź rzeczywiste dane lotu",
            UiText.ACTUAL_DETAILS_CLOSE to "Zamknij rzeczywiste dane lotu", UiText.ACTUAL_DEPARTURE to "Rzeczywisty wylot · {0}", UiText.LOCAL_DEPARTURE_FORMAT to "Lokalny czas wylotu RRRR-MM-DDTHH:mm",
            UiText.UTC_OFFSET to "Przesunięcie UTC, np. +01:00", UiText.ACTUAL_ARRIVAL to "Rzeczywisty przylot · {0}", UiText.LOCAL_ARRIVAL_FORMAT to "Lokalny czas przylotu RRRR-MM-DDTHH:mm",
            UiText.AIRCRAFT_OPTIONAL to "Rejestracja samolotu (opcjonalnie)", UiText.DIVERTED_IATA to "Rzeczywiste lotnisko docelowe IATA, tylko przy przekierowaniu",
            UiText.SAVE_COMPLETED to "Zapisz jako zrealizowany", UiText.SAVE_DIVERTED to "Zapisz jako przekierowany", UiText.MARK_CANCELLED to "Oznacz jako odwołany",
            UiText.DISMISS to "Zamknij", UiText.GENERIC_ERROR to "Coś poszło nie tak. Spróbuj ponownie.", UiText.SELECT_ORIGIN to "Wybierz lotnisko wylotu z podpowiedzi",
            UiText.SELECT_DESTINATION to "Wybierz lotnisko przylotu z podpowiedzi", UiText.CHECK_SEARCH to "Sprawdź dane wyszukiwania", UiText.FLIGHT_CORRECTION_SAVED to "Zapisano korektę lotu",
            UiText.FLIGHT_CORRECTION_QUEUED to "Korekta zapisana na tym urządzeniu. Zostanie zsynchronizowana po przywróceniu połączenia.", UiText.FLIGHT_CANCELLED to "Lot odwołany",
            UiText.FLIGHT_CANCELLATION_QUEUED to "Odwołanie lotu dodano do kolejki na tym urządzeniu", UiText.ROAD_TITLE to "Podróże", UiText.ROAD_DESCRIPTION to "Zapisuj podróże, które już odbyłeś. Bez planowania tras i nawigacji.",
            UiText.TRAVEL_MODE to "Środek transportu", UiText.RECORD_CURRENT to "Rejestruj bieżącą podróż", UiText.RECORDING_MODE to "Tryb rejestracji: {0}. Jest stały dla tego nagrania.",
            UiText.RECORD_GPS to "Nagraj ślad GPS", UiText.GPS_MOBILE_ONLY to "Nagrywanie GPS jest dostępne w aplikacjach na Androida i iOS.", UiText.WEB_PAST_ONLY to "W wersji webowej możesz dodawać odbyte już podróże.",
            UiText.RECORDING_ACTIVE to "Nagrywanie trwa. Zapisane próbki: {0}", UiText.RESUME_GPS to "Wznów nagrywanie GPS", UiText.STOP_SAVE to "Zatrzymaj i zapisz nagranie",
            UiText.TRAVEL_STATS to "Twoje statystyki podróży", UiText.COUNTRY_DISTANCE to "{0} krajów · {1} znanych km", UiText.CITY_TRIPS to "{0} miast · {1} zapisanych podróży · dystans dostępny dla {2} podróży",
            UiText.DISTANCE_NOTE to "Kraje i terytoria zależne są liczone na podstawie powiązań miasto-kraj. Kilometry podróży historycznych to szacowana odległość w linii prostej między punktami GeoNames, a nie odległość drogowa. Kilometry GPS pochodzą z nagranych punktów; kraj nie jest wyznaczany automatycznie ze śladu GPS.",
            UiText.ADD_PAST_TRIP to "Dodaj odbytą podróż", UiText.TRIP_NAME to "Nazwa podróży", UiText.FROM_DATE to "Od (RRRR-MM-DD)", UiText.TO_DATE to "Do (RRRR-MM-DD)",
            UiText.CITY_SEARCH to "Wyszukaj odwiedzone miasto", UiText.CITY_ORDER_HELP to "Dodawaj miasta w kolejności, w jakiej je odwiedzałeś", UiText.ADD_CITY to "Dodaj miasto", UiText.STOP_ORDER to "Kolejność przystanków",
            UiText.REMOVE to "Usuń", UiText.SAVE_PAST_TRIP to "Zapisz odbytą podróż", UiText.MY_TRIPS to "Moje podróże", UiText.COUNTRIES to "Kraje: {0}", UiText.DELETE_TRIP to "Usuń podróż", UiText.MOVE_STOP_UP to "Przenieś przystanek w górę", UiText.MOVE_STOP_DOWN to "Przenieś przystanek w dół", UiText.VISITED to "Odwiedzone", UiText.NOT_VISITED to "Nieodwiedzone",
            UiText.GPS_SAMPLE_QUEUED to "Próbka GPS zapisana na tym urządzeniu. Zostanie zsynchronizowana po przywróceniu połączenia.", UiText.GPS_CONFLICT to "Konflikt synchronizacji blokuje kolejkę. Nagrywanie wstrzymano. Sprawdź zmianę w kolejce przed wznowieniem.",
            UiText.GPS_QUEUE_WAITING to "Próbki GPS są bezpiecznie zapisane na tym urządzeniu i zsynchronizują się, gdy będzie to możliwe.", UiText.GPS_TRACK_SAVED to "Zapisano ślad GPS",
            UiText.GPS_UNAVAILABLE_WEB to "Nagrywanie GPS na żywo jest dostępne w aplikacjach na Androida i iOS. W wersji webowej możesz dodawać historyczne podróże po miastach.",
            UiText.RECORDING_STARTED to "Rozpoczęto nagrywanie. GPS jest zbierany, gdy nagrywanie pozostaje aktywne.", UiText.LOAD_TRIPS_FAILED to "Nie udało się wczytać podróży",
            UiText.CITY_SEARCH_FAILED to "Wyszukiwanie miast nie powiodło się", UiText.GPS_SYNC_FAILED to "Próbka GPS jest zapisana lokalnie, ale synchronizacja nie powiodła się: {0}",
            UiText.GPS_STORE_FAILED to "Nie udało się zapisać próbki GPS na tym urządzeniu: {0}", UiText.START_RECORDING_FAILED to "Nie udało się rozpocząć nagrywania", UiText.STOP_RECORDING_FAILED to "Nie udało się zatrzymać nagrywania",
            UiText.SAVE_TRIP_FAILED to "Nie udało się zapisać odbytej podróży", UiText.DELETE_TRIP_FAILED to "Nie udało się usunąć podróży", UiText.TRIP_SAVED to "Zapisano odbytą podróż",
            UiText.IMPORT_FLIGHTS to "Importuj historię lotów", UiText.CSV_INTRO to "Wklej eksport CSV. Dane nie trafią do historii, dopóki nie sprawdzisz wierszy i nie zatwierdzisz importu.",
            UiText.CSV_REQUIRED to "Wymagane kolumny: flight_number, origin_iata, destination_iata, scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset",
            UiText.CSV_CONTENT to "Zawartość CSV", UiText.BATCH to "Partia {0} · {1}", UiText.ROW to "Wiersz {0} · {1} · {2}", UiText.NO_FLIGHT_NUMBER to "Brak numeru lotu",
            UiText.KEEP_ROW to "Zachowaj wiersz", UiText.SKIP_ROW to "Pomiń wiersz", UiText.IMPORT_REVIEWED to "Importuj sprawdzone wiersze: {0}", UiText.PREVIEW_CSV to "Podgląd CSV",
            UiText.PREVIEW_CREATED to "Utworzono podgląd. Sprawdź każdy wiersz przed importem.", UiText.PREVIEW_FAILED to "Nie udało się utworzyć podglądu CSV", UiText.IMPORT_COMMITTED to "Import zatwierdzony. Zaimportowane loty pozostają niepotwierdzone do czasu ich sprawdzenia.",
            UiText.IMPORT_FAILED to "Nie udało się zaimportować CSV", UiText.VISIT_HISTORY to "Historia odwiedzin", UiText.VISIT_INTRO to "Zapisuj miejsca, które rzeczywiście odwiedziłeś. Przybliżone daty pozostają przybliżone; sama wizyta na lotnisku nie oznacza automatycznie wizyty w mieście ani kraju.",
            UiText.SEARCH_PLACE to "Szukaj miasta, atrakcji lub miejsca", UiText.SELECTED to "Wybrano: {0}", UiText.DATE_PRECISION to "Dokładność daty", UiText.EXACT_DAY to "Dokładny dzień", UiText.DATE_RANGE to "Zakres dat", UiText.MONTH to "Miesiąc", UiText.YEAR to "Rok",
            UiText.START_DATE to "Data początkowa (RRRR-MM-DD)", UiText.END_DATE to "Data końcowa (taka sama jak początkowa dla jednego dnia)", UiText.STAY_GROUP_ID to "Identyfikator pobytu", UiText.STAY_GROUP_HELP to "Użyj tej samej grupy dla kilku atrakcji odwiedzonych podczas jednego ciągłego pobytu. Utwórz nową grupę, gdy wrócisz podczas innej podróży.",
            UiText.NEW_STAY_GROUP to "Nowa grupa pobytu", UiText.SAVE_VISIT to "Zapisz odwiedziny", UiText.SAVING to "Zapisywanie…", UiText.VISITS_COUNT to "Zapisane odwiedziny · {0}",
            UiText.COLLECTIONS to "Kolekcje", UiText.COLLECTIONS_INTRO to "Twórz własne listy miejsc. Postęp wynika z zapisanej przez Ciebie historii odwiedzin.", UiText.NEW_COLLECTION to "Nowa kolekcja", UiText.CREATE to "Utwórz", UiText.COLLECTION_CREATED to "Utworzono kolekcję", UiText.ADD_PLACE to "Dodaj miejsce", UiText.PLACE_ADDED to "Dodano: {0}", UiText.COLLECTION_PROGRESS to "{0} · odwiedzone: {1}/{2}",
            UiText.VISIT_SAVED to "Zapisano odwiedziny", UiText.VISIT_SAVED_PARENT to "Zapisano odwiedziny wraz z jawną wizytą nadrzędną", UiText.VISIT_SAVED_OFFLINE to "Odwiedziny zapisano na tym urządzeniu. Zostaną zsynchronizowane po przywróceniu połączenia.", UiText.VISIT_OFFLINE_FAILED to "Nie udało się zapisać odwiedzin offline",
            UiText.LOAD_VISITS_FAILED to "Nie udało się wczytać odwiedzin", UiText.LOAD_COLLECTIONS_FAILED to "Nie udało się wczytać kolekcji", UiText.LOAD_MEMBERS_FAILED to "Nie udało się wczytać elementów kolekcji", UiText.CREATE_COLLECTION_FAILED to "Nie udało się utworzyć kolekcji", UiText.ADD_MEMBER_FAILED to "Nie udało się dodać elementu", UiText.REMOVE_MEMBER_FAILED to "Nie udało się usunąć elementu",
            UiText.CSV_MISSING_FLIGHT to "Numer lotu jest wymagany", UiText.CSV_INVALID_ORIGIN to "Port wylotu musi mieć trzyznakowy kod IATA", UiText.CSV_INVALID_DESTINATION to "Port docelowy musi mieć inny trzyznakowy kod IATA", UiText.CSV_UNKNOWN_ORIGIN to "Lotniska wylotu nie ma w katalogu", UiText.CSV_UNKNOWN_DESTINATION to "Lotniska docelowego nie ma w katalogu", UiText.CSV_INVALID_ROUTE_TIME to "Przylot musi nastąpić po wylocie", UiText.CSV_INVALID_DEPARTURE to "Lokalny czas wylotu, strefa IANA i przesunięcie muszą być poprawne i spójne", UiText.CSV_INVALID_ARRIVAL to "Lokalny czas przylotu, strefa IANA i przesunięcie muszą być poprawne i spójne", UiText.CSV_DUPLICATE to "Dokładny duplikat wiersza CSV {0}", UiText.CSV_ALREADY_IMPORTED to "Identyczny lot znajduje się już w historii podróży", UiText.CSV_AMBIGUOUS to "Lot o tym numerze i trasie już istnieje w tym dniu lokalnym", UiText.CSV_OVERLAP to "Ten lot nakłada się na istniejącą lub wcześniej zaimportowaną aktywność",
            UiText.LANGUAGE to "Język", UiText.LANGUAGE_SYSTEM to "Użyj języka urządzenia", UiText.MODE_CAR to "Samochód", UiText.MODE_MOTORCYCLE to "Motocykl", UiText.MODE_CAMPER to "Kamper", UiText.MODE_TRAIN to "Pociąg", UiText.MODE_BUS to "Autobus", UiText.MODE_FERRY to "Prom", UiText.MODE_BICYCLE to "Rower", UiText.MODE_WALKING to "Pieszo", UiText.MODE_HIKING to "Trekking", UiText.MODE_OTHER to "Inny",
            UiText.STATUS_PLANNED to "Zaplanowany", UiText.STATUS_CONFIRMED to "Potwierdzony", UiText.STATUS_COMPLETED to "Zrealizowany", UiText.STATUS_CANCELLED to "Odwołany", UiText.STATUS_DIVERTED to "Przekierowany", UiText.STATUS_UNCONFIRMED to "Niepotwierdzony",
            UiText.WORKING to "Przetwarzanie…", UiText.ROAD_GPS_INFO to "Zapisane punkty GPS: {0}",
            UiText.CSV_STATUS_REVIEW to "Wymaga sprawdzenia", UiText.CSV_STATUS_READY to "Gotowy", UiText.CSV_STATUS_COMMITTED to "Zaimportowano",
            UiText.VISIT_SOURCE_MANUAL to "Ręcznie", UiText.VISIT_SOURCE_DERIVED to "Wynik wizyty nadrzędnej",
            UiText.ENTITY_CITY to "Miasto", UiText.ENTITY_ATTRACTION to "Atrakcja", UiText.ENTITY_PLACE to "Miejsce", UiText.ENTITY_COUNTRY to "Kraj",
            UiText.KEEP_ROW_FAILED to "Nie udało się zachować wiersza", UiText.SKIP_ROW_FAILED to "Nie udało się pominąć wiersza",
            UiText.DISTANCE_STRAIGHT to "Szacunek w linii prostej, nie odległość drogowa", UiText.DISTANCE_GPS to "Odległość obliczona z nagranego śladu GPS", UiText.DISTANCE_UNAVAILABLE to "Brak danych o odległości", UiText.GPS_POINTS_SAVED to "Zapisane punkty GPS: {0}",
            UiText.GPS_PRECISE_REQUIRED to "Do uzyskania użytecznego śladu GPS potrzebna jest dokładna lokalizacja. Zezwól na dokładną lokalizację i ponownie wybierz Nagrywaj.",
            UiText.ANDROID_GPS_BACKGROUND_DENIED to "Android nie zezwolił na nagrywanie GPS w tle. Sprawdź uprawnienia lokalizacji i powiadomień.",
            UiText.IOS_LOCATION_ALWAYS_DENIED to "Odmówiono dostępu do lokalizacji Zawsze. Włącz go w Ustawieniach iOS, aby nagrywać podróż w tle.",
            UiText.IOS_LOCATION_ALWAYS_REQUIRED to "Do nagrywania podróży w tle wymagany jest dostęp do lokalizacji Zawsze.",
            UiText.GPS_DISABLED to "GPS jest wyłączony. Włącz usługi lokalizacji, aby kontynuować nagrywanie.",
            UiText.GPS_PERMISSION_REVOKED to "Uprawnienie do lokalizacji zostało cofnięte. Nagrywanie zatrzymano.",
            UiText.GPS_PROVIDER_UNAVAILABLE to "Usługa GPS jest niedostępna.",
            UiText.GPS_NATIVE_ERROR to "Urządzenie nie może kontynuować nagrywania GPS.",
            UiText.GPS_NOTIFICATION_CHANNEL to "Rejestrowanie podróży",
            UiText.GPS_NOTIFICATION_TITLE to "Tripventory rejestruje Twoją podróż",
            UiText.GPS_NOTIFICATION_TEXT to "Nagrywanie GPS jest aktywne. Wybierz Zatrzymaj w Tripventory, aby zakończyć."
        )

        // The remaining locales use the same key set and are fully offline. Phrases are kept short
        // so they fit the compact Compose controls on phones as well as the web layout.
        private val GERMAN = englishOverrides(
            UiText.APP_TAGLINE to "Entdecke die Welt.", UiText.APP_DESCRIPTION to "Deine Reisen, besuchten Orte und Flüge an einem Ort.",
            UiText.AUTH_SIGN_IN to "Anmelden", UiText.AUTH_DESCRIPTION to "Melde dich mit Google an, um deinen Reiseverlauf auf allen Geräten zu synchronisieren.", UiText.AUTH_CONTINUE_GOOGLE to "Mit Google fortfahren", UiText.AUTH_FAILED to "Google-Anmeldung fehlgeschlagen. Bitte versuche es erneut.", UiText.AUTH_SIGN_OUT to "Abmelden", UiText.AUTH_GOOGLE_ACCOUNT to "Google-Konto", UiText.TRAVEL_LOG to "Dein Reiseverlauf", UiText.FLIGHT_COUNT to "Flüge im Verlauf: {0}", UiText.PLANNED_HINT to "Geplante Flüge werden getrennt von abgeschlossenen Reisen gezählt.",
            UiText.SYNC_NOW to "Jetzt synchronisieren", UiText.FLIGHT_ADD to "Flug hinzufügen", UiText.FLIGHT_HELP to "Wähle Flughäfen und ein Datum aus und wähle anschließend deinen Flug.", UiText.ORIGIN_AIRPORT to "Abflughafen", UiText.DESTINATION_AIRPORT to "Zielflughafen", UiText.AIRPORT_SEARCH to "Stadt, Flughafen oder IATA-Code suchen", UiText.DEPARTURE_DATE to "Abflugdatum", UiText.SEARCH_FLIGHTS to "Flüge suchen", UiText.NO_FLIGHTS to "Keine passenden Flüge gefunden. Probiere ein anderes Datum oder eine andere Route.", UiText.MATCHING_FLIGHTS to "Passende Flüge", UiText.MY_FLIGHTS to "Meine Flüge", UiText.DISMISS to "Schließen",
            UiText.ROAD_TITLE to "Reisen", UiText.ROAD_DESCRIPTION to "Halte bereits unternommene Reisen fest. Keine Routenplanung oder Navigation.", UiText.TRAVEL_MODE to "Verkehrsmittel", UiText.RECORD_CURRENT to "Aktuelle Reise aufzeichnen", UiText.RECORD_GPS to "GPS-Track aufzeichnen", UiText.RECORDING_MODE to "Aufzeichnungsmodus: {0}. Er bleibt für diese Aufzeichnung festgelegt.", UiText.GPS_MOBILE_ONLY to "GPS-Aufzeichnung ist in den Android- und iOS-Apps verfügbar.", UiText.WEB_PAST_ONLY to "In der Web-App kannst du bereits unternommene Reisen hinzufügen.", UiText.RECORDING_ACTIVE to "Aufzeichnung läuft. Gespeicherte Messpunkte: {0}", UiText.RESUME_GPS to "GPS-Aufzeichnung fortsetzen", UiText.STOP_SAVE to "Aufzeichnung stoppen und speichern", UiText.TRAVEL_STATS to "Deine Reisestatistik", UiText.COUNTRY_DISTANCE to "{0} Länder · {1} bekannte km", UiText.CITY_TRIPS to "{0} Städte · {1} gespeicherte Reisen · Entfernung für {2} Reisen verfügbar", UiText.ADD_PAST_TRIP to "Vergangene Reise hinzufügen", UiText.TRIP_NAME to "Reisename", UiText.FROM_DATE to "Von (JJJJ-MM-TT)", UiText.TO_DATE to "Bis (JJJJ-MM-TT)", UiText.CITY_SEARCH to "Besuchte Stadt suchen", UiText.CITY_ORDER_HELP to "Städte in der Reihenfolge des Besuchs hinzufügen", UiText.STOP_ORDER to "Reihenfolge der Stopps", UiText.SAVE_PAST_TRIP to "Vergangene Reise speichern", UiText.MY_TRIPS to "Meine Reisen", UiText.COUNTRIES to "Länder: {0}", UiText.DELETE_TRIP to "Reise löschen",
            UiText.IMPORT_FLIGHTS to "Flugverlauf importieren", UiText.CSV_INTRO to "Füge einen CSV-Export ein. Nichts wird übernommen, bevor du die Zeilen geprüft und den Import bestätigt hast.", UiText.CSV_CONTENT to "CSV-Inhalt", UiText.PREVIEW_CSV to "CSV-Vorschau", UiText.KEEP_ROW to "Zeile behalten", UiText.SKIP_ROW to "Zeile überspringen", UiText.IMPORT_REVIEWED to "{0} geprüfte Zeile(n) importieren", UiText.VISIT_HISTORY to "Besuchsverlauf", UiText.VISIT_INTRO to "Erfasse Orte, die du tatsächlich besucht hast. Ungefähre Daten bleiben ungefähre Angaben; ein Flughafenbesuch zählt nicht automatisch als Stadt- oder Länderbesuch.", UiText.SEARCH_PLACE to "Stadt, Sehenswürdigkeit oder Ort suchen", UiText.DATE_PRECISION to "Datumsgenauigkeit", UiText.EXACT_DAY to "Genauer Tag", UiText.DATE_RANGE to "Zeitraum", UiText.MONTH to "Monat", UiText.YEAR to "Jahr", UiText.START_DATE to "Startdatum (JJJJ-MM-TT)", UiText.END_DATE to "Enddatum (bei einem Tag identisch)", UiText.NEW_STAY_GROUP to "Neue Aufenthaltsgruppe", UiText.SAVE_VISIT to "Besuch speichern", UiText.SAVING to "Speichern…", UiText.COLLECTIONS to "Sammlungen", UiText.COLLECTIONS_INTRO to "Erstelle eigene Ortslisten. Der Fortschritt basiert auf deinen gespeicherten Besuchen.", UiText.NEW_COLLECTION to "Neue Sammlung", UiText.CREATE to "Erstellen", UiText.ADD_PLACE to "Ort hinzufügen", UiText.REMOVE to "Entfernen", UiText.DELETE_TRIP to "Reise löschen", UiText.LANGUAGE to "Sprache", UiText.LANGUAGE_SYSTEM to "Gerätesprache verwenden", UiText.MODE_CAR to "Auto", UiText.MODE_MOTORCYCLE to "Motorrad", UiText.MODE_CAMPER to "Wohnmobil", UiText.MODE_TRAIN to "Zug", UiText.MODE_BUS to "Bus", UiText.MODE_FERRY to "Fähre", UiText.MODE_BICYCLE to "Fahrrad", UiText.MODE_WALKING to "Zu Fuß", UiText.MODE_HIKING to "Wandern", UiText.MODE_OTHER to "Andere"
        )

        private val SPANISH = englishOverrides(
            UiText.APP_TAGLINE to "Descubre el mundo.", UiText.APP_DESCRIPTION to "Tus viajes, lugares visitados y vuelos en un solo lugar.", UiText.AUTH_SIGN_IN to "Iniciar sesión", UiText.AUTH_DESCRIPTION to "Inicia sesión con Google para sincronizar tu historial de viajes entre dispositivos.", UiText.AUTH_CONTINUE_GOOGLE to "Continuar con Google", UiText.AUTH_FAILED to "No se pudo iniciar sesión con Google. Inténtalo de nuevo.", UiText.AUTH_SIGN_OUT to "Cerrar sesión", UiText.TRAVEL_LOG to "Tu diario de viajes", UiText.FLIGHT_COUNT to "Vuelos en tu historial: {0}", UiText.PLANNED_HINT to "Los vuelos planificados se mantienen separados de las estadísticas de viajes completados.",
            UiText.SYNC_NOW to "Sincronizar ahora", UiText.FLIGHT_ADD to "Añadir un vuelo", UiText.FLIGHT_HELP to "Elige los aeropuertos, selecciona una fecha y escoge tu vuelo en los resultados.", UiText.ORIGIN_AIRPORT to "Aeropuerto de origen", UiText.DESTINATION_AIRPORT to "Aeropuerto de destino", UiText.AIRPORT_SEARCH to "Buscar ciudad, aeropuerto o código IATA", UiText.DEPARTURE_DATE to "Fecha de salida", UiText.SEARCH_FLIGHTS to "Buscar vuelos", UiText.NO_FLIGHTS to "No se encontraron vuelos. Prueba otra fecha o ruta.", UiText.MATCHING_FLIGHTS to "Vuelos coincidentes", UiText.MY_FLIGHTS to "Mis vuelos", UiText.DISMISS to "Cerrar",
            UiText.ROAD_TITLE to "Viajes", UiText.ROAD_DESCRIPTION to "Guarda los viajes que ya has realizado. Sin planificación de rutas ni navegación.", UiText.TRAVEL_MODE to "Medio de transporte", UiText.RECORD_CURRENT to "Registrar un viaje actual", UiText.RECORD_GPS to "Grabar ruta GPS", UiText.RECORDING_MODE to "Modo de grabación: {0}. Se mantiene fijo durante esta grabación.", UiText.GPS_MOBILE_ONLY to "La grabación GPS está disponible en las aplicaciones de Android e iOS.", UiText.WEB_PAST_ONLY to "En la web puedes añadir viajes que ya hayas realizado.", UiText.RECORDING_ACTIVE to "Grabación activa. Puntos guardados: {0}", UiText.RESUME_GPS to "Reanudar grabación GPS", UiText.STOP_SAVE to "Detener y guardar grabación", UiText.TRAVEL_STATS to "Tus estadísticas de viaje", UiText.COUNTRY_DISTANCE to "{0} países · {1} km conocidos", UiText.CITY_TRIPS to "{0} ciudades · {1} viajes guardados · distancia disponible para {2} viajes", UiText.ADD_PAST_TRIP to "Añadir un viaje pasado", UiText.TRIP_NAME to "Nombre del viaje", UiText.FROM_DATE to "Desde (AAAA-MM-DD)", UiText.TO_DATE to "Hasta (AAAA-MM-DD)", UiText.CITY_SEARCH to "Buscar una ciudad que visitaste", UiText.CITY_ORDER_HELP to "Añade las ciudades en el orden en que las visitaste", UiText.STOP_ORDER to "Orden de las paradas", UiText.SAVE_PAST_TRIP to "Guardar viaje pasado", UiText.MY_TRIPS to "Mis viajes", UiText.COUNTRIES to "Países: {0}", UiText.DELETE_TRIP to "Eliminar viaje",
            UiText.IMPORT_FLIGHTS to "Importar historial de vuelos", UiText.CSV_INTRO to "Pega una exportación CSV. Nada se añadirá a tu historial hasta que revises las filas y confirmes la importación.", UiText.CSV_CONTENT to "Contenido CSV", UiText.PREVIEW_CSV to "Vista previa CSV", UiText.KEEP_ROW to "Conservar fila", UiText.SKIP_ROW to "Omitir fila", UiText.IMPORT_REVIEWED to "Importar {0} fila(s) revisada(s)", UiText.VISIT_HISTORY to "Historial de visitas", UiText.VISIT_INTRO to "Registra lugares que realmente has visitado. Las fechas aproximadas siguen siendo aproximadas; visitar un aeropuerto no cuenta automáticamente como visitar una ciudad o un país.", UiText.SEARCH_PLACE to "Buscar ciudad, atracción o lugar", UiText.DATE_PRECISION to "Precisión de la fecha", UiText.EXACT_DAY to "Día exacto", UiText.DATE_RANGE to "Rango de fechas", UiText.MONTH to "Mes", UiText.YEAR to "Año", UiText.START_DATE to "Fecha de inicio (AAAA-MM-DD)", UiText.END_DATE to "Fecha final (igual al inicio para un solo día)", UiText.NEW_STAY_GROUP to "Nuevo grupo de estancia", UiText.SAVE_VISIT to "Guardar visita", UiText.SAVING to "Guardando…", UiText.COLLECTIONS to "Colecciones", UiText.COLLECTIONS_INTRO to "Crea tus propias listas de lugares. El progreso refleja el historial de visitas registrado.", UiText.NEW_COLLECTION to "Nueva colección", UiText.CREATE to "Crear", UiText.ADD_PLACE to "Añadir un lugar", UiText.REMOVE to "Quitar", UiText.LANGUAGE to "Idioma", UiText.LANGUAGE_SYSTEM to "Usar idioma del dispositivo", UiText.MODE_CAR to "Coche", UiText.MODE_MOTORCYCLE to "Motocicleta", UiText.MODE_CAMPER to "Autocaravana", UiText.MODE_TRAIN to "Tren", UiText.MODE_BUS to "Autobús", UiText.MODE_FERRY to "Ferri", UiText.MODE_BICYCLE to "Bicicleta", UiText.MODE_WALKING to "A pie", UiText.MODE_HIKING to "Senderismo", UiText.MODE_OTHER to "Otro"
        )

        private val FRENCH = englishOverrides(
            UiText.APP_TAGLINE to "Explorez le monde.", UiText.APP_DESCRIPTION to "Vos voyages, lieux visités et vols au même endroit.", UiText.AUTH_SIGN_IN to "Se connecter", UiText.AUTH_DESCRIPTION to "Connectez-vous avec Google pour synchroniser votre historique de voyage sur tous vos appareils.", UiText.AUTH_CONTINUE_GOOGLE to "Continuer avec Google", UiText.AUTH_FAILED to "La connexion Google a échoué. Veuillez réessayer.", UiText.AUTH_SIGN_OUT to "Se déconnecter", UiText.TRAVEL_LOG to "Votre carnet de voyage", UiText.FLIGHT_COUNT to "Vols dans votre historique : {0}", UiText.PLANNED_HINT to "Les vols prévus restent séparés des statistiques de voyage effectué.",
            UiText.SYNC_NOW to "Synchroniser", UiText.FLIGHT_ADD to "Ajouter un vol", UiText.FLIGHT_HELP to "Choisissez les aéroports, une date et un vol dans les résultats.", UiText.ORIGIN_AIRPORT to "Aéroport de départ", UiText.DESTINATION_AIRPORT to "Aéroport d’arrivée", UiText.AIRPORT_SEARCH to "Rechercher une ville, un aéroport ou un code IATA", UiText.DEPARTURE_DATE to "Date de départ", UiText.SEARCH_FLIGHTS to "Rechercher des vols", UiText.NO_FLIGHTS to "Aucun vol correspondant. Essayez une autre date ou un autre itinéraire.", UiText.MATCHING_FLIGHTS to "Vols correspondants", UiText.MY_FLIGHTS to "Mes vols", UiText.DISMISS to "Fermer",
            UiText.ROAD_TITLE to "Voyages", UiText.ROAD_DESCRIPTION to "Enregistrez les voyages déjà effectués. Pas de planification d’itinéraire ni de navigation.", UiText.TRAVEL_MODE to "Mode de transport", UiText.RECORD_CURRENT to "Enregistrer un voyage en cours", UiText.RECORD_GPS to "Enregistrer le tracé GPS", UiText.RECORDING_MODE to "Mode d’enregistrement : {0}. Il reste fixe pendant cet enregistrement.", UiText.GPS_MOBILE_ONLY to "L’enregistrement GPS est disponible dans les applications Android et iOS.", UiText.WEB_PAST_ONLY to "Sur le web, vous pouvez ajouter des voyages déjà effectués.", UiText.RECORDING_ACTIVE to "Enregistrement actif. Échantillons enregistrés : {0}", UiText.RESUME_GPS to "Reprendre l’enregistrement GPS", UiText.STOP_SAVE to "Arrêter et enregistrer", UiText.TRAVEL_STATS to "Vos statistiques de voyage", UiText.COUNTRY_DISTANCE to "{0} pays · {1} km connus", UiText.CITY_TRIPS to "{0} villes · {1} voyages enregistrés · distance disponible pour {2} voyages", UiText.ADD_PAST_TRIP to "Ajouter un voyage passé", UiText.TRIP_NAME to "Nom du voyage", UiText.FROM_DATE to "Du (AAAA-MM-JJ)", UiText.TO_DATE to "Au (AAAA-MM-JJ)", UiText.CITY_SEARCH to "Rechercher une ville visitée", UiText.CITY_ORDER_HELP to "Ajoutez les villes dans l’ordre de votre visite", UiText.STOP_ORDER to "Ordre des étapes", UiText.SAVE_PAST_TRIP to "Enregistrer le voyage passé", UiText.MY_TRIPS to "Mes voyages", UiText.COUNTRIES to "Pays : {0}", UiText.DELETE_TRIP to "Supprimer le voyage",
            UiText.IMPORT_FLIGHTS to "Importer l’historique des vols", UiText.CSV_INTRO to "Collez un export CSV. Rien n’est ajouté à votre historique avant la vérification des lignes et la validation de l’import.", UiText.CSV_CONTENT to "Contenu CSV", UiText.PREVIEW_CSV to "Aperçu CSV", UiText.KEEP_ROW to "Conserver la ligne", UiText.SKIP_ROW to "Ignorer la ligne", UiText.IMPORT_REVIEWED to "Importer {0} ligne(s) vérifiée(s)", UiText.VISIT_HISTORY to "Historique des visites", UiText.VISIT_INTRO to "Enregistrez les lieux que vous avez réellement visités. Les dates approximatives restent approximatives ; une visite à l’aéroport ne devient pas automatiquement une visite de la ville ou du pays.", UiText.SEARCH_PLACE to "Rechercher une ville, une attraction ou un lieu", UiText.DATE_PRECISION to "Précision de la date", UiText.EXACT_DAY to "Jour exact", UiText.DATE_RANGE to "Période", UiText.MONTH to "Mois", UiText.YEAR to "Année", UiText.START_DATE to "Date de début (AAAA-MM-JJ)", UiText.END_DATE to "Date de fin (identique pour un jour unique)", UiText.NEW_STAY_GROUP to "Nouveau groupe de séjour", UiText.SAVE_VISIT to "Enregistrer la visite", UiText.SAVING to "Enregistrement…", UiText.COLLECTIONS to "Collections", UiText.COLLECTIONS_INTRO to "Créez vos listes de lieux. La progression reflète l’historique de visites enregistré.", UiText.NEW_COLLECTION to "Nouvelle collection", UiText.CREATE to "Créer", UiText.ADD_PLACE to "Ajouter un lieu", UiText.REMOVE to "Retirer", UiText.LANGUAGE to "Langue", UiText.LANGUAGE_SYSTEM to "Utiliser la langue de l’appareil", UiText.MODE_CAR to "Voiture", UiText.MODE_MOTORCYCLE to "Moto", UiText.MODE_CAMPER to "Camping-car", UiText.MODE_TRAIN to "Train", UiText.MODE_BUS to "Bus", UiText.MODE_FERRY to "Ferry", UiText.MODE_BICYCLE to "Vélo", UiText.MODE_WALKING to "À pied", UiText.MODE_HIKING to "Randonnée", UiText.MODE_OTHER to "Autre"
        )

        private val ITALIAN = englishOverrides(
            UiText.APP_TAGLINE to "Scopri il mondo.", UiText.APP_DESCRIPTION to "I tuoi viaggi, luoghi visitati e voli in un unico posto.", UiText.AUTH_SIGN_IN to "Accedi", UiText.AUTH_DESCRIPTION to "Accedi con Google per sincronizzare la cronologia dei viaggi su tutti i tuoi dispositivi.", UiText.AUTH_CONTINUE_GOOGLE to "Continua con Google", UiText.AUTH_FAILED to "Accesso con Google non riuscito. Riprova.", UiText.AUTH_SIGN_OUT to "Esci", UiText.TRAVEL_LOG to "Il tuo diario di viaggio", UiText.FLIGHT_COUNT to "Voli nella cronologia: {0}", UiText.PLANNED_HINT to "I voli pianificati restano separati dalle statistiche dei viaggi completati.",
            UiText.SYNC_NOW to "Sincronizza ora", UiText.FLIGHT_ADD to "Aggiungi un volo", UiText.FLIGHT_HELP to "Scegli gli aeroporti, una data e il volo dai risultati.", UiText.ORIGIN_AIRPORT to "Aeroporto di partenza", UiText.DESTINATION_AIRPORT to "Aeroporto di arrivo", UiText.AIRPORT_SEARCH to "Cerca città, aeroporto o codice IATA", UiText.DEPARTURE_DATE to "Data di partenza", UiText.SEARCH_FLIGHTS to "Cerca voli", UiText.NO_FLIGHTS to "Nessun volo trovato. Prova un'altra data o tratta.", UiText.MATCHING_FLIGHTS to "Voli corrispondenti", UiText.MY_FLIGHTS to "I miei voli", UiText.DISMISS to "Chiudi",
            UiText.ROAD_TITLE to "Viaggi", UiText.ROAD_DESCRIPTION to "Registra i viaggi che hai già fatto. Nessuna pianificazione di percorsi o navigazione.", UiText.TRAVEL_MODE to "Mezzo di trasporto", UiText.RECORD_CURRENT to "Registra un viaggio in corso", UiText.RECORD_GPS to "Registra traccia GPS", UiText.RECORDING_MODE to "Modalità di registrazione: {0}. Resta fissa per questa registrazione.", UiText.GPS_MOBILE_ONLY to "La registrazione GPS è disponibile nelle app Android e iOS.", UiText.WEB_PAST_ONLY to "Sul web puoi aggiungere viaggi già effettuati.", UiText.RECORDING_ACTIVE to "Registrazione attiva. Campioni salvati: {0}", UiText.RESUME_GPS to "Riprendi registrazione GPS", UiText.STOP_SAVE to "Interrompi e salva", UiText.TRAVEL_STATS to "Statistiche di viaggio", UiText.COUNTRY_DISTANCE to "{0} paesi · {1} km noti", UiText.CITY_TRIPS to "{0} città · {1} viaggi salvati · distanza disponibile per {2} viaggi", UiText.ADD_PAST_TRIP to "Aggiungi un viaggio passato", UiText.TRIP_NAME to "Nome del viaggio", UiText.FROM_DATE to "Dal (AAAA-MM-GG)", UiText.TO_DATE to "Al (AAAA-MM-GG)", UiText.CITY_SEARCH to "Cerca una città visitata", UiText.CITY_ORDER_HELP to "Aggiungi le città nell'ordine in cui le hai visitate", UiText.STOP_ORDER to "Ordine delle tappe", UiText.SAVE_PAST_TRIP to "Salva viaggio passato", UiText.MY_TRIPS to "I miei viaggi", UiText.COUNTRIES to "Paesi: {0}", UiText.DELETE_TRIP to "Elimina viaggio",
            UiText.IMPORT_FLIGHTS to "Importa cronologia voli", UiText.CSV_INTRO to "Incolla un'esportazione CSV. Nulla entra nella cronologia finché non controlli le righe e confermi l'importazione.", UiText.CSV_CONTENT to "Contenuto CSV", UiText.PREVIEW_CSV to "Anteprima CSV", UiText.KEEP_ROW to "Mantieni riga", UiText.SKIP_ROW to "Salta riga", UiText.IMPORT_REVIEWED to "Importa {0} righe verificate", UiText.VISIT_HISTORY to "Cronologia visite", UiText.VISIT_INTRO to "Registra i luoghi che hai visitato davvero. Le date approssimative restano tali; una visita in aeroporto non diventa automaticamente una visita alla città o al paese.", UiText.SEARCH_PLACE to "Cerca città, attrazione o luogo", UiText.DATE_PRECISION to "Precisione della data", UiText.EXACT_DAY to "Giorno esatto", UiText.DATE_RANGE to "Intervallo di date", UiText.MONTH to "Mese", UiText.YEAR to "Anno", UiText.START_DATE to "Data iniziale (AAAA-MM-GG)", UiText.END_DATE to "Data finale (uguale all'inizio per un solo giorno)", UiText.NEW_STAY_GROUP to "Nuovo gruppo di soggiorno", UiText.SAVE_VISIT to "Salva visita", UiText.SAVING to "Salvataggio…", UiText.COLLECTIONS to "Raccolte", UiText.COLLECTIONS_INTRO to "Crea le tue liste di luoghi. I progressi riflettono le visite che hai registrato.", UiText.NEW_COLLECTION to "Nuova raccolta", UiText.CREATE to "Crea", UiText.ADD_PLACE to "Aggiungi luogo", UiText.REMOVE to "Rimuovi", UiText.LANGUAGE to "Lingua", UiText.LANGUAGE_SYSTEM to "Usa la lingua del dispositivo", UiText.MODE_CAR to "Auto", UiText.MODE_MOTORCYCLE to "Moto", UiText.MODE_CAMPER to "Camper", UiText.MODE_TRAIN to "Treno", UiText.MODE_BUS to "Autobus", UiText.MODE_FERRY to "Traghetto", UiText.MODE_BICYCLE to "Bicicletta", UiText.MODE_WALKING to "A piedi", UiText.MODE_HIKING to "Escursionismo", UiText.MODE_OTHER to "Altro"
        )

        private val PORTUGUESE = englishOverrides(
            UiText.APP_TAGLINE to "Explore o mundo.", UiText.APP_DESCRIPTION to "Suas viagens, lugares visitados e voos em um só lugar.", UiText.AUTH_SIGN_IN to "Entrar", UiText.AUTH_DESCRIPTION to "Entre com o Google para sincronizar seu histórico de viagens entre dispositivos.", UiText.AUTH_CONTINUE_GOOGLE to "Continuar com o Google", UiText.AUTH_FAILED to "Não foi possível entrar com o Google. Tente novamente.", UiText.AUTH_SIGN_OUT to "Sair", UiText.TRAVEL_LOG to "Seu diário de viagens", UiText.FLIGHT_COUNT to "Voos no histórico: {0}", UiText.PLANNED_HINT to "Voos planejados ficam separados das estatísticas de viagens concluídas.",
            UiText.SYNC_NOW to "Sincronizar agora", UiText.FLIGHT_ADD to "Adicionar voo", UiText.FLIGHT_HELP to "Escolha os aeroportos, selecione a data e escolha seu voo nos resultados.", UiText.ORIGIN_AIRPORT to "Aeroporto de origem", UiText.DESTINATION_AIRPORT to "Aeroporto de destino", UiText.AIRPORT_SEARCH to "Buscar cidade, aeroporto ou código IATA", UiText.DEPARTURE_DATE to "Data de partida", UiText.SEARCH_FLIGHTS to "Buscar voos", UiText.NO_FLIGHTS to "Nenhum voo encontrado. Tente outra data ou rota.", UiText.MATCHING_FLIGHTS to "Voos encontrados", UiText.MY_FLIGHTS to "Meus voos", UiText.DISMISS to "Fechar",
            UiText.ROAD_TITLE to "Viagens", UiText.ROAD_DESCRIPTION to "Registre viagens que você já fez. Sem planejamento de rotas ou navegação.", UiText.TRAVEL_MODE to "Meio de transporte", UiText.RECORD_CURRENT to "Registrar uma viagem atual", UiText.RECORD_GPS to "Gravar trajeto GPS", UiText.RECORDING_MODE to "Modo de gravação: {0}. Ele permanece fixo durante esta gravação.", UiText.GPS_MOBILE_ONLY to "A gravação GPS está disponível nos aplicativos Android e iOS.", UiText.WEB_PAST_ONLY to "Na web, você pode adicionar viagens que já realizou.", UiText.RECORDING_ACTIVE to "Gravação ativa. Pontos salvos: {0}", UiText.RESUME_GPS to "Retomar gravação GPS", UiText.STOP_SAVE to "Parar e salvar gravação", UiText.TRAVEL_STATS to "Suas estatísticas de viagem", UiText.COUNTRY_DISTANCE to "{0} países · {1} km conhecidos", UiText.CITY_TRIPS to "{0} cidades · {1} viagens salvas · distância disponível para {2} viagens", UiText.ADD_PAST_TRIP to "Adicionar viagem passada", UiText.TRIP_NAME to "Nome da viagem", UiText.FROM_DATE to "De (AAAA-MM-DD)", UiText.TO_DATE to "Até (AAAA-MM-DD)", UiText.CITY_SEARCH to "Buscar uma cidade que você visitou", UiText.CITY_ORDER_HELP to "Adicione as cidades na ordem em que as visitou", UiText.STOP_ORDER to "Ordem das paradas", UiText.SAVE_PAST_TRIP to "Salvar viagem passada", UiText.MY_TRIPS to "Minhas viagens", UiText.COUNTRIES to "Países: {0}", UiText.DELETE_TRIP to "Excluir viagem",
            UiText.IMPORT_FLIGHTS to "Importar histórico de voos", UiText.CSV_INTRO to "Cole uma exportação CSV. Nada será adicionado ao histórico até você revisar as linhas e confirmar a importação.", UiText.CSV_CONTENT to "Conteúdo CSV", UiText.PREVIEW_CSV to "Prévia do CSV", UiText.KEEP_ROW to "Manter linha", UiText.SKIP_ROW to "Ignorar linha", UiText.IMPORT_REVIEWED to "Importar {0} linha(s) revisada(s)", UiText.VISIT_HISTORY to "Histórico de visitas", UiText.VISIT_INTRO to "Registre lugares que você realmente visitou. Datas aproximadas continuam aproximadas; visitar um aeroporto não conta automaticamente como visitar a cidade ou o país.", UiText.SEARCH_PLACE to "Buscar cidade, atração ou lugar", UiText.DATE_PRECISION to "Precisão da data", UiText.EXACT_DAY to "Dia exato", UiText.DATE_RANGE to "Período", UiText.MONTH to "Mês", UiText.YEAR to "Ano", UiText.START_DATE to "Data inicial (AAAA-MM-DD)", UiText.END_DATE to "Data final (igual à inicial para um único dia)", UiText.NEW_STAY_GROUP to "Novo grupo de estadia", UiText.SAVE_VISIT to "Salvar visita", UiText.SAVING to "Salvando…", UiText.COLLECTIONS to "Coleções", UiText.COLLECTIONS_INTRO to "Crie suas próprias listas de lugares. O progresso reflete as visitas registradas.", UiText.NEW_COLLECTION to "Nova coleção", UiText.CREATE to "Criar", UiText.ADD_PLACE to "Adicionar lugar", UiText.REMOVE to "Remover", UiText.LANGUAGE to "Idioma", UiText.LANGUAGE_SYSTEM to "Usar idioma do dispositivo", UiText.MODE_CAR to "Carro", UiText.MODE_MOTORCYCLE to "Motocicleta", UiText.MODE_CAMPER to "Motorhome", UiText.MODE_TRAIN to "Trem", UiText.MODE_BUS to "Ônibus", UiText.MODE_FERRY to "Balsa", UiText.MODE_BICYCLE to "Bicicleta", UiText.MODE_WALKING to "A pé", UiText.MODE_HIKING to "Trilha", UiText.MODE_OTHER to "Outro"
        )

        private val GERMAN_EXTRA = mapOf(
            UiText.AUTH_WEB_TITLE to "Bei Tripventory anmelden",
            UiText.AUTH_CANCEL to "Abbrechen",
            UiText.FLIGHT_ADDED to "Flug {0} zu deinem Reisetagebuch hinzugefügt",
            UiText.AUTH_GOOGLE_ACCOUNT to "Google-Konto",
            UiText.AUTH_RESTORING to "Sitzung wird wiederhergestellt…",
            UiText.AUTH_SESSION_EXPIRED to "Deine Sitzung ist abgelaufen. Melde dich erneut mit Google an.",
            UiText.OFFLINE_QUEUED to "Offline-Synchronisierung · {0} ausstehend",
            UiText.OFFLINE_CONFLICT to "Konflikt {0}: {1}",
            UiText.CONFLICT_REVIEW to "Diese Änderung prüfen",
            UiText.DISCARD_QUEUED to "Ausstehende Änderung verwerfen",
            UiText.SYNC_CONFLICTS to "{0} Offline-Änderung(en) müssen geprüft werden",
            UiText.SYNC_APPLIED to "{0} Offline-Änderung(en) synchronisiert",
            UiText.SYNC_REMAINING to "{0} Offline-Änderung(en) noch ausstehend",
            UiText.SYNC_DONE to "Alles ist synchronisiert",
            UiText.DATE_ISO to "JJJJ-MM-TT",
            UiText.SHARED_UI_NOTE to "Dieselbe App läuft auf Android, iOS und im Web.",
            UiText.GEO_CREDIT to "Geografische Daten: GeoNames · CC BY 4.0",
            UiText.DEMO_DATA to "DEMODATEN",
            UiText.NOT_REAL_SCHEDULE to "Kein echter Flugplan",
            UiText.ADDING to "Wird hinzugefügt…",
            UiText.ADD_FLIGHT_TO_LOG to "{0} zu meinen Flügen hinzufügen",
            UiText.ACTUAL_DETAILS_OPEN to "Tatsächliche Flugdaten eingeben",
            UiText.ACTUAL_DETAILS_CLOSE to "Tatsächliche Flugdaten schließen",
            UiText.ACTUAL_DEPARTURE to "Tatsächlicher Abflug · {0}",
            UiText.LOCAL_DEPARTURE_FORMAT to "Lokaler Abflug YYYY-MM-DDTHH:mm",
            UiText.UTC_OFFSET to "UTC-Abweichung, z. B. +01:00",
            UiText.ACTUAL_ARRIVAL to "Tatsächliche Ankunft · {0}",
            UiText.LOCAL_ARRIVAL_FORMAT to "Lokale Ankunft YYYY-MM-DDTHH:mm",
            UiText.AIRCRAFT_OPTIONAL to "Flugzeugkennzeichen (optional)",
            UiText.DIVERTED_IATA to "Tatsächlicher IATA-Zielflughafen, nur bei Umleitung",
            UiText.SAVE_COMPLETED to "Als abgeschlossen speichern",
            UiText.SAVE_DIVERTED to "Als umgeleitet speichern",
            UiText.MARK_CANCELLED to "Als annulliert markieren",
            UiText.GENERIC_ERROR to "Etwas ist schiefgelaufen. Bitte erneut versuchen.",
            UiText.SELECT_ORIGIN to "Wähle einen Abflughafen aus den Vorschlägen.",
            UiText.SELECT_DESTINATION to "Wähle einen Zielflughafen aus den Vorschlägen.",
            UiText.CHECK_SEARCH to "Überprüfe deine Suchangaben.",
            UiText.FLIGHT_CORRECTION_SAVED to "Flugkorrektur gespeichert",
            UiText.FLIGHT_CORRECTION_QUEUED to "Korrektur auf diesem Gerät gespeichert. Sie wird synchronisiert, sobald die Verbindung wiederhergestellt ist.",
            UiText.FLIGHT_CANCELLED to "Flug annulliert",
            UiText.FLIGHT_CANCELLATION_QUEUED to "Annullierung auf diesem Gerät vorgemerkt",
            UiText.DISTANCE_NOTE to "Länder und abhängige Gebiete werden anhand der kanonischen Stadt-Land-Zuordnung gezählt. Historische Reisekilometer sind Luftlinien-Schätzungen zwischen GeoNames-Punkten, keine Straßenentfernungen. GPS-Kilometer stammen aus aufgezeichneten Punkten; aus der GPS-Spur werden keine Länder abgeleitet.",
            UiText.ADD_CITY to "Stadt hinzufügen",
            UiText.GPS_SAMPLE_QUEUED to "GPS-Punkt auf diesem Gerät gespeichert. Er wird synchronisiert, sobald die Verbindung wiederhergestellt ist.",
            UiText.GPS_CONFLICT to "Ein Offline-Synchronisierungskonflikt blockiert die Warteschlange. Die Aufzeichnung wurde pausiert. Prüfe die ausstehende Änderung, bevor du fortfährst.",
            UiText.GPS_QUEUE_WAITING to "GPS-Punkte sind sicher auf diesem Gerät gespeichert und werden synchronisiert, sobald dies möglich ist.",
            UiText.GPS_TRACK_SAVED to "GPS-Aufzeichnung gespeichert",
            UiText.GPS_UNAVAILABLE_WEB to "Die Live-GPS-Aufzeichnung ist in den Android- und iOS-Apps verfügbar. Frühere Städtereisen kannst du auch im Web hinzufügen.",
            UiText.RECORDING_STARTED to "Aufzeichnung gestartet. GPS wird erfasst, solange die Aufzeichnung aktiv ist.",
            UiText.LOAD_TRIPS_FAILED to "Reisen konnten nicht geladen werden",
            UiText.CITY_SEARCH_FAILED to "Stadtsuche fehlgeschlagen",
            UiText.GPS_SYNC_FAILED to "GPS-Punkt lokal gespeichert, aber Synchronisierung fehlgeschlagen: {0}",
            UiText.GPS_STORE_FAILED to "GPS-Punkt konnte auf diesem Gerät nicht gespeichert werden: {0}",
            UiText.START_RECORDING_FAILED to "Aufzeichnung konnte nicht gestartet werden",
            UiText.STOP_RECORDING_FAILED to "Aufzeichnung konnte nicht beendet werden",
            UiText.SAVE_TRIP_FAILED to "Vergangene Reise konnte nicht gespeichert werden",
            UiText.DELETE_TRIP_FAILED to "Reise konnte nicht gelöscht werden",
            UiText.TRIP_SAVED to "Vergangene Reise gespeichert",
            UiText.CSV_REQUIRED to "Erforderliche Spalten: flight_number, origin_iata, destination_iata, scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset",
            UiText.BATCH to "Stapel {0} · {1}",
            UiText.ROW to "Zeile {0} · {1} · {2}",
            UiText.NO_FLIGHT_NUMBER to "Keine Flugnummer",
            UiText.PREVIEW_CREATED to "Vorschau erstellt. Prüfe jede Zeile vor dem Import.",
            UiText.PREVIEW_FAILED to "CSV-Vorschau konnte nicht erstellt werden",
            UiText.IMPORT_COMMITTED to "Import abgeschlossen. Importierte Flüge bleiben unbestätigt, bis du sie überprüfst.",
            UiText.IMPORT_FAILED to "CSV konnte nicht importiert werden",
            UiText.SELECTED to "Ausgewählt: {0}",
            UiText.STAY_GROUP_ID to "Aufenthaltsgruppen-ID",
            UiText.STAY_GROUP_HELP to "Verwende dieselbe Aufenthaltsgruppe für mehrere Attraktionen während eines zusammenhängenden Aufenthalts. Beginne eine neue Gruppe, wenn du auf einer anderen Reise zurückkehrst.",
            UiText.VISITS_COUNT to "Deine erfassten Besuche · {0}",
            UiText.COLLECTION_CREATED to "Sammlung erstellt",
            UiText.PLACE_ADDED to "{0} hinzugefügt",
            UiText.COLLECTION_PROGRESS to "{0} · {1}/{2} besucht",
            UiText.VISIT_SAVED to "Besuch gespeichert",
            UiText.VISIT_SAVED_PARENT to "Besuch mit explizitem übergeordnetem Besuch gespeichert",
            UiText.VISIT_SAVED_OFFLINE to "Besuch auf diesem Gerät gespeichert. Er wird synchronisiert, sobald die Verbindung wiederhergestellt ist.",
            UiText.VISIT_OFFLINE_FAILED to "Besuch konnte offline nicht gespeichert werden",
            UiText.LOAD_VISITS_FAILED to "Besuche konnten nicht geladen werden",
            UiText.LOAD_COLLECTIONS_FAILED to "Sammlungen konnten nicht geladen werden",
            UiText.LOAD_MEMBERS_FAILED to "Sammlungsmitglieder konnten nicht geladen werden",
            UiText.CREATE_COLLECTION_FAILED to "Sammlung konnte nicht erstellt werden",
            UiText.ADD_MEMBER_FAILED to "Element konnte nicht hinzugefügt werden",
            UiText.REMOVE_MEMBER_FAILED to "Element konnte nicht entfernt werden",
            UiText.CSV_MISSING_FLIGHT to "Flugnummer ist erforderlich",
            UiText.CSV_INVALID_ORIGIN to "Der Abflug muss ein dreistelliger IATA-Code sein",
            UiText.CSV_INVALID_DESTINATION to "Das Ziel muss ein anderer dreistelliger IATA-Code sein",
            UiText.CSV_UNKNOWN_ORIGIN to "Der Abflughafen ist nicht im Katalog enthalten",
            UiText.CSV_UNKNOWN_DESTINATION to "Der Zielflughafen ist nicht im Katalog enthalten",
            UiText.CSV_INVALID_ROUTE_TIME to "Die Ankunft muss nach dem Abflug liegen",
            UiText.CSV_INVALID_DEPARTURE to "Lokale Abflugzeit, IANA-Zeitzone und UTC-Abweichung müssen gültig und konsistent sein",
            UiText.CSV_INVALID_ARRIVAL to "Lokale Ankunftszeit, IANA-Zeitzone und UTC-Abweichung müssen gültig und konsistent sein",
            UiText.CSV_DUPLICATE to "Exaktes Duplikat von CSV-Zeile {0}",
            UiText.CSV_ALREADY_IMPORTED to "Ein exakt übereinstimmender Flug ist bereits in diesem Reisetagebuch vorhanden",
            UiText.CSV_AMBIGUOUS to "Ein Flug mit dieser Nummer und Strecke existiert bereits an diesem lokalen Datum",
            UiText.CSV_OVERLAP to "Dieser Flug überschneidet sich mit einer bestehenden oder zuvor importierten Aktivität",
            UiText.STATUS_PLANNED to "Geplant",
            UiText.STATUS_CONFIRMED to "Bestätigt",
            UiText.STATUS_COMPLETED to "Abgeschlossen",
            UiText.STATUS_CANCELLED to "Annulliert",
            UiText.STATUS_DIVERTED to "Umgeleitet",
            UiText.STATUS_UNCONFIRMED to "Unbestätigt",
            UiText.WORKING to "Wird bearbeitet…",
            UiText.ROAD_GPS_INFO to "Gespeicherte GPS-Punkte: {0}",
            UiText.CSV_STATUS_REVIEW to "Prüfung erforderlich",
            UiText.CSV_STATUS_READY to "Bereit",
            UiText.CSV_STATUS_COMMITTED to "Importiert",
            UiText.VISIT_SOURCE_MANUAL to "Manuell",
            UiText.VISIT_SOURCE_DERIVED to "Aus übergeordnetem Besuch abgeleitet",
            UiText.ENTITY_CITY to "Stadt",
            UiText.ENTITY_ATTRACTION to "Sehenswürdigkeit",
            UiText.ENTITY_PLACE to "Ort",
            UiText.ENTITY_COUNTRY to "Land",
            UiText.KEEP_ROW_FAILED to "Zeile konnte nicht übernommen werden",
            UiText.SKIP_ROW_FAILED to "Zeile konnte nicht übersprungen werden",
            UiText.DISTANCE_STRAIGHT to "Luftlinien-Schätzung, keine Straßenentfernung",
            UiText.DISTANCE_GPS to "Entfernung anhand der aufgezeichneten GPS-Spur berechnet",
            UiText.DISTANCE_UNAVAILABLE to "Entfernung nicht verfügbar",
            UiText.GPS_POINTS_SAVED to "Gespeicherte GPS-Punkte: {0}",
            UiText.AUTH_SIGN_IN to "Anmelden",
            UiText.LANGUAGE to "Sprache",
            UiText.LANGUAGE_SYSTEM to "Gerätesprache verwenden",
            UiText.GPS_PRECISE_REQUIRED to "Für eine brauchbare GPS-Aufzeichnung ist ein genauer Standort erforderlich. Erlaube den genauen Standort und tippe erneut auf Aufzeichnen.",
            UiText.ANDROID_GPS_BACKGROUND_DENIED to "Android hat die GPS-Aufzeichnung im Hintergrund nicht zugelassen. Prüfe die Standort- und Benachrichtigungsberechtigungen.",
            UiText.IOS_LOCATION_ALWAYS_DENIED to "Die Berechtigung für den Standortzugriff Immer wurde verweigert. Erlaube den Standortzugriff in den iOS-Einstellungen, um eine Reise im Hintergrund aufzuzeichnen.",
            UiText.IOS_LOCATION_ALWAYS_REQUIRED to "Für die Aufzeichnung einer Reise im Hintergrund ist die Standortberechtigung Immer erforderlich.",
            UiText.GPS_DISABLED to "GPS ist deaktiviert. Aktiviere die Standortdienste, um die Aufzeichnung fortzusetzen.",
            UiText.GPS_PERMISSION_REVOKED to "Die Standortberechtigung wurde widerrufen. Die Aufzeichnung wurde beendet.",
            UiText.GPS_PROVIDER_UNAVAILABLE to "Der GPS-Dienst ist nicht verfügbar.",
            UiText.GPS_NATIVE_ERROR to "Das Gerät kann die GPS-Aufzeichnung nicht fortsetzen.",
            UiText.GPS_NOTIFICATION_CHANNEL to "Reiseaufzeichnung",
            UiText.GPS_NOTIFICATION_TITLE to "Tripventory zeichnet deine Reise auf",
            UiText.GPS_NOTIFICATION_TEXT to "Die GPS-Aufzeichnung läuft. Tippe in Tripventory auf Stopp, um sie zu beenden.",
            UiText.MOVE_STOP_UP to "Stopp nach oben verschieben",
            UiText.MOVE_STOP_DOWN to "Stopp nach unten verschieben",
            UiText.VISITED to "Besucht",
            UiText.NOT_VISITED to "Nicht besucht",
        )

        private val SPANISH_EXTRA = mapOf(
            UiText.AUTH_WEB_TITLE to "Iniciar sesión en Tripventory",
            UiText.AUTH_CANCEL to "Cancelar",
            UiText.FLIGHT_ADDED to "Vuelo {0} añadido a tu historial de viajes",
            UiText.AUTH_GOOGLE_ACCOUNT to "Cuenta de Google",
            UiText.AUTH_RESTORING to "Restaurando tu sesión…",
            UiText.AUTH_SESSION_EXPIRED to "Tu sesión ha caducado. Vuelve a iniciar sesión con Google.",
            UiText.OFFLINE_QUEUED to "Sincronización sin conexión · {0} pendientes",
            UiText.OFFLINE_CONFLICT to "Conflicto {0}: {1}",
            UiText.CONFLICT_REVIEW to "Revisar este cambio",
            UiText.DISCARD_QUEUED to "Descartar cambio pendiente",
            UiText.SYNC_CONFLICTS to "Debes revisar {0} cambio(s) sin conexión",
            UiText.SYNC_APPLIED to "{0} cambio(s) sin conexión sincronizado(s)",
            UiText.SYNC_REMAINING to "Quedan {0} cambio(s) sin conexión pendientes",
            UiText.SYNC_DONE to "Todo está sincronizado",
            UiText.DATE_ISO to "AAAA-MM-DD",
            UiText.SHARED_UI_NOTE to "La misma aplicación funciona en Android, iOS y web.",
            UiText.GEO_CREDIT to "Datos geográficos: GeoNames · CC BY 4.0",
            UiText.DEMO_DATA to "DATOS DE DEMOSTRACIÓN",
            UiText.NOT_REAL_SCHEDULE to "No es un horario de vuelos real",
            UiText.ADDING to "Añadiendo…",
            UiText.ADD_FLIGHT_TO_LOG to "Añadir {0} a mis vuelos",
            UiText.ACTUAL_DETAILS_OPEN to "Introducir datos reales del vuelo",
            UiText.ACTUAL_DETAILS_CLOSE to "Cerrar los datos reales del vuelo",
            UiText.ACTUAL_DEPARTURE to "Salida real · {0}",
            UiText.LOCAL_DEPARTURE_FORMAT to "Salida local YYYY-MM-DDTHH:mm",
            UiText.UTC_OFFSET to "Desfase UTC, p. ej. +01:00",
            UiText.ACTUAL_ARRIVAL to "Llegada real · {0}",
            UiText.LOCAL_ARRIVAL_FORMAT to "Llegada local YYYY-MM-DDTHH:mm",
            UiText.AIRCRAFT_OPTIONAL to "Matrícula del avión (opcional)",
            UiText.DIVERTED_IATA to "IATA del destino real, solo si hubo desvío",
            UiText.SAVE_COMPLETED to "Guardar como completado",
            UiText.SAVE_DIVERTED to "Guardar como desviado",
            UiText.MARK_CANCELLED to "Marcar como cancelado",
            UiText.GENERIC_ERROR to "Algo salió mal. Inténtalo de nuevo.",
            UiText.SELECT_ORIGIN to "Selecciona un aeropuerto de origen de las sugerencias",
            UiText.SELECT_DESTINATION to "Selecciona un aeropuerto de destino de las sugerencias",
            UiText.CHECK_SEARCH to "Revisa los datos de búsqueda",
            UiText.FLIGHT_CORRECTION_SAVED to "Corrección del vuelo guardada",
            UiText.FLIGHT_CORRECTION_QUEUED to "Corrección guardada en este dispositivo. Se sincronizará cuando vuelva la conexión.",
            UiText.FLIGHT_CANCELLED to "Vuelo cancelado",
            UiText.FLIGHT_CANCELLATION_QUEUED to "Cancelación añadida a la cola de este dispositivo",
            UiText.DISTANCE_NOTE to "Los países y territorios dependientes se cuentan según las relaciones canónicas entre ciudad y país. Los kilómetros de viajes anteriores son estimaciones en línea recta entre puntos de GeoNames, no distancias por carretera. Los kilómetros GPS proceden de puntos registrados; la ruta GPS no determina países automáticamente.",
            UiText.ADD_CITY to "Añadir ciudad",
            UiText.GPS_SAMPLE_QUEUED to "Punto GPS guardado en este dispositivo. Se sincronizará cuando vuelva la conexión.",
            UiText.GPS_CONFLICT to "Un conflicto de sincronización sin conexión bloquea la cola. La grabación está pausada; revisa el cambio pendiente antes de continuar.",
            UiText.GPS_QUEUE_WAITING to "Los puntos GPS están guardados de forma segura en este dispositivo y se sincronizarán cuando sea posible.",
            UiText.GPS_TRACK_SAVED to "Ruta GPS guardada",
            UiText.GPS_UNAVAILABLE_WEB to "La grabación GPS en directo está disponible en las aplicaciones de Android e iOS. También puedes añadir viajes anteriores por ciudades desde la web.",
            UiText.RECORDING_STARTED to "Grabación iniciada. Se recopilan datos GPS mientras la grabación está activa.",
            UiText.LOAD_TRIPS_FAILED to "No se pudieron cargar los viajes",
            UiText.CITY_SEARCH_FAILED to "No se pudo buscar la ciudad",
            UiText.GPS_SYNC_FAILED to "El punto GPS está guardado localmente, pero no se pudo sincronizar: {0}",
            UiText.GPS_STORE_FAILED to "No se pudo guardar el punto GPS en este dispositivo: {0}",
            UiText.START_RECORDING_FAILED to "No se pudo iniciar la grabación",
            UiText.STOP_RECORDING_FAILED to "No se pudo detener la grabación",
            UiText.SAVE_TRIP_FAILED to "No se pudo guardar el viaje anterior",
            UiText.DELETE_TRIP_FAILED to "No se pudo eliminar el viaje",
            UiText.TRIP_SAVED to "Viaje anterior guardado",
            UiText.CSV_REQUIRED to "Columnas obligatorias: flight_number, origin_iata, destination_iata, scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset",
            UiText.BATCH to "Lote {0} · {1}",
            UiText.ROW to "Fila {0} · {1} · {2}",
            UiText.NO_FLIGHT_NUMBER to "Sin número de vuelo",
            UiText.PREVIEW_CREATED to "Vista previa creada. Revisa cada fila antes de importar.",
            UiText.PREVIEW_FAILED to "No se pudo generar la vista previa del CSV",
            UiText.IMPORT_COMMITTED to "Importación confirmada. Los vuelos importados siguen sin confirmar hasta que los verifiques.",
            UiText.IMPORT_FAILED to "No se pudo importar el CSV",
            UiText.SELECTED to "Seleccionado: {0}",
            UiText.STAY_GROUP_ID to "ID del grupo de estancia",
            UiText.STAY_GROUP_HELP to "Usa el mismo grupo de estancia para varias atracciones durante una visita continua. Crea otro grupo cuando vuelvas en un viaje diferente.",
            UiText.VISITS_COUNT to "Tus visitas registradas · {0}",
            UiText.COLLECTION_CREATED to "Colección creada",
            UiText.PLACE_ADDED to "{0} añadido",
            UiText.COLLECTION_PROGRESS to "{0} · {1}/{2} visitados",
            UiText.VISIT_SAVED to "Visita guardada",
            UiText.VISIT_SAVED_PARENT to "Visita guardada con una visita principal explícita",
            UiText.VISIT_SAVED_OFFLINE to "Visita guardada en este dispositivo. Se sincronizará cuando vuelva la conexión.",
            UiText.VISIT_OFFLINE_FAILED to "No se pudo guardar la visita sin conexión",
            UiText.LOAD_VISITS_FAILED to "No se pudieron cargar las visitas",
            UiText.LOAD_COLLECTIONS_FAILED to "No se pudieron cargar las colecciones",
            UiText.LOAD_MEMBERS_FAILED to "No se pudieron cargar los elementos de la colección",
            UiText.CREATE_COLLECTION_FAILED to "No se pudo crear la colección",
            UiText.ADD_MEMBER_FAILED to "No se pudo añadir el elemento",
            UiText.REMOVE_MEMBER_FAILED to "No se pudo quitar el elemento",
            UiText.CSV_MISSING_FLIGHT to "El número de vuelo es obligatorio",
            UiText.CSV_INVALID_ORIGIN to "El origen debe ser un código IATA de tres caracteres",
            UiText.CSV_INVALID_DESTINATION to "El destino debe ser otro código IATA de tres caracteres",
            UiText.CSV_UNKNOWN_ORIGIN to "El aeropuerto de origen no está en el catálogo",
            UiText.CSV_UNKNOWN_DESTINATION to "El aeropuerto de destino no está en el catálogo",
            UiText.CSV_INVALID_ROUTE_TIME to "La llegada debe ser posterior a la salida",
            UiText.CSV_INVALID_DEPARTURE to "La hora local de salida, la zona IANA y el desfase deben ser válidos y coherentes",
            UiText.CSV_INVALID_ARRIVAL to "La hora local de llegada, la zona IANA y el desfase deben ser válidos y coherentes",
            UiText.CSV_DUPLICATE to "Duplicado exacto de la fila CSV {0}",
            UiText.CSV_ALREADY_IMPORTED to "Ya existe un vuelo exactamente igual en este historial",
            UiText.CSV_AMBIGUOUS to "Ya existe un vuelo con este número y ruta en esta fecha local",
            UiText.CSV_OVERLAP to "Este vuelo se solapa con una actividad existente o importada anteriormente",
            UiText.STATUS_PLANNED to "Previsto",
            UiText.STATUS_CONFIRMED to "Confirmado",
            UiText.STATUS_COMPLETED to "Completado",
            UiText.STATUS_CANCELLED to "Cancelado",
            UiText.STATUS_DIVERTED to "Desviado",
            UiText.STATUS_UNCONFIRMED to "Sin confirmar",
            UiText.WORKING to "Procesando…",
            UiText.ROAD_GPS_INFO to "Puntos GPS guardados: {0}",
            UiText.CSV_STATUS_REVIEW to "Requiere revisión",
            UiText.CSV_STATUS_READY to "Listo",
            UiText.CSV_STATUS_COMMITTED to "Importado",
            UiText.VISIT_SOURCE_MANUAL to "Manual",
            UiText.VISIT_SOURCE_DERIVED to "Derivada de una visita principal",
            UiText.ENTITY_CITY to "Ciudad",
            UiText.ENTITY_ATTRACTION to "Atracción",
            UiText.ENTITY_PLACE to "Lugar",
            UiText.ENTITY_COUNTRY to "País",
            UiText.KEEP_ROW_FAILED to "No se pudo conservar la fila",
            UiText.SKIP_ROW_FAILED to "No se pudo omitir la fila",
            UiText.DISTANCE_STRAIGHT to "Estimación en línea recta, no es distancia por carretera",
            UiText.DISTANCE_GPS to "Distancia calculada a partir de la ruta GPS registrada",
            UiText.DISTANCE_UNAVAILABLE to "Distancia no disponible",
            UiText.GPS_POINTS_SAVED to "Puntos GPS guardados: {0}",
            UiText.AUTH_SIGN_IN to "Iniciar sesión",
            UiText.LANGUAGE to "Idioma",
            UiText.LANGUAGE_SYSTEM to "Usar el idioma del dispositivo",
            UiText.GPS_PRECISE_REQUIRED to "Se necesita la ubicación precisa para obtener una ruta GPS útil. Permite la ubicación precisa y vuelve a pulsar Grabar.",
            UiText.ANDROID_GPS_BACKGROUND_DENIED to "Android no ha permitido la grabación GPS en segundo plano. Comprueba los permisos de ubicación y notificaciones.",
            UiText.IOS_LOCATION_ALWAYS_DENIED to "Se ha denegado el permiso de ubicación Siempre. Permite el acceso a la ubicación en Ajustes de iOS para grabar un viaje en segundo plano.",
            UiText.IOS_LOCATION_ALWAYS_REQUIRED to "El permiso de ubicación Siempre es necesario para grabar un viaje en segundo plano.",
            UiText.GPS_DISABLED to "El GPS está desactivado. Activa los servicios de ubicación para continuar grabando.",
            UiText.GPS_PERMISSION_REVOKED to "Se ha revocado el permiso de ubicación. Se ha detenido la grabación.",
            UiText.GPS_PROVIDER_UNAVAILABLE to "El proveedor GPS no está disponible.",
            UiText.GPS_NATIVE_ERROR to "El dispositivo no puede continuar la grabación GPS.",
            UiText.GPS_NOTIFICATION_CHANNEL to "Grabación del viaje",
            UiText.GPS_NOTIFICATION_TITLE to "Tripventory está grabando tu viaje",
            UiText.GPS_NOTIFICATION_TEXT to "La grabación GPS está activa. Pulsa Detener en Tripventory para finalizar.",
            UiText.MOVE_STOP_UP to "Mover parada hacia arriba",
            UiText.MOVE_STOP_DOWN to "Mover parada hacia abajo",
            UiText.VISITED to "Visitado",
            UiText.NOT_VISITED to "No visitado",
        )

        private val FRENCH_EXTRA = mapOf(
            UiText.AUTH_WEB_TITLE to "Se connecter à Tripventory",
            UiText.AUTH_CANCEL to "Annuler",
            UiText.FLIGHT_ADDED to "Vol {0} ajouté à votre carnet de voyage",
            UiText.AUTH_GOOGLE_ACCOUNT to "Compte Google",
            UiText.AUTH_RESTORING to "Restauration de votre session…",
            UiText.AUTH_SESSION_EXPIRED to "Votre session a expiré. Connectez-vous de nouveau avec Google.",
            UiText.OFFLINE_QUEUED to "Synchronisation hors ligne · {0} en attente",
            UiText.OFFLINE_CONFLICT to "Conflit {0} : {1}",
            UiText.CONFLICT_REVIEW to "Vérifier cette modification",
            UiText.DISCARD_QUEUED to "Abandonner la modification en attente",
            UiText.SYNC_CONFLICTS to "{0} modification(s) hors ligne à vérifier",
            UiText.SYNC_APPLIED to "{0} modification(s) hors ligne synchronisée(s)",
            UiText.SYNC_REMAINING to "Il reste {0} modification(s) hors ligne en attente",
            UiText.SYNC_DONE to "Tout est synchronisé",
            UiText.DATE_ISO to "AAAA-MM-JJ",
            UiText.SHARED_UI_NOTE to "La même application fonctionne sur Android, iOS et le Web.",
            UiText.GEO_CREDIT to "Données géographiques : GeoNames · CC BY 4.0",
            UiText.DEMO_DATA to "DONNÉES DE DÉMO",
            UiText.NOT_REAL_SCHEDULE to "Ceci n’est pas un véritable horaire de vol",
            UiText.ADDING to "Ajout…",
            UiText.ADD_FLIGHT_TO_LOG to "Ajouter {0} à mes vols",
            UiText.ACTUAL_DETAILS_OPEN to "Saisir les données réelles du vol",
            UiText.ACTUAL_DETAILS_CLOSE to "Fermer les détails réels du vol",
            UiText.ACTUAL_DEPARTURE to "Départ réel · {0}",
            UiText.LOCAL_DEPARTURE_FORMAT to "Départ en heure locale AAAA-MM-JJTHH:mm",
            UiText.UTC_OFFSET to "Décalage UTC, par ex. +01:00",
            UiText.ACTUAL_ARRIVAL to "Arrivée réelle · {0}",
            UiText.LOCAL_ARRIVAL_FORMAT to "Arrivée en heure locale AAAA-MM-JJTHH:mm",
            UiText.AIRCRAFT_OPTIONAL to "Immatriculation de l’avion (facultatif)",
            UiText.DIVERTED_IATA to "Code IATA de la destination réelle, uniquement en cas de déroutement",
            UiText.SAVE_COMPLETED to "Enregistrer comme terminé",
            UiText.SAVE_DIVERTED to "Enregistrer comme dérouté",
            UiText.MARK_CANCELLED to "Marquer comme annulé",
            UiText.GENERIC_ERROR to "Une erreur s’est produite. Veuillez réessayer.",
            UiText.SELECT_ORIGIN to "Sélectionnez un aéroport de départ parmi les suggestions",
            UiText.SELECT_DESTINATION to "Sélectionnez un aéroport d’arrivée parmi les suggestions",
            UiText.CHECK_SEARCH to "Vérifiez les critères de recherche",
            UiText.FLIGHT_CORRECTION_SAVED to "Correction du vol enregistrée",
            UiText.FLIGHT_CORRECTION_QUEUED to "Correction enregistrée sur cet appareil. Elle sera synchronisée lorsque la connexion sera rétablie.",
            UiText.FLIGHT_CANCELLED to "Vol annulé",
            UiText.FLIGHT_CANCELLATION_QUEUED to "Annulation mise en attente sur cet appareil",
            UiText.DISTANCE_NOTE to "Les pays et territoires dépendants sont comptés à partir des liens canoniques entre villes et pays. Les kilomètres des trajets passés sont des estimations à vol d’oiseau entre les points GeoNames, et non des distances routières. Les kilomètres GPS proviennent des points enregistrés ; les pays ne sont pas déduits de la trace GPS.",
            UiText.ADD_CITY to "Ajouter une ville",
            UiText.GPS_SAMPLE_QUEUED to "Point GPS enregistré sur cet appareil. Il sera synchronisé lorsque la connexion sera rétablie.",
            UiText.GPS_CONFLICT to "Un conflit de synchronisation hors ligne bloque la file. L’enregistrement est en pause ; vérifiez la modification en attente avant de reprendre.",
            UiText.GPS_QUEUE_WAITING to "Les points GPS sont enregistrés en toute sécurité sur cet appareil et seront synchronisés dès que possible.",
            UiText.GPS_TRACK_SAVED to "Trace GPS enregistrée",
            UiText.GPS_UNAVAILABLE_WEB to "L’enregistrement GPS en direct est disponible dans les applications Android et iOS. Vous pouvez aussi ajouter sur le Web des trajets urbains déjà effectués.",
            UiText.RECORDING_STARTED to "Enregistrement démarré. Le GPS est collecté tant que l’enregistrement est actif.",
            UiText.LOAD_TRIPS_FAILED to "Impossible de charger les trajets",
            UiText.CITY_SEARCH_FAILED to "Échec de la recherche de ville",
            UiText.GPS_SYNC_FAILED to "Le point GPS est enregistré localement, mais la synchronisation a échoué : {0}",
            UiText.GPS_STORE_FAILED to "Impossible d’enregistrer le point GPS sur cet appareil : {0}",
            UiText.START_RECORDING_FAILED to "Impossible de démarrer l’enregistrement",
            UiText.STOP_RECORDING_FAILED to "Impossible d’arrêter l’enregistrement",
            UiText.SAVE_TRIP_FAILED to "Impossible d’enregistrer le trajet passé",
            UiText.DELETE_TRIP_FAILED to "Impossible de supprimer le trajet",
            UiText.TRIP_SAVED to "Trajet passé enregistré",
            UiText.CSV_REQUIRED to "Colonnes obligatoires : flight_number, origin_iata, destination_iata, scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset",
            UiText.BATCH to "Lot {0} · {1}",
            UiText.ROW to "Ligne {0} · {1} · {2}",
            UiText.NO_FLIGHT_NUMBER to "Aucun numéro de vol",
            UiText.PREVIEW_CREATED to "Aperçu créé. Vérifiez chaque ligne avant l’importation.",
            UiText.PREVIEW_FAILED to "Impossible de créer l’aperçu du CSV",
            UiText.IMPORT_COMMITTED to "Importation validée. Les vols importés restent non confirmés jusqu’à leur vérification.",
            UiText.IMPORT_FAILED to "Impossible d’importer le CSV",
            UiText.SELECTED to "Sélectionné : {0}",
            UiText.STAY_GROUP_ID to "Identifiant du groupe de séjour",
            UiText.STAY_GROUP_HELP to "Utilisez le même groupe de séjour pour plusieurs attractions lors d’un séjour continu. Créez un nouveau groupe lors d’un autre voyage.",
            UiText.VISITS_COUNT to "Vos visites enregistrées · {0}",
            UiText.COLLECTION_CREATED to "Collection créée",
            UiText.PLACE_ADDED to "{0} ajouté",
            UiText.COLLECTION_PROGRESS to "{0} · {1}/{2} visités",
            UiText.VISIT_SAVED to "Visite enregistrée",
            UiText.VISIT_SAVED_PARENT to "Visite enregistrée avec une visite parente explicite",
            UiText.VISIT_SAVED_OFFLINE to "Visite enregistrée sur cet appareil. Elle sera synchronisée lorsque la connexion sera rétablie.",
            UiText.VISIT_OFFLINE_FAILED to "Impossible d’enregistrer la visite hors ligne",
            UiText.LOAD_VISITS_FAILED to "Impossible de charger les visites",
            UiText.LOAD_COLLECTIONS_FAILED to "Impossible de charger les collections",
            UiText.LOAD_MEMBERS_FAILED to "Impossible de charger les éléments de la collection",
            UiText.CREATE_COLLECTION_FAILED to "Impossible de créer la collection",
            UiText.ADD_MEMBER_FAILED to "Impossible d’ajouter l’élément",
            UiText.REMOVE_MEMBER_FAILED to "Impossible de retirer l’élément",
            UiText.CSV_MISSING_FLIGHT to "Le numéro de vol est obligatoire",
            UiText.CSV_INVALID_ORIGIN to "L’origine doit être un code IATA de trois caractères",
            UiText.CSV_INVALID_DESTINATION to "La destination doit être un autre code IATA de trois caractères",
            UiText.CSV_UNKNOWN_ORIGIN to "L’aéroport de départ est absent du catalogue",
            UiText.CSV_UNKNOWN_DESTINATION to "L’aéroport d’arrivée est absent du catalogue",
            UiText.CSV_INVALID_ROUTE_TIME to "L’arrivée doit être postérieure au départ",
            UiText.CSV_INVALID_DEPARTURE to "L’heure locale de départ, le fuseau IANA et le décalage doivent être valides et cohérents",
            UiText.CSV_INVALID_ARRIVAL to "L’heure locale d’arrivée, le fuseau IANA et le décalage doivent être valides et cohérents",
            UiText.CSV_DUPLICATE to "Doublon exact de la ligne CSV {0}",
            UiText.CSV_ALREADY_IMPORTED to "Un vol correspondant exactement existe déjà dans ce journal de voyage",
            UiText.CSV_AMBIGUOUS to "Un vol portant ce numéro et cette route existe déjà à cette date locale",
            UiText.CSV_OVERLAP to "Ce vol chevauche une activité existante ou importée précédemment",
            UiText.STATUS_PLANNED to "Prévu",
            UiText.STATUS_CONFIRMED to "Confirmé",
            UiText.STATUS_COMPLETED to "Terminé",
            UiText.STATUS_CANCELLED to "Annulé",
            UiText.STATUS_DIVERTED to "Dérouté",
            UiText.STATUS_UNCONFIRMED to "Non confirmé",
            UiText.WORKING to "Traitement…",
            UiText.ROAD_GPS_INFO to "Points GPS enregistrés : {0}",
            UiText.CSV_STATUS_REVIEW to "À vérifier",
            UiText.CSV_STATUS_READY to "Prêt",
            UiText.CSV_STATUS_COMMITTED to "Importé",
            UiText.VISIT_SOURCE_MANUAL to "Manuelle",
            UiText.VISIT_SOURCE_DERIVED to "Déduite d’une visite parente",
            UiText.ENTITY_CITY to "Ville",
            UiText.ENTITY_ATTRACTION to "Attraction",
            UiText.ENTITY_PLACE to "Lieu",
            UiText.ENTITY_COUNTRY to "Pays",
            UiText.KEEP_ROW_FAILED to "Impossible de conserver la ligne",
            UiText.SKIP_ROW_FAILED to "Impossible d’ignorer la ligne",
            UiText.DISTANCE_STRAIGHT to "Estimation à vol d’oiseau, pas une distance routière",
            UiText.DISTANCE_GPS to "Distance calculée à partir de la trace GPS enregistrée",
            UiText.DISTANCE_UNAVAILABLE to "Distance indisponible",
            UiText.GPS_POINTS_SAVED to "Points GPS enregistrés : {0}",
            UiText.AUTH_SIGN_IN to "Se connecter",
            UiText.LANGUAGE to "Langue",
            UiText.LANGUAGE_SYSTEM to "Utiliser la langue de l’appareil",
            UiText.GPS_PRECISE_REQUIRED to "L’accès à la localisation précise est nécessaire pour obtenir une trace GPS utile. Autorisez la localisation précise, puis appuyez de nouveau sur Enregistrer.",
            UiText.ANDROID_GPS_BACKGROUND_DENIED to "Android n’a pas autorisé l’enregistrement GPS en arrière-plan. Vérifiez les autorisations de localisation et de notifications.",
            UiText.IOS_LOCATION_ALWAYS_DENIED to "L’autorisation de localisation Toujours a été refusée. Autorisez l’accès à la localisation dans les réglages iOS pour enregistrer un trajet en arrière-plan.",
            UiText.IOS_LOCATION_ALWAYS_REQUIRED to "L’autorisation de localisation Toujours est nécessaire pour enregistrer un trajet en arrière-plan.",
            UiText.GPS_DISABLED to "Le GPS est désactivé. Activez les services de localisation pour continuer l’enregistrement.",
            UiText.GPS_PERMISSION_REVOKED to "L’autorisation de localisation a été révoquée. L’enregistrement est arrêté.",
            UiText.GPS_PROVIDER_UNAVAILABLE to "Le fournisseur GPS est indisponible.",
            UiText.GPS_NATIVE_ERROR to "L’appareil ne peut pas poursuivre l’enregistrement GPS.",
            UiText.GPS_NOTIFICATION_CHANNEL to "Enregistrement du trajet",
            UiText.GPS_NOTIFICATION_TITLE to "Tripventory enregistre votre trajet",
            UiText.GPS_NOTIFICATION_TEXT to "L’enregistrement GPS est actif. Appuyez sur Arrêter dans Tripventory pour terminer.",
            UiText.MOVE_STOP_UP to "Déplacer l’étape vers le haut",
            UiText.MOVE_STOP_DOWN to "Déplacer l’étape vers le bas",
            UiText.VISITED to "Visité",
            UiText.NOT_VISITED to "Non visité",
        )

        private val ITALIAN_EXTRA = mapOf(
            UiText.AUTH_WEB_TITLE to "Accedi a Tripventory",
            UiText.AUTH_CANCEL to "Annulla",
            UiText.FLIGHT_ADDED to "Volo {0} aggiunto al tuo diario di viaggio",
            UiText.AUTH_GOOGLE_ACCOUNT to "Account Google",
            UiText.AUTH_RESTORING to "Ripristino della sessione…",
            UiText.AUTH_SESSION_EXPIRED to "La tua sessione è scaduta. Accedi nuovamente con Google.",
            UiText.OFFLINE_QUEUED to "Sincronizzazione offline · {0} in coda",
            UiText.OFFLINE_CONFLICT to "Conflitto {0}: {1}",
            UiText.CONFLICT_REVIEW to "Controlla questa modifica",
            UiText.DISCARD_QUEUED to "Elimina la modifica in coda",
            UiText.SYNC_CONFLICTS to "{0} modifica/modifiche offline da controllare",
            UiText.SYNC_APPLIED to "Sincronizzate {0} modifiche offline",
            UiText.SYNC_REMAINING to "Restano {0} modifiche offline in coda",
            UiText.SYNC_DONE to "Tutto è sincronizzato",
            UiText.DATE_ISO to "AAAA-MM-GG",
            UiText.SHARED_UI_NOTE to "La stessa app funziona su Android, iOS e web.",
            UiText.GEO_CREDIT to "Dati geografici: GeoNames · CC BY 4.0",
            UiText.DEMO_DATA to "DATI DEMO",
            UiText.NOT_REAL_SCHEDULE to "Non è un vero orario dei voli",
            UiText.ADDING to "Aggiunta…",
            UiText.ADD_FLIGHT_TO_LOG to "Aggiungi {0} ai miei voli",
            UiText.ACTUAL_DETAILS_OPEN to "Inserisci i dati effettivi del volo",
            UiText.ACTUAL_DETAILS_CLOSE to "Chiudi i dettagli effettivi del volo",
            UiText.ACTUAL_DEPARTURE to "Partenza effettiva · {0}",
            UiText.LOCAL_DEPARTURE_FORMAT to "Partenza locale AAAA-MM-GGTHH:mm",
            UiText.UTC_OFFSET to "Scostamento UTC, ad es. +01:00",
            UiText.ACTUAL_ARRIVAL to "Arrivo effettivo · {0}",
            UiText.LOCAL_ARRIVAL_FORMAT to "Arrivo locale AAAA-MM-GGTHH:mm",
            UiText.AIRCRAFT_OPTIONAL to "Registrazione aeromobile (facoltativa)",
            UiText.DIVERTED_IATA to "IATA della destinazione effettiva, solo in caso di dirottamento",
            UiText.SAVE_COMPLETED to "Salva come completato",
            UiText.SAVE_DIVERTED to "Salva come dirottato",
            UiText.MARK_CANCELLED to "Segna come cancellato",
            UiText.GENERIC_ERROR to "Qualcosa è andato storto. Riprova.",
            UiText.SELECT_ORIGIN to "Seleziona un aeroporto di partenza dai suggerimenti",
            UiText.SELECT_DESTINATION to "Seleziona un aeroporto di destinazione dai suggerimenti",
            UiText.CHECK_SEARCH to "Controlla i dati di ricerca",
            UiText.FLIGHT_CORRECTION_SAVED to "Correzione del volo salvata",
            UiText.FLIGHT_CORRECTION_QUEUED to "Correzione salvata su questo dispositivo. Verrà sincronizzata al ripristino della connessione.",
            UiText.FLIGHT_CANCELLED to "Volo cancellato",
            UiText.FLIGHT_CANCELLATION_QUEUED to "Annullamento inserito nella coda del dispositivo",
            UiText.DISTANCE_NOTE to "Paesi e territori dipendenti sono conteggiati tramite i collegamenti canonici città-paese. I chilometri dei viaggi passati sono stime in linea retta tra i punti GeoNames, non distanze stradali. I chilometri GPS derivano dai punti registrati; i paesi non vengono dedotti automaticamente dalla traccia GPS.",
            UiText.ADD_CITY to "Aggiungi città",
            UiText.GPS_SAMPLE_QUEUED to "Punto GPS salvato su questo dispositivo. Verrà sincronizzato al ripristino della connessione.",
            UiText.GPS_CONFLICT to "Un conflitto di sincronizzazione offline blocca la coda. La registrazione è in pausa; controlla la modifica in attesa prima di riprendere.",
            UiText.GPS_QUEUE_WAITING to "I punti GPS sono salvati in modo sicuro su questo dispositivo e verranno sincronizzati appena possibile.",
            UiText.GPS_TRACK_SAVED to "Traccia GPS salvata",
            UiText.GPS_UNAVAILABLE_WEB to "La registrazione GPS in tempo reale è disponibile nelle app Android e iOS. Sul web puoi anche aggiungere viaggi in città già effettuati.",
            UiText.RECORDING_STARTED to "Registrazione avviata. Il GPS viene raccolto mentre la registrazione è attiva.",
            UiText.LOAD_TRIPS_FAILED to "Impossibile caricare i viaggi",
            UiText.CITY_SEARCH_FAILED to "Ricerca della città non riuscita",
            UiText.GPS_SYNC_FAILED to "Il punto GPS è salvato localmente, ma la sincronizzazione non è riuscita: {0}",
            UiText.GPS_STORE_FAILED to "Impossibile salvare il punto GPS su questo dispositivo: {0}",
            UiText.START_RECORDING_FAILED to "Impossibile avviare la registrazione",
            UiText.STOP_RECORDING_FAILED to "Impossibile interrompere la registrazione",
            UiText.SAVE_TRIP_FAILED to "Impossibile salvare il viaggio passato",
            UiText.DELETE_TRIP_FAILED to "Impossibile eliminare il viaggio",
            UiText.TRIP_SAVED to "Viaggio passato salvato",
            UiText.CSV_REQUIRED to "Colonne obbligatorie: flight_number, origin_iata, destination_iata, scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset",
            UiText.BATCH to "Lotto {0} · {1}",
            UiText.ROW to "Riga {0} · {1} · {2}",
            UiText.NO_FLIGHT_NUMBER to "Nessun numero di volo",
            UiText.PREVIEW_CREATED to "Anteprima creata. Controlla ogni riga prima dell’importazione.",
            UiText.PREVIEW_FAILED to "Impossibile creare l’anteprima CSV",
            UiText.IMPORT_COMMITTED to "Importazione completata. I voli importati restano non confermati finché non li verifichi.",
            UiText.IMPORT_FAILED to "Impossibile importare il CSV",
            UiText.SELECTED to "Selezionato: {0}",
            UiText.STAY_GROUP_ID to "ID del gruppo di soggiorno",
            UiText.STAY_GROUP_HELP to "Usa lo stesso gruppo di soggiorno per più attrazioni durante una permanenza continua. Crea un nuovo gruppo quando torni con un altro viaggio.",
            UiText.VISITS_COUNT to "Le tue visite registrate · {0}",
            UiText.COLLECTION_CREATED to "Raccolta creata",
            UiText.PLACE_ADDED to "{0} aggiunto",
            UiText.COLLECTION_PROGRESS to "{0} · {1}/{2} visitati",
            UiText.VISIT_SAVED to "Visita salvata",
            UiText.VISIT_SAVED_PARENT to "Visita salvata con una visita genitore esplicita",
            UiText.VISIT_SAVED_OFFLINE to "Visita salvata su questo dispositivo. Verrà sincronizzata al ripristino della connessione.",
            UiText.VISIT_OFFLINE_FAILED to "Impossibile salvare la visita offline",
            UiText.LOAD_VISITS_FAILED to "Impossibile caricare le visite",
            UiText.LOAD_COLLECTIONS_FAILED to "Impossibile caricare le raccolte",
            UiText.LOAD_MEMBERS_FAILED to "Impossibile caricare gli elementi della raccolta",
            UiText.CREATE_COLLECTION_FAILED to "Impossibile creare la raccolta",
            UiText.ADD_MEMBER_FAILED to "Impossibile aggiungere l’elemento",
            UiText.REMOVE_MEMBER_FAILED to "Impossibile rimuovere l’elemento",
            UiText.CSV_MISSING_FLIGHT to "Il numero del volo è obbligatorio",
            UiText.CSV_INVALID_ORIGIN to "L’origine deve essere un codice IATA di tre caratteri",
            UiText.CSV_INVALID_DESTINATION to "La destinazione deve essere un altro codice IATA di tre caratteri",
            UiText.CSV_UNKNOWN_ORIGIN to "L’aeroporto di partenza non è nel catalogo",
            UiText.CSV_UNKNOWN_DESTINATION to "L’aeroporto di destinazione non è nel catalogo",
            UiText.CSV_INVALID_ROUTE_TIME to "L’arrivo deve essere successivo alla partenza",
            UiText.CSV_INVALID_DEPARTURE to "L’ora locale di partenza, il fuso IANA e lo scostamento devono essere validi e coerenti",
            UiText.CSV_INVALID_ARRIVAL to "L’ora locale di arrivo, il fuso IANA e lo scostamento devono essere validi e coerenti",
            UiText.CSV_DUPLICATE to "Duplicato esatto della riga CSV {0}",
            UiText.CSV_ALREADY_IMPORTED to "Un volo identico è già presente in questo diario di viaggio",
            UiText.CSV_AMBIGUOUS to "Esiste già un volo con questo numero e questa tratta in questa data locale",
            UiText.CSV_OVERLAP to "Questo volo si sovrappone a un’attività esistente o importata in precedenza",
            UiText.STATUS_PLANNED to "Pianificato",
            UiText.STATUS_CONFIRMED to "Confermato",
            UiText.STATUS_COMPLETED to "Completato",
            UiText.STATUS_CANCELLED to "Cancellato",
            UiText.STATUS_DIVERTED to "Dirottato",
            UiText.STATUS_UNCONFIRMED to "Non confermato",
            UiText.WORKING to "Elaborazione…",
            UiText.ROAD_GPS_INFO to "Punti GPS salvati: {0}",
            UiText.CSV_STATUS_REVIEW to "Da controllare",
            UiText.CSV_STATUS_READY to "Pronto",
            UiText.CSV_STATUS_COMMITTED to "Importato",
            UiText.VISIT_SOURCE_MANUAL to "Manuale",
            UiText.VISIT_SOURCE_DERIVED to "Derivata da una visita genitore",
            UiText.ENTITY_CITY to "Città",
            UiText.ENTITY_ATTRACTION to "Attrazione",
            UiText.ENTITY_PLACE to "Luogo",
            UiText.ENTITY_COUNTRY to "Paese",
            UiText.KEEP_ROW_FAILED to "Impossibile mantenere la riga",
            UiText.SKIP_ROW_FAILED to "Impossibile ignorare la riga",
            UiText.DISTANCE_STRAIGHT to "Stima in linea retta, non distanza stradale",
            UiText.DISTANCE_GPS to "Distanza calcolata dalla traccia GPS registrata",
            UiText.DISTANCE_UNAVAILABLE to "Distanza non disponibile",
            UiText.GPS_POINTS_SAVED to "Punti GPS salvati: {0}",
            UiText.AUTH_SIGN_IN to "Accedi",
            UiText.LANGUAGE to "Lingua",
            UiText.LANGUAGE_SYSTEM to "Usa la lingua del dispositivo",
            UiText.GPS_PRECISE_REQUIRED to "Per ottenere una traccia GPS utile è necessaria la posizione precisa. Consenti la posizione precisa e tocca di nuovo Registra.",
            UiText.ANDROID_GPS_BACKGROUND_DENIED to "Android non ha consentito la registrazione GPS in background. Controlla le autorizzazioni di posizione e notifiche.",
            UiText.IOS_LOCATION_ALWAYS_DENIED to "L’autorizzazione alla posizione Sempre è stata negata. Consenti l’accesso alla posizione nelle Impostazioni iOS per registrare un viaggio in background.",
            UiText.IOS_LOCATION_ALWAYS_REQUIRED to "L’autorizzazione alla posizione Sempre è necessaria per registrare un viaggio in background.",
            UiText.GPS_DISABLED to "Il GPS è disattivato. Attiva i servizi di localizzazione per continuare la registrazione.",
            UiText.GPS_PERMISSION_REVOKED to "L’autorizzazione alla posizione è stata revocata. La registrazione è stata interrotta.",
            UiText.GPS_PROVIDER_UNAVAILABLE to "Il provider GPS non è disponibile.",
            UiText.GPS_NATIVE_ERROR to "Il dispositivo non può continuare la registrazione GPS.",
            UiText.GPS_NOTIFICATION_CHANNEL to "Registrazione del viaggio",
            UiText.GPS_NOTIFICATION_TITLE to "Tripventory sta registrando il viaggio",
            UiText.GPS_NOTIFICATION_TEXT to "La registrazione GPS è attiva. Tocca Interrompi in Tripventory per terminare.",
            UiText.MOVE_STOP_UP to "Sposta la tappa in alto",
            UiText.MOVE_STOP_DOWN to "Sposta la tappa in basso",
            UiText.VISITED to "Visitato",
            UiText.NOT_VISITED to "Non visitato",
        )

        private val PORTUGUESE_EXTRA = mapOf(
            UiText.AUTH_WEB_TITLE to "Iniciar sessão no Tripventory",
            UiText.AUTH_CANCEL to "Cancelar",
            UiText.FLIGHT_ADDED to "Voo {0} adicionado ao teu registo de viagens",
            UiText.AUTH_GOOGLE_ACCOUNT to "Conta Google",
            UiText.AUTH_RESTORING to "A restaurar a sua sessão…",
            UiText.AUTH_SESSION_EXPIRED to "A sua sessão expirou. Inicie sessão novamente com o Google.",
            UiText.OFFLINE_QUEUED to "Sincronização offline · {0} pendentes",
            UiText.OFFLINE_CONFLICT to "Conflito {0}: {1}",
            UiText.CONFLICT_REVIEW to "Rever esta alteração",
            UiText.DISCARD_QUEUED to "Descartar alteração pendente",
            UiText.SYNC_CONFLICTS to "{0} alteração(ões) offline precisam de revisão",
            UiText.SYNC_APPLIED to "{0} alteração(ões) offline sincronizada(s)",
            UiText.SYNC_REMAINING to "Restam {0} alteração(ões) offline pendentes",
            UiText.SYNC_DONE to "Tudo está sincronizado",
            UiText.DATE_ISO to "AAAA-MM-DD",
            UiText.SHARED_UI_NOTE to "A mesma aplicação funciona em Android, iOS e web.",
            UiText.GEO_CREDIT to "Dados geográficos: GeoNames · CC BY 4.0",
            UiText.DEMO_DATA to "DADOS DE DEMONSTRAÇÃO",
            UiText.NOT_REAL_SCHEDULE to "Não é um horário de voos real",
            UiText.ADDING to "A adicionar…",
            UiText.ADD_FLIGHT_TO_LOG to "Adicionar {0} aos meus voos",
            UiText.ACTUAL_DETAILS_OPEN to "Introduzir os dados reais do voo",
            UiText.ACTUAL_DETAILS_CLOSE to "Fechar os detalhes reais do voo",
            UiText.ACTUAL_DEPARTURE to "Partida real · {0}",
            UiText.LOCAL_DEPARTURE_FORMAT to "Partida local AAAA-MM-DDTHH:mm",
            UiText.UTC_OFFSET to "Desvio UTC, por exemplo +01:00",
            UiText.ACTUAL_ARRIVAL to "Chegada real · {0}",
            UiText.LOCAL_ARRIVAL_FORMAT to "Chegada local AAAA-MM-DDTHH:mm",
            UiText.AIRCRAFT_OPTIONAL to "Matrícula da aeronave (opcional)",
            UiText.DIVERTED_IATA to "IATA do destino real, apenas se houve desvio",
            UiText.SAVE_COMPLETED to "Guardar como concluído",
            UiText.SAVE_DIVERTED to "Guardar como desviado",
            UiText.MARK_CANCELLED to "Marcar como cancelado",
            UiText.GENERIC_ERROR to "Ocorreu um erro. Tenta novamente.",
            UiText.SELECT_ORIGIN to "Seleciona um aeroporto de origem nas sugestões",
            UiText.SELECT_DESTINATION to "Seleciona um aeroporto de destino nas sugestões",
            UiText.CHECK_SEARCH to "Verifica os dados da pesquisa",
            UiText.FLIGHT_CORRECTION_SAVED to "Correção do voo guardada",
            UiText.FLIGHT_CORRECTION_QUEUED to "Correção guardada neste dispositivo. Será sincronizada quando a ligação for restabelecida.",
            UiText.FLIGHT_CANCELLED to "Voo cancelado",
            UiText.FLIGHT_CANCELLATION_QUEUED to "Cancelamento colocado na fila deste dispositivo",
            UiText.DISTANCE_NOTE to "Os países e territórios dependentes são contabilizados através das ligações canónicas entre cidade e país. Os quilómetros das viagens anteriores são estimativas em linha reta entre pontos GeoNames, não distâncias por estrada. Os quilómetros GPS vêm dos pontos registados; os países não são inferidos automaticamente do trajeto GPS.",
            UiText.ADD_CITY to "Adicionar cidade",
            UiText.GPS_SAMPLE_QUEUED to "Ponto GPS guardado neste dispositivo. Será sincronizado quando a ligação for restabelecida.",
            UiText.GPS_CONFLICT to "Um conflito de sincronização offline bloqueia a fila. A gravação está em pausa; revê a alteração pendente antes de retomar.",
            UiText.GPS_QUEUE_WAITING to "Os pontos GPS estão guardados em segurança neste dispositivo e serão sincronizados assim que possível.",
            UiText.GPS_TRACK_SAVED to "Trajeto GPS guardado",
            UiText.GPS_UNAVAILABLE_WEB to "A gravação GPS em direto está disponível nas aplicações Android e iOS. Também podes adicionar na web viagens anteriores entre cidades.",
            UiText.RECORDING_STARTED to "Gravação iniciada. O GPS é recolhido enquanto a gravação estiver ativa.",
            UiText.LOAD_TRIPS_FAILED to "Não foi possível carregar as viagens",
            UiText.CITY_SEARCH_FAILED to "A pesquisa de cidades falhou",
            UiText.GPS_SYNC_FAILED to "O ponto GPS está guardado localmente, mas a sincronização falhou: {0}",
            UiText.GPS_STORE_FAILED to "Não foi possível guardar o ponto GPS neste dispositivo: {0}",
            UiText.START_RECORDING_FAILED to "Não foi possível iniciar a gravação",
            UiText.STOP_RECORDING_FAILED to "Não foi possível parar a gravação",
            UiText.SAVE_TRIP_FAILED to "Não foi possível guardar a viagem anterior",
            UiText.DELETE_TRIP_FAILED to "Não foi possível eliminar a viagem",
            UiText.TRIP_SAVED to "Viagem anterior guardada",
            UiText.CSV_REQUIRED to "Colunas obrigatórias: flight_number, origin_iata, destination_iata, scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset",
            UiText.BATCH to "Lote {0} · {1}",
            UiText.ROW to "Linha {0} · {1} · {2}",
            UiText.NO_FLIGHT_NUMBER to "Sem número de voo",
            UiText.PREVIEW_CREATED to "Pré-visualização criada. Revê todas as linhas antes de importar.",
            UiText.PREVIEW_FAILED to "Não foi possível criar a pré-visualização do CSV",
            UiText.IMPORT_COMMITTED to "Importação confirmada. Os voos importados permanecem por confirmar até os verificares.",
            UiText.IMPORT_FAILED to "Não foi possível importar o CSV",
            UiText.SELECTED to "Selecionado: {0}",
            UiText.STAY_GROUP_ID to "ID do grupo de estadia",
            UiText.STAY_GROUP_HELP to "Usa o mesmo grupo de estadia para várias atrações durante uma estadia contínua. Cria um novo grupo quando regressares noutra viagem.",
            UiText.VISITS_COUNT to "As tuas visitas registadas · {0}",
            UiText.COLLECTION_CREATED to "Coleção criada",
            UiText.PLACE_ADDED to "{0} adicionado",
            UiText.COLLECTION_PROGRESS to "{0} · {1}/{2} visitados",
            UiText.VISIT_SAVED to "Visita guardada",
            UiText.VISIT_SAVED_PARENT to "Visita guardada com uma visita principal explícita",
            UiText.VISIT_SAVED_OFFLINE to "Visita guardada neste dispositivo. Será sincronizada quando a ligação for restabelecida.",
            UiText.VISIT_OFFLINE_FAILED to "Não foi possível guardar a visita offline",
            UiText.LOAD_VISITS_FAILED to "Não foi possível carregar as visitas",
            UiText.LOAD_COLLECTIONS_FAILED to "Não foi possível carregar as coleções",
            UiText.LOAD_MEMBERS_FAILED to "Não foi possível carregar os elementos da coleção",
            UiText.CREATE_COLLECTION_FAILED to "Não foi possível criar a coleção",
            UiText.ADD_MEMBER_FAILED to "Não foi possível adicionar o elemento",
            UiText.REMOVE_MEMBER_FAILED to "Não foi possível remover o elemento",
            UiText.CSV_MISSING_FLIGHT to "O número do voo é obrigatório",
            UiText.CSV_INVALID_ORIGIN to "A origem tem de ser um código IATA de três caracteres",
            UiText.CSV_INVALID_DESTINATION to "O destino tem de ser outro código IATA de três caracteres",
            UiText.CSV_UNKNOWN_ORIGIN to "O aeroporto de origem não consta do catálogo",
            UiText.CSV_UNKNOWN_DESTINATION to "O aeroporto de destino não consta do catálogo",
            UiText.CSV_INVALID_ROUTE_TIME to "A chegada tem de ser posterior à partida",
            UiText.CSV_INVALID_DEPARTURE to "A hora local de partida, o fuso IANA e o desvio têm de ser válidos e coerentes",
            UiText.CSV_INVALID_ARRIVAL to "A hora local de chegada, o fuso IANA e o desvio têm de ser válidos e coerentes",
            UiText.CSV_DUPLICATE to "Duplicado exato da linha CSV {0}",
            UiText.CSV_ALREADY_IMPORTED to "Já existe um voo exatamente igual neste registo de viagens",
            UiText.CSV_AMBIGUOUS to "Já existe um voo com este número e esta rota nesta data local",
            UiText.CSV_OVERLAP to "Este voo sobrepõe-se a uma atividade existente ou importada anteriormente",
            UiText.STATUS_PLANNED to "Planeado",
            UiText.STATUS_CONFIRMED to "Confirmado",
            UiText.STATUS_COMPLETED to "Concluído",
            UiText.STATUS_CANCELLED to "Cancelado",
            UiText.STATUS_DIVERTED to "Desviado",
            UiText.STATUS_UNCONFIRMED to "Por confirmar",
            UiText.WORKING to "A processar…",
            UiText.ROAD_GPS_INFO to "Pontos GPS guardados: {0}",
            UiText.CSV_STATUS_REVIEW to "Requer revisão",
            UiText.CSV_STATUS_READY to "Pronto",
            UiText.CSV_STATUS_COMMITTED to "Importado",
            UiText.VISIT_SOURCE_MANUAL to "Manual",
            UiText.VISIT_SOURCE_DERIVED to "Derivada de uma visita principal",
            UiText.ENTITY_CITY to "Cidade",
            UiText.ENTITY_ATTRACTION to "Atração",
            UiText.ENTITY_PLACE to "Local",
            UiText.ENTITY_COUNTRY to "País",
            UiText.KEEP_ROW_FAILED to "Não foi possível manter a linha",
            UiText.SKIP_ROW_FAILED to "Não foi possível ignorar a linha",
            UiText.DISTANCE_STRAIGHT to "Estimativa em linha reta, não é distância por estrada",
            UiText.DISTANCE_GPS to "Distância calculada a partir do trajeto GPS registado",
            UiText.DISTANCE_UNAVAILABLE to "Distância indisponível",
            UiText.GPS_POINTS_SAVED to "Pontos GPS guardados: {0}",
            UiText.AUTH_SIGN_IN to "Iniciar sessão",
            UiText.LANGUAGE to "Idioma",
            UiText.LANGUAGE_SYSTEM to "Usar o idioma do dispositivo",
            UiText.GPS_PRECISE_REQUIRED to "É necessária a localização precisa para obter um trajeto GPS útil. Permite a localização precisa e toca novamente em Gravar.",
            UiText.ANDROID_GPS_BACKGROUND_DENIED to "O Android não permitiu a gravação GPS em segundo plano. Verifica as permissões de localização e notificações.",
            UiText.IOS_LOCATION_ALWAYS_DENIED to "A permissão de localização Sempre foi recusada. Permite o acesso à localização nas Definições do iOS para gravar uma viagem em segundo plano.",
            UiText.IOS_LOCATION_ALWAYS_REQUIRED to "A permissão de localização Sempre é necessária para gravar uma viagem em segundo plano.",
            UiText.GPS_DISABLED to "O GPS está desativado. Ativa os serviços de localização para continuar a gravação.",
            UiText.GPS_PERMISSION_REVOKED to "A permissão de localização foi revogada. A gravação foi interrompida.",
            UiText.GPS_PROVIDER_UNAVAILABLE to "O fornecedor GPS não está disponível.",
            UiText.GPS_NATIVE_ERROR to "O dispositivo não consegue continuar a gravação GPS.",
            UiText.GPS_NOTIFICATION_CHANNEL to "Gravação da viagem",
            UiText.GPS_NOTIFICATION_TITLE to "O Tripventory está a gravar a tua viagem",
            UiText.GPS_NOTIFICATION_TEXT to "A gravação GPS está ativa. Toca em Parar no Tripventory para terminar.",
            UiText.MOVE_STOP_UP to "Mover paragem para cima",
            UiText.MOVE_STOP_DOWN to "Mover paragem para baixo",
            UiText.VISITED to "Visitado",
            UiText.NOT_VISITED to "Não visitado",
        )

        private val COUNTRY_TRANSLATIONS: Map<String, Map<String, String>> = mapOf(
            "pl" to mapOf(
                UiText.COUNTRY_FLAG to "Flaga: {0}",
                UiText.COUNTRY_LOG to "Odwiedzone kraje i terytoria",
                UiText.COUNTRY_INTRO to "Dodawaj odwiedzone kraje z mapy świata lub przez wyszukiwarkę. Sam wybierasz, które definicje wliczają się do Twojego wyniku.",
                UiText.COUNTRY_TOTAL to "Kraje liczone według Twoich definicji: {0}",
                UiText.COUNTRY_DEFINITIONS to "Co jest dla mnie krajem",
                UiText.COUNTRY_MAP to "Mapa",
                UiText.COUNTRY_LIST to "Lista i wyszukiwarka",
                UiText.COUNTRY_SEARCH to "Szukaj kraju lub terytorium",
                UiText.COUNTRY_MAP_HELP to "Dotknij kraju na mapie. Małe wyspy i sporne obszary łatwiej znaleźć przez wyszukiwarkę.",
                UiText.COUNTRY_SEARCH_EMPTY to "Brak pasujących krajów lub terytoriów",
                UiText.COUNTRY_VISIT_FROM to "Odwiedzono od · RRRR-MM-DD",
                UiText.COUNTRY_VISIT_TO to "Odwiedzono do · opcjonalnie, RRRR-MM-DD",
                UiText.COUNTRY_MARK_VISITED to "Dodaj odwiedzenie do historii",
                UiText.COUNTRY_ADD_ANOTHER to "Dodaj kolejną wizytę",
                UiText.COUNTRY_SAVED to "Zapisano odwiedzenie kraju",
                UiText.COUNTRY_SAVE_FAILED to "Nie udało się zapisać odwiedzenia kraju",
                UiText.COUNTRY_LOAD_FAILED to "Nie udało się pobrać katalogu krajów",
                UiText.COUNTRY_PREFERENCES_FAILED to "Nie udało się zapisać definicji krajów",
                UiText.COUNTRY_ALREADY_VISITED to "Już uwzględniony w wybranych definicjach. Ostatnia wizyta: {0}",
                UiText.COUNTRY_CATEGORY_UN_MEMBER to "Państwa członkowskie ONZ",
                UiText.COUNTRY_CATEGORY_UN_MEMBER_DESC to "193 państwa członkowskie Organizacji Narodów Zjednoczonych.",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER to "Państwa-obserwatorzy ONZ",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER_DESC to "Stolica Apostolska i Państwo Palestyna, mające status nieczłonkowskich państw-obserwatorów.",
                UiText.COUNTRY_CATEGORY_SOVEREIGN to "Państwa suwerenne",
                UiText.COUNTRY_CATEGORY_SOVEREIGN_DESC to "Państwa członkowskie ONZ oraz dwa państwa-obserwatorzy ONZ w tym katalogu.",
                UiText.COUNTRY_CATEGORY_ISO to "Jednostki ISO 3166-1",
                UiText.COUNTRY_CATEGORY_ISO_DESC to "Jednostki z kodem kraju lub terytorium ISO 3166-1, w tym terytoria zależne.",
                UiText.COUNTRY_CATEGORY_DEPENDENT to "Terytoria zależne",
                UiText.COUNTRY_CATEGORY_DEPENDENT_DESC to "Terytoria zamorskie, zależne i stowarzyszone. Ta kategoria pokrywa się z ISO 3166-1.",
                UiText.COUNTRY_CATEGORY_DE_FACTO to "Jednostki de facto",
                UiText.COUNTRY_CATEGORY_DE_FACTO_DESC to "Jednostki z własną administracją, ale bez szerokiego międzynarodowego uznania.",
                UiText.COUNTRY_CATEGORY_DISPUTED to "Obszary sporne",
                UiText.COUNTRY_CATEGORY_DISPUTED_DESC to "Terytoria o spornym statusie lub suwerenności. Mogą należeć też do innych kategorii.",
                UiText.COUNTRY_CATEGORY_SPECIAL to "Obszary specjalne",
                UiText.COUNTRY_CATEGORY_SPECIAL_DESC to "Szczególne obszary geograficzne i wyspy niebędące państwami suwerennymi, np. Antarktyda lub Saba.",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY to "Dependencje Korony",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY_DESC to "Dependencje Korony Brytyjskiej: Jersey, Guernsey i Wyspa Man.",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE to "Państwa stowarzyszone",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE_DESC to "Samorządne państwa w wolnym stowarzyszeniu, np. Wyspy Cooka i Niue.",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN to "Specjalne regiony administracyjne",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN_DESC to "Terytoria o odrębnym specjalnym statusie administracyjnym, np. Hongkong i Makau.",
            ),
            "de" to mapOf(
                UiText.COUNTRY_FLAG to "Flagge von {0}",
                UiText.COUNTRY_LOG to "Besuchte Länder und Gebiete",
                UiText.COUNTRY_INTRO to "Füge besuchte Länder über die Weltkarte oder die Suche hinzu. Du entscheidest, welche Definitionen zu deiner Gesamtzahl zählen.",
                UiText.COUNTRY_TOTAL to "Länder nach deinen Definitionen: {0}",
                UiText.COUNTRY_DEFINITIONS to "Was zählt für mich als Land",
                UiText.COUNTRY_MAP to "Karte",
                UiText.COUNTRY_LIST to "Suchliste",
                UiText.COUNTRY_SEARCH to "Land oder Gebiet suchen",
                UiText.COUNTRY_MAP_HELP to "Tippe auf ein Land auf der Karte. Kleine Inseln und umstrittene Gebiete findest du leichter über die Suche.",
                UiText.COUNTRY_SEARCH_EMPTY to "Keine passenden Länder oder Gebiete",
                UiText.COUNTRY_VISIT_FROM to "Besucht ab · JJJJ-MM-TT",
                UiText.COUNTRY_VISIT_TO to "Besucht bis · optional, JJJJ-MM-TT",
                UiText.COUNTRY_MARK_VISITED to "Besuch zum Reiseverlauf hinzufügen",
                UiText.COUNTRY_ADD_ANOTHER to "Weiteren Besuch hinzufügen",
                UiText.COUNTRY_SAVED to "Länderbesuch gespeichert",
                UiText.COUNTRY_SAVE_FAILED to "Länderbesuch konnte nicht gespeichert werden",
                UiText.COUNTRY_LOAD_FAILED to "Länderkatalog konnte nicht geladen werden",
                UiText.COUNTRY_PREFERENCES_FAILED to "Länderdefinitionen konnten nicht gespeichert werden",
                UiText.COUNTRY_ALREADY_VISITED to "Wird in deinen ausgewählten Definitionen bereits gezählt. Letzter Besuch: {0}",
                UiText.COUNTRY_CATEGORY_UN_MEMBER to "UN-Mitgliedstaaten",
                UiText.COUNTRY_CATEGORY_UN_MEMBER_DESC to "Die 193 Mitgliedstaaten der Vereinten Nationen.",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER to "UN-Beobachterstaaten",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER_DESC to "Der Heilige Stuhl und der Staat Palästina mit Beobachterstatus.",
                UiText.COUNTRY_CATEGORY_SOVEREIGN to "Souveräne Staaten",
                UiText.COUNTRY_CATEGORY_SOVEREIGN_DESC to "UN-Mitgliedstaaten sowie die beiden UN-Beobachterstaaten in diesem Katalog.",
                UiText.COUNTRY_CATEGORY_ISO to "ISO-3166-1-Einheiten",
                UiText.COUNTRY_CATEGORY_ISO_DESC to "Einheiten mit einem ISO-3166-1-Länder- oder Gebietscode, einschließlich abhängiger Gebiete.",
                UiText.COUNTRY_CATEGORY_DEPENDENT to "Abhängige Gebiete",
                UiText.COUNTRY_CATEGORY_DEPENDENT_DESC to "Überseegebiete, abhängige und assoziierte Gebiete. Überschneidet sich mit ISO 3166-1.",
                UiText.COUNTRY_CATEGORY_DE_FACTO to "De-facto-Gebilde",
                UiText.COUNTRY_CATEGORY_DE_FACTO_DESC to "Gebiete mit eigener Verwaltung, aber ohne breite internationale Anerkennung.",
                UiText.COUNTRY_CATEGORY_DISPUTED to "Umstrittene Gebiete",
                UiText.COUNTRY_CATEGORY_DISPUTED_DESC to "Gebiete mit umstrittener Souveränität oder Rechtsstellung. Sie können auch anderen Gruppen angehören.",
                UiText.COUNTRY_CATEGORY_SPECIAL to "Sondergebiete",
                UiText.COUNTRY_CATEGORY_SPECIAL_DESC to "Besondere geografische Gebiete und Inseln, die keine souveränen Staaten sind, etwa die Antarktis oder Saba.",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY to "Kronbesitzungen",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY_DESC to "Die Kronbesitzungen Jersey, Guernsey und die Isle of Man.",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE to "Assoziierte Staaten",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE_DESC to "Selbstverwaltete Staaten in freier Assoziation, etwa die Cookinseln und Niue.",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN to "Sonderverwaltungsregionen",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN_DESC to "Gebiete mit besonderem Verwaltungsstatus, etwa Hongkong und Macau.",
            ),
            "es" to mapOf(
                UiText.COUNTRY_FLAG to "Bandera de {0}",
                UiText.COUNTRY_LOG to "Países y territorios visitados",
                UiText.COUNTRY_INTRO to "Añade los países que has visitado desde el mapa mundial o mediante la búsqueda. Tú decides qué definiciones cuentan para el total.",
                UiText.COUNTRY_TOTAL to "Países contados según tus definiciones: {0}",
                UiText.COUNTRY_DEFINITIONS to "Qué considero un país",
                UiText.COUNTRY_MAP to "Mapa",
                UiText.COUNTRY_LIST to "Lista de búsqueda",
                UiText.COUNTRY_SEARCH to "Buscar país o territorio",
                UiText.COUNTRY_MAP_HELP to "Toca un país en el mapa. Las islas pequeñas y las zonas disputadas son más fáciles de encontrar con la búsqueda.",
                UiText.COUNTRY_SEARCH_EMPTY to "No hay países ni territorios coincidentes",
                UiText.COUNTRY_VISIT_FROM to "Visitado desde · AAAA-MM-DD",
                UiText.COUNTRY_VISIT_TO to "Visitado hasta · opcional, AAAA-MM-DD",
                UiText.COUNTRY_MARK_VISITED to "Añadir visita al historial",
                UiText.COUNTRY_ADD_ANOTHER to "Añadir otra visita",
                UiText.COUNTRY_SAVED to "Visita del país guardada",
                UiText.COUNTRY_SAVE_FAILED to "No se pudo guardar la visita del país",
                UiText.COUNTRY_LOAD_FAILED to "No se pudo cargar el catálogo de países",
                UiText.COUNTRY_PREFERENCES_FAILED to "No se pudieron guardar las definiciones de país",
                UiText.COUNTRY_ALREADY_VISITED to "Ya cuenta según las definiciones seleccionadas. Última visita: {0}",
                UiText.COUNTRY_CATEGORY_UN_MEMBER to "Estados miembros de la ONU",
                UiText.COUNTRY_CATEGORY_UN_MEMBER_DESC to "Los 193 Estados miembros de las Naciones Unidas.",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER to "Estados observadores de la ONU",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER_DESC to "La Santa Sede y el Estado de Palestina, con estatus de observador no miembro.",
                UiText.COUNTRY_CATEGORY_SOVEREIGN to "Estados soberanos",
                UiText.COUNTRY_CATEGORY_SOVEREIGN_DESC to "Estados miembros de la ONU y los dos Estados observadores de este catálogo.",
                UiText.COUNTRY_CATEGORY_ISO to "Entidades ISO 3166-1",
                UiText.COUNTRY_CATEGORY_ISO_DESC to "Entidades con código de país o territorio ISO 3166-1, incluidos los territorios dependientes.",
                UiText.COUNTRY_CATEGORY_DEPENDENT to "Territorios dependientes",
                UiText.COUNTRY_CATEGORY_DEPENDENT_DESC to "Territorios de ultramar, dependientes y asociados. Se solapan con ISO 3166-1.",
                UiText.COUNTRY_CATEGORY_DE_FACTO to "Entidades de facto",
                UiText.COUNTRY_CATEGORY_DE_FACTO_DESC to "Entidades con administración propia, pero sin amplio reconocimiento internacional.",
                UiText.COUNTRY_CATEGORY_DISPUTED to "Territorios disputados",
                UiText.COUNTRY_CATEGORY_DISPUTED_DESC to "Territorios cuya soberanía o estatus está disputado. Pueden pertenecer a otros grupos.",
                UiText.COUNTRY_CATEGORY_SPECIAL to "Zonas especiales",
                UiText.COUNTRY_CATEGORY_SPECIAL_DESC to "Zonas geográficas e islas especiales que no son Estados soberanos, como la Antártida o Saba.",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY to "Dependencias de la Corona",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY_DESC to "Las dependencias de la Corona: Jersey, Guernsey e Isla de Man.",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE to "Estados asociados",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE_DESC to "Estados autónomos en libre asociación, como las Islas Cook y Niue.",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN to "Regiones administrativas especiales",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN_DESC to "Territorios con un estatuto administrativo especial, como Hong Kong y Macao.",
            ),
            "fr" to mapOf(
                UiText.COUNTRY_FLAG to "Drapeau de {0}",
                UiText.COUNTRY_LOG to "Pays et territoires visités",
                UiText.COUNTRY_INTRO to "Ajoutez les pays visités depuis la carte du monde ou avec la recherche. Vous choisissez les définitions prises en compte dans votre total.",
                UiText.COUNTRY_TOTAL to "Pays comptés selon vos définitions : {0}",
                UiText.COUNTRY_DEFINITIONS to "Ce qui compte comme un pays pour moi",
                UiText.COUNTRY_MAP to "Carte",
                UiText.COUNTRY_LIST to "Liste de recherche",
                UiText.COUNTRY_SEARCH to "Rechercher un pays ou territoire",
                UiText.COUNTRY_MAP_HELP to "Touchez un pays sur la carte. Les petites îles et les zones contestées sont plus faciles à trouver avec la recherche.",
                UiText.COUNTRY_SEARCH_EMPTY to "Aucun pays ou territoire correspondant",
                UiText.COUNTRY_VISIT_FROM to "Visité depuis · AAAA-MM-JJ",
                UiText.COUNTRY_VISIT_TO to "Visité jusqu’au · facultatif, AAAA-MM-JJ",
                UiText.COUNTRY_MARK_VISITED to "Ajouter la visite à l’historique",
                UiText.COUNTRY_ADD_ANOTHER to "Ajouter une autre visite",
                UiText.COUNTRY_SAVED to "Visite du pays enregistrée",
                UiText.COUNTRY_SAVE_FAILED to "Impossible d’enregistrer cette visite",
                UiText.COUNTRY_LOAD_FAILED to "Impossible de charger le catalogue des pays",
                UiText.COUNTRY_PREFERENCES_FAILED to "Impossible d’enregistrer les définitions de pays",
                UiText.COUNTRY_ALREADY_VISITED to "Déjà compté dans les définitions sélectionnées. Dernière visite : {0}",
                UiText.COUNTRY_CATEGORY_UN_MEMBER to "États membres de l’ONU",
                UiText.COUNTRY_CATEGORY_UN_MEMBER_DESC to "Les 193 États membres des Nations Unies.",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER to "États observateurs de l’ONU",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER_DESC to "Le Saint-Siège et l’État de Palestine, qui ont le statut d’observateur non membre.",
                UiText.COUNTRY_CATEGORY_SOVEREIGN to "États souverains",
                UiText.COUNTRY_CATEGORY_SOVEREIGN_DESC to "Les États membres de l’ONU et les deux États observateurs de ce catalogue.",
                UiText.COUNTRY_CATEGORY_ISO to "Entités ISO 3166-1",
                UiText.COUNTRY_CATEGORY_ISO_DESC to "Entités ayant un code pays ou territoire ISO 3166-1, y compris les dépendances.",
                UiText.COUNTRY_CATEGORY_DEPENDENT to "Territoires dépendants",
                UiText.COUNTRY_CATEGORY_DEPENDENT_DESC to "Territoires d’outre-mer, dépendants et associés. Cette catégorie recoupe ISO 3166-1.",
                UiText.COUNTRY_CATEGORY_DE_FACTO to "Entités de facto",
                UiText.COUNTRY_CATEGORY_DE_FACTO_DESC to "Entités dotées de leur propre administration sans large reconnaissance internationale.",
                UiText.COUNTRY_CATEGORY_DISPUTED to "Zones contestées",
                UiText.COUNTRY_CATEGORY_DISPUTED_DESC to "Territoires dont la souveraineté ou le statut est contesté. Ils peuvent aussi appartenir à d’autres groupes.",
                UiText.COUNTRY_CATEGORY_SPECIAL to "Zones spéciales",
                UiText.COUNTRY_CATEGORY_SPECIAL_DESC to "Zones géographiques et îles particulières qui ne sont pas des États souverains, comme l’Antarctique ou Saba.",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY to "Dépendances de la Couronne",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY_DESC to "Les dépendances de la Couronne : Jersey, Guernesey et l’île de Man.",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE to "États associés",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE_DESC to "États autonomes en libre association, comme les îles Cook et Niue.",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN to "Régions administratives spéciales",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN_DESC to "Territoires dotés d’un statut administratif spécial, comme Hong Kong et Macao.",
            ),
            "it" to mapOf(
                UiText.COUNTRY_FLAG to "Bandiera di {0}",
                UiText.COUNTRY_LOG to "Paesi e territori visitati",
                UiText.COUNTRY_INTRO to "Aggiungi i paesi visitati dalla mappa del mondo o tramite ricerca. Decidi tu quali definizioni includere nel totale.",
                UiText.COUNTRY_TOTAL to "Paesi conteggiati secondo le tue definizioni: {0}",
                UiText.COUNTRY_DEFINITIONS to "Cosa considero un paese",
                UiText.COUNTRY_MAP to "Mappa",
                UiText.COUNTRY_LIST to "Elenco di ricerca",
                UiText.COUNTRY_SEARCH to "Cerca paese o territorio",
                UiText.COUNTRY_MAP_HELP to "Tocca un paese sulla mappa. Le isole piccole e le aree contese sono più facili da trovare con la ricerca.",
                UiText.COUNTRY_SEARCH_EMPTY to "Nessun paese o territorio corrispondente",
                UiText.COUNTRY_VISIT_FROM to "Visitato dal · AAAA-MM-GG",
                UiText.COUNTRY_VISIT_TO to "Visitato al · facoltativo, AAAA-MM-GG",
                UiText.COUNTRY_MARK_VISITED to "Aggiungi visita alla cronologia",
                UiText.COUNTRY_ADD_ANOTHER to "Aggiungi un'altra visita",
                UiText.COUNTRY_SAVED to "Visita del paese salvata",
                UiText.COUNTRY_SAVE_FAILED to "Impossibile salvare la visita",
                UiText.COUNTRY_LOAD_FAILED to "Impossibile caricare il catalogo dei paesi",
                UiText.COUNTRY_PREFERENCES_FAILED to "Impossibile salvare le definizioni dei paesi",
                UiText.COUNTRY_ALREADY_VISITED to "Già conteggiato nelle definizioni selezionate. Ultima visita: {0}",
                UiText.COUNTRY_CATEGORY_UN_MEMBER to "Stati membri dell’ONU",
                UiText.COUNTRY_CATEGORY_UN_MEMBER_DESC to "I 193 Stati membri delle Nazioni Unite.",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER to "Stati osservatori dell’ONU",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER_DESC to "La Santa Sede e lo Stato di Palestina, con status di osservatore non membro.",
                UiText.COUNTRY_CATEGORY_SOVEREIGN to "Stati sovrani",
                UiText.COUNTRY_CATEGORY_SOVEREIGN_DESC to "Gli Stati membri dell’ONU e i due Stati osservatori di questo catalogo.",
                UiText.COUNTRY_CATEGORY_ISO to "Entità ISO 3166-1",
                UiText.COUNTRY_CATEGORY_ISO_DESC to "Entità con codice paese o territorio ISO 3166-1, incluse le dipendenze.",
                UiText.COUNTRY_CATEGORY_DEPENDENT to "Territori dipendenti",
                UiText.COUNTRY_CATEGORY_DEPENDENT_DESC to "Territori d'oltremare, dipendenti e associati. Si sovrappongono a ISO 3166-1.",
                UiText.COUNTRY_CATEGORY_DE_FACTO to "Entità de facto",
                UiText.COUNTRY_CATEGORY_DE_FACTO_DESC to "Entità con amministrazione propria ma senza ampio riconoscimento internazionale.",
                UiText.COUNTRY_CATEGORY_DISPUTED to "Aree contese",
                UiText.COUNTRY_CATEGORY_DISPUTED_DESC to "Territori con sovranità o status controversi. Possono appartenere anche ad altri gruppi.",
                UiText.COUNTRY_CATEGORY_SPECIAL to "Aree speciali",
                UiText.COUNTRY_CATEGORY_SPECIAL_DESC to "Aree geografiche speciali e isole che non sono Stati sovrani, come l’Antartide o Saba.",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY to "Dipendenze della Corona",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY_DESC to "Le dipendenze della Corona: Jersey, Guernsey e Isola di Man.",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE to "Stati associati",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE_DESC to "Stati autonomi in libera associazione, come le Isole Cook e Niue.",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN to "Regioni amministrative speciali",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN_DESC to "Territori con uno status amministrativo speciale, come Hong Kong e Macao.",
            ),
            "pt" to mapOf(
                UiText.COUNTRY_FLAG to "Bandeira de {0}",
                UiText.COUNTRY_LOG to "Países e territórios visitados",
                UiText.COUNTRY_INTRO to "Adicione países visitados pelo mapa-mundo ou pela pesquisa. Você decide quais definições contam para o total.",
                UiText.COUNTRY_TOTAL to "Países contabilizados pelas suas definições: {0}",
                UiText.COUNTRY_DEFINITIONS to "O que considero um país",
                UiText.COUNTRY_MAP to "Mapa",
                UiText.COUNTRY_LIST to "Lista de pesquisa",
                UiText.COUNTRY_SEARCH to "Pesquisar país ou território",
                UiText.COUNTRY_MAP_HELP to "Toque num país no mapa. Ilhas pequenas e áreas disputadas são mais fáceis de encontrar pela pesquisa.",
                UiText.COUNTRY_SEARCH_EMPTY to "Nenhum país ou território correspondente",
                UiText.COUNTRY_VISIT_FROM to "Visitado desde · AAAA-MM-DD",
                UiText.COUNTRY_VISIT_TO to "Visitado até · opcional, AAAA-MM-DD",
                UiText.COUNTRY_MARK_VISITED to "Adicionar visita ao histórico",
                UiText.COUNTRY_ADD_ANOTHER to "Adicionar outra visita",
                UiText.COUNTRY_SAVED to "Visita ao país guardada",
                UiText.COUNTRY_SAVE_FAILED to "Não foi possível guardar a visita ao país",
                UiText.COUNTRY_LOAD_FAILED to "Não foi possível carregar o catálogo de países",
                UiText.COUNTRY_PREFERENCES_FAILED to "Não foi possível guardar as definições de país",
                UiText.COUNTRY_ALREADY_VISITED to "Já contado nas definições selecionadas. Última visita: {0}",
                UiText.COUNTRY_CATEGORY_UN_MEMBER to "Estados-membros da ONU",
                UiText.COUNTRY_CATEGORY_UN_MEMBER_DESC to "Os 193 Estados-membros das Nações Unidas.",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER to "Estados observadores da ONU",
                UiText.COUNTRY_CATEGORY_UN_OBSERVER_DESC to "A Santa Sé e o Estado da Palestina, com estatuto de observador não membro.",
                UiText.COUNTRY_CATEGORY_SOVEREIGN to "Estados soberanos",
                UiText.COUNTRY_CATEGORY_SOVEREIGN_DESC to "Estados-membros da ONU e os dois Estados observadores deste catálogo.",
                UiText.COUNTRY_CATEGORY_ISO to "Entidades ISO 3166-1",
                UiText.COUNTRY_CATEGORY_ISO_DESC to "Entidades com código de país ou território ISO 3166-1, incluindo dependências.",
                UiText.COUNTRY_CATEGORY_DEPENDENT to "Territórios dependentes",
                UiText.COUNTRY_CATEGORY_DEPENDENT_DESC to "Territórios ultramarinos, dependentes e associados. Esta categoria sobrepõe-se à ISO 3166-1.",
                UiText.COUNTRY_CATEGORY_DE_FACTO to "Entidades de facto",
                UiText.COUNTRY_CATEGORY_DE_FACTO_DESC to "Entidades com administração própria, mas sem amplo reconhecimento internacional.",
                UiText.COUNTRY_CATEGORY_DISPUTED to "Áreas disputadas",
                UiText.COUNTRY_CATEGORY_DISPUTED_DESC to "Territórios cuja soberania ou estatuto é disputado. Podem pertencer a outros grupos.",
                UiText.COUNTRY_CATEGORY_SPECIAL to "Áreas especiais",
                UiText.COUNTRY_CATEGORY_SPECIAL_DESC to "Áreas geográficas e ilhas especiais que não são Estados soberanos, como a Antártida ou Saba.",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY to "Dependências da Coroa",
                UiText.COUNTRY_CATEGORY_CROWN_DEPENDENCY_DESC to "As dependências da Coroa: Jersey, Guernsey e Ilha de Man.",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE to "Estados associados",
                UiText.COUNTRY_CATEGORY_ASSOCIATED_STATE_DESC to "Estados autónomos em livre associação, como as Ilhas Cook e Niue.",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN to "Regiões administrativas especiais",
                UiText.COUNTRY_CATEGORY_SPECIAL_ADMIN_DESC to "Territórios com estatuto administrativo especial, como Hong Kong e Macau.",
            )
        )

        private val LOCALIZED: Map<String, Map<String, String>> = mapOf(
            "pl" to POLISH,
            "de" to (GERMAN + GERMAN_EXTRA),
            "es" to (SPANISH + SPANISH_EXTRA),
            "fr" to (FRENCH + FRENCH_EXTRA),
            "it" to (ITALIAN + ITALIAN_EXTRA),
            "pt" to (PORTUGUESE + PORTUGUESE_EXTRA)
        )

        private val COUNTRY_EXTRA_TRANSLATIONS: Map<String, Map<String, String>> = mapOf(
            "pl" to mapOf(
                UiText.COUNTRY_SETTINGS to "Konfiguruj liczenie",
                UiText.COUNTRY_SETTINGS_HELP to "Włączaj definicje niezależnie. Statystyki każdej kategorii są tutaj; ekran główny pokazuje tylko łączny wynik.",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE to "Wliczaj wizyty w miastach (np. Dakhla)",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE_DESC to "Po wyłączeniu sama wizyta w mieście nie zalicza Sahary Zachodniej. Trzeba dodać bezpośrednią wizytę terytorium. Przejazd bez zatrzymania nigdy się nie liczy.",
                UiText.COUNTRY_CLOSE to "Zamknij",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT to "Części składowe Zjednoczonego Królestwa",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT_DESC to "Anglia, Szkocja, Walia i Irlandia Północna są widoczne jako osobne pozycje, niezależnie od Zjednoczonego Królestwa.",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED to "ISO Expanded",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED_DESC to "Rozdziela wybrane połączone wpisy ISO na osobne jednostki, np. Bonaire, Sint Eustatius i Sabę."
            ),
            "de" to mapOf(
                UiText.COUNTRY_SETTINGS to "Zählung konfigurieren",
                UiText.COUNTRY_SETTINGS_HELP to "Aktiviere Definitionen unabhängig voneinander. Die Statistiken jeder Kategorie stehen hier; der Hauptbildschirm zeigt nur die Gesamtsumme.",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE to "Stadtbesuche mitzählen (z. B. Dakhla)",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE_DESC to "Wenn deaktiviert, zählt ein Stadtbesuch allein nicht für die Westsahara; stattdessen ist ein direkter Gebietsbesuch nötig. Durchfahrt ohne Halt zählt nie.",
                UiText.COUNTRY_CLOSE to "Schließen",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT to "Landesteile des Vereinigten Königreichs",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT_DESC to "England, Schottland, Wales und Nordirland, getrennt vom Vereinigten Königreich gezählt.",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED to "ISO Expanded",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED_DESC to "Teilt ausgewählte zusammengefasste ISO-Einträge in einzeln besuchbare Einheiten auf, etwa Bonaire, Sint Eustatius und Saba."
            ),
            "es" to mapOf(
                UiText.COUNTRY_SETTINGS to "Configurar el recuento",
                UiText.COUNTRY_SETTINGS_HELP to "Activa las definiciones por separado. Aquí aparecen las estadísticas de cada categoría; la pantalla principal muestra solo el total combinado.",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE to "Contar visitas a ciudades (por ejemplo, Dajla)",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE_DESC to "Si se desactiva, una visita a una ciudad por sí sola no cuenta el Sáhara Occidental; se necesita una visita directa al territorio. Atravesarlo sin parar nunca cuenta.",
                UiText.COUNTRY_CLOSE to "Cerrar",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT to "Partes constitutivas del Reino Unido",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT_DESC to "Inglaterra, Escocia y Gales, junto con Irlanda del Norte, contabilizados por separado del Reino Unido.",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED to "ISO Expanded",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED_DESC to "Divide algunas entradas ISO compuestas en unidades visitables por separado, como Bonaire, Sint Eustatius y Saba."
            ),
            "fr" to mapOf(
                UiText.COUNTRY_SETTINGS to "Configurer le comptage",
                UiText.COUNTRY_SETTINGS_HELP to "Activez les définitions indépendamment. Les statistiques de chaque catégorie sont affichées ici ; l’écran principal ne montre que le total combiné.",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE to "Compter les visites de villes (par exemple Dakhla)",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE_DESC to "Si cette option est désactivée, une visite en ville seule ne compte pas pour le Sahara occidental ; une visite directe du territoire est nécessaire. Le simple passage sans arrêt ne compte jamais.",
                UiText.COUNTRY_CLOSE to "Fermer",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT to "Composantes constitutives du Royaume-Uni",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT_DESC to "L’Angleterre, l’Écosse et le pays de Galles, avec l’Irlande du Nord, suivis séparément du Royaume-Uni.",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED to "ISO Expanded",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED_DESC to "Sépare certaines entrées ISO composites en unités visitables distinctes, comme Bonaire, Saint-Eustache et Saba."
            ),
            "it" to mapOf(
                UiText.COUNTRY_SETTINGS to "Configura il conteggio",
                UiText.COUNTRY_SETTINGS_HELP to "Attiva le definizioni in modo indipendente. Qui trovi le statistiche di ogni categoria; la schermata principale mostra solo il totale combinato.",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE to "Conta le visite alle città (ad esempio Dakhla)",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE_DESC to "Se disattivata, la sola visita a una città non conta per il Sahara Occidentale; serve una visita diretta al territorio. Il semplice attraversamento senza fermarsi non conta mai.",
                UiText.COUNTRY_CLOSE to "Chiudi",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT to "Parti costitutive del Regno Unito",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT_DESC to "Inghilterra, Scozia e Galles, insieme all’Irlanda del Nord, conteggiati separatamente dal Regno Unito.",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED to "ISO Expanded",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED_DESC to "Suddivide alcune voci ISO composite in unità visitabili separatamente, come Bonaire, Sint Eustatius e Saba."
            ),
            "pt" to mapOf(
                UiText.COUNTRY_SETTINGS to "Configurar a contagem",
                UiText.COUNTRY_SETTINGS_HELP to "Ative as definições de forma independente. As estatísticas de cada categoria aparecem aqui; o ecrã principal mostra apenas o total combinado.",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE to "Contar visitas a cidades (por exemplo, Dakhla)",
                UiText.COUNTRY_WESTERN_SAHARA_CITY_RULE_DESC to "Quando desativada, uma visita a uma cidade por si só não conta o Saara Ocidental; é necessária uma visita direta ao território. Atravessar sem parar nunca conta.",
                UiText.COUNTRY_CLOSE to "Fechar",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT to "Partes constituintes do Reino Unido",
                UiText.COUNTRY_CATEGORY_UK_CONSTITUENT_DESC to "Inglaterra, Escócia e País de Gales, com a Irlanda do Norte, contados separadamente do Reino Unido.",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED to "ISO Expanded",
                UiText.COUNTRY_CATEGORY_ISO_EXPANDED_DESC to "Divide algumas entradas ISO compostas em unidades visitáveis separadamente, como Bonaire, Sint Eustatius e Saba."
            )
        )

        private val FLIGHT_STATS_TRANSLATIONS: Map<String, Map<String, String>> = mapOf(
            "pl" to mapOf(
                UiText.FLIGHT_STATS_TITLE to "Statystyki podróży lotniczych",
                UiText.FLIGHT_STATS_CURRENT_YEAR to "Dystans lotniczy {0}",
                UiText.FLIGHT_STATS_ALL_TIME to "Łączny dystans lotniczy",
                UiText.FLIGHT_STATS_KM_VALUE to "{0} km",
                UiText.FLIGHT_STATS_COMPLETED_SUMMARY to "Zrealizowane loty: {0}",
                UiText.FLIGHT_STATS_DIVERTED_NOTE to "W tym {0} lot(y) przekierowane, liczone do faktycznego lotniska docelowego",
                UiText.FLIGHT_STATS_PLANNED_LINE to "Zaplanowane: {0} · {1} km (poza sumą zrealizowanych)",
                UiText.FLIGHT_STATS_UNCONFIRMED_LINE to "Niepotwierdzone z importu: {0} · {1} km (poza sumą do czasu potwierdzenia)",
                UiText.FLIGHT_STATS_CANCELLED_LINE to "Odwołane: {0} (wykluczone z dystansu)",
                UiText.FLIGHT_STATS_EMPTY to "Brak zapisanych lotów. Dodaj lub zaimportuj loty, aby zobaczyć dystans w bieżącym roku i łącznie.",
                UiText.FLIGHT_STATS_LOADING to "Obliczanie statystyk lotów…",
                UiText.FLIGHT_STATS_ERROR to "Nie udało się wczytać statystyk lotów. To nie oznacza zerowej historii podróży.",
                UiText.FLIGHT_STATS_REFRESH_ERROR to "Nie udało się odświeżyć statystyk lotów. Pokazujemy ostatnio wczytane wartości.",
                UiText.FLIGHT_STATS_RETRY to "Spróbuj ponownie",
                UiText.FLIGHT_STATS_PARTIAL_NOTE to "Częściowe oszacowanie: brak współrzędnych lotnisk dla {0} odcinka/odcinków.",
                UiText.FLIGHT_STATS_METHODOLOGY_TOGGLE to "Metodyka obliczania dystansu",
                UiText.FLIGHT_STATS_METHODOLOGY_DETAIL to "Szacunkowa odległość po ortodromie między lotniskami (Haversine, R = 6371,0 km), a nie rzeczywisty dystans GPS. Rok {0} opiera się na czasie odlotu w strefie {1}."
            ),
            "de" to mapOf(
                UiText.FLIGHT_STATS_TITLE to "Flugstatistiken",
                UiText.FLIGHT_STATS_CURRENT_YEAR to "Flugdistanz {0}",
                UiText.FLIGHT_STATS_ALL_TIME to "Gesamte Flugdistanz",
                UiText.FLIGHT_STATS_KM_VALUE to "{0} km",
                UiText.FLIGHT_STATS_COMPLETED_SUMMARY to "Abgeschlossene Flüge: {0}",
                UiText.FLIGHT_STATS_DIVERTED_NOTE to "Enthält {0} umgeleitete(n) Flug/Flüge zum tatsächlichen Ziel",
                UiText.FLIGHT_STATS_PLANNED_LINE to "Geplant: {0} · {1} km (nicht in geflogener Summe)",
                UiText.FLIGHT_STATS_UNCONFIRMED_LINE to "Unbestätigte Importe: {0} · {1} km (bis zur Bestätigung ausgeschlossen)",
                UiText.FLIGHT_STATS_CANCELLED_LINE to "Storniert: {0} (aus der Distanz ausgeschlossen)",
                UiText.FLIGHT_STATS_EMPTY to "Noch keine Flüge erfasst. Füge Flüge hinzu oder importiere sie, um deine Jahres- und Gesamtdistanz zu sehen.",
                UiText.FLIGHT_STATS_LOADING to "Flugstatistiken werden berechnet…",
                UiText.FLIGHT_STATS_ERROR to "Flugstatistiken konnten nicht geladen werden. Deine Reisehistorie ist nicht null.",
                UiText.FLIGHT_STATS_REFRESH_ERROR to "Flugstatistiken konnten nicht aktualisiert werden. Letzte geladene Werte werden angezeigt.",
                UiText.FLIGHT_STATS_RETRY to "Erneut versuchen",
                UiText.FLIGHT_STATS_PARTIAL_NOTE to "Teilschätzung: Für {0} Flugsegment(e) fehlen kanonische Flughafenkoordinaten.",
                UiText.FLIGHT_STATS_METHODOLOGY_TOGGLE to "Distanzmethodik",
                UiText.FLIGHT_STATS_METHODOLOGY_DETAIL to "Großkreisschätzung von Flughafen zu Flughafen (Haversine, R = 6.371,0 km), keine tatsächliche GPS-Flugstrecke. Das Kalenderjahr {0} nutzt die Abflugzeit in {1}."
            ),
            "es" to mapOf(
                UiText.FLIGHT_STATS_TITLE to "Estadísticas de vuelos",
                UiText.FLIGHT_STATS_CURRENT_YEAR to "Distancia aérea {0}",
                UiText.FLIGHT_STATS_ALL_TIME to "Distancia aérea total",
                UiText.FLIGHT_STATS_KM_VALUE to "{0} km",
                UiText.FLIGHT_STATS_COMPLETED_SUMMARY to "Vuelos completados: {0}",
                UiText.FLIGHT_STATS_DIVERTED_NOTE to "Incluye {0} vuelo(s) desviado(s) medido(s) hasta el destino real",
                UiText.FLIGHT_STATS_PLANNED_LINE to "Planificados: {0} · {1} km (excluidos del total volado)",
                UiText.FLIGHT_STATS_UNCONFIRMED_LINE to "Importaciones sin confirmar: {0} · {1} km (excluidas hasta confirmar)",
                UiText.FLIGHT_STATS_CANCELLED_LINE to "Cancelados: {0} (excluidos de la distancia)",
                UiText.FLIGHT_STATS_EMPTY to "Aún no hay vuelos registrados. Añade o importa vuelos para ver tu distancia aérea anual y total.",
                UiText.FLIGHT_STATS_LOADING to "Calculando estadísticas de vuelos…",
                UiText.FLIGHT_STATS_ERROR to "No se pudieron cargar las estadísticas de vuelos. Tu historial real no es cero.",
                UiText.FLIGHT_STATS_REFRESH_ERROR to "No se pudieron actualizar las estadísticas de vuelos. Se muestran los últimos datos cargados.",
                UiText.FLIGHT_STATS_RETRY to "Reintentar",
                UiText.FLIGHT_STATS_PARTIAL_NOTE to "Estimación parcial: faltan coordenadas canónicas de aeropuerto en {0} segmento(s).",
                UiText.FLIGHT_STATS_METHODOLOGY_TOGGLE to "Metodología de distancia",
                UiText.FLIGHT_STATS_METHODOLOGY_DETAIL to "Estimación ortodrómica entre aeropuertos (Haversine, R = 6.371,0 km), no distancia GPS real volada. El año {0} usa la hora efectiva de salida en {1}."
            ),
            "fr" to mapOf(
                UiText.FLIGHT_STATS_TITLE to "Statistiques aériennes",
                UiText.FLIGHT_STATS_CURRENT_YEAR to "Distance aérienne {0}",
                UiText.FLIGHT_STATS_ALL_TIME to "Distance aérienne totale",
                UiText.FLIGHT_STATS_KM_VALUE to "{0} km",
                UiText.FLIGHT_STATS_COMPLETED_SUMMARY to "Vols effectués : {0}",
                UiText.FLIGHT_STATS_DIVERTED_NOTE to "Inclut {0} vol(s) dérouté(s) mesuré(s) jusqu'à la destination réelle",
                UiText.FLIGHT_STATS_PLANNED_LINE to "Planifiés : {0} · {1} km (exclus du total effectué)",
                UiText.FLIGHT_STATS_UNCONFIRMED_LINE to "Imports non confirmés : {0} · {1} km (exclus avant confirmation)",
                UiText.FLIGHT_STATS_CANCELLED_LINE to "Annulés : {0} (exclus de la distance)",
                UiText.FLIGHT_STATS_EMPTY to "Aucun vol enregistré pour le moment. Ajoutez ou importez des vols pour voir votre distance annuelle et totale.",
                UiText.FLIGHT_STATS_LOADING to "Calcul des statistiques aériennes…",
                UiText.FLIGHT_STATS_ERROR to "Impossible de charger les statistiques aériennes. Votre historique n'est pas nul.",
                UiText.FLIGHT_STATS_REFRESH_ERROR to "Impossible d'actualiser les statistiques aériennes. Affichage des dernières valeurs chargées.",
                UiText.FLIGHT_STATS_RETRY to "Réessayer",
                UiText.FLIGHT_STATS_PARTIAL_NOTE to "Estimation partielle : coordonnées d'aéroport manquantes pour {0} segment(s).",
                UiText.FLIGHT_STATS_METHODOLOGY_TOGGLE to "Méthode de calcul",
                UiText.FLIGHT_STATS_METHODOLOGY_DETAIL to "Estimation orthodromique d'aéroport à aéroport (Haversine, R = 6 371,0 km), et non distance GPS réelle parcourue. L'année {0} utilise l'heure effective de départ en {1}."
            ),
            "it" to mapOf(
                UiText.FLIGHT_STATS_TITLE to "Statistiche di volo",
                UiText.FLIGHT_STATS_CURRENT_YEAR to "Distanza aerea {0}",
                UiText.FLIGHT_STATS_ALL_TIME to "Distanza aerea totale",
                UiText.FLIGHT_STATS_KM_VALUE to "{0} km",
                UiText.FLIGHT_STATS_COMPLETED_SUMMARY to "Voli completati: {0}",
                UiText.FLIGHT_STATS_DIVERTED_NOTE to "Include {0} volo/i dirottato/i misurato/i fino alla destinazione effettiva",
                UiText.FLIGHT_STATS_PLANNED_LINE to "Pianificati: {0} · {1} km (esclusi dal totale volato)",
                UiText.FLIGHT_STATS_UNCONFIRMED_LINE to "Importazioni non confermate: {0} · {1} km (escluse fino alla conferma)",
                UiText.FLIGHT_STATS_CANCELLED_LINE to "Cancellati: {0} (esclusi dalla distanza)",
                UiText.FLIGHT_STATS_EMPTY to "Nessun volo registrato. Aggiungi o importa voli per vedere la distanza aerea annuale e totale.",
                UiText.FLIGHT_STATS_LOADING to "Calcolo delle statistiche di volo…",
                UiText.FLIGHT_STATS_ERROR to "Impossibile caricare le statistiche di volo. La tua cronologia non è zero.",
                UiText.FLIGHT_STATS_REFRESH_ERROR to "Impossibile aggiornare le statistiche di volo. Visualizzazione degli ultimi valori caricati.",
                UiText.FLIGHT_STATS_RETRY to "Riprova",
                UiText.FLIGHT_STATS_PARTIAL_NOTE to "Stima parziale: mancano le coordinate canoniche dell'aeroporto per {0} tratta/e.",
                UiText.FLIGHT_STATS_METHODOLOGY_TOGGLE to "Metodologia di calcolo",
                UiText.FLIGHT_STATS_METHODOLOGY_DETAIL to "Stima ortodromica tra aeroporti (Haversine, R = 6.371,0 km), non distanza GPS effettivamente percorsa. L'anno {0} usa l'orario effettivo di partenza in {1}."
            ),
            "pt" to mapOf(
                UiText.FLIGHT_STATS_TITLE to "Estatísticas aéreas",
                UiText.FLIGHT_STATS_CURRENT_YEAR to "Distância aérea em {0}",
                UiText.FLIGHT_STATS_ALL_TIME to "Distância aérea total",
                UiText.FLIGHT_STATS_KM_VALUE to "{0} km",
                UiText.FLIGHT_STATS_COMPLETED_SUMMARY to "Voos concluídos: {0}",
                UiText.FLIGHT_STATS_DIVERTED_NOTE to "Inclui {0} voo(s) desviado(s) medido(s) até o destino real",
                UiText.FLIGHT_STATS_PLANNED_LINE to "Planejados: {0} · {1} km (excluídos do total voado)",
                UiText.FLIGHT_STATS_UNCONFIRMED_LINE to "Importações não confirmadas: {0} · {1} km (excluídas até confirmação)",
                UiText.FLIGHT_STATS_CANCELLED_LINE to "Cancelados: {0} (excluídos da distância)",
                UiText.FLIGHT_STATS_EMPTY to "Nenhum voo registrado ainda. Adicione ou importe voos para ver sua distância aérea anual e total.",
                UiText.FLIGHT_STATS_LOADING to "Calculando estatísticas aéreas…",
                UiText.FLIGHT_STATS_ERROR to "Não foi possível carregar as estatísticas aéreas. Seu histórico real não é zero.",
                UiText.FLIGHT_STATS_REFRESH_ERROR to "Não foi possível atualizar as estatísticas aéreas. Mostrando os últimos valores carregados.",
                UiText.FLIGHT_STATS_RETRY to "Tentar novamente",
                UiText.FLIGHT_STATS_PARTIAL_NOTE to "Estimativa parcial: faltam coordenadas canônicas de aeroporto para {0} trecho(s).",
                UiText.FLIGHT_STATS_METHODOLOGY_TOGGLE to "Metodologia de distância",
                UiText.FLIGHT_STATS_METHODOLOGY_DETAIL to "Estimativa ortodrômica entre aeroportos (Haversine, R = 6.371,0 km), não distância GPS real voada. O ano {0} usa o horário efetivo de partida em {1}."
            )
        )

        private val FLIGHT_TIMELINE_TRANSLATIONS: Map<String, Map<String, String>> = mapOf(
            "pl" to mapOf(
                UiText.FLIGHT_TIMELINE_TITLE to "Oś czasu historii lotów",
                UiText.FLIGHT_TIMELINE_SUBTITLE to "Chronologiczne odcinki lotów pogrupowane według lokalnej daty wylotu",
                UiText.FLIGHT_TIMELINE_FILTER_YEAR to "Rok",
                UiText.FLIGHT_TIMELINE_FILTER_AIRLINE to "Linia",
                UiText.FLIGHT_TIMELINE_FILTER_AIRPORT to "Lotnisko",
                UiText.FLIGHT_TIMELINE_FILTER_STATUS to "Status",
                UiText.FLIGHT_TIMELINE_FILTER_ALL to "Wszystkie",
                UiText.FLIGHT_TIMELINE_CLEAR_FILTERS to "Wyczyść filtry",
                UiText.FLIGHT_TIMELINE_EMPTY to "Brak lotów w historii.",
                UiText.FLIGHT_TIMELINE_EMPTY_FILTERED to "Brak lotów pasujących do wybranych filtrów.",
                UiText.FLIGHT_TIMELINE_LOAD_MORE to "Wczytaj więcej lotów",
                UiText.FLIGHT_TIMELINE_COUNT_SUMMARY to "Wyświetlono {0} z {1} lotów",
                UiText.FLIGHT_TIMELINE_PROVENANCE_SCHEDULE to "Źródło rozkładu: {0}",
                UiText.FLIGHT_TIMELINE_PROVENANCE_ACTUAL to "Dane faktyczne: {0}",
                UiText.FLIGHT_TIMELINE_DIVERTED_TO to "Przekierowano do {0}",
                UiText.FLIGHT_TIMELINE_ACTUAL_LABEL to "Faktycznie",
                UiText.FLIGHT_TIMELINE_SCHEDULED_LABEL to "Planowo",
                UiText.FLIGHT_TIMELINE_ERROR to "Nie udało się wczytać osi czasu lotów."
            ),
            "de" to mapOf(
                UiText.FLIGHT_TIMELINE_TITLE to "Flugchronik",
                UiText.FLIGHT_TIMELINE_SUBTITLE to "Chronologische Flugsegmente gruppiert nach lokalem Abflugdatum",
                UiText.FLIGHT_TIMELINE_FILTER_YEAR to "Jahr",
                UiText.FLIGHT_TIMELINE_FILTER_AIRLINE to "Airline",
                UiText.FLIGHT_TIMELINE_FILTER_AIRPORT to "Flughafen",
                UiText.FLIGHT_TIMELINE_FILTER_STATUS to "Status",
                UiText.FLIGHT_TIMELINE_FILTER_ALL to "Alle",
                UiText.FLIGHT_TIMELINE_CLEAR_FILTERS to "Filter zurücksetzen",
                UiText.FLIGHT_TIMELINE_EMPTY to "Noch keine Flüge in deinem Verlauf.",
                UiText.FLIGHT_TIMELINE_EMPTY_FILTERED to "Keine Flüge entsprechen den ausgewählten Filtern.",
                UiText.FLIGHT_TIMELINE_LOAD_MORE to "Weitere Flüge laden",
                UiText.FLIGHT_TIMELINE_COUNT_SUMMARY to "{0} von {1} Flug/Flügen angezeigt",
                UiText.FLIGHT_TIMELINE_PROVENANCE_SCHEDULE to "Flugplanquelle: {0}",
                UiText.FLIGHT_TIMELINE_PROVENANCE_ACTUAL to "Tatsächlich: {0}",
                UiText.FLIGHT_TIMELINE_DIVERTED_TO to "Umgeleitet nach {0}",
                UiText.FLIGHT_TIMELINE_ACTUAL_LABEL to "Tatsächlich",
                UiText.FLIGHT_TIMELINE_SCHEDULED_LABEL to "Geplant",
                UiText.FLIGHT_TIMELINE_ERROR to "Flugchronik konnte nicht geladen werden."
            ),
            "es" to mapOf(
                UiText.FLIGHT_TIMELINE_TITLE to "Cronología de vuelos",
                UiText.FLIGHT_TIMELINE_SUBTITLE to "Segmentos cronológicos agrupados por fecha local de salida",
                UiText.FLIGHT_TIMELINE_FILTER_YEAR to "Año",
                UiText.FLIGHT_TIMELINE_FILTER_AIRLINE to "Aerolínea",
                UiText.FLIGHT_TIMELINE_FILTER_AIRPORT to "Aeropuerto",
                UiText.FLIGHT_TIMELINE_FILTER_STATUS to "Estado",
                UiText.FLIGHT_TIMELINE_FILTER_ALL to "Todos",
                UiText.FLIGHT_TIMELINE_CLEAR_FILTERS to "Limpiar filtros",
                UiText.FLIGHT_TIMELINE_EMPTY to "Aún no hay vuelos en tu historial.",
                UiText.FLIGHT_TIMELINE_EMPTY_FILTERED to "Ningún vuelo coincide con los filtros seleccionados.",
                UiText.FLIGHT_TIMELINE_LOAD_MORE to "Cargar más vuelos",
                UiText.FLIGHT_TIMELINE_COUNT_SUMMARY to "Mostrando {0} de {1} vuelo(s)",
                UiText.FLIGHT_TIMELINE_PROVENANCE_SCHEDULE to "Fuente del horario: {0}",
                UiText.FLIGHT_TIMELINE_PROVENANCE_ACTUAL to "Datos reales: {0}",
                UiText.FLIGHT_TIMELINE_DIVERTED_TO to "Desviado a {0}",
                UiText.FLIGHT_TIMELINE_ACTUAL_LABEL to "Real",
                UiText.FLIGHT_TIMELINE_SCHEDULED_LABEL to "Programado",
                UiText.FLIGHT_TIMELINE_ERROR to "No se pudo cargar la cronología de vuelos."
            ),
            "fr" to mapOf(
                UiText.FLIGHT_TIMELINE_TITLE to "Chronologie des vols",
                UiText.FLIGHT_TIMELINE_SUBTITLE to "Segments chronologiques regroupés par date locale de départ",
                UiText.FLIGHT_TIMELINE_FILTER_YEAR to "Année",
                UiText.FLIGHT_TIMELINE_FILTER_AIRLINE to "Compagnie",
                UiText.FLIGHT_TIMELINE_FILTER_AIRPORT to "Aéroport",
                UiText.FLIGHT_TIMELINE_FILTER_STATUS to "Statut",
                UiText.FLIGHT_TIMELINE_FILTER_ALL to "Tous",
                UiText.FLIGHT_TIMELINE_CLEAR_FILTERS to "Effacer les filtres",
                UiText.FLIGHT_TIMELINE_EMPTY to "Aucun vol dans votre historique pour le moment.",
                UiText.FLIGHT_TIMELINE_EMPTY_FILTERED to "Aucun vol ne correspond aux filtres sélectionnés.",
                UiText.FLIGHT_TIMELINE_LOAD_MORE to "Charger plus de vols",
                UiText.FLIGHT_TIMELINE_COUNT_SUMMARY to "Affichage de {0} sur {1} vol(s)",
                UiText.FLIGHT_TIMELINE_PROVENANCE_SCHEDULE to "Source horaire : {0}",
                UiText.FLIGHT_TIMELINE_PROVENANCE_ACTUAL to "Données réelles : {0}",
                UiText.FLIGHT_TIMELINE_DIVERTED_TO to "Dérouté vers {0}",
                UiText.FLIGHT_TIMELINE_ACTUAL_LABEL to "Réel",
                UiText.FLIGHT_TIMELINE_SCHEDULED_LABEL to "Prévu",
                UiText.FLIGHT_TIMELINE_ERROR to "Impossible de charger la chronologie des vols."
            ),
            "it" to mapOf(
                UiText.FLIGHT_TIMELINE_TITLE to "Cronologia dei voli",
                UiText.FLIGHT_TIMELINE_SUBTITLE to "Tratte cronologiche raggruppate per data locale di partenza",
                UiText.FLIGHT_TIMELINE_FILTER_YEAR to "Anno",
                UiText.FLIGHT_TIMELINE_FILTER_AIRLINE to "Compagnia",
                UiText.FLIGHT_TIMELINE_FILTER_AIRPORT to "Aeroporto",
                UiText.FLIGHT_TIMELINE_FILTER_STATUS to "Stato",
                UiText.FLIGHT_TIMELINE_FILTER_ALL to "Tutti",
                UiText.FLIGHT_TIMELINE_CLEAR_FILTERS to "Cancella filtri",
                UiText.FLIGHT_TIMELINE_EMPTY to "Nessun volo nella tua cronologia.",
                UiText.FLIGHT_TIMELINE_EMPTY_FILTERED to "Nessun volo corrisponde ai filtri selezionati.",
                UiText.FLIGHT_TIMELINE_LOAD_MORE to "Carica altri voli",
                UiText.FLIGHT_TIMELINE_COUNT_SUMMARY to "Visualizzati {0} di {1} volo/i",
                UiText.FLIGHT_TIMELINE_PROVENANCE_SCHEDULE to "Fonte orario: {0}",
                UiText.FLIGHT_TIMELINE_PROVENANCE_ACTUAL to "Dati effettivi: {0}",
                UiText.FLIGHT_TIMELINE_DIVERTED_TO to "Dirottato a {0}",
                UiText.FLIGHT_TIMELINE_ACTUAL_LABEL to "Effettivo",
                UiText.FLIGHT_TIMELINE_SCHEDULED_LABEL to "Programmato",
                UiText.FLIGHT_TIMELINE_ERROR to "Impossibile caricare la cronologia dei voli."
            ),
            "pt" to mapOf(
                UiText.FLIGHT_TIMELINE_TITLE to "Linha do tempo de voos",
                UiText.FLIGHT_TIMELINE_SUBTITLE to "Trechos cronológicos agrupados pela data local de partida",
                UiText.FLIGHT_TIMELINE_FILTER_YEAR to "Ano",
                UiText.FLIGHT_TIMELINE_FILTER_AIRLINE to "Companhia",
                UiText.FLIGHT_TIMELINE_FILTER_AIRPORT to "Aeroporto",
                UiText.FLIGHT_TIMELINE_FILTER_STATUS to "Status",
                UiText.FLIGHT_TIMELINE_FILTER_ALL to "Todos",
                UiText.FLIGHT_TIMELINE_CLEAR_FILTERS to "Limpar filtros",
                UiText.FLIGHT_TIMELINE_EMPTY to "Nenhum voo no seu histórico ainda.",
                UiText.FLIGHT_TIMELINE_EMPTY_FILTERED to "Nenhum voo corresponde aos filtros selecionados.",
                UiText.FLIGHT_TIMELINE_LOAD_MORE to "Carregar mais voos",
                UiText.FLIGHT_TIMELINE_COUNT_SUMMARY to "Mostrando {0} de {1} voo(s)",
                UiText.FLIGHT_TIMELINE_PROVENANCE_SCHEDULE to "Fonte do horário: {0}",
                UiText.FLIGHT_TIMELINE_PROVENANCE_ACTUAL to "Dados reais: {0}",
                UiText.FLIGHT_TIMELINE_DIVERTED_TO to "Desviado para {0}",
                UiText.FLIGHT_TIMELINE_ACTUAL_LABEL to "Real",
                UiText.FLIGHT_TIMELINE_SCHEDULED_LABEL to "Previsto",
                UiText.FLIGHT_TIMELINE_ERROR to "Não foi possível carregar a linha do tempo de voos."
            )
        )

        private val AIRPORT_TRANSLATIONS: Map<String, Map<String, String>> = mapOf(
            "pl" to mapOf(
                UiText.AIRPORT_INTELLIGENCE to "Informacje o lotnisku",
                UiText.AIRPORT_INTELLIGENCE_INTRO to "Wyszukaj lotnisko na świecie po nazwie, mieście, kodzie IATA, ICAO lub identyfikatorze OurAirports.",
                UiText.AIRPORT_QUERY to "Szukaj lotnisk",
                UiText.AIRPORT_PROFILE to "Profil lotniska",
                UiText.AIRPORT_MAP to "Mapa",
                UiText.AIRPORT_WEBSITE to "Oficjalna strona",
                UiText.AIRPORT_WIKIPEDIA to "Wikipedia",
                UiText.AIRPORT_BACK to "Zmień lotnisko",
                UiText.AIRPORT_LOADING to "Wczytywanie informacji o lotnisku…",
                UiText.AIRPORT_LOAD_FAILED to "Nie udało się pobrać informacji o lotnisku.",
                UiText.AIRPORT_WEATHER to "Pogoda lotnicza",
                UiText.AIRPORT_WEATHER_UNAVAILABLE to "Brak aktualnego raportu METAR lub prognozy TAF dla tego lotniska.",
                UiText.AIRPORT_WIND to "Wiatr",
                UiText.AIRPORT_VISIBILITY to "Widzialność",
                UiText.AIRPORT_OBSERVED to "Obserwacja",
                UiText.AIRPORT_DELAY_INDEX to "Wskaźnik opóźnień",
                UiText.AIRPORT_DELAY_LOW to "Niski poziom zakłóceń",
                UiText.AIRPORT_DELAY_MODERATE to "Umiarkowany poziom zakłóceń",
                UiText.AIRPORT_DELAY_HIGH to "Wysoki poziom zakłóceń",
                UiText.AIRPORT_DELAY_UNAVAILABLE to "Za mało danych operacyjnych, aby obliczyć wskaźnik opóźnień.",
                UiText.AIRPORT_DELAY_SUMMARY to "{0}% zakłóconych · {1} z {2} lotów",
                UiText.AIRPORT_AVERAGE_DELAY to "Średnie zgłoszone opóźnienie: {0} min",
                UiText.AIRPORT_FLIGHT_BOARD to "Tablica lotów",
                UiText.AIRPORT_DEPARTURES to "Odloty",
                UiText.AIRPORT_ARRIVALS to "Przyloty",
                UiText.AIRPORT_BOARD_UNAVAILABLE to "Tablica lotów jest niedostępna. Włącz opcjonalnego dostawcę AeroDataBox, aby ją udostępnić.",
                UiText.AIRPORT_BOARD_EMPTY to "Brak lotów w zwróconym przedziale czasu.",
                UiText.AIRPORT_SOURCE_NOTE to "Źródło: {0} · aktualizacja {1}",
                UiText.AIRPORT_TERMINAL to "Terminal",
                UiText.AIRPORT_GATE to "Brama",
                UiText.AIRPORT_UNKNOWN to "Nieznane",
                UiText.AIRPORT_STATUS_ACTIVE to "Czynne",
                UiText.AIRPORT_STATUS_CLOSED to "Zamknięte",
                UiText.AIRPORT_STATUS_HISTORICAL to "Historyczne"
            ),
            "de" to mapOf(
                UiText.AIRPORT_INTELLIGENCE to "Flughafeninformationen",
                UiText.AIRPORT_INTELLIGENCE_INTRO to "Suche weltweit nach Flughafenname, Stadt sowie IATA-, ICAO- oder OurAirports-Kennung.",
                UiText.AIRPORT_QUERY to "Flughäfen suchen",
                UiText.AIRPORT_PROFILE to "Flughafenprofil",
                UiText.AIRPORT_MAP to "Karte",
                UiText.AIRPORT_WEBSITE to "Offizielle Website",
                UiText.AIRPORT_WIKIPEDIA to "Wikipedia",
                UiText.AIRPORT_BACK to "Flughafen ändern",
                UiText.AIRPORT_LOADING to "Flughafeninformationen werden geladen…",
                UiText.AIRPORT_LOAD_FAILED to "Flughafeninformationen konnten nicht geladen werden.",
                UiText.AIRPORT_WEATHER to "Flugwetter",
                UiText.AIRPORT_WEATHER_UNAVAILABLE to "Für diesen Flughafen ist kein aktueller METAR- oder TAF-Bericht verfügbar.",
                UiText.AIRPORT_WIND to "Wind",
                UiText.AIRPORT_VISIBILITY to "Sichtweite",
                UiText.AIRPORT_OBSERVED to "Beobachtet",
                UiText.AIRPORT_DELAY_INDEX to "Verspätungsindex",
                UiText.AIRPORT_DELAY_LOW to "Geringe Störungen",
                UiText.AIRPORT_DELAY_MODERATE to "Mittlere Störungen",
                UiText.AIRPORT_DELAY_HIGH to "Starke Störungen",
                UiText.AIRPORT_DELAY_UNAVAILABLE to "Nicht genügend Betriebsdaten für einen Verspätungsindex.",
                UiText.AIRPORT_DELAY_SUMMARY to "{0}% gestört · {1} von {2} Flügen",
                UiText.AIRPORT_AVERAGE_DELAY to "Durchschnittliche gemeldete Verspätung: {0} Min.",
                UiText.AIRPORT_FLIGHT_BOARD to "Flugtafel",
                UiText.AIRPORT_DEPARTURES to "Abflüge",
                UiText.AIRPORT_ARRIVALS to "Ankünfte",
                UiText.AIRPORT_BOARD_UNAVAILABLE to "Flugtafel nicht verfügbar. Aktiviere den optionalen AeroDataBox-Anbieter.",
                UiText.AIRPORT_BOARD_EMPTY to "Keine Flüge in diesem Zeitfenster gefunden.",
                UiText.AIRPORT_SOURCE_NOTE to "Quelle: {0} · aktualisiert {1}",
                UiText.AIRPORT_TERMINAL to "Terminal",
                UiText.AIRPORT_GATE to "Gate",
                UiText.AIRPORT_UNKNOWN to "Unbekannt",
                UiText.AIRPORT_STATUS_ACTIVE to "Aktiv",
                UiText.AIRPORT_STATUS_CLOSED to "Geschlossen",
                UiText.AIRPORT_STATUS_HISTORICAL to "Historisch"
            ),
            "es" to mapOf(
                UiText.AIRPORT_INTELLIGENCE to "Información del aeropuerto",
                UiText.AIRPORT_INTELLIGENCE_INTRO to "Busca aeropuertos de todo el mundo por nombre, ciudad o código IATA, ICAO y OurAirports.",
                UiText.AIRPORT_QUERY to "Buscar aeropuertos",
                UiText.AIRPORT_PROFILE to "Perfil del aeropuerto",
                UiText.AIRPORT_MAP to "Mapa",
                UiText.AIRPORT_WEBSITE to "Sitio web oficial",
                UiText.AIRPORT_WIKIPEDIA to "Wikipedia",
                UiText.AIRPORT_BACK to "Cambiar aeropuerto",
                UiText.AIRPORT_LOADING to "Cargando información del aeropuerto…",
                UiText.AIRPORT_LOAD_FAILED to "No se pudo cargar la información del aeropuerto.",
                UiText.AIRPORT_WEATHER to "Meteorología aeronáutica",
                UiText.AIRPORT_WEATHER_UNAVAILABLE to "No hay un informe METAR o TAF reciente para este aeropuerto.",
                UiText.AIRPORT_WIND to "Viento",
                UiText.AIRPORT_VISIBILITY to "Visibilidad",
                UiText.AIRPORT_OBSERVED to "Observado",
                UiText.AIRPORT_DELAY_INDEX to "Índice de retrasos",
                UiText.AIRPORT_DELAY_LOW to "Pocas incidencias",
                UiText.AIRPORT_DELAY_MODERATE to "Incidencias moderadas",
                UiText.AIRPORT_DELAY_HIGH to "Muchas incidencias",
                UiText.AIRPORT_DELAY_UNAVAILABLE to "No hay suficientes datos operativos para calcular el índice.",
                UiText.AIRPORT_DELAY_SUMMARY to "{0}% con incidencias · {1} de {2} vuelos",
                UiText.AIRPORT_AVERAGE_DELAY to "Retraso medio comunicado: {0} min",
                UiText.AIRPORT_FLIGHT_BOARD to "Panel de vuelos",
                UiText.AIRPORT_DEPARTURES to "Salidas",
                UiText.AIRPORT_ARRIVALS to "Llegadas",
                UiText.AIRPORT_BOARD_UNAVAILABLE to "El panel de vuelos no está disponible. Configura el proveedor opcional AeroDataBox.",
                UiText.AIRPORT_BOARD_EMPTY to "No hay vuelos para este intervalo.",
                UiText.AIRPORT_SOURCE_NOTE to "Fuente: {0} · actualizado {1}",
                UiText.AIRPORT_TERMINAL to "Terminal",
                UiText.AIRPORT_GATE to "Puerta",
                UiText.AIRPORT_UNKNOWN to "Desconocido",
                UiText.AIRPORT_STATUS_ACTIVE to "Activo",
                UiText.AIRPORT_STATUS_CLOSED to "Cerrado",
                UiText.AIRPORT_STATUS_HISTORICAL to "Histórico"
            ),
            "fr" to mapOf(
                UiText.AIRPORT_INTELLIGENCE to "Informations sur l’aéroport",
                UiText.AIRPORT_INTELLIGENCE_INTRO to "Recherchez des aéroports partout dans le monde par nom, ville ou code IATA, OACI et OurAirports.",
                UiText.AIRPORT_QUERY to "Rechercher des aéroports",
                UiText.AIRPORT_PROFILE to "Profil de l’aéroport",
                UiText.AIRPORT_MAP to "Carte",
                UiText.AIRPORT_WEBSITE to "Site officiel",
                UiText.AIRPORT_WIKIPEDIA to "Wikipédia",
                UiText.AIRPORT_BACK to "Changer d’aéroport",
                UiText.AIRPORT_LOADING to "Chargement des informations de l’aéroport…",
                UiText.AIRPORT_LOAD_FAILED to "Impossible de charger les informations de l’aéroport.",
                UiText.AIRPORT_WEATHER to "Météo aéronautique",
                UiText.AIRPORT_WEATHER_UNAVAILABLE to "Aucun rapport METAR ou TAF récent n’est disponible pour cet aéroport.",
                UiText.AIRPORT_WIND to "Vent",
                UiText.AIRPORT_VISIBILITY to "Visibilité",
                UiText.AIRPORT_OBSERVED to "Observé",
                UiText.AIRPORT_DELAY_INDEX to "Indice de retard",
                UiText.AIRPORT_DELAY_LOW to "Perturbations faibles",
                UiText.AIRPORT_DELAY_MODERATE to "Perturbations modérées",
                UiText.AIRPORT_DELAY_HIGH to "Perturbations importantes",
                UiText.AIRPORT_DELAY_UNAVAILABLE to "Données opérationnelles insuffisantes pour calculer l’indice.",
                UiText.AIRPORT_DELAY_SUMMARY to "{0}% perturbés · {1} sur {2} vols",
                UiText.AIRPORT_AVERAGE_DELAY to "Retard moyen signalé : {0} min",
                UiText.AIRPORT_FLIGHT_BOARD to "Tableau des vols",
                UiText.AIRPORT_DEPARTURES to "Départs",
                UiText.AIRPORT_ARRIVALS to "Arrivées",
                UiText.AIRPORT_BOARD_UNAVAILABLE to "Le tableau des vols est indisponible. Configurez le fournisseur AeroDataBox facultatif.",
                UiText.AIRPORT_BOARD_EMPTY to "Aucun vol renvoyé pour cette période.",
                UiText.AIRPORT_SOURCE_NOTE to "Source : {0} · actualisé {1}",
                UiText.AIRPORT_TERMINAL to "Terminal",
                UiText.AIRPORT_GATE to "Porte",
                UiText.AIRPORT_UNKNOWN to "Inconnu",
                UiText.AIRPORT_STATUS_ACTIVE to "Actif",
                UiText.AIRPORT_STATUS_CLOSED to "Fermé",
                UiText.AIRPORT_STATUS_HISTORICAL to "Historique"
            ),
            "it" to mapOf(
                UiText.AIRPORT_INTELLIGENCE to "Informazioni sull’aeroporto",
                UiText.AIRPORT_INTELLIGENCE_INTRO to "Cerca aeroporti in tutto il mondo per nome, città, codice IATA, ICAO o identificativo OurAirports.",
                UiText.AIRPORT_QUERY to "Cerca aeroporti",
                UiText.AIRPORT_PROFILE to "Profilo aeroporto",
                UiText.AIRPORT_MAP to "Mappa",
                UiText.AIRPORT_WEBSITE to "Sito ufficiale",
                UiText.AIRPORT_WIKIPEDIA to "Wikipedia",
                UiText.AIRPORT_BACK to "Cambia aeroporto",
                UiText.AIRPORT_LOADING to "Caricamento delle informazioni sull’aeroporto…",
                UiText.AIRPORT_LOAD_FAILED to "Impossibile caricare le informazioni sull’aeroporto.",
                UiText.AIRPORT_WEATHER to "Meteo aeronautico",
                UiText.AIRPORT_WEATHER_UNAVAILABLE to "Nessun rapporto METAR o TAF recente è disponibile per questo aeroporto.",
                UiText.AIRPORT_WIND to "Vento",
                UiText.AIRPORT_VISIBILITY to "Visibilità",
                UiText.AIRPORT_OBSERVED to "Osservato",
                UiText.AIRPORT_DELAY_INDEX to "Indice dei ritardi",
                UiText.AIRPORT_DELAY_LOW to "Disagi limitati",
                UiText.AIRPORT_DELAY_MODERATE to "Disagi moderati",
                UiText.AIRPORT_DELAY_HIGH to "Disagi elevati",
                UiText.AIRPORT_DELAY_UNAVAILABLE to "Dati operativi insufficienti per calcolare l’indice.",
                UiText.AIRPORT_DELAY_SUMMARY to "{0}% con disagi · {1} su {2} voli",
                UiText.AIRPORT_AVERAGE_DELAY to "Ritardo medio segnalato: {0} min",
                UiText.AIRPORT_FLIGHT_BOARD to "Tabellone voli",
                UiText.AIRPORT_DEPARTURES to "Partenze",
                UiText.AIRPORT_ARRIVALS to "Arrivi",
                UiText.AIRPORT_BOARD_UNAVAILABLE to "Tabellone voli non disponibile. Configura il provider AeroDataBox opzionale.",
                UiText.AIRPORT_BOARD_EMPTY to "Nessun volo trovato in questo intervallo.",
                UiText.AIRPORT_SOURCE_NOTE to "Fonte: {0} · aggiornato {1}",
                UiText.AIRPORT_TERMINAL to "Terminal",
                UiText.AIRPORT_GATE to "Gate",
                UiText.AIRPORT_UNKNOWN to "Sconosciuto",
                UiText.AIRPORT_STATUS_ACTIVE to "Attivo",
                UiText.AIRPORT_STATUS_CLOSED to "Chiuso",
                UiText.AIRPORT_STATUS_HISTORICAL to "Storico"
            ),
            "pt" to mapOf(
                UiText.AIRPORT_INTELLIGENCE to "Informações do aeroporto",
                UiText.AIRPORT_INTELLIGENCE_INTRO to "Pesquise aeroportos em todo o mundo por nome, cidade, código IATA, ICAO ou identificador OurAirports.",
                UiText.AIRPORT_QUERY to "Buscar aeroportos",
                UiText.AIRPORT_PROFILE to "Perfil do aeroporto",
                UiText.AIRPORT_MAP to "Mapa",
                UiText.AIRPORT_WEBSITE to "Site oficial",
                UiText.AIRPORT_WIKIPEDIA to "Wikipédia",
                UiText.AIRPORT_BACK to "Alterar aeroporto",
                UiText.AIRPORT_LOADING to "Carregando informações do aeroporto…",
                UiText.AIRPORT_LOAD_FAILED to "Não foi possível carregar as informações do aeroporto.",
                UiText.AIRPORT_WEATHER to "Meteorologia aeronáutica",
                UiText.AIRPORT_WEATHER_UNAVAILABLE to "Não há relatório METAR ou TAF recente disponível para este aeroporto.",
                UiText.AIRPORT_WIND to "Vento",
                UiText.AIRPORT_VISIBILITY to "Visibilidade",
                UiText.AIRPORT_OBSERVED to "Observado",
                UiText.AIRPORT_DELAY_INDEX to "Índice de atrasos",
                UiText.AIRPORT_DELAY_LOW to "Poucas interrupções",
                UiText.AIRPORT_DELAY_MODERATE to "Interrupções moderadas",
                UiText.AIRPORT_DELAY_HIGH to "Muitas interrupções",
                UiText.AIRPORT_DELAY_UNAVAILABLE to "Dados operacionais insuficientes para calcular o índice.",
                UiText.AIRPORT_DELAY_SUMMARY to "{0}% com interrupções · {1} de {2} voos",
                UiText.AIRPORT_AVERAGE_DELAY to "Atraso médio informado: {0} min",
                UiText.AIRPORT_FLIGHT_BOARD to "Painel de voos",
                UiText.AIRPORT_DEPARTURES to "Partidas",
                UiText.AIRPORT_ARRIVALS to "Chegadas",
                UiText.AIRPORT_BOARD_UNAVAILABLE to "Painel de voos indisponível. Configure o provedor opcional AeroDataBox.",
                UiText.AIRPORT_BOARD_EMPTY to "Nenhum voo retornado para este período.",
                UiText.AIRPORT_SOURCE_NOTE to "Fonte: {0} · atualizado {1}",
                UiText.AIRPORT_TERMINAL to "Terminal",
                UiText.AIRPORT_GATE to "Portão",
                UiText.AIRPORT_UNKNOWN to "Desconhecido",
                UiText.AIRPORT_STATUS_ACTIVE to "Ativo",
                UiText.AIRPORT_STATUS_CLOSED to "Fechado",
                UiText.AIRPORT_STATUS_HISTORICAL to "Histórico"
            )
        )

        private val DASHBOARD_AND_INSIGHTS_TRANSLATIONS: Map<String, Map<String, String>> = mapOf(
            "pl" to mapOf(
                UiText.DASHBOARD_FOOTPRINT_TITLE to "Twój ślad podróży",
                UiText.DASHBOARD_VISITED_COUNTRIES to "Odwiedzone kraje i terytoria",
                UiText.DASHBOARD_VISITED_PLACES to "Odwiedzone miejsca",
                UiText.DASHBOARD_OPEN_PLACES to "Otwórz miejsca i kraje",
                UiText.DASHBOARD_OPEN_FLIGHTS to "Otwórz loty",
                UiText.DASHBOARD_LOADING to "Ładowanie podsumowania podróży…",
                UiText.DASHBOARD_ERROR to "Nie udało się wczytać podsumowania podróży. Twoja historia nie jest zerowa.",
                UiText.DASHBOARD_REFRESH_ERROR to "Nie udało się odświeżyć podsumowania podróży. Wyświetlane są ostatnio wczytane dane.",
                UiText.DASHBOARD_RETRY to "Spróbuj ponownie",
                UiText.DASHBOARD_EMPTY_TITLE to "Rozpocznij dziennik podróży",
                UiText.DASHBOARD_EMPTY_BODY to "Dodaj lot lub zaznacz odwiedzone kraje i miejsca. Tutaj pojawią się Twoje statystyki i dystans lotniczy.",
                UiText.DASHBOARD_PARTIAL_BANNER to "Częściowy dystans lotniczy: dla {0} odcinków brakuje kanonicznych współrzędnych lotniska.",
                UiText.DASHBOARD_TRANSPORT_TITLE to "Aktywności transportowe",
                UiText.DASHBOARD_TRANSPORT_SECONDARY_BADGE to "Opcjonalne · Oddzielnie od dystansu lotniczego",
                UiText.DASHBOARD_TRANSPORT_OPTIONAL_INVITATION to "Brak zapisanych aktywności transportowych. Możesz opcjonalnie dodać minione przejazdy po odwiedzonych miastach lub nagrać ślad GPS.",
                UiText.DASHBOARD_TRANSPORT_RECORDED_SUMMARY to "Zapisane aktywności: {0} (zakończone: {1})",
                UiText.DASHBOARD_TRANSPORT_ACTIVE_RECORDINGS to "Aktywne nagrania GPS: {0}",
                UiText.DASHBOARD_TRANSPORT_GPS_DISTANCE to "Dystans nagrany GPS: {0} km",
                UiText.DASHBOARD_TRANSPORT_SEPARATE_NOTE to "Dystans aktywności transportowych jest liczony oddzielnie od dystansu lotniczego.",
                UiText.DASHBOARD_TRANSPORT_OPEN to "Otwórz aktywności transportowe",
                UiText.RECAP_TITLE to "Podsumowanie roku · {0}",
                UiText.RECAP_PREV_YEAR to "Poprzedni rok",
                UiText.RECAP_NEXT_YEAR to "Następny rok",
                UiText.RECAP_CURRENT_YEAR_BTN to "Bieżący rok",
                UiText.RECAP_SUMMARY_LINE to "Zrealizowane loty: {0} · szac. dystans lotniczy: {1} km",
                UiText.RECAP_PLANNED_NOTE to "Zaplanowane w {0}: {1} lotów (wyłączone z sumy przebytej)",
                UiText.RECAP_PARTIAL_CAVEAT to "Częściowe dane roczne: dla {0} odbytych odcinków brakuje współrzędnych lotniska.",
                UiText.RECAP_EMPTY_YEAR to "Brak zrealizowanych lotów zapisanych w roku {0}.",
                UiText.MONTHLY_CHART_TITLE to "Miesięczna aktywność lotnicza ({0})",
                UiText.MONTHLY_CHART_A11Y_SUMMARY to "Miesięczna aktywność lotnicza w {0}: {1} zrealizowanych lotów, {2} km szacowanego dystansu lotniczego w 12 miesiącach.",
                UiText.MONTHLY_CHART_MONTH_A11Y to "{0}: {1} zrealizowanych lotów, {2} km",
                UiText.MONTH_SHORT_1 to "Sty",
                UiText.MONTH_SHORT_2 to "Lut",
                UiText.MONTH_SHORT_3 to "Mar",
                UiText.MONTH_SHORT_4 to "Kwi",
                UiText.MONTH_SHORT_5 to "Maj",
                UiText.MONTH_SHORT_6 to "Cze",
                UiText.MONTH_SHORT_7 to "Lip",
                UiText.MONTH_SHORT_8 to "Sie",
                UiText.MONTH_SHORT_9 to "Wrz",
                UiText.MONTH_SHORT_10 to "Paź",
                UiText.MONTH_SHORT_11 to "Lis",
                UiText.MONTH_SHORT_12 to "Gru"
            ),
            "de" to mapOf(
                UiText.DASHBOARD_FOOTPRINT_TITLE to "Dein Reisefußabdruck",
                UiText.DASHBOARD_VISITED_COUNTRIES to "Besuchte Länder & Gebiete",
                UiText.DASHBOARD_VISITED_PLACES to "Besuchte Orte",
                UiText.DASHBOARD_OPEN_PLACES to "Orte & Länder erkunden",
                UiText.DASHBOARD_OPEN_FLIGHTS to "Flüge öffnen",
                UiText.DASHBOARD_LOADING to "Reiseübersicht wird geladen…",
                UiText.DASHBOARD_ERROR to "Reiseübersicht konnte nicht geladen werden. Deine Historie ist nicht null.",
                UiText.DASHBOARD_REFRESH_ERROR to "Reiseübersicht konnte nicht aktualisiert werden. Zuletzt geladene Werte werden angezeigt.",
                UiText.DASHBOARD_RETRY to "Erneut versuchen",
                UiText.DASHBOARD_EMPTY_TITLE to "Starte dein Reiselogbuch",
                UiText.DASHBOARD_EMPTY_BODY to "Füge einen Flug hinzu oder markiere besuchte Länder und Orte. Dein Fußabdruck und deine Flugstrecke erscheinen hier.",
                UiText.DASHBOARD_PARTIAL_BANNER to "Teilschätzung der Flugstrecke: Für {0} Segment(e) fehlen kanonische Flughafenkoordinaten.",
                UiText.DASHBOARD_TRANSPORT_TITLE to "Transportaktivitäten",
                UiText.DASHBOARD_TRANSPORT_SECONDARY_BADGE to "Optional · Getrennt von der Flugstrecke",
                UiText.DASHBOARD_TRANSPORT_OPTIONAL_INVITATION to "Noch keine Transportaktivitäten erfasst. Du kannst optional vergangene Fahrten nach besuchten Städten eintragen oder eine GPS-Spur aufzeichnen.",
                UiText.DASHBOARD_TRANSPORT_RECORDED_SUMMARY to "Erfasste Aktivitäten: {0} ({1} abgeschlossen)",
                UiText.DASHBOARD_TRANSPORT_ACTIVE_RECORDINGS to "Aktive GPS-Aufzeichnung(en): {0}",
                UiText.DASHBOARD_TRANSPORT_GPS_DISTANCE to "GPS-aufgezeichnete Strecke: {0} km",
                UiText.DASHBOARD_TRANSPORT_SEPARATE_NOTE to "Transportaktivitäts-Strecken werden getrennt von der Flugstrecke geführt.",
                UiText.DASHBOARD_TRANSPORT_OPEN to "Transportaktivitäten öffnen",
                UiText.RECAP_TITLE to "Jahresrückblick · {0}",
                UiText.RECAP_PREV_YEAR to "Vorheriges Jahr",
                UiText.RECAP_NEXT_YEAR to "Nächstes Jahr",
                UiText.RECAP_CURRENT_YEAR_BTN to "Dieses Jahr",
                UiText.RECAP_SUMMARY_LINE to "{0} abgeschlossene Flüge · {1} km geschätzte Flugstrecke",
                UiText.RECAP_PLANNED_NOTE to "Geplant in {0}: {1} Flug/Flüge (nicht in der geflogenen Summe)",
                UiText.RECAP_PARTIAL_CAVEAT to "Unvollständige Jahresdaten: Für {0} geflogene Segment(e) fehlen Flughafenkoordinaten.",
                UiText.RECAP_EMPTY_YEAR to "Keine abgeschlossenen Flüge im Jahr {0} erfasst.",
                UiText.MONTHLY_CHART_TITLE to "Monatliche Flugaktivität ({0})",
                UiText.MONTHLY_CHART_A11Y_SUMMARY to "Monatliche Flugaktivität für {0}: {1} abgeschlossene Flüge, {2} km geschätzte Gesamtflugstrecke über 12 Monate.",
                UiText.MONTHLY_CHART_MONTH_A11Y to "{0}: {1} abgeschlossene Flüge, {2} km",
                UiText.MONTH_SHORT_1 to "Jan",
                UiText.MONTH_SHORT_2 to "Feb",
                UiText.MONTH_SHORT_3 to "Mär",
                UiText.MONTH_SHORT_4 to "Apr",
                UiText.MONTH_SHORT_5 to "Mai",
                UiText.MONTH_SHORT_6 to "Jun",
                UiText.MONTH_SHORT_7 to "Jul",
                UiText.MONTH_SHORT_8 to "Aug",
                UiText.MONTH_SHORT_9 to "Sep",
                UiText.MONTH_SHORT_10 to "Okt",
                UiText.MONTH_SHORT_11 to "Nov",
                UiText.MONTH_SHORT_12 to "Dez"
            ),
            "es" to mapOf(
                UiText.DASHBOARD_FOOTPRINT_TITLE to "Tu huella de viaje",
                UiText.DASHBOARD_VISITED_COUNTRIES to "Países y territorios visitados",
                UiText.DASHBOARD_VISITED_PLACES to "Lugares visitados",
                UiText.DASHBOARD_OPEN_PLACES to "Explorar lugares y países",
                UiText.DASHBOARD_OPEN_FLIGHTS to "Abrir vuelos",
                UiText.DASHBOARD_LOADING to "Cargando resumen de viajes…",
                UiText.DASHBOARD_ERROR to "No se pudo cargar el resumen de viajes. Tu historial real no es cero.",
                UiText.DASHBOARD_REFRESH_ERROR to "No se pudo actualizar el resumen de viajes. Se muestran los últimos datos cargados.",
                UiText.DASHBOARD_RETRY to "Reintentar",
                UiText.DASHBOARD_EMPTY_TITLE to "Empieza tu diario de viajes",
                UiText.DASHBOARD_EMPTY_BODY to "Añade un vuelo o marca países y lugares visitados. Tu huella y distancia aérea aparecerán aquí.",
                UiText.DASHBOARD_PARTIAL_BANNER to "Distancia aérea parcial: faltan coordenadas canónicas de aeropuerto en {0} segmento(s).",
                UiText.DASHBOARD_TRANSPORT_TITLE to "Actividades de transporte",
                UiText.DASHBOARD_TRANSPORT_SECONDARY_BADGE to "Opcional · Separado de la distancia aérea",
                UiText.DASHBOARD_TRANSPORT_OPTIONAL_INVITATION to "Aún no hay actividades de transporte registradas. Opcionalmente puedes registrar trayectos pasados por ciudades o grabar una ruta GPS.",
                UiText.DASHBOARD_TRANSPORT_RECORDED_SUMMARY to "Actividades registradas: {0} ({1} completadas)",
                UiText.DASHBOARD_TRANSPORT_ACTIVE_RECORDINGS to "Grabaciones GPS activas: {0}",
                UiText.DASHBOARD_TRANSPORT_GPS_DISTANCE to "Distancia grabada por GPS: {0} km",
                UiText.DASHBOARD_TRANSPORT_SEPARATE_NOTE to "La distancia de actividades de transporte se mantiene separada de la distancia aérea.",
                UiText.DASHBOARD_TRANSPORT_OPEN to "Abrir actividades de transporte",
                UiText.RECAP_TITLE to "Resumen anual · {0}",
                UiText.RECAP_PREV_YEAR to "Año anterior",
                UiText.RECAP_NEXT_YEAR to "Año siguiente",
                UiText.RECAP_CURRENT_YEAR_BTN to "Este año",
                UiText.RECAP_SUMMARY_LINE to "{0} vuelo(s) completado(s) · {1} km de distancia aérea estimada",
                UiText.RECAP_PLANNED_NOTE to "Planificados en {0}: {1} vuelo(s) (excluidos del total volado)",
                UiText.RECAP_PARTIAL_CAVEAT to "Datos anuales parciales: {0} segmento(s) volado(s) sin coordenadas de aeropuerto.",
                UiText.RECAP_EMPTY_YEAR to "No hay vuelos completados registrados en {0}.",
                UiText.MONTHLY_CHART_TITLE to "Actividad mensual de vuelos ({0})",
                UiText.MONTHLY_CHART_A11Y_SUMMARY to "Actividad mensual de vuelos en {0}: {1} vuelo(s) completado(s), {2} km de distancia aérea estimada en 12 meses.",
                UiText.MONTHLY_CHART_MONTH_A11Y to "{0}: {1} vuelo(s) completado(s), {2} km",
                UiText.MONTH_SHORT_1 to "Ene",
                UiText.MONTH_SHORT_2 to "Feb",
                UiText.MONTH_SHORT_3 to "Mar",
                UiText.MONTH_SHORT_4 to "Abr",
                UiText.MONTH_SHORT_5 to "May",
                UiText.MONTH_SHORT_6 to "Jun",
                UiText.MONTH_SHORT_7 to "Jul",
                UiText.MONTH_SHORT_8 to "Ago",
                UiText.MONTH_SHORT_9 to "Sep",
                UiText.MONTH_SHORT_10 to "Oct",
                UiText.MONTH_SHORT_11 to "Nov",
                UiText.MONTH_SHORT_12 to "Dic"
            ),
            "fr" to mapOf(
                UiText.DASHBOARD_FOOTPRINT_TITLE to "Votre empreinte de voyage",
                UiText.DASHBOARD_VISITED_COUNTRIES to "Pays et territoires visités",
                UiText.DASHBOARD_VISITED_PLACES to "Lieux visités",
                UiText.DASHBOARD_OPEN_PLACES to "Explorer lieux et pays",
                UiText.DASHBOARD_OPEN_FLIGHTS to "Ouvrir les vols",
                UiText.DASHBOARD_LOADING to "Chargement de votre résumé de voyage…",
                UiText.DASHBOARD_ERROR to "Impossible de charger votre résumé de voyage. Votre historique n'est pas nul.",
                UiText.DASHBOARD_REFRESH_ERROR to "Impossible d'actualiser votre résumé de voyage. Affichage des dernières valeurs chargées.",
                UiText.DASHBOARD_RETRY to "Réessayer",
                UiText.DASHBOARD_EMPTY_TITLE to "Démarrez votre carnet de voyage",
                UiText.DASHBOARD_EMPTY_BODY to "Ajoutez un vol ou marquez des pays et lieux visités. Votre empreinte et votre distance aérienne apparaîtront ici.",
                UiText.DASHBOARD_PARTIAL_BANNER to "Distance aérienne partielle : coordonnées d'aéroport manquantes pour {0} segment(s).",
                UiText.DASHBOARD_TRANSPORT_TITLE to "Activités de transport",
                UiText.DASHBOARD_TRANSPORT_SECONDARY_BADGE to "Optionnel · Séparé de la distance aérienne",
                UiText.DASHBOARD_TRANSPORT_OPTIONAL_INVITATION to "Aucune activité de transport enregistrée. Vous pouvez enregistrer en option des trajets passés par villes ou démarrer un suivi GPS.",
                UiText.DASHBOARD_TRANSPORT_RECORDED_SUMMARY to "Activités enregistrées : {0} ({1} terminées)",
                UiText.DASHBOARD_TRANSPORT_ACTIVE_RECORDINGS to "Enregistrement(s) GPS actif(s) : {0}",
                UiText.DASHBOARD_TRANSPORT_GPS_DISTANCE to "Distance enregistrée par GPS : {0} km",
                UiText.DASHBOARD_TRANSPORT_SEPARATE_NOTE to "La distance des activités de transport reste séparée de la distance aérienne.",
                UiText.DASHBOARD_TRANSPORT_OPEN to "Ouvrir les activités de transport",
                UiText.RECAP_TITLE to "Bilan annuel · {0}",
                UiText.RECAP_PREV_YEAR to "Année précédente",
                UiText.RECAP_NEXT_YEAR to "Année suivante",
                UiText.RECAP_CURRENT_YEAR_BTN to "Cette année",
                UiText.RECAP_SUMMARY_LINE to "{0} vol(s) effectué(s) · {1} km de distance aérienne estimée",
                UiText.RECAP_PLANNED_NOTE to "Planifiés en {0} : {1} vol(s) (exclus du total effectué)",
                UiText.RECAP_PARTIAL_CAVEAT to "Données annuelles partielles : {0} segment(s) effectué(s) sans coordonnées d'aéroport.",
                UiText.RECAP_EMPTY_YEAR to "Aucun vol effectué enregistré en {0}.",
                UiText.MONTHLY_CHART_TITLE to "Activité aérienne mensuelle ({0})",
                UiText.MONTHLY_CHART_A11Y_SUMMARY to "Activité aérienne mensuelle pour {0} : {1} vol(s) effectué(s), {2} km de distance aérienne estimée sur 12 mois.",
                UiText.MONTHLY_CHART_MONTH_A11Y to "{0} : {1} vol(s) effectué(s), {2} km",
                UiText.MONTH_SHORT_1 to "Jan",
                UiText.MONTH_SHORT_2 to "Fév",
                UiText.MONTH_SHORT_3 to "Mar",
                UiText.MONTH_SHORT_4 to "Avr",
                UiText.MONTH_SHORT_5 to "Mai",
                UiText.MONTH_SHORT_6 to "Juin",
                UiText.MONTH_SHORT_7 to "Juil",
                UiText.MONTH_SHORT_8 to "Août",
                UiText.MONTH_SHORT_9 to "Sep",
                UiText.MONTH_SHORT_10 to "Oct",
                UiText.MONTH_SHORT_11 to "Nov",
                UiText.MONTH_SHORT_12 to "Déc"
            ),
            "it" to mapOf(
                UiText.DASHBOARD_FOOTPRINT_TITLE to "La tua impronta di viaggio",
                UiText.DASHBOARD_VISITED_COUNTRIES to "Paesi e territori visitati",
                UiText.DASHBOARD_VISITED_PLACES to "Luoghi visitati",
                UiText.DASHBOARD_OPEN_PLACES to "Esplora luoghi e paesi",
                UiText.DASHBOARD_OPEN_FLIGHTS to "Apri voli",
                UiText.DASHBOARD_LOADING to "Caricamento del riepilogo di viaggio…",
                UiText.DASHBOARD_ERROR to "Impossibile caricare il riepilogo di viaggio. La tua cronologia non è zero.",
                UiText.DASHBOARD_REFRESH_ERROR to "Impossibile aggiornare il riepilogo di viaggio. Visualizzazione degli ultimi valori caricati.",
                UiText.DASHBOARD_RETRY to "Riprova",
                UiText.DASHBOARD_EMPTY_TITLE to "Inizia il tuo diario di viaggio",
                UiText.DASHBOARD_EMPTY_BODY to "Aggiungi un volo o segna paesi e luoghi visitati. La tua impronta e la distanza aerea appariranno qui.",
                UiText.DASHBOARD_PARTIAL_BANNER to "Distanza aerea parziale: mancano le coordinate canoniche dell'aeroporto per {0} tratta/e.",
                UiText.DASHBOARD_TRANSPORT_TITLE to "Attività di trasporto",
                UiText.DASHBOARD_TRANSPORT_SECONDARY_BADGE to "Opzionale · Separato dalla distanza aerea",
                UiText.DASHBOARD_TRANSPORT_OPTIONAL_INVITATION to "Nessuna attività di trasporto registrata. Puoi registrare facoltativamente viaggi passati per città visitate o registrare una traccia GPS.",
                UiText.DASHBOARD_TRANSPORT_RECORDED_SUMMARY to "Attività registrate: {0} ({1} completate)",
                UiText.DASHBOARD_TRANSPORT_ACTIVE_RECORDINGS to "Registrazioni GPS attive: {0}",
                UiText.DASHBOARD_TRANSPORT_GPS_DISTANCE to "Distanza registrata GPS: {0} km",
                UiText.DASHBOARD_TRANSPORT_SEPARATE_NOTE to "La distanza delle attività di trasporto è tenuta separata dalla distanza aerea.",
                UiText.DASHBOARD_TRANSPORT_OPEN to "Apri attività di trasporto",
                UiText.RECAP_TITLE to "Riepilogo annuale · {0}",
                UiText.RECAP_PREV_YEAR to "Anno precedente",
                UiText.RECAP_NEXT_YEAR to "Anno successivo",
                UiText.RECAP_CURRENT_YEAR_BTN to "Quest'anno",
                UiText.RECAP_SUMMARY_LINE to "{0} volo/i completato/i · {1} km di distanza aerea stimata",
                UiText.RECAP_PLANNED_NOTE to "Pianificati nel {0}: {1} volo/i (esclusi dal totale volato)",
                UiText.RECAP_PARTIAL_CAVEAT to "Dati annuali parziali: {0} tratta/e volata/e senza coordinate aeroporto.",
                UiText.RECAP_EMPTY_YEAR to "Nessun volo completato registrato nel {0}.",
                UiText.MONTHLY_CHART_TITLE to "Attività di volo mensile ({0})",
                UiText.MONTHLY_CHART_A11Y_SUMMARY to "Attività di volo mensile per {0}: {1} volo/i completato/i, {2} km di distanza aerea stimata su 12 mesi.",
                UiText.MONTHLY_CHART_MONTH_A11Y to "{0}: {1} volo/i completato/i, {2} km",
                UiText.MONTH_SHORT_1 to "Gen",
                UiText.MONTH_SHORT_2 to "Feb",
                UiText.MONTH_SHORT_3 to "Mar",
                UiText.MONTH_SHORT_4 to "Apr",
                UiText.MONTH_SHORT_5 to "Mag",
                UiText.MONTH_SHORT_6 to "Giu",
                UiText.MONTH_SHORT_7 to "Lug",
                UiText.MONTH_SHORT_8 to "Ago",
                UiText.MONTH_SHORT_9 to "Set",
                UiText.MONTH_SHORT_10 to "Ott",
                UiText.MONTH_SHORT_11 to "Nov",
                UiText.MONTH_SHORT_12 to "Dic"
            ),
            "pt" to mapOf(
                UiText.DASHBOARD_FOOTPRINT_TITLE to "Sua pegada de viagens",
                UiText.DASHBOARD_VISITED_COUNTRIES to "Países e territórios visitados",
                UiText.DASHBOARD_VISITED_PLACES to "Lugares visitados",
                UiText.DASHBOARD_OPEN_PLACES to "Explorar lugares e países",
                UiText.DASHBOARD_OPEN_FLIGHTS to "Abrir voos",
                UiText.DASHBOARD_LOADING to "Carregando resumo de viagens…",
                UiText.DASHBOARD_ERROR to "Não foi possível carregar o resumo de viagens. Seu histórico real não é zero.",
                UiText.DASHBOARD_REFRESH_ERROR to "Não foi possível atualizar o resumo de viagens. Mostrando os últimos valores carregados.",
                UiText.DASHBOARD_RETRY to "Tentar novamente",
                UiText.DASHBOARD_EMPTY_TITLE to "Comece seu diário de viagens",
                UiText.DASHBOARD_EMPTY_BODY to "Adicione um voo ou marque países e lugares visitados. Sua pegada e distância aérea aparecerão aqui.",
                UiText.DASHBOARD_PARTIAL_BANNER to "Distância aérea parcial: faltam coordenadas canônicas de aeroporto para {0} trecho(s).",
                UiText.DASHBOARD_TRANSPORT_TITLE to "Atividades de transporte",
                UiText.DASHBOARD_TRANSPORT_SECONDARY_BADGE to "Opcional · Separado da distância aérea",
                UiText.DASHBOARD_TRANSPORT_OPTIONAL_INVITATION to "Nenhuma atividade de transporte registrada ainda. Opcionalmente, você pode registrar viagens passadas por cidades visitadas ou gravar uma trilha GPS.",
                UiText.DASHBOARD_TRANSPORT_RECORDED_SUMMARY to "Atividades registradas: {0} ({1} concluídas)",
                UiText.DASHBOARD_TRANSPORT_ACTIVE_RECORDINGS to "Gravações GPS ativas: {0}",
                UiText.DASHBOARD_TRANSPORT_GPS_DISTANCE to "Distância gravada por GPS: {0} km",
                UiText.DASHBOARD_TRANSPORT_SEPARATE_NOTE to "A distância de atividades de transporte é mantida separada da distância aérea.",
                UiText.DASHBOARD_TRANSPORT_OPEN to "Abrir atividades de transporte",
                UiText.RECAP_TITLE to "Resumo anual · {0}",
                UiText.RECAP_PREV_YEAR to "Ano anterior",
                UiText.RECAP_NEXT_YEAR to "Próximo ano",
                UiText.RECAP_CURRENT_YEAR_BTN to "Este ano",
                UiText.RECAP_SUMMARY_LINE to "{0} voo(s) concluído(s) · {1} km de distância aérea estimada",
                UiText.RECAP_PLANNED_NOTE to "Planejados em {0}: {1} voo(s) (excluídos do total voado)",
                UiText.RECAP_PARTIAL_CAVEAT to "Dados anuais parciais: {0} trecho(s) voado(s) sem coordenadas de aeroporto.",
                UiText.RECAP_EMPTY_YEAR to "Nenhum voo concluído registrado em {0}.",
                UiText.MONTHLY_CHART_TITLE to "Atividade mensal de voos ({0})",
                UiText.MONTHLY_CHART_A11Y_SUMMARY to "Atividade mensal de voos em {0}: {1} voo(s) concluído(s), {2} km de distância aérea estimada ao longo de 12 meses.",
                UiText.MONTHLY_CHART_MONTH_A11Y to "{0}: {1} voo(s) concluído(s), {2} km",
                UiText.MONTH_SHORT_1 to "Jan",
                UiText.MONTH_SHORT_2 to "Fev",
                UiText.MONTH_SHORT_3 to "Mar",
                UiText.MONTH_SHORT_4 to "Abr",
                UiText.MONTH_SHORT_5 to "Mai",
                UiText.MONTH_SHORT_6 to "Jun",
                UiText.MONTH_SHORT_7 to "Jul",
                UiText.MONTH_SHORT_8 to "Ago",
                UiText.MONTH_SHORT_9 to "Set",
                UiText.MONTH_SHORT_10 to "Out",
                UiText.MONTH_SHORT_11 to "Nov",
                UiText.MONTH_SHORT_12 to "Dez"
            )
        )

        private val HOME_COLLECTIONS_TRANSLATIONS: Map<String, Map<String, String>> = mapOf(
            "pl" to mapOf(
                UiText.HOME_VISITED_COUNTRIES_TITLE to "Odwiedzone kraje",
                UiText.HOME_TOP_SIGHTS_TITLE to "Kolekcja Top atrakcji",
                UiText.HOME_SIGHTS_DIALOG_TITLE to "Wybrane Top atrakcje",
                UiText.HOME_SIGHTS_PROGRESS to "{0} / {1} odwiedzonych",
                UiText.HOME_SIGHTS_BROWSE_ALL to "Zobacz wszystkie",
                UiText.HOME_SIGHTS_EMPTY to "Brak zapisanych atrakcji z listy. Odkryj wszystkie {0} atrakcji startowych lub dodaj wizytę w Miejscach.",
                UiText.HOME_SIGHTS_FILTER_ALL to "Wszystkie",
                UiText.HOME_SIGHTS_FILTER_VISITED to "Odwiedzone",
                UiText.HOME_SIGHTS_CATEGORY_CULTURAL to "Kultura",
                UiText.HOME_SIGHTS_CATEGORY_NATURAL to "Natura",
                UiText.HOME_COLLECTIONS_ERROR to "Nie udało się teraz odświeżyć kolekcji świata."
            ),
            "de" to mapOf(
                UiText.HOME_VISITED_COUNTRIES_TITLE to "Besuchte Länder",
                UiText.HOME_TOP_SIGHTS_TITLE to "Top-Sehenswürdigkeiten",
                UiText.HOME_SIGHTS_DIALOG_TITLE to "Kuratierte Top-Sehenswürdigkeiten",
                UiText.HOME_SIGHTS_PROGRESS to "{0} / {1} besucht",
                UiText.HOME_SIGHTS_BROWSE_ALL to "Alle ansehen",
                UiText.HOME_SIGHTS_EMPTY to "Noch keine kuratierte Sehenswürdigkeit erfasst. Entdecke alle {0} Start-Sehenswürdigkeiten oder speichere einen Besuch unter Orte.",
                UiText.HOME_SIGHTS_FILTER_ALL to "Alle",
                UiText.HOME_SIGHTS_FILTER_VISITED to "Besucht",
                UiText.HOME_SIGHTS_CATEGORY_CULTURAL to "Kultur",
                UiText.HOME_SIGHTS_CATEGORY_NATURAL to "Natur",
                UiText.HOME_COLLECTIONS_ERROR to "Deine Welt-Sammlungen konnten gerade nicht aktualisiert werden."
            ),
            "es" to mapOf(
                UiText.HOME_VISITED_COUNTRIES_TITLE to "Países visitados",
                UiText.HOME_TOP_SIGHTS_TITLE to "Colección Top de lugares",
                UiText.HOME_SIGHTS_DIALOG_TITLE to "Lugares destacados seleccionados",
                UiText.HOME_SIGHTS_PROGRESS to "{0} / {1} visitados",
                UiText.HOME_SIGHTS_BROWSE_ALL to "Ver todos",
                UiText.HOME_SIGHTS_EMPTY to "Aún no has registrado ningún lugar destacado. Explora los {0} lugares iniciales o añade una visita en Lugares.",
                UiText.HOME_SIGHTS_FILTER_ALL to "Todos",
                UiText.HOME_SIGHTS_FILTER_VISITED to "Visitados",
                UiText.HOME_SIGHTS_CATEGORY_CULTURAL to "Cultural",
                UiText.HOME_SIGHTS_CATEGORY_NATURAL to "Natural",
                UiText.HOME_COLLECTIONS_ERROR to "No se pudieron actualizar tus colecciones ahora mismo."
            ),
            "fr" to mapOf(
                UiText.HOME_VISITED_COUNTRIES_TITLE to "Pays visités",
                UiText.HOME_TOP_SIGHTS_TITLE to "Collection Top Sites",
                UiText.HOME_SIGHTS_DIALOG_TITLE to "Sites majeurs sélectionnés",
                UiText.HOME_SIGHTS_PROGRESS to "{0} / {1} visités",
                UiText.HOME_SIGHTS_BROWSE_ALL to "Tout parcourir",
                UiText.HOME_SIGHTS_EMPTY to "Aucun site majeur enregistré pour le moment. Découvrez les {0} sites de départ ou ajoutez une visite dans Lieux.",
                UiText.HOME_SIGHTS_FILTER_ALL to "Tous",
                UiText.HOME_SIGHTS_FILTER_VISITED to "Visités",
                UiText.HOME_SIGHTS_CATEGORY_CULTURAL to "Culturel",
                UiText.HOME_SIGHTS_CATEGORY_NATURAL to "Naturel",
                UiText.HOME_COLLECTIONS_ERROR to "Impossible d'actualiser vos collections pour le moment."
            ),
            "it" to mapOf(
                UiText.HOME_VISITED_COUNTRIES_TITLE to "Paesi visitati",
                UiText.HOME_TOP_SIGHTS_TITLE to "Collezione Top attrazioni",
                UiText.HOME_SIGHTS_DIALOG_TITLE to "Attrazioni principali selezionate",
                UiText.HOME_SIGHTS_PROGRESS to "{0} / {1} visitate",
                UiText.HOME_SIGHTS_BROWSE_ALL to "Sfoglia tutte",
                UiText.HOME_SIGHTS_EMPTY to "Nessuna attrazione principale registrata. Esplora le {0} attrazioni iniziali o registra una visita in Luoghi.",
                UiText.HOME_SIGHTS_FILTER_ALL to "Tutte",
                UiText.HOME_SIGHTS_FILTER_VISITED to "Visitate",
                UiText.HOME_SIGHTS_CATEGORY_CULTURAL to "Culturale",
                UiText.HOME_SIGHTS_CATEGORY_NATURAL to "Naturale",
                UiText.HOME_COLLECTIONS_ERROR to "Impossibile aggiornare le collezioni in questo momento."
            ),
            "pt" to mapOf(
                UiText.HOME_VISITED_COUNTRIES_TITLE to "Países visitados",
                UiText.HOME_TOP_SIGHTS_TITLE to "Coleção Principais Pontos",
                UiText.HOME_SIGHTS_DIALOG_TITLE to "Principais atrações selecionadas",
                UiText.HOME_SIGHTS_PROGRESS to "{0} / {1} visitados",
                UiText.HOME_SIGHTS_BROWSE_ALL to "Ver todos",
                UiText.HOME_SIGHTS_EMPTY to "Nenhuma atração principal registrada ainda. Explore as {0} atrações iniciais ou registre uma visita em Lugares.",
                UiText.HOME_SIGHTS_FILTER_ALL to "Todos",
                UiText.HOME_SIGHTS_FILTER_VISITED to "Visitados",
                UiText.HOME_SIGHTS_CATEGORY_CULTURAL to "Cultural",
                UiText.HOME_SIGHTS_CATEGORY_NATURAL to "Natural",
                UiText.HOME_COLLECTIONS_ERROR to "Não foi possível atualizar suas coleções agora."
            )
        )

        private val PACKS: Map<String, Map<String, String>> = mapOf("en" to ENGLISH) +
            LOCALIZED.mapValues { (locale, translations) ->
                ENGLISH + translations + AIRPORT_TRANSLATIONS[locale].orEmpty() + COUNTRY_TRANSLATIONS.getValue(locale) +
                    COUNTRY_EXTRA_TRANSLATIONS.getValue(locale) + FLIGHT_STATS_TRANSLATIONS.getValue(locale) +
                    FLIGHT_TIMELINE_TRANSLATIONS.getValue(locale) +
                    DASHBOARD_AND_INSIGHTS_TRANSLATIONS.getValue(locale) +
                    HOME_COLLECTIONS_TRANSLATIONS.getValue(locale)
            }


        /** Returns only explicitly translated entries; the completeness check must not hide English fallbacks. */
        private fun englishOverrides(vararg entries: Pair<String, String>): Map<String, String> = entries.toMap()

        val requiredKeys: Set<String> = ENGLISH.keys

        init {
            LOCALIZED.forEach { (locale, translations) ->
                val completeTranslations = translations + AIRPORT_TRANSLATIONS[locale].orEmpty() + COUNTRY_TRANSLATIONS.getValue(locale) +
                    COUNTRY_EXTRA_TRANSLATIONS.getValue(locale) + FLIGHT_STATS_TRANSLATIONS.getValue(locale) +
                    FLIGHT_TIMELINE_TRANSLATIONS.getValue(locale) +
                    DASHBOARD_AND_INSIGHTS_TRANSLATIONS.getValue(locale) +
                    HOME_COLLECTIONS_TRANSLATIONS.getValue(locale)
                check(completeTranslations.keys.containsAll(requiredKeys)) {
                    "Incomplete UI translation pack for $locale: ${requiredKeys - completeTranslations.keys}"
                }
            }
            check(PACKS.keys == setOf("en", "pl", "de", "es", "fr", "it", "pt"))
        }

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
