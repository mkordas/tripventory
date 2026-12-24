package io.tripventory.backend

import io.tripventory.identity.CurrentUserProvider
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/** Test support exists only in the local profile and is never registered in production. */
@RestController
@Profile("local")
@RequestMapping("/__test")
class LocalE2eSupportController(
    private val jdbc: JdbcTemplate,
    private val currentUser: CurrentUserProvider
) {
    /** Read-only handshake: reject a misconfigured shared account before parallel tests mutate data. */
    @GetMapping("/fixture")
    fun fixture(): String = currentUser.requireUserId().toString()

    @PostMapping("/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun resetCurrentUserTravelData() {
        val userId = currentUser.requireUserId()
        jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM sync_mutation WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE owner_user_id = ?)", userId)
        jdbc.update("DELETE FROM collection WHERE owner_user_id = ?", userId)
        jdbc.update("DELETE FROM attraction_achievement_confirmation WHERE user_id = ?", userId)
        // A fresh worker context must not inherit another test's Dream Map.
        jdbc.update("DELETE FROM place_want_operation WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM place_want_revision WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM place_want_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        // Counting options back to their defaults too (manual country marking off, transit limit 6 h).
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
        // Country Profile account-scoped state (shared fx_reference_rates_cache stays intact).
        jdbc.update("DELETE FROM user_saved_itineraries WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_saved_countries WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_checklist_state WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_traveller_settings WHERE user_id = ?", userId)
    }

    /** Test shortcut for the profile setting that lets a country be marked on the map without a flight or trip. */
    @PostMapping("/manual-country-marking")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun enableManualCountryMarking() {
        jdbc.update(
            """INSERT INTO user_country_counting_options(user_id, allow_manual_country_marking) VALUES (?, TRUE)
               ON CONFLICT (user_id) DO UPDATE SET allow_manual_country_marking = TRUE, updated_at = now()""",
            currentUser.requireUserId()
        )
    }
}
