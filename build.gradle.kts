// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false
    alias(libs.plugins.roborazzi) apply false
}

/**
 * The documented module graph. `:app` is the only composition root and may
 * depend on anything; every other module may only depend on the modules
 * listed here (its allowed "downward" edges). Feature modules are leaves and
 * may not depend on one another.
 *
 * This is checked against Gradle's *declared project dependencies*, not by
 * grepping build files, so a dependency added through any configuration is
 * caught.
 */
val allowedModuleEdges: Map<String, Set<String>> = mapOf(
    ":notes-engine" to emptySet(),
    ":core-org" to emptySet(),
    ":core-model" to setOf(":core-org"),
    ":core-data" to setOf(":core-org", ":core-model"),
    ":notes-sync" to setOf(":notes-engine"),
    ":flare-record" to setOf(":core-org", ":notes-engine", ":notes-sync"),
    ":attach" to setOf(":core-org", ":core-model"),
    ":core-ui" to setOf(":core-org", ":core-model", ":attach"),
    ":attach-ui" to setOf(":attach", ":core-org", ":core-model", ":core-ui"),
    ":core-agenda" to setOf(":core-org", ":core-model", ":core-ui"),
    ":org-editor-ui" to setOf(":attach", ":attach-ui", ":core-org", ":core-model", ":core-ui"),
    ":task-editor" to setOf(
        ":attach", ":attach-ui", ":core-org", ":core-model", ":core-ui", ":org-editor-ui",
    ),
    ":feature-notes" to setOf(":notes-engine", ":core-model", ":core-ui"),
    ":feature-widget" to setOf(
        ":attach", ":attach-ui", ":core-agenda", ":core-model", ":core-org", ":core-ui", ":org-editor-ui",
    ),
    ":feature-agenda" to setOf(
        ":attach", ":core-agenda", ":core-model", ":core-org", ":core-ui", ":org-editor-ui", ":task-editor",
    ),
    ":feature-checkin" to setOf(":flare-record", ":core-org", ":core-ui"),
    ":feature-account" to setOf(":flare-record", ":core-org", ":core-ui"),
)

/** Project paths each module declares in its compile/runtime configurations. */
val declaredModuleEdges: Map<String, List<String>> = subprojects.associate { p ->
    val deps = p.configurations
        .filter { it.name in setOf("api", "implementation", "compileOnly", "runtimeOnly") }
        .flatMap { cfg -> cfg.dependencies.withType(ProjectDependency::class.java).map { it.path } }
        .distinct()
        .sorted()
    p.path to deps
}

tasks.register("verifyModuleGraph") {
    group = "verification"
    description = "Verifies declared project dependencies against the documented module graph."

    // Captured at configuration time so the check itself does no resolution.
    val edges = declaredModuleEdges

    doLast {
        val violations = mutableListOf<String>()
        edges.forEach { (from, tos) ->
            // `:app` is the composition root; tooling modules (macrobenchmark,
            // baselineprofile) are outside the product graph.
            val allowed = allowedModuleEdges[from] ?: return@forEach
            tos.filterNot { it in allowed }.forEach { to ->
                violations += "$from depends on $to (allowed: ${allowed.sorted().joinToString().ifEmpty { "none" }})"
            }
        }

        // A whitelist cannot itself contain a cycle unless it is edited badly;
        // detect that too so the documentation stays a DAG.
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun visit(node: String, path: List<String>) {
            if (node in visited) return
            if (!visiting.add(node)) {
                violations += "module graph cycle: ${(path + node).joinToString(" -> ")}"
                return
            }
            allowedModuleEdges[node].orEmpty().forEach { next -> visit(next, path + node) }
            visiting.remove(node)
            visited += node
        }
        allowedModuleEdges.keys.forEach { visit(it, emptyList()) }

        if (violations.isNotEmpty()) {
            throw GradleException(
                "Module graph violations:\n" + violations.joinToString("\n") { " - $it" },
            )
        }
        logger.lifecycle("Module graph verified (${allowedModuleEdges.size} constrained modules).")
    }
}

// Run the graph check as part of every module's `check`.
gradle.projectsEvaluated {
    subprojects.forEach { p ->
        p.tasks.configureEach {
            if (name == "check") dependsOn(rootProject.tasks.named("verifyModuleGraph"))
        }
    }
}
