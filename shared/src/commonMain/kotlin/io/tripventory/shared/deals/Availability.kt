package io.tripventory.shared.deals

import kotlinx.datetime.*
import kotlinx.serialization.Serializable
import kotlin.time.Instant
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

@Serializable enum class Repeat { ONCE, DAILY, WEEKLY, FORTNIGHT, MONTHLY }
@Serializable enum class Leave { ANY, NONE, ONE, LONG_WEEKEND }
@Serializable data class Transfer(val ride: Int, val checkIn: Int, val exit: Int, val back: Int) {
    fun valid() = listOf(ride, checkIn, exit, back).all { it in 0..720 }
}

data class Busy(val start: Instant, val end: Instant, val flexible: Boolean = false) {
    init { require(start < end) }
    fun overlaps(other: Busy) = start < other.end && other.start < end
}

private fun LocalDate.at(minute: Int, zone: DealZone, late: Boolean = false): Instant =
    zone.resolve(LocalDateTime(this,LocalTime(minute / 60,minute % 60)),late)

@Serializable data class TimeRule(
    val anchor: String, val zoneId: String, val begin: Int = 840, val days: Int = 2,
    val finish: Int = 1080, val repeat: Repeat = Repeat.FORTNIGHT,
    val until: String? = null, val skip: Set<String> = emptySet(), val flexible: Boolean = false,
) {
    fun valid() = runCatching {
        DealZone(zoneId)
        val first = LocalDate.parse(anchor)
        first.year in 1900..9999 && begin in 0..1439 && finish in 0..1439 &&
            days in 0..366 && (days > 0 || finish > begin) &&
            (until == null || LocalDate.parse(until) >= first) &&
            skip.size <= 500 && skip.all { LocalDate.parse(it) >= first }
    }.getOrDefault(false)

    /** Retain the last valid rule when an additional exception exceeds its storage bound. */
    fun withSkipped(date: LocalDate): TimeRule? = copy(skip = skip + date.toString()).takeIf { it.valid() }

    fun occurrences(from: LocalDate, through: LocalDate): Sequence<Busy> = sequence {
        require(valid() && from.daysUntil(through) in 0..4400)
        val zone = DealZone(zoneId)
        val first = LocalDate.parse(anchor)
        val last = minOf(through, until?.let { LocalDate.parse(it) } ?: through)
        val step = when (repeat) {
            Repeat.DAILY -> 1
            Repeat.WEEKLY -> 7
            Repeat.FORTNIGHT -> 14
            else -> 0
        }
        var day = maxOf(first, from.minus(days, DateTimeUnit.DAY))
        while (day <= last) {
            val matches = when (repeat) {
                Repeat.ONCE -> day == first
                Repeat.MONTHLY -> day.day == first.day
                else -> first.daysUntil(day) % step == 0
            }
            if (matches && day.toString() !in skip) {
                val start = day.at(begin, zone)
                val end = day.plus(days, DateTimeUnit.DAY).at(finish, zone, true)
                if (start < end) yield(Busy(start, end, flexible))
            }
            if (repeat == Repeat.ONCE) break
            day = day.plus(if (matches && step > 0) step else 1, DateTimeUnit.DAY)
        }
    }
}

@Serializable data class Schedule(
    val zoneId: String, val weekdays: Set<Int> = (1..5).toSet(),
    val start: Int = 540, val end: Int = 1020,
    val off: Set<String> = emptySet(), val working: Set<String> = emptySet(),
    val market: String? = null,
) {
    fun valid() = runCatching {
        DealZone(zoneId)
        weekdays.all { it in 1..7 } && start in 0..1439 && end in 0..1439 && start != end &&
            off.size + working.size <= 730 && off.intersect(working).isEmpty() &&
            (off + working).all { LocalDate.parse(it).year in 1900..9999 } &&
            (market == null || market.matches(Regex("[A-Z]{2}(/[A-Za-z0-9_-]{1,32}){0,2}")))
    }.getOrDefault(false)
}

data class Holidays(val projected: Set<String> = emptySet(), val official: Set<String> = emptySet()) {
    companion object {
        fun read(market: String, resource: String, corrections: String): Holidays {
            val base = market.split('/').take(2).joinToString("/")
            val forecast = mutableSetOf<String>()
            val verified = mutableSetOf<String>()
            for (line in (resource + "\n" + corrections).lineSequence().filter { it.isNotBlank() }) {
                val (key, year, mode, values) = line.split('\t')
                if (key != base && key != market) continue
                if (mode == "replace") forecast.removeAll { it.startsWith("$year-") }
                for (value in values.split(',')) {
                    if (value.endsWith("n")) continue
                    val day = "$year-${value.take(2)}-${value.substring(2,4)}"
                    if (mode == "projected") forecast.add(day) else verified.add(day)
                }
            }
            return Holidays(forecast, verified)
        }
    }
}

@Serializable data class Availability(
    val rules: List<TimeRule> = emptyList(), val schedule: Schedule? = null,
    val transfers: Map<String,Transfer> = mapOf("KRK" to Transfer(30,90,20,30), "KTW" to Transfer(90,90,20,90)),
    val onwardHours: Int = 0,
) {
    fun valid() = rules.size <= 100 && rules.all { it.valid() } &&
        (schedule == null || schedule.valid()) && onwardHours in setOf(0,24,48,72,168) &&
        transfers.size <= 30 && transfers.all { (key,v) -> key.matches(Regex("[A-Z]{3}")) && v.valid() }
}

data class Fit(val trip: Busy, val blocked: Boolean, val flexible: Boolean,
               val workMinutes: Map<LocalDate,Int>?, val possibleFree: Boolean, val longWeekend: Boolean, val zoneId: String)

private class BusyIndex(rows: List<Busy>) {
    private val spans = buildList<Busy> {
        for (next in rows.sortedBy { it.start }) {
            val previous = lastOrNull()
            if (previous != null && previous.end >= next.start)
                this[lastIndex] = previous.copy(end = maxOf(previous.end, next.end))
            else add(next)
        }
    }
    fun overlaps(trip: Busy): Boolean {
        val i = spans.binarySearch { if (it.end <= trip.start) -1 else 1 }.inv()
        return i < spans.size && spans[i].overlaps(trip)
    }
}

class AvailabilityIndex(
    val profile: Availability, from: LocalDate, through: LocalDate,
    extra: List<Busy> = emptyList(), private val holidays: Holidays = Holidays(),
    val complete: Boolean = true, private val coverage: CalendarWindow? = null,
) {
    private val lower = from.atStartOfDayIn(TimeZone.UTC)
    private val upper = through.plus(1, DateTimeUnit.DAY).atStartOfDayIn(TimeZone.UTC)
    private val hard: BusyIndex
    private val soft: BusyIndex
    init {
        require(profile.valid() && from.daysUntil(through) in 0..4380)
        val intervals = extra + profile.rules.flatMap {
            it.occurrences(from.minus(1,DateTimeUnit.DAY), through.plus(1,DateTimeUnit.DAY)).toList()
        }
        hard = BusyIndex(intervals.filterNot { it.flexible })
        soft = BusyIndex(intervals.filter { it.flexible })
    }

    fun evaluate(deal: Deal): Fit? {
        val base = profile.transfers[deal.origin] ?: return null
        val depart = deal.outbound.first().start - (base.ride + base.checkIn).minutes
        val back = deal.inbound.lastOrNull()
        val end = if (back == null) deal.outbound.last().end + profile.onwardHours.hours else {
            val transfer = profile.transfers[back.to] ?: return null
            back.end + (transfer.exit + transfer.back).minutes
        }
        if (depart < lower || end > upper || depart >= end) return null
        val trip = Busy(depart,end)
        val blocked = hard.overlaps(trip)
        val flexible = soft.overlaps(trip)
        val schedule = profile.schedule
        val homeZone = schedule?.zoneId ?: deal.originZoneId ?: deal.outbound.first().fromZone
        val covered = coverage==null || depart>=Instant.parse(coverage.from) && end<=Instant.parse(coverage.to)
        if (!complete || !covered || back == null || schedule == null || blocked)
            return Fit(trip,blocked,flexible,null,false,false,homeZone)
        val zone = DealZone(schedule.zoneId)
        val first = zone.local(depart).date
        val last = zone.local(Instant.fromEpochSeconds(end.epochSeconds, end.nanosecondsOfSecond.toLong()-1)).date
        val work = mutableMapOf<LocalDate,Int>()
        val overnight = schedule.end < schedule.start
        var day = if (overnight) first.minus(1,DateTimeUnit.DAY) else first
        var weekend = false
        while (day <= last) {
            val key = day.toString()
            if (day >= first && day.dayOfWeek.isoDayNumber >= 6) weekend = true
            if (key in schedule.working || (day.dayOfWeek.isoDayNumber in schedule.weekdays &&
                    key !in schedule.off && key !in holidays.official)) {
                val begin = maxOf(depart,day.at(schedule.start,zone))
                val next = if (overnight) day.plus(1,DateTimeUnit.DAY) else day
                val finish = minOf(end,next.at(schedule.end,zone,true))
                if (finish > begin) work[day] = ((finish - begin).inWholeMilliseconds + 59999).div(60000).toInt().coerceAtLeast(1)
            }
            day = day.plus(1,DateTimeUnit.DAY)
        }
        return Fit(trip,false,flexible,work,work.isNotEmpty() && work.keys.all {
            it.toString() !in schedule.working && it.toString() in holidays.projected
        }, weekend && first.daysUntil(last) in 2..4 && work.isEmpty(),homeZone)
    }
}

fun availabilityFor(rows: List<Deal>, profile: Availability, holidays: Holidays = Holidays(),
                    calendar: CalendarStatus = CalendarStatus(), now: Instant = kotlin.time.Clock.System.now()): AvailabilityIndex? {
    if (rows.isEmpty() || !profile.valid()) return null
    val from = rows.minOf { it.outbound.first().start }.toLocalDateTime(TimeZone.UTC).date.minus(2, DateTimeUnit.DAY)
    val to = rows.maxOf { (it.inbound.lastOrNull() ?: it.outbound.last()).end }
        .toLocalDateTime(TimeZone.UTC).date.plus(8, DateTimeUnit.DAY)
    if (from.daysUntil(to) !in 0..4380) return null
    val window = calendar.window.takeIf { calendar.selected }
    val spans = window?.spans.orEmpty().map { Busy(Instant.parse(it.start),Instant.parse(it.end),it.flexible) }
    return AvailabilityIndex(profile,from,to,spans,holidays,calendar.current(now),window)
}

@Serializable data class CalendarSpan(val start: String, val end: String, val flexible: Boolean)
@Serializable data class CalendarWindow(val from: String, val to: String, val spans: List<CalendarSpan>)
@Serializable data class CalendarStatus(
    val connected: Boolean = false, val selected: Boolean = false, val fresh: Boolean = false,
    val checked: String? = null, val revision: Long = 0, val window: CalendarWindow? = null,
) {
    fun current(now: Instant): Boolean = !selected || fresh && window!=null && checked!=null &&
        now >= Instant.parse(checked) && now < Instant.parse(checked) + 1.hours
}
