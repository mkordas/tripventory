package io.tripventory.compose.aircraft

import io.tripventory.compose.AirlineIdentity
import io.tripventory.compose.ResolvedFlightCarrier
import kotlinx.datetime.LocalDate

/** Everything that decides how an aircraft looks. Two flights with the same [key] share one picture. */
internal class AircraftAppearance(val type: AircraftType?, val airframe: AircraftAirframe, val livery: AircraftLivery, val markSha: String?, val airlineName: String?, val registration: String? = null) {
    val key: String get() = "${airframe.id}|${livery.id}|${registration.orEmpty()}"
    /** Only the fin is shown, because the type is not known. */
    val finOnly: Boolean get() = type == null

    override fun equals(other: Any?) = other is AircraftAppearance && other.key == key
    override fun hashCode() = key.hashCode()
}

/** Colours of a bundled airline mark, measured once by `scripts/generate-aircraft-liveries.py`. */
internal class AirlineBrandColors(val main: Int, val second: Int, val aspect: Float, val oneColor: Boolean, val plate: Boolean)

/** One design of one airframe. */
internal class SpecialAirframe(val registration: String, val slug: String, val since: String, val until: String, val type: String, val livery: AircraftLivery)

/** The immutable catalogue behind every aircraft picture: geometry, types, liveries and brand colours. */
internal class AircraftCatalogue(airframes: String, types: String, liveries: String, specials: String, brands: String) {
    val airframes: Map<String, AircraftAirframe> = AircraftAirframe.parse(airframes)
    val types: AircraftTypeResolver = AircraftTypeResolver.parse(types)
    val liveries: List<LiveryRow> = LiveryLanguage.rows(liveries)
    private val bySlug = this.liveries.groupBy { it.slug }
    private val current = liveries.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }.filter { it[2].isEmpty() && it[4].isEmpty() }.associate { it[0] to it[6] }
    val specials: Map<String, SpecialAirframe> = rows(specials).associate { f ->
        require(f.size == 6) { "Special airframe row: ${f[0]}" }
        val own = f[5]
        f[0] to SpecialAirframe(f[0], f[1], f[2], f[3], f[4], LiveryLanguage.parse(f[0], f[1], LiveryFidelity.AIRFRAME, own.removePrefix("+"), if (own.startsWith("+")) current.getValue(f[1]) else ""))
    }
    val brands: Map<String, AirlineBrandColors> = rows(brands).associate { f ->
        f[0] to AirlineBrandColors(LiveryLanguage.color(f[1]), LiveryLanguage.color(f[2]), f[3].toFloat(), f[4] == "m", f[4] == "p")
    }

    fun hasLivery(slug: String) = slug in bySlug

    /** The row for [family] on [date]; without a date the latest one. A day outside all known periods takes the nearest period. */
    fun livery(slug: String, family: String, date: LocalDate?): LiveryRow? {
        val rows = bySlug[slug] ?: return null
        val fitting = rows.filter { family in it.families }.ifEmpty { rows.filter { it.families.isEmpty() } }
        if (date == null) return fitting.maxByOrNull { it.until.ifEmpty { "9999" } }
        val day = date.toString()
        // A row without a first day is the older one of two whenever it has a last day.
        return fitting.filter { it.since <= day && (it.until.isEmpty() || day <= it.until) }.minByOrNull { it.until.ifEmpty { "9999" } }
            ?: fitting.minByOrNull { if (it.since > day) it.since else "9999${it.until}" }
    }

    /** An airline without an identity of its own, such as one that no longer flies, by its designator. */
    fun historicSlug(code: String, name: String, date: LocalDate?): String? {
        // Designators are given out again after some years, so the name has to agree as well.
        val words = name.lowercase().split(' ', '-').filter(String::isNotEmpty)
        val initials = words.joinToString("") { it.take(1) }
        val rows = liveries.filter { row -> code in row.codes && row.codes.size > 1 && (row.slug == initials || words.any { it == row.slug.substringBefore('-') || it == row.slug }) }
        return rows.firstOrNull { it.until.isEmpty() || (date != null && date.toString() <= it.until) }?.slug
    }

    fun fleet(slug: String): List<String> = bySlug[slug].orEmpty().flatMap { it.fleet }

    private fun rows(raw: String) = raw.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }.toList()
}

/**
 * Picks the livery for a flight. The order never changes: the airframe with its own design, the livery of the airline for this family, the livery of the airline,
 * a livery composed from the colours of its mark, and a plain neutral aircraft.
 */
internal class AircraftAppearanceResolver(private val catalogue: AircraftCatalogue, private val identities: List<AirlineIdentity>) {
    private val bySlug = identities.associateBy { it.slug }
    private val neutral = LiveryLanguage.parse("neutral", null, LiveryFidelity.NEUTRAL,
        "base F1F3F6; belly D3D8DE -0.45; tail 8FA3B8; r:aft 8FA3B8 -0.66 -0.5; r:post BAC7D4 -0.74 0.06 -0.5; engine D3D8DE; tip 8FA3B8")
    private val composed = HashMap<String, AircraftLivery>()

    fun type(code: String?): AircraftType? = catalogue.types.resolve(code)

    /**
     * The look of a flight, or null when neither the type nor the airline is known. The type wins over the registration, because a registration can move to another airframe;
     * a registration alone names the type only for the few airframes in `specials.tsv`.
     */
    fun flight(typeCode: String?, registration: String?, carrier: ResolvedFlightCarrier?, date: LocalDate?): AircraftAppearance? {
        val tail = registration?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val day = date?.toString()
        val special = tail?.let { catalogue.specials[it] }?.takeIf { s -> (day == null && s.until.isEmpty()) || (day != null && s.since <= day && (s.until.isEmpty() || day <= s.until)) }
        val type = catalogue.types.resolve(typeCode) ?: special?.let { catalogue.types.icao(it.type) }
        val slug = slug(carrier, date)
        if (type != null && special != null && special.type == type.icao && (slug == null || slug == special.slug)) {
            return of(type, special.livery, special.slug, carrier?.name, tail)
        }
        if (slug == null && carrier?.identity == null && type == null) return null
        return appearance(type, slug, carrier?.identity ?: carrier?.sharedIdentities?.firstOrNull(), carrier?.name, date, tail)
    }

    /** The aircraft [type] in the livery of the airline [slug], or a neutral one. */
    fun of(type: AircraftType?, slug: String?, date: LocalDate? = null): AircraftAppearance? {
        if (type == null && slug == null) return null
        return appearance(type, slug, slug?.let(bySlug::get), slug?.let(bySlug::get)?.name, date, null)
    }

    fun slug(carrier: ResolvedFlightCarrier?, date: LocalDate?): String? {
        if (carrier == null) return null
        return (carrier.identity ?: carrier.sharedIdentities.firstOrNull())?.slug ?: catalogue.historicSlug(carrier.code, carrier.name, date)
    }

    private fun appearance(type: AircraftType?, slug: String?, identity: AirlineIdentity?, name: String?, date: LocalDate?, registration: String?): AircraftAppearance {
        val family = type?.let { catalogue.airframes.getValue(it.airframe).family }.orEmpty()
        // Airlines of one group that fly under one mark share its livery.
        val painted = slug?.takeIf(catalogue::hasLivery) ?: identity?.let { own -> identities.firstOrNull { it.markSha == own.markSha && catalogue.hasLivery(it.slug) }?.slug }
        val row = painted?.let { catalogue.livery(it, family, date) }
        if (row != null) return of(type, row.livery, painted, name, registration)
        val brand = identity?.let { catalogue.brands[it.markSha] } ?: return of(type, neutral, null, name, registration)
        return of(type, composed.getOrPut(identity.slug) { ProceduralLiveryGenerator.compose(identity.slug, identity.name, brand) }, identity.slug, name, registration)
    }

    private fun of(type: AircraftType?, livery: AircraftLivery, slug: String?, name: String?, registration: String?) = AircraftAppearance(
        type, catalogue.airframes.getValue(type?.airframe(slug) ?: "fin"), livery, slug?.let(bySlug::get)?.markSha, name ?: slug?.let(bySlug::get)?.name, registration)
}

/** Composes a livery from the colours of a mark. The result is deliberately simple, and [LiveryFidelity.COMPOSED] keeps anyone from calling it the real one. */
internal object ProceduralLiveryGenerator {
    fun compose(slug: String, name: String, brand: AirlineBrandColors): AircraftLivery {
        val main = brand.main
        val second = if (brand.second != main) brand.second else blend(main, 0xFFFFFF, 0.5f)
        val word = brand.aspect > 2.1f || brand.plate
        val light = luminance(main) > 0.55f
        // Words lie on white, so a pale colour is darkened until it can be read.
        val ink = (0..12).asSequence().map { blend(main, 0x10151F, it * 0.07f) }.first { luminance(it) <= 0.24f || it == blend(main, 0x10151F, 0.84f) }
        val m = hex(main); val s = hex(second)
        val variant = slug.fold(7) { sum, c -> (sum * 31 + c.code) and 0xffff } % 3
        val sweep = when (variant) {
            0 -> "r:aft $m -0.66 -0.55; r:post $s -0.73 0.05 -0.55"
            1 -> "r:aft $m -0.80 0.28; r:post $s -0.86 0.06 0.28"
            else -> "r:aft $m -0.75 -0.15 0.8; r:post $s -0.83 0.06 -0.15 0.8"
        }
        // A mark of several colours keeps them on a white fin; a mark of one colour is reversed out of the brand colour.
        val fin = when {
            word -> "tail $m; v:post $s 0.10 0.13 0.55; v:post ${if (light) hex(ink) else "FFFFFF"} -0.08 0.05 0.55; $sweep"
            brand.oneColor -> "tail $m; $sweep; mark f 0.03 0.50 ${size(brand)} ${if (light) hex(ink) else "FFFFFF"}"
            else -> "tail FFFFFF; r:aft $m -0.30 0.40; r:post $s -0.37 0.05 0.40; f:band $m -0.48 0.05 x=0.04..0.93; mark f 0.0 0.50 ${size(brand)}"
        }
        val side = if (word && !brand.plate && luminance(main) < 0.62f) "mark b 0.26 0.50 ${number(min(0.46f, 1.9f / brand.aspect))}"
            else "title \"${name.replace("\"", "").replace(";", "")}\" ${hex(ink)} 0.27 0.62 ${if (name.length <= 11) "0.27" else if (name.length <= 17) "0.22" else "0.18"} bold"
        return LiveryLanguage.parse("$slug*", slug, LiveryFidelity.COMPOSED, "base FFFFFF; engine ${if (variant == 1) m else "FFFFFF"}; tip $m; $fin; $side")
    }

    private fun min(a: Float, b: Float) = if (a < b) a else b
    private fun size(brand: AirlineBrandColors) = number(if (brand.aspect > 1f) 0.58f / brand.aspect else 0.56f)
    private fun number(value: Float) = ((value * 100).toInt() / 100f).toString()
    private fun hex(color: Int) = color.toString(16).padStart(6, '0').uppercase()

    fun luminance(color: Int): Float = 0.2126f * LINEAR[color shr 16 and 255] + 0.7152f * LINEAR[color shr 8 and 255] + 0.0722f * LINEAR[color and 255]

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun part(shift: Int) = ((a shr shift and 255) + ((b shr shift and 255) - (a shr shift and 255)) * t).toInt() shl shift
        return part(16) or part(8) or part(0)
    }
}

/** A past flight, reduced to what the choice of a picture needs. */
internal class AircraftFlight(val type: AircraftType?, val slug: String?, val date: String, val airline: String? = null)

/** Chooses the aircraft that stands for an airline and the airline that stands for an aircraft type. The same history always gives the same choice. */
internal class RepresentativeAircraftSelector(private val catalogue: AircraftCatalogue) {
    /** The type the traveller flew most with the airline, then the one the airline is known for, then any type it is known to have flown. */
    fun typeFor(slug: String, flights: List<AircraftFlight>): AircraftType? =
        favourite(flights.filter { it.slug == slug && it.type != null }.groupBy { it.type!!.icao }, clear = false)?.let { code -> flights.first { it.type?.icao == code }.type }
            ?: catalogue.fleet(slug).firstNotNullOfOrNull(catalogue.types::icao)
            ?: catalogue.types.all.firstOrNull { slug in it.operators }

    /**
     * The airline the traveller flew most on the type; without a clear favourite, that of the last flight; then a real operator that no neighbouring card in [used] shows.
     * Null leaves the aircraft neutral.
     */
    fun airlineFor(type: AircraftType, flights: List<AircraftFlight>, used: Set<String> = emptySet()): String? {
        val own = flights.filter { it.type?.icao == type.icao && it.slug != null }
        favourite(own.groupBy { it.slug!! }, clear = true)?.let { return it }
        own.maxWithOrNull(compareBy<AircraftFlight> { it.date }.thenByDescending { it.slug })?.let { return it.slug }
        return type.operators.firstOrNull { it !in used } ?: type.operators.firstOrNull()
    }

    private fun favourite(groups: Map<String, List<AircraftFlight>>, clear: Boolean): String? {
        val order = groups.entries.sortedWith(compareByDescending<Map.Entry<String, List<AircraftFlight>>> { it.value.size }.thenByDescending { e -> e.value.maxOf { it.date } }.thenBy { it.key })
        if (clear && order.size > 1 && order[0].value.size == order[1].value.size) return null
        return order.firstOrNull()?.key
    }
}
