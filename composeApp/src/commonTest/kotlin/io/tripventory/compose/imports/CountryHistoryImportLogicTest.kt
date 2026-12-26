package io.tripventory.compose.imports

import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.countryprofile.parseTravellerDirectory
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import io.tripventory.shared.api.CountryHistoryEntryDto
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.MutationStream
import io.tripventory.shared.offline.streamOf
import kotlinx.serialization.json.Json
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import com.russhwolf.settings.Settings
import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.compose.retryPendingOfflineWork
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.api.CountryHistoryProposalDto
import io.tripventory.shared.api.CountryCandidateDto
import io.tripventory.shared.api.CountryProgressDto
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.coroutines.delay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.launch

class CountryHistoryImportLogicTest {
    @Test
    fun `country draft cannot report durable save on refused storage`() = runTest {
        val settings = object : Settings by MapSettings() {
            override fun putString(key: String, value: String) = error("synthetic quota refusal")
        }
        val cache = OfflineReadCache(settings, "draft-account")
        val draft = CountryDraft(cache)
        draft.input = TextFieldValue("Fiji")
        assertTrue(draft.persist() != LocalWriteResult.Stored)
        assertTrue(draft.storageResult != LocalWriteResult.Stored)
        assertEquals("Fiji", draft.input.text)
    }

    @Test
    fun `optimistic draft write followed by provider failure never leaves Stored status`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var failFlush = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { if (failFlush) error("synthetic asynchronous storage failure") }
        }
        val cache = OfflineReadCache(storage, "draft-account")
        val draft = CountryDraft(cache)
        draft.input = TextFieldValue("Fiji")
        assertEquals(LocalWriteResult.Stored, draft.persist())
        storage.failFlush = true
        draft.input = TextFieldValue("Japan")
        assertTrue(draft.persist() is LocalWriteResult.Failed)
        assertTrue(draft.storageResult is LocalWriteResult.Failed)
        assertEquals("Japan", draft.input.text)
    }

    @Test
    fun `country denial persists across restart and never erases device drafts`() = runTest {
        val settings = MapSettings()
        val cache = OfflineReadCache(settings, "country-account")
        val serializer = ListSerializer(CountryHistoryProposalDto.serializer())
        val local = CountryHistoryProposalDto("local:draft", CountryCandidateDto("map:POL", "Poland", "PL"), "UNKNOWN", null, null)
        val remote = local.copy(id = "server")
        cache.save(OfflineReadCache.KEY_COUNTRY_HISTORY_PROPOSALS, serializer, listOf(local, remote))
        val storage = CountryMemoryHistoryStorage(cache)
        assertEquals(listOf(local), storage.localRows())
        assertTrue(storage.serverRows().isEmpty(), "legacy private rows are never offline fallback")
        storage.replace(listOf(local, remote), requireStorage = true)
        val access = CountryMemoryReadAccess(cache)
        val scope = CountryMemoryReadAccess.PROPOSALS
        assertTrue(access.reject(scope, access.begin(scope)))
        assertTrue(access.denied)
        val restarted = OfflineReadCache(settings, "country-account")
        val reopenedAccess = CountryMemoryReadAccess(restarted)
        val reopenedStorage = CountryMemoryHistoryStorage(restarted)
        assertTrue(reopenedAccess.denied)
        assertTrue(reopenedStorage.serverRows().isEmpty())
        assertEquals(listOf(local), reopenedStorage.localRows())
        // A stale successful response cannot clear a newer denial.
        val stale = reopenedAccess.begin(scope)
        assertTrue(reopenedAccess.reject(scope, reopenedAccess.begin(scope)))
        assertFalse(reopenedAccess.grant(scope, stale))
        assertTrue(reopenedAccess.denied)
        val progressScope = CountryMemoryReadAccess.PROGRESS
        assertTrue(reopenedAccess.reject(progressScope, reopenedAccess.begin(progressScope)))
        assertTrue(reopenedAccess.grant(scope, reopenedAccess.begin(scope)))
        assertTrue(reopenedAccess.denied)
        assertTrue(reopenedStorage.serverRows().isEmpty())
        assertTrue(reopenedAccess.grantProgress(reopenedAccess.begin(progressScope), CountryProgressDto(0, emptyList(), emptyList())))
        assertTrue(reopenedAccess.denied, "independent grants cannot bypass the route's paired recovery")
        val route = CountryMemoryReadAccess.ROUTE
        assertTrue(reopenedAccess.grant(route, reopenedAccess.begin(route)))
        assertFalse(reopenedAccess.denied)
        reopenedStorage.replace(listOf(local, remote), requireStorage = true)
        assertEquals(listOf(remote), reopenedStorage.serverRows())
        assertEquals(listOf(local), reopenedStorage.localRows())
    }

    @Test
    fun `marker write refusal evicts server suggestions without touching local drafts`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var failMarkers = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                if (failMarkers && key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) error("marker storage failed")
                values[key] = value
            }
            override fun remove(key: String) { values.remove(key) }
        }
        val cache = OfflineReadCache(storage, "country-account")
        val history = CountryMemoryHistoryStorage(cache)
        val local = CountryHistoryProposalDto("local:draft", CountryCandidateDto("map:POL", "Poland", "PL"), "UNKNOWN", null, null)
        history.replace(listOf(local, local.copy(id = "server")), requireStorage = true)
        storage.failMarkers = true
        val access = CountryMemoryReadAccess(cache)
        val scope = CountryMemoryReadAccess.PROPOSALS
        assertTrue(access.reject(scope, access.begin(scope)))
        assertTrue(access.denied)
        val restarted = CountryMemoryHistoryStorage(OfflineReadCache(storage, "country-account"))
        assertTrue(restarted.serverRows().isEmpty())
        assertEquals(listOf(local), restarted.localRows())
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `offline queue waits for connectivity before retrying`() = runTest {
        val first = PendingMutation("00000000-0000-0000-0000-000000000001", MEMORY, "{}", createdAtEpochMillis = 1)
        val queue = MutableStateFlow(listOf(first))
        val disconnected = MutableStateFlow(true)
        var sends = 0
        backgroundScope.launch { retryPendingOfflineWork(queue, disconnected) { sends++; queue.value = emptyList() } }
        runCurrent()
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(0, sends)
        disconnected.value = false
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(1, sends)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `acknowledging one queued mutation cannot cancel active sync`() = runTest {
        val first = PendingMutation("00000000-0000-0000-0000-000000000001", MEMORY, "{}", createdAtEpochMillis = 1)
        val second = first.copy(clientMutationId = "00000000-0000-0000-0000-000000000002")
        val queue = MutableStateFlow(listOf(first, second))
        var completed = false
        backgroundScope.launch {
            retryPendingOfflineWork(queue, MutableStateFlow(false)) {
                queue.value = listOf(second)
                delay(1_000)
                queue.value = emptyList()
                completed = true
            }
        }
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertFalse(completed)
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(completed)
        assertTrue(queue.value.isEmpty())
    }

    @Test
    fun `country route rejects stale projection even when shared progress is independently regranted`() = runTest {
        val cache = OfflineReadCache(MapSettings(), "country-account")
        val access = CountryMemoryReadAccess(cache)
        val progress = CountryMemoryReadAccess.PROGRESS
        val before = cache.privateReadRevocations.value
        val dto = CountryProgressDto(7, emptyList(), emptyList())
        assertEquals(LocalWriteResult.Stored, cache.save(progress, CountryProgressDto.serializer(), dto))
        assertTrue(cache.resolvePrivateRead(progress, cache.beginPrivateRead(progress), false, listOf(progress)))
        assertTrue(cache.save(progress, CountryProgressDto.serializer(), dto) is LocalWriteResult.Failed)
        assertNull(cache.load(progress, CountryProgressDto.serializer()))
        assertTrue(cache.grantCountryProgress(cache.beginPrivateRead(progress), dto))
        assertFalse(access.denied)
        assertFalse(access.projectionCurrent(before), "an unrelated grant cannot resurrect the retained pair")
        assertTrue(access.projectionCurrent(cache.privateReadRevocations.value))
        cache.clearAll()
        assertFalse(access.accountCurrent)
        assertTrue(access.denied)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `general retry preserves non-roadtrip pending lanes and leaves historical draft retry separate`() = runTest {
        val first = PendingMutation("00000000-0000-0000-0000-000000000001", "FLIGHT_MANUAL_CREATE", "{}", createdAtEpochMillis = 1)
        val queue = MutableStateFlow(listOf(first.copy(mutationType = io.tripventory.shared.offline.QueuedPastTrips.MUTATION_TYPE)))
        val sent = mutableListOf<String>()
        backgroundScope.launch { retryPendingOfflineWork(queue, MutableStateFlow(false)) {
            sent += queue.value.first().mutationType
            queue.value = emptyList()
        } }
        runCurrent(); advanceTimeBy(120_000); runCurrent()
        assertTrue(sent.isEmpty(), "historical trip drafts retain their dedicated retry driver")
        val types = listOf("FLIGHT_MANUAL_CREATE", "VISIT_CREATE", "COUNTRY_MEMORY", "COUNTRY_PREFERENCES_UPDATE", "ROAD_TRIP_TRACK_APPEND")
        for (type in types) {
            queue.value = listOf(first.copy(mutationType = type))
            runCurrent(); advanceTimeBy(15_000); runCurrent()
        }
        assertEquals(types, sent)
        queue.value = listOf(first.copy(state = io.tripventory.shared.offline.MutationState.CONFLICT, conflictMessage = "review"))
        runCurrent(); advanceTimeBy(120_000); runCurrent()
        assertEquals(types, sent)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `superseded paired denial persists both markers and evicts both private sources before restart`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var holdNextFlush = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() {
                if (holdNextFlush) {
                    holdNextFlush = false
                    entered.complete(Unit)
                    release.await()
                }
            }
        }
        val cache = OfflineReadCache(storage, "paired-race")
        val access = CountryMemoryReadAccess(cache)
        val progress = CountryMemoryReadAccess.PROGRESS
        val proposals = CountryMemoryReadAccess.PROPOSALS
        val serializer = ListSerializer(CountryHistoryProposalDto.serializer())
        val local = CountryHistoryProposalDto("local:draft", CountryCandidateDto("map:POL", "Poland", "PL"), "UNKNOWN", null, null)
        val remote = local.copy(id = "server")
        assertTrue(CountryMemoryHistoryStorage(cache).replace(listOf(local, remote), requireStorage = true))
        val dto = CountryProgressDto(7, emptyList(), emptyList())
        cache.save(progress, CountryProgressDto.serializer(), dto)
        storage.holdNextFlush = true
        val blocker = async { cache.resolvePrivateRead("unrelated", cache.beginPrivateRead("unrelated"), false) }
        entered.await()
        val denial = async { access.reject(progress, access.begin(progress)) }
        runCurrent()
        assertTrue(access.denied)
        assertNull(cache.load(progress, CountryProgressDto.serializer()))
        assertNull(cache.load(proposals, serializer), "sibling private payload is removed before waiting for marker lock")
        access.begin(progress) // superseding read has not yet resolved, and cannot undo the prior refusal
        release.complete(Unit)
        assertTrue(blocker.await())
        assertFalse(denial.await(), "the superseded call does not claim a current result")
        val restarted = OfflineReadCache(storage, "paired-race")
        assertTrue(restarted.privateReadDenied(progress))
        assertTrue(restarted.privateReadDenied(CountryMemoryReadAccess.ROUTE))
        assertNull(restarted.load(progress, CountryProgressDto.serializer()))
        assertNull(restarted.load(proposals, serializer))
        assertEquals(listOf(local), CountryMemoryHistoryStorage(restarted).localRows())
    }

    @Test
    fun `old draft cannot repopulate its cache after account erasure`() = runTest {
        val cache = OfflineReadCache(MapSettings(), "erased-draft")
        val draft = CountryDraft(cache)
        draft.input = TextFieldValue("Fiji")
        assertEquals(LocalWriteResult.Stored, draft.persist())
        cache.clearAll()
        draft.input = TextFieldValue("Japan")
        assertTrue(draft.persist() is LocalWriteResult.Failed)
        assertTrue(draft.storageResult is LocalWriteResult.Failed)
        assertNull(cache.load(OfflineReadCache.KEY_COUNTRY_DRAFT, CountryHistoryEntryDto.serializer()))
        val newDraft = CountryDraft(cache)
        newDraft.input = TextFieldValue("Italy")
        assertEquals(LocalWriteResult.Stored, newDraft.persist())
        assertTrue(draft.persist() is LocalWriteResult.Failed)
        assertEquals("Italy", cache.load(OfflineReadCache.KEY_COUNTRY_DRAFT, CountryHistoryEntryDto.serializer())?.name)
    }

    @Test
    fun `country memories have their own explore route`() {
        val route = AppRoute.Explore("country-memories")
        assertEquals("#/explore/country-memories", AppRoutes.toHash(route))
        assertEquals(route, AppRoutes.parse(AppRoutes.toHash(route)))
    }

    @Test
    fun `offline staging preserves dates and uses public keys without making up server IDs`() {
        val directory = parseTravellerDirectory(
            "POL\tPL\tPLN\tEurope/Warsaw\t230\t230\tC,E\tPoland\tPoland\tPolska\tPolen\tPolonia\tPologne\tPolonia\tPolônia", "pl")
        val entry = CountryHistoryEntryDto(name = "Pologne", precision = "YEAR", startsOn = "2021-01-01", endsOn = "2021-12-31")
        val result = stageLocalMemories(listOf(entry, entry.copy(name = "PL"), entry.copy(name = "PLN")),
            directory.countries, null, emptyList()) { "one" }
        assertEquals(listOf("STAGED", "DUPLICATE", "UNMATCHED"), result.response.results.map { it.status })
        val row = result.pending.single()
        assertEquals("Polska", row.country.name)
        assertEquals(ReviewedMemory(null, null, "POL", MemoryDate("YEAR", "2021-01-01", "2021-12-31")), row.reviewed())
        val payload = MemoryPayload(MemoryAction("CONFIRM", listOf(row.reviewed())))
        val item = PendingMutation("00000000-0000-0000-0000-000000000001", MEMORY, Json.encodeToString(payload), createdAtEpochMillis = 1)
        assertEquals(MutationStream.PREFS, streamOf(item))
        assertEquals(listOf(payload), listOf(item).memoryPayloads())
        assertEquals(result.pending, mergeMemories(emptyList(), result.pending, emptyList()))
        val remote = row.copy(id = "server", country = row.country.copy(id = "canonical"))
        val edited = remote.copy(precision = "UNKNOWN", startsOn = null, endsOn = null)
        val edit = MemoryPayload(MemoryAction("EDIT", listOf(remote.reviewed()), edited.reviewed().date))
        val confirm = MemoryPayload(MemoryAction("CONFIRM", listOf(edited.reviewed())))
        assertEquals(listOf(edited), mergeMemories(listOf(remote), emptyList(), listOf(edit)))
        assertEquals(emptyList(), mergeMemories(listOf(remote), emptyList(), listOf(edit, confirm)))
        assertEquals(listOf(remote), mergeMemories(listOf(remote), emptyList(), listOf(confirm)))
    }

    @Test
    fun `local hints match translations and codes without using travel metadata or guessing ambiguous names`() {
        val raw = "POL\tPL\tPLN\tEurope/Warsaw\t230\t230\tC,E\tPoland\tPoland\tPolska\tPolen\tPolonia\tPologne\tPolonia\tPolônia"
        val poland = parseTravellerDirectory(raw, "en").countries.single()
        assertEquals("Polska", parseTravellerDirectory(raw, "pl").countries.single().name)
        val hints = CountryHints(listOf(poland))
        assertEquals(poland, hints.matches("  pOLska "))
        assertEquals(poland, hints.matches("pl"))
        assertEquals(null, hints.matches("PLN"))
        assertEquals(emptyList(), hints.suggest("Europe"))
        assertEquals(listOf(poland), hints.suggest("pola"))
        assertEquals(null, CountryHints(listOf(poland, poland.copy(key = "OTHER"))).matches("Poland"))
    }

    @Test
    fun `completion replaces only the active line and moves to the next one`() {
        val input = TextFieldValue("Japan\nPola\nItaly", TextRange(10))
        assertEquals(TextFieldValue("Japan\nPoland\nItaly", TextRange(13)), completeCountryLine(input, "Poland"))
        assertEquals(TextFieldValue("Poland\n", TextRange(7)), completeCountryLine(TextFieldValue("Pola"), "Poland"))
    }

    @Test
    fun `country history confirmation selection cannot exceed the API limit`() {
        val full = (1..250).map(Int::toString).toSet()
        assertEquals(full, toggleCountryHistorySelection(full, "251", true))
        val smaller = toggleCountryHistorySelection(full, "1", false)
        assertEquals(249, smaller.size)
        assertEquals(full - "1" + "251", toggleCountryHistorySelection(smaller, "251", true))
    }

    @Test
    fun `country lines preserve blanks duplicates and commas without inventing names`() {
        assertEquals(
            listOf("Poland", "Republic of the Congo", "Poland", "Atlantis"),
            parseCountryNames(" Poland \n\nRepublic of the Congo\nPoland\n   Atlantis   ")
        )
    }

    @Test
    fun `step picker maps only the precision the user selected`() {
        assertEquals(CountryWhen("EXACT_DAY", "2024-02-29", "2024-02-29"),
            countryWhen(WhenPick(today = true), LocalDate(2024, 2, 29)))
        assertEquals(CountryWhen("UNKNOWN", null, null), countryWhen(WhenPick()))
        assertEquals(CountryWhen("YEAR", "2019-01-01", "2019-12-31"), countryWhen(WhenPick(year = 2019)))
        assertEquals(CountryWhen("MONTH", "2019-06-01", "2019-06-30"), countryWhen(WhenPick(year = 2019, month = 6)))
        assertEquals(
            CountryWhen("EXACT_DAY", "2019-06-01", "2019-06-01"),
            countryWhen(WhenPick(year = 2019, month = 6, day = 1))
        )
        assertEquals(CountryWhen("MONTH", "2020-02-01", "2020-02-29"), countryWhen(WhenPick(year = 2020, month = 2)))
        assertEquals(
            CountryWhen("DATE_RANGE", "2019-06-01", "2019-06-08"),
            countryWhen(WhenPick(year = 2019, month = 6, day = 1, endDay = LocalDate(2019, 6, 8)))
        )
    }
}
