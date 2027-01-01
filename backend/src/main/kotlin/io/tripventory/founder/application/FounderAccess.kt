package io.tripventory.founder.application

import io.tripventory.common.ForbiddenException
import io.tripventory.motion.application.authoring.MotionProductOwnerAuthorizer
import io.tripventory.motion.application.authoring.MotionProductOwnerProperties
import io.tripventory.motion.application.editorial.MotionEditorialActorProvider
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import java.util.UUID

@ConfigurationProperties("tripventory.founder")
data class FounderProperties(
    /** Off hides all founder content and the Studio. Stored drafts stay. */
    val enabled: Boolean = true,
)

@Configuration
@EnableConfigurationProperties(FounderProperties::class)
class FounderConfiguration

/**
 * The founder is the product owner that the server configuration already names (OD-20). Names, emails, roles and
 * slugs never count. Public content needs exactly one configured account, so an unconfigured server shows none.
 */
@Component
class FounderAccess(
    private val properties: FounderProperties,
    private val authorizer: MotionProductOwnerAuthorizer,
    private val actors: MotionEditorialActorProvider,
    ownerProperties: MotionProductOwnerProperties,
) {
    private val boundAccount: UUID? = ownerProperties.userIds.singleOrNull()?.let { UUID.fromString(it.trim()) }

    /** Account whose published content is shown, or null when there is none to show. */
    val founderId: UUID? get() = boundAccount.takeIf { properties.enabled }

    fun isFounder(): Boolean {
        val founder = founderId ?: return false
        val actor = actors.requireActor()
        return actor.userId == founder && authorizer.isProductOwner(actor)
    }

    fun requireFounder(): UUID {
        if (!isFounder()) throw ForbiddenException("This area is available only to the founder.")
        return founderId!!
    }
}
