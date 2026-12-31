package io.tripventory.backend

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.nio.file.Files
import java.nio.file.Path

class LocalCraftAssetsControllerTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `only the configured manifest and digest artwork are served to local browser origins`() {
        val manifest = """{"version":1,"sprites":{}}"""
        val art = "synthetic-webp-fixture".encodeToByteArray()
        Files.writeString(root.resolve("manifest.json"), manifest)
        Files.write(root.resolve("b747-0123456789ab.webp"), art)
        Files.writeString(root.resolve("README.md"), "not a served asset")
        Files.writeString(root.resolve("other.json"), "not a manifest")
        Files.write(root.resolve("b747.webp"), art)
        // A digest-shaped symbolic link is still not an approved asset file.
        Files.createSymbolicLink(root.resolve("b747-ffffffffffff.webp"), root.resolve("README.md"))
        val mvc = MockMvcBuilders.standaloneSetup(LocalCraftAssetsController(root.toString())).build()
        for (origin in listOf("http://localhost:8080", "http://127.0.0.1:8080")) {
            mvc.perform(get("/craft/manifest.json").header(HttpHeaders.ORIGIN, origin))
                .andExpect(status().isOk)
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string(manifest))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS))
            mvc.perform(get("/craft/b747-0123456789ab.webp").header(HttpHeaders.ORIGIN, origin))
                .andExpect(status().isOk)
                .andExpect(content().contentTypeCompatibleWith(MediaType.parseMediaType("image/webp")))
                .andExpect(content().bytes(art))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
        }
        mvc.perform(get("/craft/manifest.json").header(HttpHeaders.ORIGIN, "https://untrusted.example"))
            .andExpect(status().isForbidden)
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
        mvc.perform(options("/craft/manifest.json")
            .header(HttpHeaders.ORIGIN, "http://localhost:8080")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization"))
            .andExpect(status().isForbidden)
        mvc.perform(post("/craft/manifest.json")).andExpect(status().isMethodNotAllowed)
        for (name in listOf("README.md", "other.json", "b747.webp", "b747-ffffffffffff.webp", "missing-0123456789ab.webp")) {
            mvc.perform(get("/craft/$name")).andExpect(status().isNotFound)
        }
    }
}
