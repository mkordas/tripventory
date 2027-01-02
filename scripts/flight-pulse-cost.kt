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

fun main() {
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
