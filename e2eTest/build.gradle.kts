plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(21) }

dependencies {
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.playwright)
    testImplementation(project(":shared"))
}


tasks.register<JavaExec>("installPlaywrightBrowsers") {
    group = "verification"
    description = "Installs the browser build matching the pinned Playwright Java client."
    classpath = configurations.getByName("testRuntimeClasspath")
    mainClass.set("com.microsoft.playwright.CLI")
    val browser = providers.environmentVariable("TRIPVENTORY_E2E_BROWSER").orElse("chromium").get()
    val installDeps = providers.environmentVariable("TRIPVENTORY_E2E_INSTALL_DEPS").orElse("false").get() == "true"
    val installArgs = buildList {
        add("install")
        if (installDeps) add("--with-deps")
        add(browser)
    }
    args(installArgs)
}

tasks.test {
    // Prebuilt CI bundles need no separate Gradle preparation invocation.
    if (providers.environmentVariable("TRIPVENTORY_E2E_INSTALL_ON_TEST").orElse("false").get() == "true") {
        dependsOn("installPlaywrightBrowsers")
    }
    val includeTagsProp = providers.environmentVariable("TRIPVENTORY_E2E_INCLUDE_TAGS").orElse("").get().trim()
    useJUnitPlatform {
        if (includeTagsProp.isNotEmpty()) {
            includeTags(*includeTagsProp.split(",").map(String::trim).filter(String::isNotEmpty).toTypedArray())
        }
    }
    val workers = providers.environmentVariable("TRIPVENTORY_E2E_WORKERS").orElse("1").get()
    require(workers == "1" || workers == "2") { "TRIPVENTORY_E2E_WORKERS must be 1 or 2" }
    maxParallelForks = 1 // One test JVM; each concurrent class owns an isolated browser and fixture.
    systemProperty("tripventory.e2e.workers", workers)
    systemProperty("junit.jupiter.execution.parallel.enabled", (workers == "2").toString())
    systemProperty("junit.jupiter.execution.parallel.mode.default", "same_thread")
    systemProperty("junit.jupiter.execution.parallel.mode.classes.default", "concurrent")
    if (workers == "2") {
        systemProperty("junit.jupiter.testclass.order.default", "org.junit.jupiter.api.ClassOrderer\$OrderAnnotation")
    }
    systemProperty("junit.jupiter.execution.parallel.config.strategy", "fixed")
    systemProperty("junit.jupiter.execution.parallel.config.fixed.parallelism", workers)
    systemProperty("junit.jupiter.execution.parallel.config.fixed.max-pool-size", workers)
    inputs.property("e2eWorkers", workers)
    val browser = providers.environmentVariable("TRIPVENTORY_E2E_BROWSER").orElse("chromium").get()
    inputs.property("e2eBrowser", browser)
    inputs.property("e2eIncludeTags", includeTagsProp)
    outputs.cacheIf { false }
    outputs.upToDateWhen { false }
    systemProperty(
        "tripventory.web.baseUrl",
        providers.environmentVariable("TRIPVENTORY_WEB_BASE_URL").orElse("http://127.0.0.1:8080").get()
    )
    systemProperty(
        "tripventory.backend.baseUrl",
        providers.environmentVariable("TRIPVENTORY_BACKEND_BASE_URL").orElse("http://127.0.0.1:8081").get()
    )
    systemProperty("tripventory.e2e.artifacts", layout.buildDirectory.dir("e2e-artifacts").get().asFile.absolutePath)
    testLogging {
        events("passed", "skipped", "failed", "standardOut", "standardError")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
