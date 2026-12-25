package io.tripventory.motion.application.editorial

import io.tripventory.common.UnauthorizedException
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.application.GoogleIdTokenVerifier
import io.tripventory.identity.security.FirstPartySessionAuthenticationToken
import io.tripventory.motion.application.authoring.MotionAuthoringActor
import org.springframework.beans.factory.ObjectProvider
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.stereotype.Component

/**
 * Resolves the verified server-side actor for editorial Motion operations (OD-20, TV-1267).
 *
 * Never reads any client-supplied role, header, query parameter, request body field, email, or profile name.
 */
interface MotionEditorialActorProvider {
    fun requireActor(): MotionAuthoringActor
}

@Component
class SpringMotionEditorialActorProvider(
    private val currentUser: CurrentUserProvider,
    private val googleVerifier: ObjectProvider<GoogleIdTokenVerifier>,
) : MotionEditorialActorProvider {
    override fun requireActor(): MotionAuthoringActor {
        val userId = currentUser.requireUserId()
        return when (val authentication = SecurityContextHolder.getContext().authentication) {
            is FirstPartySessionAuthenticationToken -> {
                val principal = authentication.sessionPrincipal
                if (principal.userId != userId) {
                    throw UnauthorizedException("Authenticated session identity mismatch")
                }
                MotionAuthoringActor(
                    userId = userId,
                    oidcIssuer = principal.oidcIssuer,
                    oidcSubject = principal.oidcSubject,
                )
            }
            is JwtAuthenticationToken -> {
                val verifier = googleVerifier.ifAvailable
                if (verifier != null) {
                    val verified = verifier.verifyJwt(authentication.token)
                    MotionAuthoringActor(
                        userId = userId,
                        oidcIssuer = verified.canonicalIssuer,
                        oidcSubject = verified.subject,
                    )
                } else {
                    MotionAuthoringActor(userId = userId)
                }
            }
            else -> MotionAuthoringActor(userId = userId)
        }
    }
}
