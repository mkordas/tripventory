package io.tripventory.compose

import io.tripventory.shared.domain.AppRoute

/**
 * Screens behind the current one, for hosts without browser history (the Android system back).
 *
 * A screen appears once: returning to it, by an in-app back button or a tab, drops everything opened after it,
 * so back never bounces between two screens. Overview is the root.
 */
internal class RouteBackStack {
    private val entries = mutableListOf<AppRoute>()

    fun navigating(from: AppRoute, to: AppRoute) {
        if (from == to) return
        val index = entries.indexOf(to)
        when {
            to == AppRoute.Overview -> entries.clear()
            index >= 0 -> entries.subList(index, entries.size).clear()
            else -> entries.add(from)
        }
    }

    /** Where back leads from any screen other than Overview. */
    fun target(): AppRoute = entries.lastOrNull() ?: AppRoute.Overview
}
