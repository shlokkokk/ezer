package com.shlok.ezer.core.translate

import com.shlok.ezer.core.RepoSources
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.engine.model.OpenAiCompatModel
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

private const val KEY = "EZER_TRANSLATE_KEY"

/**
 * `./gradlew translate -Planguage=hi -Purl=https://… -Pmodel=…`: writes or completes a language pack in the repo. Every batch is
 * saved, so a second run goes on where the first stopped. For [TestLanguage.TAG] no model is asked.
 */
fun main(args: Array<String>) {
    val options = args.associate { it.substringBefore('=') to it.substringAfter('=') }
    fun stop(message: String): Nothing { System.err.println(message); exitProcess(1) }
    val texts = RepoTexts(RepoSources(File(options.getValue("root"))))
    val tag = LanguagePack.tag(options["language"].orEmpty()) ?: stop("Name a language: -Planguage=hi")
    if (tag == TestLanguage.TAG) {
        val file = File(options.getValue("build"), "$tag.json").apply { parentFile.mkdirs() }
        file.writeText(TestLanguage.pack(texts.english).write())
        return println("Written to $file. Open it on the phone: Settings, Language, Add a language from a file.")
    }
    val url = options["url"] ?: stop("Name the address of the model service: -Purl=https://example.com/v1")
    val name = options["model"] ?: stop("Name a model: -Pmodel=…")
    val key = System.getenv(KEY)?.takeIf { it.isNotBlank() } ?: stop("Put the key for $url into the environment variable $KEY")
    val http = OkHttpClient.Builder().readTimeout(5, TimeUnit.MINUTES).build()
    val translator = Translator(OpenAiCompatModel(url, key, name, Capabilities(toolCalls = false, vision = false, contextTokens = 32_000, reasoning = false), http), tag)
    val file = File(texts.packs, "$tag.json").apply { parentFile.mkdirs() }
    var pack = if (file.isFile) LanguagePack.read(file.readText()) ?: stop("$file is not a language pack") else LanguagePack(tag, name, emptyMap())
    pack = pack.copy(lines = pack.lines.filterKeys(texts.english.mapTo(HashSet()) { it.id }::contains))
    val batches = Translator.batches(pack.missing(texts.english))
    println("$tag: ${Translator.estimate(batches.flatten(), tag)}")
    runBlocking {
        batches.forEachIndexed { i, batch ->
            val result = translator.translate(batch)
            pack = pack.copy(lines = pack.lines + result.lines)
            file.writeText(pack.write())
            println("${i + 1} of ${batches.size}")
            result.refused.forEach { (id, why) -> println("  $id stays English: ${why.joinToString("; ")}") }
        }
    }
    println("Written to $file. Read the lines marked critical yourself before you commit it.")
    exitProcess(0) // The connections would keep the process for a minute.
}
