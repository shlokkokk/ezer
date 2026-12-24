package com.shlok.ezer.core.translate

import com.shlok.ezer.core.RepoSources
import java.io.File
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/** Language packs that come with the app, and the English they belong to, read from the repo without building the app. */
class RepoTexts(private val repo: RepoSources = RepoSources()) {
    val packs = File(repo.root, "app/src/main/assets/languages")

    val english: List<EnglishLine> by lazy {
        repo.modules.flatMap { module ->
            val file = File(module.dir, "strings/en.yaml").takeIf { it.isFile } ?: return@flatMap emptyList()
            val group = when (module.gradlePath) {
                ":task", ":voice" -> module.gradlePath.drop(1) + "_engine"
                else -> module.gradlePath.substringAfterLast(':')
            }
            @Suppress("UNCHECKED_CAST")
            val texts = Load(LoadSettings.builder().setLabel(file.path).build()).loadFromString(file.readText()) as Map<String, Map<String, Any?>>
            texts.map { (key, fields) -> line("$group.$key", fields) }
        }
    }

    private fun line(id: String, fields: Map<String, Any?>): EnglishLine {
        val line = EnglishLine(id, fields["text"] as String, note = fields["note"] as String?, critical = fields["critical"] == true)
        val told = (fields["args"] as Map<*, *>?).orEmpty().entries.associate { it.key as String to it.value as String }
        return line.copy(args = line.pattern.plurals.associateWith { "count" } + told)
    }

    /** What is wrong with the pack in [file]. A line for an English text that has changed is no mistake: the app shows English for it. */
    fun problems(file: File): List<String> {
        val pack = LanguagePack.read(file.readText()) ?: return listOf("${file.name} is not a language pack")
        val byId = english.associateBy { it.id }
        return buildList {
            if (file.name != "${pack.lang}.json") add("${file.name} is for ${pack.lang}, so its name has to be ${pack.lang}.json")
            pack.lines.forEach { (id, line) ->
                val source = byId[id]
                if (source != null && line.from == source.state) PackCheck.problems(source, line.text, pack.lang).forEach { add("${file.name} $id: $it") }
            }
        }
    }
}
