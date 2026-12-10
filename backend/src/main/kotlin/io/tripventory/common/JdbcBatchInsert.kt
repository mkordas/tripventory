package io.tripventory.common

import org.springframework.jdbc.core.BatchPreparedStatementSetter
import org.springframework.jdbc.core.JdbcOperations
import java.sql.PreparedStatement

/**
 * Inserts [rows] as one JDBC batch, binding each row with [bind]. Replaces the `batchUpdate(sql, rows, batchSize, setter)`
 * overload, which Spring has deprecated; the non-deprecated [BatchPreparedStatementSetter] overload is used instead.
 */
fun <T> JdbcOperations.batchInsert(sql: String, rows: List<T>, bind: (PreparedStatement, T) -> Unit) {
    if (rows.isEmpty()) return
    batchUpdate(sql, object : BatchPreparedStatementSetter {
        override fun setValues(ps: PreparedStatement, i: Int) = bind(ps, rows[i])
        override fun getBatchSize(): Int = rows.size
    })
}
