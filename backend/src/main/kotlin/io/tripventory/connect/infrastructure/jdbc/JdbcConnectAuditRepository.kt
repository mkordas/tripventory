package io.tripventory.connect.infrastructure.jdbc

import io.tripventory.backend.observability.RequestCorrelationFilter
import org.slf4j.MDC
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/** Metadata-only audit log repository (never stores prompts, booking references, or PII payloads). */
@Repository
class JdbcConnectAuditRepository(private val jdbc: JdbcTemplate) {
    fun record(
        userId: UUID?,
        connectionId: UUID?,
        providerId: String,
        eventType: String,
        toolName: String? = null,
        outcome: String,
        errorCode: String? = null
    ) {
        val correlationId = MDC.get(RequestCorrelationFilter.MDC_KEY)
        jdbc.update(
            """INSERT INTO connect_audit_log(
                   user_id, connection_id, provider_id, event_type, tool_name, outcome, error_code, correlation_id
               ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            userId,
            connectionId,
            providerId.take(64),
            eventType.take(64),
            toolName?.take(96),
            outcome.take(32),
            errorCode?.take(64),
            correlationId?.take(128)
        )
    }
}
