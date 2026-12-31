package io.tripventory.deals.infrastructure

import io.tripventory.shared.deals.Deal
import io.tripventory.shared.deals.DealLeg
import kotlinx.serialization.json.Json
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Component
@Profile("local")
@ConditionalOnProperty("tripventory.local.demo-data.enabled", havingValue = "true")
class LocalDealDemo(private val jdbc: JdbcTemplate) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        val now = OffsetDateTime.now(ZoneOffset.UTC).withNano(0)
        val go = now.plusDays(30).withHour(6).withMinute(0).withSecond(0)
        val expiry = now.plusDays(1)
        val base = "Europe/Warsaw"
        val island = "Atlantic/Madeira"
        val outbound = DealLeg("KTW","FNC","W6",go.toInstant().toString(),go.plusHours(5).toInstant().toString(),base,island)
        val back = DealLeg("FNC","KTW","W6",go.plusDays(3).toInstant().toString(),go.plusDays(3).plusHours(5).toInstant().toString(),island,base)
        val sample = Deal("demo-fnc", listOf(outbound), regular = 23906, club = 20428,
            region = "CANARIES_MADEIRA", country = "PT", destinationCity = "Funchal", island = true, checked = now.toInstant().toString(),
            expires = expiry.toInstant().toString(), source = "DEMO")
        val local = sample.copy(id = "demo-gdn", outbound = listOf(DealLeg("KRK","GDN","FR",
            go.toInstant().toString(),go.plusHours(1).toInstant().toString(),base,base)), regular = 6600, club = null,
            country = "PL", destinationCity = "Gdańsk", island = false, region = "EUROPE")
        for (row in listOf(sample, local, sample.copy(id = "demo-rt", inbound = listOf(back),
            regular = 48000, club = 42500, bagKg = 10))) {
            val id = UUID.nameUUIDFromBytes("deals:${row.id}".toByteArray())
            jdbc.update("DELETE FROM deal_lead WHERE id=? AND test AND source='DEMO'", id)
            jdbc.update(
                """INSERT INTO deal_lead(id,source,external_id,observed_at,expires_at,rule_version,
                   origin,destination,departure,return_date,region,link_host,test)
                   VALUES (?,'DEMO',?,?,?,1,?,?,?,?,?,'example.invalid',true)""",
                id,row.id,now,expiry,row.origin,row.destination,go.toLocalDate(),
                if (row.roundTrip) go.plusDays(3).toLocalDate() else null,row.region
            )
            jdbc.update("UPDATE deal_lead SET state='PUBLISHED' WHERE id=?", id)
            jdbc.update("INSERT INTO deal_price VALUES (?,?,?,'PLN','REGULAR')", id,now,row.regular)
            if (row.club != null) jdbc.update("INSERT INTO deal_price VALUES (?,?,?,'PLN','WDC')", id,now,row.club)
            jdbc.update("INSERT INTO deal_variant VALUES (?,?,?::jsonb,?,?,?,?,false)",
                id,id,Json.encodeToString(row),now,expiry,expiry,expiry)
        }
    }
}
