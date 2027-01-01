package io.tripventory.briefing

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.BaggageCheckAggregateDto
import io.tripventory.shared.api.BaggageCheckReportRequestDto
import io.tripventory.shared.api.BriefingFeatureFlagsDto
import io.tripventory.shared.api.BriefingModerationActionDto
import io.tripventory.shared.api.BriefingModerationItemDto
import io.tripventory.shared.api.FlightTerminalAlertPrefDto
import io.tripventory.shared.api.UserLoungeAccessDto
import io.tripventory.shared.api.UserLoungeVisitDto
import io.tripventory.shared.api.WifiQualityAggregateDto
import io.tripventory.shared.api.WifiSpeedReportRequestDto
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/briefing")
class BriefingFlagsController(private val flags: BriefingFeatureFlags) {
    @GetMapping("/flags")
    fun flags(): BriefingFeatureFlagsDto = flags.toDto()
}

@RestController
@RequestMapping("/api/v1/me")
class BriefingPersonalController(
    private val service: BriefingCommunityService,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping("/lounge-access")
    fun listLoungeAccess(): List<UserLoungeAccessDto> = service.listLoungeAccess(currentUser.requireUserId())

    @PostMapping("/lounge-access")
    fun createLoungeAccess(@RequestBody dto: UserLoungeAccessDto): UserLoungeAccessDto =
        service.upsertLoungeAccess(currentUser.requireUserId(), dto.copy(id = null))

    @PutMapping("/lounge-access/{id}")
    fun updateLoungeAccess(@PathVariable id: String, @RequestBody dto: UserLoungeAccessDto): UserLoungeAccessDto =
        service.upsertLoungeAccess(currentUser.requireUserId(), dto.copy(id = id))

    @DeleteMapping("/lounge-access/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteLoungeAccess(@PathVariable id: String) {
        service.deleteLoungeAccess(currentUser.requireUserId(), UUID.fromString(id))
    }

    @PostMapping("/lounge-visits")
    fun recordVisit(@RequestBody dto: UserLoungeVisitDto): UserLoungeVisitDto =
        service.recordLoungeVisit(currentUser.requireUserId(), dto)

    @DeleteMapping("/lounge-visits/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun undoVisit(@PathVariable id: String) {
        service.undoLoungeVisit(currentUser.requireUserId(), UUID.fromString(id))
    }

    @GetMapping("/flight-alert-prefs")
    fun getAlertPrefs(): FlightTerminalAlertPrefDto = service.getAlertPrefs(currentUser.requireUserId())

    @PutMapping("/flight-alert-prefs")
    fun saveAlertPrefs(@RequestBody dto: FlightTerminalAlertPrefDto): FlightTerminalAlertPrefDto =
        service.saveAlertPrefs(currentUser.requireUserId(), dto)
}

@RestController
@RequestMapping("/api/v1/community")
class BriefingCommunityController(
    private val service: BriefingCommunityService,
    private val speedtestAdapter: SpeedtestImportAdapter,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping("/baggage-checks/{iata}")
    fun baggageAggregates(
        @PathVariable iata: String,
        @RequestParam(defaultValue = "90") windowDays: Int,
    ): List<BaggageCheckAggregateDto> = service.getBaggageAggregates(iata, windowDays)

    @PostMapping("/baggage-checks")
    fun submitBaggageReport(@RequestBody req: BaggageCheckReportRequestDto): Map<String, String> =
        mapOf("id" to service.upsertBaggageReport(currentUser.requireUserId(), req).toString())

    @DeleteMapping("/baggage-checks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun retractBaggageReport(@PathVariable id: String) {
        service.retractBaggageReport(currentUser.requireUserId(), UUID.fromString(id))
    }

    @GetMapping("/wifi-reports/{iata}")
    fun wifiAggregates(
        @PathVariable iata: String,
        @RequestParam(defaultValue = "90") windowDays: Int,
    ): List<WifiQualityAggregateDto> = service.getWifiAggregates(iata, windowDays)

    @PostMapping("/wifi-reports")
    fun submitWifiReport(@RequestBody req: WifiSpeedReportRequestDto): Map<String, String> =
        mapOf("id" to service.submitWifiReport(currentUser.requireUserId(), req).toString())

    @PostMapping("/wifi-reports/inspect-speedtest")
    fun inspectSpeedtest(@RequestBody body: Map<String, String>): SpeedtestImportResult =
        speedtestAdapter.inspectSharedText(body["text"].orEmpty())
}

@RestController
@RequestMapping("/api/v1/admin/briefing-moderation")
class BriefingModerationController(
    private val service: BriefingCommunityService,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping
    fun queue(@RequestParam(required = false) airport: String?): List<BriefingModerationItemDto> =
        service.listModerationQueue(currentUser.requireUserId(), airport)

    @PostMapping("/{kind}/{id}")
    fun moderate(
        @PathVariable kind: String,
        @PathVariable id: String,
        @RequestBody req: BriefingModerationActionDto,
    ): BriefingModerationItemDto =
        service.moderateItem(currentUser.requireUserId(), kind, UUID.fromString(id), req)

    @ExceptionHandler(BriefingForbiddenException::class)
    fun handleForbidden(ex: BriefingForbiddenException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.FORBIDDEN).body(mapOf("error" to (ex.message ?: "Forbidden")))
}
