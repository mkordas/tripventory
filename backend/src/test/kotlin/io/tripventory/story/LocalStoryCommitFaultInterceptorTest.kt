package io.tripventory.story

import io.tripventory.backend.LocalStoryCommitFaultConfiguration
import io.tripventory.backend.LocalStoryCommitFaultInterceptor
import io.tripventory.backend.LocalStoryStubState
import io.tripventory.common.ApiExceptionHandler
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.UrlBasedCorsConfigurationSource
import org.springframework.web.filter.CorsFilter

/**
 * Verifies the local E2E one-shot HTTP 503 fault injector runs inside Spring MVC (never as a
 * pre-CORS servlet filter) so cross-origin responses carry `Access-Control-Allow-Origin` and
 * standard `application/problem+json`.
 */
class LocalStoryCommitFaultInterceptorTest {

    @RestController
    private class StubCommitController {
        @PostMapping("/api/v1/stories/commit")
        fun commit(): Map<String, String> = mapOf("status" to "ok")
    }

    @Test
    fun `one-shot 503 returns CORS header and problem json then clears flag`() {
        val state = LocalStoryStubState().apply { failNextCommitOnce.set(true) }
        val config = LocalStoryCommitFaultConfiguration(state)
        checkNotNull(config)

        val corsSource = UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration(
                "/api/**",
                CorsConfiguration().apply {
                    allowedOrigins = listOf("http://localhost:8080", "http://127.0.0.1:8080")
                    allowedMethods = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                    allowedHeaders = listOf("Content-Type", "Authorization", "Accept", "Accept-Language")
                    exposedHeaders = listOf("X-Request-Id")
                }
            )
        }
        val mvc = MockMvcBuilders.standaloneSetup(StubCommitController())
            .setControllerAdvice(ApiExceptionHandler())
            .addMappedInterceptors(arrayOf("/api/v1/stories/commit"), LocalStoryCommitFaultInterceptor(state))
            .addFilter<StandaloneMockMvcBuilder>(CorsFilter(corsSource))
            .build()

        mvc.perform(
            post("/api/v1/stories/commit")
                .header(HttpHeaders.ORIGIN, "http://127.0.0.1:8080")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
        )
            .andExpect(status().isServiceUnavailable)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://127.0.0.1:8080"))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(503))

        assertFalse(state.failNextCommitOnce.get())

        mvc.perform(
            post("/api/v1/stories/commit")
                .header(HttpHeaders.ORIGIN, "http://127.0.0.1:8080")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
        )
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://127.0.0.1:8080"))
    }
}
