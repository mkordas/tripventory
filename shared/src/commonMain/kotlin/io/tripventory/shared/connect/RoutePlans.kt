package io.tripventory.shared.connect

/** UTC hour bounds with optional exact flight times. End is exclusive. */
data class DataStop(
    val key: String, val start: Long, val end: Long, val mb: Int,
    val covered: Boolean = false, val cancelled: Boolean = false, val transitOnly: Boolean = false,
    val startSecond: Long = start * 3600L, val endSecond: Long = end * 3600L,
) {
    init { require(key.isNotBlank() && end > start && mb >= 0 && endSecond > startSecond) }
}

/** Only verified first-use plans with a single shared pool and no unresolved limits. */
data class Plan(
    val sku: String, val verifiedKeys: Set<String>, val mb: Int, val hours: Int,
    val minor: Long?, val currency: String, val priceUntil: Long, val coverageUntil: Long,
    val linkUntil: Long, val availableUntil: Long, val hotspot: Boolean = false,
    val approved: Boolean = false, val repeatable: Boolean = false, val estimate: PlnEstimate? = null,
) {
    init {
        require(sku.isNotBlank() && mb > 0 && hours > 0)
        require(minor == null || minor in 0..1_000_000_000_000)
        require(currency.matches(Regex("[A-Z]{3}")))
    }

    fun current(now: Long): Plan? = when {
        !approved || now >= minOf(coverageUntil, linkUntil, availableUntil) -> null
        now >= priceUntil -> copy(minor = null)
        else -> this
    }
}

data class Selection(
    val stops: List<DataStop>, val assignments: List<String?>, val totalMinor: Long?,
    val currency: String?, val approximate: Boolean,
    val alternatives: List<Selection> = emptyList(),
) {
    val gaps get() = stops.filterIndexed { index, _ -> assignments[index] == null }
    val installations get() = assignments.filterNotNull().distinct().size
}

/** One purchase per SKU unless repeat purchases are expressly allowed. Limit search on large inputs and return the best complete assignment seen. */
fun selectPlans(
    route: List<DataStop>, catalogue: List<Plan>, now: Long, esim: Boolean,
    requireHotspot: Boolean = false, preferInstallations: Boolean = false,
): Selection {
    val stops = route.filterNot { it.cancelled || it.transitOnly || it.covered || it.mb == 0 }
        .sortedWith(compareBy(DataStop::startSecond, DataStop::endSecond, DataStop::key, DataStop::mb))
    val needs = stops.groupBy { it.key }
    val keys = needs.keys
    val candidates = catalogue.asSequence().filter { esim && (!requireHotspot || it.hotspot) }
        .mapNotNull { it.current(now) }.filter { plan ->
            plan.verifiedKeys.any { key ->
                needs[key].orEmpty().any { it.mb <= plan.mb && it.endSecond - it.startSecond in 1L..(plan.hours * 3600L) }
            }
        }
        .distinct().groupBy { it.sku }.values.mapNotNull { it.singleOrNull() }.sortedBy { it.sku }
    val priced = candidates.filter { it.minor != null }
    val foreign = priced.filter { it.currency != "PLN" }
    val convert = priced.map { it.currency }.distinct().size > 1 && foreign.all {
        it.estimate != null && it.estimate.until > now && it.estimate.minor in 1..1_000_000_000_000
    } && foreign.map { it.estimate?.date to it.estimate?.provider }.distinct().size == 1
    val eligible = if (!convert) candidates else candidates.map { plan ->
        if (plan.currency == "PLN" || plan.minor == null) plan
        else plan.copy(minor = requireNotNull(plan.estimate).minor, currency = "PLN")
    }
    // Single-stop comparisons use the same validated FX snapshot as the main ranking.
    // Keep distinct currency groups when conversion is unavailable. Never rank their amounts together.
    if (stops.size == 1) {
        val groups = eligible.filter { it.minor != null }.groupBy { it.currency }
            .entries.sortedBy { it.key }.map { it.value }
        if (groups.isNotEmpty()) {
            val choices = groups.flatMap { group ->
                group.sortedWith(compareBy<Plan>({ it.minor }, { it.sku }))
                    .take(if (groups.size == 1) 3 else 1)
                    .map { Selection(stops, listOf(it.sku), it.minor, it.currency, false) }
            }
            return choices.first().copy(alternatives = choices.drop(1))
        }
    }
    val bySku = mutableMapOf<String, Plan>()
    val byKey = eligible.flatMap { plan -> plan.verifiedKeys.filter(keys::contains).map { it to plan } }
        .groupBy({ it.first }, { it.second })
    data class Use(val startSecond: Long, val remaining: Int)
    val used = mutableMapOf<String, Use>()
    val picks = mutableListOf<String?>()
    val winners = mutableMapOf<String?, Selection>()
    var bestMissing = stops.size
    var budget = 100_000
    fun search(i: Int, missing: Int, cost: Long) {
        if (--budget < 0 || missing > bestMissing) return
        if (i == stops.size) {
            val selected = used.keys.map { bySku.getValue(it) }
            val unit = selected.map { it.currency }.distinct().singleOrNull()
            val total = cost.takeIf { unit != null && selected.all { it.minor != null } }
            if (missing < bestMissing) {
                winners.clear()
                bestMissing = missing
            }
            // Compare amounts only within a currency. Treat unpriced baskets separately.
            val group = unit.takeIf { total != null }
            val previous = winners[group]
            val count = used.size.compareTo(previous?.installations ?: Int.MAX_VALUE)
            val price = if (total != null) total.compareTo(previous?.totalMinor ?: Long.MAX_VALUE) else 0
            val order = if (preferInstallations) count.takeIf { it != 0 } ?: price else price.takeIf { it != 0 } ?: count
            if (previous == null || order < 0) {
                winners[group] = Selection(stops, picks.toList(), total, unit, false)
            }
            return
        }
        val stop = stops[i]
        for (plan in byKey[stop.key].orEmpty()) {
            if (budget <= 0) break
            val existing = used.keys.filter { bySku[it] == plan }
            val options = if (existing.isEmpty()) listOf(plan.sku) else if (plan.repeatable)
                existing + (plan.sku + "#" + (existing.size + 1)) else existing
            for (purchase in options) {
                if (budget <= 0) break
                val old = used[purchase]
                val pool = old ?: Use(stop.startSecond, plan.mb)
                if (stop.mb > pool.remaining || stop.endSecond - pool.startSecond !in 1L..(plan.hours * 3600L)) continue
                bySku[purchase] = plan
                used[purchase] = pool.copy(remaining = pool.remaining - stop.mb)
                picks.add(purchase)
                search(i + 1, missing, cost + if (old == null) plan.minor ?: 0L else 0L)
                picks.removeAt(i)
                if (old == null) used.remove(purchase) else used[purchase] = old
            }
        }
        picks.add(null)
        search(i + 1, missing + 1, cost)
        picks.removeAt(i)
    }
    if (stops.size > 96) {
        // Split deep routes without reusing a purchased pool across batches.
        val counts = mutableMapOf<String, Int>()
        val assignments = stops.chunked(96).flatMap { chunk ->
            val batch = selectPlans(chunk, eligible.filter { it.repeatable || it.sku !in counts },
                now, esim, requireHotspot, preferInstallations)
            val ids = batch.assignments.filterNotNull().distinct().associateWith { purchase ->
                val sku = purchase.substringBefore('#')
                val index = (counts[sku] ?: 0) + 1
                counts[sku] = index
                if (index == 1) sku else "$sku#$index"
            }
            batch.assignments.map { ids[it] }
        }
        return Selection(stops, assignments, null, null, true)
    }
    search(0, 0, 0)
    val variants = winners.values.sortedWith(compareBy<Selection>(
        { if (preferInstallations) it.installations else 0 },
        { it.totalMinor == null }, { it.installations }, { it.currency },
    ))
    val best = variants.firstOrNull() ?: Selection(stops, List(stops.size) { null }, null, null, true)
    return best.copy(approximate = budget <= 0, alternatives = variants.drop(1)
        .filter { it.totalMinor != null }.map { it.copy(approximate = budget <= 0) })
}
