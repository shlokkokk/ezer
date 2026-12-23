package com.shlok.ezer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RepoSourcesTest {
    @Rule @JvmField val tmp = TemporaryFolder()

    @Test
    fun discoversCurrentRepoModulesAndSources() {
        val sources = RepoSources()
        val paths = sources.modules.map { it.gradlePath }.toSet()
        assertTrue(":core" in paths)
        assertTrue(":app" in paths)
        assertTrue(sources.allKtFiles(includeCore = true, includeAppAndFeatures = false).size >= 500)
        assertTrue(sources.allKtFiles(includeCore = false, includeAppAndFeatures = true).size >= 500)
        assertTrue(sources.allMainManifests().isNotEmpty())
        assertTrue(sources.allResDirs().isNotEmpty())
        assertTrue(sources.allAssetsDirs().isNotEmpty())
        val androidModules = sources.modules.filter { File(it.dir, "build.gradle.kts").readText().contains("ezer.android.") }
        assertEquals("every Android module has its own namespace", androidModules.size, sources.namespaces().distinct().size)
        assertTrue("com.shlok.ezer" in sources.namespaces())
    }

    @Test
    fun discoversAdditionalFeatureModulesFromSettingsGradle() {
        val fakeRoot = tmp.newFolder("repo")
        File(fakeRoot, "core/src/main/kotlin").mkdirs()
        File(fakeRoot, "app/src/main/java").mkdirs()
        File(fakeRoot, "feature/chat/src/main/kotlin").mkdirs()
        File(fakeRoot, "feature/chat/src/main/res").mkdirs()
        File(fakeRoot, "feature/chat/src/main/AndroidManifest.xml").writeText("<manifest/>")
        File(fakeRoot, "settings.gradle.kts").writeText(
            """
            rootProject.name = "Ezer"
            include(":core", ":app")
            include(
                ":feature:chat",
                ":feature:missing",
            )
            """.trimIndent(),
        )

        val sources = RepoSources(fakeRoot)
        assertEquals(listOf(":core", ":app", ":feature:chat"), sources.modules.map { it.gradlePath })
        assertEquals(3, sources.allMainSourceDirs().size)
        assertEquals(1, sources.allMainManifests().size)
        assertEquals(1, sources.allResDirs().size)

        assertTrue(sources.namespaces().isEmpty())
        File(fakeRoot, "feature/chat/build.gradle.kts").writeText("android {\n    namespace = \"com.shlok.ezer.feature.chat\"\n}\n")
        assertEquals(listOf("com.shlok.ezer.feature.chat"), sources.namespaces())
    }
}
