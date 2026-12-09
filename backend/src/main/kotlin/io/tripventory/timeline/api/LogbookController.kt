package io.tripventory.timeline.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.timeline.application.LogbookPage
import io.tripventory.timeline.application.LogbookService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Life Logbook: flights, trips and visits in one newest-first stream. `cursor` comes from the previous page's `nextCursor`. */
@RestController
@RequestMapping("/api/v1/logbook")
class LogbookController(private val logbook: LogbookService, private val currentUser: CurrentUserProvider) {
    @GetMapping
    fun page(
        @RequestParam(name = "limit", defaultValue = "30") limit: Int,
        @RequestParam(name = "cursor", required = false) cursor: String?,
        @RequestParam(name = "year", required = false) year: Int?
    ): LogbookPage = logbook.page(currentUser.requireUserId(), limit, cursor, year)
}
