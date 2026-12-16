package io.tripventory.geography.application

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets

class AirportPassengerRegionalSourcesTest {
    @Test
    fun philippinesAndNewZealandPassengerSourcesRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected0 = mapOf(
            "CEB" to 11_604_218L,
            "CRK" to 2_753_101L,
            "CGY" to 2_350_000L,
            "GES" to 1_259_144L,
            "DRP" to 1_056_658L,
            "BXU" to 983_527L,
            "DGT" to 844_982L,
            "USU" to 690_747L,
            "KLO" to 648_874L,
            "IAO" to 611_050L,
            "OZC" to 372_267L,
            "RXS" to 369_618L,
            "TUG" to 333_895L,
            "LAO" to 268_421L,
            "CYZ" to 210_569L,
            "CBO" to 209_870L,
            "TWT" to 166_770L,
            "VRC" to 96_913L,
            "CYP" to 75_720L,
            "WNP" to 71_896L,
            "CGM" to 66_125L,
            "BSO" to 61_510L,
            "MBT" to 48_269L,
            "SUG" to 47_456L,
            "CRM" to 42_982L,
            "SJI" to 39_982L,
            "EUQ" to 17_217L,
            "TBH" to 478L
        )
        expected0.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://en.wikipedia.org/w/index.php?title=List_of_the_busiest_airports_in_the_Philippines&oldid=1385917535", row.source, code)
        }
        val expected1 = mapOf(
            "ZAM" to 1_212_223L,
            "DPL" to 312_504L,
            "PAG" to 336_339L
        )
        expected1.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://dro9.depdev.gov.ph/wp-content/uploads/2026/06/2025-ARES.pdf#page=13", row.source, code)
        }
        val expected2 = mapOf(
            "AKL" to 18_734_240L,
            "CHC" to 6_390_000L,
            "WLG" to 5_316_838L,
            "ZQN" to 2_601_581L,
            "NSN" to 858_307L,
            "DUD" to 853_812L,
            "NPE" to 612_388L,
            "PMR" to 531_129L,
            "HLZ" to 356_000L,
            "NPL" to 385_566L,
            "BHE" to 294_376L,
            "ROT" to 206_008L
        )
        expected2.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://en.wikipedia.org/w/index.php?title=List_of_busiest_airports_in_New_Zealand&oldid=1387684679", row.source, code)
        }
        val expected3 = mapOf(
            "TRG" to 552_989L
        )
        expected3.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2024, row.year, code)
            assertEquals("https://en.wikipedia.org/w/index.php?title=List_of_busiest_airports_in_New_Zealand&oldid=1387684679", row.source, code)
        }
        assertEquals(1_861_066L, expected1.values.sum())
    }

    @Test
    fun additional2025AirportPassengerFiguresRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("USH", 1128000L, "https://www.scribd.com/document/988368036/Informe-Mensual-Diciembre-2025-ANAC"),
            Triple("FTE", 891000L, "https://www.scribd.com/document/988368036/Informe-Mensual-Diciembre-2025-ANAC"),
            Triple("CPC", 349000L, "https://www.scribd.com/document/988368036/Informe-Mensual-Diciembre-2025-ANAC"),
            Triple("ROS", 407000L, "https://www.scribd.com/document/988368036/Informe-Mensual-Diciembre-2025-ANAC"),
            Triple("REL", 289000L, "https://www.scribd.com/document/988368036/Informe-Mensual-Diciembre-2025-ANAC"),
            Triple("CNQ", 218000L, "https://www.scribd.com/document/988368036/Informe-Mensual-Diciembre-2025-ANAC"),
            Triple("SFN", 104000L, "https://www.scribd.com/document/988368036/Informe-Mensual-Diciembre-2025-ANAC"),
            Triple("IAH", 48131213L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("DTW", 33372682L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("FLL", 32208419L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("BNA", 25715851L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("BWI", 25215520L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("TPA", 24811253L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("HNL", 22115182L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("MDW", 19379940L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("PDX", 18563132L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("DAL", 16824528L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("STL", 15303756L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("HOU", 13943759L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("MSY", 12429729L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("MCI", 11459954L, "https://en.wikipedia.org/wiki/List_of_the_busiest_airports_in_North_America#2025"),
            Triple("BOS", 43236013L, "https://www.meetboston.com/press-room/statistics-and-reports/"),
            Triple("PHL", 30136790L, "https://www.phl.org/newsroom/2025-volume"),
            Triple("AUS", 21666852L, "https://www.flyaustin.com/environmental-affairs"),
            Triple("RDU", 15644658L, "https://www.rdu.com/about-us/public-information/statistics"),
            Triple("SMF", 13912718L, "https://flysmf.gov/articles/sacramento-international-airport-sets-new-records-in-2025-accelerates-growth-and-expansion"),
            Triple("SNA", 11369865L, "https://www.ocair.com/news/2026/01/22/statistics-december-2025/"),
            Triple("CLE", 10003833L, "https://www.clevelandairport.com/about-cle/news-press/cleveland-hopkins-calendar-year-passenger-activity-down-slightly"),
            Triple("SJC", 10675167L, "https://www.sanfranciscoairports.net/san-jose/flights/statistics"),
            Triple("IND", 10616093L, "https://centipedia.org/articles/indianapolis-international-airport"),
            Triple("PIT", 9848440L, "https://en.wikipedia.org/wiki/Pittsburgh_International_Airport")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
    }

    @Test
    fun croatianAfricanAndOsloPassengerFiguresRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected0 = mapOf(
            "OSI" to 42128L,
            "LSZ" to 1990L,
            "BWK" to 17518L
        )
        expected0.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://podaci.dzs.hr/2025/en/97492", row.source, code)
        }
        val expected1 = mapOf(
            "ACC" to 3625778L
        )
        expected1.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.gacl.com.gh/traffic-statistics-2019/", row.source, code)
        }
        val expected2 = mapOf(
            "KGL" to 1384541L
        )
        expected2.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.mininfra.gov.rw/fileadmin/user_upload/Mininfra/Publications/Reports/INFRASTRUCTURE_SECTOR_ANNUAL_REPORT_FOR_FY_2024-25.pdf#page=17", row.source, code)
        }
        val expected3 = mapOf(
            "EBB" to 2515686L
        )
        expected3.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.ubos.org/wp-content/uploads/publications/04_2026KEI-140th-Issue-Q4-2025-26-Oct-Dec.pdf#page=53", row.source, code)
        }
        val expected4 = mapOf(
            "LUN" to 1680995L
        )
        expected4.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2024, row.year, code)
            assertEquals("https://www.zacl.co.zm/application/files/1617/5460/0723/ZACL_2024_Annual_Report_Final.pdf#page=44", row.source, code)
        }
        val expected5 = mapOf(
            "OSL" to 27069000L
        )
        expected5.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://om.avinor.no/siteassets/om-avinor/finansielle-rapporter/avinor_annual-and-sustainability-report_2025_eng.pdf#page=28", row.source, code)
        }
        val expected6 = mapOf(
            "CAI" to 31100000L,
            "JNB" to 19700000L,
            "ADD" to 13100000L,
            "HRG" to 11400000L
        )
        expected6.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.afraa.org/wp-content/uploads/2026/11/AFRAA_AR_2026_%E2%88%9A.pdf#page=27", row.source, code)
        }
    }

    @Test
    fun japaneseRegionalBureauPassengerFiguresRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expectedEast1 = mapOf(
            "AKJ" to 1_223_151L,
            "WKJ" to 187_273L,
            "KUH" to 788_641L,
            "HKD" to 2_020_921L,
            "RIS" to 60_021L
        )
        expectedEast1.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/tcab/files/riyougaikyo%20R7.1-R8.2.pdf#page=1", row.source, code)
        }
        val expectedEast2 = mapOf(
            "OKD" to 585_892L,
            "SDJ" to 3_969_910L,
            "AXT" to 1_290_305L,
            "GAJ" to 368_401L
        )
        expectedEast2.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/tcab/files/riyougaikyo%20R7.1-R8.2.pdf#page=2", row.source, code)
        }
        val expectedEast3 = mapOf(
            "AOJ" to 1_329_031L,
            "HNA" to 499_766L,
            "ONJ" to 199_618L,
            "SYO" to 374_368L,
            "MSJ" to 375_049L
        )
        expectedEast3.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/tcab/files/riyougaikyo%20R7.1-R8.2.pdf#page=3", row.source, code)
        }
        val expectedEast4 = mapOf(
            "KIJ" to 1_143_193L,
            "OIM" to 25_606L,
            "MYE" to 28_408L,
            "HAC" to 214_081L,
            "MMJ" to 259_841L,
            "FSZ" to 734_490L
        )
        expectedEast4.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/tcab/files/riyougaikyo%20R7.1-R8.2.pdf#page=4", row.source, code)
        }
        val expectedEast5 = mapOf(
            "IBR" to 828_870L
        )
        expectedEast5.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/tcab/files/riyougaikyo%20R7.1-R8.2.pdf#page=5", row.source, code)
        }
        val expectedWest1 = mapOf(
            "TOY" to 382_610L,
            "NTQ" to 122_729L,
            "FKJ" to 6L
        )
        expectedWest1.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/wcab/file/pdf/riyousyukei202512.pdf#page=1", row.source, code)
        }
        val expectedWest2 = mapOf(
            "TJH" to 39_946L,
            "HIJ" to 2_933_923L,
            "YGJ" to 735_625L,
            "IWK" to 543_964L
        )
        expectedWest2.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/wcab/file/pdf/riyousyukei202512.pdf#page=2", row.source, code)
        }
        val expectedWest3 = mapOf(
            "OKJ" to 1_470_690L,
            "IZO" to 1_137_979L,
            "IWJ" to 145_458L
        )
        expectedWest3.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/wcab/file/pdf/riyousyukei202512.pdf#page=3", row.source, code)
        }
        val expectedWest4 = mapOf(
            "MYJ" to 3_283_785L,
            "KCZ" to 1_634_699L,
            "KKJ" to 1_236_950L,
            "OIT" to 1_940_837L
        )
        expectedWest4.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/wcab/file/pdf/riyousyukei202512.pdf#page=4", row.source, code)
        }
        val expectedWest5 = mapOf(
            "KMI" to 3_354_099L,
            "FUJ" to 175_098L,
            "IKI" to 30_859L,
            "KUM" to 202_028L
        )
        expectedWest5.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/wcab/file/pdf/riyousyukei202512.pdf#page=5", row.source, code)
        }
        val expectedWest6 = mapOf(
            "ASJ" to 876_044L,
            "KKX" to 83_466L,
            "TKN" to 199_574L,
            "RNJ" to 92_980L,
            "TNE" to 113_312L,
            "AXJ" to 35_679L
        )
        expectedWest6.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/wcab/file/pdf/riyousyukei202512.pdf#page=6", row.source, code)
        }
        val expectedWest7 = mapOf(
            "AGJ" to 941L,
            "KJP" to 175L,
            "UEO" to 218_936L,
            "MMD" to 38_659L,
            "KTD" to 20_243L,
            "IEJ" to 378L,
            "MMY" to 2_023_023L
        )
        expectedWest7.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/wcab/file/pdf/riyousyukei202512.pdf#page=7", row.source, code)
        }
        val expectedWest8 = mapOf(
            "TRA" to 51_153L,
            "ISG" to 2_871_083L,
            "HTR" to 966L,
            "OGN" to 117_340L
        )
        expectedWest8.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.cab.mlit.go.jp/wcab/file/pdf/riyousyukei202512.pdf#page=8", row.source, code)
        }
    }

    @Test
    fun selected2025AirportObservationsHaveDocumentedSources() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("TUN", 7424405L, "https://fracs.aero/wp-content/uploads/2026/04/ATD_Trends_Bulletin_0426_en.pdf#page=7"),
            Triple("DJE", 2370512L, "https://fracs.aero/wp-content/uploads/2026/04/ATD_Trends_Bulletin_0426_en.pdf#page=7"),
            Triple("MIR", 1737387L, "https://fracs.aero/wp-content/uploads/2026/04/ATD_Trends_Bulletin_0426_en.pdf#page=7"),
            Triple("NBE", 1472000L, "https://www.lapresse.tn/2026/03/10/laeroport-denfidha-bientot-relie-a-tunis-carthage-par-un-train-rapide/"),
            Triple("HRI", 140614L, "https://news.lk/current-affairs/mattala-rajapaksa-international-airport-records-highest-passenger-traffic-in-2025"),
            Triple("ZYL", 887385L, "https://thetourisminternational.com/air-travel-tops-10m-passengers-in-first-six-months/"),
            Triple("CXB", 661283L, "https://thetourisminternational.com/air-travel-tops-10m-passengers-in-first-six-months/"),
            Triple("CPT", 11113490L, "https://capeargus.co.za/saturday-star/news/2026-02-11-acsa-sees-remarkable-passenger-growth-during-peak-travel-season/"),
            Triple("GRJ", 911354L, "https://capeargus.co.za/saturday-star/news/2026-02-11-acsa-sees-remarkable-passenger-growth-during-peak-travel-season/")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
    }

    @Test
    fun ukCaaCalendar2025PassengerFiguresRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected1 = mapOf(
            "LCY" to 3_737_888L,
            "LTN" to 17_770_247L,
            "SEN" to 719_513L,
            "STN" to 29_758_490L,
            "ABZ" to 2_301_978L,
            "BHD" to 2_363_781L,
            "BQH" to 8_319L,
            "BLK" to 18_610L,
            "BHX" to 13_663_877L,
            "BOH" to 1_380_454L,
            "BRS" to 10_833_730L,
            "CWL" to 958_495L,
            "LDY" to 220_933L,
            "EMA" to 3_955_756L,
            "EXT" to 572_260L,
            "GLA" to 8_207_395L,
            "HUY" to 161_171L,
            "ISC" to 72_244L,
            "LEQ" to 51_588L,
            "LBA" to 4_447_024L
        )
        expected1.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.caa.co.uk/Documents/Download/24007/87fb7670-4e10-4aeb-942d-509238aa25a1/17553/#page=1", row.source, code)
        }
        val expected3 = mapOf(
            "LWK" to 2_768L,
            "LPL" to 5_611_423L,
            "LYX" to 5L,
            "MAN" to 32_072_136L,
            "NCL" to 5_480_401L,
            "NQY" to 394_326L,
            "NWI" to 446_052L,
            "PIK" to 620_960L,
            "SOU" to 885_266L,
            "MME" to 261_440L,
            "ACI" to 47_387L,
            "GCI" to 692_139L,
            "IOM" to 617_085L,
            "JER" to 1_453_675L
        )
        expected3.forEach { (code, passengers) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals("https://www.caa.co.uk/Documents/Download/24007/87fb7670-4e10-4aeb-942d-509238aa25a1/17553/#page=3", row.source, code)
        }
    }

    @Test
    fun caribbeanAndSharjahCalendar2025ObservationsRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("PUJ", 11_013_443L, "https://www.idac.gob.do/es/descarga/34714/?tmstv=1774686313#page=8"),
            Triple("STI", 2_223_567L, "https://www.idac.gob.do/es/descarga/34714/?tmstv=1774686313#page=8"),
            Triple("LRM", 252_853L, "https://www.idac.gob.do/es/descarga/34714/?tmstv=1774686313#page=8"),
            Triple("SJU", 13_643_714L, "https://tourism.pr.gov/wp-content/uploads/2025/09/Passenger-Movement-DIF.pdf#page=1"),
            Triple("BQN", 685_877L, "https://tourism.pr.gov/wp-content/uploads/2025/09/Passenger-Movement-DIF.pdf#page=1"),
            Triple("PSE", 201_464L, "https://tourism.pr.gov/wp-content/uploads/2025/09/Passenger-Movement-DIF.pdf#page=1"),
            Triple("GCM", 1_420_354L, "https://www.caymanairports.com/assets/documents/Jan-Dec2025-1775119516-ubDAUl.pdf#page=13"),
            Triple("CYB", 121_192L, "https://www.caymanairports.com/assets/documents/2025CKIA-1775119533-hSaLRA.pdf#page=13"),
            Triple("SHJ", 19_480_000L, "https://www.wam.ae/en/article/byc8spi-sharjah-airport-welcomes-more-than-194-million")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
    }

    @Test
    fun majorAirportCalendar2025ObservationsRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("HKG", 61_000_000L, "https://www.hongkongairport.com/en/media-centre/press-release/2026/pr_1849"),
            Triple("MUC", 43_405_600L, "https://report2025.munich-airport.com/impact-report/sustainable-development/sustainability-indicators/"),
            Triple("DOH", 54_300_000L, "https://qna.org.qa/en/news/news-details?date=21%2F01%2F2026&id=hamad-international-airport-marks-a-year-of-operational-strength-and-global-connectivity-in-2025"),
            Triple("AUH", 32_500_000L, "https://www.adairports.ae/en/our-expertise/zayed-international"),
            Triple("ATH", 33_993_746L, "https://media.aia.gr/assets/aiaportal/media/root/corporate/statistics/passengers-traffic-new/passenger_traffic_december_2025_en.pdf#page=1"),
            Triple("PTY", 20_981_855L, "https://www.tocumenaero.com/en/corporativo/noticias/tocumen-cierra-2025-en-la-cima-record-de-pasajeros-y-el-aeropuerto-mediano-mas-puntual-del-mundo"),
            Triple("SAT", 10_740_694L, "https://flysanantonio.com/wp-content/uploads/2026/01/December-2025.pdf#page=1"),
            Triple("RSW", 11_154_458L, "https://www.flylcpa.com/app/uploads/2026/08/Total-Passengers-July-2026.pdf#page=1"),
            Triple("MFM", 7_520_000L, "https://www.macau-airport.com/en/media-centre/news/news-details/32658"),
            Triple("TIA", 11_640_044L, "https://www.tirana-airport.com/media/documents/1769690922697b572a2d637.pdf#page=1"),
            Triple("BAH", 9_740_000L, "https://www.aaco.org/media-center/news/industry/bahrain-international-airport-sets-operational-records-in-2025")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
    }

    @Test
    fun hawaiiCalendar2025PassengerMovementsMatchOfficialExcludingTransitTotals() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val source = "https://hidot.hawaii.gov/airports/files/2026/02/DOT-Air-Statistics-CY-2021-through-Dec-2025.pdf#page=2"
        val rows = AirportPassengerCatalog.parse(text).filter { it.source == source }
        val expected = mapOf(
            "OGG" to 7_127_946L,
            "KOA" to 4_172_484L,
            "LIH" to 3_754_658L,
            "ITO" to 1_474_487L,
            "MKK" to 166_355L,
            "LNY" to 117_639L,
            "JHM" to 2_987L,
            "LUP" to 9_226L,
            "MUE" to 9_233L,
            "HNM" to 4_693L,
            "JRF" to 8L
        )
        assertEquals(expected, rows.associate { it.iataCode to it.passengers })
        assertEquals(expected.size, rows.size)
        assertTrue(rows.all { it.year == 2025 })
        assertEquals(38_825_238L, rows.sumOf { it.passengers } + 21_985_522L)
    }

    @Test
    fun azerbaijanAndUsCalendar2025ObservationsRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("GNJ", 211_713L, "https://www.airport.az/site/assets/files/5371/en_azerbaijan_airports_sustainability_report_2025.pdf#page=92"),
            Triple("NAJ", 758_234L, "https://www.airport.az/site/assets/files/5371/en_azerbaijan_airports_sustainability_report_2025.pdf#page=92"),
            Triple("LLK", 5_078L, "https://www.airport.az/site/assets/files/5371/en_azerbaijan_airports_sustainability_report_2025.pdf#page=92"),
            Triple("GBB", 6_274L, "https://www.airport.az/site/assets/files/5371/en_azerbaijan_airports_sustainability_report_2025.pdf#page=92"),
            Triple("CMH", 9_014_264L, "https://flycolumbus.com/wp-content/uploads/2026/01/December-2025-Monthly-Stats-Report.pdf#page=2"),
            Triple("LCK", 341_478L, "https://flycolumbus.com/wp-content/uploads/2026/01/December-2025-Monthly-Stats-Report.pdf#page=2"),
            Triple("ONT", 7_116_735L, "https://flyontario.com/air-service/statistics"),
            Triple("MKE", 5_874_372L, "https://www.mitchellairport.com/application/files/1117/6970/7896/Historic_Enplaned_Deplaned.pdf#page=3"),
            Triple("JAX", 7_573_048L, "https://flyjacksonville.com/PDFs/enplanements.pdf#page=1")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
        assertEquals(9_355_742L, rows.getValue("CMH").passengers + rows.getValue("LCK").passengers)
    }

    @Test
    fun israelUsAndCaribbeanCalendar2025ObservationsRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("TLV", 19_160_160L, "https://www.iaa.gov.il/media/adbcefcf/%D7%93%D7%95%D7%97-%D7%A9%D7%A0%D7%AA%D7%99-2025-%D7%90%D7%A0%D7%92%D7%9C%D7%99%D7%AA-%D7%9E%D7%95%D7%A0%D7%92%D7%A9.pdf#page=4"),
            Triple("BDL", 6_661_871L, "https://bradleyairport.com/wp-content/uploads/2026/01/Calendar-Year-2025-Passenger-Numbers-FINAL.pdf#page=1"),
            Triple("ABQ", 5_274_764L, "https://www.abqsunport.com/facts-figures/"),
            Triple("BOI", 5_229_399L, "https://www.iflyboise.com/press-room/media-center/2026/january/new-milestone-for-passenger-traffic-just-in-time-for-boi-100/"),
            Triple("AUA", 3_414_277L, "https://www.airportaruba.com/storage/app/media/PDF/AAA-ANNUAL-REPORT-2025.pdf#page=13"),
            Triple("MBJ", 4_495_210L, "https://www.jcaa.gov.jm/wp-content/uploads/2026/02/JCAA-Statistical-Report-Oct-Dec-2025.pdf#page=6"),
            Triple("KIN", 1_800_699L, "https://www.jcaa.gov.jm/wp-content/uploads/2026/02/JCAA-Statistical-Report-Oct-Dec-2025.pdf#page=6"),
            Triple("GUA", 5_129_535L, "https://www.prensalibre.com/guatemala/comunitario/aeropuerto-la-aurora-supera-los-5-millones-de-pasajeros-y-marca-record-en-transito-aereo/"),
            Triple("FRS", 314_646L, "https://www.prensa.gob.gt/comunicado/aeropuerto-mundo-maya-esta-listo-para-recibir-los-viajeros-en-temporada-alta"),
            Triple("SAL", 5_200_000L, "https://diario.elmundo.sv/economia/el-aeropuerto-internacional-de-el-salvador-recibio-92163-pasajeros-menos-en-2025")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
        assertEquals(6_295_909L, rows.getValue("KIN").passengers + rows.getValue("MBJ").passengers)
    }

    @Test
    fun usAirportAuthorityCalendar2025ObservationsRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("OAK", 9_210_509L, "https://www.iflyoak.com/wp-content/uploads/2026/07/December-2025-Monthly-Statistical-Report-Revised-Landing-Weight.pdf#page=1"),
            Triple("PBI", 8_657_372L, "https://assets.simpleviewinc.com/simpleview/image/upload/v1/clients/pbi/December_2025_Traffic_Report_c96b1989-c917-4d20-aeb3-0c519402577b.pdf#page=1"),
            Triple("RIC", 4_922_994L, "https://flyrichmond.com/ric-sets-passenger-and-cargo-records-in-2025/"),
            Triple("RNO", 4_912_900L, "https://www.renoairport.com/wp-content/uploads/2025/10/02-12-2026-Board-Agenda_packet-1.pdf#page=10"),
            Triple("GEG", 4_350_330L, "https://business.spokaneairports.net/core/files/business/uploads/files/2-28-2026%20Web%20Stats.pdf#page=4"),
            Triple("SAV", 4_234_531L, "https://savannahairport.com/business/news-and-media/stats/"),
            Triple("TYS", 3_630_410L, "https://flyknoxville.com/reflecting-on-a-record-year-for-air-service-at-tys/"),
            Triple("GSP", 3_043_621L, "https://gspairport.com/statistics/"),
            Triple("AVL", 2_240_877L, "https://www2.flyavl.com/article/asheville-regional-airport-posts-second-highest-year-history-224-million-passengers-2025"),
            Triple("ILM", 1_826_994L, "https://flyilm.com/airport-documents/")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
    }

    @Test
    fun sixAdditionalUsAirportCalendar2025ObservationsRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("CVG", 8_971_128L, "https://assets.ctfassets.net/38z8fjm5i4nh/5uWOSFdQeQ8fiPhmSKhAxq/1e21aa57b5865305ade6f6f6af2e2f10/Air_Traffic_Stats_-_December_2025_Revised.pdf#page=12"),
            Triple("OMA", 5_225_232L, "https://www.flyoma.com/wp-content/uploads/2026/01/december-2025-traffic-statistics.pdf#page=1"),
            Triple("ORF", 4_892_594L, "https://www.flyorf.com/wp-content/uploads/2026/02/ORF-Annual-Report-2025.pdf#page=7"),
            Triple("MEM", 4_751_026L, "https://flymemphis.com/2026/01/22/memphis-international-airport-served-4-8-million-passengers-handled-6-5-billion-tons-of-cargo-in-2025/"),
            Triple("SDF", 4_594_949L, "https://www.flylouisville.com/wp-content/uploads/2026/01/Aviation-Stats-2025-12.pdf#page=1"),
            Triple("SRQ", 4_514_781L, "https://flysrq.com/press-release/srq-ends-2025-record-breaking-numbers")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
    }

    @Test
    fun sixMoreUsAirportCalendar2025ObservationsRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("OKC", 4_605_097L, "https://flyokc.com/wp-content/uploads/2026/01/26-06-December-2025-Enplanement-Email-1.pdf#page=1"),
            Triple("GRR", 4_303_696L, "https://www.grr.org/news/4.3-million-passengers-2025-record-breaking-year-for-ford-international-airport"),
            Triple("MYR", 3_530_754L, "https://www.flymyrtlebeach.com/media/"),
            Triple("TUL", 3_325_515L, "https://flytulsa.com/wp-content/uploads/2026/02/TUL-Concessions_RFQ.pdf#page=3"),
            Triple("PSP", 3_307_140L, "https://flypsp.com/wp-content/uploads/2026/11/October-2026-Passenger-Aircraft-Activity.pdf#page=1"),
            Triple("ROA", 826_716L, "https://flyroa.com/sites/default/files/2026-02/December%202025%20Condensed%20Report%20v3.pdf#page=1")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
    }

    @Test
    fun fourFurtherUsAirportCalendar2025ObservationsRemainTraceable() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        val rows = AirportPassengerCatalog.parse(text).associateBy { it.iataCode }
        val expected = listOf(
            Triple("PVD", 4_281_388L, "https://flyri.com/wp-content/uploads/2026/03/December2025StatsWebsite.pdf#page=1"),
            Triple("BHM", 3_283_164L, "https://webadmin.flybirmingham.com/app/uploads/2026/01/Dec_Landing-Stats.pdf#page=3"),
            Triple("SYR", 2_858_615L, "https://syrairport.org/wp-content/uploads/2026/01/Statistics-Short-7.pdf#page=1"),
            Triple("FAT", 2_752_392L, "https://flyfresno.com/airport-achieves-a-record-breaking-year-in-2025/")
        )
        expected.forEach { (code, passengers, source) ->
            val row = rows.getValue(code)
            assertEquals(passengers, row.passengers, code)
            assertEquals(2025, row.year, code)
            assertEquals(source, row.source, code)
        }
        assertEquals(2_870_226L - 1_512_373L + 1_500_762L, rows.getValue("SYR").passengers)
    }
}
