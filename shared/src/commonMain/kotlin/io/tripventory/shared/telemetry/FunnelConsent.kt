package io.tripventory.shared.telemetry

import com.russhwolf.settings.Settings

/** Local consent schema version; bumping invalidates prior local choices so consent fails closed until renewed. */
const val FUNNEL_CONSENT_SCHEMA_VERSION: Int = 1

/** Explicit local consent choice for anonymous product funnel counts. Default is [UNDECIDED] (off). */
enum class FunnelConsentChoice {
    UNDECIDED,
    OPTED_IN,
    DECLINED,
}

/**
 * Minimal local consent state: only purpose/schema version and local choice.
 * Contains no user/device/session identifier, no timestamp, and is never synced remotely.
 */
data class FunnelConsentState(
    val schemaVersion: Int = FUNNEL_CONSENT_SCHEMA_VERSION,
    val choice: FunnelConsentChoice = FunnelConsentChoice.UNDECIDED,
    /** Session-only diagnostic; never serialized or transmitted. A failed local store is not consent. */
    val storageUnavailable: Boolean = false,
    /** A restored choice is informational until explicitly confirmed in this running app. */
    val reconfirmationRequired: Boolean = false,
) {
    /** True only when the persisted schema matches the current version and the user explicitly opted in. */
    val isOptedIn: Boolean
        get() = !storageUnavailable && !reconfirmationRequired && schemaVersion == FUNNEL_CONSENT_SCHEMA_VERSION && choice == FunnelConsentChoice.OPTED_IN

    /** True when the user has not yet made a choice for the current consent schema version. */
    val needsOnboardingPrompt: Boolean
        get() = !storageUnavailable && (schemaVersion != FUNNEL_CONSENT_SCHEMA_VERSION || choice == FunnelConsentChoice.UNDECIDED)

    companion object {
        val DEFAULT_OFF: FunnelConsentState = FunnelConsentState()

        fun encode(state: FunnelConsentState): String =
            "v${state.schemaVersion}:${if (state.storageUnavailable) FunnelConsentChoice.UNDECIDED.name else state.choice.name}"

        /** Fails closed to [DEFAULT_OFF] on missing, corrupt, unknown, or outdated values. */
        fun decodeOrDefaultOff(raw: String?): FunnelConsentState {
            if (raw.isNullOrBlank()) return DEFAULT_OFF
            val separator = raw.indexOf(':')
            if (separator <= 1 || raw[0] != 'v') return DEFAULT_OFF
            val version = raw.substring(1, separator).toIntOrNull() ?: return DEFAULT_OFF
            if (version != FUNNEL_CONSENT_SCHEMA_VERSION) return DEFAULT_OFF
            val choice = when (raw.substring(separator + 1)) {
                FunnelConsentChoice.OPTED_IN.name -> FunnelConsentChoice.OPTED_IN
                FunnelConsentChoice.DECLINED.name -> FunnelConsentChoice.DECLINED
                FunnelConsentChoice.UNDECIDED.name -> FunnelConsentChoice.UNDECIDED
                else -> return DEFAULT_OFF
            }
            return FunnelConsentState(schemaVersion = version, choice = choice)
        }
    }
}

/** Local-only persistence for [FunnelConsentState]. Never stores identifiers or timestamps. */
interface FunnelConsentStore {
    fun load(): FunnelConsentState
    fun save(state: FunnelConsentState)
    fun clear()
}

/** In-memory store for pure unit tests and ephemeral contexts. */
class InMemoryFunnelConsentStore(
    initial: FunnelConsentState = FunnelConsentState.DEFAULT_OFF,
) : FunnelConsentStore {
    private var current: FunnelConsentState = initial

    override fun load(): FunnelConsentState = current

    override fun save(state: FunnelConsentState) {
        current = state
    }

    override fun clear() {
        current = FunnelConsentState.DEFAULT_OFF
    }
}

/**
 * Multiplatform Settings-backed consent store.
 *
 * Uses a single non-identifying local key and clears on sign-out/account switch so consent is never inherited
 * across accounts and no account identifier is written into local storage.
 */
class SettingsFunnelConsentStore(
    private val settings: Settings,
    private val storageKey: String = DEFAULT_STORAGE_KEY,
) : FunnelConsentStore {
    override fun load(): FunnelConsentState =
        FunnelConsentState.decodeOrDefaultOff(settings.getStringOrNull(storageKey))

    override fun save(state: FunnelConsentState) {
        if (state.choice == FunnelConsentChoice.UNDECIDED) {
            settings.remove(storageKey)
        } else {
            settings.putString(storageKey, FunnelConsentState.encode(state))
        }
    }

    override fun clear() {
        settings.remove(storageKey)
    }

    companion object {
        const val DEFAULT_STORAGE_KEY: String = "tripventory.telemetry.funnel_consent"
    }
}
