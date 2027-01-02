package io.tripventory.backend

import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.publicweb.catalogue.PublicWorldMapGeometry
import io.tripventory.publicweb.config.PublicWebProperties
import io.tripventory.publicweb.seo.PublicUrlCanonicalizer
import io.tripventory.publicweb.web.PublicHomeController
import io.tripventory.publicweb.web.PublicHtmlLayout
import io.tripventory.publicweb.web.PublicRootController
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.MapPropertySource
import org.springframework.mock.web.MockServletContext
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreviewRootRoutingTest {
    @TempDir
    lateinit var bundle: Path

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    class TestWebConfiguration {
        @Bean fun props() = PublicWebProperties(baseUrl = "https://tripventory.app", indexable = true)
        @Bean fun i18n() = PublicWebI18n()
        @Bean fun catalogue() = PublicCatalogueFacade(PublicWorldMapGeometry())
        @Bean fun layout(i18n: PublicWebI18n, props: PublicWebProperties) =
            PublicHtmlLayout(i18n, props, PublicUrlCanonicalizer(props))
    }

    private fun withWebContext(profiles: List<String>, preview: Boolean, check: (AnnotationConfigWebApplicationContext) -> Unit) {
        Files.writeString(bundle.resolve("index.html"), """<html><script src="composeApp.js"></script></html>""")
        Files.writeString(bundle.resolve("app.wasm"), "test wasm resource")
        AnnotationConfigWebApplicationContext().use { context ->
            context.servletContext = MockServletContext()
            context.environment.setActiveProfiles(*profiles.toTypedArray())
            if (preview) {
                context.environment.propertySources.addFirst(
                    MapPropertySource("preview-test", mapOf("tripventory.local.preview-static-root" to bundle.toUri().toString()))
                )
            }
            context.register(
                TestWebConfiguration::class.java, PublicHomeController::class.java, PublicRootController::class.java,
                PreviewStaticConfiguration::class.java, PreviewAppRootController::class.java,
            )
            context.refresh()
            check(context)
        }
    }

    @Test
    fun `private local preview serves no-store app shell at its own context root`() {
        withWebContext(listOf("local"), preview = true) { context ->
            // Main split the public renderer (/pl) from its English root route.
            // Only the root must be displaced by the explicitly scoped private preview.
            assertEquals(1, context.getBeansOfType(PublicHomeController::class.java).size)
            assertTrue(context.getBeansOfType(PublicRootController::class.java).isEmpty())
            assertEquals(1, context.getBeansOfType(PreviewAppRootController::class.java).size)
            assertEquals(1, context.getBeansOfType(PreviewStaticConfiguration::class.java).size)
            val mvc = MockMvcBuilders.webAppContextSetup(context).build()
            val scope = "/preview/p123-${"1".repeat(40)}-${"2".repeat(32)}"
            val root = mvc.perform(get("$scope/").contextPath(scope)).andReturn().response
            assertEquals(200, root.status)
            assertEquals(null, root.forwardedUrl)
            assertEquals(null, root.redirectedUrl)
            assertTrue(root.contentAsString.contains("composeApp.js"))
            assertTrue(root.getHeader("Cache-Control").orEmpty().contains("no-store"))
            val wasm = mvc.perform(get("$scope/app.wasm").contextPath(scope)).andReturn().response
            assertEquals(200, wasm.status)
            val cache = wasm.getHeader("Cache-Control").orEmpty()
            assertTrue(cache.contains("private") && cache.contains("max-age="))
            assertFalse(cache.contains("no-store"))
            val localized = mvc.perform(get("$scope/pl").contextPath(scope)).andReturn().response
            assertEquals(200, localized.status)
            assertTrue(localized.contentAsString.contains("hero-world-map"))
            assertFalse(localized.contentAsString.contains("composeApp.js"))
            assertTrue(localized.getHeader("Cache-Control").orEmpty().contains("public"))
        }
    }

    @Test
    fun `ordinary local and production root remain server-rendered without preview override`() {
        for ((profiles, preview) in listOf(
            listOf("local") to false,
            listOf("prod") to false,
            listOf("prod") to true,
            listOf("local", "prod") to true,
        )) {
            withWebContext(profiles, preview) { context ->
                assertEquals(1, context.getBeansOfType(PublicHomeController::class.java).size)
                assertEquals(1, context.getBeansOfType(PublicRootController::class.java).size)
                assertTrue(context.getBeansOfType(PreviewStaticConfiguration::class.java).isEmpty())
                assertTrue(context.getBeansOfType(PreviewAppRootController::class.java).isEmpty())
                val root = MockMvcBuilders.webAppContextSetup(context).build().perform(get("/")).andReturn().response
                assertEquals(200, root.status)
                assertTrue(root.contentAsString.contains("hero-world-map"))
                assertFalse(root.contentAsString.contains("composeApp.js"))
                assertTrue(root.getHeader("Cache-Control").orEmpty().contains("public"))
            }
        }
    }
}
