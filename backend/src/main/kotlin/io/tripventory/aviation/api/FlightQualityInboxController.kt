package io.tripventory.aviation.api

import io.tripventory.aviation.application.FlightQualityInboxService
import io.tripventory.aviation.application.FlightQualityInboxView
import io.tripventory.aviation.application.FlightQualityIssueView
import io.tripventory.identity.CurrentUserProvider
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/flights/quality-inbox")
class FlightQualityInboxController(
    private val inbox: FlightQualityInboxService,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping
    fun list(
        @RequestParam(name = "status", required = false) status: String? = null,
        @RequestParam(name = "ruleId", required = false) ruleId: String? = null
    ): FlightQualityInboxView = inbox.readInbox(currentUser.requireUserId(), status, ruleId)

    /** Re-evaluates flights and CSV rows, then returns the inbox. GET stays a pure read. */
    @PostMapping("/refresh")
    fun refresh(
        @RequestParam(name = "status", required = false) status: String? = null,
        @RequestParam(name = "ruleId", required = false) ruleId: String? = null
    ): FlightQualityInboxView = inbox.listInbox(currentUser.requireUserId(), status, ruleId)

    @PostMapping("/{issueId}/resolve")
    fun resolve(
        @PathVariable issueId: UUID,
        @RequestBody(required = false) request: ResolveFlightQualityIssueRequest? = null
    ): FlightQualityIssueView = inbox.resolve(
        userId = currentUser.requireUserId(),
        issueId = issueId,
        applyProposedCorrection = request?.applyProposedCorrection ?: true
    )

    @PostMapping("/{issueId}/dismiss")
    fun dismiss(
        @PathVariable issueId: UUID,
        @Valid @RequestBody(required = false) request: DismissFlightQualityIssueRequest? = null
    ): FlightQualityIssueView = inbox.dismiss(
        userId = currentUser.requireUserId(),
        issueId = issueId,
        reason = request?.reason
    )

    @PostMapping("/{issueId}/reopen")
    fun reopen(@PathVariable issueId: UUID): FlightQualityIssueView =
        inbox.reopen(currentUser.requireUserId(), issueId)
}

data class ResolveFlightQualityIssueRequest(val applyProposedCorrection: Boolean = true)

data class DismissFlightQualityIssueRequest(
    @field:Size(max = 500, message = "Dismiss reason must be 500 characters or fewer")
    val reason: String? = null
)
