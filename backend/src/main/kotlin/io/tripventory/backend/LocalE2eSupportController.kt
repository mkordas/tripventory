package io.tripventory.backend

import io.tripventory.identity.CurrentUserProvider
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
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
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }
}
