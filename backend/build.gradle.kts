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
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.jdbc)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.security)
    implementation(libs.spring.boot.starter.oauth2.resource.server)
    implementation(libs.spring.boot.starter.actuator)
    runtimeOnly(libs.micrometer.registry.prometheus)
    implementation(libs.jackson.module.kotlin)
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

val pairedBackendBenchmark = providers.environmentVariable("TRIPVENTORY_PAIRED_BENCHMARK")
    .getOrElse("false") == "true"

val backendOnly = providers.gradleProperty("tripventory.backendOnly")
    .map(String::toBoolean)
    .getOrElse(false)

val backendMaxParallelForks = providers.gradleProperty("tripventory.backendMaxParallelForks")
    .map(String::toInt)
    .getOrElse(2)

val backendCiShard = providers.gradleProperty("tripventory.backendCiShard").orNull

require(backendMaxParallelForks > 0) {
    "tripventory.backendMaxParallelForks must be greater than zero"
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform {
        if (excludePerfTests) {
            excludeTags("perf")
        }
    }
    systemProperty("junit.jupiter.execution.parallel.enabled", "false")
    // Each cached integration context retains a pool against the same PostGIS container.
    systemProperty("spring.test.context.cache.maxSize", "8")
    maxParallelForks = backendMaxParallelForks
}

val perfTest = tasks.register<Test>("perfTest") {
    description = "Run perf-tagged backend suites serially in an isolated test JVM."
    group = "verification"
    dependsOn(tasks.named("testClasses"))
    if (!backendOnly) {
        mustRunAfter(":shared:jvmTest", ":composeApp:jvmTest")
    }
    maxParallelForks = 1
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    })
    useJUnitPlatform {
        includeTags("perf")
    }
    filter {
        isFailOnNoMatchingTests = false
    }
}

tasks.named<Test>("test") {
    useJUnitPlatform {
        if (!pairedBackendBenchmark) {
            excludeTags("perf")
        }
    }
    if (!excludePerfTests && !pairedBackendBenchmark && backendCiShard != "remaining") {
        finalizedBy(perfTest)
    }
}

// CI-only opt-in. Both workers keep JUnit execution sequential and each runner has
// its own PostGIS container. The same package patterns define both complements.
if (backendCiShard != null) {
    require(backendCiShard == "profiled" || backendCiShard == "remaining") {
        "tripventory.backendCiShard must be profiled or remaining"
    }
    val profiledPackages = listOf("io.tripventory.performance.*", "io.tripventory.geography.*", "io.tripventory.aviation.*", "io.tripventory.timeline.*")
    tasks.named<Test>("test") {
        filter {
            isFailOnNoMatchingTests = true
            for (pattern in profiledPackages) {
                if (backendCiShard == "profiled") includeTestsMatching(pattern)
                else excludeTestsMatching(pattern)
            }
        }
    }
    if (backendCiShard == "remaining") {
        // Spring Boot's logging system is JVM-global. After other Spring contexts have
        // initialized text logging, the prod probe can observe the wrong formatter.
        // Run that class exactly once in a fresh test worker, still required by this lane.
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
            // Finalizers run even when the remaining suite has a failing test.
            finalizedBy(productionLoggingTest)
            filter { excludeTestsMatching(productionLoggingClass) }
        }
    }
    if (backendCiShard == "profiled") {
        // Keep the latency gate on the same runner, but outside the worker that has
        // accumulated Spring contexts, heap pressure and test instrumentation.
        tasks.named<Test>("perfTest") {
            // Store pause diagnostics alongside the uploaded reports, but outside
            // the Test task's own results directories so it cannot clear them.
            val gcLog = layout.buildDirectory.file("reports/tests/perfTest-gc/gc.log").get().asFile
            outputs.file(gcLog)
            doFirst {
                check(gcLog.parentFile.isDirectory || gcLog.parentFile.mkdirs()) {
                    "Could not create query-budget diagnostic directory"
                }
            }
            jvmArgs("-Xlog:gc,safepoint:file=${gcLog.absolutePath}:uptime,level,tags")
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
