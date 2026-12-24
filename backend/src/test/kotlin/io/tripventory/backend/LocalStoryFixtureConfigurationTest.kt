package io.tripventory.backend

import io.tripventory.intelligence.application.StoryExtractor
import io.tripventory.intelligence.infrastructure.gemini.GeminiStoryParserConfiguration
import io.tripventory.story.application.SpeechTranscriber
import io.tripventory.story.infrastructure.stt.StorySttConfiguration
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LocalStoryFixtureConfigurationTest {
    private fun context(profile: String) = ApplicationContextRunner()
        .withInitializer { it.environment.setActiveProfiles(profile) }
        .withUserConfiguration(
            LocalStoryStubState::class.java, LocalDeterministicStoryExtractor::class.java,
            LocalDeterministicSpeechTranscriber::class.java, LocalStoryCommitFaultConfiguration::class.java,
            LocalStoryCitiesFixtureSeeder::class.java, LocalE2eSupportController::class.java,
            GeminiStoryParserConfiguration::class.java, StorySttConfiguration::class.java
        )

    private fun dummyDataSource(): javax.sql.DataSource = java.lang.reflect.Proxy.newProxyInstance(
        javax.sql.DataSource::class.java.classLoader,
        arrayOf(javax.sql.DataSource::class.java)
    ) { _, method, _ ->
        throw UnsupportedOperationException("Stub DataSource does not support ${method.name}")
    } as javax.sql.DataSource

    private fun stubUserProvider(): io.tripventory.identity.CurrentUserProvider =
        object : io.tripventory.identity.CurrentUserProvider {
            override fun requireUserId(): UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")
        }

    @Test
    fun `explicit local E2E fixture selects deterministic providers even with configured live keys`() {
        context("local").withPropertyValues(
            "tripventory.local.story-fixture=true",
            "tripventory.intelligence.gemini.enabled=true",
            "tripventory.intelligence.gemini.api-key=fixture-not-a-real-key",
            "tripventory.intelligence.stt.provider=openai",
            "tripventory.intelligence.stt.open-ai-api-key=fixture-not-a-real-key"
        ).withBean(org.springframework.jdbc.core.JdbcTemplate::class.java, { org.springframework.jdbc.core.JdbcTemplate(dummyDataSource()) })
            .withBean(io.tripventory.identity.CurrentUserProvider::class.java, { stubUserProvider() })
            .run { application ->
                val userId = UUID.fromString("00000000-0000-0000-0000-000000000001")
                val otherUser = UUID.fromString("00000000-0000-0000-0000-000000000002")
                assertEquals(1, application.getBeansOfType(StoryExtractor::class.java).size)
                assertEquals(1, application.getBeansOfType(SpeechTranscriber::class.java).size)
                val parser = assertIs<LocalDeterministicStoryExtractor>(application.getBean(StoryExtractor::class.java))
                assertIs<LocalDeterministicSpeechTranscriber>(application.getBean(SpeechTranscriber::class.java))
                assertTrue(parser.isAvailable())
                val state = application.getBean(LocalStoryStubState::class.java)
                state.setAiAvailable(userId, false)
                assertFalse(parser.isAvailable())
                assertTrue(state.isAiAvailable(otherUser), "Stub availability flag must be isolated per userId")
                state.reset(userId)
                assertTrue(parser.isAvailable())
            }
    }

    @Test
    fun `ordinary local and nonlocal environments never receive synthetic providers by default`() {
        for (profile in listOf("local", "prod")) {
            val runner = ApplicationContextRunner()
                .withInitializer { it.environment.setActiveProfiles(profile) }
                .withUserConfiguration(
                    LocalStoryStubState::class.java, LocalDeterministicStoryExtractor::class.java,
                    LocalDeterministicSpeechTranscriber::class.java, LocalStoryCommitFaultConfiguration::class.java,
                    LocalStoryCitiesFixtureSeeder::class.java, LocalE2eSupportController::class.java,
                    GeminiStoryParserConfiguration::class.java, StorySttConfiguration::class.java
                )
                .withPropertyValues("tripventory.intelligence.gemini.enabled=false")
            val configured = if (profile == "local") {
                runner
                    .withBean(org.springframework.jdbc.core.JdbcTemplate::class.java, { org.springframework.jdbc.core.JdbcTemplate(dummyDataSource()) })
                    .withBean(io.tripventory.identity.CurrentUserProvider::class.java, { stubUserProvider() })
            } else runner
            configured.run { application ->
                assertTrue(application.getBeansOfType(StoryExtractor::class.java).isEmpty())
                assertTrue(application.getBeansOfType(SpeechTranscriber::class.java).isEmpty())
                if (profile != "local") {
                    assertTrue(application.getBeansOfType(LocalStoryCommitFaultConfiguration::class.java).isEmpty())
                    assertTrue(application.getBeansOfType(LocalStoryCitiesFixtureSeeder::class.java).isEmpty())
                    assertTrue(application.getBeansOfType(LocalE2eSupportController::class.java).isEmpty())
                    assertTrue(application.getBeansOfType(LocalStoryStubState::class.java).isEmpty())
                }
            }
        }
        context("prod").withPropertyValues(
            "tripventory.local.story-fixture=true", "tripventory.intelligence.gemini.enabled=false"
        ).run { application ->
            assertTrue(application.getBeansOfType(StoryExtractor::class.java).isEmpty())
            assertTrue(application.getBeansOfType(SpeechTranscriber::class.java).isEmpty())
            assertTrue(application.getBeansOfType(LocalStoryCommitFaultConfiguration::class.java).isEmpty())
            assertTrue(application.getBeansOfType(LocalStoryCitiesFixtureSeeder::class.java).isEmpty())
            assertTrue(application.getBeansOfType(LocalE2eSupportController::class.java).isEmpty())
            assertTrue(application.getBeansOfType(LocalStoryStubState::class.java).isEmpty())
        }
    }
}
