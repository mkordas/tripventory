package io.tripventory.geography.application

import java.text.Normalizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Referential-integrity checks for the official UNESCO catalogue (TV-232). */
class UnescoManifestTest {
    private fun resource(path: String): List<String> =
        checkNotNull(javaClass.classLoader.getResourceAsStream(path)) { "missing $path" }
            .readBytes().toString(Charsets.UTF_8).lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }

    private val siteRows = resource("catalogue/sets/unesco-sites.tsv").map { it.split('\t') }
    private val sites = siteRows.drop(1)
    private val componentRows = resource("catalogue/sets/unesco-components.tsv").map { it.split('\t') }.drop(1)
    private val locales = listOf("en", "pl", "de", "es", "fr", "it", "pt")
    private val iso3Codes: Set<String> by lazy {
        val territoryJson = checkNotNull(
            javaClass.classLoader.getResourceAsStream("catalogue/iso-territories.json")
        ).use { String(it.readBytes(), Charsets.UTF_8) }
        Regex("\"isoAlpha3\"\\s*:\\s*\"([A-Z]{3})\"")
            .findAll(territoryJson)
            .map { it.groupValues[1] }
            .toSet()
    }

    private fun properties(path: String): Map<String, String> {
        val entries = resource(path).map { line ->
            val separator = line.indexOf('=')
            assertTrue(separator > 0, "invalid properties entry in $path: $line")
            val key = line.substring(0, separator)
            val value = line.substring(separator + 1)
            assertTrue(value.isNotBlank(), "blank value for $key in $path")
            key to value
        }
        assertEquals(entries.size, entries.map { it.first }.toSet().size, "duplicate keys in $path")
        return entries.toMap()
    }

    private val sourceMetadata by lazy { properties("catalogue/sets/unesco-source.properties") }

    @Test
    fun theManifestMatchesThePublishedOfficialRecordCount() {
        val manifestCount = sourceMetadata["record_count"]?.toIntOrNull()
        val officialCount = sourceMetadata["official_record_count"]?.toIntOrNull()
        assertTrue(manifestCount != null && manifestCount > 0, "missing snapshot record_count")
        assertTrue(officialCount != null && officialCount > 0, "missing official record_count")
        assertEquals(manifestCount, sites.size, "manifest count does not match snapshot metadata")
        assertEquals("whc001", sourceMetadata["dataset_id"])
        assertEquals("CC BY-SA 4.0", sourceMetadata["license"])
        if (sourceMetadata["catalogue_status"] == "complete") {
            assertEquals(officialCount, sites.size, "manifest must contain every official UNESCO source record")
        } else {
            assertEquals("refresh_pending", sourceMetadata["catalogue_status"])
        }
        assertEquals(sites.size, sites.map { it[0] }.toSet().size, "duplicate UNESCO IDs")
        assertEquals(
            listOf(
                "unesco_ref", "wikidata_id", "latitude", "longitude",
                "country_codes", "city_geonames_id", "component_count"
            ),
            siteRows.first()
        )
        assertTrue(sites.all { it.size == 7 })
        assertTrue(sites.all { Regex("[0-9]+").matches(it[0]) }, "UNESCO refs must be numeric")
        assertTrue(sites.all { it[1].isEmpty() || Regex("Q[0-9]+").matches(it[1]) }, "invalid Wikidata ID")
        assertTrue(sites.all { it[6].toIntOrNull() != null && it[6].toInt() >= 0 })
    }

    @Test
    fun coordinatesAreValidOrHonestlyBlankAsAPair() {
        sites.forEach { row ->
            val hasLatitude = row[2].isNotEmpty()
            val hasLongitude = row[3].isNotEmpty()
            assertEquals(hasLatitude, hasLongitude, "partial coordinate for UNESCO ${row[0]}")
            if (hasLatitude) {
                val latitude = row[2].toDoubleOrNull()
                val longitude = row[3].toDoubleOrNull()
                assertTrue(latitude != null && latitude.isFinite() && latitude in -90.0..90.0, "bad latitude for UNESCO ${row[0]}")
                assertTrue(longitude != null && longitude.isFinite() && longitude in -180.0..180.0, "bad longitude for UNESCO ${row[0]}")
            }
        }
        assertTrue(sites.count { it[2].isEmpty() } <= 5, "unexpected number of missing official locators")
    }

    @Test
    fun countryCodesAreKnownIsoAlpha3OrExplicitCuratedGeographicKeys() {
        assertTrue(iso3Codes.isNotEmpty(), "ISO territory catalogue could not be read")
        val codes = sites.flatMap { it[4].split('|').filter(String::isNotEmpty) }
        assertTrue(codes.all { Regex("[A-Z]{3}").matches(it) || it == "KOSOVO" }, "country codes must be ISO alpha-3 or an explicit curated geographic key")
        val unknown = codes.filterNot { it in iso3Codes || it == "KOSOVO" }.distinct().sorted()
        assertTrue(unknown.isEmpty(), "unknown ISO alpha-3 codes: $unknown")
        assertTrue("DDR" !in codes && "SUN" !in codes, "historical country codes must be normalized")
        assertTrue(sites.count { it[4].contains('|') } >= 45, "transboundary properties missing")
        assertTrue(sites.all { it[4].isNotEmpty() }, "every UNESCO property must have a geographic country")
        assertEquals("PSE", sites.single { it[0] == "148" }[4], "Old City of Jerusalem must use its geographic country")
        val overrides = sourceMetadata.getValue("geographic_country_overrides").split(',').associate {
            it.substringBefore(':') to it.substringAfter(':')
        }
        overrides.forEach { (ref, expected) ->
            assertEquals(expected, sites.single { it[0] == ref }[4], "geographic attribution for UNESCO $ref")
        }
        assertEquals("CUW", overrides["819"])
        assertEquals("GRL", overrides["1149"])
        assertEquals("KOSOVO", overrides["724"])
        assertEquals("AUS|NFK", overrides["1306"])
        assertEquals("USA|UMI", overrides["1326"])
        assertEquals("es:58,pt:92", sourceMetadata["locale_capitalization_overrides"])
        assertEquals("DEU", sites.single { it[0] == "534" }[4], "Dessau-Wörlitz must use current Germany code")
        assertEquals("UZB", sites.single { it[0] == "602" }[4], "Bukhara must use current Uzbekistan code")
    }

    @Test
    fun cityLinksAreNumericGeonamesIds() {
        val linked = sites.map { it[5] }.filter(String::isNotEmpty)
        assertTrue(linked.all { it.all(Char::isDigit) })
    }

    @Test
    fun localizedNamesDoNotRegressKnownTranslationCorrections() {
        val polish = properties("catalogue/sets/unesco-i18n/pl.properties")
        val german = properties("catalogue/sets/unesco-i18n/de.properties")
        val spanish = properties("catalogue/sets/unesco-i18n/es.properties")
        val french = properties("catalogue/sets/unesco-i18n/fr.properties")
        val italian = properties("catalogue/sets/unesco-i18n/it.properties")
        val portuguese = properties("catalogue/sets/unesco-i18n/pt.properties")

        assertEquals("Park Narodowy Ichkeul", polish["unesco.8.name"])
        assertEquals("Miasto Bamberg", polish["unesco.624.name"])
        assertEquals("Zespół archeologiczny Mérida", polish["unesco.664.name"])
        assertEquals("Festung Suomenlinna", german["unesco.583.name"])
        assertEquals("Redwood-Nationalparks und Staatsparks", german["unesco.134.name"])
        assertEquals("Altstadt von Segovia und ihr Aquädukt", german["unesco.311.name"])
        assertEquals("Historisches Zentrum von Porto, Brücke Dom Luís I und Kloster Serra do Pilar", german["unesco.755.name"])
        assertEquals("Stadt Graz: Historisches Zentrum und Schloss Eggenberg", german["unesco.931.name"])
        assertEquals("Nationalparks Phong Nha-Ke Bang und Hin Nam No", german["unesco.951.name"])
        assertEquals("Antike Stadt Chersonesos Taurica und ihre Chora", german["unesco.1411.name"])
        assertEquals("Stadt Luang Prabang", german["unesco.479.name"])
        assertEquals("Altstadt von Galle und ihre Befestigungsanlagen", german["unesco.451.name"])
        assertEquals("Cidade histórica de Grand-Bassam", portuguese["unesco.1322.name"])
        assertEquals("Ruínas de León Viejo", portuguese["unesco.613.name"])
        assertEquals("Miasto Quito", polish["unesco.2.name"])
        assertEquals("Dolna Dolina Awash", polish["unesco.10.name"])
        assertEquals(
            "Historyczne centrum Rzymu, posiadłości Stolicy Apostolskiej korzystające w mieście z praw eksterytorialnych oraz Bazylika św. Pawła za Murami",
            polish["unesco.91.name"]
        )
        assertEquals("Parki Narodowe i Stanowe Redwood", polish["unesco.134.name"])
        assertEquals("Park Mokradeł iSimangaliso i Park Narodowy Maputo", polish["unesco.914.name"])
        assertEquals("Stare Miasto Segowii i jego akwedukt", polish["unesco.311.name"])
        assertEquals("Historyczne centrum Porto, most Ludwika I i klasztor Serra do Pilar", polish["unesco.755.name"])
        assertEquals("Starożytne miasto Chersonez Taurydzki i jego chora", polish["unesco.1411.name"])
        assertEquals("Starożytne miasto Damaszku", polish["unesco.20.name"])
        assertEquals("Dolna Dolina Omo", polish["unesco.17.name"])
        assertEquals("Skalne kościoły w Lalibeli", polish["unesco.18.name"])
        assertEquals("Narodowy Rezerwat Ptaków Djoudj", polish["unesco.25.name"])
        assertEquals("Nationales Vogelschutzgebiet Djoudj", german["unesco.25.name"])
        assertEquals("Santuario nacional de Aves de Djoudj", spanish["unesco.25.name"])
        assertEquals("Unteres Omo-Tal", german["unesco.17.name"])
        assertEquals("Antike Stadt Bosra", german["unesco.22.name"])
        assertEquals("Parque nacional de Kakadu", portuguese["unesco.147.name"])
        assertEquals("Parques nacionais e estaduais de Redwood", portuguese["unesco.134.name"])
        assertEquals("Cidade velha de Segóvia e seu aqueduto", portuguese["unesco.311.name"])
        assertEquals("Cidade de Luxemburgo: bairros antigos e fortificações", portuguese["unesco.699.name"])
        assertEquals("Centro histórico do Porto, ponte Luís I e mosteiro da Serra do Pilar", portuguese["unesco.755.name"])
        assertEquals("Centro histórico da cidade de Salzburgo", portuguese["unesco.784.name"])
        assertEquals("Centro histórico da cidade de Pienza", portuguese["unesco.789.name"])
        assertEquals("Cidade antiga de Quersoneso Táurico e sua chora", portuguese["unesco.1411.name"])
        assertEquals("Centro histórico de Şəki com o palácio do Khan", portuguese["unesco.1549.name"])
        assertEquals("Bassa valle dell’Omo", italian["unesco.17.name"])
        assertEquals("Parques nacionales y estatales de Redwood", spanish["unesco.134.name"])
        assertEquals("Centro histórico de Oporto, puente Dom Luís I y monasterio de Serra do Pilar", spanish["unesco.755.name"])
        assertEquals("Centro histórico de Cracovia", spanish["unesco.29.name"])
        assertEquals("Minas reales de sal de Wieliczka y Bochnia", spanish["unesco.32.name"])
        assertEquals(
            "Auschwitz-Birkenau. Camp allemand nazi de concentration et d'extermination (1940-1945)",
            french["unesco.31.name"]
        )
        assertEquals("Parcs nationaux et d'État de Redwood", french["unesco.134.name"])
        assertEquals("Vale inferior do Omo", portuguese["unesco.17.name"])
        assertEquals("Fuertes y castillos de las regiones de Volta, Gran Acra, Central y Occidental", spanish["unesco.34.name"])
        assertEquals("La Gran Barrera de Coral", spanish["unesco.154.name"])
        assertEquals("Centro de la ciudad modernista de Gdynia", spanish["unesco.1715.name"])
        assertEquals("Historyczne centrum Krakowa", polish["unesco.29.name"])
        assertEquals("Puszcza Białowieska", polish["unesco.33.name"])
        assertEquals("Dzieła Antoniego Gaudíego", polish["unesco.320.name"])
        assertEquals("Modernistyczne centrum Gdyni", polish["unesco.1715.name"])
        assertEquals("Kölner Dom", german["unesco.292.name"])
        assertEquals("Wallfahrtskirche von Wies", german["unesco.271.name"])
        assertEquals("Modernistisches Stadtzentrum von Gdynia", german["unesco.1715.name"])
        assertEquals("Catedral de Colônia", portuguese["unesco.292.name"])
        assertEquals("Mosteiro de Rila", portuguese["unesco.216.name"])
        assertEquals("Cidade sagrada de Kandy", portuguese["unesco.450.name"])
        assertEquals("Centro da cidade modernista de Gdynia", portuguese["unesco.1715.name"])
        assertEquals("Wyspa Macquarie", polish["unesco.629.name"])
        assertEquals("Hanzeatyckie miasto Visby", polish["unesco.731.name"])
        assertEquals("Obszar Starego Mostu w Starym Mieście Mostar", polish["unesco.946.name"])
        assertEquals("Wachauer Kulturlandschaft", german["unesco.970.name"])
        assertEquals("Historische Kulturlandschaft der Weinregion Tokaj", german["unesco.1063.name"])
        assertEquals("Santuário de fauna e flora de Malpelo", portuguese["unesco.1216.name"])
        assertEquals("Paisagem cultural de Zagori", portuguese["unesco.1695.name"])
        assertEquals("Opera w Sydney", polish["unesco.166.name"])
        assertEquals("Starożytny kompleks architektoniczny w górach Wudang", polish["unesco.705.name"])
        assertEquals("Kompleks W-Arly-Pendjari", polish["unesco.749.name"])
        assertEquals("Historyczne obszary Baekje", polish["unesco.1477.name"])
        assertEquals("Dinosaurier-Provinzpark", german["unesco.71.name"])
        assertEquals("Opernhaus von Sydney", german["unesco.166.name"])
        assertEquals("Schloss Blenheim", german["unesco.425.name"])
        assertEquals("Robben Island", german["unesco.916.name"])
        assertEquals("Robben Island", french["unesco.916.name"])
        assertEquals("Großes Barriereriff", german["unesco.154.name"])
        assertEquals("Das antike Jericho / Tell es-Sultan", german["unesco.1687.name"])
        assertEquals("Zamek Wartburg", polish["unesco.897.name"])
        assertEquals("Wartburg", german["unesco.897.name"])
        assertEquals("Jongmyo-Schrein", german["unesco.738.name"])
        assertEquals("Weinbauterrassen von Lavaux", german["unesco.1243.name"])
        assertEquals("Teatros de la Amazonía", spanish["unesco.1774.name"])
        assertEquals("Terraços vinícolas de Lavaux", portuguese["unesco.1243.name"])
        assertEquals("Getbol, planícies de maré coreanas", portuguese["unesco.1591.name"])
        assertEquals("Wąwóz Ironbridge", polish["unesco.371.name"])
        assertEquals("Burg San Pedro de la Roca in Santiago de Cuba", german["unesco.841.name"])
        assertEquals("Zamek San Pedro de la Roca w Santiago de Cuba", polish["unesco.841.name"])
        assertEquals("Coluna da Santíssima Trindade de Olomouc", portuguese["unesco.859.name"])
        assertEquals("Cáucaso Ocidental", portuguese["unesco.900.name"])
        assertEquals("Tower of London", polish["unesco.488.name"])
        assertEquals("Tower of London", german["unesco.488.name"])
        assertEquals("Megality Carnac i wybrzeża Morbihan", polish["unesco.1725.name"])
        assertEquals("Sundarbany", polish["unesco.798.name"])
        assertEquals("Sundarbans", portuguese["unesco.798.name"])
        assertEquals("Kolej Retycka w krajobrazach Albula i Bernina", polish["unesco.1276.name"])
        assertEquals("Estação baleeira basca de Red Bay", portuguese["unesco.1412.name"])
        assertEquals("Locais funerários e memoriais da Primeira Guerra Mundial (Frente Ocidental)", portuguese["unesco.1567.name"])
        assertEquals("Stare miasta Dżenne", polish["unesco.116.name"])
        assertEquals("Altstädte von Djenné", german["unesco.116.name"])
        assertEquals("Freiheitsstatue", german["unesco.307.name"])
        assertEquals("Nan Madol: centro ceremonial de Micronesia oriental", spanish["unesco.1503.name"])
        assertEquals(
            "Auschwitz-Birkenau. Campo alemão nazi de concentração e extermínio (1940–1945)",
            portuguese["unesco.31.name"]
        )
        assertEquals("Grande Muralha da China", portuguese["unesco.438.name"])
        assertEquals("Wielki Mur Chiński", polish["unesco.438.name"])



        assertEquals("Medyna Tunisu", polish["unesco.36.name"])
        assertEquals("Pałac i park w Wersalu", polish["unesco.83.name"])
        assertEquals("Monastyr Rilski", polish["unesco.216.name"])
        assertEquals("Historyczne dzielnice Stambułu", polish["unesco.356.name"])
        assertEquals("Katedra, Alkazar i Archiwum Indii w Sewilli", polish["unesco.383.name"])
        assertEquals("Lubeka, miasto hanzeatyckie", polish["unesco.272.name"])
        assertEquals("Stätte von Palmyra", german["unesco.23.name"])
        assertEquals("Archäologischer Park und Ruinen von Quiriguá", german["unesco.149.name"])
        assertEquals("Monumento nacional das ruínas de Khami", portuguese["unesco.365.name"])
        assertEquals("Cidade Hanseática de Lübeck", portuguese["unesco.272.name"])
        assertEquals("Cidade histórica de Guanajuato e minas adjacentes", portuguese["unesco.482.name"])
        assertEquals("Hanzeatyckie miasto Visby", polish["unesco.731.name"])
        assertEquals("Klasyczne ogrody Suzhou", polish["unesco.813.name"])
        assertEquals("Stare Miasto Lunenburg", polish["unesco.741.name"])
        assertEquals("Steinstadt Sansibar", german["unesco.173.name"])
        assertEquals("Historische Stätte von Lyon", german["unesco.872.name"])
        assertEquals("Cidade medieval de Rodes", portuguese["unesco.493.name"])
        assertEquals("Centro histórico de Vilnius", portuguese["unesco.541.name"])

        // Full property scope must survive localization.
        assertEquals("Schutzgebiete des Cerrado: Nationalparks Chapada dos Veadeiros und Emas", german["unesco.1035.name"])
        assertEquals("Misje jezuickie Guaranów: San Ignacio Miní, Santa Ana, Nuestra Señora de Loreto i Santa María Mayor (Argentyna), ruiny São Miguel das Missões (Brazylia)", polish["unesco.275.name"])
        assertEquals("Rio de Janeiro: paisagens cariocas entre a montanha e o mar", portuguese["unesco.1100.name"])

        // Deep-audit corrections: native exonyms, English conjunctions, and PT sentence case.
        assertEquals("Pafos", polish["unesco.79.name"])
        assertEquals("Babilon", polish["unesco.278.name"])
        assertEquals("Tyr", polish["unesco.299.name"])
        assertEquals("Obszar ochrony Guanacaste", polish["unesco.928.name"])
        assertEquals("Efez", polish["unesco.1018.name"])
        assertEquals("Twyfelfontein lub /Ui-//aes", polish["unesco.1255.name"])
        assertEquals("Talajocka Minorka", polish["unesco.1528.name"])
        assertEquals("Brasília", polish["unesco.445.name"])
        assertEquals("Ephesos", german["unesco.1018.name"])
        assertEquals("Twyfelfontein oder /Ui-//aes", german["unesco.1255.name"])
        assertEquals("Twyfelfontein o /Ui-//aes", italian["unesco.1255.name"])
        assertEquals("Pafos", portuguese["unesco.79.name"])
        assertEquals("Babilônia", portuguese["unesco.278.name"])
        assertEquals("Tiro", portuguese["unesco.299.name"])
        assertEquals("Éfeso", portuguese["unesco.1018.name"])
        assertEquals("Twyfelfontein ou /Ui-//aes", portuguese["unesco.1255.name"])
        assertEquals("Menorca talayótica", portuguese["unesco.1528.name"])
        assertEquals("Planetário de Eisinga em Franeker", portuguese["unesco.1683.name"])
        assertEquals("Parques nacionais e estaduais de Redwood", portuguese["unesco.134.name"])
        assertEquals("Palácios reais de Abomei", portuguese["unesco.323.name"])
        assertEquals("Palácios imperiais das dinastias Ming e Qing em Pequim e Shenyang", portuguese["unesco.439.name"])
        assertEquals("Túmulos imperiais das dinastias Ming e Qing", portuguese["unesco.1004.name"])
        assertEquals("Locais sagrados e rotas de peregrinação nos Montes Kii", portuguese["unesco.1142.name"])
        assertEquals("Planaltos centrais do Sri Lanka", portuguese["unesco.1203.name"])
        assertEquals("Túmulos reais da dinastia Joseon", portuguese["unesco.1319.name"])
        assertEquals("Paisagem cultural de Risco Caído e das montanhas sagradas de Gran Canaria", portuguese["unesco.1578.name"])

        assertEquals("Minas reais de sal de Wieliczka e Bochnia", portuguese["unesco.32.name"])
        assertEquals("Das grandes salinas de Salins-les-Bains às salinas reais de Arc-et-Senans: produção de sal em tachos abertos", portuguese["unesco.203.name"])
        assertEquals("Mosteiro real de Santa Maria de Guadalupe", portuguese["unesco.665.name"])
        assertEquals("Monumentos medievais do Kosovo", portuguese["unesco.724.name"])
        assertEquals("Parques nacionais de Phong Nha-Ke Bang e Hin Nam No", portuguese["unesco.951.name"])
        assertEquals("Reais jardins botânicos de Kew", portuguese["unesco.1084.name"])
        assertEquals("Edifício real de exposições e jardins Carlton", portuguese["unesco.1131.name"])
        assertEquals("Corte real de Tiébélé", portuguese["unesco.1713.name"])


    }

    @Test
    fun localeLabelsUseConsistentSentenceStyleCapitalization() {
        val spanish = properties("catalogue/sets/unesco-i18n/es.properties").values
        val french = properties("catalogue/sets/unesco-i18n/fr.properties").values
        val portuguese = properties("catalogue/sets/unesco-i18n/pt.properties").values
        assertTrue(spanish.none { Regex("""\b(?:Parque Nacional|Centro Histórico|Santuario Nacional|Paisaje Cultural|Reserva Natural|Montaña Sagrada|Ciudad Sagrada|Jardín Botánico)\b""").containsMatchIn(it) })
        assertTrue(french.none { Regex("""\bSite Archéologique\b|l’Ordre idéal""").containsMatchIn(it) })
        assertTrue(portuguese.filterNot { it == "Reserva natural do Suriname Central" }.none { Regex("""\b(?:Parque Nacional|Centro Histórico|Cidade Antiga|Paisagem Cultural|Santuário Nacional|Vale Inferior|Igrejas Rupestres|Ruínas Arqueológicas|Monumentos Históricos|Cidade Sagrada|Cidade Colonial|Sítios de Arte Rupestre|Gravuras Rupestres|Parque Marinho|Pinturas Rupestres|Jardim Botânico|Esculturas Rupestres|Áreas Históricas|Centros Históricos|Centro histórico Urbano|Complexo de Conservação|Reserva Florestal|Reserva Marinha|Paisagem Industrial|Complexo Industrial|Eixo Central|Itália Central|Amazônia Central|Suriname Central)\b""").containsMatchIn(it) })
        assertTrue(portuguese.none { Regex("""\b(?:Minas Reais|Parques Nacionais|Grandes Salinas|Salinas Reais|Palácios Reais|Palácios Imperiais|Mosteiro Real|Monumentos Medievais|Túmulos Imperiais|Locais Sagrados|Rotas de Peregrinação|Planaltos Centrais|Túmulos Reais|Montanhas Sagradas|Corte Real)\b""").containsMatchIn(it) })
    }

    @Test
    fun unchangedEnglishLabelsAreLimitedToNamesWithoutUntranslatedDescriptions() {
        val english = properties("catalogue/sets/unesco-i18n/en.properties")
        val unchangedNameExceptions = mapOf(
            "pl" to setOf("unesco.488.name"),
            "de" to setOf("unesco.488.name", "unesco.916.name"),
            "fr" to setOf("unesco.916.name")
        )
        val descriptiveEnglish = Regex(
            """(?<![\p{L}\p{N}_])(?:and|or|the|of|with|from|including|its|planetarium in|ancient|historic|historical|national park|old town|old towns|hill fort|hill forts|historic centre|historic center|archaeological site|old city|ancient city|city|towns|island|islands|valley|parks?|forts?|hills?|mountains?|sites?|archaeological|cultural|landscape|palaces?|temples?|churches?|cathedrals?|monasteries?|rivers?|lakes?|bay|coast|sanctuaries?|reserves?|gardens?|walls?|bridges?|opera|cemeteries?|ruins|monuments?|districts?|archipelago|waterfalls?|caves?|forests?|pyramids?|volcanoes?|regions?|quarters?|fortifications?|mosques?|basilicas?|aqueducts?|mines?|railways?|industrial|refuge|refuges|memorial sites|rock art|rainforest|rainforests|mount|fortress|fortresses|wilderness|gorge|castle|shrine|column|conservation area|biblical tels|management area|mining town|vineyard terraces|karst|watchmaking town planning|watchmaking|water defence lines|ancient cities|missions|neo-confucian academies|neoconfucian academies|medieval tombstone graveyards|tombstone graveyards|tidal flats|fresco cycles|tumuli|silk roads|international fair|residence ensemble|palatial centres|palatial centers|palaeolandscape|paleolandscape|imperial tombs|theaters|theatres|western caucasus|western tian-shan|great barrier reef|laponian area|holy trinity column|old rauma|classical weimar|tasmanian wilderness|pitons management area|ironbridge gorge|san pedro de la roca castle|rock-art area|chaco culture|upper svaneti|south west new zealand|central sikhote-alin|maritime greenwich|cocos island|rock islands|mammoth cave|niah caves|kenozero lake|head-smashed-in buffalo jump|forest research institute malaysia|world heritage site|aldabra atoll|east rennell|wadden sea|saloum delta|china danxia|uvs nuur basin|chief roi mata's domain|joggins fossil cliffs|sangha trinational)(?![\p{L}\p{N}_])""",
            RegexOption.IGNORE_CASE
        )
        locales.filterNot { it == "en" }.forEach { locale ->
            val names = properties("catalogue/sets/unesco-i18n/$locale.properties")
            names.filter { (key, value) -> value == english[key] }.forEach { (key, value) ->
                assertTrue(
                    key in unchangedNameExceptions[locale].orEmpty() || !descriptiveEnglish.containsMatchIn(value),
                    "Untranslated descriptive English title in $locale ($key): $value"
                )
            }
        }
    }

    @Test
    fun reviewedSpanishAndPortugueseTitlesKeepSentenceStyleCapitalization() {
        val spanish = properties("catalogue/sets/unesco-i18n/es.properties")
        val portuguese = properties("catalogue/sets/unesco-i18n/pt.properties")

        assertEquals("Región de interés panorámico e histórico del valle de Jiuzhaigou", spanish["unesco.637.name"])
        assertEquals("El centro histórico de Bridgetown y su guarnición militar", spanish["unesco.1376.name"])
        assertEquals("Museo y sitio de la memoria ESMA - ex centro clandestino de detención, tortura y exterminio", spanish["unesco.1681.name"])
        assertEquals("Tebas antiga e sua necrópole", portuguese["unesco.87.name"])
        assertEquals("Conjunto monumental de Hampi", portuguese["unesco.241.name"])
        assertEquals("Jericó antiga / Tell es-Sultan", portuguese["unesco.1687.name"])
        assertEquals("Refúgio nacional de vida selvagem de Okefenokee", portuguese["unesco.1751.name"])
        assertEquals("Jardines clásicos de Suzhou", spanish["unesco.813.name"])
        assertEquals("Los cuatro elevadores del Canal del Centro y sus alrededores, La Louvière y Le Roeulx (Hainault)", spanish["unesco.856.name"])
        assertEquals("Bosque atlántico - reserva del sudeste", spanish["unesco.893.name"])
        assertEquals("Parque nacional histórico – Citadelle, Sans Souci e Ramiers", portuguese["unesco.180.name"])
        assertEquals("Santiago de Compostela (cidade velha)", portuguese["unesco.347.name"])
    }

    @Test
    fun localizedNamesUseUppercaseInitials() {
        locales.filterNot { it == "en" }.forEach { locale ->
            val names = properties("catalogue/sets/unesco-i18n/$locale.properties")
            names.forEach { (key, value) ->
                val firstLetter = value.firstOrNull { it.isLetter() }
                assertTrue(
                    firstLetter?.isLowerCase() != true ||
                        (locale == "de" && key == "unesco.914.name" && value.startsWith("iSimangaliso-")),
                    "Unexpected lowercase initial in $locale ($key): $value"
                )
            }
        }
    }

    @Test
    fun recentlyAuditedTranslationsDoNotRegress() {
        val polish = properties("catalogue/sets/unesco-i18n/pl.properties")
        val german = properties("catalogue/sets/unesco-i18n/de.properties")
        val spanish = properties("catalogue/sets/unesco-i18n/es.properties")
        val french = properties("catalogue/sets/unesco-i18n/fr.properties")
        val italian = properties("catalogue/sets/unesco-i18n/it.properties")
        val portuguese = properties("catalogue/sets/unesco-i18n/pt.properties")

        assertEquals("Forty i zamki w regionach Wolty, Wielkiej Akry, Centralnym i Zachodnim", polish["unesco.34.name"])
        assertEquals("Kutb Minar i jego zabytki w Delhi", polish["unesco.233.name"])
        assertEquals("Obszar sztuki naskalnej Chongoni", polish["unesco.476.name"])
        assertEquals("Górna Swanetia", polish["unesco.709.name"])
        assertEquals("Park Narodowy Wyspy Kokosowej", polish["unesco.820.name"])
        assertEquals("Park Mokradeł iSimangaliso i Park Narodowy Maputo", polish["unesco.914.name"])
        assertEquals("Atol Aldabra", polish["unesco.185.name"])
        assertEquals("Kotlina Uvs Nuur", polish["unesco.769.name"])
        assertEquals("Rennell Wschodni", polish["unesco.854.name"])
        assertEquals("Morze Wattowe", polish["unesco.1314.name"])
        assertEquals("Danxia w Chinach", polish["unesco.1335.name"])
        assertEquals("Delta Saloum", polish["unesco.1359.name"])
        assertEquals("Trójnarodowy obszar Sangha", polish["unesco.1380.name"])
        assertEquals("Aldabra-Atoll", german["unesco.185.name"])
        assertEquals("Uvs-Nuur-Becken", german["unesco.769.name"])
        assertEquals("Ost-Rennell", german["unesco.854.name"])
        assertEquals("Herrschaftsgebiet des Häuptlings Roi Mata", german["unesco.1280.name"])
        assertEquals("Fossilklippen von Joggins", german["unesco.1285.name"])
        assertEquals("Danxia in China", german["unesco.1335.name"])
        assertEquals("Trinationales Schutzgebiet Sangha", german["unesco.1380.name"])
        assertEquals("Atol de Aldabra", portuguese["unesco.185.name"])
        assertEquals("Bacia de Uvs Nuur", portuguese["unesco.769.name"])
        assertEquals("Domínio do chefe Roi Mata", portuguese["unesco.1280.name"])
        assertEquals("Área trinacional de Sangha", portuguese["unesco.1380.name"])
        assertEquals("Świątynia Apollina Epikuriosa w Bassaj", polish["unesco.392.name"])
        assertEquals("Linia kolejowa Semmering", polish["unesco.785.name"])
        assertEquals("Urwisko wykorzystywane do polowań na bizony Head-Smashed-In", polish["unesco.158.name"])
        assertEquals("Pyrenäen – Mont Perdu", german["unesco.773.name"])
        assertEquals("Kulturlandschaft von Aranjuez", german["unesco.1044.name"])
        assertEquals("Kulturlandschaft der Serra de Tramuntana", german["unesco.1371.name"])
        assertEquals("Dolmenstätten von Antequera", german["unesco.1501.name"])
        assertEquals("Waldpark des Malaysischen Forstforschungsinstituts in Selangor", german["unesco.1734.name"])
        assertEquals("Bisonjagd-Abbruchkante Head-Smashed-In", german["unesco.158.name"])
        assertEquals("Línea de ferrocarril de Semmering", spanish["unesco.785.name"])
        assertEquals("Kluane / Wrangell-St. Elias / Bahía de los Glaciares / Tatshenshini-Alsek", spanish["unesco.72.name"])
        assertEquals("Palacios imperiales de las dinastías Ming y Qing en Beijing y Shenyang", spanish["unesco.439.name"])
        assertEquals("Eje central de Pekín: un conjunto de edificios que representa el orden ideal de la capital china", spanish["unesco.1714.name"])
        assertEquals("Greenwich maritime", french["unesco.795.name"])
        assertEquals("K’gari", italian["unesco.630.name"])
        assertEquals("Patrimônio arqueológico do complexo de cavernas do parque nacional de Niah", portuguese["unesco.1014.name"])
        assertEquals("Lagoa meridional das Ilhas Rochosas", portuguese["unesco.1386.name"])
        assertEquals("Escarpa de caça aos bisões Head-Smashed-In", portuguese["unesco.158.name"])
        assertEquals("Área central de Sikhote-Alin", portuguese["unesco.766.name"])
        assertEquals("Parque de áreas úmidas de iSimangaliso – parque nacional de Maputo", portuguese["unesco.914.name"])
    }

    @Test
    fun latestMixedLanguageAndCaseCorrectionsDoNotRegress() {
        val polish = properties("catalogue/sets/unesco-i18n/pl.properties")
        val german = properties("catalogue/sets/unesco-i18n/de.properties")
        val spanish = properties("catalogue/sets/unesco-i18n/es.properties")
        val french = properties("catalogue/sets/unesco-i18n/fr.properties")
        val italian = properties("catalogue/sets/unesco-i18n/it.properties")
        val portuguese = properties("catalogue/sets/unesco-i18n/pt.properties")

        assertEquals("Park Narodowy Gór Bale", polish["unesco.111.name"])
        assertEquals("Park Narodowy Gór Rwenzori", polish["unesco.684.name"])
        assertEquals("Park Narodowy Jaskiń Carlsbad", polish["unesco.721.name"])
        assertEquals("Park Narodowy Góry Kenia / Las Naturalny", polish["unesco.800.name"])
        assertEquals("Park Narodowy Twierdzy Brimstone Hill", polish["unesco.910.name"])
        assertEquals("Park Narodowy Góry Sanqingshan", polish["unesco.1292.name"])
        assertEquals("‘Uruq Bani Ma’arid", polish["unesco.1699.name"])

        assertEquals("Nationalpark der Bale-Berge", german["unesco.111.name"])
        assertEquals("Großes Barriereriff", german["unesco.154.name"])
        assertEquals("Sinharaja-Waldreservat", german["unesco.405.name"])
        assertEquals("Carlsbad-Höhlen-Nationalpark", german["unesco.721.name"])
        assertEquals("Der englische Lake District", german["unesco.422.name"])
        assertEquals("At-Turaif-Viertel in ad-Dir'iyah", german["unesco.1329.name"])
        assertEquals("Nationalpark/Naturwald am Mount Kenya", german["unesco.800.name"])
        assertEquals("‘Uruq Bani Ma’arid", german["unesco.1699.name"])

        assertEquals("Montaña sagrada de Sulaiman-Too", spanish["unesco.1230.name"])
        assertEquals("Ciudad sagrada de Caral-Supe", spanish["unesco.1269.name"])
        assertEquals("‘Uruq Bani Ma’arid", spanish["unesco.1699.name"])
        assertEquals("Axe central de Beijing : un ensemble de constructions représentant l’ordre idéal de la capitale chinoise", french["unesco.1714.name"])
        assertEquals("Parco nazionale delle grotte di Carlsbad", italian["unesco.721.name"])
        assertEquals("Parco nazionale/Foresta naturale del Monte Kenya", italian["unesco.800.name"])

        assertEquals("Parque nacional e floresta natural do monte Quênia", portuguese["unesco.800.name"])
        assertEquals("Monumentos históricos de Makli, Thatta", portuguese["unesco.143.name"])
        assertEquals("Reserva florestal de Sinharaja", portuguese["unesco.405.name"])
        assertEquals("Áreas históricas de Gyeongju", portuguese["unesco.976.name"])
        assertEquals("Canal Rideau", portuguese["unesco.1221.name"])
        assertEquals("Setor central da cidadela imperial de Thang Long-Hanói", portuguese["unesco.1328.name"])
        assertEquals("Cidadela da dinastia Ho", portuguese["unesco.1358.name"])
        assertEquals("Paisagem cultural da arte rupestre de Zuojiang Huashan", portuguese["unesco.1508.name"])
    }

    @Test
    fun localizedNamesDoNotContainKnownEncodingCorruption() {
        val mojibake = Regex("""(?:í¡|í¨|Ã.|Â.|â€™|â€“|â€œ|ï¿|�|\p{Cf})""")
        locales.filterNot { it == "en" }.forEach { locale ->
            val names = properties("catalogue/sets/unesco-i18n/$locale.properties")
            names.forEach { (key, value) ->
                assertTrue(!mojibake.containsMatchIn(value), "Encoding corruption in $locale ($key): $value")
            }
        }
    }

    @Test
    fun publishedLocalizedNamesDoNotContainHalfTranslatedEnglishFragments() {
        val english = properties("catalogue/sets/unesco-i18n/en.properties")
        val englishFragments = Regex(
            """(?<!\p{L})(?:and|the|of|with|from|including|its)(?!\p{L})|(?<!\p{L})(?:national park|national historic site|historic centre|historic center|archaeological site|old city|old town|ancient city|bird sanctuary|world heritage site|forest research institute malaysia|greater accra|upper svaneti|cocos island|rock islands|chongoni rock-art area|chaco culture|maritime greenwich|south west new zealand|central sikhote-alin|niah caves|kenozero lake|mammoth cave|great barrier reef|head-smashed-in buffalo jump|aldabra atoll|east rennell|wadden sea|saloum delta|china danxia|uvs nuur basin|chief roi mata's domain|joggins fossil cliffs|sangha trinational|bale mountains|rwenzori mountains|carlsbad caverns|sinharaja forest|glacier bay|rideau canal|mount sanqingshan)(?!\p{L})""",
            RegexOption.IGNORE_CASE
        )

        locales.filterNot { it == "en" }.forEach { locale ->
            val localized = properties("catalogue/sets/unesco-i18n/$locale.properties")
            localized.forEach { (key, value) ->
                if (value != english[key]) {
                    assertTrue(
                        !englishFragments.containsMatchIn(value),
                        "Half-translated English fragment in $locale ($key): $value"
                    )
                }
            }
        }
    }

    @Test
    fun localizedNamesDoNotEndWithDanglingSeparators() {
        locales.forEach { locale ->
            val names = properties("catalogue/sets/unesco-i18n/$locale.properties")
            names.forEach { (key, value) ->
                assertTrue(!value.matches(Regex(".*[,;:]\\s*$")), "dangling punctuation in $locale ($key): $value")
            }
        }
    }

    @Test
    fun officialLocalizedSourcesAndCuratedCorrectionsAreRecorded() {
        assertTrue(sourceMetadata["translation_sources"]?.contains("UNESCO DataHub") == true)
        assertTrue(sourceMetadata["translation_sources"]?.contains("Unesco.cc") == true)
        assertTrue(sourceMetadata["title_template_fallbacks"]?.contains("exact-title patterns") == true)
        assertTrue(sourceMetadata["locale_quality_policy"]?.contains("reject half-translated") == true)
        assertEquals("pl:672,de:288,es:44,fr:21,it:9,pt:549", sourceMetadata["curated_locale_overrides"])
        assertEquals("pl:63,de:68,es:65,fr:1,it:31,pt:167", sourceMetadata["reviewed_title_overrides"])
        // The geographic registry is validated against every site in countryCodesAreKnownIsoAlpha3OrExplicitCuratedGeographicKeys.
        assertTrue(sourceMetadata.getValue("geographic_country_overrides").split(',').contains("148:PSE"))
    }

    @Test
    fun componentsReferenceKnownPropertiesAndMatchTheirCounts() {
        val refs = sites.associate { it[0] to it[6].toInt() }
        componentRows.forEach { row ->
            assertEquals(4, row.size, "invalid component row: $row")
            assertTrue(row[0] in refs, "orphan component ${row[1]}")
            val suffix = row[1].removePrefix(row[0] + "-")
            assertTrue(suffix.isNotEmpty() && suffix.all(Char::isDigit), "invalid component ref ${row[1]}")
            val latitude = row[2].toDoubleOrNull()
            val longitude = row[3].toDoubleOrNull()
            assertTrue(latitude != null && latitude.isFinite() && latitude in -90.0..90.0, "bad component latitude ${row[1]}")
            assertTrue(longitude != null && longitude.isFinite() && longitude in -180.0..180.0, "bad component longitude ${row[1]}")
        }
        val perRef = componentRows.groupingBy { it[0] }.eachCount()
        refs.forEach { (ref, count) -> assertEquals(count, perRef[ref] ?: 0, "component_count mismatch for ${ref}") }
        assertEquals(componentRows.size, componentRows.map { it[1] }.toSet().size, "duplicate component refs")
    }

    @Test
    fun localizedNamesAreNormalizedAndDistinctWithinEachLocale() {
        locales.forEach { locale ->
            val names = properties("catalogue/sets/unesco-i18n/$locale.properties")
            names.forEach { (key, value) ->
                assertTrue(Normalizer.isNormalized(value, Normalizer.Form.NFC), "non-NFC name in $locale ($key)")
            }
            val duplicates = names.entries.groupBy { it.value }.filterValues { it.size > 1 }
            assertTrue(duplicates.isEmpty(), "duplicate localized names in $locale: $duplicates")
        }
    }

    @Test
    fun everyLocaleHasOneNonBlankNameForEveryProperty() {
        val expectedKeys = sites.map { "unesco.${it[0]}.name" }.toSet()
        locales.forEach { locale ->
            val names = properties("catalogue/sets/unesco-i18n/$locale.properties")
            assertEquals(expectedKeys, names.keys, "locale $locale must cover every property exactly once")
        }
    }
}