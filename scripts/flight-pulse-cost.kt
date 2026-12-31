import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

// Synthetic UTC minutes from T-24h (inclusive) to departure (exclusive).
private enum class Mode { OFF, ECONOMY, WEBHOOK, DISRUPTION, EXHAUSTED }

private class FakeProvider {
    val attempts = AtomicInteger()
    val units = AtomicInteger()
    fun read() {
        attempts.incrementAndGet()
        units.addAndGet(1)
    }
}

private class Ledger(private val limit: Int) {
    private val last = ConcurrentHashMap<Int, Int>()
    private val spent = AtomicInteger()

    fun consider(flight: Int, minute: Int, mode: Mode, provider: FakeProvider) {
        if (mode == Mode.OFF) return
        val remaining = 1440 - minute
        val interval = when {
            remaining > 360 -> 360
            remaining > 120 -> 60
            remaining > 30 -> 15
            mode == Mode.DISRUPTION -> 5
            else -> 15
        }
        // In the webhook scenario a verified event covers each of the last two hours.
        if (mode == Mode.WEBHOOK && remaining <= 120) return
        last.compute(flight) { _, prior ->
            if (prior != null && minute - prior < interval) return@compute prior
            if (spent.getAndUpdate { if (it < limit) it + 1 else it } >= limit) return@compute prior
            provider.read()
            minute
        }
    }
}

private fun simulate(mode: Mode, people: Int, flights: Int): Pair<Int, Int> {
    val ledger = Ledger(if (mode == Mode.EXHAUSTED) 0 else 2500)
    val provider = FakeProvider()
    Executors.newFixedThreadPool(4).use { workers ->
        for (minute in 0 until 1440 step 5) {
            val requests = List(4) { replica ->
                workers.submit {
                    for (person in replica until people step 4) {
                        ledger.consider(person % flights, minute, mode, provider)
                    }
                }
            }
            requests.forEach { it.get() }
        }
    }
    return provider.attempts.get() to provider.units.get()
}

fun main(args: Array<String>) {
    val units = args[0].toInt()
    val limit = args[1].toInt()
    require(units in 1..100 && limit in 0..1000000)
    radarModel(units, limit)
    println("mode | 1/1 | 10/1 | 100/1 | 100/100 (attempts/units)")
    for (mode in Mode.entries) {
        val single = simulate(mode, 1, 1)
        val ten = simulate(mode, 10, 1)
        val hundred = simulate(mode, 100, 1)
        val distinct = simulate(mode, 100, 100)
        check(single == ten && ten == hundred)
        check(distinct.first == single.first * 100)
        if (mode == Mode.OFF || mode == Mode.EXHAUSTED) check(single.first == 0)
        else check(single.first > 0)
        println(mode.name + listOf(single, ten, hundred, distinct).joinToString("") { " | ${it.first}/${it.second}" })
    }
    println("NAIVE" + listOf(1, 10, 100, 100).joinToString("") { count ->
        val provider = FakeProvider()
        for (minute in 0 until 1440 step 5) repeat(count) { provider.read() }
        " | ${provider.attempts}/${provider.units}"
    })
}

// Capacity model only. One reservation per occurrence/date, independent of watch count.
private fun radarModel(units: Int, limit: Int) {
    val baseline = simulate(Mode.ECONOMY, 1, 1).first
    println("flights,watchers_per_flight,scenario,pulse_attempts,pulse_units,radar_attempts,radar_units,total_units,denials")
    val scenarios = mapOf("off" to 0, "hit" to 0, "unassigned" to 0, "cold" to 1, "midnight" to 2, "errors" to 6)
    for (flights in listOf(1, 100, 1000, 10000)) for (people in listOf(1, 50)) {
        for ((name, wanted) in scenarios) {
            val attempts = minOf(wanted, 5) * flights
            val admitted = minOf(attempts, limit / units)
            val pulse = baseline * flights
            println(listOf(flights, people, name, pulse, pulse * units, admitted, admitted * units,
                (pulse + admitted) * units, wanted * flights - admitted).joinToString(","))
        }
    }
}
