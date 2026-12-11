package com.rrajath.grove.buildlogic

import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

/**
 * Copies the canonical `.org` fixtures into an APK's generated assets so the
 * test-vault hook can seed a vault without a SAF picker.
 */
abstract class CopyTestFixturesTask : DefaultTask() {
    @get:InputDirectory
    abstract val inputDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val dest = File(outputDir.get().asFile, "fixtures")
        dest.deleteRecursively()
        dest.mkdirs()
        inputDir.get().asFile.listFiles { file -> file.isFile && file.extension == "org" }
            ?.forEach { it.copyTo(File(dest, it.name), overwrite = true) }
    }
}
