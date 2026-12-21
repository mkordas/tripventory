package io.tripventory.experience.infrastructure.jdbc

import io.tripventory.experience.application.ExperiencePlaceAvailability
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcExperiencePlaceAvailability(private val jdbc: JdbcTemplate) : ExperiencePlaceAvailability {
    override fun isActiveAttraction(id: UUID): Boolean = jdbc.queryForObject(
        """SELECT EXISTS (
               SELECT 1 FROM geo_entity e
               WHERE e.id = ? AND entity_type = 'ATTRACTION' AND lifecycle_status = 'ACTIVE'
                 AND NOT EXISTS (SELECT 1 FROM standalone_sight st WHERE st.geo_entity_id = e.id AND NOT st.active)
           )""".trimIndent(),
        Boolean::class.java, id,
    ) == true
}
