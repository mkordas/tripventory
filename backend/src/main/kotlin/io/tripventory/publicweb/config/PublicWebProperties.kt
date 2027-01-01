package io.tripventory.publicweb.config

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Configuration for Tripventory's server-rendered public web, organic discovery,
 * and anonymous activation surface.
 */
@ConfigurationProperties("tripventory.public-web")
data class PublicWebProperties(
    val enabled: Boolean = true,
    /** Trusted canonical HTTPS origin; Host headers are never reflected into canonical URLs or sitemaps. */
    val baseUrl: String = "https://tripventory.app",
    /** Safe default is false so preview/staging deployments emit X-Robots-Tag: noindex, nofollow. */
    val indexable: Boolean = false,
    /** Strictly disabled by default; requires explicit host verification and owner activation. */
    val indexNowEnabled: Boolean = false,
    val indexNowKey: String = "",
    /** Public correction/contact email or URL displayed on methodology/about pages when configured. */
    val correctionChannelUrl: String = "",
    /** Optional Google Play / App Store links; blank means omitted (never fabricated). */
    val androidStoreUrl: String = "",
    val iosStoreUrl: String = "",
    /** Per-route-family rollout and rollback switches. */
    val routeFamilyFlags: RouteFamilyFlags = RouteFamilyFlags(),
    /** Set only after the owner has confirmed delivery to both role addresses. */
    val legalContactsVerified: Boolean = false,
) {
    data class RouteFamilyFlags(
        val home: Boolean = true,
        val geo: Boolean = true,
        val collections: Boolean = true,
        val aviation: Boolean = true,
        val tools: Boolean = true,
        val product: Boolean = true,
        val shares: Boolean = true,
    )

    val normalizedBaseUrl: String
        get() = baseUrl.trim().trimEnd('/')

    init {
        require(normalizedBaseUrl.startsWith("https://") || normalizedBaseUrl.startsWith("http://")) {
            "tripventory.public-web.base-url must be an absolute HTTP(S) URL"
        }
    }
}
