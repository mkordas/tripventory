package io.tripventory.imports.application.mailbox

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import io.tripventory.connect.domain.ConnectTokenCrypto
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

internal class MailboxClock : Clock() {
    @Volatile var time: Instant = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
    override fun instant() = time
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId): Clock = Clock.fixed(time, zone)
}

/** The fake has only code, refresh and revoke operations. No HTTP, Gmail or message API. */
internal class FakeMailboxProvider(private val clock: Clock) : MockMailboxProvider {
    override val signingKey = signing.public as RSAPublicKey
    private val codes = ConcurrentHashMap<String, MailboxAuthorization>()
    val calls = CopyOnWriteArrayList<String>()
    var issuer = "https://accounts.google.com"
    var subject = "SYNTH-subject"
    var audience = MailboxAuthorization.CLIENT
    var party: String? = audience
    var nonce: String? = null
    var wrongKey = false
    var idLifetime = 300L
    var scope: String? = "openid ${MailboxAuthorization.READ}"
    var credential: String? = "SYNTH-refresh"
    var grantExpiry: Instant? = null
    var onExchange: () -> Unit = {}
    var onRefresh: (String) -> MailboxTokens? = { tokens() }
    var onRevoke: (String) -> Boolean = { true }

    fun issue(auth: MailboxAuthorization): String =
        ("SYNTH-" + ConnectTokenCrypto.generateToken("")).also { codes[it] = auth }

    override fun exchange(request: MailboxExchange): MailboxTokens? {
        calls += "exchange"
        val auth = codes.remove(request.code) ?: return null
        if (!ConnectTokenCrypto.verifyPkceS256(request.verifier, auth.challenge) ||
            request.redirectUri != auth.redirectUri || request.clientId != auth.clientId
        ) return null
        onExchange()
        val claims = JWTClaimsSet.Builder()
            .issuer(issuer).subject(subject).audience(audience)
            .issueTime(Date.from(clock.instant().minusSeconds(1)))
            .expirationTime(Date.from(clock.instant().plusSeconds(idLifetime)))
            .claim("nonce", nonce ?: auth.nonce)
        party?.let { claims.claim("azp", it) }
        val jwt = SignedJWT(JWSHeader(JWSAlgorithm.RS256), claims.build())
        jwt.sign(RSASSASigner(if (wrongKey) unrelated.private else signing.private))
        return MailboxTokens(scope, "SYNTH-access", clock.instant().plusSeconds(120), credential, grantExpiry, jwt.serialize())
    }

    override fun refresh(refreshToken: String): MailboxTokens? {
        calls += "refresh"
        return onRefresh(refreshToken)
    }

    fun tokens(scope: String? = null, rotated: String? = null, lifetime: Long = 120, expires: Instant? = null) =
        MailboxTokens(scope, "SYNTH-access", clock.instant().plusSeconds(lifetime), rotated, expires)

    override fun revoke(refreshToken: String): Boolean {
        calls += "revoke"
        return onRevoke(refreshToken)
    }

    companion object {
        private fun pair() = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        private val signing by lazy { pair() }
        private val unrelated by lazy { pair() }
    }
}
