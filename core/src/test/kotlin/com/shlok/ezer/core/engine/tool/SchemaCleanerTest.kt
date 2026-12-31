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

    /** Schemas as servers send them: references, choices, nullable values, lists. Each name stands once, so there is only one right answer. */
    @Test fun `what servers send comes out as before`() {
        var refs = 0; var choices = 0
        repeat(4_000) { seed ->
            val r = Random(seed)
            var n = 0
            val shared = LinkedHashMap<String, JsonObject>()
            fun text(v: String) = JsonPrimitive(v)
            fun obj(vararg p: Pair<String, JsonElement>?) = JsonObject(p.filterNotNull().toMap())
            fun <T> maybe(v: () -> T): T? = if (r.nextInt(3) == 0) v() else null
            fun any(depth: Int): JsonObject {
                val note = maybe { "description" to text("about ${n++}") }
                return when (if (depth > 3) r.nextInt(5) else r.nextInt(13)) {
                    0 -> obj("type" to text("string"), note, maybe { "maxLength" to JsonPrimitive(9) })
                    1 -> obj("type" to text(listOf("integer", "number", "boolean").random(r)), note, maybe { "default" to JsonPrimitive(1) }, maybe { "readOnly" to JsonPrimitive(true) })
                    2 -> obj("type" to text("string"), "enum" to JsonArray(listOf(text("a${n++}"), text("b"))), note)
                    3 -> obj("const" to text("c${n++}"), note)
                    4 -> obj("type" to JsonArray(listOf(text("integer"), text("null")).shuffled(r)), note)
                    5 -> obj("type" to text("array"), maybe { "items" to any(depth + 1) }, note)
                    6 -> { val name = "t/${n++} %"; shared[name] = any(depth + 1); refs++; obj("\$ref" to text("#/\$defs/" + name.replace("/", "~1").replace("%", "%25").replace(" ", "%20")), note) }
                    7 -> obj("anyOf" to JsonArray(listOf(any(depth + 1), obj("type" to text("null")))), note)
                    8 -> { choices++; obj("oneOf" to JsonArray(List(2) { obj("type" to text("string"), "enum" to JsonArray(listOf(text("e${n++}")))) }), note) }
                    9 -> obj("allOf" to JsonArray(List(2) { shape(depth + 1) { any(it) } }), note)
                    10 -> { choices++; obj("anyOf" to JsonArray(listOf(obj("type" to text("integer")), obj("type" to text("array"), "items" to any(depth + 1)))), note) }
                    11 -> { choices++; obj("oneOf" to JsonArray(List(2) { shape(depth + 1) { any(it) } }), note) }
                    else -> shape(depth) { any(it) }
                }
            }
            val s = shape(0) { any(it) }.let { JsonObject(it + ("\$defs" to JsonObject(shared))) }
            val old = ToolSchema.normalizeObject(s)
            val now = SchemaCleaner.fields(s)
            assertEquals("$seed $s", old.required, now.required)
            assertEquals("$seed $s", old.props, now.fields)
        }
        assertTrue("$refs $choices", refs > 1_000 && choices > 1_000)
    }

    private var names = 0
    private val dice = Random(3)

    private fun shape(depth: Int, any: (Int) -> JsonObject): JsonObject {
        val props = List(dice.nextInt(1, 4)) { "p${names++}" }.associateWith { any(depth + 1) }
        val needed = props.keys.filter { dice.nextBoolean() }
        return JsonObject(mapOf("type" to JsonPrimitive("object"), "properties" to JsonObject(props), "required" to JsonArray(needed.map(::JsonPrimitive)), "additionalProperties" to JsonPrimitive(false)))
    }

    /** Before, a value that may be missing lost its kind when "nothing" came first. */
    @Test fun `nothing as the first choice does not count`() =
        assertEquals("integer", new("""{"properties":{"a":{"anyOf":[{"type":"null"},{"type":"integer"}]}}}""").fields.getValue("a").textAt("type"))

    /** Before, a second word about a field threw away its kind. */
    @Test fun `two parts about one field count together`() =
        assertEquals("""{"type":"string","description":"the day"}""",
            new("""{"allOf":[{"properties":{"a":{"type":"string"}}}],"properties":{"a":{"description":"the day"}}}""").fields.getValue("a").toString())

    /** Before, the limits of the first one were told for all. */
    @Test fun `of two texts only shared limits stay`() {
        val a = new("""{"properties":{"a":{"anyOf":[{"type":"string","maxLength":3,"minLength":1},{"type":"string","minLength":1}]},"b":{"anyOf":[{"type":"string","enum":["x"]},{"type":"string"}]}}}""").fields
        assertEquals("""{"minLength":1,"type":"string"}""", a.getValue("a").toString())
        assertEquals("""{"type":"string"}""", a.getValue("b").toString())
    }

    @Test fun `a choice of different kinds says which`() {
        val a = new("""{"properties":{"a":{"description":"ids","anyOf":[{"type":"array","items":{"type":"integer"}},{"type":"object"}]}}}""").fields.getValue("a")
        assertEquals("array", a.textAt("type"))
        assertEquals("integer", (a["items"] as JsonObject).textAt("type"))
    }
}
