package io.tripventory.briefing

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
@Import(PublicAirportBriefingSsrTest.BriefingClock::class)
class PublicAirportBriefingSsrTest {
    @Autowired private lateinit var context: WebApplicationContext

    @TestConfiguration
    class BriefingClock {
        @Bean @Primary
        fun briefingTestClock(): Clock = Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_public_ssr_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }

    @Test
    fun `public practical conditions are not rendered as unconditional limits or anonymous wifi`() {
        val mvc = MockMvcBuilders.webAppContextSetup(context).build()
        mvc.perform(get("/airports/prg"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Václav Havel Airport Prague")))
            .andExpect(content().string(containsString("LKPR")))
            .andExpect(content().string(not(containsString("class=\"score-big"))))
            .andExpect(content().string(containsString("class=\"detail-grid airport-detail-grid airport-detail-grid--unrated\"")))
            .andExpect(content().string(not(containsString("class=\"airport-score-column\""))))
            .andExpect(content().string(containsString("class=\"card-surface airport-facts-column\"")))
            .andExpect(content().string(containsString("Conditional limit: 2 L")))
            .andExpect(content().string(containsString("1 container up to 2 L")))
            .andExpect(content().string(containsString("Source note (English)")))
        mvc.perform(get("/airports/prg").param("terminal", "t1"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Per container: 100 ml")))
            .andExpect(content().string(containsString("Present liquids separately.")))
            .andExpect(content().string(not(containsString("Conditional limit: 100 ml"))))
            .andExpect(content().string(containsString("Transparent bag: 1 L")))
            .andExpect(content().string(not(containsString("Conditional limit: 2 L"))))
        mvc.perform(get("/pl/airports/prg").param("terminal", "t2"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Na pojemnik: 100 ml")))
            .andExpect(content().string(containsString("Limit warunkowy: 2 L (1 dodatkowy pojemnik na osobę)")))
            .andExpect(content().string(containsString("Przezroczysta torebka: 1 L")))
            .andExpect(content().string(containsString("CT-equipped lanes only")))
        mvc.perform(get("/airports/prg").param("terminal", "unknown"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("All terminals")))
            .andExpect(content().string(containsString("Conditional limit: 2 L")))
            .andExpect(content().string(containsString("T1")))
            .andExpect(content().string(containsString("T2")))
        mvc.perform(get("/airports/zrh"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("thermos bottles")))
            .andExpect(content().string(containsString("must be empty")))
        mvc.perform(get("/airports/alc"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Alicante-Elche Miguel Hernández Airport")))
            .andExpect(content().string(containsString("LEAL")))
            .andExpect(content().string(not(containsString("class=\"score-big"))))
            .andExpect(content().string(containsString("class=\"detail-grid airport-detail-grid airport-detail-grid--unrated\"")))
            .andExpect(content().string(not(containsString("class=\"airport-score-column\""))))
            .andExpect(content().string(containsString("class=\"card-surface airport-facts-column\"")))
            .andExpect(content().string(containsString("Airport Free Wifi Aena")))
            .andExpect(content().string(containsString("Email required")))
            .andExpect(content().string(containsString("Advertising unknown")))
    }

    @Test
    fun `public Lima displays current ICAO while briefing follows pinned physical identity`() {
        val mvc = MockMvcBuilders.webAppContextSetup(context).build()
        mvc.perform(get("/airports/lim"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Jorge Chávez International Airport")))
            .andExpect(content().string(containsString("LIM / SPJC")))
            .andExpect(content().string(containsString("Airport Briefing")))
            .andExpect(content().string(not(containsString("class=\"score-big"))))
            .andExpect(content().string(containsString("class=\"detail-grid airport-detail-grid airport-detail-grid--unrated\"")))
            .andExpect(content().string(not(containsString("class=\"airport-score-column\""))))
            .andExpect(content().string(containsString("class=\"card-surface airport-facts-column\"")))
    }

    @Test
    fun `public MXP page renders EN and PL briefing without JS and filters T1 cleanly`() {
        val mvc = MockMvcBuilders.webAppContextSetup(context).build()
        mvc.perform(get("/airports/mxp"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("class=\"detail-grid airport-detail-grid\"")))
            .andExpect(content().string(containsString("class=\"airport-score-column\"")))
            .andExpect(content().string(containsString("class=\"score-big")))
            .andExpect(content().string(not(containsString("airport-detail-grid--unrated"))))
            .andExpect(content().string(containsString("Airport Briefing")))
            .andExpect(content().string(containsString("All terminals")))
            .andExpect(content().string(containsString("Pergolesi Classic Lounge")))
            .andExpect(content().string(containsString("Alda Merini Classic Lounge")))
            .andExpect(content().string(containsString("Show for my flight")))
            .andExpect(content().string(containsString("Daytime every 15 min")))
            .andExpect(content().string(containsString("Nighttime every 30 min")))
            .andExpect(content().string(containsString("02:30-04:00")))
            .andExpect(content().string(containsString("00:00-04:00")))
            .andExpect(content().string(containsString("Source:")))
            .andExpect(content().string(containsString("Security recheck required")))
            .andExpect(content().string(not(containsString("user_lounge_access"))))

        // PL locale renders Polish heading & terminal switcher
        mvc.perform(get("/pl/airports/mxp"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Przewodnik po lotnisku")))
            .andExpect(content().string(containsString("Wszystkie terminale")))
            .andExpect(content().string(containsString("Pokaż dla mojego lotu")))

        // No-JS terminal filter ?terminal=t1 hides T2-only Alda Merini lounge and shows reset link
        mvc.perform(get("/airports/mxp").param("terminal", "t1"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Pergolesi Classic Lounge")))
            .andExpect(content().string(not(containsString("Alda Merini Classic Lounge"))))
            .andExpect(content().string(containsString("Reset filter")))

        // Unknown/forged terminal values must not produce an apparently verified empty terminal.
        mvc.perform(get("/airports/mxp").param("terminal", "not-a-terminal"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Pergolesi Classic Lounge")))
            .andExpect(content().string(containsString("Alda Merini Classic Lounge")))
    }
}
