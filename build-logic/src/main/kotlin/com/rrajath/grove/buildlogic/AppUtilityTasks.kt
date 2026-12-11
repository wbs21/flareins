package com.rrajath.grove.buildlogic

import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.named
import org.gradle.kotlin.dsl.register

/** Registers the version, performance-build and mutation-testing helper tasks. */
fun Project.registerAppUtilityTasks(version: AppVersion, pitestRuntime: Configuration) {
    tasks.register("printVersionName") {
        doLast { println(version.name) }
    }
    tasks.register("printVersionCode") {
        doLast { println(version.code) }
    }

    tasks.register("assemblePerf") {
        group = "build"
        description = "Assembles the Performance build (benchmarkRelease, com.rrajath.grove.perf)."
        dependsOn("assembleBenchmarkRelease")
    }
    tasks.register("installPerf") {
        group = "install"
        description = "Installs the Performance build (benchmarkRelease, com.rrajath.grove.perf)."
        dependsOn("installBenchmarkRelease")
    }

    // PITest's CLI runs against the compiled debug unit-test classpath so it
    // works with AGP 9 without a third-party Android PITest plugin.
    tasks.register<JavaExec>("pitestOrg") {
        group = "verification"
        description = "Runs PITest mutation testing on com.rrajath.grove.coreorg.org.* " +
            "(HTML + XML report in build/reports/pitest-org)."
        val testTaskProvider = tasks.named<Test>("testDebugUnitTest")
        val appClassesJarTask = tasks.named("bundleDebugClassesToRuntimeJar")
        dependsOn(
            appClassesJarTask,
            "bundleLibRuntimeToJarDebugTestFixtures",
            "compileDebugUnitTestKotlin",
            "compileDebugUnitTestJavaWithJavac",
            "processDebugUnitTestJavaRes",
        )
        mainClass.set("org.pitest.mutationtest.commandline.MutationCoverageReport")
        classpath = pitestRuntime

        val reportDir = layout.buildDirectory.dir("reports/pitest-org")
        val classpathFile = layout.buildDirectory.file("tmp/pitest-org/classpath.txt")
        val sourceDir = layout.projectDirectory.dir("src/main/java")

        doFirst {
            val unitTestClasspath = testTaskProvider.get().classpath
            val mutablePaths = appClassesJarTask.get().outputs.files.files
                .filter { it.exists() }
                .joinToString(",") { it.absolutePath }
            val cpFile = classpathFile.get().asFile
            cpFile.parentFile.mkdirs()
            cpFile.writeText(
                (pitestRuntime.files + unitTestClasspath.files)
                    .filter { it.exists() }
                    .joinToString("\n") { it.absolutePath }
            )
            val outDir = reportDir.get().asFile
            outDir.mkdirs()
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
            args = listOf(
                "--reportDir=${outDir.absolutePath}",
                "--targetClasses=com.rrajath.grove.coreorg.org.*",
                "--targetTests=com.rrajath.grove.org.*",
                "--excludedTestClasses=com.rrajath.grove.org.OrgIdTakenIndexTest",
                "--sourceDirs=${sourceDir.asFile.absolutePath}",
                "--mutableCodePaths=$mutablePaths",
                "--classPathFile=${cpFile.absolutePath}",
                "--outputFormats=HTML,XML",
                "--timestampedReports=false",
                "--threads=$threads",
                "--mutators=DEFAULTS",
                "--avoidCallsTo=kotlin.jvm.internal,kotlin.ResultKt",
                "--jvmArgs=-Duser.language=en,-Duser.country=US,-Duser.script=Latn",
            )
        }
    }
}
