package io.tripventory.geography.infrastructure.jdbc

import kotlin.test.Test
import kotlin.test.assertEquals

class JdbcPlaceSearchRepositoryTest {
    @Test
    fun `escapeLike neutralises LIKE wildcards and the escape character`() {
        assertEquals("100\\%\\_a\\\\b", JdbcPlaceSearchRepository.escapeLike("100%_a\\b"))
        assertEquals("Rome", JdbcPlaceSearchRepository.escapeLike("Rome"))
    }
}
