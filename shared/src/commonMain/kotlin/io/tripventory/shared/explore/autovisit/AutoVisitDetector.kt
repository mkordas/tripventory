package io.tripventory.shared.explore.autovisit

import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.Geodesic

sealed interface Detection {
    data class Visit(val placeId: String, val receipt: VisitReceipt) : Detection
    data class Suggest(val placeId: String) : Detection
}

/**
 * Pure live-location detector. Candidate IDs come from the active geofence plan, so this class never scans
 * the catalogue and never retains raw coordinate samples beyond the last fix needed for movement checks.
 */
class AutoVisitDetector(
    private val profiles: (String) -> VisitProfile?,
    initialState: ExploreState = ExploreState(),
    initialSuppressedPlaceIds: Set<String> = emptySet(),
) {
    companion object {
        const val MAX_AGE_MS: Long = 30_000L
        const val MAX_ACCURACY_M = 25.0
        const val MAX_SPEED_MPS = 3.0
        const val MAX_GAP_MS: Long = 120_000L
        const val SUGGESTION_WINDOW_MS: Long = 120_000L
        const val RAW_SAMPLE_WINDOW_MS: Long = 900_000L
        const val MAX_CANDIDATE_IDS = 128
    }

    private data class CandidateWindow(
        val placeId: String,
        val profileVersion: Int,
        val mode: AutoVisitMode,
        val compatibleWith: Set<String>,
        val dwellSeconds: Int,
        val forcedSuggest: Boolean,
        val startedAtEpochMs: Long,
        val lastAtEpochMs: Long,
        val previousInsideAtEpochMs: Long?,
        val insideFixCount: Int,
        val worstAccuracyM: Double,
    ) {
        val overlapsWith: (CandidateWindow) -> Boolean = { other ->
            maxOf(startedAtEpochMs, other.startedAtEpochMs) <=
                minOf(lastAtEpochMs, other.lastAtEpochMs)
        }
    }

    private val windows = LinkedHashMap<String, CandidateWindow>()
    // IDs only. Gaps, missing candidates and uncertain fixes do not prove an exit.
    private val emittedOccupancies = mutableSetOf<String>()
    private var state = initialState
    private var suppressedPlaceIds = initialSuppressedPlaceIds
    private var lastReferenceFix: LocationFix? = null

    fun onFix(fix: LocationFix): List<Detection> {
        var previous = lastReferenceFix
        if (previous != null && fix.sampleEpochMs - previous.sampleEpochMs > RAW_SAMPLE_WINDOW_MS) {
            windows.clear()
            lastReferenceFix = null
            previous = null
        }
        if (previous != null && fix.sampleEpochMs <= previous.sampleEpochMs) return emptyList()
        if (!isStructurallyValid(fix)) {
            windows.clear()
            lastReferenceFix = null
            return emptyList()
        }
        if (fix.speedMps == null && previous == null) {
            lastReferenceFix = fix
            return emptyList()
        }
        if (!isMovementValid(fix, previous)) {
            windows.clear()
            lastReferenceFix = null
            return emptyList()
        }

        lastReferenceFix = fix
        emittedOccupancies.removeAll { placeId ->
            val profile = profiles(placeId) ?: return@removeAll false
            val zones = profile.visitZones + profile.suggestionZones
            profile.problems().isEmpty() && zones.isNotEmpty() &&
                zones.all { VisitGeometry.discDisjoint(it, fix.point, fix.accuracyM) }
        }
        val retained = retainWindowsWithinFixGap(fix)
        windows.clear()
        windows.putAll(retained)

        val nextWindows = LinkedHashMap<String, CandidateWindow>()
        for (placeId in fix.candidatePlaceIds.sorted()) {
            if (placeId.isBlank() || placeId in suppressedPlaceIds || state.project(placeId).isBeen) continue
            val profile = profiles(placeId) ?: continue
            if (!isInsideProfile(fix, profile, previous)) continue

            val existing = windows[placeId]
            val compatibleWith = profile.compatibleWith.toSet()
            nextWindows[placeId] = if (
                existing != null &&
                existing.profileVersion == profile.version &&
                existing.compatibleWith == compatibleWith
            ) {
                existing.copy(
                    lastAtEpochMs = fix.sampleEpochMs,
                    previousInsideAtEpochMs = existing.lastAtEpochMs,
                    insideFixCount = existing.insideFixCount + 1,
                    worstAccuracyM = maxOf(existing.worstAccuracyM, fix.accuracyM),
                )
            } else {
                CandidateWindow(
                    placeId = placeId,
                    profileVersion = profile.version,
                    mode = effectiveMode(profile),
                    compatibleWith = compatibleWith,
                    dwellSeconds = profile.dwellSeconds,
                    forcedSuggest = false,
                    startedAtEpochMs = fix.sampleEpochMs,
                    lastAtEpochMs = fix.sampleEpochMs,
                    previousInsideAtEpochMs = null,
                    insideFixCount = 1,
                    worstAccuracyM = fix.accuracyM,
                )
            }
        }
        windows.clear()
        windows.putAll(nextWindows)
        markIncompatibleOverlaps()

        val detections = mutableListOf<Detection>()
        for (placeId in windows.keys.sorted()) {
            val window = windows.getValue(placeId)
            // Keep occupied windows for overlap checks, but emit at most once until a valid exit.
            if (placeId in emittedOccupancies || emittedOccupancies.size >= MAX_CANDIDATE_IDS) continue
            if (window.mode == AutoVisitMode.SUGGEST || window.forcedSuggest) {
                val previousInside = window.previousInsideAtEpochMs
                if (previousInside != null && window.lastAtEpochMs - previousInside <= SUGGESTION_WINDOW_MS) {
                    detections += Detection.Suggest(placeId)
                    emittedOccupancies += placeId
                }
            } else if (
                window.insideFixCount >= 3 &&
                window.lastAtEpochMs - window.startedAtEpochMs >= window.dwellSeconds * 1_000L
            ) {
                detections += Detection.Visit(
                    placeId = placeId,
                    receipt = VisitReceipt(
                        placeId = placeId,
                        profileVersion = window.profileVersion,
                        startedAtEpochMs = window.startedAtEpochMs,
                        completedAtEpochMs = window.lastAtEpochMs,
                        insideFixCount = window.insideFixCount,
                        worstAccuracyM = window.worstAccuracyM,
                    ),
                )
                emittedOccupancies += placeId
            }
        }
        return detections
    }

    /** Clears in-memory evidence for stop, consent revocation, account switch, or restart. */
    fun reset() {
        windows.clear()
        emittedOccupancies.clear()
        lastReferenceFix = null
    }

    /** Hosts call this on their privacy/sample expiry tick so the last raw reference cannot outlive 15 minutes. */
    fun trim(nowEpochMs: Long) {
        val reference = lastReferenceFix ?: return
        if (nowEpochMs - reference.sampleEpochMs > RAW_SAMPLE_WINDOW_MS) {
            windows.clear()
            lastReferenceFix = null
        }
    }

    /** Updates live Been/dismissal decisions without discarding unaffected evidence windows. */
    fun updateContext(newState: ExploreState, newSuppressedPlaceIds: Set<String>) {
        state = newState
        suppressedPlaceIds = newSuppressedPlaceIds
        windows.entries.removeAll { entry ->
            entry.key in suppressedPlaceIds || state.project(entry.key).isBeen
        }
    }

    private fun isStructurallyValid(fix: LocationFix): Boolean {
        if (fix.isMock || !fix.point.isValid) return false
        if (!fix.accuracyM.isFinite() || fix.accuracyM < 0.0 || fix.accuracyM > MAX_ACCURACY_M) return false
        val age = fix.receivedEpochMs - fix.sampleEpochMs
        if (age < 0L || age > MAX_AGE_MS) return false
        if (fix.candidatePlaceIds.size > MAX_CANDIDATE_IDS || fix.candidatePlaceIds.any { it.isBlank() }) return false
        return true
    }

    /** A candidate left without an inside fix for over two minutes restarts on the current fix. */
    private fun retainWindowsWithinFixGap(fix: LocationFix): LinkedHashMap<String, CandidateWindow> {
        val retained = LinkedHashMap<String, CandidateWindow>()
        for ((placeId, window) in windows) {
            if (fix.sampleEpochMs - window.lastAtEpochMs <= MAX_GAP_MS) {
                retained[placeId] = window
            }
        }
        return retained
    }

    private fun isMovementValid(fix: LocationFix, previous: LocationFix?): Boolean {
        if (fix.speedMps != null) return fix.speedMps.isFinite() &&
            fix.speedMps >= 0.0 &&
            fix.speedMps <= MAX_SPEED_MPS

        val speed = fix.speedMps
        if (speed == null && previous != null) {
            val seconds = (fix.sampleEpochMs - previous.sampleEpochMs) / 1_000.0
            val derivedSpeed = Geodesic.distanceMeters(fix.point, previous.point) / seconds
            if (!derivedSpeed.isFinite() || derivedSpeed > MAX_SPEED_MPS) return false
        }
        return true
    }

    private fun isInsideProfile(fix: LocationFix, profile: VisitProfile, previous: LocationFix?): Boolean {
        if (profile.problems().isNotEmpty() || profile.mode == AutoVisitMode.OFF) return false
        if (fix.accuracyM > minOf(MAX_ACCURACY_M, profile.maxAccuracyM)) return false
        val profileMaxSpeed = minOf(MAX_SPEED_MPS, profile.maxSpeedMps)
        val speed = fix.speedMps ?: if (previous == null) {
            0.0
        } else {
            val seconds = (fix.sampleEpochMs - previous.sampleEpochMs) / 1_000.0
            Geodesic.distanceMeters(fix.point, previous.point) / seconds
        }
        if (!speed.isFinite() || speed < 0.0 || speed > profileMaxSpeed) return false
        return if (effectiveMode(profile) == AutoVisitMode.AUTO) {
            profile.containsDisc(fix.point, fix.accuracyM)
        } else {
            profile.suggestsAt(fix.point, fix.accuracyM)
        }
    }

    private fun effectiveMode(profile: VisitProfile): AutoVisitMode = when {
        profile.mode != AutoVisitMode.AUTO -> profile.mode
        profile.pointRole == VisitPointRole.REPRESENTATIVE -> AutoVisitMode.SUGGEST
        !profile.exclusionsReviewed -> AutoVisitMode.SUGGEST
        profile.visitZones.any { VisitGeometry.extentMeters(it) > VisitModeResolver.LARGE_AREA_METERS } ->
            AutoVisitMode.SUGGEST
        else -> AutoVisitMode.AUTO
    }

    private fun markIncompatibleOverlaps() {
        val orderedIds = windows.keys.sorted()
        for (i in orderedIds.indices) {
            val firstId = orderedIds[i]
            val first = windows.getValue(firstId)
            for (j in i + 1 until orderedIds.size) {
                val secondId = orderedIds[j]
                val second = windows.getValue(secondId)
                if (!first.overlapsWith(second)) continue
                val compatible = first.mode == AutoVisitMode.AUTO &&
                    second.mode == AutoVisitMode.AUTO &&
                    secondId in first.compatibleWith &&
                    firstId in second.compatibleWith
                if (!compatible) {
                    windows[firstId] = first.copy(forcedSuggest = true)
                    windows[secondId] = second.copy(forcedSuggest = true)
                }
            }
        }
    }
}
