package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.RepoSources
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal class McpCatalogTest {
    private fun preset(id: String = "shop", more: String = "", transport: String = "streamable-http", auth: String = "fields") =
        """{"id":"$id","name":"Shop","summary":{"en":"S"},"category":"c","transport":"$transport","auth":"$auth","officialSource":"https://shop.example"$more}"""
    private fun catalog(vararg presets: String, more: String = "") = """{"formatVersion":1,"presets":[${presets.joinToString(",")}]$more}"""
    private fun field(id: String, target: String, secret: Boolean = false, required: Boolean = true, name: String = if (target == "header") "X-Key" else "") =
        """{"id":"$id","label":{"en":"L"},"secret":$secret,"required":$required,"target":"$target","name":"$name"}"""
    private fun remote(url: String = "https://shop.example/mcp", fields: String = field("key", "bearer", true), auth: String = "fields", more: String = "") =
        preset(more = ""","endpoint":"$url","fields":[$fields]$more""", auth = auth)
    private fun program(command: String, fields: String = field("key", "env", true, name = "KEY"), version: String = "1.2.3", ecosystem: String = "npm", auth: String = "fields") =
        preset(more = ""","command":[$command],"fields":[$fields],"packageSpec":{"ecosystem":"$ecosystem","name":"pkg","version":"$version","source":"https://s.example"}""", transport = "stdio", auth = auth)
    private val good = remote("https://shop.example/{{region}}/mcp", field("region", "url") + "," + field("key", "bearer", true))
    private val local = program(""""npx","-y","pkg@1.2.3","--dir={{dir}}"""", field("dir", "argv") + "," + field("key", "env", true, name = "KEY"))
    private fun refused(preset: String) { assertThrows(preset, IllegalArgumentException::class.java) { McpCatalogParser.parse(catalog(preset)) }; assertEquals(preset, 0, McpCatalogParser.parseLenient(catalog(preset)).presets.size) }
    private fun read(preset: String) = McpCatalogParser.parse(catalog(preset)).presets.single()

    @Test fun aSecretNeverGoesIntoAnAddressOrACommand() {
        read(good)
        read(local)
        refused(remote("https://shop.example/{{key}}", field("key", "url", secret = true)))
        refused(program(""""npx","pkg@1.2.3","{{key}}"""", field("key", "argv", secret = true)))
        refused(remote(auth = "none"))
        refused(remote(auth = "oauth"))
        // A template that names a secret field stays empty of it.
        refused(remote("https://shop.example/{{key}}"))
    }

    @Test fun aRemoteServerNeedsHttpsAndNoPackage() {
        for (url in listOf("http://shop.example/mcp", "", "ftp://shop.example", "https://", "HTTPS")) refused(remote(url))
        refused(remote(more = ""","packageSpec":{"ecosystem":"npm","name":"p","version":"1.0.0","source":"s"}"""))
    }

    @Test fun aPackageNeedsAnExactVersion() {
        for (version in listOf("latest", "^1.2.3", "*", "")) refused(program(""""npx","pkg@$version"""", version = version))
        refused(program(""""npx","pkg@1.2.3"""", ecosystem = "cargo"))
    }

    @Test fun placeholdersMustBeFilled() {
        refused(remote("https://shop.example/mcp", field("region", "url") + "," + field("key", "bearer", true)))
        refused(remote("https://shop.example/{{region}}", field("region", "url", required = false) + "," + field("key", "bearer", true)))
        refused(program(""""npx","pkg@1.2.3"""", field("dir", "argv") + "," + field("key", "env", true, name = "KEY")))
    }

    @Test fun headersOfTheProtocolCannotBeSet() {
        for (name in listOf("Authorization", "accept", "Content-Type", "content-length", "HOST", "Mcp-Session-Id", "MCP-Protocol-Version")) refused(remote(more = ""","headers":{"$name":"x"}"""))
        assertEquals(mapOf("X-Client" to "ezer"), read(remote(more = ""","headers":{"X-Client":"ezer"}""")).headers)
    }

    @Test fun oneBadPresetFailsTheStrictReaderAndIsLeftOutByTheOther() {
        val bad = remote("http://shop.example")
        val twice = preset(more = ""","endpoint":"https://two.example","fields":[${field("key", "bearer", true)}]""")
        assertThrows(IllegalArgumentException::class.java) { McpCatalogParser.parse(catalog(good, bad)) }
        assertThrows(IllegalArgumentException::class.java) { McpCatalogParser.parse(catalog(good, twice)) }
        val other = remote("http://shop.example").replace("\"shop\"", "\"other\"")
        assertEquals("the first of the same id stays", listOf("https://shop.example/{{region}}/mcp"), McpCatalogParser.parseLenient(catalog(other, good, twice)).presets.map { it.endpoint })
        assertEquals("nothing takes the place of a bad one", 0, McpCatalogParser.parseLenient(catalog(bad, good)).presets.size)
    }

    @Test fun aFileThatIsNotInOrderFailsBothReaders() {
        val broken = listOf(catalog(good, more = ""","x":1"""), catalog(remote(more = ""","x":1""")), catalog("""{"id":"a"}"""), """{"formatVersion":2,"presets":[]}""", "", "[]", "{")
        for (text in broken) for (read in listOf(McpCatalogParser::parse, McpCatalogParser::parseLenient)) assertThrows(text, IllegalArgumentException::class.java) { read(text) }
    }

    @Test fun valuesAreEncodedAndStayOneArgument() {
        val resolved = McpPresetResolver().resolve(read(good), mapOf("region" to "a b/../é?x#", "key" to "k"))
        assertEquals("https://shop.example/a%20b%2F..%2F%C3%A9%3Fx%23/mcp", resolved.url)
        assertEquals(mapOf("Authorization" to "Bearer k"), resolved.headers)
        val run = McpPresetResolver().resolve(read(local), mapOf("dir" to "a b; rm -rf \$HOME", "key" to "k"))
        assertEquals(listOf("npx", "-y", "pkg@1.2.3", "--dir=a b; rm -rf \$HOME"), run.argv)
        assertEquals(mapOf("KEY" to "k"), run.environment)
        assertEquals("a value is no template", "--dir={{dir}}{{key}}", McpPresetResolver().resolve(read(local), mapOf("dir" to "{{dir}}{{key}}", "key" to "k")).argv.last())
    }

    @Test fun lineBreaksAndZeroBytesAreRefusedWithoutNamingTheValue() {
        for (bad in listOf("a\nb", "a\rb", "a\u0000b")) {
            val error = assertThrows(IllegalArgumentException::class.java) { McpPresetResolver().resolve(read(good), mapOf("region" to "r", "key" to bad)) }
            assertFalse(error.message!!, bad in error.message!!)
            assertTrue("key" in error.message!!)
        }
        assertThrows(IllegalArgumentException::class.java) { McpPresetResolver().resolve(read(local), mapOf("dir" to "a\u0000", "key" to "k")) }
    }

    @Test fun theStructureNeedsNoSecrets() {
        assertEquals(emptyMap<String, String>(), McpPresetResolver().resolveStructure(read(good), mapOf("region" to "eu", "key" to "k")).headers)
        assertEquals("https://shop.example/eu/mcp", McpPresetResolver().resolveStructure(read(good), mapOf("region" to "eu")).url)
        assertThrows(IllegalArgumentException::class.java) { McpPresetResolver().resolve(read(good), mapOf("region" to "eu")) }
        assertThrows(IllegalArgumentException::class.java) { McpPresetResolver().resolveStructure(read(good), emptyMap()) }
    }

    @Test fun textsFallBackToEnglishAndThenToAnything() {
        val copy = McpCopy(linkedMapOf("fr" to "F", "en" to "E", "de" to "D"))
        assertEquals(listOf("D", "D", "D", "E", "E"), listOf("de", "de-AT", "de_AT", "it", "").map(copy::resolve))
        assertEquals("X", McpCopy(mapOf("default" to "X")).resolve("de"))
        assertEquals("F", McpCopy(mapOf("fr" to "F")).resolve("de"))
        assertEquals("", McpCopy(emptyMap()).resolve("de"))
    }

    @Test fun aSavedPresetKeepsItsShape() {
        val text = """{"id":"notion","name":"Notion","summary":{"en":"Docs"},"category":"docs","transport":"streamable-http","auth":"oauth","endpoint":"https://mcp.example/mcp","officialSource":"https://x.example"}"""
        assertEquals(text, Json.encodeToString(McpPreset.serializer(), Json.decodeFromString(McpPreset.serializer(), text)))
        assertEquals("""{"en":"Docs"}""", Json.encodeToString(McpCopy.serializer(), McpCopy(mapOf("en" to "Docs"))))
    }

    @Test fun everyShippedPresetIsAccepted() {
        val shipped = McpCatalogParser.parse(RepoSources().findAsset("mcp/catalog.json").readText())
        assertTrue(shipped.presets.size > 20)
        shipped.presets.forEach { p -> McpPresetResolver().resolve(p, p.fields.associate { it.id to "value" }) }
    }
}
