package io.tripventory.compose

/** Only our isolated export directories may expire; preserve recent handoffs and unknown timestamps. */
internal object ShareCachePolicy {
    private val directoryName = Regex("export-[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private const val RETENTION_MILLIS = 24 * 60 * 60 * 1000L

    fun expired(name: String, modifiedMillis: Long, nowMillis: Long): Boolean =
        directoryName.matches(name) && modifiedMillis > 0 && nowMillis >= RETENTION_MILLIS &&
            modifiedMillis < nowMillis - RETENTION_MILLIS
}
