package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What one country is to the chosen year. [VISITED] is a visit in the year whose history before the year is not certain,
 * so the film never calls it new or a return.
 */
@Serializable
enum class YearMapStatus { NEW, RETURN, VISITED, EARLIER;
    val inYear: Boolean get() = this != EARLIER
}

/** One country of the film. Holds the public map key and at most two months: no dates, places or record identifiers. */
@Serializable
data class YearMapCountry(
    val key: String,
    val status: YearMapStatus,
    val flagEmoji: String? = null,
    /** Month of the first visit in the year, when the records place it in one month. */
    val month: Int? = null,
    /** Month of a later, separate stay in the same year. It pulses on the map and changes no figure. */
    val againIn: Int? = null,
)

/** A country visited once more in the same year, in [month]. It follows the first [after] countries of the year and changes no figure. */
@Serializable
data class YearMapRepeat(val key: String, val month: Int, val after: Int)

/** One name of the film: a country for the first time in the year, or [again]. */
data class YearMapStep(val country: YearMapCountry, val again: Boolean = false)

/** The country that made the lifetime total reach a round [number]. Present only when the order of first visits is certain. */
@Serializable
data class YearMapMilestone(val number: Int, val key: String)

/**
 * The film "My year on the map": countries of one year in the order of their first visit, then the earlier ones.
 * It is already redacted: whatever the person hid is not here, so no part of the picture can reveal it.
 */
@Serializable
data class YearMapFilmData(
    val year: Int,
    /** In the year: known months first, in order. Empty in [figuresOnly]. */
    val countries: List<YearMapCountry> = emptyList(),
    /** Countries visited in the year; equals the listed ones unless only figures are shown. */
    val inYear: Int,
    /** First visits according to the records. Null when they cannot tell or when the figure says nothing. */
    val newCount: Int? = null,
    /** Countries with a confirmed visit up to the end of the year. Null when it says nothing or is hidden. */
    val total: Int? = null,
    /** There are visits whose place in time is not known, so [total] is the least that is certain and the film says so. */
    val totalAtLeast: Boolean = false,
    /** The year is not over yet. */
    val ongoing: Boolean = false,
    val milestone: YearMapMilestone? = null,
    /** The one month with the most first visits, when every first visit has a month. */
    val peakMonth: Int? = null,
    val figuresOnly: Boolean = false,
    /** Further visits in the year, in order. Empty when the film shows each country once. */
    val repeats: List<YearMapRepeat> = emptyList(),
) {
    /** The names of the film in order: every country of the year, and the repeated visits between them. */
    val steps: List<YearMapStep> get() {
        val first = visited
        val byKey = first.associateBy { it.key }
        return (0..first.size).flatMap { i ->
            listOfNotNull(first.getOrNull(i - 1)?.let { YearMapStep(it) }) + repeats.filter { it.after == i }
                .map { YearMapStep(byKey.getValue(it.key).copy(status = YearMapStatus.RETURN, month = it.month, againIn = null), again = true) }
        }
    }
    val visited: List<YearMapCountry> get() = countries.filter { it.status.inYear }
    val earlier: List<YearMapCountry> get() = countries.filter { !it.status.inYear }
    /** Every visited country has a month, so the film may follow the calendar. */
    val chronological: Boolean get() = visited.isNotEmpty() && visited.all { it.month != null }
    val onlyReturns: Boolean get() = visited.isNotEmpty() && visited.all { it.status == YearMapStatus.RETURN }
    val slug: String get() = "year-on-the-map-$year" + if (figuresOnly) "-figures" else ""
}

/** What the person lets the film show. */
data class YearMapPrivacy(val figuresOnly: Boolean = false, val showEarlier: Boolean = true, val showTotal: Boolean = true,
    /** Show a country again each time the person came back to it in the year. */
    val showRepeats: Boolean = false)

/** Countries of one year as the analytics of the account report them, before any choice about privacy. */
data class YearMapHistory(
    val year: Int,
    val countries: List<YearMapCountry>,
    /** Countries on record without any date. They are in no film: a missing date never proves an earlier visit. */
    val undated: Int = 0,
    val newCount: Int? = null,
    val total: Int? = null,
    val totalAtLeast: Boolean = false,
    /** At least one visit is known only to a month or a year, so the order within the film is not exact. */
    val approximateOrder: Boolean = false,
    val ongoing: Boolean = false,
    val milestone: YearMapMilestone? = null,
    val peakMonth: Int? = null,
    /** Further visits of countries of the year. In the film only when the person wants them. */
    val repeats: List<YearMapRepeat> = emptyList(),
) {
    val hasFilm: Boolean get() = countries.any { it.status.inYear }

    /** Avoid building an unbounded camera script for a repeat mode that cannot fit a readable minute.
     * The concrete camera timeline must also qualify the candidate before offering it to the traveller. */
    fun repeatCandidate(privacy: YearMapPrivacy): YearMapFilmData? {
        if (repeats.isEmpty() || repeats.size > YearMapFilmFile.MAX_COUNTRIES ||
            countries.count { it.status.inYear } + repeats.size > YearMapTimeline.MAX_REPEAT_STEPS) return null
        return film(privacy.copy(figuresOnly = false, showRepeats = true))
    }

    /** The only way to a film. Everything hidden is removed here, before anything is drawn, described or saved. */
    fun film(privacy: YearMapPrivacy): YearMapFilmData {
        val visited = countries.filter { it.status.inYear }
        // With the earlier countries gone, a return would still tell that the country was visited before; that is the person's year, so it stays.
        val shown = if (privacy.figuresOnly) emptyList() else if (privacy.showEarlier) countries else visited
        return YearMapFilmData(
            year, shown, visited.size, newCount, total.takeIf { privacy.showTotal }, totalAtLeast && privacy.showTotal && total != null, ongoing,
            // The milestone names a country and tells the lifetime total.
            milestone.takeIf { privacy.showTotal && !privacy.figuresOnly }, peakMonth.takeIf { !privacy.figuresOnly }, privacy.figuresOnly,
            repeats.takeIf { privacy.showRepeats && !privacy.figuresOnly }.orEmpty(),
        )
    }
}

/** One country as the server's analytics list it for a period. */
data class YearMapEvidence(
    val key: String, val status: String, val flagEmoji: String? = null,
    val firstDay: String? = null, val lastDay: String? = null, val stays: Int = 0,
    /** At least one record is less precise than a day, so the first and the last day may be the edges of a whole year. */
    val coarse: Boolean = false, val undatedSource: Boolean = false,
    /** First day of each separate visit in the year, in order, when the records can tell them apart. A month stands as its first day. */
    val visits: List<String> = emptyList(),
)

object YearMapPlanner {
    val MILESTONES = listOf(5, 10, 20, 25, 30, 40, 50, 60, 70, 75, 80, 90, 100, 110, 120, 125, 130, 140, 150, 160, 170, 175, 180, 190, 200)

    /**
     * @param inYear rows of the year, with the statuses of the annual analytics (`NEW`, `REVISITED`, `FIRST_UNKNOWN`, `POSSIBLE`).
     * @param before rows of everything up to the last day of the year before.
     * @param home map key of the country where the person lives. Coming home is no further visit.
     * @param undated countries on record without any date. They may belong to any year, later ones included.
     */
    fun plan(
        year: Int, inYear: List<YearMapEvidence>, before: List<YearMapEvidence>, undated: List<YearMapEvidence> = emptyList(),
        ongoing: Boolean = false, home: String? = null,
    ): YearMapHistory {
        val certain = setOf("NEW", "REVISITED", "FIRST_UNKNOWN")
        // Two rows of one country are one country; a known return is the stronger statement.
        val rows = inYear.filter { it.status in certain }.sortedBy { if (it.status == "REVISITED") 0 else if (it.status == "FIRST_UNKNOWN") 1 else 2 }.distinctBy { it.key }
        val keys = rows.mapTo(hashSetOf()) { it.key }
        val possible = inYear.any { it.status !in certain && it.key !in keys } || before.any { it.status !in certain }
        val earlierRows = before.filter { it.status in certain }.distinctBy { it.key }
        // Nothing confirmed before the year: "new" would only mean that the records begin here. An undated visit proves nothing either.
        val history = earlierRows.isNotEmpty()
        val visited = rows.map { row ->
            val status = when {
                row.status == "REVISITED" -> YearMapStatus.RETURN
                row.status == "NEW" && history && !row.undatedSource -> YearMapStatus.NEW
                else -> YearMapStatus.VISITED
            }
            val first = month(row.visits.firstOrNull() ?: row.firstDay, year)
            val last = month(row.visits.lastOrNull() ?: row.lastDay, year)
            // Separate visits place the first one even when all of them are known only to a month.
            val known = first?.takeIf { !row.coarse || first == last || row.visits.isNotEmpty() }
            val later = if (row.visits.isNotEmpty()) row.visits.size > 1 else !row.coarse && row.stays > 1
            YearMapCountry(row.key, status, row.flagEmoji, known, last?.takeIf { known != null && later && it > known && row.key != home })
        }
        val firstDay = rows.associate { it.key to (it.visits.firstOrNull() ?: it.firstDay) }
        // Months first, in order of the first day; the key settles equal days, so every opening shows the same film.
        val ordered = visited.sortedWith(compareBy<YearMapCountry> { it.month == null }.thenBy { if (it.month == null) "" else firstDay[it.key].orEmpty() }.thenBy { it.key })
        val earlier = earlierRows.filter { it.key !in keys }
            .map { YearMapCountry(it.key, YearMapStatus.EARLIER, it.flagEmoji) }.sortedBy { it.key }
        // A further visit stands after every country whose first visit was not later.
        val dated = ordered.filter { it.month != null }
        val repeats = rows.filter { it.key != home && dated.any { c -> c.key == it.key } }
            .flatMap { row -> row.visits.drop(1).mapNotNull { day -> month(day, year)?.let { Triple(day, row.key, it) } } }
            .sortedWith(compareBy({ it.first }, { it.second }))
            .map { (day, key, month) -> YearMapRepeat(key, month, dated.count { firstDay[it.key].orEmpty() <= day }) }
        val confirmed = keys + earlier.map { it.key }
        val loose = undated.filterTo(hashSetOf()) { it.key !in confirmed }
        val atLeast = possible || loose.isNotEmpty()
        val total = (ordered.size + earlier.size).takeIf { history }
        val coarse = rows.any { it.coarse }
        val fresh = ordered.filter { it.status == YearMapStatus.NEW }
        val newKnown = history && ordered.none { it.status == YearMapStatus.VISITED }
        return YearMapHistory(
            year, ordered + earlier, loose.size, fresh.size.takeIf { newKnown }, total, atLeast && total != null, coarse || ordered.any { it.month == null }, ongoing,
            // A round number needs every visit before it in its place: a day that stands for a whole month is not one.
            milestone(total, fresh, firstDay).takeIf { newKnown && !atLeast && !coarse }, peak(fresh).takeIf { newKnown }, repeats,
        )
    }

    private fun month(day: String?, year: Int): Int? = day?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?.takeIf { it.year == year }?.let { it.toString().substring(5, 7).toInt() }

    private fun milestone(total: Int?, fresh: List<YearMapCountry>, firstDay: Map<String, String?>): YearMapMilestone? {
        if (total == null || fresh.isEmpty() || fresh.any { it.month == null }) return null
        val start = total - fresh.size
        // Each of them has its own first day, or the count of the one on the threshold could be another's.
        val number = MILESTONES.lastOrNull { it in start + 1..total } ?: return null
        val reached = fresh[number - start - 1]
        return YearMapMilestone(number, reached.key).takeIf { fresh.count { firstDay[it.key] == firstDay[reached.key] } == 1 }
    }

    private fun peak(fresh: List<YearMapCountry>): Int? {
        if (fresh.size < 3 || fresh.any { it.month == null }) return null
        val months = fresh.groupingBy { it.month!! }.eachCount()
        val most = months.values.max()
        return months.entries.singleOrNull { it.value == most }?.key?.takeIf { most >= 2 }
    }
}

/** The file that carries one film from the app to the local exporter. Unknown keys are refused, so nothing else can ride along. */
@Serializable
data class YearMapFilmFile(
    val schema: String = SCHEMA,
    /** Language of the words in the picture. */
    val locale: String,
    val film: YearMapFilmData,
    val output: TravelFilmOutput = TravelFilmOutput(TravelFilmQuality.ULTRA_HD, 60, motionBlur = false),
) {
    val slug: String get() = film.slug
    val profile: MotionOutputProfile get() = output.profile

    companion object {
        const val SCHEMA = "tripventory.year-map.v1"
        const val MAX_COUNTRIES = 400
        private val KEY = Regex("[A-Z][A-Z_]{1,39}")
        val LOCALES = listOf("en", "pl", "de", "es", "fr", "it", "pt")
        private val strict = Json { ignoreUnknownKeys = false; isLenient = false }
        private val writer = Json { encodeDefaults = true; explicitNulls = false }

        fun encode(file: YearMapFilmFile): String = writer.encodeToString(serializer(), file.also(::validate))

        /** Null for anything that is not a complete, valid film file. */
        fun decode(text: String): YearMapFilmFile? = try {
            strict.decodeFromString(serializer(), text).also(::validate)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun validate(file: YearMapFilmFile) {
            val film = file.film
            require(file.schema == SCHEMA && file.locale in LOCALES)
            require(file.output.fps == 30 || file.output.fps == 60)
            require(film.year in 1900..2100)
            require(film.inYear in 1..MAX_COUNTRIES && film.countries.size <= MAX_COUNTRIES)
            require(film.countries.distinctBy { it.key }.size == film.countries.size)
            require(if (film.figuresOnly) film.countries.isEmpty() && film.milestone == null && film.peakMonth == null else film.visited.size == film.inYear)
            require(film.newCount == null || film.newCount in 0..film.inYear)
            require(film.total == null || film.total in film.inYear..MAX_COUNTRIES)
            require(!film.totalAtLeast || (film.total != null && film.milestone == null))
            require(film.peakMonth == null || film.peakMonth in 1..12)
            film.milestone?.let { m -> require(film.total != null && m.number in 1..film.total && film.visited.any { it.key == m.key && it.status == YearMapStatus.NEW }) }
            require(film.repeats.size <= MAX_COUNTRIES && film.repeats.map { it.after } == film.repeats.map { it.after }.sorted())
            val order = film.visited.withIndex().associate { (i, c) -> c.key to i }
            for (repeat in film.repeats) {
                val first = requireNotNull(order[repeat.key])
                val month = requireNotNull(film.visited[first].month)
                require(repeat.after in first + 1..film.visited.size && repeat.month in month..12)
            }
            for (country in film.countries) {
                require(KEY.matches(country.key))
                require(country.flagEmoji == null || country.flagEmoji.length in 1..32)
                require(country.month == null || (country.status.inYear && country.month in 1..12))
                require(country.againIn == null || (country.month != null && country.againIn in country.month + 1..12))
            }
        }
    }
}
