package com.shlok.ezer.core.engine.web

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Runs what the app puts into a page with Node, on a pretended page from the test resources. */
internal object InNode {
    fun run(page: String, prelude: String, cases: Map<String, JsonElement>): JsonObject {
        assumeTrue("needs node", runCatching { ProcessBuilder("node", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val dir = Files.createTempDirectory("in-node").toFile()
        try {
            fun file(name: String, text: String) = dir.resolve(name).apply { writeText(text) }.path
            val command = listOf("node", file("page.js", javaClass.getResource("/web/$page")!!.readText()), file("prelude.js", prelude), file("cases.json", JsonObject(cases).toString()))
            val out = dir.resolve("out.txt")
            val p = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(out).start()
            assertTrue("node did not finish", p.waitFor(60, TimeUnit.SECONDS).also { if (!it) p.destroyForcibly() })
            assertEquals(out.readText().take(2_000), 0, p.exitValue())
            return Json.parseToJsonElement(out.readText()).jsonObject
        } finally {
            dir.listFiles().orEmpty().forEach { it.delete() }
            dir.delete()
        }
    }
}
