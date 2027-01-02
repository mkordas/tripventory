package io.tripventory.shared.domain.timeline

/** The only two lengths, at 30 frames a second. */
enum class TimelineLength(val seconds: Int) { SHORT(24), STORY(60);
    val frames: Int get() = seconds * FPS
    companion object { const val FPS = 30 }
}

/** What a montage prefers. The facts and the look stay the same. */
enum class TimelineEmphasis { GEOGRAPHY, MOVEMENT, PLACES }

/** Beats set by the person, for a sound they add later. [shiftMillis] moves the first beat. */
data class TimelineRhythm(val bpm: Double, val shiftMillis: Int = 0) { init { require(bpm in 40.0..220.0) } }

/** Where a photo of the person stands in the film. The photo itself stays with the screen; only its number in the session is here. */
data class TimelinePhotoPlace(val scene: String, val whole: Boolean = false,
    /** The part that stays when the photo is cut to the picture, from 0 to 1 along its longer way. */
    val focus: Double = .5) { init { require(focus in 0.0..1.0) } }

/**
 * Every decision of the person as one value, so undo is simply the value before. Three things stay apart on purpose:
 * [answers] correct a fact, the `hidden` sets only change the film, and what goes into the account is chosen elsewhere.
 * It lives in memory and is never written down.
 */
data class TimelineEdits(
    val length: TimelineLength = TimelineLength.SHORT,
    val emphasis: TimelineEmphasis = TimelineEmphasis.GEOGRAPHY,
    /** Months as year * 12 + month0, both included. Null is the edge of the file. */
    val from: Int? = null, val to: Int? = null,
    /** The film of a single journey. */
    val chapter: String? = null,
    val opening: Int? = null,
    val pinned: List<String> = emptyList(), val dropped: Set<String> = emptySet(),
    val hiddenCountries: Set<String> = emptySet(), val hiddenPlaces: Set<String> = emptySet(), val hiddenStays: Set<String> = emptySet(),
    val hiddenZones: List<TimelineZone> = emptyList(),
    /** Months as year * 12 + month0 of which the film says nothing. */
    val hiddenMonths: Set<Int> = emptySet(),
    val countriesOnly: Boolean = false, val returns: Boolean = true, val transport: Boolean = true,
    /** Photos the person placed, by their number in this session. */
    val photos: Map<String, TimelinePhotoPlace> = emptyMap(),
    /** Another icon for a leg, or none. Changes the film and nothing else. */
    val icons: Map<String, TimelineMode?> = emptyMap(),
    val rhythm: TimelineRhythm? = null,
    /** Stay, place or `country:` identifiers the person confirmed or rejected. */
    val answers: Map<String, Boolean> = emptyMap(),
    /** Chapters begin at these stays although the plan joined them, and the other way round. */
    val splits: Set<String> = emptySet(), val joins: Set<String> = emptySet(),
)
