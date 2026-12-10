package io.tripventory.compose

/** Keys for the Achievements destination (TV-242); strings live in the `achievements.*` / `achievement.family.*` sections of every locale pack. */
object UiTextAchievements {
    const val TITLE = "achievements.title"
    const val LOADING = "achievements.loading"
    const val LOAD_FAILED = "achievements.load_failed"
    const val RETRY = "achievements.retry"
    const val TP_LABEL = "achievements.tp_label"
    const val TP_BREAKDOWN = "achievements.tp_breakdown"
    const val RANK = "achievements.rank"
    const val RANK_PENDING = "achievements.rank_pending"
    fun rankName(code: String) = "achievements.rank_name.$code"
    const val VAULT_TITLE = "achievements.vault_title"
    const val VAULT_EMPTY = "achievements.vault_empty"
    const val VAULTED = "achievements.vaulted"
    const val DOMAIN_COUNTRIES = "achievements.domain_countries"
    const val DOMAIN_AIRPORTS = "achievements.domain_airports"
    const val DOMAIN_LANDMARKS = "achievements.domain_landmarks"
    const val DOMAIN_CAPITALS = "achievements.domain_capitals"
    const val DOMAIN_AIRCRAFT = "achievements.domain_aircraft"
    const val CABINET_TITLE = "achievements.cabinet_title"
    const val FILTER_ALL = "achievements.filter_all"
    const val LOCKED = "achievements.locked"
    const val UNLOCKED = "achievements.unlocked"
    const val THRESHOLD = "achievements.threshold"
    const val UNTRACKED = "achievements.untracked"
    const val TOAST = "achievements.toast"
}
