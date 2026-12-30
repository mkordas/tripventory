plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.spring.boot)
}

val webOnly = providers.gradleProperty("tripventory.webOnly").map(String::toBoolean).getOrElse(false)
val enableCoverage = providers.gradleProperty("tripventory.coverage").map(String::toBoolean).getOrElse(false) ||
    gradle.startParameter.taskNames.any { it.contains("kover", ignoreCase = true) }
if (enableCoverage && !webOnly) {
    apply(plugin = libs.plugins.kover.get().pluginId)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.kotlinx.datetime)
    implementation(platform("org.springframework.boot:spring-boot-dependencies:${libs.versions.spring.boot.get()}"))
    // Boot 4.2.1 manages Tomcat 11.0.30; the old 11.0.29 constraint is no longer needed.
    // Keep both Jackson generations on patched LTS lines until Boot manages the fixes.
    // Enforce the BOMs in this deployable backend (not in shared libraries), so a higher
    // but vulnerable transitive version cannot win Gradle's normal conflict resolution.
    implementation(enforcedPlatform(libs.jackson2.bom)) {
        because("CVE-2026-142547: Jackson 2 LTS fix")
    }
    implementation(enforcedPlatform(libs.jackson3.bom)) {
        because("CVE-2026-142547: Jackson 3 LTS fix")
    }
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.jdbc)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.security)
    implementation(libs.spring.boot.starter.oauth2.resource.server)
    implementation(libs.spring.boot.starter.actuator)
    runtimeOnly(libs.micrometer.registry.prometheus)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlin.reflect)
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.flyway.database.postgresql)
    runtimeOnly(libs.postgresql)

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.security.test)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.testcontainers.core)
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.testcontainers.postgresql)
}

tasks.register("writeLocalDemoClasspath") {
    group = "application"
    description = "Writes a Java @argfile with the runtime classpath so scripts/run-local-demo.sh can launch without packaging a fat bootJar."
    val runtimeFiles = sourceSets["main"].runtimeClasspath
    val outputFile = layout.buildDirectory.file("local-demo/classpath.argfile")
    dependsOn(tasks.named("classes"))
    inputs.files(runtimeFiles).withPropertyName("runtimeClasspath")
    outputs.file(outputFile)
    doLast {
        val out = outputFile.get().asFile
        out.parentFile.mkdirs()
        val cp = runtimeFiles.files
            .filter { it.exists() }
            .joinToString(File.pathSeparator) { it.absolutePath }
        val escaped = cp.replace("\\", "\\\\").replace("\"", "\\\"")
        out.writeText("-cp\n\"$escaped\"\n", Charsets.UTF_8)
    }
}

val excludePerfTests = providers.gradleProperty("tripventory.excludePerfTests")
    .map(String::toBoolean)
    .getOrElse(false)

tasks.withType<Test>().configureEach {
    useJUnitPlatform {
        if (excludePerfTests) {
            excludeTags("perf")
        }
    }
    systemProperty("junit.jupiter.execution.parallel.enabled", "false")
    // Each cached integration context retains a pool against the same PostGIS container.
    systemProperty("spring.test.context.cache.maxSize", "8")
}

val backendCiShard = providers.gradleProperty("tripventory.backendCiShard").orNull
val backendMaxParallelForks = providers.gradleProperty("tripventory.backendMaxParallelForks")
    .map(String::toInt).getOrElse(2)
require(backendMaxParallelForks > 0) { "tripventory.backendMaxParallelForks must be positive" }

// Targeted runs must preserve --tests selection and the paired benchmark's test report path.
val targetedRun = gradle.startParameter.taskRequests.any { request ->
    request.args.any { it == "--tests" || it.startsWith("--tests=") }
} || providers.environmentVariable("TRIPVENTORY_PAIRED_BENCHMARK").orNull == "true"
val queryBudgetClass = "io.tripventory.performance.QueryBudgetPerformanceTest"
val backendOnly = providers.gradleProperty("tripventory.backendOnly").orNull == "true"

val perfTest = tasks.register<Test>("perfTest") {
    description = "Run backend performance tests serially in a separate worker."
    group = "verification"
    dependsOn(tasks.named("testClasses"))
    if (!backendOnly) mustRunAfter(":shared:jvmTest", ":composeApp:jvmTest")
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    maxParallelForks = 1
    // Standalone perf verification must not inherit another perf class's heap or Spring contexts.
    // The profiled CI shard already isolates QueryBudgetPerformanceTest in its dedicated task.
    if (backendCiShard == null) forkEvery = 1
    useJUnitPlatform { includeTags("perf") }
    // The profiled lane has a dedicated worker with GC diagnostics for this suite.
    if (backendCiShard == "profiled") filter { excludeTestsMatching(queryBudgetClass) }
}

tasks.named<Test>("test") {
    maxParallelForks = if (targetedRun && !excludePerfTests) 1 else backendMaxParallelForks
    if (!targetedRun) {
        useJUnitPlatform { excludeTags("perf") }
        if (!excludePerfTests && backendCiShard != "remaining") finalizedBy(perfTest)
    }
}

if (backendCiShard == "remaining" || (backendCiShard == null && !targetedRun)) {
    // Spring Boot's logging system is JVM-global. After other Spring contexts have
    // initialized text logging, the prod probe can observe the wrong formatter.
    // Run that class exactly once in a fresh test worker, including unsharded backend checks.
    val productionLoggingClass = "io.tripventory.backend.observability.ProductionLoggingCorrelationIntegrationTest"
    val productionLoggingTest = tasks.register<Test>("productionLoggingTest") {
        description = "Verify real production ECS logging in an isolated test JVM."
        group = "verification"
        dependsOn(tasks.named("testClasses"))
        testClassesDirs = sourceSets["test"].output.classesDirs
        classpath = sourceSets["test"].runtimeClasspath
        javaLauncher.set(javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(21))
        })
        filter {
            includeTestsMatching(productionLoggingClass)
            isFailOnNoMatchingTests = true
        }
    }
    tasks.named<Test>("test") {
        // Finalizers run even when the main suite has a failing test.
        finalizedBy(productionLoggingTest)
        filter { excludeTestsMatching(productionLoggingClass) }
    }
}

// Both CI runners keep JUnit sequential inside each worker.
if (backendCiShard != null) {
    require(backendCiShard == "profiled" || backendCiShard == "remaining") {
        "tripventory.backendCiShard must be profiled or remaining"
    }
    val profiledPackages = listOf("io.tripventory.performance.*", "io.tripventory.geography.*", "io.tripventory.aviation.*", "io.tripventory.timeline.*", "io.tripventory.achievements.*", "io.tripventory.story.*")
    tasks.named<Test>("test") {
        filter {
            isFailOnNoMatchingTests = true
            for (pattern in profiledPackages) {
                if (backendCiShard == "profiled") includeTestsMatching(pattern)
                else excludeTestsMatching(pattern)
            }
        }
    }
    if (backendCiShard == "profiled") {
        // Keep the latency gate on the same runner, but outside the worker that has
        // accumulated Spring contexts, heap pressure and test instrumentation.
        val queryBudgetTest = tasks.register<Test>("queryBudgetTest") {
            mustRunAfter(perfTest)
            description = "Verify strict query latency budgets in an isolated test JVM."
            group = "verification"
            dependsOn(tasks.named("testClasses"))
            mustRunAfter(":shared:jvmTest", ":composeApp:jvmTest")
            testClassesDirs = sourceSets["test"].output.classesDirs
            classpath = sourceSets["test"].runtimeClasspath
            javaLauncher.set(javaToolchains.launcherFor {
                languageVersion.set(JavaLanguageVersion.of(21))
            })
            // Store pause diagnostics alongside the uploaded reports, but outside
            // the Test task's own results directories so it cannot clear them.
            val gcLog = layout.buildDirectory.file("reports/tests/queryBudgetTest-gc/gc.log").get().asFile
            outputs.file(gcLog)
            doFirst {
                check(gcLog.parentFile.isDirectory || gcLog.parentFile.mkdirs()) {
                    "Could not create query-budget diagnostic directory"
                }
            }
            jvmArgs("-Xlog:gc,safepoint:file=${gcLog.absolutePath}:uptime,level,tags")
            filter {
                includeTestsMatching(queryBudgetClass)
                isFailOnNoMatchingTests = true
            }
        }
        tasks.named<Test>("test") {
            // A finalizer runs even on a failed suite and propagates its own failure.
            finalizedBy(queryBudgetTest)
            filter { excludeTestsMatching(queryBudgetClass) }
        }
    }
}

/** Explicit review-maintainer task; never a dependency of test/check or runtime packaging. */
tasks.register<JavaExec>("regenerateCountrySealReports") {
    group = "verification"
    description = "Regenerates reviewed Country Seal resolution and overlap TSVs after validation."
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("io.tripventory.sets.CountrySealProposalTest")
    workingDir(projectDir)
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
}
