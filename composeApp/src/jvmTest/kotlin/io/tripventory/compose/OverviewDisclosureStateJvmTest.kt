package io.tripventory.compose

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.unit.Density
import io.tripventory.compose.explore.OverviewDiscoveryDisclosures
import io.tripventory.compose.explore.rememberOverviewDiscoveryDisclosures
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class OverviewDisclosureStateJvmTest {
    @Test
    fun `disclosures survive item disposal and route identity changes but not account changes`() {
        registerSkikoComposeImplementation()
        try {
            val owner = mutableStateOf("first")
            val overview = mutableStateOf(true)
            val itemMounted = mutableStateOf(true)
            var retained: OverviewDiscoveryDisclosures? = null
            var visible: Pair<Boolean, Boolean>? = null
            val scene = ImageComposeScene(width = 390, height = 844, density = Density(1f)) {
                val choices = rememberOverviewDiscoveryDisclosures(owner.value)
                SideEffect { retained = choices; visible = null }
                key(overview.value) {
                    if (overview.value && itemMounted.value) {
                        val value = choices.sets.value to choices.countries.value
                        SideEffect { visible = value }
                    }
                }
            }
            try {
                var time = 0L
                fun render() { repeat(3) { scene.render(time).close(); time += 32_000_000L } }
                render()
                val original = checkNotNull(retained)
                original.sets.value = true
                original.countries.value = true
                render()
                assertTrue(visible == (true to true))
                itemMounted.value = false
                render()
                overview.value = false
                render()
                overview.value = true
                itemMounted.value = true
                render()
                assertSame(original, retained)
                assertTrue(visible == (true to true))

                owner.value = "second"
                render()
                val replacement = checkNotNull(retained)
                assertNotSame(original, replacement)
                assertFalse(replacement.sets.value)
                assertFalse(replacement.countries.value)

                owner.value = "first"
                render()
                assertNotSame(original, retained)
                assertTrue(visible == (false to false))
            } finally { scene.close() }
        } finally { clearSkikoComposeImplementation() }
    }
}
