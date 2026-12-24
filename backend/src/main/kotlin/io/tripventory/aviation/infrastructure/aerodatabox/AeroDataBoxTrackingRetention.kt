package io.tripventory.aviation.infrastructure.aerodatabox

import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled

/** Still runs when the vendor is disabled, without any vendor network calls. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Profile("!geonames-import")
class AeroDataBoxTrackingRetention(private val jdbc: JdbcTemplate) {
    // One hour early leaves slack for a 30-minute sweep. Cascade removes all points of expired headers.
    @EventListener(ApplicationReadyEvent::class)
    @Scheduled(initialDelay = 1_800_000L, fixedDelay = 1_800_000L)
    fun purgeExpired() {
        jdbc.update(
            """DELETE FROM flight_live_track
                WHERE provider_code = 'AERODATABOX'
                  AND provider_retained_from <= statement_timestamp() - interval '167 hours'"""
        )
        jdbc.update(
            """DELETE FROM flight_track_point AS point USING flight_live_track AS track
                WHERE point.track_id = track.id AND track.provider_code = 'AERODATABOX'
                  AND point.recorded_at <= statement_timestamp() - interval '167 hours'"""
        )
    }
}
