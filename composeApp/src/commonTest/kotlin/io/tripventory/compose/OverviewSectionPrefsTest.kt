package io.tripventory.compose

import io.tripventory.shared.offline.OfflineCacheStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OverviewSectionPrefsTest {
    private class MemoryStorage : OfflineCacheStorage {
        val entries = mutableMapOf<String, String>()
        override fun getStringOrNull(key: String): String? = entries[key]
        override fun putString(key: String, value: String) {
            entries[key] = value
        }
        override fun remove(key: String) {
            entries.remove(key)
        }
    }

    @Test
    fun `defaults show every secondary Overview section`() {
        val prefs = OverviewSectionPrefs()
        OverviewSection.entries.forEach { section ->
            assertTrue(prefs.isVisible(section), "Expected $section to be visible by default")
        }
    }

    @Test
    fun `toggling a section flips only that section`() {
        val initial = OverviewSectionPrefs()
        val afterChart = initial.toggled(OverviewSection.MONTHLY_CHART)
        assertTrue(afterChart.isVisible(OverviewSection.ACTIVE_WORLD_SETS))
        assertTrue(afterChart.isVisible(OverviewSection.RARITY_VAULT_PREVIEW))
        assertFalse(afterChart.isVisible(OverviewSection.MONTHLY_CHART))

        val afterVault = afterChart.toggled(OverviewSection.RARITY_VAULT_PREVIEW)
        assertTrue(afterVault.isVisible(OverviewSection.ACTIVE_WORLD_SETS))
        assertFalse(afterVault.isVisible(OverviewSection.RARITY_VAULT_PREVIEW))
        assertFalse(afterVault.isVisible(OverviewSection.MONTHLY_CHART))

        val restored = afterVault.setVisible(OverviewSection.MONTHLY_CHART, true)
        assertTrue(restored.isVisible(OverviewSection.MONTHLY_CHART))
        assertFalse(restored.isVisible(OverviewSection.RARITY_VAULT_PREVIEW))
    }

    @Test
    fun `store persists visibility switches independently per account namespace`() {
        val storage = MemoryStorage()
        val store = OverviewSectionPrefsStore(storage)

        val accountAPrefs = OverviewSectionPrefs(
            showActiveWorldSets = false,
            showRarityVaultPreview = true,
            showMonthlyChart = false
        )
        val accountBPrefs = OverviewSectionPrefs(
            showActiveWorldSets = true,
            showRarityVaultPreview = false,
            showMonthlyChart = true
        )

        store.save("acct-a", accountAPrefs)
        store.save("acct-b", accountBPrefs)

        assertEquals(accountAPrefs, store.load("acct-a"))
        assertEquals(accountBPrefs, store.load("acct-b"))
        assertEquals(OverviewSectionPrefs(), store.load("acct-c"))

        store.clear("acct-a")
        assertEquals(OverviewSectionPrefs(), store.load("acct-a"))
        assertEquals(accountBPrefs, store.load("acct-b"))
    }

    @Test
    fun `blank namespace normalizes to local and corrupt payloads fall back to defaults`() {
        val storage = MemoryStorage()
        val store = OverviewSectionPrefsStore(storage)

        val hidden = OverviewSectionPrefs(showActiveWorldSets = false, showRarityVaultPreview = false, showMonthlyChart = false)
        store.save("   ", hidden)
        assertEquals(hidden, store.load("local"))

        storage.putString(store.storageKey("corrupt-user"), "{not valid json")
        assertEquals(OverviewSectionPrefs(), store.load("corrupt-user"))

        storage.putString(store.storageKey("partial-user"), """{"showMonthlyChart":false,"unknownFutureFlag":true}""")
        assertEquals(
            OverviewSectionPrefs(showActiveWorldSets = true, showRarityVaultPreview = true, showMonthlyChart = false),
            store.load("partial-user")
        )
    }

    @Test
    fun `throwing storage never crashes load or save`() {
        val failingStorage = object : OfflineCacheStorage {
            override fun getStringOrNull(key: String): String? = error("quota")
            override fun putString(key: String, value: String) = error("quota")
            override fun remove(key: String) = error("quota")
        }
        val store = OverviewSectionPrefsStore(failingStorage)
        assertEquals(OverviewSectionPrefs(), store.load("acct-a"))
        store.save("acct-a", OverviewSectionPrefs(showMonthlyChart = false))
        store.clear("acct-a")
    }
}
