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
import io.tripventory.shared.offline.OfflineReadCache
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ConfirmedChangeRevealLayoutJvmTest {
    @BeforeTest fun register() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    @Test
    fun firstStampResultShowsFinalCountsOnTheFirstFrame() {
        val api = Proxy.newProxyInstance(
            TravelDataApi::class.java.classLoader,
            arrayOf(TravelDataApi::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "achievements" -> null
                "listCollections" -> emptyList<Any>()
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
                        readCache = OfflineReadCache(namespace = "TEST"),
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
