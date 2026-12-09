package io.tripventory.aviation.api

import io.tripventory.aviation.application.AircraftTypeService
import io.tripventory.shared.api.AircraftTypeDto
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Duration

/** TV-225: the static aircraft catalogue, cacheable by clients for a day. */
@RestController
class AircraftTypeController(private val service: AircraftTypeService) {
    @GetMapping("/api/v1/aircraft-types")
    fun list(): ResponseEntity<List<AircraftTypeDto>> =
        ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate()).body(service.all())
}
