import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.type.ArtifactTypeDefinition

// Loaded only with --init-script. Do not extend or modify any application configuration.
gradle.projectsEvaluated {
    val app = rootProject.findProject(":androidApp") ?: return@projectsEvaluated
    val release = app.configurations.getByName("releaseRuntimeClasspath")
    val candidate = app.configurations.detachedConfiguration(
        app.dependencies.create("com.google.zxing:core:3.5.4")
    )
    val picker = setOf("androidx.activity:activity", "androidx.activity:activity-compose")
    val review = mapOf("release" to release, "candidate" to candidate)
    val staging = app.layout.buildDirectory.dir("dependency-inspection")
    app.tasks.register("stageAndroidInspection") {
        doLast {
            val out = staging.get().asFile
            check(!out.exists()) { "Use a clean inspection directory" }
            check(out.mkdirs()) { "Could not create inspection directory" }
            review.forEach { (scope, configuration) ->
                val result = configuration.incoming.resolutionResult
                val root = result.rootComponent.get().id
                val edges = result.allDependencies.map { edge ->
                    check(edge is ResolvedDependencyResult) { "Unresolved dependency in $scope" }
                    val from = edge.from.id
                    val to = edge.selected.id
                    // A detached configuration has a synthetic root, not an external coordinate.
                    check(from == root || from is ModuleComponentIdentifier || from is ProjectComponentIdentifier) {
                        "Unexpected requester in $scope: ${from.javaClass.simpleName}"
                    }
                    check(to is ModuleComponentIdentifier || to is ProjectComponentIdentifier) {
                        "Unexpected selected component in $scope: ${to.javaClass.simpleName}"
                    }
                    if (scope == "release" && to is ModuleComponentIdentifier) {
                        check(to.group != "com.google.zxing" || to.module != "core") {
                            "ZXing Core already present in app. Review adoption separately."
                        }
                    }
                    val requester = if (from == root) "$scope-root" else from.displayName
                    listOf(requester, edge.requested.displayName, to.displayName).joinToString("\t")
                }
                out.resolve("$scope.tsv").writeText(edges.distinct().sorted().joinToString("\n", postfix = "\n"))

                // Select raw external archives, without building any project artifacts.
                val expectedType = if (scope == "release") "aar" else "jar"
                val view = configuration.incoming.artifactView {
                    attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, expectedType) }
                    componentFilter { id ->
                        id is ModuleComponentIdentifier &&
                            (scope == "candidate" || "${id.group}:${id.module}" in picker)
                    }
                }
                val inventory = view.artifacts.artifacts.map { artifact ->
                    val id = artifact.id.componentIdentifier as ModuleComponentIdentifier
                    val file = artifact.file
                    check(file.isFile && file.extension == expectedType) {
                        "Expected $expectedType archive for ${id.displayName}"
                    }
                    file.copyTo(out.resolve(file.name))
                    listOf(scope, id.group, id.module, id.version, file.name).joinToString("\t")
                }
                out.resolve("$scope-files.tsv").writeText(inventory.sorted().joinToString("\n", postfix = "\n"))
            }
        }
    }
}
