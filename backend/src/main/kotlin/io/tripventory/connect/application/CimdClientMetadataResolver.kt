package io.tripventory.connect.application

import io.tripventory.connect.domain.ConnectOAuthClient
import io.tripventory.connect.domain.ConnectOAuthException
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.net.InetAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * SSRF-hardened resolver for OAuth 2.0 Client ID Metadata Documents (CIMD),
 * used by ChatGPT (`https://chatgpt.com/oauth/client.json`) and compatible MCP clients.
 */
@Component
class CimdClientMetadataResolver @org.springframework.beans.factory.annotation.Autowired constructor(
    private val objectMapper: ObjectMapper,
    private val clock: Clock
) {
    private var addressResolver: (String) -> Array<InetAddress> = InetAddress::getAllByName
    private var fetcher: ((URI) -> String)? = null

    constructor(
        objectMapper: ObjectMapper,
        clock: Clock = Clock.systemUTC(),
        addressResolver: (String) -> Array<InetAddress> = InetAddress::getAllByName,
        fetcher: ((URI) -> String)? = null
    ) : this(objectMapper, clock) {
        this.addressResolver = addressResolver
        this.fetcher = fetcher
    }
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    fun isCimdClientId(clientId: String): Boolean =
        clientId.startsWith("https://", ignoreCase = true) && clientId.length <= MAX_URL_LENGTH

    fun resolve(clientId: String): ConnectOAuthClient {
        val uri = validateSafeHttpsUri(clientId)
        val body = try {
            val customFetcher = fetcher
            if (customFetcher != null) customFetcher.invoke(uri) else fetchBounded(uri)
        } catch (ex: ConnectOAuthException) {
            throw ex
        } catch (_: Exception) {
            throw ConnectOAuthException("invalid_client", "Failed to fetch client metadata document")
        }
        if (body.length > MAX_METADATA_BYTES) {
            throw ConnectOAuthException("invalid_client", "Client metadata document exceeds maximum allowed size")
        }
        val doc: Map<String, Any?> = try {
            objectMapper.readValue(body)
        } catch (_: Exception) {
            throw ConnectOAuthException("invalid_client", "Client metadata document is not valid JSON")
        }
        val docClientId = doc["client_id"] as? String
        if (docClientId != clientId) {
            throw ConnectOAuthException("invalid_client", "Client metadata client_id must exactly match the URL")
        }
        @Suppress("UNCHECKED_CAST")
        val redirectUris = (doc["redirect_uris"] as? List<*>)?.filterIsInstance<String>().orEmpty()
        if (redirectUris.isEmpty()) {
            throw ConnectOAuthException("invalid_client", "Client metadata document must declare at least one redirect_uri")
        }
        val clientName = (doc["client_name"] as? String)?.take(120)?.ifBlank { null } ?: uri.host
        val authMethod = resolveAuthMethod(doc)
        val jwksUri = (doc["jwks_uri"] as? String)?.takeIf { it.startsWith("https://") }
        val now: Instant = clock.instant()
        return ConnectOAuthClient(
            clientId = clientId,
            clientName = clientName,
            registrationType = "CIMD",
            providerHint = inferProviderHint(uri.host, redirectUris),
            redirectUris = redirectUris,
            tokenEndpointAuthMethod = authMethod,
            clientSecretHash = null,
            jwksUri = jwksUri,
            createdAt = now
        )
    }

    internal fun validateSafeHttpsUri(raw: String): URI {
        val uri = try {
            URI(raw)
        } catch (_: Exception) {
            throw ConnectOAuthException("invalid_client", "Client metadata URL is malformed")
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            throw ConnectOAuthException("invalid_client", "Client metadata URL must use HTTPS")
        }
        val host = uri.host?.lowercase()
            ?: throw ConnectOAuthException("invalid_client", "Client metadata URL must contain a host")
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
            throw ConnectOAuthException("invalid_client", "Client metadata host is forbidden")
        }
        if (uri.userInfo != null) {
            throw ConnectOAuthException("invalid_client", "Client metadata URL must not contain user info")
        }
        val addresses = try {
            addressResolver(host)
        } catch (_: Exception) {
            throw ConnectOAuthException("invalid_client", "Client metadata host cannot be resolved")
        }
        if (addresses.isEmpty() || addresses.any { isDisallowedAddress(it) }) {
            throw ConnectOAuthException("invalid_client", "Client metadata host resolves to a disallowed IP range")
        }
        return uri
    }

    private fun isDisallowedAddress(addr: InetAddress): Boolean =
        addr.isLoopbackAddress ||
            addr.isAnyLocalAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress ||
            addr.hostAddress.startsWith("100.64.") ||
            addr.hostAddress.startsWith("fc") ||
            addr.hostAddress.startsWith("fd")

    private fun fetchBounded(uri: URI): String {
        val req = HttpRequest.newBuilder(uri)
            .GET()
            .timeout(Duration.ofSeconds(5))
            .header("Accept", "application/json")
            .build()
        val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() !in 200..299) {
            throw ConnectOAuthException("invalid_client", "Client metadata document returned HTTP ${resp.statusCode()}")
        }
        return resp.body().orEmpty()
    }

    private fun resolveAuthMethod(doc: Map<String, Any?>): String {
        val supported = (doc["token_endpoint_auth_methods_supported"] as? List<*>)?.filterIsInstance<String>().orEmpty()
        val preferred = doc["token_endpoint_auth_method"] as? String
        if (preferred == "none" || "none" in supported) return "none"
        if (preferred == "private_key_jwt" || "private_key_jwt" in supported) return "private_key_jwt"
        return "none"
    }

    companion object {
        private const val MAX_URL_LENGTH = 512
        private const val MAX_METADATA_BYTES = 65_536

        fun inferProviderHint(host: String?, redirectUris: List<String>): String {
            val candidates = (listOfNotNull(host) + redirectUris).map { it.lowercase() }
            return when {
                candidates.any { "chatgpt.com" in it || "openai.com" in it } -> "chatgpt"
                candidates.any { "claude.ai" in it || "anthropic.com" in it } -> "claude"
                candidates.any { "gemini.google.com" in it || "google.com" in it } -> "gemini"
                else -> "custom"
            }
        }
    }
}
