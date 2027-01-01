package io.tripventory.backend

import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedJourney
import io.tripventory.intelligence.application.ExtractedLeg
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.ExtractedStoryVisit
import io.tripventory.intelligence.application.ExtractedSuppressed
import io.tripventory.intelligence.application.ExtractedTimeCue
import io.tripventory.intelligence.application.StoryExtractor
import io.tripventory.intelligence.application.TravelTextExtractionException
import io.tripventory.story.application.SpeechTranscriber
import io.tripventory.story.application.TranscriptionRequest
import io.tripventory.story.application.TranscriptionResult
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.identity.CurrentUserProvider
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Mutable per-user control state for local/E2E Travel Story testing ONLY (`@Profile("local")`).
 * Reset per account by `POST /__test/reset` so parallel E2E workers never interfere with each other.
 */
@Component
@Profile("local")
class LocalStoryStubState {
    private val aiAvailableByUser = ConcurrentHashMap<UUID, AtomicBoolean>()
    private val failNextCommitOnceByUser = ConcurrentHashMap<UUID, AtomicBoolean>()
    private val defaultAiAvailable = AtomicBoolean(true)
    private val defaultFailNextCommitOnce = AtomicBoolean(false)

    fun isAiAvailable(userId: UUID?): Boolean =
        if (userId != null) aiAvailableByUser[userId]?.get() ?: true else defaultAiAvailable.get()

    fun setAiAvailable(userId: UUID?, available: Boolean) {
        if (userId != null) aiAvailableByUser.computeIfAbsent(userId) { AtomicBoolean(true) }.set(available)
        else defaultAiAvailable.set(available)
    }

    fun isFailNextCommitOnce(userId: UUID?): Boolean =
        if (userId != null) failNextCommitOnceByUser[userId]?.get() ?: false else defaultFailNextCommitOnce.get()

    fun setFailNextCommitOnce(userId: UUID?, fail: Boolean) {
        if (userId != null) failNextCommitOnceByUser.computeIfAbsent(userId) { AtomicBoolean(false) }.set(fail)
        else defaultFailNextCommitOnce.set(fail)
    }

    fun consumeFailNextCommitOnce(userId: UUID?): Boolean =
        if (userId != null) failNextCommitOnceByUser[userId]?.compareAndSet(true, false) ?: false
        else defaultFailNextCommitOnce.compareAndSet(true, false)

    fun reset(userId: UUID) {
        aiAvailableByUser.remove(userId)
        failNextCommitOnceByUser.remove(userId)
    }

    fun reset() {
        aiAvailableByUser.clear()
        failNextCommitOnceByUser.clear()
        defaultAiAvailable.set(true)
        defaultFailNextCommitOnce.set(false)
    }
}

private fun currentUserIdOrNull(provider: ObjectProvider<CurrentUserProvider>?): UUID? =
    provider?.getIfAvailable()?.let { runCatching { it.requireUserId() }.getOrNull() }

/**
 * Deterministic `StoryExtractor` registered ONLY in an explicitly enabled local E2E fixture.
 * Returns the synthetic shifted §14 scenario (`1994`, age 18 = `2002–2003` for birth year `1984`) so
 * full-stack Web E2E exercises the real Spring Boot API, real PostGIS resolution, OD-64 links,
 * real commit, real footprint/TP reveal, and real page reload without live AI credentials.
 */
@Component
@Profile("local")
@ConditionalOnProperty("tripventory.local.story-fixture", havingValue = "true")
class LocalDeterministicStoryExtractor(
    private val state: LocalStoryStubState,
    private val currentUser: ObjectProvider<CurrentUserProvider>
) : StoryExtractor {
    override fun isAvailable(): Boolean = state.isAiAvailable(currentUserIdOrNull(currentUser))

    override fun extractStory(text: String, booking: Boolean, todayIso: String): ExtractedStory {
        if (!state.isAiAvailable(currentUserIdOrNull(currentUser))) {
            throw TravelTextExtractionException("AI parser is temporarily unavailable")
        }
        val lower = text.lowercase()
        // A separate synthetic journey intentionally omits the departure; the classic §14 fixture stays unchanged.
        if (lower == "i visited siena without specifying a departure.") {
            return ExtractedStory(
                journeys = listOf(
                    ExtractedJourney(
                        title = "A visit to Siena",
                        originSource = "UNKNOWN",
                        visits = listOf(ExtractedStoryVisit("Siena", "Siena", "ITA")),
                        legs = listOf(ExtractedLeg(travelMode = "UNKNOWN", direction = "OUTBOUND"))
                    )
                )
            )
        }
        if (lower == "i visited siena in 1994 and flew krk to fra in 2019, separately.") {
            return ExtractedStory(
                journeys = emptyList(),
                standaloneVisits = listOf(ExtractedStoryVisit("Siena", "Siena", "ITA",
                    time = ExtractedTimeCue(precision = "YEAR", rawDate = "1994"))),
                standaloneFlights = listOf(ExtractedFlight(originIata = "KRK", destinationIata = "FRA",
                    departureDate = "2019", confidence = 1.0))
            )
        }
        // Flights told from memory: no numbers or times, one already flown and one still ahead.
        if (lower == "i flew krk to fra yesterday and fly back from fra to krk in three days.") {
            val today = java.time.LocalDate.parse(todayIso)
            return ExtractedStory(
                journeys = emptyList(),
                standaloneFlights = listOf(
                    ExtractedFlight(originIata = "KRK", destinationIata = "FRA", flightNumber = "UNKNOWN",
                        originMention = "KRK", destinationMention = "FRA",
                        departureDate = today.minusDays(1).toString(), confidence = 1.0),
                    ExtractedFlight(originIata = "FRA", destinationIata = "KRK", flightNumber = "UNKNOWN",
                        originMention = "FRA", destinationMention = "KRK",
                        departureDate = today.plusDays(3).toString(), confidence = 1.0)
                )
            )
        }
        val hasClassicScenario = lower.contains("siena") || lower.contains("mariacel") || lower.contains("1994") || lower.contains("assisi")
        if (!hasClassicScenario) {
            return ExtractedStory(
                journeys = listOf(
                    ExtractedJourney(
                        title = "Italy 1994",
                        time = ExtractedTimeCue(precision = "YEAR", semantics = "WINDOW", rawDate = "1994"),
                        orderMode = "UNORDERED",
                        originPlace = "Poland",
                        originCountry = "POL",
                        originSource = "EXPLICIT",
                        visits = listOf(
                            ExtractedStoryVisit("Siena", "Siena", "ITA"),
                            ExtractedStoryVisit("Assisi", "Assisi", "ITA")
                        ),
                        legs = listOf(ExtractedLeg(travelMode = "UNKNOWN", direction = "UNSPECIFIED"))
                    )
                )
            )
        }
        return ExtractedStory(
            journeys = listOf(
                ExtractedJourney(
                    title = "Italy 1994",
                    time = ExtractedTimeCue(precision = "MONTH_RANGE", semantics = "WINDOW", rawDate = "1994-07..1994-09"),
                    orderMode = "UNORDERED",
                    originPlace = "Poland",
                    originCountry = "POL",
                    originSource = "EXPLICIT",
                    returnPlace = "Poland",
                    returnCountry = "POL",
                    returnSource = "EXPLICIT",
                    visits = listOf(
                        ExtractedStoryVisit("Siena", "Siena", "ITA"),
                        ExtractedStoryVisit("Assisi", "Assisi", "ITA"),
                        ExtractedStoryVisit("Florence", "Florence", "ITA"),
                        ExtractedStoryVisit("Pisa", "Pisa", "ITA")
                    ),
                    legs = listOf(ExtractedLeg(travelMode = "UNKNOWN", direction = "UNSPECIFIED"))
                ),
                ExtractedJourney(
                    title = "Cycling to Italy",
                    time = ExtractedTimeCue(precision = "YEAR_RANGE", ageYears = 18, rawExpression = "when I was 18"),
                    orderMode = "PARTIAL",
                    originPlace = null,
                    originSource = "UNKNOWN",
                    returnPlace = "Poland",
                    returnCountry = "POL",
                    returnSource = "EXPLICIT",
                    hasAdditionalUnlistedStops = true,
                    visits = listOf(
                        ExtractedStoryVisit("Mariacel", "Mariazell", "AUT", groupLabel = "main"),
                        ExtractedStoryVisit("Venice", "Venice", "ITA", groupLabel = "main"),
                        ExtractedStoryVisit("Assisi", "Assisi", "ITA", groupLabel = "main"),
                        ExtractedStoryVisit("Rome", "Rome", "ITA", groupLabel = "main")
                    ),
                    legs = listOf(
                        ExtractedLeg(travelMode = "BICYCLE", direction = "OUTBOUND"),
                        ExtractedLeg(
                            travelMode = "COACH",
                            direction = "RETURN",
                            afterMemberGroup = "main",
                            destinationPlace = "Poland",
                            destinationCountry = "POL"
                        )
                    )
                )
            ),
            suppressed = listOf(ExtractedSuppressed("Austria transit", "TRANSIT_ONLY"))
        )
    }
}

/** Deterministic STT only for the explicit local E2E fixture; never a regular local fallback. */
@Component
@Profile("local")
@ConditionalOnProperty("tripventory.local.story-fixture", havingValue = "true")
class LocalDeterministicSpeechTranscriber : SpeechTranscriber {
    override val providerName = "local-stub"
    override val modelName = "deterministic-1"

    override fun transcribe(request: TranscriptionRequest): TranscriptionResult =
        TranscriptionResult(
            transcript = "In 1994 I visited Siena, Assisi, Florence and Pisa from Poland.",
            provider = providerName,
            model = modelName
        )
}

/**
 * One-shot HTTP 503 fault injector for real full-stack Web E2E retry verification (`@Profile("local")` only).
 * Registered as a Spring MVC [HandlerInterceptor] (not a servlet filter) so `CorsInterceptor` applies
 * `Access-Control-Allow-Origin` and [io.tripventory.common.ApiExceptionHandler] returns standard
 * `application/problem+json` with `X-Request-Id`.
 */
@Configuration
@Profile("local")
@ConditionalOnProperty("tripventory.local.story-fixture", havingValue = "true")
class LocalStoryCommitFaultConfiguration(
    private val state: LocalStoryStubState,
    private val currentUser: ObjectProvider<CurrentUserProvider>
) : WebMvcConfigurer {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(LocalStoryCommitFaultInterceptor(state, currentUser))
            .addPathPatterns("/api/v1/stories/commit")
    }
}

class LocalStoryCommitFaultInterceptor(
    private val state: LocalStoryStubState,
    private val currentUser: ObjectProvider<CurrentUserProvider>? = null
) : HandlerInterceptor {
    override fun preHandle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any
    ): Boolean {
        if (request.method == "POST" &&
            request.requestURI == "/api/v1/stories/commit" &&
            state.consumeFailNextCommitOnce(currentUserIdOrNull(currentUser))
        ) {
            throw ServiceUnavailableException("Could not save your story. Your edits are still here — try again.")
        }
        return true
    }
}
