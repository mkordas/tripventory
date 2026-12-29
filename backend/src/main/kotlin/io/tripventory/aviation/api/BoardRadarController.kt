package io.tripventory.aviation.api

import io.tripventory.aviation.application.BoardRadarService
import io.tripventory.identity.demo.isDemoAuthentication
import io.tripventory.shared.api.BoardRadarDto
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class BoardRadarController(private val radar: BoardRadarService) {
    @GetMapping("/api/v1/airports/board/radar")
    fun radar(
        @RequestParam origin: String,
        @RequestParam destination: String,
        @RequestParam number: String,
        @RequestParam(required = false) departure: String?,
        @RequestParam(defaultValue = "false") automatic: Boolean
    ): ResponseEntity<BoardRadarDto> = ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(radar.lookup(origin, destination, number, departure, automatic, includeLiveData = !isDemoAuthentication()))
}
