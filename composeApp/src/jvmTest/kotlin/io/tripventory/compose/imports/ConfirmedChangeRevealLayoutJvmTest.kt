package io.tripventory.compose.imports

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.domain.reveal.ConfirmedChangeFixtures
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlinx.coroutines.async
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ConfirmedChangeRevealLayoutJvmTest {
    @BeforeTest fun register() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    @Test
    fun retiredSameSubjectCannotRetainOrRepublishPrivateReveal() {
        val api = Proxy.newProxyInstance(TravelDataApi::class.java.classLoader,
            arrayOf(TravelDataApi::class.java)) { _, _, _ -> null } as TravelDataApi
        val cache = io.tripventory.shared.offline.OfflineReadCache(namespace = "TEST-REVEAL-OWNER")
        var login = true
        val old = ConfirmedChangeRevealSession("owner-a", { login }, { it })
        assertTrue(old.show("owner-a", ConfirmedChangeFixtures.firstStamp(), api, cache, null))
        kotlin.test.assertNotNull(old.payload())
        val receipt = old.dismiss()
        kotlin.test.assertNull(old.payload())
        assertTrue(old.navigationCurrent(receipt))
        login = false
        kotlin.test.assertFalse(old.navigationCurrent(receipt))
        kotlin.test.assertFalse(old.show("owner-a", ConfirmedChangeFixtures.firstStamp(), api, cache, null))
        old.retire()
        login = true
        kotlin.test.assertFalse(old.show("owner-a", ConfirmedChangeFixtures.firstStamp(), api, cache, null))
        kotlin.test.assertNull(old.batch.snapshot("owner-a"))
        val replacement = ConfirmedChangeRevealSession("owner-a", { true }, { it })
        kotlin.test.assertNull(replacement.payload())
        kotlin.test.assertNull(replacement.batch.snapshot("owner-a"))
    }

    @Test
    fun heldOldWhyCannotDismissRetireOrNavigateAReplacementPayload() = kotlinx.coroutines.test.runTest {
        val api = Proxy.newProxyInstance(TravelDataApi::class.java.classLoader,
            arrayOf(TravelDataApi::class.java)) { _, _, _ -> null } as TravelDataApi
        val cache = io.tripventory.shared.offline.OfflineReadCache(namespace = "TEST-REVEAL-REPLACEMENT")
        val session = ConfirmedChangeRevealSession("owner-a", { true }, { it }, ownerCache = cache)
        assertTrue(session.show("owner-a", ConfirmedChangeFixtures.firstStamp(), api, cache, null))
        val old = kotlin.test.assertNotNull(session.payload())
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val held = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            release.await()
            val accepted = session.accepts(old)
            val oldReceipt = session.dismiss(old)
            val denied = session.denyCabinet(old)
            Triple(accepted, oldReceipt, denied)
        }
        val next = ConfirmedChangeFixtures.firstStamp().copy(accepted = 2)
        assertTrue(session.show("owner-a", next, api, cache, null))
        val fresh = kotlin.test.assertNotNull(session.payload())
        release.complete(Unit)
        val result = held.await()
        kotlin.test.assertFalse(result.first)
        kotlin.test.assertNull(result.second)
        kotlin.test.assertFalse(result.third)
        assertTrue(session.accepts(fresh))
        kotlin.test.assertEquals(next, session.payload()?.change)
    }

    @Test
    fun deniedCabinetCanRecoverOnlyByFreshGrantInSameLiveLogin() = kotlinx.coroutines.test.runTest {
        val api = Proxy.newProxyInstance(TravelDataApi::class.java.classLoader,
            arrayOf(TravelDataApi::class.java)) { _, _, _ -> null } as TravelDataApi
        val storage = object : io.tripventory.shared.offline.OfflineCacheStorage {
            val values = linkedMapOf<String, String>()
            override fun getStringOrNull(key: String): String? = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
        }
        val cache = io.tripventory.shared.offline.OfflineReadCache(storage, "TEST-CABINET-RETRY")
        val session = ConfirmedChangeRevealSession("owner-a", { true }, { it }, ownerCache = cache)
        val key = io.tripventory.shared.offline.OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS
        val oldEpoch = kotlin.test.assertNotNull(session.cabinetReadEpoch())
        val oldAttempt = cache.beginPrivateRead(key)
        val oldDto = io.tripventory.shared.api.AchievementsDto(totalTp = io.tripventory.shared.api.TpScoreDto(total = 11))
        val fresh = oldDto.copy(totalTp = io.tripventory.shared.api.TpScoreDto(total = 22))
        assertTrue(session.show("owner-a", ConfirmedChangeFixtures.firstStamp(), api, cache, null))
        val oldPayload = kotlin.test.assertNotNull(session.payload())

        assertTrue(session.denyCabinet(oldPayload, expectedEpoch = oldEpoch))
        assertTrue(session.current(), "authorization revoked the cabinet, not the live login")
        kotlin.test.assertFalse(session.reviewCurrent())
        kotlin.test.assertNull(session.payload())
        kotlin.test.assertNull(session.batch.snapshot("owner-a"))
        assertTrue(cache.privateReadDenied(key))
        assertTrue(io.tripventory.shared.offline.OfflineReadCache(storage, "TEST-CABINET-RETRY").privateReadDenied(key))
        kotlin.test.assertFalse(session.grantCabinetRead(oldEpoch, cache, oldAttempt, oldDto))
        kotlin.test.assertFalse(session.show("owner-a", ConfirmedChangeFixtures.firstStamp(), api, cache, null))
        // Explicit Retry obtains a NEW receipt but uses the SAME verified login-pinned transport.
        kotlin.test.assertSame(api, session.scopedApi(api))
        val retryEpoch = kotlin.test.assertNotNull(session.cabinetReadEpoch())
        kotlin.test.assertNotEquals(oldEpoch, retryEpoch)
        val attempt = cache.beginPrivateRead(key)
        assertTrue(session.grantCabinetRead(retryEpoch, cache, attempt, fresh))
        assertTrue(session.reviewCurrent())
        kotlin.test.assertFalse(cache.privateReadDenied(key))
        kotlin.test.assertEquals(fresh, cache.load(key, io.tripventory.shared.api.AchievementsDto.serializer()))
        kotlin.test.assertFalse(io.tripventory.shared.offline.OfflineReadCache(storage, "TEST-CABINET-RETRY").privateReadDenied(key))
        kotlin.test.assertFalse(session.accepts(oldPayload))
        kotlin.test.assertNull(session.batch.snapshot("owner-a"))
        // A delayed failure from the old epoch cannot re-deny the recovered cabinet.
        kotlin.test.assertFalse(session.denyCabinet(expectedEpoch = oldEpoch))
        assertTrue(session.reviewCurrent())
    }

    @Test
    fun firstStampResultShowsFinalCountsOnTheFirstFrame() {
        val api = Proxy.newProxyInstance(
            TravelDataApi::class.java.classLoader,
            arrayOf(TravelDataApi::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "achievements" -> null
                "listCollections" -> emptyList<Any>()
                "revalidateConfirmedChange" -> io.tripventory.shared.api.ConfirmedChangeReviewDto(
                    mapOf("FIRST_ITEM:FIRST_STAMP" to io.tripventory.shared.api.DiscoveryReviewStatus.PRESENT),
                )
                "entityDetail" -> null
                else -> null
            }
        } as TravelDataApi
        val density = Density(1f, fontScale = 2f)
        val scene = ImageComposeScene(width = 390, height = 844, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(
                    LocalUiStrings provides UiStrings(UiLanguages.fromTag("en")),
                    LocalDensity provides density,
                ) {
                    ConfirmedChangeRevealModal(
                        change = ConfirmedChangeFixtures.firstStamp(),
                        api = api,
                        onDismiss = {},
                        onNext = {},
                        onWhy = {},
                    )
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val texts = scene.semanticsOwners.flatMap { owner ->
                owner.unmergedRootSemanticsNode.let { root ->
                    sequence {
                        val stack = ArrayDeque(listOf(root))
                        while (stack.isNotEmpty()) {
                            val node = stack.removeFirst()
                            yield(node)
                            stack.addAll(node.children)
                        }
                    }
                }
            }.mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { text -> text.text } }
            assertTrue(texts.any { "First Stamp" in it })
            assertTrue(texts.any { "Accepted: 1" in it })
            assertTrue(texts.any { "Discoveries: 1" in it })
        } finally {
            scene.close()
        }
    }
}
