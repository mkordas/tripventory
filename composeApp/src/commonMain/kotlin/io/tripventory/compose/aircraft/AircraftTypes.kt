package io.tripventory.compose.aircraft

/** One aircraft type of the catalogue: its geometry and who is known for flying it. */
internal class AircraftType(val icao: String, val airframe: String, val iata: List<String>, val names: List<String>, val operators: List<String>,
    /** Airlines that fly a version of their own under the same designator, such as the 737-8-200 of Ryanair with its extra doors. */
    private val versions: Map<String, String> = emptyMap(),
) {
    fun airframe(slug: String?): String = versions[slug] ?: airframe
}

/**
 * Turns whatever a flight says about its aircraft into a type: an ICAO designator, an IATA code, a trade name or an unknown variant of a known family.
 * Returns null when nothing is known. A caller must then not show any particular model.
 */
internal class AircraftTypeResolver(types: List<AircraftType>) {
    val all: List<AircraftType> = types.filter { '*' !in it.icao && '?' !in it.icao }
    private val families = types.filter { it !in all }
    private val byIcao = all.associateBy { it.icao }
    private val byIata = HashMap<String, AircraftType>().apply { for (type in all) for (code in type.iata) getOrPut(code) { type } }
    private val byName = HashMap<String, AircraftType>().apply { for (type in all) for (name in type.names) getOrPut(plain(name)) { type } }

    fun icao(code: String): AircraftType? = byIcao[code]

    fun resolve(text: String?): AircraftType? {
        val code = text?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null
        byIcao[code]?.let { return it }
        byIata[code]?.let { return it }
        val name = plain(code)
        byName[name]?.let { return it }
        // "737-800 WINGLETS" and "A321-231": the longest name that the text starts with, never cutting through a number.
        val prefix = byName.keys.filter { it.length >= 3 && it.any(Char::isDigit) && name.startsWith(it) && !(it.last().isDigit() && name[it.length].isDigit()) }.maxByOrNull { it.length }
        if (prefix != null) return byName[prefix]
        if (code.length !in 3..4 || !code.any(Char::isDigit)) return null
        return families.firstOrNull { matches(it.icao, code) }?.let { AircraftType(code, it.airframe, emptyList(), emptyList(), byAirframe(it.airframe)) }
    }

    private fun byAirframe(airframe: String) = all.firstOrNull { it.airframe == airframe }?.operators.orEmpty()

    private fun matches(pattern: String, code: String): Boolean {
        val stem = pattern.trimEnd('*')
        if (code.length < stem.length || (code.length == stem.length && pattern.endsWith('*'))) return false
        if (!pattern.endsWith('*') && code.length != pattern.length) return false
        return stem.indices.all { stem[it] == '?' || stem[it] == code[it] }
    }

    companion object {
        private val makers = Regex("^(AIRBUS|BOEING|EMBRAER|BOMBARDIER|DE HAVILLAND CANADA|DE HAVILLAND|MCDONNELL DOUGLAS|DOUGLAS|TUPOLEV|ILYUSHIN|ANTONOV|YAKOVLEV|SUKHOI|COMAC|IRKUT|LOCKHEED|AVRO|BAE SYSTEMS|BRITISH AEROSPACE|FOKKER FOKKER|ATR ATR|SAAB SAAB)\\s+")

        fun plain(name: String): String = name.uppercase().replace(makers) { found ->
            // "FOKKER FOKKER 100" and "SAAB SAAB 340" of the catalogue keep one maker, because the number alone means nothing.
            when (found.groupValues[1]) { "FOKKER FOKKER" -> "FOKKER "; "ATR ATR" -> "ATR "; "SAAB SAAB" -> "SAAB "; else -> "" }
        }.filter { it.isLetterOrDigit() }

        fun parse(raw: String): AircraftTypeResolver = AircraftTypeResolver(raw.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val f = line.split('\t')
            require(f.size in 2..5) { "Aircraft type row: $line" }
            fun list(i: Int) = f.getOrElse(i) { "" }.split(',').filter(String::isNotEmpty)
            val airframes = list(1)
            AircraftType(f[0], airframes[0], list(2), list(3), list(4), airframes.drop(1).associate { it.substringBefore('=') to it.substringAfter('=') })
        }.toList())
    }
}
