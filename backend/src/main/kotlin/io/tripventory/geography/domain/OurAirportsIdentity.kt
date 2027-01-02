package io.tripventory.geography.domain

import java.nio.charset.StandardCharsets
import java.util.UUID

/** Stable physical identifier used by the OurAirports import; never derive it from a reused IATA code. */
internal fun ourAirportsEntityId(sourceIdent: String): UUID =
    UUID.nameUUIDFromBytes("OURAIRPORTS:$sourceIdent".toByteArray(StandardCharsets.UTF_8))
