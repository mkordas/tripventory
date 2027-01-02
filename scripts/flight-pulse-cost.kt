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

// One burst per logical refresh. Followers share the leader's result or refusal.
private data class Burst(var http: Int = 0, var joined: Int = 0, var hits: Int = 0, var denied: Int = 0) {
    fun request(people: Int, cached: Boolean, allowed: Boolean, deduplicate: Boolean = true) {
        repeat(people) { watcher ->
            when {
                cached -> hits++
                deduplicate && watcher != 0 -> joined++
                allowed -> http++
                else -> denied++
            }
        }
    }
}

private fun radarModel(units: Int, limit: Int) {
    val baseline = simulate(Mode.ECONOMY, 1, 1).first
    val plan = System.getenv("PULSE_MODEL_BUDGET")?.toInt() ?: 40000
    require(plan in 0..1000000)
    val shared = Burst().apply { request(50, false, true) }
    val broken = Burst().apply { request(50, false, true, deduplicate = false) }
    check(shared.http == 1 && shared.joined == 49 && broken.http == 50)
    println("flights,watchers_per_flight,scenario,logical,pulse_http,pulse_units,radar_http,radar_units,total_units,hits,joined,pulse_denials,radar_denials")
    val scenarios = mapOf("off" to 0, "hit" to 1, "unassigned" to 0, "cold" to 1, "midnight" to 2, "errors" to 6)
    for (flights in listOf(1, 100, 1000, 10000)) for (people in listOf(1, 50)) {
        for ((name, wanted) in scenarios) {
            val pulse = Burst()
            val radar = Burst()
            // Reserve baseline traffic first. Radar cannot consume protected Pulse capacity.
            repeat(baseline * flights) { pulse.request(people, false, (pulse.http + 1) * units <= plan) }
            val remaining = minOf(limit, plan - pulse.http * units)
            repeat(flights) { flight ->
                repeat(wanted) { attempt ->
                    radar.request(people, name == "hit", flight < pulse.http && attempt < 5 && (radar.http + 1) * units <= remaining)
                }
            }
            val total = (pulse.http + radar.http) * units
            val logical = (baseline + wanted) * flights * people
            check(total <= plan && radar.http * units <= limit)
            check(logical == pulse.http + radar.http + radar.hits + pulse.joined + radar.joined + pulse.denied + radar.denied)
            println(listOf(flights, people, name, logical, pulse.http, pulse.http * units, radar.http,
                radar.http * units, total, radar.hits, radar.joined + pulse.joined, pulse.denied, radar.denied).joinToString(","))
        }
    }
}
