package io.tripventory.imports.application.mailbox

import io.tripventory.backend.TripventoryApplication
import io.tripventory.imports.application.mailbox.MailboxResult.*
import io.tripventory.imports.infrastructure.jdbc.JdbcMailboxVault
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], properties = ["tripventory.local.demo-data.enabled=false"])
@ActiveProfiles("local")
class MailboxConnectorIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var transactions: PlatformTransactionManager
    private val clock = MailboxClock()
    private val fake = FakeMailboxProvider(clock)
    private val aes = KeyGenerator.getInstance("AES").apply { init(256) }
    private val mac = KeyGenerator.getInstance("HmacSHA256")
    private val encryption = mapOf(1 to aes.generateKey())
    private val lookup = mapOf(1 to mac.generateKey())
    private val keys = MailboxKeys(1, encryption, lookup)
    private val vault by lazy { JdbcMailboxVault(jdbc, transactions, keys, clock) }
    private val connector by lazy { MailboxConnector(vault, fake, clock, enabled = true) }
    private lateinit var alice: MailboxSession
    private lateinit var bob: MailboxSession

    @BeforeEach
    fun setup() {
        jdbc.update("DELETE FROM gmail_oauth_attempt")
        jdbc.update("DELETE FROM gmail_oauth_grant")
        jdbc.update("DELETE FROM gmail_lookup_anchor")
        alice = session()
        bob = session()
    }

    private fun session(owner: UUID = UUID.randomUUID()): MailboxSession {
        val session = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT DO NOTHING", owner)
        jdbc.update(
            """INSERT INTO auth_session(id,user_id,oidc_issuer,oidc_subject,client_platform,expires_at)
                VALUES (?,?,'https://accounts.google.com','SYNTH-login','WEB',now() + interval '60 days')""",
            session, owner,
        )
        return MailboxSession(owner, session)
    }

    private fun begin(actor: MailboxSession = alice) = assertNotNull(connector.begin(actor, true))
    private fun connect(actor: MailboxSession = alice): MailboxResult {
        val auth = begin(actor)
        return connector.callback(actor, auth.state, fake.issue(auth))
    }

    private fun active() {
        assertEquals(PAUSED, connect())
        assertEquals(ACTIVE, connector.setActive(alice, true))
    }

    private fun grant(actor: MailboxSession = alice) = vault.locked(actor.owner) { grant() }
    private fun empty() {
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM gmail_oauth_grant", Int::class.java))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM gmail_mailbox_binding", Int::class.java))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM gmail_oauth_attempt", Int::class.java))
    }

    @Test
    fun `disabled and declined cannot authorize or contact a provider`() {
        val off = MailboxConnector(vault, fake, clock)
        assertNull(off.begin(alice, true))
        assertEquals(DISABLED, off.callback(alice, "SYNTH", null))
        assertEquals(DISABLED, off.refresh(alice.owner))
        assertEquals(DISABLED, off.disconnect(alice))
        assertNull(connector.begin(alice, false))
        assertNull(connector.begin(MailboxSession(bob.owner, alice.session), true))
        assertTrue(fake.calls.isEmpty())
        empty()
    }

    @Test
    fun `single use S256 with exact redirect consent and owner session binding`() {
        val auth = begin()
        assertEquals("https://www.googleapis.com/auth/gmail.readonly openid", auth.scope)
        assertEquals("https://example.invalid/mailbox/callback", auth.redirectUri)
        assertEquals("offline", auth.accessType)
        assertFalse(auth.includeGrantedScopes)
        assertEquals("S256", auth.challengeMethod)
        assertEquals(43, auth.challenge.length)
        val code = fake.issue(auth)
        assertEquals(REJECTED, connector.callback(bob, auth.state, code))
        assertEquals(REJECTED, connector.callback(session(alice.owner), auth.state, code))
        assertEquals(REJECTED, connector.callback(alice, auth.state.reversed(), code))
        assertTrue(fake.calls.isEmpty())
        assertEquals(PAUSED, connector.callback(alice, auth.state, code))
        assertEquals(REJECTED, connector.callback(alice, auth.state, code))
        assertEquals(PAUSED, connector.refresh(alice.owner))
        assertEquals(listOf("exchange"), fake.calls.toList())
        val next = begin()
        assertEquals(REJECTED, connector.callback(alice, next.state, code))
        val wrongProof = fake.issue(begin())
        assertEquals(REJECTED, connector.callback(alice, begin().state, wrongProof))
        assertEquals("PAUSED", grant()?.phase)
    }

    @Test
    fun `expiry denial and invalidated session fence callbacks before and after exchange`() {
        val denied = begin()
        val code = fake.issue(denied)
        assertEquals(REJECTED, connector.callback(alice, denied.state, code, denied = true))
        assertEquals(REJECTED, connector.callback(alice, denied.state, code))
        val expired = begin()
        clock.time = clock.time.plusSeconds(600)
        assertEquals(REJECTED, connector.callback(alice, expired.state, fake.issue(expired)))
        connector.cleanup()
        empty()
        assertTrue(fake.calls.isEmpty())
        fake.onExchange = { jdbc.update("UPDATE auth_session SET revoked_at = now() WHERE id = ?", alice.session) }
        assertEquals(REJECTED, connect())
        assertNull(connector.begin(alice, true))
        empty()
    }

    @Test
    fun `tampered challenges and provider errors are consumed without disclosing secrets`() {
        val auth = begin()
        val code = fake.issue(auth)
        assertFalse(auth.toString().contains(auth.state))
        assertFalse(MailboxExchange(code, "SYNTH-verifier").toString().contains("SYNTH"))
        assertFalse(fake.tokens().toString().contains("SYNTH"))
        jdbc.update("UPDATE gmail_oauth_attempt SET challenge_secret = ?", ByteArray(32))
        assertEquals(REJECTED, connector.callback(alice, auth.state, code))
        assertTrue(fake.calls.isEmpty())
        empty()
        fake.onExchange = { error("SYNTH-private-provider-details") }
        assertEquals(REJECTED, connect())
        empty()
    }

    @Test
    fun `bad signatures claims and expanded or missing grants fail without revocation`() {
        val attacks = listOf<(FakeMailboxProvider) -> Unit>(
            { it.issuer = "https://accounts.google.com.example.invalid" },
            { it.audience = "SYNTH-sign-in" }, { it.party = "SYNTH-sign-in" },
            { it.nonce = "SYNTH-unrelated" }, { it.idLifetime = 0 }, { it.wrongKey = true },
            { it.credential = null }, { it.credential = " " }, { it.grantExpiry = clock.time },
        ) + badScopes.map { value -> { provider: FakeMailboxProvider -> provider.scope = value } } +
            listOf<(FakeMailboxProvider) -> Unit>({ it.scope = null })
        attacks.forEach { attack ->
            val provider = FakeMailboxProvider(clock).also(attack)
            val client = MailboxConnector(vault, provider, clock, enabled = true)
            val auth = assertNotNull(client.begin(alice, true))
            assertEquals(REJECTED, client.callback(alice, auth.state, provider.issue(auth)))
            assertEquals(listOf("exchange"), provider.calls.toList())
            empty()
        }
    }

    @Test
    fun `same mailbox has one owner even across issuer aliases and concurrent callbacks`() {
        val barrier = java.util.concurrent.CyclicBarrier(2)
        fake.onExchange = { barrier.await(2, TimeUnit.SECONDS) }
        val futures = listOf(alice, bob).map { actor -> CompletableFuture.supplyAsync { connect(actor) } }
        assertEquals(setOf(PAUSED, REJECTED), futures.map { it.get(8, TimeUnit.SECONDS) }.toSet())
        fake.onExchange = {}
        val (winner, other) = if (grant() != null) alice to bob else bob to alice
        val version = assertNotNull(grant(winner)).version
        fake.issuer = "accounts.google.com"
        assertEquals(REJECTED, connect(other))
        fake.subject = "SYNTH-other"
        assertEquals(REJECTED, connect(winner))
        assertEquals(version, grant(winner)?.version)
        assertNull(grant(other))
        assertFalse("revoke" in fake.calls)
    }

    @Test
    fun `vault binds ciphertext to credential version and refresh never extends expiry`() {
        active()
        val first = assertNotNull(grant())
        val blob = assertNotNull(first.secret)
        assertFalse(blob.decodeToString().contains("SYNTH"))
        val seen = mutableListOf<String>()
        fake.onRefresh = {
            seen += it
            fake.tokens(rotated = "SYNTH-rotated", expires = clock.time.plusSeconds(600))
        }
        assertEquals(ACTIVE, connector.refresh(alice.owner))
        val rotated = assertNotNull(grant())
        assertTrue(rotated.version > first.version)
        assertEquals(clock.time.plusSeconds(600), rotated.expires)
        fake.onRefresh = { seen += it; fake.tokens(scope = fake.scope) }
        assertEquals(ACTIVE, connector.refresh(alice.owner))
        assertEquals(listOf("SYNTH-refresh", "SYNTH-rotated"), seen)
        assertEquals(rotated.expires, grant()?.expires)
        jdbc.update("UPDATE gmail_oauth_grant SET refresh_secret = ? WHERE owner_id = ?", blob, alice.owner)
        assertEquals(RECONNECT_REQUIRED, connector.refresh(alice.owner))
        assertEquals(2, seen.size)
        empty()
    }

    @Test
    fun `refresh rejects scope changes invalid grant and already expired access`() {
        for (invalid in badScopes) {
            active()
            fake.onRefresh = { fake.tokens(scope = invalid) }
            assertEquals(RECONNECT_REQUIRED, connector.refresh(alice.owner))
            empty()
        }
        active()
        fake.onRefresh = { fake.tokens(lifetime = 0) }
        assertEquals(RECONNECT_REQUIRED, connector.refresh(alice.owner))
        empty()
        active()
        fake.onRefresh = { error("SYNTH-provider-private") }
        assertEquals(RECONNECT_REQUIRED, connector.refresh(alice.owner))
        assertEquals(BUSY, connector.refresh(alice.owner))
        assertEquals(DISCONNECTED, connector.disconnect(alice))
        active()
        fake.onRefresh = { null }
        assertEquals(RECONNECT_REQUIRED, connector.refresh(alice.owner))
        assertEquals(RECONNECT_REQUIRED, connector.refresh(alice.owner))
        empty()
    }

    @Test
    fun `provider and idle limits stop access and revoke even when paused`() {
        fake.grantExpiry = clock.time.plusSeconds(60)
        active()
        clock.time = assertNotNull(fake.grantExpiry)
        assertEquals(RECONNECT_REQUIRED, connector.refresh(alice.owner))
        connector.cleanup()
        empty()
        fake.grantExpiry = null
        assertEquals(PAUSED, connect())
        clock.time = clock.time.plusSeconds(30 * 86400L)
        assertEquals(RECONNECT_REQUIRED, connector.setActive(alice, true))
        connector.cleanup()
        connector.cleanup()
        empty()
        assertEquals(listOf("exchange", "revoke", "exchange", "revoke"), fake.calls.toList())
    }

    @Test
    fun `revocation holds ownership while in flight and erases even on provider error`() {
        active()
        val stale = begin()
        val blocked = mutableListOf<MailboxResult>()
        fake.onRevoke = {
            blocked += connector.refresh(alice.owner)
            blocked += connect(bob)
            check(connector.begin(alice, true) == null)
            error("SYNTH-revoke-private")
        }
        assertEquals(CHECK_GOOGLE_SETTINGS, connector.disconnect(alice))
        assertEquals(listOf(RECONNECT_REQUIRED, REJECTED), blocked)
        assertEquals(REJECTED, connector.callback(alice, stale.state, fake.issue(stale)))
        assertEquals(DISCONNECTED, connector.disconnect(alice))
        assertEquals(1, fake.calls.count { it == "revoke" })
        empty()
        assertEquals(PAUSED, connect(bob))
    }

    @Test
    fun `single flight refresh cannot publish after pause resume or disconnect`() {
        active()
        for (pause in listOf(true, false)) {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            fake.onRefresh = {
                entered.countDown()
                try {
                    release.await(5, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    // Simulate a provider returning a response despite cancellation.
                }
                fake.tokens(rotated = "SYNTH-stale")
            }
            val version = grant()?.version
            val pending = CompletableFuture.supplyAsync { connector.refresh(alice.owner) }
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                assertEquals(BUSY, connector.refresh(alice.owner))
                if (pause) {
                    assertEquals(PAUSED, connector.setActive(alice, false))
                    assertEquals(RECONNECT_REQUIRED, connector.setActive(alice, true))
                } else {
                    assertEquals(DISCONNECTED, connector.disconnect(alice))
                }
            } finally {
                release.countDown()
            }
            assertTrue(pending.get(5, TimeUnit.SECONDS) in setOf(REJECTED, RECONNECT_REQUIRED))
            if (pause) {
                assertEquals(version, grant()?.version)
                val peer = MailboxConnector(vault, fake, clock, enabled = true)
                assertEquals(PAUSED, peer.refresh(alice.owner))
                assertEquals(DISCONNECTED, peer.disconnect(alice))
                active()
            } else empty()
        }
    }

    @Test
    fun `expiry during refresh retires the rotated credential before releasing ownership`() {
        active()
        val limit = assertNotNull(grant()).expires
        var revoked: String? = null
        fake.onRefresh = {
            clock.time = limit
            fake.tokens(rotated = "SYNTH-expiring-rotation")
        }
        fake.onRevoke = { revoked = it; true }
        assertEquals(RECONNECT_REQUIRED, connector.refresh(alice.owner))
        assertEquals("SYNTH-expiring-rotation", revoked)
        empty()
    }

    @Test
    fun `timed out refresh cannot repeat from another worker even after pause resume`() {
        active()
        val short = MailboxConnector(vault, fake, clock, enabled = true, deadlineMillis = 500)
        val release = CountDownLatch(1)
        fake.onRefresh = {
            awaitDespiteCancellation(release)
            fake.tokens(rotated = "SYNTH-late")
        }
        try {
            assertEquals(RECONNECT_REQUIRED, short.refresh(alice.owner))
            assertEquals(PAUSED, connector.setActive(alice, false))
            assertEquals(RECONNECT_REQUIRED, connector.setActive(alice, true))
            assertEquals(PAUSED, connector.refresh(alice.owner))
            clock.time = clock.time.plusSeconds(30)
            assertEquals(RECONNECT_REQUIRED, connector.setActive(alice, true))
            assertEquals(1, fake.calls.count { it == "refresh" })
        } finally {
            release.countDown()
        }
    }

    @Test
    fun `revocation timeout retains reservation until the provider actually returns`() {
        active()
        val short = MailboxConnector(vault, fake, clock, enabled = true, deadlineMillis = 500)
        val release = CountDownLatch(1)
        val worker = CompletableFuture<Thread>()
        fake.onRevoke = {
            worker.complete(Thread.currentThread())
            awaitDespiteCancellation(release)
            true
        }
        try {
            assertEquals(CHECK_GOOGLE_SETTINGS, short.disconnect(alice))
            assertEquals("REVOKING", grant()?.phase)
            assertNull(grant()?.secret)
            clock.time = clock.time.plusSeconds(60)
            connector.cleanup()
            assertEquals(REJECTED, connect(bob))
        } finally {
            release.countDown()
        }
        val thread = worker.get(5, TimeUnit.SECONDS)
        thread.join(5000)
        assertFalse(thread.isAlive)
        empty()
        assertEquals(PAUSED, connect(bob))
    }

    private fun awaitDespiteCancellation(release: CountDownLatch) {
        try {
            release.await(10, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            release.await(10, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `disconnect and account removal during exchange cannot recreate state`() {
        fake.onExchange = { connector.disconnect(alice) }
        assertEquals(REJECTED, connect())
        empty()
        fake.onExchange = {
            jdbc.update("DELETE FROM auth_session WHERE user_id = ?", alice.owner)
            jdbc.update("DELETE FROM app_user WHERE id = ?", alice.owner)
            session(alice.owner)
        }
        assertEquals(REJECTED, connect())
        empty()
    }

    @Test
    fun `dual key lookup retains exclusivity during rotation and missing reauth leaves old grant`() {
        active()
        val initial = assertNotNull(grant())
        fake.credential = null
        assertEquals(REJECTED, connect())
        assertEquals(initial.version, grant()?.version)
        fake.credential = "SYNTH-fresh"
        val rotated = MailboxKeys(2, encryption + (2 to aes.generateKey()), lookup + (2 to mac.generateKey()))
        val next = MailboxConnector(JdbcMailboxVault(jdbc, transactions, rotated, clock), fake, clock, enabled = true)
        fun authorize(actor: MailboxSession): MailboxResult {
            val auth = assertNotNull(next.begin(actor, true))
            return next.callback(actor, auth.state, fake.issue(auth))
        }
        assertEquals(REJECTED, authorize(bob))
        assertEquals(PAUSED, authorize(alice))
        assertTrue(assertNotNull(grant()).version > initial.version)
        assertEquals(REJECTED, connect(bob))
    }

    @Test
    fun `missing anchor cannot bypass a prior reservation or refresh an unverifiable connection`() {
        active()
        val unrelated = MailboxKeys(2, mapOf(2 to aes.generateKey()), mapOf(2 to mac.generateKey()))
        val client = MailboxConnector(JdbcMailboxVault(jdbc, transactions, unrelated, clock), fake, clock, enabled = true)
        val auth = assertNotNull(client.begin(bob, true))
        assertEquals(REJECTED, client.callback(bob, auth.state, fake.issue(auth)))
        assertNull(grant(bob))
        assertEquals(RECONNECT_REQUIRED, client.refresh(alice.owner))
        assertEquals("PAUSED", grant()?.phase)
        assertFalse("refresh" in fake.calls)
    }

    companion object {
        private val badScopes = listOf(
            "", "openid", MailboxAuthorization.READ, "openid https://mail.google.com/",
            "openid ${MailboxAuthorization.READ} email", "OPENID ${MailboxAuthorization.READ}",
            "openid\t${MailboxAuthorization.READ}", "openid\u00a0${MailboxAuthorization.READ}",
            "openid%20${MailboxAuthorization.READ}", "openid ${MailboxAuthorization.READ} openid",
        )

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_mailbox_oauth_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
