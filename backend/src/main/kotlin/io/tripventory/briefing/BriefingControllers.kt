package io.tripventory.briefing

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.BaggageCheckAggregateDto
import io.tripventory.shared.api.BaggageCheckReportRequestDto
import io.tripventory.shared.api.LinkedBaggageReceiptDto
import io.tripventory.shared.api.BriefingFeatureFlagsDto
import io.tripventory.shared.api.BriefingModerationActionDto
import io.tripventory.shared.api.BriefingModerationItemDto
import io.tripventory.shared.api.FlightTerminalAlertPrefDto
import io.tripventory.shared.api.UserLoungeAccessDto
import io.tripventory.shared.api.UserLoungeVisitDto
import io.tripventory.shared.api.WifiQualityAggregateDto
import io.tripventory.shared.api.WifiSpeedReportRequestDto
import io.tripventory.shared.api.WifiReportReceiptDto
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
class BriefingFlagsController(private val flags: BriefingFeatureFlags,private val currentUser: CurrentUserProvider) {
    @GetMapping("/flags")
    fun flags(): BriefingFeatureFlagsDto = flags.toDto().copy(ownerModeration=flags.isOwner(currentUser.requireUserId().toString()))
}

@RestController
@RequestMapping("/api/v1/me")
class BriefingPersonalController(
    private val service: BriefingCommunityService,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping("/lounge-access")
    fun listLoungeAccess(@RequestParam(defaultValue = "false") includeArchived: Boolean): List<UserLoungeAccessDto> =
        service.listLoungeAccess(currentUser.requireUserId(), includeArchived)

    @PostMapping("/lounge-access")
    fun createLoungeAccess(@RequestBody dto: UserLoungeAccessDto): UserLoungeAccessDto =
        service.createLoungeAccess(currentUser.requireUserId(), dto.copy(id = requireNotNull(dto.id)))

    @PutMapping("/lounge-access/{id}")
    fun updateLoungeAccess(@PathVariable id: String, @RequestBody dto: UserLoungeAccessDto): UserLoungeAccessDto =
        service.updateLoungeAccess(currentUser.requireUserId(), dto.copy(id = id))

    @DeleteMapping("/lounge-access/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteLoungeAccess(@PathVariable id: String) {
        service.deleteLoungeAccess(currentUser.requireUserId(), UUID.fromString(id))
    }

    @GetMapping("/lounge-visits")
    fun listLoungeVisits(@RequestParam(defaultValue = "false") includeUndone: Boolean): List<UserLoungeVisitDto> =
        service.listLoungeVisits(currentUser.requireUserId(), includeUndone)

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
    private val linkedBaggage: LinkedBaggageReportService,
    private val speedtestAdapter: SpeedtestImportAdapter,
    private val currentUser: CurrentUserProvider,
) {
    @GetMapping("/baggage-checks/{iata}")
    fun baggageAggregates(
        @PathVariable iata: String,
        @RequestParam(defaultValue = "90") windowDays: Int,
    ): List<BaggageCheckAggregateDto> = service.getBaggageAggregates(iata, windowDays)

    @PostMapping("/baggage-checks")
    fun submitBaggageReport(@RequestBody req: BaggageCheckReportRequestDto): LinkedBaggageReceiptDto =
        linkedBaggage.submit(currentUser.requireUserId(),req)

    @GetMapping("/baggage-checks/receipt/{flightId}")
    fun baggageReceipt(@PathVariable flightId: String): List<LinkedBaggageReceiptDto> =
        linkedBaggage.own(currentUser.requireUserId(),UUID.fromString(flightId))

    @DeleteMapping("/baggage-checks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun retractBaggageReport(@PathVariable id: String) {
        linkedBaggage.retract(currentUser.requireUserId(), UUID.fromString(id))
    }

    @GetMapping("/wifi-reports/{iata}")
    fun wifiAggregates(
        @PathVariable iata: String,
        @RequestParam(defaultValue = "90") windowDays: Int,
    ): List<WifiQualityAggregateDto> = service.getWifiAggregates(iata, windowDays)

    @PostMapping("/wifi-reports")
    fun submitWifiReport(@RequestBody req: WifiSpeedReportRequestDto): WifiReportReceiptDto {
        val user = currentUser.requireUserId()
        require(req.clientMutationId != null && req.measuredAt != null && req.expectedAirportId != null) { "Mutation, measurement time and physical airport are required" }
        return service.wifiReportReceipt(user, service.submitWifiReport(user,req))
    }

    @GetMapping("/wifi-reports/receipts")
    fun wifiReceipts(@RequestParam airportId: String,@RequestParam networkId: String,@RequestParam(required=false) beforeId: String?): List<WifiReportReceiptDto> =
        service.wifiReportReceipts(currentUser.requireUserId(),UUID.fromString(airportId),networkId,beforeId?.let(UUID::fromString))

    @GetMapping("/wifi-reports/receipt/{id}")
    fun wifiReceipt(@PathVariable id: String): WifiReportReceiptDto =
        service.wifiReportReceipt(currentUser.requireUserId(),UUID.fromString(id))

    @DeleteMapping("/wifi-reports/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun retractWifiReport(@PathVariable id: String) = service.retractWifiReport(currentUser.requireUserId(),UUID.fromString(id))

    @PostMapping("/wifi-reports/inspect-speedtest")
    fun inspectSpeedtest(@RequestBody body: Map<String, String>): SpeedtestImportResult {
        currentUser.requireUserId()
        val text = body["text"].orEmpty()
        require(text.length <= 1000) { "Speedtest text is too long" }
        return speedtestAdapter.inspectSharedText(text)
    }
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
