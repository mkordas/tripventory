import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedDependencyResult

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
            check(out.mkdirs())
            review.forEach { (scope, configuration) ->
                val result = configuration.incoming.resolutionResult
                val edges = result.allDependencies.map { edge ->
                    check(edge is ResolvedDependencyResult) { "Unresolved dependency in $scope" }
                    val from = edge.from.id
                    val to = edge.selected.id
                    check(from is ModuleComponentIdentifier || from is ProjectComponentIdentifier)
                    check(to is ModuleComponentIdentifier || to is ProjectComponentIdentifier)
                    if (scope == "release" && to is ModuleComponentIdentifier) {
                        check(to.group != "com.google.zxing" || to.module != "core") {
                            "ZXing Core already present in app. Review adoption separately."
                        }
                    }
                    listOf(from.displayName, edge.requested.displayName, to.displayName).joinToString("\t")
                }
                out.resolve("$scope.tsv").writeText(edges.distinct().sorted().joinToString("\n", postfix = "\n"))

                // Select raw external archives, without building any project artifacts.
                val view = configuration.incoming.artifactView {
                    componentFilter { id ->
                        id is ModuleComponentIdentifier &&
                            (scope == "candidate" || "${id.group}:${id.module}" in picker)
                    }
                }
                val inventory = view.artifacts.artifacts.map { artifact ->
                    val id = artifact.id.componentIdentifier as ModuleComponentIdentifier
                    val file = artifact.file
                    check(file.isFile && file.extension in setOf("jar", "aar"))
                    file.copyTo(out.resolve(file.name))
                    listOf(scope, id.group, id.module, id.version, file.name).joinToString("\t")
                }
                out.resolve("$scope-files.tsv").writeText(inventory.sorted().joinToString("\n", postfix = "\n"))
            }
        }
    }
}
