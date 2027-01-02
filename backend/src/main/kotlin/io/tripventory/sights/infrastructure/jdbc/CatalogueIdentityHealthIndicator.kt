package io.tripventory.sights.infrastructure.jdbc

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.boot.health.contributor.Health
import org.springframework.boot.health.contributor.HealthIndicator
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A public, status-only receipt for the committed catalogue cutover. The application
 * ready event follows every startup runner; a fresh independent read sees committed
 * database state, never the marker in an unfinished startup transaction.
 */
@Component("catalogueIdentityReceipt")
class CatalogueIdentityHealthIndicator(
    private val jdbc: JdbcTemplate,
    transactionManager: PlatformTransactionManager,
) : HealthIndicator {
    private val ready = AtomicBoolean(false)
    private val committedRead = TransactionTemplate(transactionManager).apply {
        isReadOnly = true
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        timeout = 3
    }

    @EventListener(ApplicationReadyEvent::class)
    fun applicationReady() { ready.set(true) }

    override fun health(): Health {
        if (!ready.get()) return Health.down().build()
        // No database errors, counts, private details or credentials reach the public endpoint.
        val committed = runCatching {
            committedRead.execute {
                jdbc.queryForObject(
                    "SELECT count(*) FROM catalogue_identity_cutover WHERE edition = ?",
                    Long::class.java, "unesco-primary-v1",
                ) == 1L
            } == true
        }.getOrDefault(false)
        return if (committed) Health.up().build() else Health.down().build()
    }
}

/**
 * The committed receipt alone is insufficient while the temporary one-shot
 * approval remains enabled. Ordinary rollout requires the steady-state receipt.
 */
@Component("catalogueIdentitySteadyReceipt")
class CatalogueIdentitySteadyHealthIndicator(
    private val receipt: CatalogueIdentityHealthIndicator,
    @Value("\${tripventory.catalogue.identity-cutover-approved:false}") private val approved: Boolean,
) : HealthIndicator {
    override fun health(): Health = if (approved) Health.down().build() else receipt.health()
}
