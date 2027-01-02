package io.tripventory.backend

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Profile
import org.springframework.core.io.FileSystemResource
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CrossOrigin
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMethod
import org.springframework.web.bind.annotation.RestController
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * Local checkout equivalent of the production web server's /craft/ assets.
 * Explicitly configured local root, public immutable artwork only; never the
 * application's other files, secrets or account data. Production keeps nginx.
 */
@RestController
@Profile("local")
@ConditionalOnProperty(name = ["tripventory.local.craft-root"])
@CrossOrigin(
    origins = ["http://localhost:8080", "http://127.0.0.1:8080"],
    methods = [RequestMethod.GET, RequestMethod.HEAD],
    allowedHeaders = ["Accept"],
    allowCredentials = "false",
    maxAge = 3600,
)
class LocalCraftAssetsController(
    @Value("\${tripventory.local.craft-root}") root: String,
) {
    private val directory = Path.of(root).toRealPath().also { require(Files.isDirectory(it)) }

    @GetMapping("/craft/{name}")
    fun read(@PathVariable name: String): ResponseEntity<Resource> {
        val contentType = when {
            name == "manifest.json" -> MediaType.APPLICATION_JSON
            WEBP_NAME.matches(name) -> MediaType.parseMediaType("image/webp")
            else -> return ResponseEntity.notFound().build()
        }
        val file = directory.resolve(name)
        // The name is a single allowed segment. A symlink cannot escape the approved root.
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(file)) {
            return ResponseEntity.notFound().build()
        }
        return ResponseEntity.ok()
            .contentType(contentType)
            .cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options", "nosniff")
            .body<Resource>(FileSystemResource(file))
    }

    private companion object {
        val WEBP_NAME = Regex("[a-z0-9]+-[a-f0-9]{12}\\.webp")
    }
}
