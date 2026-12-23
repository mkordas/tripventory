package io.tripventory.story

import io.tripventory.backend.LocalStoryCommitFaultConfiguration
import io.tripventory.backend.LocalStoryCommitFaultInterceptor
import io.tripventory.backend.LocalStoryStubState
import io.tripventory.common.ApiExceptionHandler
import io.tripventory.identity.CurrentUserProvider
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.support.StaticListableBeanFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletRequest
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
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.handler.MappedInterceptor
import java.util.UUID

/**
 * Verifies the local E2E one-shot HTTP 503 fault injector runs inside Spring MVC (never as a
 * pre-CORS servlet filter) so cross-origin responses carry `Access-Control-Allow-Origin` and
 * standard `application/problem+json`, and is registered on `/api/v1/stories/commit`.
 */
class LocalStoryCommitFaultInterceptorTest {

    @RestController
    private class StubCommitController {
        @PostMapping("/api/v1/stories/commit")
        fun commit(): Map<String, String> = mapOf("status" to "ok")
    }

    @Test
    fun `one-shot 503 returns CORS header and problem json then clears flag for current user`() {
        val userId = UUID.randomUUID()
        val otherUserId = UUID.randomUUID()
        val state = LocalStoryStubState().apply {
            setFailNextCommitOnce(userId, true)
            setFailNextCommitOnce(otherUserId, true)
        }
        val beanFactory = StaticListableBeanFactory().apply {
            addBean("currentUser", object : CurrentUserProvider {
                override fun requireUserId(): UUID = userId
            })
        }
        val userProvider = beanFactory.getBeanProvider(CurrentUserProvider::class.java)
        val config = LocalStoryCommitFaultConfiguration(state, userProvider)

        val registry = object : InterceptorRegistry() {
            fun exposed(): List<Any> = super.getInterceptors()
        }
        config.addInterceptors(registry)
        val mapped = registry.exposed().filterIsInstance<MappedInterceptor>().single()
        val commitReq = MockHttpServletRequest("POST", "/api/v1/stories/commit").also {
            org.springframework.web.util.ServletRequestPathUtils.parseAndCache(it)
        }
        val statusReq = MockHttpServletRequest("GET", "/api/v1/stories/status").also {
            org.springframework.web.util.ServletRequestPathUtils.parseAndCache(it)
        }
        assertTrue(mapped.matches(commitReq))
        assertFalse(mapped.matches(statusReq))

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
            .addMappedInterceptors(arrayOf("/api/v1/stories/commit"), LocalStoryCommitFaultInterceptor(state, userProvider))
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

        assertFalse(state.isFailNextCommitOnce(userId))
        assertTrue(state.isFailNextCommitOnce(otherUserId), "Other user's fault flag must remain untouched")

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
