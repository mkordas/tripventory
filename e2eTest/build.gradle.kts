import org.gradle.api.attributes.Usage

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(21) }

// Browser installation needs Playwright and its transitive driver, not the
// application/shared or test runtime. Keep compilation off this task's graph.
val playwrightCliRuntime by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class.java, Usage.JAVA_RUNTIME))
}

dependencies {
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.playwright)
    add(playwrightCliRuntime.name, libs.playwright)
    testImplementation(project(":shared"))
}


tasks.register<JavaExec>("installPlaywrightBrowsers") {
    group = "verification"
    description = "Installs the browser build matching the pinned Playwright Java client."
    classpath = playwrightCliRuntime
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

val fixtureReadiness = providers.environmentVariable("TRIPVENTORY_E2E_READINESS_DIR").orNull
val awaitFixtureReadiness = fixtureReadiness?.let { directory ->
    tasks.register<Exec>("awaitFixtureReadiness") {
        mustRunAfter("testClasses", "installPlaywrightBrowsers")
        commandLine("bash", rootProject.file("scripts/lib/wait-for-e2e-readiness.sh"), directory)
    }
}

tasks.test {
    awaitFixtureReadiness?.let { dependsOn(it) }
    // Prebuilt CI bundles need no separate Gradle preparation invocation.
    if (providers.environmentVariable("TRIPVENTORY_E2E_INSTALL_ON_TEST").orElse("false").get() == "true") {
        dependsOn("installPlaywrightBrowsers")
        // The prerequisite installs the selected engine. Prevent Playwright Java from
        // downloading unrelated engines again when the test worker creates its driver.
        environment("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")
    }
    val includeTagsProp = providers.environmentVariable("TRIPVENTORY_E2E_INCLUDE_TAGS").orElse("").get().trim()
    useJUnitPlatform {
        if (includeTagsProp.isNotEmpty()) {
            includeTags(*includeTagsProp.split(",").map(String::trim).filter(String::isNotEmpty).toTypedArray())
        }
    }
    // Four explicit class groups and one catch-all. New test classes are never
    // silently omitted: the catalogue shard excludes only the explicit groups.
    val shard = providers.environmentVariable("TRIPVENTORY_E2E_SHARD").orElse("all").get()
    val shardGroups = providers.fileContents(layout.projectDirectory.file("ci-shards.tsv"))
        .asText.get().lineSequence().filter { it.isNotBlank() }.map { line ->
            val columns = line.split('\t')
            require(columns.size == 2 && columns[1].matches(Regex("[A-Za-z][A-Za-z0-9]*")))
            columns[0] to "io.tripventory.e2e.${columns[1]}"
        }.toList().groupBy({ it.first }, { it.second })
    require(shardGroups.keys == setOf("explore", "flights", "wrapped", "places"))
    val assigned = shardGroups.values.flatten()
    require(assigned.distinct().size == assigned.size) { "A test class cannot belong to multiple E2E shards" }
    // Production-only balancing keeps the original debug selectors unchanged.
    val smokeExploreExtra = listOf("ExploreFiltersWebE2ETest", "PlaceExperienceWebE2ETest", "LiveFlightJourneyWebE2ETest")
        .map { "io.tripventory.e2e.$it" }
    // Keep debug selectors intact. Across four consecutive main runs these two
    // extra assignments reduce the heaviest shard's summed test time by 7–8%.
    // Preserve all tests and the existing Wrapped reassignment.
    val smokeExploreReassigned = listOf("WrappedWebE2ETest").map { "io.tripventory.e2e.$it" }
    val smokeJourneysFromExplore = listOf("WorldmarkWebE2ETest").map { "io.tripventory.e2e.$it" }
    val rawSmokeJourneys = listOf("flights", "wrapped").flatMap { shardGroups.getValue(it) }
    val rawSmokeExplore = shardGroups.getValue("explore")
    require(rawSmokeJourneys.containsAll(smokeExploreReassigned))
    require(rawSmokeExplore.containsAll(smokeJourneysFromExplore))
    val smokeExplore = rawSmokeExplore.filterNot { it in smokeJourneysFromExplore } + smokeExploreExtra + smokeExploreReassigned
    val smokeJourneys = rawSmokeJourneys.filterNot { it in smokeExploreReassigned } + smokeJourneysFromExplore
    require(smokeExplore.distinct().size == smokeExplore.size && smokeJourneys.distinct().size == smokeJourneys.size &&
            smokeExplore.intersect(smokeJourneys.toSet()).isEmpty()) {
        "Production smoke shards must not overlap"
    }
    require(shard == "all" || shard == "catalogue" || shard == "journeys" || shard == "discovery" ||
            shard == "smoke-explore" || shard in shardGroups) { "Unknown E2E shard: $shard" }
    filter {
        when (shard) {
            "all" -> Unit
            "catalogue" -> assigned.forEach { excludeTestsMatching(it) }
            "smoke-explore" -> smokeExplore.forEach { includeTestsMatching(it) }
            "journeys" -> smokeJourneys.forEach { includeTestsMatching(it) }
            // Complement of production Explore and Journeys; future classes still run exactly once.
            "discovery" -> (smokeExplore + smokeJourneys).forEach { excludeTestsMatching(it) }
            else -> shardGroups.getValue(shard).forEach { includeTestsMatching(it) }
        }
    }
    inputs.property("e2eShard", shard)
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
