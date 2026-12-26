package io.tripventory.privacy.application

import io.tripventory.common.NotFoundException
import io.tripventory.privacy.domain.SnapshotTokenCodec
import io.tripventory.privacy.infrastructure.jdbc.JdbcLiveLinkRepository
import io.tripventory.privacy.infrastructure.jdbc.LivePosition
import io.tripventory.privacy.infrastructure.jdbc.SharingCircleRepository
import io.tripventory.shared.api.IssuedLiveLinkDto
import io.tripventory.shared.api.PublicLiveMomentDto
import io.tripventory.shared.api.PublicLivePageDto
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.LiveMomentText
import io.tripventory.shared.livemoments.LiveMomentTextValues
import io.tripventory.shared.resources.Utf8Properties
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.ByteBuffer
import java.time.Instant
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID

@Service
class LiveLinkService(
    private val circles: SharingCircleRepository,
    private val links: JdbcLiveLinkRepository,
) {
    private val templates = LiveMomentText.LOCALES.associateWith { locale ->
        val resource = ClassPathResource("catalogue/live-moments-i18n/$locale.properties")
        resource.inputStream.bufferedReader(Charsets.UTF_8).use { Utf8Properties.parseStrict(it.readText()) }
    }

    @Transactional
    fun issue(user: UUID, circle: UUID, expiresAt: String): IssuedLiveLinkDto {
        circles.lockSharing(user)
        if (!circles.circleExists(user, circle)) throw NotFoundException("Sharing circle not found.")
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val expiry = try {
            Instant.parse(expiresAt)
        } catch (_: DateTimeParseException) {
            throw IllegalArgumentException("Invalid expiry.")
        }
        require(expiry > now && expiry <= now.plus(30, ChronoUnit.DAYS)) { "Invalid expiry." }
        val end = expiry.truncatedTo(ChronoUnit.MICROS)
        require(end > now) { "Invalid expiry." }
        val token = SnapshotTokenCodec.generateToken()
        val id = UUID.randomUUID()
        links.insert(id, circle, token, now, end)
        return IssuedLiveLinkDto(id.toString(), token, end.toString())
    }

    @Transactional
    fun revoke(user: UUID, id: UUID) {
        circles.lockSharing(user)
        if (!links.revoke(user, id)) throw NotFoundException("Live link not found.")
    }

    fun read(token: String, since: String?, detail: Boolean, language: String): PublicLivePageDto? {
        if (!SnapshotTokenCodec.isSyntacticallyValid(token)) return null
        val locale = language.takeIf { it in LiveMomentText.LOCALES } ?: "en"
        val after = since?.let { decode(it) ?: return null }
        val rows = links.read(SnapshotTokenCodec.sha256Hex(token), locale, after)
        val link = rows.firstOrNull() ?: return null
        val moments = rows.mapNotNull { row ->
            val moment = row.moment ?: return@mapNotNull null
            if (row.countryMilestone && moment.kind == LiveMomentKind.COLLECTION_MILESTONE &&
                moment.placeName == null && moment.count != null) {
                moment.copy(placeName = templates.getValue(locale).getValue("live.countries"))
            } else moment
        }
        val generic = checkNotNull(LiveMomentText.renderGeneric(templates, locale))
        val notification = if (detail && link.detailAllowed && moments.isNotEmpty()) {
            render(moments, link.firstName, locale)
        } else null
        return PublicLivePageDto(
            link.linkId, link.expiresAt.toString(), moments,
            encode(link.position ?: after ?: LivePosition(Instant.EPOCH, UUID(0, 0))),
            notification ?: generic, generic,
        )
    }

    private fun render(moments: List<PublicLiveMomentDto>, name: String?, locale: String): String? {
        if (moments.size > 1) return LiveMomentText.renderDigest(moments.size, name.orEmpty(), templates, locale)
        val m = moments.single()
        return LiveMomentText.renderMoment(
            m.kind,
            LiveMomentTextValues(name, m.placeName, m.localTime, m.ordinal, m.denominator, m.count),
            templates, locale,
        )
    }

    // The position is a seek key only. Every read independently authorises every returned row.
    private fun encode(position: LivePosition): String {
        val bytes = ByteBuffer.allocate(28).putLong(position.visibleAt.epochSecond).putInt(position.visibleAt.nano)
            .putLong(position.id.mostSignificantBits).putLong(position.id.leastSignificantBits).array()
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun decode(cursor: String): LivePosition? {
        if (cursor.length != 38) return null
        val bytes = try {
            Base64.getUrlDecoder().decode(cursor)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (bytes.size != 28) return null
        val buffer = ByteBuffer.wrap(bytes)
        val seconds = buffer.long
        val nanos = buffer.int
        if (seconds !in 0L..253402300799L || nanos !in 0..999999999 || nanos % 1000 != 0) return null
        return LivePosition(Instant.ofEpochSecond(seconds, nanos.toLong()), UUID(buffer.long, buffer.long))
            .takeIf { encode(it) == cursor }
    }
}
