package io.tripventory.aviation.pulse

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.util.UUID


@Service
class PulseDelivery(private val jdbc: JdbcTemplate, private val config: PulseConfig, private val metrics: MeterRegistry) {
    private val transport = PulseTransport(config)

    @Scheduled(fixedDelay = 10000, initialDelayString = "\${tripventory.pulse.delivery-delay:30000}")
    fun drain() {
        if (!config.storageAllowed || !config.sends) return
        repeat(8) { if (!dispatch(transport::send)) return }
    }

    internal fun dispatch(send: (Map<String, String>) -> Int): Boolean {
        val lease = UUID.randomUUID()
        val claimed = jdbc.update("""WITH pick AS (
            SELECT change_id,device_id FROM pulse_delivery WHERE due_at<=now() AND expires_at>now() AND attempts<4
            ORDER BY due_at,change_id LIMIT 1 FOR UPDATE SKIP LOCKED)
            UPDATE pulse_delivery d SET attempts=attempts+1,lease_id=?,due_at=now()+interval '30 seconds'
            FROM pick WHERE d.change_id=pick.change_id AND d.device_id=pick.device_id""", lease)
        if (claimed == 0) return false
        val message = jdbc.query("""SELECT d.*,c.field,c.previous_value,c.next_value,c.revision,v.platform,v.token,v.locale,o.suspended,
            w.preferences->>'disclose' AS disclose FROM pulse_delivery d
            JOIN pulse_device v ON v.user_id=d.user_id AND v.device_id=d.device_id
            JOIN auth_session s ON s.id=v.session_id AND s.user_id=v.user_id AND s.revoked_at IS NULL AND s.expires_at>now()
            JOIN pulse_watch w ON w.flight_id=d.flight_id AND w.user_id=d.user_id AND w.revision=d.watch_version
            JOIN activity a ON a.id=w.flight_id AND a.user_id=w.user_id AND a.row_version=w.segment_version
            JOIN flight_activity f ON f.activity_id=a.id JOIN pulse_occurrence o ON o.occurrence_id=w.occurrence_id
            JOIN pulse_change c ON c.change_id=d.change_id AND c.occurrence_id=o.occurrence_id
            WHERE d.lease_id=? AND (v.activity_flight_id IS NULL OR v.activity_flight_id=w.flight_id) AND w.enabled AND w.preferences->>'alerts'='true' AND a.deleted_at IS NULL
            AND f.flight_status='PLANNED' AND v.expires_at>now() AND d.expires_at>now() AND o.valid_until>now()
            AND (c.field <> 'TAIL' OR ((o.reading->>'assignmentRevision')::bigint=c.revision
                AND (o.reading->>'assignedAt')::bigint > extract(epoch FROM now()-interval '5 minutes')*1000))
            AND (NOT o.suspended OR c.field='STATUS')
            AND NOT EXISTS (SELECT 1 FROM pulse_change newer WHERE newer.occurrence_id=o.occurrence_id
                AND newer.revision>c.revision AND newer.field=c.field)""",
            { rs, _ ->
                val disclose = rs.getBoolean("disclose")
                mapOf("device" to rs.getString("device_id"), "token" to rs.getString("token"),
                    "platform" to rs.getString("platform"), "locale" to rs.getString("locale"),
                    "end" to rs.getBoolean("suspended").toString(),
                    "urgent" to (rs.getString("field") == "STATUS" || rs.getString("field") in setOf("GATE","TERMINAL") && rs.getString("previous_value") != null).toString(),
                    "event" to rs.getString("change_id"), "flight" to rs.getString("flight_id"),
                    "expires" to rs.getTimestamp("expires_at").time.toString(),
                    "field" to if (disclose) rs.getString("field") else "UPDATE",
                    "before" to if (disclose) rs.getString("previous_value").orEmpty() else "",
                    "after" to if (disclose) rs.getString("next_value").orEmpty() else "")
            }, lease).singleOrNull()
        val status = if (message != null && config.storageAllowed && config.sends) send(message) else 0
        val outcome = when (status) {
            0 -> "expired"
            410 -> "invalid"
            in 200..299 -> "accepted"
            else -> "retry"
        }
        if (status == 410 && message != null) {
            jdbc.update("DELETE FROM pulse_device WHERE device_id=? AND token=?", UUID.fromString(message.getValue("device")), message["token"])
        }
        if (outcome != "retry") jdbc.update("DELETE FROM pulse_delivery WHERE lease_id=?", lease)
        else jdbc.update("""UPDATE pulse_delivery SET due_at=now()+(15 * power(2,attempts)+random()*5)*interval '1 second'
            WHERE lease_id=?""", lease)
        metrics.counter("tripventory.pulse.delivery", "outcome", outcome).increment()
        return true
    }
}
