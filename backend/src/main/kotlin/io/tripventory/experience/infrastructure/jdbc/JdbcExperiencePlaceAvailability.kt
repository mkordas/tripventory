package io.tripventory.experience.infrastructure.jdbc

import io.tripventory.experience.application.ExperiencePlaceAvailability
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcExperiencePlaceAvailability(private val jdbc: JdbcTemplate) : ExperiencePlaceAvailability {
    override fun isActiveAttraction(id: UUID): Boolean = jdbc.queryForObject(
        """SELECT EXISTS (
               SELECT 1 FROM geo_entity
               WHERE id = ? AND entity_type = 'ATTRACTION' AND lifecycle_status = 'ACTIVE'
           )""".trimIndent(),
        Boolean::class.java, id,
    ) == true
}
