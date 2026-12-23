package io.tripventory.backend

import io.tripventory.intelligence.application.StoryExtractor
import io.tripventory.intelligence.infrastructure.gemini.GeminiStoryParserConfiguration
import io.tripventory.story.application.SpeechTranscriber
import io.tripventory.story.infrastructure.stt.StorySttConfiguration
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LocalStoryFixtureConfigurationTest {
    private fun context(profile: String) = ApplicationContextRunner()
        .withInitializer { it.environment.setActiveProfiles(profile) }
        .withUserConfiguration(
            LocalStoryStubState::class.java, LocalDeterministicStoryExtractor::class.java,
            LocalDeterministicSpeechTranscriber::class.java, GeminiStoryParserConfiguration::class.java,
            StorySttConfiguration::class.java
        )

    @Test
    fun `explicit local E2E fixture selects deterministic providers even with configured live keys`() {
        context("local").withPropertyValues(
            "tripventory.local.story-fixture=true",
            "tripventory.intelligence.gemini.enabled=true",
            "tripventory.intelligence.gemini.api-key=fixture-not-a-real-key",
            "tripventory.intelligence.stt.provider=openai",
            "tripventory.intelligence.stt.open-ai-api-key=fixture-not-a-real-key"
        ).run { application ->
            assertEquals(1, application.getBeansOfType(StoryExtractor::class.java).size)
            assertEquals(1, application.getBeansOfType(SpeechTranscriber::class.java).size)
            val parser = assertIs<LocalDeterministicStoryExtractor>(application.getBean(StoryExtractor::class.java))
            assertIs<LocalDeterministicSpeechTranscriber>(application.getBean(SpeechTranscriber::class.java))
            assertTrue(parser.isAvailable())
            val state = application.getBean(LocalStoryStubState::class.java)
            state.aiAvailable.set(false)
            assertFalse(parser.isAvailable())
            state.reset()
            assertTrue(parser.isAvailable())
        }
    }

    @Test
    fun `ordinary local and nonlocal environments never receive synthetic providers by default`() {
        for (profile in listOf("local", "prod")) {
            context(profile).withPropertyValues("tripventory.intelligence.gemini.enabled=false").run { application ->
                assertTrue(application.getBeansOfType(StoryExtractor::class.java).isEmpty())
                assertTrue(application.getBeansOfType(SpeechTranscriber::class.java).isEmpty())
            }
        }
        context("prod").withPropertyValues(
            "tripventory.local.story-fixture=true", "tripventory.intelligence.gemini.enabled=false"
        ).run { application ->
            assertTrue(application.getBeansOfType(StoryExtractor::class.java).isEmpty())
            assertTrue(application.getBeansOfType(SpeechTranscriber::class.java).isEmpty())
        }
    }
}
