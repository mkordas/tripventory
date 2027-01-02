package io.tripventory.briefing

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.application.AirportCodeLineage
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.api.ArchiveAirportBriefingDto
import io.tripventory.shared.api.ArchiveBaggageReportDto
import io.tripventory.shared.api.ArchiveFlightAlertPreferencesDto
import io.tripventory.shared.api.ArchiveLoungeAccessDto
import io.tripventory.shared.api.ArchiveLoungeVisitDto
import io.tripventory.shared.api.ArchiveWifiReportDto
import io.tripventory.shared.api.BaggageCheckAggregateDto
import io.tripventory.shared.api.BaggageCheckReportRequestDto
import io.tripventory.shared.api.BriefingModerationActionDto
import io.tripventory.shared.api.BriefingModerationItemDto
import io.tripventory.shared.api.BriefingModerationEvidenceDto
import io.tripventory.shared.api.FlightTerminalAlertPrefDto
import io.tripventory.shared.api.UserLoungeAccessDto
import io.tripventory.shared.api.UserLoungeVisitDto
import io.tripventory.shared.api.WifiOwnerPinnedDto
import io.tripventory.shared.api.WifiQualityAggregateDto
import io.tripventory.shared.api.WifiSpeedReportRequestDto
import io.tripventory.shared.api.WifiReportReceiptDto
import io.tripventory.shared.domain.briefing.BaggageStatsCalculator
import io.tripventory.shared.domain.briefing.RawBaggageReport
import io.tripventory.shared.domain.briefing.TriStateCheck
import io.tripventory.shared.domain.briefing.linkedLoungeVisitId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.HexFormat
import java.sql.Date
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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
    private val airports: AirportCatalogService,
    private val lineage: AirportCodeLineage,
    private val timelineLock: UserTimelineLock,
) {
    // --- Private Lounge Access & Visits ---

    fun listLoungeAccess(userId: UUID, includeArchived: Boolean = false): List<UserLoungeAccessDto> =
        queryLoungeAccess(userId, includeArchived, ::loungeAccess)

    private fun <T> queryLoungeAccess(userId: UUID, includeArchived: Boolean, mapper: (java.sql.ResultSet) -> T): List<T> =
        jdbc.query(
            """
            SELECT id, program, alias, issuer, variant, country, valid_from, valid_to,
                   visits_limit, visits_used, reset_policy, guest_fee_amount, guest_fee_currency,
                   free_guests_count, children_policy, active, archived_at, version, created_at, updated_at,
                   replaces_archived_id, replaces_archived_version,
                   EXISTS (SELECT 1 FROM user_lounge_access successor WHERE successor.replaces_archived_id = ula.id AND successor.user_id=ula.user_id) AS replaced
            FROM user_lounge_access ula
            WHERE user_id = ? AND (? OR archived_at IS NULL)
            ORDER BY alias ASC, id ASC
            """.trimIndent(),
            { rs, _ -> mapper(rs) }, userId, includeArchived,
        )

    private fun loungeAccess(rs: java.sql.ResultSet): UserLoungeAccessDto =
        UserLoungeAccessDto(
            id = rs.getObject("id", UUID::class.java).toString(),
            program = rs.getString("program"), alias = rs.getString("alias"),
            issuer = rs.getString("issuer"), variant = rs.getString("variant"), country = rs.getString("country"),
            validFrom = rs.getDate("valid_from")?.toLocalDate()?.toString(),
            validTo = rs.getDate("valid_to")?.toLocalDate()?.toString(),
            visitsLimit = rs.getObject("visits_limit") as? Int, visitsUsed = rs.getInt("visits_used"),
            resetPolicy = rs.getString("reset_policy"), guestFeeAmount = rs.getBigDecimal("guest_fee_amount")?.toPlainString(),
            guestFeeCurrency = rs.getString("guest_fee_currency"), freeGuestsCount = rs.getObject("free_guests_count") as? Int,
            childrenPolicy = rs.getString("children_policy"), active = rs.getBoolean("active"),
            version = rs.getInt("version"), archived = rs.getTimestamp("archived_at") != null, replaced = rs.getBoolean("replaced"),
        )

    private fun readAccess(userId: UUID, id: UUID): UserLoungeAccessDto? =
        listLoungeAccess(userId, includeArchived = true).singleOrNull { it.id == id.toString() }

    private fun accessValues(dto: UserLoungeAccessDto): Array<Any?> {
        require(dto.alias.isNotBlank()) { "Card alias is required" }
        val program = dto.program.uppercase()
        require(program in setOf("LOUNGE_KEY", "PRIORITY_PASS", "DRAGON_PASS", "REVOLUT_ULTRA",
            "AIRLINE_STATUS", "CABIN_CLASS", "CUSTOM")) { "Unknown lounge access program" }
        require(dto.visitsUsed >= 0 && (dto.visitsLimit?.let { it >= -1 } ?: true)) { "Invalid visit count" }
        require(dto.freeGuestsCount?.let { it >= 0 } ?: true) { "Invalid guest count" }
        val from = dto.validFrom?.let(LocalDate::parse)
        val to = dto.validTo?.let(LocalDate::parse)
        require(from == null || to == null || !to.isBefore(from)) { "Invalid access dates" }
        val rawFee = dto.guestFeeAmount?.let(::BigDecimal)
        require(rawFee == null || (rawFee.signum() >= 0 && rawFee.stripTrailingZeros().scale() <= 2 && rawFee < BigDecimal("10000000000"))) { "Invalid guest fee" }
        val fee = rawFee?.setScale(2, RoundingMode.UNNECESSARY)
        return arrayOf(program, dto.alias.trim().take(120),
            dto.issuer?.take(120), dto.variant?.take(120), dto.country?.take(8),
            from?.let(Date::valueOf), to?.let(Date::valueOf), dto.visitsLimit, dto.visitsUsed,
            dto.resetPolicy?.take(40), fee, dto.guestFeeCurrency?.uppercase()?.take(3),
            dto.freeGuestsCount, dto.childrenPolicy?.take(240), dto.active)
    }

    // Field types and order are fixed by accessValues. Length framing distinguishes null, empty
    // and concatenated strings without storing any additional copy of the user's card metadata.
    internal fun createFingerprint(values: Array<Any?>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        values.forEach { value ->
            val bytes = value?.toString()?.toByteArray(Charsets.UTF_8)
            digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes?.size ?: -1).array())
            if (bytes != null) digest.update(bytes)
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    private fun currentNicknameExists(userId: UUID, program: String, alias: String, excludingId: UUID): Boolean =
        jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM user_lounge_access WHERE user_id=? AND id<>? AND archived_at IS NULL
                AND program=? AND lower(btrim(alias))=lower(btrim(?)))
            """.trimIndent(), Boolean::class.javaObjectType, userId, excludingId, program, alias) == true

    /** Same ID replays the original intent. A fresh ID must not duplicate it or resurrect an archived card by accident. */
    @Transactional
    fun createLoungeAccess(userId: UUID, dto: UserLoungeAccessDto): UserLoungeAccessDto {
        timelineLock.lock(userId)
        val id = dto.id?.let(UUID::fromString) ?: UUID.randomUUID()
        val values = accessValues(dto)
        val program = values[0] as String
        val alias = values[1] as String
        val fingerprint = createFingerprint(values)
        val predecessor = dto.replacesArchivedId?.let(UUID::fromString)
        val predecessorVersion = dto.replacesArchivedVersion
        require((predecessor == null) == (predecessorVersion == null)) { "Archived card and version are both required" }
        val replay = jdbc.query("""
            SELECT create_request_sha256, replaces_archived_id, replaces_archived_version
            FROM user_lounge_access WHERE id=? AND user_id=?
            """.trimIndent(), { rs, _ ->
                Triple(rs.getString(1), rs.getObject(2, UUID::class.java), rs.getObject(3) as? Int)
            }, id, userId).singleOrNull()
        if (replay != null) {
            if (replay != Triple(fingerprint, predecessor, predecessorVersion)) throw ConflictException("Access operation already used")
            return readAccess(userId, id) ?: throw NotFoundException("Lounge access not found for this account")
        }
        if (currentNicknameExists(userId, program, alias, id) || jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM user_lounge_access WHERE user_id=? AND archived_at IS NULL AND create_request_sha256=?)
            """.trimIndent(), Boolean::class.javaObjectType, userId, fingerprint) == true) {
            throw ConflictException("Lounge access already exists; choose a different nickname for a separate card")
        }
        if (predecessor == null) {
            if (jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM user_lounge_access WHERE user_id=? AND archived_at IS NOT NULL
                        AND (create_request_sha256=? OR (program=? AND lower(btrim(alias))=lower(btrim(?)))))
                """.trimIndent(), Boolean::class.javaObjectType, userId, fingerprint, program, alias) == true) {
                throw ConflictException("Choose the archived card explicitly to add it again")
            }
        } else {
            val eligible = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM user_lounge_access old WHERE old.id=? AND old.user_id=?
                  AND old.archived_at IS NOT NULL AND old.version=?
                  AND NOT EXISTS (SELECT 1 FROM user_lounge_access newer WHERE newer.replaces_archived_id=old.id))
                """.trimIndent(), Boolean::class.javaObjectType, predecessor, userId, predecessorVersion) == true
            if (!eligible) throw ConflictException("Archived lounge access changed; refresh before adding it again")
        }
        val now = Timestamp.from(clock.instant())
        val inserted = jdbc.update(
            """
            INSERT INTO user_lounge_access (
                id, user_id, program, alias, issuer, variant, country, valid_from, valid_to,
                visits_limit, visits_used, reset_policy, guest_fee_amount, guest_fee_currency,
                free_guests_count, children_policy, active, create_request_sha256, replaces_archived_id,
                replaces_archived_version, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT DO NOTHING
            """.trimIndent(), id, userId, *values, fingerprint, predecessor, predecessorVersion, now, now,
        )
        if (inserted != 1) throw NotFoundException("Lounge access not found for this account")
        return readAccess(userId, id) ?: throw NotFoundException("Lounge access not found for this account")
    }

    /** A stale metadata edit cannot overwrite a visit recorded on another device. */
    @Transactional
    fun updateLoungeAccess(userId: UUID, dto: UserLoungeAccessDto): UserLoungeAccessDto {
        timelineLock.lock(userId)
        val id = UUID.fromString(requireNotNull(dto.id))
        val version = requireNotNull(dto.version) { "Expected access version is required" }
        require(dto.replacesArchivedId == null && dto.replacesArchivedVersion == null) { "A replacement is a new card" }
        val values = accessValues(dto).filterIndexed { index, _ -> index != 8 }.toTypedArray()
        if (readAccess(userId, id) == null) throw NotFoundException("Lounge access not found for this account")
        if (currentNicknameExists(userId, values[0] as String, values[1] as String, id))
            throw ConflictException("Lounge access nickname already exists")
        val updated = jdbc.update(
            """
            UPDATE user_lounge_access SET program=?, alias=?, issuer=?, variant=?, country=?, valid_from=?, valid_to=?,
                visits_limit=?, reset_policy=?, guest_fee_amount=?, guest_fee_currency=?,
                free_guests_count=?, children_policy=?, active=?, updated_at=?, version=version+1
            WHERE id=? AND user_id=? AND version=? AND visits_used=? AND archived_at IS NULL
            """.trimIndent(), *values, Timestamp.from(clock.instant()), id, userId, version, dto.visitsUsed,
        )
        val actual = readAccess(userId, id) ?: throw NotFoundException("Lounge access not found for this account")
        if (updated != 1) throw ConflictException("Lounge access changed; review its current version")
        return actual
    }

    @Transactional
    fun upsertLoungeAccess(userId: UUID, dto: UserLoungeAccessDto): UserLoungeAccessDto =
        if (dto.id == null) createLoungeAccess(userId, dto) else updateLoungeAccess(userId, dto)

    @Transactional
    fun deleteLoungeAccess(userId: UUID, id: UUID) {
        timelineLock.lock(userId)
        // Removing the access card never destroys recorded travel history.
        val changed = jdbc.update(
            "UPDATE user_lounge_access SET active=FALSE, archived_at=?, updated_at=?, version=version+1 WHERE id=? AND user_id=? AND archived_at IS NULL",
            Timestamp.from(clock.instant()), Timestamp.from(clock.instant()), id, userId,
        )
        if (changed == 0 && readAccess(userId, id) == null) throw NotFoundException("Lounge access not found")
    }

    private fun loungeVisit(rs: java.sql.ResultSet): UserLoungeVisitDto =
        UserLoungeVisitDto(id = rs.getObject("id", UUID::class.java).toString(),
            accessId = rs.getObject("access_id", UUID::class.java).toString(), airportIata = rs.getString("airport_iata"),
            branchId = rs.getString("branch_id"), flightSegmentKey = rs.getString("flight_segment_key"),
            guestsCount = rs.getInt("guests_count"), visitedAt = rs.getTimestamp("visited_at").toInstant().toString(),
            undone = rs.getTimestamp("undone_at") != null, airportId = rs.getObject("airport_id", UUID::class.java).toString())

    fun listLoungeVisits(userId: UUID, includeUndone: Boolean = false): List<UserLoungeVisitDto> =
        queryLoungeVisits(userId, includeUndone, ::loungeVisit)

    private fun <T> queryLoungeVisits(userId: UUID, includeUndone: Boolean, mapper: (java.sql.ResultSet) -> T): List<T> =
        jdbc.query(
            """
            SELECT id, access_id, airport_iata, airport_id, branch_id, flight_segment_key, guests_count, visited_at, undone_at, created_at
            FROM user_lounge_visits WHERE user_id=? AND (? OR undone_at IS NULL)
            ORDER BY visited_at DESC, id
            """.trimIndent(), { rs, _ -> mapper(rs) }, userId, includeUndone,
        )

    private fun readLoungeVisit(userId: UUID, visitId: UUID): UserLoungeVisitDto? =
        jdbc.query(
            """
            SELECT id, access_id, airport_iata, airport_id, branch_id, flight_segment_key, guests_count, visited_at, undone_at
            FROM user_lounge_visits WHERE user_id=? AND id=?
            """.trimIndent(), { rs, _ -> loungeVisit(rs) }, userId, visitId,
        ).singleOrNull()

    @Transactional
    fun recordLoungeVisit(userId: UUID, dto: UserLoungeVisitDto): UserLoungeVisitDto {
        timelineLock.lock(userId)
        val visitId = UUID.fromString(requireNotNull(dto.id) { "Visit operation ID is required" })
        val accessUuid = UUID.fromString(dto.accessId)
        // Parent first on record and undo. The same receipt cannot increment twice, even after archival.
        val active = jdbc.query("SELECT active AND archived_at IS NULL FROM user_lounge_access WHERE id=? AND user_id=? FOR UPDATE",
            { rs, _ -> rs.getBoolean(1) }, accessUuid, userId).singleOrNull()
            ?: throw NotFoundException("Lounge access not found")
        val visited = Instant.parse(dto.visitedAt).truncatedTo(ChronoUnit.MICROS)
        val iata = dto.airportIata.trim().uppercase()
        require(dto.guestsCount >= 0 && dto.branchId.isNotBlank()) { "Invalid lounge visit" }
        val normalized = dto.copy(id = visitId.toString(), accessId = accessUuid.toString(), airportIata = iata,
            branchId = dto.branchId.take(120), flightSegmentKey = dto.flightSegmentKey?.take(160), visitedAt = visited.toString(), undone = false, airportId = null)
        val prior = readLoungeVisit(userId, visitId)
        if (prior != null) {
            if (prior.copy(undone = false, airportId = null) != normalized) throw ConflictException("Visit operation already used")
            return prior
        }
        if (!active) throw ConflictException("Lounge access is inactive")
        require(!visited.isAfter(clock.instant().plusSeconds(300))) { "Visit time is in the future" }
        val currentAirport = requireNotNull(activeAirport(iata)) { "Unknown or ambiguous active airport" }
        val airport = requireReportAirport(iata, localReportDate(currentAirport, visited))
        require(airport.geoEntityId == currentAirport.geoEntityId) { "Airport identity changed" }
        normalized.flightSegmentKey?.let { segment ->
            val flightId = UUID.fromString(segment)
            require(segment == flightId.toString() && normalized.id == linkedLoungeVisitId(accessUuid.toString(), segment, normalized.branchId)) {
                "Invalid linked lounge visit operation"
            }
            val departure = jdbc.query("""
                SELECT f.scheduled_departure_at FROM flight_activity f
                JOIN activity a ON a.id=f.activity_id AND a.user_id=f.user_id
                WHERE f.activity_id=? AND f.user_id=? AND f.origin_airport_id=? AND a.deleted_at IS NULL
                  AND a.status='PLANNED' AND f.flight_status='PLANNED' AND f.time_precision='EXACT_INSTANT'
                  AND f.scheduled_departure_at IS NOT NULL AND f.actual_departure_at IS NULL AND f.actual_arrival_at IS NULL
                """.trimIndent(), { rs, _ -> rs.getTimestamp(1).toInstant() }, flightId, userId, airport.geoEntityId).singleOrNull()
                ?: throw NotFoundException("Flight not found for this lounge visit")
            val now = clock.instant()
            val windowStart = departure.minusSeconds(86_400)
            val windowEnd = departure.plusSeconds(7_200)
            require(!now.isBefore(windowStart) && !now.isAfter(windowEnd) &&
                !visited.isBefore(windowStart) && !visited.isAfter(windowEnd)) {
                "The linked visit must be near this flight's departure"
            }
            val verifiedBranch = catalogue.briefingFor(iata, airport.geoEntityId)?.currentVerifiedDetails(LocalDate.now(clock))
                ?.loungeProfiles?.any { it.branchId == normalized.branchId && it.airportId == airport.geoEntityId.toString() } == true
            require(verifiedBranch) { "No currently verified matching lounge branch" }
        }
        val inserted = jdbc.update(
            """
            INSERT INTO user_lounge_visits (id, user_id, access_id, airport_iata, airport_id, branch_id, flight_segment_key, guests_count, visited_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING
            """.trimIndent(), visitId, userId, accessUuid, iata, airport.geoEntityId,
            normalized.branchId, normalized.flightSegmentKey, normalized.guestsCount, Timestamp.from(visited),
        )
        if (inserted != 1) throw ConflictException("Visit operation already used")
        jdbc.update("UPDATE user_lounge_access SET visits_used=visits_used+1, version=version+1, updated_at=? WHERE id=? AND user_id=?",
            Timestamp.from(clock.instant()), accessUuid, userId)
        return normalized.copy(airportId = airport.geoEntityId.toString())
    }

    @Transactional
    fun undoLoungeVisit(userId: UUID, visitId: UUID) {
        timelineLock.lock(userId)
        val accessId = jdbc.query("SELECT access_id FROM user_lounge_visits WHERE id=? AND user_id=?",
            { rs, _ -> rs.getObject("access_id", UUID::class.java) }, visitId, userId).singleOrNull()
            ?: throw NotFoundException("Lounge visit not found")
        jdbc.queryForObject("SELECT id FROM user_lounge_access WHERE id=? AND user_id=? FOR UPDATE",
            UUID::class.java, accessId, userId) ?: throw NotFoundException("Lounge access not found")
        val changed = jdbc.update("UPDATE user_lounge_visits SET undone_at=? WHERE id=? AND user_id=? AND undone_at IS NULL",
            Timestamp.from(clock.instant()), visitId, userId)
        if (changed == 1) jdbc.update(
            "UPDATE user_lounge_access SET visits_used=GREATEST(0, visits_used-1), version=version+1, updated_at=? WHERE id=? AND user_id=?",
            Timestamp.from(clock.instant()), accessId, userId)
    }

    /** A consistent owner-only briefing export, including archived/undone/retracted history and private submitted notes. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun exportPersonalBriefing(userId: UUID): ArchiveAirportBriefingDto? {
        val accesses = queryLoungeAccess(userId, true) { rs ->
            ArchiveLoungeAccessDto(loungeAccess(rs), rs.instantText("created_at")!!, rs.instantText("updated_at")!!,
                rs.instantText("archived_at"), rs.getObject("replaces_archived_id", UUID::class.java)?.toString(),
                rs.getObject("replaces_archived_version") as? Int)
        }
        val visits = queryLoungeVisits(userId, true) { rs ->
            ArchiveLoungeVisitDto(loungeVisit(rs), rs.instantText("created_at")!!, rs.instantText("undone_at"))
        }
        val alerts = jdbc.query("""
            SELECT enabled, lead_minutes_before_departure, gate_reminder_buffer_minutes, updated_at
            FROM flight_terminal_alert_prefs WHERE user_id=?
            """.trimIndent(), { rs, _ ->
                ArchiveFlightAlertPreferencesDto(FlightTerminalAlertPrefDto(rs.getBoolean("enabled"),
                    rs.getInt("lead_minutes_before_departure"), rs.getInt("gate_reminder_buffer_minutes")),
                    rs.instantText("updated_at")!!)
            }, userId).singleOrNull()
        val baggage = jdbc.query("""
            SELECT id, airport_id, airport_iata, operating_airline, local_departure_date, flight_segment_key,
                terminal, stage, bag_type, dimension_checked, weight_checked, fee_charged_amount, fee_charged_currency,
                gate_checked_free, moderation_status, version, retracted, created_at, updated_at, linked_flight_id, linked_flight_version, withdrawn_by_user
            FROM baggage_check_reports WHERE user_id=? ORDER BY created_at, id
            """.trimIndent(), { rs, _ ->
                ArchiveBaggageReportDto(rs.getObject("id", UUID::class.java).toString(),
                    rs.getObject("airport_id", UUID::class.java).toString(),
                    BaggageCheckReportRequestDto(rs.getString("airport_iata"), rs.getString("operating_airline"),
                        rs.getDate("local_departure_date").toLocalDate().toString(), rs.getString("flight_segment_key"),
                        terminal=rs.getString("terminal"), stage=rs.getString("stage"), bagType=rs.getString("bag_type"),
                        dimensionChecked=rs.getString("dimension_checked"), weightChecked=rs.getString("weight_checked"),
                        feeChargedAmount=rs.getBigDecimal("fee_charged_amount")?.toPlainString(),
                        feeChargedCurrency=rs.getString("fee_charged_currency"), gateCheckedFree=rs.getObject("gate_checked_free") as? Boolean),
                    rs.getString("moderation_status"), rs.getInt("version"), rs.getBoolean("retracted"),
                    rs.instantText("created_at")!!, rs.instantText("updated_at")!!,
                    rs.getObject("linked_flight_id",UUID::class.java)?.toString(),rs.getObject("linked_flight_version") as? Long,rs.getBoolean("withdrawn_by_user"))
            }, userId)
        val wifi = jdbc.query("""
            SELECT id, airport_id, airport_iata, network_id, terminal, zone,
                download_mbps, upload_mbps, ping_idle_ms, latency_down_ms, latency_up_ms, jitter_ms, packet_loss_pct,
                is_vpn, is_cellular_excluded, external_provider, external_platform, external_result_id, manual_override,
                is_owner_verified, ads_type, login_notes, measured_at, moderation_status, version, retracted, created_at, updated_at, withdrawn_by_user
            FROM wifi_speed_reports WHERE user_id=? ORDER BY created_at, id
            """.trimIndent(), { rs, _ ->
                ArchiveWifiReportDto(rs.getObject("id", UUID::class.java).toString(),
                    rs.getObject("airport_id", UUID::class.java).toString(),
                    WifiSpeedReportRequestDto(rs.getString("airport_iata"), rs.getString("network_id"),
                        terminal=rs.getString("terminal"), zone=rs.getString("zone"),
                        downloadMbps=rs.getBigDecimal("download_mbps")?.toDouble(), uploadMbps=rs.getBigDecimal("upload_mbps")?.toDouble(),
                        pingIdleMs=rs.getBigDecimal("ping_idle_ms")?.toDouble(), latencyDownMs=rs.getBigDecimal("latency_down_ms")?.toDouble(),
                        latencyUpMs=rs.getBigDecimal("latency_up_ms")?.toDouble(), jitterMs=rs.getBigDecimal("jitter_ms")?.toDouble(),
                        packetLossPct=rs.getBigDecimal("packet_loss_pct")?.toDouble(), isVpn=rs.getBoolean("is_vpn"),
                        isCellularExcluded=rs.getBoolean("is_cellular_excluded"), externalProvider=rs.getString("external_provider"),
                        externalPlatform=rs.getString("external_platform"), externalResultId=rs.getString("external_result_id"),
                        manualOverride=rs.getBoolean("manual_override"), measuredAt=rs.instantText("measured_at"),
                        adsType=rs.getString("ads_type"), loginNotes=rs.getString("login_notes")),
                    rs.getBoolean("is_owner_verified"), rs.getString("moderation_status"), rs.getInt("version"),
                    rs.getBoolean("retracted"), rs.instantText("created_at")!!, rs.instantText("updated_at")!!,rs.getBoolean("withdrawn_by_user"))
            }, userId)
        return ArchiveAirportBriefingDto(accesses, visits, alerts, baggage, wifi).takeIf {
            accesses.isNotEmpty() || visits.isNotEmpty() || alerts != null || baggage.isNotEmpty() || wifi.isNotEmpty()
        }
    }

    private fun java.sql.ResultSet.instantText(column: String): String? = getTimestamp(column)?.toInstant()?.toString()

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

    /** Public cohorts and write admission use the same active physical identity, never an IATA-only grouping key. */
    private fun activeAirport(code: String): Airport? {
        val iata = code.trim().uppercase()
        if (!iata.matches(Regex("[A-Z0-9]{3}"))) return null
        val airport = try { airports.requireByIataCode(iata) } catch (_: NotFoundException) { return null }
        if (airport.lifecycleStatus != "ACTIVE" || airport.iataCode != iata) return null
        val holdings = lineage.holdings(iata)
        if (holdings.isEmpty()) return airport
        val today = localReportDate(airport, clock.instant()) ?: return null
        return airport.takeIf { sameHolderOn(holdings, airport.geoEntityId, today) }
    }

    private fun localReportDate(airport: Airport, instant: Instant): LocalDate? =
        airport.timeZoneId?.let { runCatching { instant.atZone(ZoneId.of(it)).toLocalDate() }.getOrNull() }

    private fun sameHolderOn(holdings: List<io.tripventory.geography.application.IataHolding>, airportId: UUID, date: LocalDate): Boolean =
        holdings.filter { it.covers(date) }.map { it.airportId }.distinct().singleOrNull() == airportId

    internal fun requireReportAirport(iata: String, date: LocalDate?): Airport {
        val airport = requireNotNull(activeAirport(iata)) { "Unknown or ambiguous active airport" }
        val holdings = lineage.holdings(iata)
        require(holdings.isEmpty() || (date != null && sameHolderOn(holdings, airport.geoEntityId, date))) {
            "Airport identity on the reported date cannot be verified"
        }
        return airport
    }

    /** Only current, evidence-backed network IDs for the live physical airport are accepted or published. */
    private fun knownPublicWifiIds(airport: Airport): Set<String> {
        val iata = airport.iataCode ?: return emptySet()
        val briefing = catalogue.briefingFor(iata, airport.geoEntityId)?.currentVerifiedDetails(LocalDate.now(clock))
            ?: return emptySet()
        if (!briefing.iata.equals(iata, ignoreCase = true)) return emptySet()
        return briefing.wifiNetworks.filter { it.networkId.isNotBlank() }.map { it.networkId }.toSet()
    }

    // --- Community Baggage Check Reports & Public Aggregates ---

    @Transactional
    fun upsertBaggageReport(userId: UUID, req: BaggageCheckReportRequestDto): UUID {
        val iata = req.airportIata.trim().uppercase()
        require(iata.matches(Regex("[A-Z0-9]{3}"))) { "Invalid airport IATA" }
        val airline = req.operatingAirline.trim().uppercase()
        require(airline.matches(Regex("[A-Z0-9]{2,3}"))) { "Invalid operating airline code" }
        val date = LocalDate.parse(req.localDepartureDate)
        val airport = requireReportAirport(iata, date)
        val id = UUID.randomUUID()
        val now = Timestamp.from(clock.instant())
        return jdbc.queryForObject(
            """
            INSERT INTO baggage_check_reports (
                id, user_id, airport_iata, airport_id, operating_airline, local_departure_date, flight_segment_key,
                terminal, stage, bag_type, dimension_checked, weight_checked,
                fee_charged_amount, fee_charged_currency, gate_checked_free, client_mutation_id,
                moderation_status, version, retracted, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'APPROVED', 1, FALSE, ?, ?)
            ON CONFLICT (user_id, airport_id, operating_airline, local_departure_date, flight_segment_key) DO UPDATE SET
                terminal = EXCLUDED.terminal,
                stage = EXCLUDED.stage,
                bag_type = EXCLUDED.bag_type,
                dimension_checked = EXCLUDED.dimension_checked,
                weight_checked = EXCLUDED.weight_checked,
                fee_charged_amount = EXCLUDED.fee_charged_amount,
                fee_charged_currency = EXCLUDED.fee_charged_currency,
                gate_checked_free = EXCLUDED.gate_checked_free,
                client_mutation_id = EXCLUDED.client_mutation_id,
                retracted = baggage_check_reports.withdrawn_by_user,
                version = baggage_check_reports.version + 1,
                updated_at = EXCLUDED.updated_at
            RETURNING id
            """.trimIndent(),
            UUID::class.java,
            id, userId, iata, airport.geoEntityId, airline, Date.valueOf(date), req.flightSegmentKey.take(160),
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
            "UPDATE baggage_check_reports SET retracted = TRUE, withdrawn_by_user = TRUE, version = version + 1, updated_at = ? WHERE id = ? AND user_id = ?",
            Timestamp.from(clock.instant()), reportId, userId,
        )
        if (updated == 0) throw NotFoundException("Baggage report not found")
    }

    fun getBaggageAggregates(iata: String, windowDays: Int = 90, expectedAirportId: UUID? = null): List<BaggageCheckAggregateDto> {
        if (!flags.baggageStats) return emptyList()
        val airport = activeAirport(iata)?.takeIf { expectedAirportId == null || it.geoEntityId == expectedAirportId } ?: return emptyList()
        val safeWindow = windowDays.takeIf { it in setOf(30, 90, 180, 365) } ?: 90
        val cutoff = LocalDate.now(clock).minusDays(safeWindow.toLong())
        val rows = jdbc.query(
            """
            SELECT user_id, operating_airline, local_departure_date, flight_segment_key,
                   dimension_checked, weight_checked, updated_at
            FROM baggage_check_reports
            WHERE airport_id = ? AND local_departure_date >= ?
              AND NOT retracted AND moderation_status = 'APPROVED'
              AND COALESCE(bag_type, '') NOT IN ('NO_HAND_LUGGAGE', 'DID_NOT_FLY')
              AND local_departure_date <= ?
              AND (linked_flight_id IS NULL OR EXISTS (
                  SELECT 1 FROM flight_activity f JOIN activity a ON a.id=f.activity_id AND a.user_id=f.user_id
                  WHERE f.activity_id=baggage_check_reports.linked_flight_id AND f.user_id=baggage_check_reports.user_id
                    AND a.deleted_at IS NULL AND a.status='COMPLETED' AND f.flight_status IN ('COMPLETED','DIVERTED')
                    AND f.origin_airport_id=baggage_check_reports.airport_id AND a.row_version=baggage_check_reports.linked_flight_version
              ))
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
            airport.geoEntityId, Date.valueOf(cutoff), Date.valueOf(LocalDate.now(clock).plusDays(1)),
        )
        return rows.groupBy { it.first }
            .toSortedMap()
            .map { (airline, items) ->
                BaggageStatsCalculator.aggregate(requireNotNull(airport.iataCode), airline, safeWindow, items.map { it.second }, clock.instant().toString())
            }
    }

    // --- Community Wi-Fi Reports & Owner Pinning ---

    @Transactional
    fun submitWifiReport(userId: UUID, req: WifiSpeedReportRequestDto): UUID {
        val iata = req.airportIata.trim().uppercase()
        require(iata.matches(Regex("[A-Z0-9]{3}"))) { "Invalid airport IATA" }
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
        val mutation = req.clientMutationId?.let { raw ->
            require(runCatching { UUID.fromString(raw).toString() == raw }.getOrDefault(false)) { "Invalid mutation id" }
            raw
        }
        val expectedAirport = req.expectedAirportId?.let { raw ->
            requireNotNull(runCatching { UUID.fromString(raw).takeIf { it.toString() == raw } }.getOrNull()) { "Invalid physical airport id" }
        }
        if (mutation != null) {
            require(req.measuredAt != null && expectedAirport != null) { "A timestamp and physical airport are required" }
            require(measurements.any { it != null }) { "At least one measurement is required" }
            require(req.manualOverride && (provider == null || (provider == "speedtest" && platform == "a" && resultId?.matches(Regex("[0-9]{1,64}")) == true))) { "Only manual measurements and supported Speedtest result IDs are accepted" }
            timelineLock.lock(userId)
        }
        val id = UUID.randomUUID()
        val now = Timestamp.from(clock.instant())
        val measured = (req.measuredAt?.let {
            requireNotNull(runCatching { Instant.parse(it) }.getOrNull()) { "Invalid measurement time" }
        } ?: clock.instant()).truncatedTo(ChronoUnit.MICROS)
        fun rounded(value: Double?) = value?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }
        val values = listOf(req.downloadMbps, req.uploadMbps, req.pingIdleMs, req.latencyDownMs, req.latencyUpMs, req.jitterMs, req.packetLossPct).map(::rounded)
        val fingerprint = mutation?.let { createFingerprint(arrayOf(iata, expectedAirport, req.networkId,
            req.terminal?.take(32), req.zone?.take(32), *values.toTypedArray(), req.isVpn, req.isCellularExcluded,
            provider, platform, resultId, req.manualOverride, req.adsType?.take(32), req.loginNotes?.take(500), measured)) }
        if (mutation != null) {
            val replay = jdbc.query("SELECT id, mutation_request_sha256 FROM wifi_speed_reports WHERE user_id=? AND client_mutation_id=?",
                { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getString(2) },userId,mutation).singleOrNull()
            if (replay != null) {
                if (replay.second != fingerprint) throw ConflictException("Wi-Fi report operation already used")
                return replay.first
            }
        }
        require(flags.wifiReports) { "Wi-Fi reports are disabled" }
        require(!measured.isAfter(clock.instant().plusSeconds(300))) { "Measurement time is in the future" }
        val currentAirport = requireNotNull(activeAirport(iata)) { "Unknown or ambiguous active airport" }
        require(expectedAirport == null || currentAirport.geoEntityId == expectedAirport) { "Airport identity changed" }
        val airport = requireReportAirport(iata, localReportDate(currentAirport, measured))
        require(airport.geoEntityId == currentAirport.geoEntityId && req.networkId in knownPublicWifiIds(airport)) { "Unknown airport Wi-Fi network" }
        val isOwnerVerified = flags.isOwner(userId.toString())
        val inserted = jdbc.update(
            """
            INSERT INTO wifi_speed_reports (
                id, user_id, airport_iata, airport_id, network_id, terminal, zone,
                download_mbps, upload_mbps, ping_idle_ms, latency_down_ms, latency_up_ms, jitter_ms, packet_loss_pct,
                is_vpn, is_cellular_excluded, external_provider, external_platform, external_result_id,
                manual_override, is_owner_verified, ads_type, login_notes, measured_at, client_mutation_id, mutation_request_sha256,
                moderation_status, version, retracted, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'APPROVED', 1, FALSE, ?, ?)
            ON CONFLICT (external_provider, external_platform, external_result_id)
                WHERE external_provider IS NOT NULL AND external_platform IS NOT NULL
                  AND external_result_id IS NOT NULL AND NOT retracted
            DO NOTHING
            """.trimIndent(),
            id, userId, iata, airport.geoEntityId, req.networkId.take(120), req.terminal?.take(32), req.zone?.take(32),
            values[0], values[1], values[2], values[3], values[4], values[5], values[6],
            req.isVpn, req.isCellularExcluded,
            provider, platform, resultId,
            req.manualOverride, isOwnerVerified, req.adsType?.take(32), req.loginNotes?.take(500),
            Timestamp.from(measured), mutation, fingerprint, now, now,
        )
        if (inserted == 0) throw ConflictException("This Speedtest result has already been submitted")
        return id
    }

    private fun wifiReceipt(rs: java.sql.ResultSet): WifiReportReceiptDto = WifiReportReceiptDto(
        rs.getObject("id",UUID::class.java).toString(),rs.getObject("airport_id",UUID::class.java).toString(),
        rs.getString("network_id"),rs.getBoolean("retracted"),rs.getTimestamp("measured_at").toInstant().toString(),
        rs.getBigDecimal("download_mbps")?.toDouble(),rs.getBigDecimal("upload_mbps")?.toDouble(),
        rs.getBoolean("withdrawn_by_user"),rs.getString("moderation_status"),
    )

    fun wifiReportReceipt(userId: UUID, reportId: UUID): WifiReportReceiptDto = jdbc.query(
        "SELECT id,airport_id,network_id,retracted,measured_at,download_mbps,upload_mbps,withdrawn_by_user,moderation_status FROM wifi_speed_reports WHERE id=? AND user_id=?",
        { rs, _ -> wifiReceipt(rs) },reportId,userId).singleOrNull() ?: throw NotFoundException("Wi-Fi report not found")

    /** The user's own bounded history, never raw login notes, other users or resolved external results. */
    fun wifiReportReceipts(userId: UUID, airportId: UUID, networkId: String, beforeId: UUID?): List<WifiReportReceiptDto> {
        require(networkId.isNotBlank() && networkId.length <= 120) { "Invalid Wi-Fi network id" }
        val cursor = beforeId?.let { id -> jdbc.query("SELECT measured_at,id FROM wifi_speed_reports WHERE id=? AND user_id=? AND airport_id=? AND network_id=?",
            { rs, _ -> rs.getTimestamp(1) to rs.getObject(2,UUID::class.java) },id,userId,airportId,networkId).singleOrNull() ?: throw NotFoundException("Wi-Fi receipt cursor not found") }
        val predicate = if (cursor == null) "" else " AND (measured_at,id) < (?,?)"
        val args: Array<Any> = if (cursor == null) {
            arrayOf<Any>(userId, airportId, networkId)
        } else {
            arrayOf<Any>(userId, airportId, networkId, cursor.first, cursor.second)
        }
        return jdbc.query("SELECT id,airport_id,network_id,retracted,measured_at,download_mbps,upload_mbps,withdrawn_by_user,moderation_status FROM wifi_speed_reports WHERE user_id=? AND airport_id=? AND network_id=?$predicate ORDER BY measured_at DESC,id DESC LIMIT 50",
            { rs, _ -> wifiReceipt(rs) },*args)
    }

    @Transactional
    fun retractWifiReport(userId: UUID, reportId: UUID) {
        timelineLock.lock(userId)
        val updated = jdbc.update("UPDATE wifi_speed_reports SET retracted=TRUE,withdrawn_by_user=TRUE,version=version+1,updated_at=? WHERE id=? AND user_id=? AND NOT withdrawn_by_user",
            Timestamp.from(clock.instant()),reportId,userId)
        if (updated==0) wifiReportReceipt(userId,reportId)
    }

    fun getWifiAggregates(iata: String, windowDays: Int = 90, expectedAirportId: UUID? = null): List<WifiQualityAggregateDto> {
        if (!flags.wifiReports) return emptyList()
        val airport = activeAirport(iata)?.takeIf { expectedAirportId == null || it.geoEntityId == expectedAirportId } ?: return emptyList()
        val knownIds = knownPublicWifiIds(airport)
        if (knownIds.isEmpty()) return emptyList()
        val safeWindow = windowDays.takeIf { it in setOf(7, 30, 90) } ?: 90
        val cutoff = clock.instant().minus(safeWindow.toLong(), ChronoUnit.DAYS)
        data class Row(
            val userId: UUID, val networkId: String, val dl: Double?, val ul: Double?,
            val ping: Double?, val lDown: Double?, val lUp: Double?, val jitter: Double?, val loss: Double?,
            val isOwner: Boolean, val measuredAt: Instant, val adsType: String?,
        )
        val rows = jdbc.query(
            """
            SELECT user_id, network_id, download_mbps, upload_mbps, ping_idle_ms,
                   latency_down_ms, latency_up_ms, jitter_ms, packet_loss_pct,
                   is_owner_verified, measured_at, ads_type
            FROM wifi_speed_reports
            WHERE airport_id = ? AND measured_at >= ?
              AND NOT retracted AND NOT is_vpn AND NOT is_cellular_excluded
              AND moderation_status = 'APPROVED'
            ORDER BY measured_at DESC, id
            """.trimIndent(),
            { rs, _ ->
                Row(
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
                )
            },
            airport.geoEntityId, Timestamp.from(cutoff),
        )
        val now = clock.instant()
        // Legacy or malicious rows remain private even when at least five people submitted them.
        return rows.filter { it.networkId in knownIds }.groupBy { it.networkId }.toSortedMap().map { (netId, list) ->
            val ownerRow = list.firstOrNull { it.isOwner && flags.isOwner(it.userId.toString()) }
            val pinned = ownerRow?.let {
                val ageDays = ChronoUnit.DAYS.between(it.measuredAt, now)
                WifiOwnerPinnedDto(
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
                    adsType = it.adsType?.takeIf { ageDays <= 90 && it in setOf("NONE", "BANNER", "MANDATORY_VIDEO", "RECURRING", "UNKNOWN") },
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
                airportIata = requireNotNull(airport.iataCode),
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
        val filter = airportFilter?.trim()?.uppercase()?.also { require(it.matches(Regex("[A-Z0-9]{3}"))) }
        val bagItems = jdbc.query(
            """
            SELECT id, airport_iata, operating_airline, local_departure_date, moderation_status, version, created_at, withdrawn_by_user,
                bag_type, stage, dimension_checked, weight_checked
            FROM baggage_check_reports
            WHERE (CAST(? AS VARCHAR) IS NULL OR airport_iata = ?)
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
                    withdrawnByUser = rs.getBoolean("withdrawn_by_user"),
                    evidence=BriefingModerationEvidenceDto(bagType=rs.getString("bag_type"),stage=rs.getString("stage"),
                        dimensionChecked=rs.getString("dimension_checked"),weightChecked=rs.getString("weight_checked")),
                )
            },
            filter, filter,
        )
        val wifiItems = jdbc.query(
            """
            SELECT id, airport_iata, network_id, moderation_status, version, created_at, withdrawn_by_user,
                download_mbps, upload_mbps, ping_idle_ms, (external_result_id IS NOT NULL) AS has_external_result, manual_override
            FROM wifi_speed_reports
            WHERE (CAST(? AS VARCHAR) IS NULL OR airport_iata = ?)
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
                    withdrawnByUser = rs.getBoolean("withdrawn_by_user"),
                    evidence=BriefingModerationEvidenceDto(downloadMbps=rs.getBigDecimal("download_mbps")?.toDouble(),
                        uploadMbps=rs.getBigDecimal("upload_mbps")?.toDouble(),pingIdleMs=rs.getBigDecimal("ping_idle_ms")?.toDouble(),
                        hasExternalResult=rs.getBoolean("has_external_result"),manualMeasurement=rs.getBoolean("manual_override")),
                )
            },
            filter, filter,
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
            "SELECT moderation_status, version, airport_iata, withdrawn_by_user FROM $table WHERE id = ?",
            { rs, _ -> Triple(rs.getString("moderation_status"), rs.getInt("version"), rs.getString("airport_iata")) to rs.getBoolean("withdrawn_by_user") },
            itemId,
        ).firstOrNull() ?: throw NotFoundException("Moderation item not found")
        val (prevStatus,currentVersion,airportIata) = current.first
        if (current.second) throw ConflictException("Traveller has withdrawn this contribution")
        if (currentVersion != req.expectedVersion) {
            throw ConflictException("Concurrent edit detected (expected version ${req.expectedVersion}, actual $currentVersion)")
        }
        if (table=="wifi_speed_reports" && newStatus!="RETRACTED") {
            val duplicate=jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM wifi_speed_reports original JOIN wifi_speed_reports other
                    ON other.external_provider=original.external_provider AND other.external_platform=original.external_platform
                      AND other.external_result_id=original.external_result_id AND other.id<>original.id AND NOT other.retracted
                    WHERE original.id=?)
                """.trimIndent(),Boolean::class.javaObjectType,itemId)==true
            if(duplicate) throw ConflictException("The report result is already active")
        }
        val now = Timestamp.from(clock.instant())
        val updated = try {
            jdbc.update("UPDATE $table SET moderation_status = ?, retracted = ?, version = version + 1, updated_at = ? WHERE id = ? AND version = ? AND NOT withdrawn_by_user",
                newStatus,newStatus=="RETRACTED",now,itemId,req.expectedVersion)
        } catch (_: DuplicateKeyException) {
            // A retracted Wi-Fi result may have been reused. The unique index is
            // the atomic arbiter; do not restore two active claims of the same result.
            throw ConflictException("The report result is already active")
        }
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
