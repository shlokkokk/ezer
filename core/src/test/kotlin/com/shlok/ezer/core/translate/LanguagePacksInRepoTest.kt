package com.shlok.ezer.core.translate

import com.shlok.ezer.core.RepoSources
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LanguagePacksInRepoTest {
    @get:Rule val folder = TemporaryFolder()
    private val repo = RepoSources()
    private val texts = RepoTexts(repo)

    @Test fun thePacksOfTheAppAreGood() {
        val files = texts.packs.listFiles().orEmpty().sorted()
        assertEquals(emptyList<String>(), files.flatMap(texts::problems))
        files.forEach { println("${it.name}: ${LanguagePack.read(it.readText())!!.missing(texts.english).size} of ${texts.english.size} texts are English") }
    }

    /** Android 13 reads the list from the file. From Android 14 on the app tells Android itself, with the packs of the user. */
    @Test fun androidKnowsThePacksOfTheApp() {
        val config = File(repo.module(":app")!!.dir, "src/main/res/xml/locales_config.xml").readText()
        val packs = texts.packs.list().orEmpty().map { it.removeSuffix(".json") }
        assertEquals((packs + "en").toSet(), Regex("android:name=\"([^\"]+)\"").findAll(config).map { it.groupValues[1] }.toSet())
    }

    @Test fun mistakesAreFound() {
        val send = texts.english.first { it.args.isEmpty() && it.text.length > 20 }
        fun file(name: String, content: String) = File(folder.root, name).apply { writeText(content) }
        fun pack(line: PackLine) = LanguagePack("hi", "", mapOf(send.id to line)).write()
        assertEquals(1, texts.problems(file("hi.json", pack(PackLine(send.state, "{x} है")))).size)
        assertEquals(1, texts.problems(file("de.json", pack(PackLine(send.state, "ठीक है")))).size)
        assertEquals(1, texts.problems(file("fr.json", "{}")).size)
        assertEquals("made for an older English text", emptyList<String>(), texts.problems(file("hi.json", pack(PackLine("00000000", "{x}")))))
    }

    @Test fun theTestLanguageCoversTheApp() {
        val pack = TestLanguage.pack(texts.english)
        val left = pack.missing(texts.english)
        assertTrue("${left.size} are English, such as ${left.take(20).map { it.id }}", left.size < texts.english.size / 20)
        assertEquals(pack, LanguagePack.read(pack.write()))
    }

    /** Android's own texts stay in the language of the phone, so a text belongs in `strings/en.yaml`. The name of the app is no text. */
    @Test fun noTextIsAnAndroidResource() {
        val found = repo.modules.flatMap { module ->
            module.resDirs.flatMap { dir -> dir.walk().filter { it.extension == "xml" && it.parentFile.name.startsWith("values") } }
                .flatMap { file -> Regex("<(?:string|plurals|string-array) name=\"([^\"]+)\"").findAll(file.readText()).map { "${module.gradlePath} ${it.groupValues[1]}" } }
        }
        assertEquals(listOf(":design app_name"), found)
    }
}
