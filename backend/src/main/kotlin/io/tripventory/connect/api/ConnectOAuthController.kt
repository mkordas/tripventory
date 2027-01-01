package io.tripventory.connect.api

import io.tripventory.connect.application.ConnectConsentService
import io.tripventory.connect.application.ConnectOAuthService
import io.tripventory.connect.application.DcrRequest
import io.tripventory.connect.domain.ConnectOAuthException
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.security.ConnectAuthenticationToken
import io.tripventory.identity.CurrentUserProvider
import jakarta.servlet.http.HttpServletRequest
import org.springframework.core.env.Environment
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.HtmlUtils
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Base64

@RestController
class ConnectOAuthController(
    private val oauthService: ConnectOAuthService,
    private val environment: Environment,
    private val currentUser: CurrentUserProvider,
    private val consent: ConnectConsentService? = null
) {
    @GetMapping(
        "/.well-known/oauth-protected-resource",
        "/.well-known/oauth-protected-resource/mcp"
    )
    fun protectedResourceMetadata(): ResponseEntity<Map<String, Any>> =
        ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "public, max-age=300")
            .body(oauthService.protectedResourceMetadata())

    @GetMapping("/.well-known/oauth-authorization-server")
    fun authorizationServerMetadata(): ResponseEntity<Map<String, Any>> =
        ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "public, max-age=300")
            .body(oauthService.authorizationServerMetadata(browserEnabled() || localAuthorizationHarness()))

    @PostMapping("/oauth2/register", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun registerClient(@RequestBody body: Map<String, Any?>): ResponseEntity<Map<String, Any?>> {
        if (!browserEnabled()) requireLocalAuthorizationHarness()
        @Suppress("UNCHECKED_CAST")
        val redirectUris = (body["redirect_uris"] as? List<*>)?.filterIsInstance<String>().orEmpty()
        if (browserEnabled()) consent!!.checkRegistration(body["redirect_uris"])
        val clientName = if (browserEnabled()) "ChatGPT" else body["client_name"] as? String
        val authMethod = body["token_endpoint_auth_method"] as? String
        val registered = oauthService.registerClient(
            DcrRequest(
                clientName = clientName,
                redirectUris = redirectUris,
                tokenEndpointAuthMethod = authMethod
            )
        )
        return ResponseEntity.status(HttpStatus.CREATED)
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(
                buildMap {
                    put("client_id", registered.clientId)
                    registered.clientSecret?.let { put("client_secret", it) }
                    put("client_name", registered.clientName)
                    put("redirect_uris", registered.redirectUris)
                    put("token_endpoint_auth_method", registered.tokenEndpointAuthMethod)
                    put("grant_types", registered.grantTypes)
                    put("response_types", registered.responseTypes)
                    put("client_id_issued_at", registered.clientIdIssuedAt)
                }
            )
    }

    /**
     * Local protocol harness only. A plain HTML form cannot perform first-party Web
     * authentication or prove immutable server-side consent; do not enable it outside local.
     */
    @GetMapping("/oauth2/authorize", produces = [MediaType.TEXT_HTML_VALUE])
    fun authorizePage(
        @RequestParam("client_id") clientId: String,
        @RequestParam("redirect_uri") redirectUri: String,
        @RequestParam("response_type", defaultValue = "code") responseType: String,
        @RequestParam("scope", required = false) scope: String?,
        @RequestParam("state", required = false) state: String?,
        @RequestParam("code_challenge", required = false) codeChallenge: String?,
        @RequestParam("code_challenge_method", required = false) codeChallengeMethod: String?,
        @RequestParam("resource", required = false) resource: String?,
        @RequestParam("nonce", required = false) nonce: String?
    ): ResponseEntity<String> {
        if (browserEnabled()) {
            val url = consent!!.start(clientId, redirectUri, responseType, scope, state,
                codeChallenge, codeChallengeMethod, resource, nonce)
            return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("Referrer-Policy", "no-referrer")
                .location(URI.create(url)).build()
        }
        requireLocalAuthorizationHarness()
        val client = oauthService.requireRegisteredRedirect(clientId, redirectUri)
        if (responseType != "code") {
            return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(oauthService.buildRedirectUrl(redirectUri, mapOf("error" to "unsupported_response_type", "state" to state))))
                .build()
        }
        oauthService.validateAuthorizationParameters(codeChallenge, codeChallengeMethod, resource)
        val requestedScopes = ConnectScope.parseReadOnlyRequest(scope)
        val scopeItems = requestedScopes.joinToString("\n") { s ->
            val meta = ConnectScope.fromValue(s)
            val badge = if (meta?.isWrite == true) "WRITE" else "READ"
            "<li><strong>${HtmlUtils.htmlEscape(s)}</strong> <span class=\"badge\">$badge</span> — ${HtmlUtils.htmlEscape(meta?.description ?: s)}</li>"
        }
        val html = """<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Authorize ${HtmlUtils.htmlEscape(client.clientName)} — Tripventory</title>
<style>
body{margin:0;background:#101522;color:#E6EAF2;font-family:system-ui,-apple-system,sans-serif;display:flex;align-items:center;justify-content:center;min-height:100vh;padding:16px}
.card{background:#202A3C;border-radius:20px;padding:24px;max-width:460px;width:100%;box-shadow:0 12px 32px rgba(0,0,0,.35)}
h1{font-size:1.25rem;margin:0 0 8px}p{color:#B0BCD1;font-size:.9rem;line-height:1.45}
ul{list-style:none;padding:0;margin:16px 0}li{padding:8px 0;border-bottom:1px solid rgba(255,255,255,.08);font-size:.85rem}
.badge{font-size:.7rem;padding:2px 6px;border-radius:6px;background:rgba(135,156,243,.2);color:#879CF3;margin-left:4px}
.actions{display:flex;gap:12px;margin-top:20px}
button{flex:1;padding:12px;border-radius:12px;border:0;font-weight:600;cursor:pointer;font-size:.95rem}
.allow{background:#879CF3;color:#101522}.deny{background:transparent;color:#B0BCD1;border:1px solid rgba(255,255,255,.16)}
</style></head><body><div class="card">
<h1>Connect ${HtmlUtils.htmlEscape(client.clientName)}</h1>
<p>This AI assistant is requesting access to your Tripventory account. You can revoke access anytime in Settings → Connected AI assistants.</p>
<ul>$scopeItems</ul>
<form method="post" action="/oauth2/authorize">
<input type="hidden" name="client_id" value="${HtmlUtils.htmlEscape(clientId)}">
<input type="hidden" name="redirect_uri" value="${HtmlUtils.htmlEscape(redirectUri)}">
<input type="hidden" name="scope" value="${HtmlUtils.htmlEscape(requestedScopes.joinToString(" "))}">
<input type="hidden" name="state" value="${HtmlUtils.htmlEscape(state.orEmpty())}">
<input type="hidden" name="code_challenge" value="${HtmlUtils.htmlEscape(codeChallenge.orEmpty())}">
<input type="hidden" name="code_challenge_method" value="${HtmlUtils.htmlEscape(codeChallengeMethod.orEmpty())}">
<input type="hidden" name="resource" value="${HtmlUtils.htmlEscape(resource.orEmpty())}">
<input type="hidden" name="nonce" value="${HtmlUtils.htmlEscape(nonce.orEmpty())}">
<div class="actions">
<button type="submit" name="decision" value="deny" class="deny">Cancel</button>
<button type="submit" name="decision" value="approve" class="allow">Allow access</button>
</div></form></div></body></html>"""
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header("X-Frame-Options", "DENY")
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'")
            .body(html)
    }

    @PostMapping("/oauth2/authorize", consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE])
    fun approveAuthorize(
        @RequestParam("client_id") clientId: String,
        @RequestParam("redirect_uri") redirectUri: String,
        @RequestParam("decision", defaultValue = "deny") decision: String,
        @RequestParam("scope", required = false) scope: String?,
        @RequestParam("state", required = false) state: String?,
        @RequestParam("code_challenge", required = false) codeChallenge: String?,
        @RequestParam("code_challenge_method", required = false) codeChallengeMethod: String?,
        @RequestParam("resource", required = false) resource: String?,
        @RequestParam("nonce", required = false) nonce: String?
    ): ResponseEntity<Void> {
        requireLocalAuthorizationHarness()
        oauthService.requireRegisteredRedirect(clientId, redirectUri)
        if (decision != "approve") {
            val target = oauthService.buildRedirectUrl(
                redirectUri,
                mapOf("error" to "access_denied", "error_description" to "User declined authorization", "state" to state)
            )
            return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(target)).build()
        }
        val userId = currentUser.requireUserId()
        return try {
            val code = oauthService.issueAuthorizationCode(
                userId = userId,
                clientId = clientId,
                redirectUri = redirectUri,
                rawScope = scope,
                codeChallenge = codeChallenge,
                codeChallengeMethod = codeChallengeMethod,
                resource = resource,
                nonce = nonce
            )
            val target = oauthService.buildRedirectUrl(redirectUri, mapOf("code" to code, "state" to state))
            ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .location(URI.create(target))
                .build()
        } catch (ex: ConnectOAuthException) {
            val target = oauthService.buildRedirectUrl(
                redirectUri,
                mapOf("error" to ex.error, "error_description" to ex.errorDescription, "state" to state)
            )
            ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .location(URI.create(target))
                .build()
        }
    }

    @PostMapping("/oauth2/token", consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE])
    fun token(
        @RequestParam("grant_type") grantType: String,
        @RequestParam("code", required = false) code: String?,
        @RequestParam("redirect_uri", required = false) redirectUri: String?,
        @RequestParam("code_verifier", required = false) codeVerifier: String?,
        @RequestParam("refresh_token", required = false) refreshToken: String?,
        @RequestParam("client_id", required = false) formClientId: String?,
        @RequestParam("client_secret", required = false) formClientSecret: String?,
        @RequestParam("resource", required = false) resource: String?,
        request: HttpServletRequest
    ): ResponseEntity<Map<String, Any>> {
        val (basicId, basicSecret) = extractBasicAuth(request.getHeader(HttpHeaders.AUTHORIZATION))
        val clientId = formClientId ?: basicId
        val clientSecret = formClientSecret ?: basicSecret
        val issued = when (grantType) {
            "authorization_code" -> {
                if (!browserEnabled()) requireLocalAuthorizationHarness()
                if (code.isNullOrBlank() || redirectUri.isNullOrBlank() || codeVerifier.isNullOrBlank() || clientId.isNullOrBlank()) {
                    throw ConnectOAuthException("invalid_request", "Missing required authorization_code parameters")
                }
                oauthService.exchangeAuthorizationCode(code, clientId, clientSecret, redirectUri, codeVerifier, resource)
            }
            "refresh_token" -> {
                if (refreshToken.isNullOrBlank()) {
                    throw ConnectOAuthException("invalid_request", "Missing refresh_token parameter")
                }
                oauthService.refreshTokens(refreshToken, clientId, clientSecret, resource)
            }
            else -> throw ConnectOAuthException("unsupported_grant_type", "Grant type '$grantType' is not supported")
        }
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header("Pragma", "no-cache")
            .body(
                mapOf(
                    "access_token" to issued.accessToken,
                    "refresh_token" to issued.refreshToken,
                    "token_type" to issued.tokenType,
                    "expires_in" to issued.expiresInSeconds,
                    "scope" to issued.scope
                )
            )
    }

    @PostMapping("/oauth2/revoke", consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE])
    fun revoke(@RequestParam("token") token: String): ResponseEntity<Void> {
        oauthService.revokeToken(token)
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").build()
    }

    @GetMapping("/oauth2/userinfo")
    fun userInfo(): ResponseEntity<Map<String, Any>> {
        val auth = SecurityContextHolder.getContext().authentication as? ConnectAuthenticationToken
            ?: throw ConnectOAuthException("invalid_token", "Connect access token required", 401)
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(oauthService.userInfo(auth.connectPrincipal))
    }

    @ExceptionHandler(ConnectOAuthException::class)
    fun handleOAuthError(ex: ConnectOAuthException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(ex.status)
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(mapOf("error" to ex.error, "error_description" to ex.errorDescription))

    private fun browserEnabled() = consent?.enabled() == true

    private fun localAuthorizationHarness(): Boolean = !browserEnabled() && environment.activeProfiles.contentEquals(arrayOf("local"))

    private fun requireLocalAuthorizationHarness() {
        if (!localAuthorizationHarness()) {
            throw ConnectOAuthException("authorization_unavailable", "Browser authorization is not available", 404)
        }
    }

    private fun extractBasicAuth(header: String?): Pair<String?, String?> {
        if (header == null || !header.startsWith("Basic ", ignoreCase = true)) return null to null
        val decoded = try {
            String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            return null to null
        }
        val sep = decoded.indexOf(':')
        if (sep <= 0) return null to null
        return decoded.substring(0, sep) to decoded.substring(sep + 1)
    }
}
