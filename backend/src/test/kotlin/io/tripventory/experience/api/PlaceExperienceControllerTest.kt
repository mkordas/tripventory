package io.tripventory.experience.api

import io.tripventory.common.ApiExceptionHandler
import io.tripventory.common.NotFoundException
import io.tripventory.experience.application.ExperienceGuideReader
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.ExperienceReliability
import io.tripventory.shared.api.MonthRangeDto
import io.tripventory.shared.api.VisitTimeOfDay
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class PlaceExperienceControllerTest {
    private val knownId = UUID.fromString("a1a0a188-efdc-6a1d-2abe-b9980c45fb1c")
    private val emptyId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val clock = Clock.fixed(LocalDate.of(2026, 12, 21).atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)

    private val reader = object : ExperienceGuideReader {
        override fun guide(attractionId: UUID, language: LanguagePreferences, today: LocalDate): ExperienceGuideDto? =
            when (attractionId) {
                knownId -> ExperienceGuideDto(
                    attractionId = knownId.toString(),
                    bestMonths = listOf(MonthRangeDto(4, 5)),
                    bestTimeOfDay = VisitTimeOfDay.OPENING,
                    reliability = ExperienceReliability.CONSISTENT,
                    detourWorthiness = DetourWorthiness.WORLD_JOURNEY,
                    proTip = if (language.baseTag == "pl") "Wejdź o otwarciu" else "Enter at opening",
                    sourceUrls = listOf("https://colosseo.it/en/tickets/colosseum-roman-forum-palatine/"),
                    verifiedOn = "2026-12-21",
                )
                emptyId -> null
                else -> throw NotFoundException("Place not found")
            }
    }

    private val mockMvc = MockMvcBuilders.standaloneSetup(ExperienceController(reader, clock))
        .setControllerAdvice(ApiExceptionHandler())
        .setMessageConverters(JacksonJsonHttpMessageConverter(JsonMapper.builder()))
        .build()

    @Test
    fun `returns localized guide for known attraction with Vary Accept-Language`() {
        mockMvc.perform(get("/api/v1/places/$knownId/experience").header("Accept-Language", "pl-PL,pl;q=0.9"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE))
            .andExpect(jsonPath("$.attractionId").value(knownId.toString()))
            .andExpect(jsonPath("$.proTip").value("Wejdź o otwarciu"))
            .andExpect(jsonPath("$.detourWorthiness").value("WORLD_JOURNEY"))
    }

    @Test
    fun `returns 204 when an active attraction has no experience guide with Vary Accept-Language`() {
        mockMvc.perform(get("/api/v1/places/$emptyId/experience"))
            .andExpect(status().isNoContent)
            .andExpect(header().string(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE))
    }

    @Test
    fun `returns flat 404 problem envelope for unknown place id`() {
        val missing = UUID.randomUUID()
        mockMvc.perform(get("/api/v1/places/$missing/experience"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("not_found"))
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.properties").doesNotExist())
    }
}
