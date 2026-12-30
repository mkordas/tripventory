package io.tripventory.flightshare.api

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Serves Android App Links (`assetlinks.json`) and iOS Universal Links (`apple-app-site-association`)
 * aligned with `/f/{token}` guest web URLs. Fingerprints/team ID are runtime-injected via config.
 */
@RestController
class WellKnownAppLinksController(
    @Value("\${tripventory.applinks.android-package:io.tripventory.app}") private val androidPackage: String = "io.tripventory.app",
    @Value("\${tripventory.applinks.android-sha256:}") private val androidSha256: String = "",
    @Value("\${tripventory.applinks.apple-app-id:}") private val appleAppId: String = "",
) {
    @GetMapping("/.well-known/assetlinks.json", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun assetLinks(): ResponseEntity<String> {
        val fingerprints = androidSha256.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString(",") { "\"$it\"" }
        val json = if (fingerprints.isEmpty()) "[]" else """
            [{
              "relation": ["delegate_permission/common.handle_all_urls"],
              "target": {
                "namespace": "android_app",
                "package_name": "$androidPackage",
                "sha256_cert_fingerprints": [$fingerprints]
              }
            }]
        """.trimIndent()
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(json)
    }

    @GetMapping("/.well-known/apple-app-site-association", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun appleAppSiteAssociation(): ResponseEntity<String> {
        val appId = appleAppId.trim()
        val details = if (appId.isEmpty()) "[]" else """
            [{
              "appIDs": ["$appId"],
              "components": [{ "/": "/f/*", "comment": "Tripventory Fly Together links" }]
            }]
        """.trimIndent()
        val json = """{"applinks":{"details":$details}}"""
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(json)
    }
}
