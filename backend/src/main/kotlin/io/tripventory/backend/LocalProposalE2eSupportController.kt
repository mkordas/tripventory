package io.tripventory.backend

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.intelligence.application.ProposalSource
import io.tripventory.intelligence.application.ProposalVerificationService
import io.tripventory.intelligence.application.VisitProposal
import io.tripventory.visits.domain.VisitDatePrecision
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

/** Stage a synthetic parsed visit through the real review service without invoking a paid parser. Local profile only. */
@RestController
@Profile("local")
@RequestMapping("/__test")
class LocalProposalE2eSupportController(
    private val currentUser: CurrentUserProvider,
    private val verification: ProposalVerificationService,
) {
    @PostMapping("/staged-visit")
    @ResponseStatus(HttpStatus.CREATED)
    fun stageVisit(@RequestParam geoEntityId: UUID, @RequestParam date: LocalDate): String =
        verification.stage(
            currentUser.requireUserId(), VisitProposal(geoEntityId, VisitDatePrecision.EXACT_DAY, date, date),
            ProposalSource.TRAVEL_NOTE,
        ).proposal.id.toString()
}
