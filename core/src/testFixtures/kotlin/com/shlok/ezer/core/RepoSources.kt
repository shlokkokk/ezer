package com.shlok.ezer.core

import java.io.File

/**
 * Discovers Gradle modules and their source, manifest, resource, and asset directories from
 * `settings.gradle.kts` so repo-wide guard tests keep working as code moves out of `:app`.
 */
class RepoSources(val root: File = findRepoRoot()) {
    data class Module(val gradlePath: String, val dir: File) {
        val mainSourceDirs: List<File>
            get() = listOf("src/main/kotlin", "src/main/java").map { File(dir, it) }.filter { it.isDirectory }

        val mainPackageDirs: List<File>
            get() = mainSourceDirs.flatMap { src ->
                listOf("com/shlok/ezer/core", "com/shlok/ezer").map { File(src, it) }.filter { it.isDirectory }
            }.distinct()

        val testDirs: List<File>
            get() = listOf("src/test", "src/androidTest").map { File(dir, it) }.filter { it.isDirectory }

        val mainManifest: File?
            get() = File(dir, "src/main/AndroidManifest.xml").takeIf { it.isFile }

        val androidTestManifest: File?
            get() = File(dir, "src/androidTest/AndroidManifest.xml").takeIf { it.isFile }

        val resDirs: List<File>
            get() = listOf("src/main/res").map { File(dir, it) }.filter { it.isDirectory }

        val assetsDirs: List<File>
            get() = listOf("src/main/assets").map { File(dir, it) }.filter { it.isDirectory }
    }

    val modules: List<Module> by lazy { parseModules(File(root, "settings.gradle.kts")) }

    fun module(gradlePath: String): Module? = modules.firstOrNull { it.gradlePath == gradlePath }

    /** Android namespaces from the build files. Each one owns an `R` class. */
    fun namespaces(): List<String> = modules.mapNotNull { m ->
        File(m.dir, "build.gradle.kts").takeIf { it.isFile }?.let { namespace.find(it.readText())?.groupValues?.get(1) }
    }

    fun allMainSourceDirs(): List<File> = modules.flatMap { it.mainSourceDirs }

    fun allTestDirs(): List<File> = modules.flatMap { it.testDirs }

    fun allMainManifests(): List<File> = modules.mapNotNull { it.mainManifest }

    fun allAndroidTestManifests(): List<File> = modules.mapNotNull { it.androidTestManifest }

    fun allResDirs(): List<File> = modules.flatMap { it.resDirs }

    fun allAssetsDirs(): List<File> = modules.flatMap { it.assetsDirs }

    fun allKtFiles(includeCore: Boolean = true, includeAppAndFeatures: Boolean = true): List<File> =
        modules
            .filter { mod ->
                if (mod.gradlePath == ":core") includeCore else includeAppAndFeatures
            }
            .flatMap { it.mainSourceDirs }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }

    fun findSourceFile(relativeUnderEzerPackage: String): File {
        val matches = allMainSourceDirs().mapNotNull { src ->
            File(src, "com/shlok/ezer/$relativeUnderEzerPackage").takeIf { it.isFile }
        }
        check(matches.isNotEmpty()) { "Missing source file com/shlok/ezer/$relativeUnderEzerPackage across ${modules.map { it.gradlePath }}" }
        return matches.single()
    }

    fun findResFile(relativePath: String): File {
        val matches = allResDirs().mapNotNull { File(it, relativePath).takeIf { f -> f.isFile } }
        check(matches.isNotEmpty()) { "Missing resource $relativePath across ${modules.map { it.gradlePath }}" }
        return matches.single()
    }

    fun findAsset(relativePath: String): File {
        val matches = allAssetsDirs().mapNotNull { File(it, relativePath).takeIf { f -> f.isFile } }
        check(matches.isNotEmpty()) { "Missing asset $relativePath across ${modules.map { it.gradlePath }}" }
        return matches.single()
    }

    companion object {
        private val namespace = Regex("""\bnamespace\s*=\s*"([\w.]+)"""")

        fun findRepoRoot(start: File = File(".")): File {
            var dir: File? = start.canonicalFile
            while (dir != null) {
                if (File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            error("Could not find settings.gradle.kts walking up from ${start.canonicalPath}")
        }

        internal fun parseModules(settingsFile: File): List<Module> {
            check(settingsFile.isFile) { "Missing ${settingsFile.absolutePath}" }
            val root = settingsFile.parentFile
            val text = settingsFile.readText()
            val includeBlocks = Regex("""include\s*\(([^)]*)\)""", setOf(RegexOption.DOT_MATCHES_ALL))
            val quoted = Regex(""""([^"]+)"""")
            val paths = linkedSetOf<String>()
            includeBlocks.findAll(text).forEach { block ->
                quoted.findAll(block.groupValues[1]).forEach { q ->
                    val p = q.groupValues[1].trim()
                    if (p.startsWith(":")) paths += p
                }
            }
            return paths.mapNotNull { gradlePath ->
                val rel = gradlePath.removePrefix(":").replace(':', '/')
                val dir = File(root, rel)
                if (dir.isDirectory) Module(gradlePath, dir) else null
            }
        }
    }
}
