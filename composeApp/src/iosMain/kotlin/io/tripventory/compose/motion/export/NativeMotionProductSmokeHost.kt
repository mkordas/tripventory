package io.tripventory.compose.motion.export

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.achievements.AccountScopedAchievements
import io.tripventory.compose.motion.MobileVectorPlaybackFixtures
import io.tripventory.compose.motion.artifacts.MotionArtifact
import io.tripventory.compose.motion.artifacts.MotionArtifactPart
import io.tripventory.compose.motion.artifacts.MotionArtifactStore
import io.tripventory.compose.wrapped.WrappedVideoPanel
import io.tripventory.compose.wrapped.WrappedVideoPreferences
import io.tripventory.compose.wrapped.film.TravelFilmPanel
import io.tripventory.shared.domain.motion.MotionScript
import io.tripventory.shared.domain.wrapped.TravelFilmData
import io.tripventory.shared.domain.wrapped.TravelFilmHistory
import io.tripventory.shared.domain.wrapped.TravelFilmKind
import io.tripventory.shared.domain.wrapped.TravelFilmLeg
import io.tripventory.shared.domain.wrapped.TravelFilmPoint
import io.tripventory.shared.domain.wrapped.WrappedFormat
import kotlinx.coroutines.channels.Channel

/**
 * Only reachable from the Swift Debug simulator route. The Travel Film opens the
 * real native encoder capability and product panel with synthetic history.
 * Wrapped opens the real product controller/panel and actual capability probe,
 * with an isolated, non-writing store and a synthetic authority that NEVER
 * issues a revision. It can exercise the real authorizing/cancel/refusal states
 * without pretending to encode, save, or publish an authorized movie.
 */
@Composable
internal fun NativeMotionProductSmokeHost(wrapped: Boolean) {
    val english = UiLanguages.supported.first()
    var loadedVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { UiStrings.ensureLoaded(english); loadedVersion++ }
    val strings = remember(loadedVersion) { UiStrings(english) }
    val reject = remember { Channel<Unit>(Channel.CONFLATED) }
    val bridge = remember(wrapped) {
        if (wrapped) IosMotionHost.bridge().copy(
            artifactStoreFactory = { NoWriteSyntheticStore },
            deviceId = "synthetic-product-ui",
            videoDelivery = null,
        ) else null
    }
    val env = remember(bridge) {
        bridge?.let {
            WrappedMotionExportEnvironment(it, object : MotionExportAuthority {
                override suspend fun checkOwnerDesktopAccess() = MotionOwnerAccessResult.Authorized
                override suspend fun authorizeRevision(year: Int?, locale: String, script: MotionScript): MotionRevisionAuthorizationResult {
                    reject.receive()
                    return MotionRevisionAuthorizationResult.Offline
                }
                override suspend fun revalidateRevision(projectId: String, revision: Int) = MotionRevisionAuthorizationResult.Unauthorized
            })
        }
    }
    CompositionLocalProvider(LocalUiStrings provides strings) {
        TripventoryTheme {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Synthetic simulator fixture — no private history", modifier = Modifier.testTag("native-export-fixture"))
                    if (wrapped && bridge != null) {
                        val supports = bridge.encoder.capability.supportsLocalExport
                        Text(if (supports) "Native profile(s) available" else "Native profiles unavailable",
                            modifier = Modifier.testTag("wrapped-native-capability"))
                        OutlinedButton(onClick = { reject.trySend(Unit) },
                            modifier = Modifier.testTag("synthetic-refuse-revision")) {
                            Text("Synthetic server refusal")
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                        if (wrapped) {
                            val account = "synthetic-product-ui"
                            val input = remember { MobileVectorPlaybackFixtures.syntheticV1Input(account) }
                            var prefs by remember { mutableStateOf(WrappedVideoPreferences()) }
                            AccountScopedAchievements(account) {
                                WrappedVideoPanel(input, 2025, WrappedFormat.STORY_9_16, false, false,
                                    prefs, { prefs = it }, {}, accountNamespace = account, exportEnvironment = env,
                                    saveExportFile = { _, _, _, _ -> false })
                            }
                        } else {
                            val history = remember {
                                val from = TravelFilmPoint("Kraków", "Poland", "POL", latitude = 50.07, longitude = 19.8, code = "KRK")
                                val to = TravelFilmPoint("Frankfurt", "Germany", "DEU", latitude = 50.03, longitude = 8.57, code = "FRA")
                                TravelFilmHistory(films = mapOf(2025 to TravelFilmData(2025,
                                    listOf(TravelFilmLeg(TravelFilmKind.FLIGHT, from, to, distanceKm = 800.0)))))
                            }
                            TravelFilmPanel(history, 2025, periods = {}, saveFilmFile = { _, _ -> false })
                        }
                    }
                }
            }
        }
    }
}

/** Fail closed if a synthetic test accidentally reaches a write or publish. */
private object NoWriteSyntheticStore : MotionArtifactStore {
    override fun recover() = Unit
    override fun list(): List<MotionArtifact> = emptyList()
    override fun find(id: String): MotionArtifact? = null
    override fun stage(): String = error("No synthetic export output")
    override fun append(id: String, part: MotionArtifactPart, chunk: ByteArray): Unit = error("No synthetic export output")
    override fun publish(artifact: MotionArtifact): Unit = error("No synthetic export output")
    override fun discard(id: String): Unit = error("No synthetic export output")
    override fun delete(id: String): Unit = error("No synthetic export output")
    override fun read(id: String, part: MotionArtifactPart, offset: Long, length: Int): ByteArray = error("No synthetic export output")
}
