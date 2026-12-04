package io.tripventory.backend.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtTimestampValidator
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder

/**
 * Google ID-token validation. Google documents both issuer spellings, so an exact issuer-uri
 * validator would reject some otherwise valid tokens. The accepted issuer and audience values
 * remain explicit allowlists; Nimbus verifies the RS256 signature against Google's rotating JWKS.
 */
@Configuration
@Profile("!local & !geonames-import")
class GoogleJwtDecoderConfiguration {
    @Bean
    fun googleJwtDecoder(
        @Value("\${tripventory.security.google.jwks-uri}") jwksUri: String,
        @Value("\${tripventory.security.google.allowed-issuers}") issuerCsv: String,
        @Value("\${tripventory.security.google.allowed-audiences}") audienceCsv: String
    ): JwtDecoder {
        val allowedIssuers = issuerCsv.csvSet()
        val allowedAudiences = audienceCsv.csvSet()
        require(allowedIssuers.isNotEmpty()) { "GOOGLE_OAUTH_ISSUERS must contain an allowed Google issuer" }
        require(allowedAudiences.isNotEmpty()) { "GOOGLE_OAUTH_CLIENT_IDS must contain at least one OAuth client ID" }
        require(jwksUri.startsWith("https://")) { "GOOGLE_OAUTH_JWKS_URI must use HTTPS" }

        val issuerValidator = OAuth2TokenValidator<Jwt> { token ->
            // Read the raw claim: Jwt.issuer performs URL conversion and rejects valid String claims
            // produced by Spring's test decoder (and some compatible decoder implementations).
            val issuer = token.claims["iss"]?.toString()
            if (issuer != null && issuer in allowedIssuers) {
                OAuth2TokenValidatorResult.success()
            } else {
                OAuth2TokenValidatorResult.failure(
                    OAuth2Error("invalid_token", "Google ID token issuer is not allowed", null)
                )
            }
        }
        val audienceValidator = OAuth2TokenValidator<Jwt> { token ->
            if (token.audience.orEmpty().any(allowedAudiences::contains)) {
                OAuth2TokenValidatorResult.success()
            } else {
                OAuth2TokenValidatorResult.failure(
                    OAuth2Error("invalid_token", "Google ID token audience is not allowed", null)
                )
            }
        }

        return NimbusJwtDecoder.withJwkSetUri(jwksUri)
            .build()
            .also { decoder ->
                decoder.setJwtValidator(
                    DelegatingOAuth2TokenValidator(
                        JwtTimestampValidator(),
                        issuerValidator,
                        audienceValidator
                    )
                )
            }
    }

    private fun String.csvSet(): Set<String> = split(',').map(String::trim).filter(String::isNotBlank).toSet()
}
