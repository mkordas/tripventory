package io.tripventory.compose.telemetry

import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.shared.telemetry.FunnelSendOutcome
import kotlin.js.JsBoolean
import kotlin.js.Promise
import kotlin.js.toBoolean
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => location.origin")
private external fun fixtureOrigin(): String

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => { document.cookie = 'TV_SYNTH_WIRE_TEST=present; Path=/; SameSite=Lax'; }")
private external fun setSyntheticCookie()

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => { document.cookie = 'TV_SYNTH_WIRE_TEST=; Path=/; Max-Age=0; SameSite=Lax'; }")
private external fun clearSyntheticCookie()

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("async (path) => (await fetch(path, {cache:'no-store'})).status === 204")
private external fun fixtureCheck(path: String): Promise<JsBoolean>

@OptIn(ExperimentalWasmJsInterop::class)
class FunnelBrowserWireTest {
    @Test
    fun realFetchOmitsCredentialsAndReferrerAndNeverFollowsRedirect() = runTest {
        val root = fixtureOrigin() + "/__funnel_wire"
        val http = KtorFunnelTransport.defaultClient()
        setSyntheticCookie()
        try {
            // Prove an ordinary same-origin fetch actually carries the synthetic cookie and referrer.
            assertTrue(fixtureCheck(root + "/probe").await().toBoolean())
            val event = FunnelEvent.FEATURE_OPENED_EXPLORE
            assertEquals(
                FunnelSendOutcome.ACCEPTED,
                KtorFunnelTransport(root + "/accept", http).send(event),
            )
            assertEquals(
                FunnelSendOutcome.DROPPED,
                KtorFunnelTransport(root + "/redirect", http).send(event),
            )
            // A real server counts both POSTs and independently rejects forbidden headers,
            // invalid JSON, duplicate requests or any request to the redirect destination.
            assertTrue(fixtureCheck(root + "/status").await().toBoolean())
        } finally {
            clearSyntheticCookie()
            http.close()
        }
    }
}
