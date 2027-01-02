package io.tripventory.backend

import io.tripventory.identity.CurrentUserProvider
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Test support exists only in the local profile and is never registered in production. */
@RestController
@Profile("local")
@RequestMapping("/__test")
class LocalE2eSupportController(
    private val jdbc: JdbcTemplate,
    private val currentUser: CurrentUserProvider,
    private val storyStub: LocalStoryStubState
) {
    /** Read-only handshake: reject a misconfigured shared account before parallel tests mutate data. */
    @GetMapping("/fixture")
    fun fixture(): String = currentUser.requireUserId().toString()

    @PostMapping("/reset")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun resetCurrentUserTravelData() {
        val userId = currentUser.requireUserId()
        storyStub.reset(userId)
        jdbc.update("DELETE FROM private_demo_account WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM travel_journey_order_edge WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM travel_journey_leg WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM travel_journey_member WHERE user_id = ?", userId)
        jdbc.update("UPDATE visit_episode SET journey_id = NULL WHERE user_id = ?", userId)
        jdbc.update("UPDATE road_trip_entry SET journey_id = NULL WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM travel_journey WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM story_commit_operation WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM story_draft_chunk WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM story_draft WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_rejected_base_inference WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_travel_base WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_travel_context WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM story_audio_quota_user_daily WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM ai_parse_user_daily WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM sync_mutation WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM import_staging_proposal WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE owner_user_id = ?)", userId)
        jdbc.update("DELETE FROM collection WHERE owner_user_id = ?", userId)
        jdbc.update("DELETE FROM attraction_achievement_confirmation WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM private_memory WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM motion_project WHERE user_id = ?", userId)
        // A fresh worker context must not inherit another test's Dream Map.
        jdbc.update("DELETE FROM place_want_operation WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM place_want_revision WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM place_want_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        // Live moments and sharing circles (TV-1051, TV-1060, TV-1061).
        jdbc.update("DELETE FROM live_moment_outbox WHERE moment_id IN (SELECT id FROM live_moment WHERE user_id = ?)", userId)
        jdbc.update("DELETE FROM live_moment WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM live_moment_suppression WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM circle_consent WHERE circle_id IN (SELECT id FROM sharing_circle WHERE user_id = ?)", userId)
        jdbc.update("DELETE FROM sharing_circle WHERE user_id = ?", userId)
        // Counting options back to their defaults too (manual country marking off, transit limit 6 h).
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
        // Country Profile account-scoped state (shared fx_reference_rates_cache stays intact).
        jdbc.update("DELETE FROM user_saved_itineraries WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_saved_countries WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_checklist_state WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_traveller_settings WHERE user_id = ?", userId)
        // TV-1198 Airport Briefing account-scoped state (shared catalogue shards stay intact).
        jdbc.queryForList("SELECT id FROM user_lounge_access WHERE user_id = ? ORDER BY id FOR UPDATE", UUID::class.java, userId)
        jdbc.update("DELETE FROM user_lounge_visits WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_lounge_access WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_terminal_alert_prefs WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM baggage_check_reports WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM wifi_speed_reports WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM briefing_moderation_audit WHERE moderator_user_id = ?", userId)
        // Fly Together account-scoped state.
        jdbc.update("DELETE FROM flight_recurring_exclusion WHERE share_id IN (SELECT id FROM flight_recurring_share WHERE sender_user_id = ? OR recipient_user_id = ?)", userId, userId)
        jdbc.update("DELETE FROM flight_recurring_share WHERE sender_user_id = ? OR recipient_user_id = ?", userId, userId)
        jdbc.update("DELETE FROM flight_personal_arrival WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_share_participant WHERE user_id = ? OR session_id IN (SELECT id FROM flight_share_session WHERE host_user_id = ?)", userId, userId)
        jdbc.update("DELETE FROM flight_share_invitation WHERE sender_user_id = ? OR recipient_user_id = ?", userId, userId)
        jdbc.update("DELETE FROM flight_share_session WHERE host_user_id = ?", userId)
        jdbc.update("DELETE FROM flight_share_connection WHERE user_id = ? OR peer_user_id = ?", userId, userId)
        jdbc.update("DELETE FROM user_pairing_code WHERE user_id = ?", userId)
    }

    /** Test shortcut for toggling local deterministic Travel Story availability and one-shot 503 retry recovery. */
    @PostMapping("/story-stub")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun configureStoryStub(
        @org.springframework.web.bind.annotation.RequestParam(required = false) aiAvailable: Boolean?,
        @org.springframework.web.bind.annotation.RequestParam(required = false) failNextCommitOnce: Boolean?
    ) {
        val userId = currentUser.requireUserId()
        if (aiAvailable != null) storyStub.setAiAvailable(userId, aiAvailable)
        if (failNextCommitOnce != null) storyStub.setFailNextCommitOnce(userId, failNextCommitOnce)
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
