package io.tripventory.compose.motion.export

import com.russhwolf.settings.Settings
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Non-secret account-namespace tombstones. Never clear a marker until local deletion succeeds. */
internal interface MotionArtifactPurgeJournal {
    fun pending(): Set<String>
    fun mark(accountId: String)
    fun clear(accountId: String)
}

/** Injectable test implementation. Production the App host supplies the Settings implementation. */
internal class InMemoryMotionArtifactPurgeJournal : MotionArtifactPurgeJournal {
    private val accounts = mutableSetOf<String>()
    override fun pending(): Set<String> = accounts.toSet()
    override fun mark(accountId: String) { accounts += accountId }
    override fun clear(accountId: String) { accounts -= accountId }
}

internal class SettingsMotionArtifactPurgeJournal(private val settings: Settings) : MotionArtifactPurgeJournal {
    private val serializer = ListSerializer(String.serializer())
    override fun pending(): Set<String> = settings.getStringOrNull(KEY)?.let { encoded ->
        Json.decodeFromString(serializer, encoded).also { accounts ->
            require(accounts.all { it.isNotBlank() }) { "Invalid motion artifact cleanup marker" }
        }.toSet()
    } ?: emptySet()

    override fun mark(accountId: String) {
        require(accountId.isNotBlank())
        write(pending() + accountId)
    }

    override fun clear(accountId: String) = write(pending() - accountId)

    private fun write(accounts: Set<String>) {
        if (accounts.isEmpty()) settings.remove(KEY)
        else settings.putString(KEY, Json.encodeToString(serializer, accounts.sorted()))
    }

    companion object {
        const val KEY = "tripventory.motion.pending-artifact-purge"
    }
}
