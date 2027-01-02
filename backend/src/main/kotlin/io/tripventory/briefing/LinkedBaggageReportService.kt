package io.tripventory.briefing

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.shared.api.BaggageCheckReportRequestDto
import io.tripventory.shared.api.LinkedBaggageReceiptDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.Date
import java.sql.Timestamp
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** An actual saved departure, not a guessed or future airline/airport combination. */
@Service
class LinkedBaggageReportService(
    private val jdbc: JdbcTemplate,
    private val community: BriefingCommunityService,
    private val flags: BriefingFeatureFlags,
    private val timelineLock: UserTimelineLock,
    private val clock: Clock,
) {
    private fun canonicalUuid(raw: String?): UUID = requireNotNull(raw?.let { value ->
        runCatching { UUID.fromString(value).takeIf { it.toString() == value } }.getOrNull()
    }) { "Invalid linked report identity" }

    private fun receipt(rs: java.sql.ResultSet) = LinkedBaggageReceiptDto(
        rs.getObject("id",UUID::class.java).toString(),rs.getObject("linked_flight_id",UUID::class.java).toString(),
        rs.getObject("airport_id",UUID::class.java).toString(),rs.getString("operating_airline"),rs.getDate("local_departure_date").toLocalDate().toString(),
        rs.getString("stage"),rs.getString("bag_type"),rs.getString("dimension_checked"),rs.getString("weight_checked"),rs.getBoolean("retracted"),
        rs.getString("airport_iata"),rs.getLong("linked_flight_version"),rs.getBoolean("withdrawn_by_user"),rs.getString("moderation_status"),
    )

    fun own(userId: UUID, flightId: UUID): List<LinkedBaggageReceiptDto> = jdbc.query(
        "SELECT * FROM baggage_check_reports WHERE user_id=? AND linked_flight_id=?",
        { rs, _ -> receipt(rs) },userId,flightId)

    private data class Departure(val date: LocalDate, val operating: String?, val flightNumber: String?, val scheduled: String?,val destination:UUID)

    @Transactional
    fun submit(userId: UUID, req: BaggageCheckReportRequestDto): LinkedBaggageReceiptDto {
        val flight = canonicalUuid(req.flightSegmentKey)
        val airportId = canonicalUuid(req.expectedAirportId)
        val mutation = canonicalUuid(req.clientMutationId).toString()
        val version = requireNotNull(req.expectedFlightVersion).also { require(it>=0) }
        val iata = req.airportIata.trim().uppercase().also { require(it.matches(Regex("[A-Z0-9]{3}"))) }
        val airline = req.operatingAirline.trim().uppercase().also { require(it.matches(Regex("[A-Z0-9]{2,3}"))) }
        val date = LocalDate.parse(req.localDepartureDate)
        val stage = (req.stage ?: "UNKNOWN").uppercase().also { require(it in setOf("CHECK_IN","GATE","BOTH","UNKNOWN")) }
        val bag = requireNotNull(req.bagType).uppercase().also { require(it in setOf("PERSONAL_ITEM","CABIN_BAG")) }
        fun tri(raw:String) = raw.uppercase().also { require(it in setOf("YES","NO","UNKNOWN")) }
        val size = tri(req.dimensionChecked); val weight = tri(req.weightChecked)
        require(size!="UNKNOWN" || weight!="UNKNOWN") { "At least one observed outcome is required" }
        // This linked survey intentionally accepts no free-form notes or unverified fees.
        require(req.terminal==null && req.feeChargedAmount==null && req.feeChargedCurrency==null && req.gateCheckedFree==null)
        val hash = community.createFingerprint(arrayOf(flight,airportId,version,iata,airline,date,stage,bag,size,weight))
        timelineLock.lock(userId)
        val prior = jdbc.query("SELECT * FROM baggage_check_reports WHERE user_id=? AND linked_flight_id IS NOT NULL AND client_mutation_id=?",
            { rs, _ -> receipt(rs) to rs.getString("mutation_request_sha256") },userId,mutation).singleOrNull()
        if (prior!=null) {
            if (prior.second!=hash) throw ConflictException("Baggage report operation already used")
            return prior.first
        }
        if (own(userId,flight).isNotEmpty()) throw ConflictException("One baggage report per saved departure")
        require(flags.baggageStats) { "Baggage reports are disabled" }
        val current = community.requireReportAirport(iata,date)
        require(current.geoEntityId==airportId) { "Airport identity changed" }
        val departure = jdbc.query("""
            SELECT CASE WHEN f.time_precision='DATE_ONLY' THEN f.scheduled_departure_date
                    ELSE CAST(COALESCE(f.actual_departure_local,f.scheduled_departure_local) AS DATE) END AS local_date,
                   f.operating_carrier_code,f.flight_number,f.scheduled_departure_at,f.destination_airport_id
            FROM flight_activity f JOIN activity a ON a.id=f.activity_id AND a.user_id=f.user_id
            WHERE f.activity_id=? AND f.user_id=? AND f.origin_airport_id=? AND a.row_version=?
              AND a.deleted_at IS NULL AND a.status='COMPLETED' AND f.flight_status IN ('COMPLETED','DIVERTED')
              AND f.time_precision IN ('EXACT_INSTANT','DATE_ONLY')
            """.trimIndent(),{rs,_-> Departure(rs.getDate("local_date").toLocalDate(),rs.getString("operating_carrier_code"),
                rs.getString("flight_number"),rs.getTimestamp("scheduled_departure_at")?.toInstant()?.toString(),rs.getObject("destination_airport_id",UUID::class.java))},flight,userId,airportId,version).singleOrNull()
            ?: throw NotFoundException("Completed departure not found")
        require(departure.date==date && !date.isAfter(LocalDate.now(clock).plusDays(1))) { "Departure date changed" }
        require(departure.operating.isNullOrBlank() || departure.operating.equals(airline,true)) { "Operating airline changed" }
        // Separate private saved-flight ID from the departure denominator shared by travellers.
        val key = listOf(airline,departure.destination,departure.scheduled ?: (departure.flightNumber?.trim()?.uppercase()?.takeIf{it.isNotBlank()} ?: "UNKNOWN")).joinToString("|")
        val id = UUID.randomUUID(); val now = Timestamp.from(clock.instant())
        val inserted = jdbc.update("""
            INSERT INTO baggage_check_reports(id,user_id,airport_iata,airport_id,operating_airline,local_departure_date,flight_segment_key,
                stage,bag_type,dimension_checked,weight_checked,client_mutation_id,linked_flight_id,linked_flight_version,mutation_request_sha256,created_at,updated_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
            """.trimIndent(),id,userId,iata,airportId,airline,Date.valueOf(date),key,stage,bag,size,weight,mutation,flight,version,hash,now,now)
        if (inserted!=1) throw ConflictException("Baggage report already exists for this departure")
        return own(userId,flight).single()
    }

    @Transactional
    fun retract(userId: UUID, reportId: UUID) {
        timelineLock.lock(userId)
        val updated = jdbc.update("UPDATE baggage_check_reports SET retracted=TRUE,withdrawn_by_user=TRUE,version=version+1,updated_at=? WHERE id=? AND user_id=? AND linked_flight_id IS NOT NULL AND NOT withdrawn_by_user",
            Timestamp.from(clock.instant()),reportId,userId)
        if (updated==0 && jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM baggage_check_reports WHERE id=? AND user_id=? AND linked_flight_id IS NOT NULL)",Boolean::class.javaObjectType,reportId,userId)!=true)
            throw NotFoundException("Baggage report not found")
    }
}
