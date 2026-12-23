package com.shlok.ezer.core.capability

import com.shlok.ezer.core.RepoSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The module layers as Gradle sees them: what a build file may list, and where a source file may be. */
class ModuleDependencyTest {
    private val sources = RepoSources()
    private val projectDependency = Regex("""^\s*(\w+)\(project\("(:[\w:]+)"\)\)""", RegexOption.MULTILINE)

    private fun allowed(module: String): Set<String> {
        val base = setOf(":core")
        val shared = base + setOf(":platform", ":contracts", ":design")
        return when (module) {
            ":core" -> emptySet()
            ":platform", ":contracts" -> base
            ":design" -> shared - module
            ":data", ":device" -> shared
            ":voice", ":task" -> shared + setOf(":data", ":device")
            ":app" -> sources.modules.map { it.gradlePath }.toSet() - module
            else -> {
                assertTrue("$module has no layer yet, decide where it belongs", module.startsWith(":feature:"))
                shared + setOf(":data", ":device", ":voice", ":task")
            }
        }
    }

    @Test fun buildFilesFollowTheLayers() {
        val problems = sources.modules.flatMap { module ->
            projectDependency.findAll(File(module.dir, "build.gradle.kts").readText())
                .map { it.groupValues[1] to it.groupValues[2] }
                .filterNot { (configuration, _) -> configuration.startsWith("test") || configuration.startsWith("androidTest") }
                .mapNotNull { (configuration, target) ->
                    when {
                        target !in allowed(module.gradlePath) -> "${module.gradlePath} may not depend on $target"
                        configuration == "api" -> "${module.gradlePath} must not hand $target on to its users"
                        else -> null
                    }
                }.toList()
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test fun everyFileIsInTheModuleTheMapNames() {
        val map = File(sources.root, "core/src/test/resources/repo-rules/module-map.txt").readLines()
            .map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
            .map { line -> line.split(Regex("""\s+""")).let { it[0] to it[1] } }
            .sortedByDescending { it.first.length }
        var checked = 0
        val problems = sources.modules.filter { it.gradlePath != ":core" }.flatMap { module ->
            module.mainSourceDirs.flatMap { dir ->
                val root = File(dir, "com/shlok/ezer")
                root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.mapNotNull { file ->
                    checked++
                    val key = file.relativeTo(root).invariantSeparatorsPath.substringBeforeLast('.').replace('/', '.')
                    val planned = map.firstOrNull { key == it.first || key.startsWith(it.first + ".") }?.second ?: "app"
                    "$key is in ${module.gradlePath}, the map says :$planned".takeIf { ":$planned" != module.gradlePath }
                }
            }
        }
        assertTrue("only $checked files found", checked > 500)
        assertEquals(emptyList<String>(), problems)
    }
}
