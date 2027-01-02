package io.tripventory.publicweb.seo

import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicAirport
import io.tripventory.publicweb.catalogue.PublicLocale
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/** Unrated airport previews must never promise a score breakdown they cannot show. */
internal fun airportOgSubtitle(airport: PublicAirport): String = when {
    airport.score != null -> "Approach context, score breakdown and airline reference."
    airport.lifecycle == "CLOSED" -> "Historical airport context and status."
    else -> "Airport information and available travel guidance."
}

/**
 * Generates branded 1200x630 Open Graph PNG previews using JDK Graphics2D.
 * Private, tokenised, or unknown routes ALWAYS receive the generic brand fallback
 * so no personal data ever leaks to link preview crawlers.
 */
@RestController
class OgImageController(
    private val catalogue: PublicCatalogueFacade,
) {
    private val brandFallbackBytes: ByteArray by lazy {
        renderCard(
            eyebrow = "TRIPVENTORY · COLLECT THE WORLD",
            title = "How much of the world\nhave you seen?",
            subtitle = "Turn your countries, flights and favourite places into a map of your life.",
            accentMetric = "270 territories · 0 accounts required",
        )
    }

    @GetMapping("/public-assets/og/brand-fallback.png", produces = [MediaType.IMAGE_PNG_VALUE])
    fun brandFallback(): ResponseEntity<ByteArray> = ResponseEntity.ok()
        .cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic())
        .body(brandFallbackBytes)

    @GetMapping("/public-assets/og/{family}/{slug}.png", produces = [MediaType.IMAGE_PNG_VALUE])
    fun dynamicCard(
        @PathVariable family: String,
        @PathVariable slug: String,
    ): ResponseEntity<ByteArray> {
        val bytes = when (family) {
            "country" -> catalogue.countriesBySlug[slug]?.let { c ->
                renderCard(
                    eyebrow = "COUNTRY ATLAS · ${c.isoAlpha3 ?: c.mapKey}",
                    title = c.name(PublicLocale.EN),
                    subtitle = listOfNotNull(
                        c.capitalEn?.let { "Capital: $it" },
                        catalogue.placesInCountry(c.mapKey).size.takeIf { it > 0 }?.let { "$it catalogue places" },
                    ).joinToString(" · ").ifBlank { "Explore geography, definitions and nearby sights." },
                    accentMetric = if (c.isUnMember) "UN Member State" else "Territory / Extended Atlas",
                )
            }
            "place" -> catalogue.placesBySlug[slug]?.let { p ->
                renderCard(
                    eyebrow = "PLACE · ${p.category}",
                    title = p.name(PublicLocale.EN),
                    subtitle = p.descriptionEn?.take(96) ?: "Highlights, score breakdown and nearby places.",
                    accentMetric = p.score?.let { "Tripventory score: ${"%.1f".format(it.totalOutOf100)} / 100" } ?: "Catalogue entry",
                )
            }
            "airport" -> catalogue.airportsBySlug[slug]?.let { a ->
                renderCard(
                    eyebrow = "AVIATION ATLAS · ${a.iata}",
                    title = a.name.take(44),
                    subtitle = airportOgSubtitle(a),
                    accentMetric = a.score?.let { "Score: ${"%.1f".format(it.totalOutOf100)} / 100" } ?: a.iata,
                )
            }
            else -> null
        } ?: brandFallbackBytes

        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic())
            .body(bytes)
    }

    private fun renderCard(
        eyebrow: String,
        title: String,
        subtitle: String,
        accentMetric: String,
    ): ByteArray {
        val w = 1200
        val h = 630
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

            // Midnight -> Ocean diagonal gradient
            g.paint = GradientPaint(0f, 0f, Color(8, 17, 31), w.toFloat(), h.toFloat(), Color(16, 40, 61))
            g.fillRect(0, 0, w, h)

            // Subtle Champagne Gold orbital rings echoing Travel Fingerprint
            g.color = Color(217, 185, 120, 32)
            g.drawOval(760, -80, 640, 640)
            g.drawOval(830, -10, 500, 500)
            g.color = Color(120, 201, 245, 28)
            g.drawOval(900, 60, 360, 360)

            // Accent bar
            g.color = Color(217, 185, 120)
            g.fillRect(72, 78, 56, 4)

            // Eyebrow
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 22)
            g.drawString(eyebrow.take(64), 72, 126)

            // Title (supports 2 lines)
            g.color = Color(248, 247, 243)
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 60)
            val lines = title.split('\n').flatMap { wrap(it, 26) }.take(2)
            lines.forEachIndexed { idx, line ->
                g.drawString(line, 72, 232 + idx * 72)
            }

            // Subtitle
            g.color = Color(194, 201, 218)
            g.font = Font(Font.SANS_SERIF, Font.PLAIN, 28)
            val subLines = wrap(subtitle, 54).take(2)
            subLines.forEachIndexed { idx, line ->
                g.drawString(line, 72, 410 + idx * 40)
            }

            // Metric pill & footer wordmark
            g.color = Color(217, 185, 120, 42)
            g.fillRoundRect(72, 514, 520, 56, 28, 28)
            g.color = Color(217, 185, 120)
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 22)
            g.drawString(accentMetric.take(48), 98, 550)

            g.color = Color(248, 247, 243, 190)
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 24)
            g.drawString("tripventory.app", 940, 550)
        } finally {
            g.dispose()
        }
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "png", out)
        return out.toByteArray()
    }

    private fun wrap(text: String, maxChars: Int): List<String> {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        val lines = mutableListOf<String>()
        var current = StringBuilder()
        words.forEach { w ->
            if (current.isNotEmpty() && current.length + w.length + 1 > maxChars) {
                lines += current.toString()
                current = StringBuilder(w)
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(w)
            }
        }
        if (current.isNotEmpty()) lines += current.toString()
        return lines
    }
}
