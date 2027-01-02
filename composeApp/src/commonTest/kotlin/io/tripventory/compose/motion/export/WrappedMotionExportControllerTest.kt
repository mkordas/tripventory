package io.tripventory.compose.motion.export

import io.tripventory.compose.motion.artifacts.MotionArtifact
import io.tripventory.compose.motion.artifacts.MotionArtifactFailure
import io.tripventory.compose.motion.artifacts.MotionArtifactLifecycle
import io.tripventory.compose.motion.artifacts.MotionArtifactPart
import io.tripventory.compose.motion.artifacts.MotionArtifactStore
import io.tripventory.compose.motion.artifacts.artifactFailure
import io.tripventory.compose.wrapped.WrappedMotionAssembler
import io.tripventory.compose.wrapped.WrappedMotionStory
import io.tripventory.shared.api.MotionProjectRevisionDto
import io.tripventory.shared.api.MotionRevisionStatus
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionProjectManifest
import io.tripventory.shared.domain.motion.MotionScript
import io.tripventory.shared.domain.motion.story.StoryDuration
import io.tripventory.shared.domain.wrapped.WrappedCountry
import io.tripventory.shared.domain.wrapped.WrappedCountryDefinition
import io.tripventory.shared.domain.wrapped.WrappedFlight
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedMotionCoverage
import io.tripventory.shared.domain.wrapped.WrappedReadCoverage
import io.tripventory.shared.domain.wrapped.WrappedTrip
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WrappedMotionExportControllerTest {

    private class InMemoryArtifactStore : MotionArtifactStore {
        private var seq = 0
        var closeCalls = 0
            private set
        var failDelete = false
        var deleteCalls = 0
            private set
        override fun close() { closeCalls++ }
        val staged = mutableMapOf<String, MutableMap<MotionArtifactPart, ByteArray>>()
        val published = mutableMapOf<String, Pair<MotionArtifact, Map<MotionArtifactPart, ByteArray>>>()

        override fun recover() {
            staged.clear()
        }

        override fun list(): List<MotionArtifact> = published.values.map { it.first }
        override fun find(id: String): MotionArtifact? = published[id]?.first

        override fun stage(): String {
            val id = "artifact-${++seq}"
            staged[id] = mutableMapOf()
            return id
        }

        override fun append(id: String, part: MotionArtifactPart, chunk: ByteArray) {
            val dir = staged[id] ?: artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
            val prev = dir[part] ?: ByteArray(0)
            dir[part] = prev + chunk
        }

        override fun publish(artifact: MotionArtifact) {
            val dir = staged.remove(artifact.id) ?: artifactFailure(MotionArtifactFailure.INVALID_OUTPUT)
            published[artifact.id] = artifact to dir.toMap()
        }

        override fun discard(id: String) {
            staged.remove(id)
        }

        override fun delete(id: String) {
            deleteCalls++
            if (failDelete) artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
            published.remove(id)
        }

        override fun read(id: String, part: MotionArtifactPart, offset: Long, length: Int): ByteArray {
            val bytes = published[id]?.second?.get(part) ?: artifactFailure(MotionArtifactFailure.MISSING)
            val start = offset.toInt()
            if (start >= bytes.size) return ByteArray(0)
            return bytes.copyOfRange(start, minOf(start + length, bytes.size))
        }
    }

    private class FakeAuthority(
        var ownerAccess: MotionOwnerAccessResult = MotionOwnerAccessResult.Authorized,
        var authOverride: MotionRevisionAuthorizationResult? = null,
    ) : MotionExportAuthority {
        var lastAuthorizedScript: MotionScript? = null
        var lastAuthorizedRevision: MotionRevisionAuthorizationResult = MotionRevisionAuthorizationResult.Offline
        var ownerChecks = 0
        var ownerGate: CompletableDeferred<Unit>? = null
        var revalidateGate: CompletableDeferred<Unit>? = null
        var revalidationOverride: MotionRevisionAuthorizationResult? = null

        override suspend fun checkOwnerDesktopAccess(): MotionOwnerAccessResult {
            ownerChecks++
            val result = ownerAccess
            ownerGate?.await()
            return result
        }

        override suspend fun authorizeRevision(
            year: Int?,
            locale: String,
            script: MotionScript,
        ): MotionRevisionAuthorizationResult {
            lastAuthorizedScript = script
            authOverride?.let { return it }
            val dto = validRevisionDto(script)
            return verifyAuthorizedRevision(dto).also { lastAuthorizedRevision = it }
        }

        override suspend fun revalidateRevision(projectId: String, revision: Int): MotionRevisionAuthorizationResult {
            val result = revalidationOverride ?: authOverride ?: lastAuthorizedRevision
            revalidateGate?.await()
            return result
        }
    }

    private fun sampleStory(format: MotionFormat = MotionFormat.STORY_9_16, showGeography: Boolean = false): WrappedMotionStory {
        val input = WrappedInput(
            flights = listOf(
                WrappedFlight(2024, 5, "KRK", "FRA", distanceKm = 800.0),
                WrappedFlight(2025, 6, "KRK", "FRA", distanceKm = 800.0),
            ),
            countries = listOf(
                WrappedCountry("Poland", "2025-01-02", mapKey = "POL", flagEmoji = "🇵🇱"),
                WrappedCountry("France", "2024-01-02", mapKey = "FRA", flagEmoji = "🇫🇷"),
            ),
            countriesTotal = 195,
            trips = listOf(
                WrappedTrip("Trip 1", "CAR", 2025),
                WrappedTrip("Trip 2", "TRAIN", 2025),
            ),
            motionCoverage = WrappedMotionCoverage(
                timedFlights = WrappedReadCoverage.CACHED,
                countries = WrappedReadCoverage.CACHED,
                countryDefinition = WrappedCountryDefinition(setOf("UN"), true, false, 360, false),
                trips = WrappedReadCoverage.CACHED,
            ),
            videoFlightCountsByYear = mapOf(2024 to 1L, 2025 to 1L),
            videoFlightDistancesByYear = mapOf(2024 to 800.0, 2025 to 800.0),
        )
        return WrappedMotionAssembler.story(
            input = input,
            year = 2025,
            locale = "en",
            duration = StoryDuration.SHORT_15S,
            format = format,
            showGeography = showGeography,
            atlasAvailable = true,
            atlasKeys = setOf("POL", "FRA"),
            currentYear = 2026,
        )
    }

    @Test
    fun controlsHiddenForNonOwnerAndNonDesktopPlatforms() = runTest {
        val nonOwnerEnv = WrappedMotionExportEnvironment(
            bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, FakeLocalMotionEncoder(), { InMemoryArtifactStore() }),
            authority = FakeAuthority(ownerAccess = MotionOwnerAccessResult.Denied),
        )
        val nonOwner = WrappedMotionExportController(this, nonOwnerEnv)
        nonOwner.syncAccount("user-1")
        assertFalse(nonOwner.state.value.visible)

        for (platform in listOf(MotionExportPlatformTarget.WEB, MotionExportPlatformTarget.ANDROID, MotionExportPlatformTarget.IOS)) {
            val env = WrappedMotionExportEnvironment(
                bridge = PlatformMotionExportBridge(
                    platform,
                    UnsupportedLocalMotionEncoder(platform, MotionExportUnavailableReason.PLATFORM_VECTOR_ONLY),
                ),
                authority = FakeAuthority(ownerAccess = MotionOwnerAccessResult.Authorized),
            )
            val controller = WrappedMotionExportController(this, env)
            controller.syncAccount("owner-1")
            assertFalse(controller.state.value.visible, "Export controls must stay hidden on $platform")
        }
    }

    private fun mobileController(
        scope: kotlinx.coroutines.CoroutineScope,
        platform: MotionExportPlatformTarget,
        capability: MotionLocalEncoderCapability = FakeLocalMotionEncoder.mobileTestCapability(platform),
        authority: MotionExportAuthority = FakeAuthority(),
        store: InMemoryArtifactStore = InMemoryArtifactStore(),
        videoDelivery: MotionVideoDelivery? = null,
    ) = WrappedMotionExportController(
        scope,
        WrappedMotionExportEnvironment(
            bridge = PlatformMotionExportBridge(
                platform, FakeLocalMotionEncoder(capability = capability, steps = 3), { store },
                artifactLifecycleSupported = true, videoDelivery = videoDelivery,
            ),
            authority = authority,
        ),
    )

    @Test
    fun partialNativeProfileAvailabilityExplainsUnavailableSelectionAndRestoresSupportedFormat() = runTest {
        val capability = FakeLocalMotionEncoder.mobileTestCapability(MotionExportPlatformTarget.IOS).copy(
            supportedProfiles = listOf(MotionOutputProfile.NATIVE_PORTRAIT_4_5),
        )
        val controller = mobileController(this, MotionExportPlatformTarget.IOS, capability)
        controller.syncAccount("owner-1")
        val story = sampleStory(MotionFormat.STORY_9_16)
        controller.updateSelection(story, MotionFormat.STORY_9_16)
        assertTrue(controller.state.value.visible)
        assertEquals(MotionExportUnavailableReason.ENCODER_UNAVAILABLE,
            assertIs<WrappedMotionExportJobPhase.Unsupported>(controller.state.value.phase).reason)
        assertFalse(controller.state.value.canStartRender)
        controller.updateSelection(sampleStory(MotionFormat.PORTRAIT_4_5), MotionFormat.PORTRAIT_4_5)
        assertEquals(WrappedMotionExportJobPhase.Idle, controller.state.value.phase)
        assertEquals(MotionOutputProfile.NATIVE_PORTRAIT_4_5, controller.state.value.profile)
        controller.setLegacyResampleAccepted(true)
        assertTrue(controller.state.value.canStartRender)
        controller.updateSelection(story, MotionFormat.STORY_9_16)
        assertIs<WrappedMotionExportJobPhase.Unsupported>(controller.state.value.phase)
        assertFalse(controller.state.value.canStartRender)
        controller.close().join()
    }

    @Test
    fun mobileStreamCannotPublishAfterIdentitySwitchDuringLastWrite() = runTest {
        lateinit var controller: WrappedMotionExportController
        var published = false
        var switch = false
        val delivery = MotionVideoDelivery { _, _, copyTo ->
            copyTo {
                assertTrue(it.isNotEmpty())
                if (switch) controller.syncAccount("owner-2")
            }
            published = true
            true
        }
        controller = mobileController(this, MotionExportPlatformTarget.ANDROID, videoDelivery = delivery)
        controller.syncAccount("owner-1")
        val story = sampleStory()
        controller.updateSelection(story, MotionFormat.STORY_9_16)
        controller.setLegacyResampleAccepted(true)
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()
        assertTrue(controller.deliverArtifact(false) { _, _, _, _ -> error("unexpected byte array") })
        assertTrue(published)
        published = false
        switch = true
        assertFalse(controller.deliverArtifact(true) { _, _, _, _ -> error("unexpected byte array") })
        assertFalse(published)
    }

    @Test
    fun mobileExportIsOffUntilPlatformActivationAndThenSharesWithSaveFallback() = runTest {
        for (platform in listOf(MotionExportPlatformTarget.ANDROID, MotionExportPlatformTarget.IOS)) {
            val off = mobileController(
                this, platform,
                FakeLocalMotionEncoder.mobileTestCapability(platform, clearanceGranted = false),
            )
            off.syncAccount("owner-1")
            assertFalse(off.state.value.visible, "Activation flag off keeps $platform vector-only")
            assertIs<WrappedMotionExportJobPhase.Unsupported>(off.state.value.phase)

            val controller = mobileController(this, platform)
            controller.syncAccount("owner-1")
            assertTrue(controller.state.value.visible)
            assertTrue(controller.state.value.capability.isMobile)
            val story = sampleStory()
            controller.updateSelection(story, MotionFormat.STORY_9_16)
            controller.setLegacyResampleAccepted(true)
            controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
            advanceUntilIdle()
            val ready = assertIs<WrappedMotionExportJobPhase.Ready>(controller.state.value.phase)

            assertTrue(controller.deliverArtifact(share = false) { _, _, _, _ -> true })
            assertTrue(controller.state.value.exportedCopyDelivered)
            // No share target (e.g. Instagram not installed): copy kept, Save video remains available.
            assertFalse(controller.deliverArtifact(share = true) { _, _, _, _ -> false })
            assertEquals(ready, controller.state.value.phase)
            assertTrue(controller.state.value.shareUnavailableSaveFallback)
            assertFalse(controller.state.value.exportedCopyDelivered)

            assertTrue(controller.deliverArtifact(share = false) { _, mime, bytes, share ->
                assertEquals("video/mp4", mime)
                assertFalse(share)
                bytes.isNotEmpty()
            })
            assertTrue(controller.state.value.exportedCopyDelivered)
            assertFalse(controller.state.value.shareUnavailableSaveFallback)
        }
    }

    @Test
    fun mobileIdentitySwitchPurgesManagedCopyAndNonOwnerStaysHidden() = runTest {
        val store = InMemoryArtifactStore()
        val controller = mobileController(this, MotionExportPlatformTarget.ANDROID, store = store)
        controller.syncAccount("owner-1")
        val story = sampleStory()
        controller.updateSelection(story, MotionFormat.STORY_9_16)
        controller.setLegacyResampleAccepted(true)
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()
        assertIs<WrappedMotionExportJobPhase.Ready>(controller.state.value.phase)
        controller.syncAccount("other-user")
        assertTrue(store.published.isEmpty())

        val denied = mobileController(
            this, MotionExportPlatformTarget.IOS,
            authority = FakeAuthority(ownerAccess = MotionOwnerAccessResult.Denied),
        )
        denied.syncAccount("user-1")
        assertFalse(denied.state.value.visible)
    }

    @Test
    fun mobileDisabledEncoderStillErasesAndReconcilesPreviouslyPublishedArtifacts() = runTest {
        for (platform in listOf(MotionExportPlatformTarget.ANDROID, MotionExportPlatformTarget.IOS)) {
            val store = InMemoryArtifactStore()
            val journal = InMemoryMotionArtifactPurgeJournal()
            val authority = FakeAuthority()
            val active = FakeLocalMotionEncoder(FakeLocalMotionEncoder.mobileTestCapability(platform))
            val disabled = FakeLocalMotionEncoder(
                FakeLocalMotionEncoder.mobileTestCapability(platform, clearanceGranted = false),
            )
            fun host(encoder: FakeLocalMotionEncoder) = WrappedMotionExportController(
                this, WrappedMotionExportEnvironment(
                    PlatformMotionExportBridge(platform, encoder, { store }, artifactLifecycleSupported = true),
                    authority, purgeJournal = journal,
                ),
            )
            suspend fun publish(account: String) {
                val writer = host(active)
                writer.syncAccount(account)
                val story = sampleStory()
                writer.updateSelection(story, MotionFormat.STORY_9_16)
                writer.setLegacyResampleAccepted(true)
                writer.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
                advanceUntilIdle()
                assertIs<WrappedMotionExportJobPhase.Ready>(writer.state.value.phase)
                writer.close().join()
            }

            publish("owner-A")
            val original = store.published.values.single()
            // Explicit erasure must delete only its named owner, even before an account is mounted.
            val unrelated = original.first.copy(id = "unrelated", scope = original.first.scope.copy(accountId = "owner-B"))
            store.published[unrelated.id] = unrelated to original.second
            val checks = authority.ownerChecks
            val eraser = host(disabled)
            store.failDelete = true
            assertFailsWith<io.tripventory.compose.motion.artifacts.MotionArtifactException> {
                eraser.eraseAccount("owner-A")
            }
            assertEquals(setOf("owner-A"), journal.pending())
            assertEquals(2, store.published.size)
            assertFalse(eraser.state.value.visible)
            eraser.close().join()
            store.failDelete = false
            val retry = host(disabled)
            retry.syncAccount("owner-B")
            assertEquals(listOf("owner-B"), store.list().map { it.scope.accountId })
            assertTrue(journal.pending().isEmpty())
            assertFalse(retry.state.value.visible)
            assertIs<WrappedMotionExportJobPhase.Unsupported>(retry.state.value.phase)
            retry.syncAccount("owner-C")
            assertTrue(store.published.isEmpty())
            retry.close().join()
            assertEquals(checks, authority.ownerChecks)
            assertEquals(0, disabled.encodeCalls)

            publish("owner-A")
            val coldArtifact = store.published.values.single()
            val anotherForeign = coldArtifact.first.copy(
                id = "third-owner", scope = coldArtifact.first.scope.copy(accountId = "owner-C"),
            )
            store.published[anotherForeign.id] = anotherForeign to coldArtifact.second
            val coldChecks = authority.ownerChecks
            val coldSwitch = host(disabled)
            store.failDelete = true
            coldSwitch.syncAccount("owner-B")
            // Cold discovery, not explicit logout, must fence ALL foreign owners before deletion.
            assertEquals(setOf("owner-A", "owner-C"), journal.pending())
            assertEquals(2, store.published.size)
            assertFalse(coldSwitch.state.value.visible)
            assertEquals(
                MotionExportUnavailableReason.STORAGE_UNAVAILABLE,
                assertIs<WrappedMotionExportJobPhase.Unsupported>(coldSwitch.state.value.phase).reason,
            )
            coldSwitch.close().join()
            store.failDelete = false
            // Restarting as the earlier owner while encoding is still disabled must not resurrect its file.
            val oldOwner = host(disabled)
            oldOwner.syncAccount("owner-A")
            assertTrue(store.published.isEmpty())
            assertTrue(journal.pending().isEmpty())
            assertFalse(oldOwner.state.value.visible)
            oldOwner.close().join()
            assertEquals(coldChecks, authority.ownerChecks)
            assertEquals(0, disabled.encodeCalls)
        }
    }

    @Test
    fun mobileJournalWriteFailureBlocksDeletionAndActivationUntilSameProcessRetry() = runTest {
        val platform = MotionExportPlatformTarget.ANDROID
        val store = InMemoryArtifactStore()
        val backing = InMemoryMotionArtifactPurgeJournal()
        var failMark = false
        val journal = object : MotionArtifactPurgeJournal {
            override fun pending(): Set<String> = backing.pending()
            override fun mark(accountId: String) {
                if (failMark) error("test marker storage unavailable")
                backing.mark(accountId)
            }
            override fun clear(accountId: String) = backing.clear(accountId)
        }
        val authority = FakeAuthority()
        val active = FakeLocalMotionEncoder(FakeLocalMotionEncoder.mobileTestCapability(platform))
        val disabled = FakeLocalMotionEncoder(
            FakeLocalMotionEncoder.mobileTestCapability(platform, clearanceGranted = false),
        )
        fun host(encoder: FakeLocalMotionEncoder) = WrappedMotionExportController(
            this, WrappedMotionExportEnvironment(
                PlatformMotionExportBridge(platform, encoder, { store }, artifactLifecycleSupported = true),
                authority, purgeJournal = journal,
            ),
        )
        suspend fun publish(account: String) {
            val writer = host(active)
            writer.syncAccount(account)
            val story = sampleStory()
            writer.updateSelection(story, MotionFormat.STORY_9_16)
            writer.setLegacyResampleAccepted(true)
            writer.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
            advanceUntilIdle()
            assertIs<WrappedMotionExportJobPhase.Ready>(writer.state.value.phase)
            writer.close().join()
        }

        publish("owner-A")
        val checks = authority.ownerChecks
        val switch = host(disabled)
        switch.syncAccount("owner-A")
        val before = store.deleteCalls
        failMark = true
        switch.syncAccount("owner-B")
        assertFalse(switch.state.value.visible)
        assertEquals(
            MotionExportUnavailableReason.STORAGE_UNAVAILABLE,
            assertIs<WrappedMotionExportJobPhase.Unsupported>(switch.state.value.phase).reason,
        )
        assertEquals(before, store.deleteCalls, "Never delete committed bytes without a durable marker")
        assertEquals(1, store.published.size)
        assertTrue(journal.pending().isEmpty(), "A failed durable write must not be reported as persisted")
        assertEquals(checks, authority.ownerChecks)
        failMark = false
        switch.syncAccount("owner-A")
        assertTrue(store.published.isEmpty(), "The in-process marker must be retried before old-owner activation")
        assertFalse(switch.state.value.visible)
        switch.close().join()

        publish("owner-A")
        val eraser = host(disabled)
        failMark = true
        val beforeErase = store.deleteCalls
        assertFailsWith<IllegalStateException> { eraser.eraseAccount("owner-A") }
        assertEquals(beforeErase, store.deleteCalls)
        assertFalse(eraser.state.value.visible)
        assertEquals(1, store.published.size)
        failMark = false
        eraser.syncAccount("owner-A")
        assertTrue(store.published.isEmpty())
        assertTrue(journal.pending().isEmpty())
        assertFalse(eraser.state.value.visible)
        eraser.close().join()
        assertEquals(0, disabled.encodeCalls)
    }

    @Test
    fun neverActivatedMobileBridgeDoesNotOpenUnsupportedStorageOrAuthorize() = runTest {
        val platform = MotionExportPlatformTarget.ANDROID
        val authority = FakeAuthority()
        val encoder = UnsupportedLocalMotionEncoder(platform, MotionExportUnavailableReason.PLATFORM_VECTOR_ONLY)
        val journal = InMemoryMotionArtifactPurgeJournal()
        var opens = 0
        assertFailsWith<IllegalArgumentException> {
            PlatformMotionExportBridge(platform, FakeLocalMotionEncoder(FakeLocalMotionEncoder.mobileTestCapability(platform)))
        }
        val controller = WrappedMotionExportController(
            this, WrappedMotionExportEnvironment(
                PlatformMotionExportBridge(platform, encoder, { opens++; InMemoryArtifactStore() }),
                authority, purgeJournal = journal,
            ),
        )
        controller.syncAccount("owner-A")
        controller.eraseAccount("owner-A")
        controller.close().join()
        assertFalse(controller.state.value.visible)
        assertEquals(0, opens)
        assertEquals(0, authority.ownerChecks)
        assertTrue(journal.pending().isEmpty())
    }

    @Test
    fun desktopOwnerSees4k60SilentProfileResourcesAndHonestClearancePendingState() = runTest {
        val encoder = UnsupportedLocalMotionEncoder(
            MotionExportPlatformTarget.DESKTOP,
            MotionExportUnavailableReason.CLEARANCE_PENDING,
        )
        val env = WrappedMotionExportEnvironment(
            bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, encoder, { InMemoryArtifactStore() }),
            authority = FakeAuthority(ownerAccess = MotionOwnerAccessResult.Authorized),
        )
        val controller = WrappedMotionExportController(this, env)
        controller.syncAccount("owner-1")
        val story = sampleStory(MotionFormat.PORTRAIT_4_5)
        controller.updateSelection(story, MotionFormat.PORTRAIT_4_5)

        val s = controller.state.value
        assertTrue(s.visible)
        assertEquals(MotionOutputProfile.NATIVE_PORTRAIT_4_5, s.profile)
        assertEquals(2160, s.profile.width)
        assertEquals(2700, s.profile.height)
        assertEquals(60, s.profile.fps)
        assertTrue(s.profile.silent)
        assertFalse(s.capability.audioSupported)
        assertTrue(s.resourceEstimate.silentVideoOnly)
        assertTrue(s.resourceEstimate.estimatedPeakMemoryMiB > 0)
        assertFalse(s.canStartRender)
        val phase = assertIs<WrappedMotionExportJobPhase.Unsupported>(s.phase)
        assertEquals(MotionExportUnavailableReason.CLEARANCE_PENDING, phase.reason)
    }

    @Test
    fun legacyScriptRequiresExplicitChoiceAndNeverSilentlyDowngrades() = runTest {
        val store = InMemoryArtifactStore()
        val encoder = FakeLocalMotionEncoder()
        val authority = FakeAuthority()
        val env = WrappedMotionExportEnvironment(
            bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, encoder, { store }),
            authority = authority,
        )
        val controller = WrappedMotionExportController(this, env)
        controller.syncAccount("owner-1")
        val story = sampleStory(MotionFormat.STORY_9_16, showGeography = true)
        controller.updateSelection(story, MotionFormat.STORY_9_16)

        assertTrue(controller.state.value.needsLegacyResampleChoice)
        assertFalse(controller.state.value.canStartRender)
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        assertEquals(0, encoder.encodeCalls)
        val refused = assertIs<WrappedMotionExportJobPhase.Failed>(controller.state.value.phase)
        assertEquals(MotionExportFailureReason.LEGACY_CHOICE_REQUIRED, refused.reason)

        // Accepting the explicit 30->60 resampling disclosure enables 4K/60 export using the undecorated planner script.
        controller.setLegacyResampleAccepted(true)
        assertTrue(controller.state.value.canStartRender)
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()

        assertEquals(1, encoder.encodeCalls)
        assertEquals(story.plannerScript, authority.lastAuthorizedScript)
        assertNotEquals(story.script, story.plannerScript)
        val req = assertNotNull(encoder.lastRequest)
        assertEquals(MotionOutputProfile.NATIVE_STORY_9_16, req.profile)
        assertEquals(60, req.profile.fps)
        assertTrue(req.acceptLegacyResample)
        assertIs<WrappedMotionExportJobPhase.Ready>(controller.state.value.phase)
    }

    @Test
    fun renderPublishSevenDayRetentionShareDisclosureAndExplicitDelete() = runTest {
        val store = InMemoryArtifactStore()
        var now = 1_000_000L
        val encoder = FakeLocalMotionEncoder(steps = 3)
        val env = WrappedMotionExportEnvironment(
            bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, encoder, { store }),
            authority = FakeAuthority(),
            nowMs = { now },
        )
        val controller = WrappedMotionExportController(this, env)
        controller.syncAccount("owner-1")
        val story = sampleStory()
        controller.updateSelection(story, MotionFormat.STORY_9_16)
        controller.setLegacyResampleAccepted(true)
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()

        val ready = assertIs<WrappedMotionExportJobPhase.Ready>(controller.state.value.phase)
        assertEquals(now + MotionArtifactLifecycle.RETENTION_MS, ready.expiresAtMs)
        assertTrue(ready.fileName.endsWith(".mp4"))

        var deliveredName: String? = null
        var deliveredMime: String? = null
        var deliveredBytes: ByteArray? = null
        val ok = controller.deliverArtifact(share = true) { name, mime, bytes, _ ->
            deliveredName = name
            deliveredMime = mime
            deliveredBytes = bytes
            true
        }
        assertTrue(ok)
        assertEquals(ready.fileName, deliveredName)
        assertEquals("video/mp4", deliveredMime)
        assertTrue(deliveredBytes != null && deliveredBytes!!.isNotEmpty())
        assertTrue(controller.state.value.exportedCopyDelivered)

        // Explicit delete removes the managed local copy while disclosing external copies stay outside app control.
        controller.deleteManagedArtifact()
        assertIs<WrappedMotionExportJobPhase.Idle>(controller.state.value.phase)
        assertTrue(controller.state.value.deletedManagedCopy)
        assertTrue(store.published.isEmpty())
    }

    @Test
    fun evictedOrExpiredArtifactTransitionsHonestlyToEvictedState() = runTest {
        val store = InMemoryArtifactStore()
        var now = 500_000L
        val encoder = FakeLocalMotionEncoder()
        val env = WrappedMotionExportEnvironment(
            bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, encoder, { store }),
            authority = FakeAuthority(),
            nowMs = { now },
        )
        val controller = WrappedMotionExportController(this, env)
        controller.syncAccount("owner-1")
        val story = sampleStory()
        controller.updateSelection(story, MotionFormat.STORY_9_16)
        controller.setLegacyResampleAccepted(true)
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()

        val ready = assertIs<WrappedMotionExportJobPhase.Ready>(controller.state.value.phase)
        // Simulate OS/quota eviction removing the managed file.
        store.published.remove(ready.artifactId)
        val delivered = controller.deliverArtifact(share = false) { _, _, _, _ -> true }
        assertFalse(delivered)
        assertIs<WrappedMotionExportJobPhase.Evicted>(controller.state.value.phase)

        // Re-render and advance past 7-day retention -> expired/evicted honestly.
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()
        assertIs<WrappedMotionExportJobPhase.Ready>(controller.state.value.phase)
        now += MotionArtifactLifecycle.RETENTION_MS + 1L
        controller.verifyManagedArtifactPresent()
        assertIs<WrappedMotionExportJobPhase.Evicted>(controller.state.value.phase)
    }

    @Test
    fun cancelMidRenderDiscardsStagedOutputAndRetryRecoversAfterRetryableFailure() = runTest {
        val store = InMemoryArtifactStore()
        val gate = CompletableDeferred<Unit>()
        val cancellingEncoder = FakeLocalMotionEncoder(
            steps = 4,
            onStep = { step -> if (step == 2) gate.await() },
        )
        val envCancel = WrappedMotionExportEnvironment(
            bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, cancellingEncoder, { store }),
            authority = FakeAuthority(),
        )
        val cancelController = WrappedMotionExportController(this, envCancel)
        cancelController.syncAccount("owner-1")
        val story = sampleStory()
        cancelController.updateSelection(story, MotionFormat.STORY_9_16)
        cancelController.setLegacyResampleAccepted(true)
        cancelController.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        runCurrent()

        assertIs<WrappedMotionExportJobPhase.Rendering>(cancelController.state.value.phase)
        cancelController.cancelRender()
        advanceUntilIdle()
        assertIs<WrappedMotionExportJobPhase.Cancelled>(cancelController.state.value.phase)
        assertTrue(store.staged.isEmpty())
        assertTrue(store.published.isEmpty())

        // Retryable failure followed by explicit retry succeeds.
        val retryEncoder = FakeLocalMotionEncoder(failBeforeSuccess = 1, failureRetryable = true)
        val retryController = WrappedMotionExportController(
            this,
            WrappedMotionExportEnvironment(
                bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, retryEncoder, { store }),
                authority = FakeAuthority(),
            ),
        )
        retryController.syncAccount("owner-1")
        retryController.updateSelection(story, MotionFormat.STORY_9_16)
        retryController.setLegacyResampleAccepted(true)
        retryController.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()

        val failed = assertIs<WrappedMotionExportJobPhase.Failed>(retryController.state.value.phase)
        assertTrue(failed.retryable)
        assertTrue(retryController.state.value.canRetry)

        retryController.startRender(story, 2025, "en", MotionFormat.STORY_9_16, isRetry = true)
        advanceUntilIdle()
        assertIs<WrappedMotionExportJobPhase.Ready>(retryController.state.value.phase)
        assertEquals(2, retryEncoder.encodeCalls)
    }

    @Test
    fun offlineAndStaleManifestBlockRenderWithNoCloudFallback() = runTest {
        val store = InMemoryArtifactStore()
        val encoder = FakeLocalMotionEncoder()
        val authority = FakeAuthority(authOverride = MotionRevisionAuthorizationResult.Offline)
        val controller = WrappedMotionExportController(
            this,
            WrappedMotionExportEnvironment(
                bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, encoder, { store }),
                authority = authority,
            ),
        )
        controller.syncAccount("owner-1")
        val story = sampleStory()
        controller.updateSelection(story, MotionFormat.STORY_9_16)
        controller.setLegacyResampleAccepted(true)
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()

        assertEquals(0, encoder.encodeCalls)
        assertIs<WrappedMotionExportJobPhase.Offline>(controller.state.value.phase)

        // Tampered manifest hash is rejected by verifyAuthorizedRevision.
        val validDto = validRevisionDto(story.plannerScript!!)
        assertIs<MotionRevisionAuthorizationResult.Authorized>(verifyAuthorizedRevision(validDto))
        assertIs<MotionRevisionAuthorizationResult.InvalidManifest>(
            verifyAuthorizedRevision(validDto.copy(manifestHash = "0".repeat(64))),
        )
        assertIs<MotionRevisionAuthorizationResult.StaleFacts>(
            verifyAuthorizedRevision(validDto.copy(status = MotionRevisionStatus.FACTS_CHANGED, manifestHash = null)),
        )
        assertIs<MotionRevisionAuthorizationResult.StaleRules>(
            verifyAuthorizedRevision(validDto.copy(status = MotionRevisionStatus.RULES_CHANGED, manifestHash = null)),
        )
        assertIs<MotionRevisionAuthorizationResult.Superseded>(
            verifyAuthorizedRevision(validDto.copy(status = MotionRevisionStatus.SUPERSEDED, manifestHash = null)),
        )
    }

    @Test
    fun identitySwitchAndAccountDeletionPurgeManagedArtifactsAndResetState() = runTest {
        val store = InMemoryArtifactStore()
        val encoder = FakeLocalMotionEncoder()
        val controller = WrappedMotionExportController(
            this,
            WrappedMotionExportEnvironment(
                bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, encoder, { store }),
                authority = FakeAuthority(),
            ),
        )
        controller.syncAccount("owner-A")
        val story = sampleStory()
        controller.updateSelection(story, MotionFormat.STORY_9_16)
        controller.setLegacyResampleAccepted(true)
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()
        assertEquals(1, store.published.size)

        // Switching identity purges previous account's managed artifacts.
        controller.syncAccount("owner-B")
        assertTrue(store.published.isEmpty())
        assertIs<WrappedMotionExportJobPhase.Idle>(controller.state.value.phase)

        // Render for owner-B, with a new explicit legacy disclosure choice, then erase.
        controller.updateSelection(story, MotionFormat.STORY_9_16)
        controller.setLegacyResampleAccepted(true)
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()
        assertEquals(1, store.published.size)

        controller.onAccountDeletedOrLoggedOut()
        assertTrue(store.published.isEmpty())
        assertFalse(controller.state.value.visible)
    }

    @Test
    fun accountSwitchHidesImmediatelyAndIgnoresOldOwnerAuthorization() = runTest {
        val authority = FakeAuthority()
        val gate = CompletableDeferred<Unit>()
        authority.ownerGate = gate
        val controller = WrappedMotionExportController(this, WrappedMotionExportEnvironment(
            PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, FakeLocalMotionEncoder(), { InMemoryArtifactStore() }),
            authority,
        ))
        val first = launch { controller.syncAccount("owner-A") }
        runCurrent()
        authority.ownerAccess = MotionOwnerAccessResult.Denied
        val second = launch { controller.syncAccount("user-B") }
        runCurrent()
        assertFalse(controller.state.value.visible)
        gate.complete(Unit)
        first.join()
        second.join()
        assertFalse(controller.state.value.visible)
        assertEquals(MotionOwnerAccessResult.Denied, controller.state.value.ownerAccess)
    }

    @Test
    fun cancelledRenderOwnsSlotUntilCleanupAndCannotPublishIntoNewSelection() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = InMemoryArtifactStore()
        val encoder = FakeLocalMotionEncoder(onStep = { step ->
            if (step == 2) withContext(NonCancellable) { gate.await() }
        })
        val controller = WrappedMotionExportController(this, WrappedMotionExportEnvironment(
            PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, encoder, { store }), FakeAuthority(),
        ))
        controller.syncAccount("owner")
        val original = sampleStory()
        val revised = sampleStory(MotionFormat.PORTRAIT_4_5)
        controller.updateSelection(original, MotionFormat.STORY_9_16)
        controller.setLegacyResampleAccepted(true)
        controller.startRender(original, 2025, "en", MotionFormat.STORY_9_16)
        runCurrent()
        assertIs<WrappedMotionExportJobPhase.Rendering>(controller.state.value.phase)
        controller.cancelRender()
        controller.updateSelection(revised, MotionFormat.PORTRAIT_4_5)
        assertTrue(controller.state.value.renderBusy)
        controller.startRender(revised, 2025, "en", MotionFormat.PORTRAIT_4_5)
        assertEquals(1, encoder.encodeCalls)
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(controller.state.value.renderBusy)
        assertIs<WrappedMotionExportJobPhase.Idle>(controller.state.value.phase)
        assertTrue(store.staged.isEmpty() && store.published.isEmpty())
        controller.setLegacyResampleAccepted(true)
        controller.startRender(revised, 2025, "en", MotionFormat.PORTRAIT_4_5)
        advanceUntilIdle()
        assertEquals(2, encoder.encodeCalls)
        assertIs<WrappedMotionExportJobPhase.Ready>(controller.state.value.phase)
    }

    @Test
    fun deliveryRevalidatesExactRevisionAndCannotCrossIdentityOrSelection() = runTest {
        val authority = FakeAuthority()
        val store = InMemoryArtifactStore()
        val controller = WrappedMotionExportController(this, WrappedMotionExportEnvironment(
            PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, FakeLocalMotionEncoder(), { store }), authority,
        ))
        val story = sampleStory()
        controller.syncAccount("owner-A")
        controller.updateSelection(story, MotionFormat.STORY_9_16)
        controller.setLegacyResampleAccepted(true)
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()
        assertIs<WrappedMotionExportJobPhase.Ready>(controller.state.value.phase)
        val gate = CompletableDeferred<Unit>()
        authority.revalidateGate = gate
        var delivered = 0
        val pending = async { controller.deliverArtifact(share = true) { _, _, _, _ -> delivered++; true } }
        runCurrent()
        controller.syncAccount("owner-B")
        gate.complete(Unit)
        assertFalse(pending.await())
        assertEquals(0, delivered)
        assertTrue(store.published.isEmpty())

        controller.updateSelection(story, MotionFormat.STORY_9_16)
        controller.setLegacyResampleAccepted(true)
        controller.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()
        assertIs<WrappedMotionExportJobPhase.Ready>(controller.state.value.phase)
        authority.revalidationOverride = MotionRevisionAuthorizationResult.StaleFacts
        assertFalse(controller.deliverArtifact(share = false) { _, _, _, _ -> delivered++; true })
        assertEquals(0, delivered)
        assertTrue(store.published.isEmpty())
        assertEquals(MotionExportFailureReason.STALE_FACTS,
            assertIs<WrappedMotionExportJobPhase.Failed>(controller.state.value.phase).reason)
    }

    @Test
    fun selfConsistentServerRevisionCannotSubstituteAnotherStoryOrApproval() {
        val wanted = validRevisionDto(sampleStory().plannerScript!!)
        val other = validRevisionDto(sampleStory(MotionFormat.PORTRAIT_4_5).plannerScript!!)
        val valid = verifyAuthorizedRevision(wanted)
        val substituted = verifyAuthorizedRevision(other)
        assertIs<MotionRevisionAuthorizationResult.Authorized>(substituted)
        assertEquals(valid, bindRequestedMotionRevision(valid, wanted.scriptHash, wanted.approvedFactsHash))
        assertEquals(MotionRevisionAuthorizationResult.InvalidManifest,
            bindRequestedMotionRevision(substituted, wanted.scriptHash, wanted.approvedFactsHash))
        assertEquals(MotionRevisionAuthorizationResult.InvalidManifest,
            bindRequestedMotionRevision(valid, wanted.scriptHash, "different-approval"))
        assertIs<MotionRevisionAuthorizationResult.Superseded>(
            verifyAuthorizedRevision(wanted.copy(currentRevision = wanted.revision + 1)),
        )
    }

    @Test
    fun appOwnedStoreSurvivesNavigationAndClosesOnceButPurgesOnOffscreenIdentityChange() = runTest {
        val store = InMemoryArtifactStore()
        var openCalls = 0
        val bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, FakeLocalMotionEncoder(), {
            openCalls++
            store
        })
        val authority = FakeAuthority()
        val host = WrappedMotionExportController(this, WrappedMotionExportEnvironment(bridge, authority))
        host.syncAccount("owner-A")
        val story = sampleStory()
        host.updateSelection(story, MotionFormat.STORY_9_16)
        host.setLegacyResampleAccepted(true)
        host.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()
        assertTrue(host.belongsToAccount("owner-A"))
        assertFalse(host.belongsToAccount("owner-B"))
        val ready = assertIs<WrappedMotionExportJobPhase.Ready>(host.state.value.phase)

        // Leaving Wrapped only cancels an active render; the app host remains alive.
        host.cancelRender()
        assertEquals(ready, host.state.value.phase)
        assertEquals(1, openCalls)
        assertEquals(1, store.published.size)
        assertEquals(0, store.closeCalls)

        // Closing the app normally releases its exclusive lease without erasing valid files.
        host.close().join()
        host.close().join()
        assertEquals(1, store.closeCalls)
        assertEquals(1, store.published.size)
        assertFalse(host.belongsToAccount("owner-A"))

        // Cold start plus a different, non-owner account reconciles previous files.
        val nextHost = WrappedMotionExportController(this, WrappedMotionExportEnvironment(
            bridge, FakeAuthority(ownerAccess = MotionOwnerAccessResult.Denied),
        ))
        nextHost.syncAccount("owner-B")
        assertTrue(store.published.isEmpty())
        assertFalse(nextHost.state.value.visible)
        assertEquals(2, openCalls)
        nextHost.close().join()
        assertEquals(2, store.closeCalls)
    }

    @Test
    fun coldErasureFailureLeavesTombstoneAndSameAccountRetryPurgesBeforeAccess() = runTest {
        val store = InMemoryArtifactStore()
        val journal = InMemoryMotionArtifactPurgeJournal()
        val bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, FakeLocalMotionEncoder(), { store })
        val authority = FakeAuthority()
        val writer = WrappedMotionExportController(this, WrappedMotionExportEnvironment(bridge, authority, purgeJournal = journal))
        writer.syncAccount("owner-A")
        val story = sampleStory()
        writer.updateSelection(story, MotionFormat.STORY_9_16)
        writer.setLegacyResampleAccepted(true)
        writer.startRender(story, 2025, "en", MotionFormat.STORY_9_16)
        advanceUntilIdle()
        assertEquals(1, store.published.size)
        writer.close().join()

        // No Wrapped screen/session is mounted on the cold cleanup controller.
        val eraser = WrappedMotionExportController(this, WrappedMotionExportEnvironment(bridge, authority, purgeJournal = journal))
        store.failDelete = true
        assertFailsWith<io.tripventory.compose.motion.artifacts.MotionArtifactException> {
            eraser.eraseAccount("owner-A")
        }
        assertEquals(setOf("owner-A"), journal.pending())
        assertFalse(eraser.state.value.visible)
        assertEquals(1, store.published.size)
        eraser.close().join()

        // A later authenticated contact of the SAME identity must not resurrect the old copy.
        store.failDelete = false
        val retry = WrappedMotionExportController(this, WrappedMotionExportEnvironment(bridge, authority, purgeJournal = journal))
        retry.syncAccount("owner-A")
        assertTrue(retry.state.value.visible)
        assertTrue(journal.pending().isEmpty())
        assertTrue(store.published.isEmpty())
        retry.close().join()
    }

    @Test
    fun offlineOwnerCheckCanBeRetriedOnMountWithoutOpeningAnotherStore() = runTest {
        val store = InMemoryArtifactStore()
        var opens = 0
        val authority = FakeAuthority(ownerAccess = MotionOwnerAccessResult.Offline)
        val bridge = PlatformMotionExportBridge(MotionExportPlatformTarget.DESKTOP, FakeLocalMotionEncoder(), { opens++; store })
        val host = WrappedMotionExportController(this, WrappedMotionExportEnvironment(bridge, authority))
        host.syncAccount("owner")
        assertFalse(host.state.value.visible)
        assertEquals(1, opens)
        authority.ownerAccess = MotionOwnerAccessResult.Authorized
        host.syncAccount("owner")
        assertTrue(host.state.value.visible)
        assertEquals(1, opens)
        host.close().join()
    }

    companion object {
        fun validRevisionDto(script: MotionScript): MotionProjectRevisionDto {
            val scriptJson = MotionCanonical.toCanonicalJson(script)
            val scriptHash = MotionCanonical.hash(script)
            val snapshot = io.tripventory.shared.domain.motion.MotionFactSnapshot(
                purpose = io.tripventory.shared.domain.motion.MotionPurpose.PERSONAL_PRIVATE,
                locale = script.locale,
                privacy = io.tripventory.shared.domain.motion.MotionPrivacyPolicy(),
                facts = emptyList(),
            )
            val canonicalFacts = MotionFactValidator.canonicalJson(snapshot)
            val canonicalFactsHash = MotionFactValidator.hash(snapshot)
            val projectId = "00000000-0000-4000-8000-000000000515"
            val manifestHash = MotionProjectManifest.hash(
                projectId = projectId,
                revision = 1,
                scriptHash = scriptHash,
                factsHash = canonicalFactsHash,
                approvedFactsHash = canonicalFactsHash,
                timeZonePolicy = "UTC",
                rulesVersion = "rules-v1",
                catalogueVersion = "catalogue-2026.12",
                format = script.format,
            )
            return MotionProjectRevisionDto(
                projectId = projectId,
                revision = 1,
                currentRevision = 1,
                status = MotionRevisionStatus.CURRENT,
                createdAt = "2026-12-25T00:00:00Z",
                script = scriptJson,
                scriptHash = scriptHash,
                facts = canonicalFacts,
                factsHash = canonicalFactsHash,
                approvedFactsHash = canonicalFactsHash,
                timeZonePolicy = "UTC",
                rulesVersion = "rules-v1",
                catalogueVersion = "catalogue-2026.12",
                manifestHash = manifestHash,
            )
        }
    }
}
