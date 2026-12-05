plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.spring) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.jetbrains.compose) apply false
    alias(libs.plugins.kover) apply false
}

allprojects {
    group = "io.tripventory"
    version = "0.10.2-SNAPSHOT"
}

tasks.register("verifyKotlinOnly") {
    group = "verification"
    val forbiddenSources = layout.projectDirectory.asFileTree.matching {
        include("**/*.java", "**/*.ts", "**/*.tsx", "**/pom.xml")
        exclude("**/build/**", "**/.gradle/**")
    }
    doLast {
        val forbidden = forbiddenSources.files
        check(forbidden.isEmpty()) { "Unexpected non-Kotlin product source/build files: $forbidden" }
    }
}


tasks.register("verifyJvm") {
    group = "verification"
    description = "Runs shared domain, Compose reducer/client and backend unit/integration tests."
    dependsOn(":shared:jvmTest", ":composeApp:jvmTest", ":backend:test", "verifyKotlinOnly")
}

tasks.register("verifyAndroidBuild") {
    group = "verification"
    description = "Builds the Android debug APK."
    dependsOn(":androidApp:assembleDebug")
}

tasks.register("verifyAndroidDevice") {
    group = "verification"
    description = "Runs Android instrumentation smoke tests on a connected emulator or device."
    dependsOn(":androidApp:connectedDebugAndroidTest")
}

tasks.register("linkIosSimulator") {
    group = "verification"
    description = "Compiles the shared Kotlin/Native framework for Apple Silicon iOS Simulator."
    dependsOn(":composeApp:linkDebugFrameworkIosSimulatorArm64")
}

tasks.register<Exec>("runLocalWebE2E") {
    group = "verification"
    description = "Starts PostGIS, the Kotlin backend and Compose Wasm UI, then runs the Playwright suite."
    commandLine("bash", layout.projectDirectory.file("scripts/run-web-e2e.sh").asFile.absolutePath)
}


tasks.register<Exec>("verifyIosXcode") {
    group = "verification"
    description = "Builds the Xcode app and runs its iOS Simulator UI launch test (macOS + Xcode 27)."
    commandLine("bash", layout.projectDirectory.file("scripts/run-ios-xcode-tests.sh").asFile.absolutePath)
}
