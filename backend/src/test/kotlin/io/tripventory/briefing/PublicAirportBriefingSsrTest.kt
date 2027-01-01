package io.tripventory.briefing

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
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
class PublicAirportBriefingSsrTest {
    @Autowired private lateinit var context: WebApplicationContext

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
    fun `public MXP page renders EN and PL briefing without JS and filters T1 cleanly`() {
        val mvc = MockMvcBuilders.webAppContextSetup(context).build()
        mvc.perform(get("/airports/mxp"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("Airport Briefing")))
            .andExpect(content().string(containsString("All terminals")))
            .andExpect(content().string(containsString("Pergolesi Classic Lounge")))
            .andExpect(content().string(containsString("Alda Merini Classic Lounge")))
            .andExpect(content().string(containsString("Show for my flight")))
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
    }
}
