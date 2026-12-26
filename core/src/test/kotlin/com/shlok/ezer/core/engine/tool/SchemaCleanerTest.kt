package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.tool.ToolSchema
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SchemaCleanerTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun new(text: String) = SchemaCleaner.fields(json(text))

    private val usual = listOf(
        """{"type":"object","properties":{"a":{"type":"string","description":"x"}},"required":["a"]}""",
        """{"properties":{"a":{"type":["string","null"]},"b":{"type":"integer","minimum":1,"maximum":9}}}""",
        """{"properties":{"a":{"const":"x"},"b":{"type":"string","enum":["p","q"]},"c":{"type":"array"}}}""",
        """{"properties":{"a":{"${'$'}ref":"#/${'$'}defs/t"}},"${'$'}defs":{"t":{"type":"object","properties":{"n":{"type":"number"}}}}}""",
        """{"allOf":[{"properties":{"a":{"type":"string"}},"required":["a"]},{"properties":{"b":{"type":"boolean"}}}]}""",
        """{"properties":{"a":{"anyOf":[{"type":"string"},{"type":"null"}]}}}""",
        """{"required":["ghost"]}""", "{}",
        """{"properties":{"a":{"type":"object","properties":{"in":{"type":"array","items":{"type":"integer"}}},"required":["in"]}}}""",
        """{"properties":{"a":{"type":"string","examples":["x"],"readOnly":true,"${'$'}comment":"c"}}}""",
    )

    @Test fun `ordinary schemas come out as before`() {
        for (s in usual) {
            val old = ToolSchema.normalizeObject(json(s))
            val now = new(s)
            assertEquals(s, old.required, now.required)
            assertEquals(s, old.props, now.fields)
        }
    }

    /** Before, a list of values came without a type, which some model services refuse. */
    @Test fun `a list of values says its type`() {
        val s = new("""{"properties":{"a":{"enum":["p","q"]},"b":{"enum":[1,2]},"c":{"enum":["p",1]}}}""").fields
        assertEquals(listOf("string", "integer", null), listOf("a", "b", "c").map { s.getValue(it).textAt("type") })
    }

    @Test fun `circles end and nothing outside is followed`() {
        val s = new("""{"properties":{"a":{"${'$'}ref":"#"},"b":{"${'$'}ref":"https://x.example/s"},"c":{"${'$'}ref":"#/nowhere"}}}""")
        assertEquals("string", s.fields.getValue("b").textAt("type"))
        assertEquals("string", s.fields.getValue("c").textAt("type"))
        assertTrue(s.fields.getValue("a").toString().length < 20_000)
    }

    @Test fun `of two shapes only what both need is needed`() {
        val s = new("""{"properties":{"a":{"oneOf":[{"type":"object","properties":{"x":{"type":"string"},"y":{"type":"string"}},"required":["x","y"]},
            {"type":"object","properties":{"x":{"type":"string"}},"required":["x"]}]}}}""").fields.getValue("a")
        assertEquals("""["x"]""", s["required"].toString())
    }

    /** Refs that name each other several times grow without end when only the depth is counted. */
    @Test(timeout = 20_000) fun `random and hostile schemas always end in a valid object`() {
        val r = Random(7)
        val words = listOf("type", "properties", "required", "items", "enum", "const", "allOf", "anyOf", "oneOf", "\$ref", "description", "a", "b")
        fun any(depth: Int): JsonElement = when (r.nextInt(if (depth > 6) 4 else 7)) {
            0 -> JsonPrimitive(listOf("string", "object", "array", "null", "#", "#/properties/a", "#/x", "a").random(r))
            1 -> JsonPrimitive(r.nextInt())
            2 -> JsonNull
            3 -> JsonPrimitive(r.nextBoolean())
            4 -> JsonArray(List(r.nextInt(4)) { any(depth + 1) })
            else -> JsonObject(List(r.nextInt(5)) { words.random(r) to any(depth + 1) }.toMap())
        }
        fun sound(e: JsonElement) {
            if (e !is JsonObject) return
            assertTrue(e.toString(), "\$ref" !in e && "anyOf" !in e && "oneOf" !in e && "allOf" !in e && "const" !in e)
            if (e.textAt("type") == "array") assertTrue(e["items"] is JsonObject)
            (e["properties"] as? JsonObject)?.values?.forEach(::sound)
            (e["items"])?.let(::sound)
        }
        repeat(1_500) {
            val s = SchemaCleaner.fields(JsonObject(mapOf("properties" to any(0), "required" to any(3), "anyOf" to any(2))))
            assertTrue(s.fields.keys.containsAll(s.required))
            s.fields.values.forEach(::sound)
        }
        val wide = (1..12).joinToString(",") { """"p$it":{"${'$'}ref":"#"}""" }
        assertTrue(new("""{"properties":{$wide}}""").fields.size == 12)
    }
}
