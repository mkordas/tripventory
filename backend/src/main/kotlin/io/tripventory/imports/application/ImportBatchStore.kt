package io.tripventory.imports.application

import io.tripventory.imports.domain.CsvSchema
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.util.UUID

@Service
class ImportBatchStore(private val jdbc: JdbcTemplate) {
    internal fun findReusableCsvBatch(userId: UUID, digest: String): StagedBatch? =
        findReusableBatch(
            "SELECT id, status FROM csv_import_batch WHERE user_id = ? AND content_sha256 = ? ORDER BY created_at DESC LIMIT 1",
            userId,
            digest,
        )

    internal fun findReusableIcsBatch(userId: UUID, digest: String): StagedBatch? =
        findReusableBatch(
            "SELECT id, status FROM csv_import_batch WHERE user_id = ? AND content_sha256 = ? AND source_schema = 'ICS' ORDER BY created_at DESC LIMIT 1",
            userId,
            digest,
        )

    internal fun insertCsvPreview(userId: UUID, csvText: String, digest: String, sourceSchema: String): UUID {
        val batchId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO csv_import_batch(id, user_id, original_csv, content_sha256, status, source_schema) VALUES (?, ?, ?, ?, 'PREVIEWED', ?)",
            batchId,
            userId,
            csvText,
            digest,
            sourceSchema,
        )
        return batchId
    }

    internal fun insertIcsPreview(userId: UUID, icsText: String, digest: String): UUID {
        val batchId = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO csv_import_batch(id, user_id, original_csv, content_sha256, status, source_schema, requires_passenger_confirmation, passenger_confirmed)
               VALUES (?, ?, ?, ?, 'PREVIEWED', ?, TRUE, FALSE)""".trimIndent(),
            batchId,
            userId,
            icsText,
            digest,
            CsvSchema.ICS.name,
        )
        return batchId
    }

    private fun findReusableBatch(sql: String, userId: UUID, digest: String): StagedBatch? =
        jdbc.query(
            sql,
            { rs, _ ->
                if (rs.getString("status") == "COMMITTED") null
                else StagedBatch(rs.getObject("id", UUID::class.java), reused = true)
            },
            userId,
            digest,
        ).firstOrNull()
}
