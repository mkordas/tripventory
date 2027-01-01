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
    /** Accounts that may prepare drafts and nothing else. Empty by default; no role or administrator gets this on its own. */
    val editorUserIds: List<String> = emptyList(),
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
    private val editors: Set<UUID> = properties.editorUserIds.filter { it.isNotBlank() }.mapTo(hashSetOf()) { UUID.fromString(it.trim()) }
    private val boundAccount: UUID? = ownerProperties.userIds.singleOrNull()?.let { UUID.fromString(it.trim()) }

    /** Account whose published content is shown, or null when there is none to show. */
    val founderId: UUID? get() = boundAccount.takeIf { properties.enabled }

    fun isFounder(): Boolean {
        val founder = founderId ?: return false
        val actor = actors.requireActor()
        return actor.userId == founder && authorizer.isProductOwner(actor)
    }

    /** An invited editor who is not the founder. Checked on every call, so removing the account from the configuration ends the access. */
    fun isEditor(): Boolean = founderId != null && actors.requireActor().userId in editors

    /** The founder's account, for someone who may write drafts into it. */
    fun requireDraftAccess(): UUID {
        if (!isFounder() && !isEditor()) throw ForbiddenException("This area is available only to the founder.")
        return founderId!!
    }

    /** The editor to name in the audit, or null when the founder acts. */
    fun editorId(): UUID? = if (isFounder()) null else actors.requireActor().userId

    fun requireFounder(): UUID {
        if (!isFounder()) throw ForbiddenException("This area is available only to the founder.")
        return founderId!!
    }
}
