@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose.explore.map

import kotlin.test.Test
import kotlin.test.assertEquals

@JsFun("() => location.origin")
private external fun testOrigin(): String

class OfflineRelayOriginTest {
    @Test
    fun onlyTheActualProductionOriginAdmitsTheRelay() {
        assertEquals(testOrigin() == OFFLINE_MAP_RELAY_ORIGIN, offlineMapRelayOriginAllowed())
    }
}
