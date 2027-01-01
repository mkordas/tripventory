package io.tripventory.briefing

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.shared.api.BaggageCheckAggregateDto
import io.tripventory.shared.api.BaggageCheckReportRequestDto
import io.tripventory.shared.api.BriefingModerationActionDto
import io.tripventory.shared.api.BriefingModerationItemDto
import io.tripventory.shared.api.FlightTerminalAlertPrefDto
import io.tripventory.shared.api.UserLoungeAccessDto
import io.tripventory.shared.api.UserLoungeVisitDto
import io.tripventory.shared.api.WifiOwnerPinnedDto
import io.tripventory.shared.api.WifiQualityAggregateDto
import io.tripventory.shared.api.WifiSpeedReportRequestDto
import io.tripventory.shared.domain.briefing.BaggageStatsCalculator
import io.tripventory.shared.domain.briefing.RawBaggageReport
import io.tripventory.shared.domain.briefing.TriStateCheck
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.sql.Date
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Backend persistence and privacy-safe aggregation for TV-1198 private lounge access,
 * pre-flight alert prefs, community baggage/Wi-Fi reports, and Owner moderation.
 */
@Service
class BriefingCommunityService(
    private val jdbc: JdbcTemplate,
    private val flags: BriefingFeatureFlags,
    private val clock: Clock,
    private val catalogue: AirportBriefingCatalogueSource,
) {
    // --- Private Lounge Access & Visits ---

    fun listLoungeAccess(userId: UUID): List<UserLoungeAccessDto> =
        jdbc.query(
            """
            SELECT id, program, alias, issuer, variant, country, valid_from, valid_to,
                   visits_limit, visits_used, reset_policy, guest_fee_amount, guest_fee_currency,
                   free_guests_count, children_policy, active
            FROM user_lounge_access
            WHERE user_id = ?
            ORDER BY alias ASC, id ASC
            """.trimIndent(),
            { rs, _ ->
                UserLoungeAccessDto(
                    id = rs.getObject("id", UUID::class.java).toString(),
                    program = rs.getString("program"),
                    alias = rs.getString("alias"),
                    issuer = rs.getString("issuer"),
                    variant = rs.getString("variant"),
                    country = rs.getString("country"),
                    validFrom = rs.getDate("valid_from")?.toLocalDate()?.toString(),
                    validTo = rs.getDate("valid_to")?.toLocalDate()?.toString(),
                    visitsLimit = rs.getObject("visits_limit") as? Int,
                    visitsUsed = rs.getInt("visits_used"),
                    resetPolicy = rs.getString("reset_policy"),
                    guestFeeAmount = rs.getBigDecimal("guest_fee_amount")?.toPlainString(),
                    guestFeeCurrency = rs.getString("guest_fee_currency"),
                    freeGuestsCount = rs.getObject("free_guests_count") as? Int,
                    childrenPolicy = rs.getString("children_policy"),
                    active = rs.getBoolean("active"),
                )
            },
            userId,
        )

    @Transactional
    fun upsertLoungeAccess(userId: UUID, dto: UserLoungeAccessDto): UserLoungeAccessDto {
        val id = dto.id?.let { UUID.fromString(it) } ?: UUID.randomUUID()
        val now = Timestamp.from(clock.instant())
        val updated = jdbc.update(
            """
            INSERT INTO user_lounge_access (
                id, user_id, program, alias, issuer, variant, country, valid_from, valid_to,
                visits_limit, visits_used, reset_policy, guest_fee_amount, guest_fee_currency,
                free_guests_count, children_policy, active, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE SET
                program = EXCLUDED.program,
                alias = EXCLUDED.alias,
                issuer = EXCLUDED.issuer,
                variant = EXCLUDED.variant,
                country = EXCLUDED.country,
                valid_from = EXCLUDED.valid_from,
                valid_to = EXCLUDED.valid_to,
                visits_limit = EXCLUDED.visits_limit,
                visits_used = EXCLUDED.visits_used,
                reset_policy = EXCLUDED.reset_policy,
                guest_fee_amount = EXCLUDED.guest_fee_amount,
                guest_fee_currency = EXCLUDED.guest_fee_currency,
                free_guests_count = EXCLUDED.free_guests_count,
                children_policy = EXCLUDED.children_policy,
                active = EXCLUDED.active,
                updated_at = EXCLUDED.updated_at
            WHERE user_lounge_access.user_id = EXCLUDED.user_id
            """.trimIndent(),
            id, userId, dto.program.uppercase().take(40), dto.alias.take(120),
            dto.issuer?.take(120), dto.variant?.take(120), dto.country?.take(8),
            dto.validFrom?.let { Date.valueOf(LocalDate.parse(it)) },
            dto.validTo?.let { Date.valueOf(LocalDate.parse(it)) },
            dto.visitsLimit, dto.visitsUsed.coerceAtLeast(0), dto.resetPolicy?.take(40),
            dto.guestFeeAmount?.let { BigDecimal(it) }, dto.guestFeeCurrency?.uppercase()?.take(3),
            dto.freeGuestsCount, dto.childrenPolicy?.take(240), dto.active, now, now,
        )
        if (updated == 0) throw NotFoundException("Lounge access not found for this account")
        return dto.copy(id = id.toString())
    }

    @Transactional
    fun deleteLoungeAccess(userId: UUID, id: UUID) {
        val deleted = jdbc.update("DELETE FROM user_lounge_access WHERE id = ? AND user_id = ?", id, userId)
        if (deleted == 0) throw NotFoundException("Lounge access not found")
    }

    @Transactional
    fun recordLoungeVisit(userId: UUID, dto: UserLoungeVisitDto): UserLoungeVisitDto {
        val visitId = UUID.randomUUID()
        val accessUuid = UUID.fromString(dto.accessId)
        val updated = jdbc.update(
            "UPDATE user_lounge_access SET visits_used = visits_used + 1, updated_at = ? WHERE id = ? AND user_id = ?",
            Timestamp.from(clock.instant()), accessUuid, userId,
        )
        if (updated == 0) throw NotFoundException("Lounge access not found")
        jdbc.update(
            """
            INSERT INTO user_lounge_visits (id, user_id, access_id, airport_iata, branch_id, flight_segment_key, guests_count, visited_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            visitId, userId, accessUuid, dto.airportIata.uppercase().take(3),
            dto.branchId.take(120), dto.flightSegmentKey?.take(160),
            dto.guestsCount.coerceAtLeast(0), Timestamp.from(Instant.parse(dto.visitedAt)),
        )
        return dto.copy(id = visitId.toString())
    }

    @Transactional
    fun undoLoungeVisit(userId: UUID, visitId: UUID) {
        val accessId = jdbc.query(
            "DELETE FROM user_lounge_visits WHERE id = ? AND user_id = ? RETURNING access_id",
            { rs, _ -> rs.getObject("access_id", UUID::class.java) },
            visitId, userId,
        ).firstOrNull() ?: throw NotFoundException("Lounge visit not found")
        jdbc.update(
            "UPDATE user_lounge_access SET visits_used = GREATEST(0, visits_used - 1), updated_at = ? WHERE id = ? AND user_id = ?",
            Timestamp.from(clock.instant()), accessId, userId,
        )
    }

    // --- Pre-flight Alert Preferences ---

    fun getAlertPrefs(userId: UUID): FlightTerminalAlertPrefDto =
        jdbc.query(
            "SELECT enabled, lead_minutes_before_departure, gate_reminder_buffer_minutes FROM flight_terminal_alert_prefs WHERE user_id = ?",
            { rs, _ ->
                FlightTerminalAlertPrefDto(
                    enabled = rs.getBoolean("enabled"),
                    leadMinutesBeforeDeparture = rs.getInt("lead_minutes_before_departure"),
                    gateReminderBufferMinutes = rs.getInt("gate_reminder_buffer_minutes"),
                )
            },
            userId,
        ).firstOrNull() ?: FlightTerminalAlertPrefDto()

    @Transactional
    fun saveAlertPrefs(userId: UUID, dto: FlightTerminalAlertPrefDto): FlightTerminalAlertPrefDto {
        val lead = dto.leadMinutesBeforeDeparture.coerceIn(30, 1440)
        val buffer = dto.gateReminderBufferMinutes.coerceIn(0, 120)
        jdbc.update(
            """
            INSERT INTO flight_terminal_alert_prefs (user_id, enabled, lead_minutes_before_departure, gate_reminder_buffer_minutes, updated_at)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (user_id) DO UPDATE SET
                enabled = EXCLUDED.enabled,
                lead_minutes_before_departure = EXCLUDED.lead_minutes_before_departure,
                gate_reminder_buffer_minutes = EXCLUDED.gate_reminder_buffer_minutes,
                updated_at = EXCLUDED.updated_at
            """.trimIndent(),
            userId, dto.enabled, lead, buffer, Timestamp.from(clock.instant()),
        )
        return FlightTerminalAlertPrefDto(dto.enabled, lead, buffer)
    }

    /** Only IDs in the packaged, evidence-backed airport catalogue are public grouping keys. */
    private fun knownPublicWifiIds(iata: String): Set<String> {
        val physicalAirportId = catalogue.airportIdFor(iata) ?: return emptySet()
        val briefing = catalogue.briefingFor(iata, physicalAirportId) ?: return emptySet()
        if (!briefing.iata.equals(iata, ignoreCase = true)) return emptySet()
        val evidenceIds = briefing.evidence.map { it.id }.toSet()
        return briefing.wifiNetworks.filter { network ->
            network.networkId.isNotBlank() && network.evidenceIds.isNotEmpty() &&
                network.evidenceIds.all { it in evidenceIds }
        }.map { it.networkId }.toSet()
    }

    // --- Community Baggage Check Reports & Public Aggregates ---

    @Transactional
    fun upsertBaggageReport(userId: UUID, req: BaggageCheckReportRequestDto): UUID {
        val iata = req.airportIata.trim().uppercase()
        require(iata.matches(Regex("[A-Z0-9]{3}"))) { "Invalid airport IATA" }
        val airline = req.operatingAirline.trim().uppercase()
        require(airline.matches(Regex("[A-Z0-9]{2,3}"))) { "Invalid operating airline code" }
        val date = LocalDate.parse(req.localDepartureDate)
        val id = UUID.randomUUID()
        val now = Timestamp.from(clock.instant())
        return jdbc.queryForObject(
            """
            INSERT INTO baggage_check_reports (
                id, user_id, airport_iata, operating_airline, local_departure_date, flight_segment_key,
                terminal, stage, bag_type, dimension_checked, weight_checked,
                fee_charged_amount, fee_charged_currency, gate_checked_free, client_mutation_id,
                moderation_status, version, retracted, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'APPROVED', 1, FALSE, ?, ?)
            ON CONFLICT (user_id, airport_iata, operating_airline, local_departure_date, flight_segment_key) DO UPDATE SET
                terminal = EXCLUDED.terminal,
                stage = EXCLUDED.stage,
                bag_type = EXCLUDED.bag_type,
                dimension_checked = EXCLUDED.dimension_checked,
                weight_checked = EXCLUDED.weight_checked,
                fee_charged_amount = EXCLUDED.fee_charged_amount,
                fee_charged_currency = EXCLUDED.fee_charged_currency,
                gate_checked_free = EXCLUDED.gate_checked_free,
                client_mutation_id = EXCLUDED.client_mutation_id,
                retracted = FALSE,
                version = baggage_check_reports.version + 1,
                updated_at = EXCLUDED.updated_at
            RETURNING id
            """.trimIndent(),
            UUID::class.java,
            id, userId, iata, airline, Date.valueOf(date), req.flightSegmentKey.take(160),
            req.terminal?.take(32), req.stage?.uppercase()?.take(24) ?: "UNKNOWN",
            req.bagType?.uppercase()?.take(32),
            normalizeTriState(req.dimensionChecked), normalizeTriState(req.weightChecked),
            req.feeChargedAmount?.let { BigDecimal(it) }, req.feeChargedCurrency?.uppercase()?.take(3),
            req.gateCheckedFree, req.clientMutationId?.take(120), now, now,
        )!!
    }

    @Transactional
    fun retractBaggageReport(userId: UUID, reportId: UUID) {
        val updated = jdbc.update(
            "UPDATE baggage_check_reports SET retracted = TRUE, version = version + 1, updated_at = ? WHERE id = ? AND user_id = ?",
            Timestamp.from(clock.instant()), reportId, userId,
        )
        if (updated == 0) throw NotFoundException("Baggage report not found")
    }

    fun getBaggageAggregates(iata: String, windowDays: Int = 90): List<BaggageCheckAggregateDto> {
        if (!flags.baggageStats) return emptyList()
        val safeWindow = windowDays.takeIf { it in setOf(30, 90, 180, 365) } ?: 90
        val cutoff = LocalDate.now(clock).minusDays(safeWindow.toLong())
        val rows = jdbc.query(
            """
            SELECT user_id, operating_airline, local_departure_date, flight_segment_key,
                   dimension_checked, weight_checked, updated_at
            FROM baggage_check_reports
            WHERE airport_iata = ? AND local_departure_date >= ?
              AND NOT retracted AND moderation_status = 'APPROVED'
              AND COALESCE(bag_type, '') NOT IN ('NO_HAND_LUGGAGE', 'DID_NOT_FLY')
              AND local_departure_date <= ?
            ORDER BY updated_at ASC
            """.trimIndent(),
            { rs, _ ->
                rs.getString("operating_airline") to RawBaggageReport(
                    userId = rs.getObject("user_id", UUID::class.java).toString(),
                    departureKey = "${rs.getDate("local_departure_date")}|${rs.getString("flight_segment_key")}",
                    localDate = rs.getDate("local_departure_date").toLocalDate().toString(),
                    dimension = runCatching { TriStateCheck.valueOf(rs.getString("dimension_checked")) }.getOrDefault(TriStateCheck.UNKNOWN),
                    weight = runCatching { TriStateCheck.valueOf(rs.getString("weight_checked")) }.getOrDefault(TriStateCheck.UNKNOWN),
                )
            },
            iata.uppercase(), Date.valueOf(cutoff), Date.valueOf(LocalDate.now(clock).plusDays(1)),
        )
        return rows.groupBy { it.first }
            .toSortedMap()
            .map { (airline, items) ->
                BaggageStatsCalculator.aggregate(iata.uppercase(), airline, safeWindow, items.map { it.second }, clock.instant().toString())
            }
    }

    // --- Community Wi-Fi Reports & Owner Pinning ---

    @Transactional
    fun submitWifiReport(userId: UUID, req: WifiSpeedReportRequestDto): UUID {
        val iata = req.airportIata.trim().uppercase()
        require(iata.matches(Regex("[A-Z0-9]{3}"))) { "Invalid airport IATA" }
        // Normalize the same identity for validation, persistence and the unique index.
        require(req.networkId in knownPublicWifiIds(iata)) { "Unknown airport Wi-Fi network" }
        val measurements = listOf(req.downloadMbps, req.uploadMbps, req.pingIdleMs, req.latencyDownMs, req.latencyUpMs, req.jitterMs)
        require(measurements.all { it == null || it.isFinite() && it in 0.0..99_999_999.99 }) { "Invalid Wi-Fi measurement" }
        require(req.packetLossPct?.let { it.isFinite() && it in 0.0..100.0 } != false) { "Invalid packet loss" }
        val provider = req.externalProvider?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val resultId = req.externalResultId?.trim()?.takeIf { it.isNotEmpty() }
        require((provider == null) == (resultId == null)) { "External provider and result ID must be supplied together" }
        val platform = if (provider == null) null else req.externalPlatform?.trim()?.lowercase()
            ?.takeIf { it.isNotEmpty() } ?: "a"
        require(provider == null || provider.length <= 32) { "External provider too long" }
        require(platform == null || platform.length <= 16) { "External platform too long" }
        require(resultId == null || resultId.length <= 64) { "External result ID too long" }
        val id = UUID.randomUUID()
        val now = Timestamp.from(clock.instant())
        val measured = req.measuredAt?.let {
            requireNotNull(runCatching { Instant.parse(it) }.getOrNull()) { "Invalid measurement time" }
        } ?: clock.instant()
        require(!measured.isAfter(clock.instant().plusSeconds(300))) { "Measurement time is in the future" }
        val isOwnerVerified = flags.isOwner(userId.toString())
        val inserted = jdbc.update(
            """
            INSERT INTO wifi_speed_reports (
                id, user_id, airport_iata, network_id, terminal, zone,
                download_mbps, upload_mbps, ping_idle_ms, latency_down_ms, latency_up_ms, jitter_ms, packet_loss_pct,
                is_vpn, is_cellular_excluded, external_provider, external_platform, external_result_id,
                manual_override, is_owner_verified, ads_type, login_notes, measured_at, client_mutation_id,
                moderation_status, version, retracted, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'APPROVED', 1, FALSE, ?, ?)
            ON CONFLICT (external_provider, external_platform, external_result_id)
                WHERE external_provider IS NOT NULL AND external_platform IS NOT NULL
                  AND external_result_id IS NOT NULL AND NOT retracted
            DO NOTHING
            """.trimIndent(),
            id, userId, iata, req.networkId.take(120), req.terminal?.take(32), req.zone?.take(32),
            req.downloadMbps?.let { BigDecimal.valueOf(it) }, req.uploadMbps?.let { BigDecimal.valueOf(it) },
            req.pingIdleMs?.let { BigDecimal.valueOf(it) }, req.latencyDownMs?.let { BigDecimal.valueOf(it) },
            req.latencyUpMs?.let { BigDecimal.valueOf(it) }, req.jitterMs?.let { BigDecimal.valueOf(it) },
            req.packetLossPct?.let { BigDecimal.valueOf(it) },
            req.isVpn, req.isCellularExcluded,
            provider, platform, resultId,
            req.manualOverride, isOwnerVerified, req.adsType?.take(32), req.loginNotes?.take(500),
            Timestamp.from(measured), req.clientMutationId?.take(120), now, now,
        )
        if (inserted == 0) throw ConflictException("This Speedtest result has already been submitted")
        return id
    }

    fun getWifiAggregates(iata: String, windowDays: Int = 90): List<WifiQualityAggregateDto> {
        if (!flags.wifiReports) return emptyList()
        val knownIds = knownPublicWifiIds(iata.trim().uppercase())
        if (knownIds.isEmpty()) return emptyList()
        val safeWindow = windowDays.takeIf { it in setOf(7, 30, 90) } ?: 90
        val cutoff = clock.instant().minus(safeWindow.toLong(), ChronoUnit.DAYS)
        data class Row(
            val id: UUID, val userId: UUID, val networkId: String, val dl: Double?, val ul: Double?,
            val ping: Double?, val lDown: Double?, val lUp: Double?, val jitter: Double?, val loss: Double?,
            val isOwner: Boolean, val measuredAt: Instant, val adsType: String?, val loginNotes: String?,
        )
        val rows = jdbc.query(
            """
            SELECT id, user_id, network_id, download_mbps, upload_mbps, ping_idle_ms,
                   latency_down_ms, latency_up_ms, jitter_ms, packet_loss_pct,
                   is_owner_verified, measured_at, ads_type, login_notes
            FROM wifi_speed_reports
            WHERE airport_iata = ? AND measured_at >= ?
              AND NOT retracted AND NOT is_vpn AND NOT is_cellular_excluded
              AND moderation_status = 'APPROVED'
            ORDER BY measured_at DESC, id
            """.trimIndent(),
            { rs, _ ->
                Row(
                    id = rs.getObject("id", UUID::class.java),
                    userId = rs.getObject("user_id", UUID::class.java),
                    networkId = rs.getString("network_id"),
                    dl = rs.getBigDecimal("download_mbps")?.toDouble(),
                    ul = rs.getBigDecimal("upload_mbps")?.toDouble(),
                    ping = rs.getBigDecimal("ping_idle_ms")?.toDouble(),
                    lDown = rs.getBigDecimal("latency_down_ms")?.toDouble(),
                    lUp = rs.getBigDecimal("latency_up_ms")?.toDouble(),
                    jitter = rs.getBigDecimal("jitter_ms")?.toDouble(),
                    loss = rs.getBigDecimal("packet_loss_pct")?.toDouble(),
                    isOwner = rs.getBoolean("is_owner_verified"),
                    measuredAt = rs.getTimestamp("measured_at").toInstant(),
                    adsType = rs.getString("ads_type"),
                    loginNotes = rs.getString("login_notes"),
                )
            },
            iata.trim().uppercase(), Timestamp.from(cutoff),
        )
        val now = clock.instant()
        // Legacy or malicious rows remain private even when at least five people submitted them.
        return rows.filter { it.networkId in knownIds }.groupBy { it.networkId }.toSortedMap().map { (netId, list) ->
            val ownerRow = list.firstOrNull { it.isOwner && flags.isOwner(it.userId.toString()) }
            val pinned = ownerRow?.let {
                val ageDays = ChronoUnit.DAYS.between(it.measuredAt, now)
                WifiOwnerPinnedDto(
                    reportId = it.id.toString(),
                    verifiedOn = it.measuredAt.toString(),
                    measurementExpired = ageDays > 30,
                    descriptionExpired = ageDays > 90,
                    downloadMbps = it.dl.takeIf { ageDays <= 30 },
                    uploadMbps = it.ul.takeIf { ageDays <= 30 },
                    pingIdleMs = it.ping.takeIf { ageDays <= 30 },
                    latencyDownMs = it.lDown.takeIf { ageDays <= 30 },
                    latencyUpMs = it.lUp.takeIf { ageDays <= 30 },
                    jitterMs = it.jitter.takeIf { ageDays <= 30 },
                    packetLossPct = it.loss.takeIf { ageDays <= 30 },
                    adsType = it.adsType.takeIf { ageDays <= 90 },
                    loginNotes = it.loginNotes.takeIf { ageDays <= 90 },
                )
            }
            // At most one (most recent eligible measurement) per traveller contributes to
            // the public metric. Repeated submissions by one traveller cannot dominate it.
            val contributors = list.distinctBy { it.userId }
            val uniquePersons = contributors.size
            val publishable = uniquePersons >= 5
            // A five-person network cohort can still contain only one measured value for a metric.
            fun eligibleMetric(values: List<Double>) = values.takeIf { it.size >= 5 }.orEmpty()
            WifiQualityAggregateDto(
                airportIata = iata.uppercase(),
                networkId = netId,
                windowDays = safeWindow,
                reportCount = list.size.takeIf { publishable },
                uniquePersons = uniquePersons.takeIf { publishable },
                publishable = publishable,
                medianDownloadMbps = if (publishable) median(eligibleMetric(contributors.mapNotNull { it.dl })) else null,
                meanDownloadMbps = if (publishable) mean(eligibleMetric(contributors.mapNotNull { it.dl })) else null,
                medianUploadMbps = if (publishable) median(eligibleMetric(contributors.mapNotNull { it.ul })) else null,
                meanUploadMbps = if (publishable) mean(eligibleMetric(contributors.mapNotNull { it.ul })) else null,
                medianPingIdleMs = if (publishable) median(eligibleMetric(contributors.mapNotNull { it.ping })) else null,
                medianLatencyDownMs = if (publishable) median(eligibleMetric(contributors.mapNotNull { it.lDown })) else null,
                medianLatencyUpMs = if (publishable) median(eligibleMetric(contributors.mapNotNull { it.lUp })) else null,
                medianJitterMs = if (publishable) median(eligibleMetric(contributors.mapNotNull { it.jitter })) else null,
                medianPacketLossPct = if (publishable) median(eligibleMetric(contributors.mapNotNull { it.loss })) else null,
                ownerPinnedReport = pinned,
                updatedAt = now.toString().takeIf { publishable },
            )
        }
    }

    // --- Owner Moderation Queue ---

    fun listModerationQueue(actorUserId: UUID, airportFilter: String? = null): List<BriefingModerationItemDto> {
        requireOwner(actorUserId)
        val bagItems = jdbc.query(
            """
            SELECT id, airport_iata, operating_airline, local_departure_date, moderation_status, version, created_at
            FROM baggage_check_reports
            WHERE (? IS NULL OR airport_iata = ?)
            ORDER BY created_at DESC LIMIT 100
            """.trimIndent(),
            { rs, _ ->
                BriefingModerationItemDto(
                    id = rs.getObject("id", UUID::class.java).toString(),
                    kind = "BAGGAGE_REPORT",
                    airportIata = rs.getString("airport_iata"),
                    subjectKey = "${rs.getString("operating_airline")}@${rs.getDate("local_departure_date")}",
                    status = rs.getString("moderation_status"),
                    version = rs.getInt("version"),
                    summary = "Baggage check report (${rs.getString("operating_airline")})",
                    createdAt = rs.getTimestamp("created_at").toInstant().toString(),
                )
            },
            airportFilter?.uppercase(), airportFilter?.uppercase(),
        )
        val wifiItems = jdbc.query(
            """
            SELECT id, airport_iata, network_id, moderation_status, version, created_at
            FROM wifi_speed_reports
            WHERE (? IS NULL OR airport_iata = ?)
            ORDER BY created_at DESC LIMIT 100
            """.trimIndent(),
            { rs, _ ->
                BriefingModerationItemDto(
                    id = rs.getObject("id", UUID::class.java).toString(),
                    kind = "WIFI_REPORT",
                    airportIata = rs.getString("airport_iata"),
                    subjectKey = rs.getString("network_id"),
                    status = rs.getString("moderation_status"),
                    version = rs.getInt("version"),
                    summary = "Wi-Fi speed report (${rs.getString("network_id")})",
                    createdAt = rs.getTimestamp("created_at").toInstant().toString(),
                )
            },
            airportFilter?.uppercase(), airportFilter?.uppercase(),
        )
        return (bagItems + wifiItems).sortedByDescending { it.createdAt }
    }

    @Transactional
    fun moderateItem(actorUserId: UUID, kind: String, itemId: UUID, req: BriefingModerationActionDto): BriefingModerationItemDto {
        requireOwner(actorUserId)
        val table = when (kind.uppercase()) {
            "BAGGAGE_REPORT" -> "baggage_check_reports"
            "WIFI_REPORT" -> "wifi_speed_reports"
            else -> throw IllegalArgumentException("Unknown moderation item kind: $kind")
        }
        val newStatus = when (req.action.uppercase()) {
            "APPROVE", "RESTORE" -> "APPROVED"
            "REJECT" -> "REJECTED"
            "DUPLICATE" -> "DUPLICATE"
            "RETRACT" -> "RETRACTED"
            else -> throw IllegalArgumentException("Unsupported moderation action: ${req.action}")
        }
        val current = jdbc.query(
            "SELECT moderation_status, version, airport_iata, created_at FROM $table WHERE id = ?",
            { rs, _ -> Triple(rs.getString("moderation_status"), rs.getInt("version"), rs.getString("airport_iata")) },
            itemId,
        ).firstOrNull() ?: throw NotFoundException("Moderation item not found")
        val (prevStatus, currentVersion, airportIata) = current
        if (currentVersion != req.expectedVersion) {
            throw ConflictException("Concurrent edit detected (expected version ${req.expectedVersion}, actual $currentVersion)")
        }
        val now = Timestamp.from(clock.instant())
        val updated = jdbc.update(
            "UPDATE $table SET moderation_status = ?, retracted = ?, version = version + 1, updated_at = ? WHERE id = ? AND version = ?",
            newStatus, newStatus == "RETRACTED", now, itemId, req.expectedVersion,
        )
        if (updated == 0) {
            throw ConflictException("Concurrent edit detected while moderating item $itemId")
        }
        jdbc.update(
            """
            INSERT INTO briefing_moderation_audit (id, item_kind, item_id, moderator_user_id, action, previous_status, new_status, note, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(), kind.uppercase(), itemId, actorUserId, req.action.uppercase(),
            prevStatus, newStatus, req.note?.take(500), now,
        )
        return BriefingModerationItemDto(
            id = itemId.toString(),
            kind = kind.uppercase(),
            airportIata = airportIata,
            subjectKey = itemId.toString(),
            status = newStatus,
            version = currentVersion + 1,
            summary = "Moderated: $newStatus",
            createdAt = now.toInstant().toString(),
            moderatorNote = req.note,
        )
    }

    private fun requireOwner(actorUserId: UUID) {
        if (!flags.isOwner(actorUserId.toString())) {
            throw BriefingForbiddenException("Owner role required")
        }
    }

    private fun normalizeTriState(value: String): String =
        when (value.trim().uppercase()) {
            "YES", "NO", "UNKNOWN" -> value.trim().uppercase()
            else -> "UNKNOWN"
        }

    private fun mean(values: List<Double>): Double? = if (values.isEmpty()) null else values.average()

    private fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2.0
    }
}

class BriefingForbiddenException(message: String) : RuntimeException(message)
