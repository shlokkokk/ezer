package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.tool.SchemaCleaner
import com.shlok.ezer.core.RepoSources
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.Args
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.cap.mcp.HttpMcpEndpoint as OldHttp
import com.shlok.ezer.core.cap.mcp.McpAnnotations as OldAnnotations
import com.shlok.ezer.core.cap.mcp.McpAttachment as OldAttachment
import com.shlok.ezer.core.cap.mcp.McpCapability as OldCapability
import com.shlok.ezer.core.cap.mcp.McpCatalog as OldCatalog
import com.shlok.ezer.core.cap.mcp.McpCatalogParser as OldParser
import com.shlok.ezer.core.cap.mcp.McpConnection as OldConnection
import com.shlok.ezer.core.cap.mcp.McpCopy as OldCopy
import com.shlok.ezer.core.cap.mcp.McpEndpoint as OldEndpoint
import com.shlok.ezer.core.cap.mcp.McpOAuthTokens as OldTokens
import com.shlok.ezer.core.cap.mcp.McpPresetResolver as OldResolver
import com.shlok.ezer.core.cap.mcp.McpPromptArgument as OldPromptArgument
import com.shlok.ezer.core.cap.mcp.McpPromptDescriptor as OldPrompt
import com.shlok.ezer.core.cap.mcp.McpResourceDescriptor as OldResource
import com.shlok.ezer.core.cap.mcp.McpResult as OldResult
import com.shlok.ezer.core.cap.mcp.McpResultStore as OldStore
import com.shlok.ezer.core.cap.mcp.McpToolDescriptor as OldTool
import com.shlok.ezer.core.cap.mcp.McpTrust as OldTrust
import com.shlok.ezer.core.cap.mcp.mcpApprovalRisk as oldRisk
import com.shlok.ezer.core.cap.mcp.mcpAssemblyReason as oldReason
import com.shlok.ezer.core.cap.mcp.parseStdioCommand as oldCommand
import com.shlok.ezer.core.capability.PromptEnv

/** The same inputs through the part in use and this one. Only the differences that are wanted may show. */
/** The two cleaners differ on purpose and are compared in `SchemaCleanerTest`. Here the old side gets what the new one makes of it. */
private fun cleaned(schema: JsonObject): JsonObject = SchemaCleaner.fields(schema).let {
    JsonObject(mapOf("type" to JsonPrimitive("object"), "properties" to JsonObject(it.fields), "required" to JsonArray(it.required.map(::JsonPrimitive))))
}

internal class McpClientOldNewTest {
    private val random = Random(20261225)
    private fun <T> List<T>.any1(): T = this[random.nextInt(size)]
    private fun chance(percent: Int) = random.nextInt(100) < percent

    private class Differences(private val what: String) {
        private val found = mutableListOf<String>()
        private var compared = 0
        fun check(input: Any?, old: Any?, new: Any?, wanted: Boolean = false) {
            compared++
            if (old == new || wanted) return
            val (o, n) = old.toString().lines() to new.toString().lines()
            val at = (0..maxOf(o.size, n.size)).first { o.getOrNull(it) != n.getOrNull(it) }
            found += "$what <$input>:\n   old ${o.getOrNull(at)?.let { it.length }} ${o.getOrNull(at)}\n   new ${n.getOrNull(at)?.let { it.length }} ${n.getOrNull(at)}"
        }
        fun report() {
            assertTrue("$what: nothing was compared", compared > 0)
            assertTrue("${found.size} differences of $compared\n" + found.take(40).joinToString("\n"), found.isEmpty())
        }
    }

    private fun compare(what: String, run: Differences.() -> Unit) = Differences(what).apply(run).report()

    /** The value, or the kind of error. The texts of errors that only a developer reads may differ. */
    private fun <T> tried(run: () -> T): Any? = runCatching(run).fold({ it }, { "refused" })

    @Test fun commandsAreSplitTheSame() = compare("command") {
        val parts = listOf("a", "b c", " ", "  ", "'", "\"", "\\", "\t", "\n", "''", "\"\"", "npx", "-y", "é", "\u00a0", "\u2003", "$" + "HOME", ";", "x=1")
        repeat(1_500) {
            val line = List(random.nextInt(10)) { parts.any1() }.joinToString("")
            check(line, tried { oldCommand(line) }, tried { parseStdioCommand(line) })
        }
    }

    private fun hint() = listOf(null, true, false).any1()

    @Test fun riskIsJudgedTheSame() = compare("risk") {
        val all = listOf(null, true, false)
        for (r in all) for (d in all) for (o in all) for (t in McpTrust.entries)
            check(listOf(r, d, o, t), oldRisk(OldAnnotations(r, d, o), OldTrust.valueOf(t.name)), mcpApprovalRisk(McpAnnotations(r, d, o), t))
        assertEquals(oldRisk(OldAnnotations(readOnlyHint = true)), mcpApprovalRisk(McpAnnotations(readOnlyHint = true)))
    }

    @Test fun reasonsAreWrittenTheSame() = compare("reason") {
        val texts = listOf(null, "", " ", "a", " a\n b\t\tc ", "x".repeat(499), "x".repeat(900), "é\u00a0b")
        texts.forEach { t -> check(t, oldReason(IllegalStateException(t)), mcpAssemblyReason(IllegalStateException(t))) }
    }

    // One server with everything it lists, for both parts.

    private class Listing(
        val id: String, val said: String?, val tools: List<McpToolDescriptor>, val resources: List<McpResourceDescriptor>, val prompts: List<McpPromptDescriptor>,
        val result: McpResult = McpResult("done"),
    ) {
        val new = object : McpEndpoint {
            override val serverId = id
            override val instructions = said
            override fun tools() = this@Listing.tools
            override fun resources() = this@Listing.resources
            override fun prompts() = this@Listing.prompts
            override suspend fun call(name: String, arguments: JsonObject) = result.copy(text = result.text.ifEmpty { "" })
            override suspend fun readResource(uri: String) = result
            override suspend fun getPrompt(name: String, arguments: JsonObject) = result
        }
        private val oldResult = OldResult(result.text, result.isError, result.costUnits, result.attachments.map { OldAttachment(it.kind, it.mimeType, it.bytes) })
        val old = object : OldEndpoint {
            override val serverId = id
            override val instructions = said
            override fun tools() = this@Listing.tools.map {
                OldTool(it.name, it.description, cleaned(it.inputSchema), it.annotations.run { OldAnnotations(readOnlyHint, destructiveHint, openWorldHint) }, it.estimatedCostUnits)
            }
            override fun resources() = this@Listing.resources.map { OldResource(it.uri, it.name, it.description, it.mimeType) }
            override fun prompts() = this@Listing.prompts.map { p -> OldPrompt(p.name, p.description, p.arguments.map { OldPromptArgument(it.name, it.description, it.required) }) }
            override suspend fun call(name: String, arguments: JsonObject) = oldResult
            override suspend fun readResource(uri: String) = oldResult
            override suspend fun getPrompt(name: String, arguments: JsonObject) = oldResult
        }
    }

    private val servers = listOf("demo", "my-server", "a", "", "server_with_a_long_name_0123456789", "сервер", "a.b c", "mcp", "UPPER")
    private val toolNames = listOf(
        "search", "create_order", "tool.a", "tool/a", "tool a", "tool_a", "resource_read", "prompt_get", "поиск", "検索", "x".repeat(50), "x".repeat(300),
        "x".repeat(299) + "y", "a-b", "a_b", "😀", "A", "a", "1", "reason", " lead", "__", "x".repeat(56), "x".repeat(57), "x".repeat(58),
    )

    /** Plain names that look like the shortened name of another tool. */
    private val shortened = servers.flatMap { s -> listOf("x".repeat(300), "tool.a", "tool/a").flatMap { t -> ToolNames.of(s, listOf(t, "tool a")).values.map { it.substringAfter("__") } } }.distinct()

    private fun schemaPart(depth: Int): JsonElement = when (random.nextInt(if (depth > 3) 7 else 15)) {
        0 -> JsonNull
        1 -> JsonPrimitive(chance(50))
        2 -> json("""{"type":"string","description":"text"}""")
        3 -> json("""{"type":["integer","null"],"minimum":1}""")
        4 -> json("""{"${'$'}ref":"#/${'$'}defs/${listOf("A", "B", "missing", "a~1b", "a%20b").any1()}"}""")
        5 -> json("""{"enum":["a","b"],"default":"a"}""")
        6 -> json("""{"type":"array"}""")
        7 -> JsonObject(mapOf("type" to JsonPrimitive("array"), "items" to schemaPart(depth + 1)))
        8, 9 -> JsonObject(mapOf(listOf("oneOf", "anyOf", "allOf").any1() to JsonArray(List(1 + random.nextInt(3)) { schemaPart(depth + 1) })))
        10 -> JsonArray(listOf(schemaPart(depth + 1)))
        else -> schema(depth + 1, false)
    }

    private fun schema(depth: Int = 0, defs: Boolean = true): JsonObject = JsonObject(buildMap {
        if (chance(85)) put("type", JsonPrimitive("object"))
        if (chance(85)) put("properties", JsonObject(List(random.nextInt(4)) { listOf("q", "id", "reason", "a.b", "name", "from").any1() }.associateWith { schemaPart(depth) }))
        if (chance(50)) put("required", listOf(json("""{"a":["q"]}""")["a"]!!, json("""{"a":["q","none",3]}""")["a"]!!, JsonPrimitive("q"), JsonNull).any1())
        if (chance(20)) put("description", JsonPrimitive("about"))
        if (chance(15)) put(listOf("oneOf", "anyOf").any1(), json("""{"a":[{"required":["q"]},{"required":["id"]}]}""")["a"]!!)
        if (chance(15)) put("additionalProperties", JsonPrimitive(chance(50)))
        if (defs) put("\$defs", JsonObject(listOf("A", "B", "a/b", "a b").associateWith { schemaPart(1) }))
    })

    private fun listing() = Listing(
        servers.any1(),
        listOf(null, "", "  ", "Be kind.", " two\nlines ", "x".repeat(4_000), "y".repeat(9_000)).any1(),
        List(random.nextInt(7)) { McpToolDescriptor(if (chance(15)) shortened.any1() else toolNames.any1(), listOf("", "Does it", " x\n y ").any1(), schema(), McpAnnotations(hint(), hint(), hint())) },
        if (chance(50)) emptyList() else List(random.nextInt(40)) { McpResourceDescriptor("u:$it" + "r".repeat(listOf(0, 3, 310, 5_000).any1()), "n") },
        if (chance(50)) emptyList() else List(random.nextInt(40)) { McpPromptDescriptor("p$it" + "r".repeat(listOf(0, 3, 310, 5_000).any1())) },
    )

    @Test fun toolsAndSectionsAreTheSame() = compare("server") {
        val args = json("""{"q":"milk","n":[1,{"a":2}],"reason":"because"}""")
        repeat(1_200) {
            val l = listing()
            val trust = McpTrust.entries.any1()
            val only = if (chance(25)) toolNames.filter { chance(50) }.toSet() else null
            val shown = listOf(l.id, "My shop").any1()
            val old = OldCapability(OldConnection(l.old, trust = OldTrust.valueOf(trust.name), allowedTools = only, displayName = shown), "mcp:${l.id}")
            val new = McpClientCapability(McpConnection(l.new, trust = trust, allowedTools = only, displayName = shown), "mcp:${l.id}")
            // Wanted: a name that no longer fits is left out. The old list ends in the middle of one.
            val cut = listOf(l.resources.map { it.uri }, l.prompts.map { it.name }).any { it.take(30).joinToString(", ").length > 3_900 }
            fun all(tools: List<AgentTool>) = tools.joinToString("\n\n") { if (cut && ("resource_read" in it.name || "prompt_get" in it.name)) it.name else face(it, args) }
            check("names of ${l.id} ${l.tools.map { it.name.take(20) }}", old.tools().map { it.name }, new.tools().map { it.name })
            check("${l.id} ${l.tools.map { it.name.take(20) }} only $only", all(old.tools()), all(new.tools()))
            check("sections of ${l.tools.map { it.name.take(20) }} only $only", old.sections(ENV), new.sections(ENV))
            check("status", old.status(), new.status())
            check("id", old.id, new.id)
        }
    }

    /** Names that fight for the same place: look-alikes, and plain names that equal a shortened one, also a longer one after the first clash. */
    @Test fun namesThatClashAreGivenTheSame() = compare("names") {
        val alike = listOf("tool.a", "tool/a", "tool a", "tool_a", "x".repeat(299) + "y", "x".repeat(300))
        for (server in servers) {
            var pool = alike
            repeat(3) { pool = (pool + ToolNames.of(server, pool).values.map { it.substringAfter("__") }).distinct() }
            repeat(150) {
                val tools = pool.filter { chance(40) }.shuffled(random).map { McpToolDescriptor(it, "", NO_ARGS) }
                val l = Listing(server, null, tools, emptyList(), emptyList())
                check(tools.map { it.name.takeLast(40) }, OldCapability(OldConnection(l.old), "x").tools().map { it.name }, McpClientCapability(McpConnection(l.new), "x").tools().map { it.name })
            }
        }
    }

    private fun result(): McpResult {
        val kinds = listOf("image", "audio", "file")
        val types = listOf("image/png", "IMAGE/PNG; charset=binary", "image/svg+xml", "image/jpg", "application/pdf", "image/webp ", "")
        return McpResult(
            listOf("", "ok", "a\nb", "é".repeat(30), "😀".repeat(40), "z".repeat(99), "z".repeat(100), "z".repeat(101), "z".repeat(5_000)).any1(), chance(30), random.nextLong(5),
            List(random.nextInt(4)) { McpAttachment(kinds.any1(), types.any1(), ByteArray(listOf(0, 1, 5 * 1024 * 1024, 5 * 1024 * 1024 + 1).any1())) },
        )
    }

    @Test fun resultsReachTheModelTheSame() = runBlocking {
        val d = Differences("result")
        repeat(500) {
            val r = result()
            val keeps = listOf("all", "text", "broken files").any1()
            val l = Listing("demo", null, listOf(McpToolDescriptor("t", "", NO_ARGS)), listOf(McpResourceDescriptor("u", "")), listOf(McpPromptDescriptor("p")), r)
            val saved = Pair(mutableListOf<String>(), mutableListOf<String>())
            val old = OldCapability(OldConnection(l.old, object : OldStore {
                override fun save(serverId: String, toolName: String, content: String) = "/$serverId/$toolName".also { saved.first += content }
                override fun saveBytes(serverId: String, toolName: String, bytes: ByteArray, mimeType: String) = keep(keeps, "/$serverId/$toolName/${bytes.size}/$mimeType")
            }, previewChars = 100, displayName = "Shop"), "mcp:demo")
            val new = McpClientCapability(McpConnection(l.new, object : McpResultStore {
                override fun save(serverId: String, toolName: String, content: String) = "/$serverId/$toolName".also { saved.second += content }
                override fun saveBytes(serverId: String, toolName: String, bytes: ByteArray, mimeType: String) = keep(keeps, "/$serverId/$toolName/${bytes.size}/$mimeType")
            }, previewChars = 100, displayName = "Shop"), "mcp:demo")
            val sees = chance(50)
            old.tools().zip(new.tools()).forEach { (o, n) ->
                val a = json(when { n.name.endsWith("read") -> """{"uri":"u"}"""; n.name.endsWith("get") -> """{"name":"p","arguments":{"a":1}}"""; else -> "{}" })
                d.check("${n.name} ${r.text.take(20)} ${r.attachments.map { it.mimeType }} $keeps", runTool(o, a, sees), runTool(n, a, sees))
            }
            d.check("saved", saved.first, saved.second)
        }
        d.report()
    }

    private fun keep(how: String, path: String): String? = when (how) {
        "all" -> path
        "text" -> null
        else -> error("full")
    }

    private suspend fun runTool(t: AgentTool, a: JsonObject, sees: Boolean): String {
        val ctx = toolContext(sees)
        val steps = mutableListOf<String>()
        ctx.onMcpCallStarted = { steps += "start $it"; { steps += "end" } }
        return outcome(t.execute(Args(t.def, a), ctx)) + ctx.mcpConnector + steps
    }

    // What a server may write into its answers.

    private val base64 = listOf("AAAA", "AA\\nAA", "iVBORw0KGgo=", "@@", "", "AAA", "_-8=", "data:image/png;base64,AAAA", "A")
    private val scalars = listOf("\"x\"", "\"\"", "5", "null", "true", "{\"a\":1}", "[1]", "\"two\\nlines\"")
    private fun fields(vararg names: String) = names.filter { chance(75) }.joinToString("") { n ->
        ",\"$n\":" + when (n) {
            "data", "blob" -> "\"${base64.any1()}\""
            "mimeType" -> listOf("\"image/png\"", "\"audio/wav\"", "\"text/plain\"", "null").any1()
            else -> scalars.any1()
        }
    }
    private fun part(): String = when (random.nextInt(9)) {
        0, 1, 2 -> """{"type":"text"${fields("text")}}"""
        3 -> """{"type":"image"${fields("mimeType", "data")}}"""
        4 -> """{"type":"audio"${fields("mimeType", "data")}}"""
        5 -> """{"type":"resource_link"${fields("uri", "name")}}"""
        6 -> """{"type":"resource","resource":{"z":1${fields("uri", "mimeType", listOf("text", "blob").any1())}}}"""
        7 -> """{"type":"resource"}"""
        else -> listOf("5", "null", "{}", """{"type":"new","text":"x"}""", "[]").any1()
    }
    private fun list(n: Int, item: () -> String) = List(random.nextInt(n)) { item() }.joinToString(",", "[", "]")

    /** Wanted: broken or empty base64 is a mark and no file. The old reader makes a file of whatever is left of it. */
    private fun oddFile(answer: String) = listOf("@@", "_-8=", "AAA", "A", "").any { "\"data\":\"$it\"" in answer || "\"blob\":\"$it\"" in answer } || "data:image" in answer

    /** Wanted: an empty text does not hide the structured content, and `null` is none. */
    private fun oddStructure(answer: String) = "\"structuredContent\"" in answer && ("\"text\":\"\"" in answer || "\"uri\":\"\"" in answer || "\"structuredContent\":null" in answer)

    /** Wanted: a server cannot pay itself back. */
    private fun oddCost(answer: String) = "\"costUnits\":-3" in answer

    @Test fun answersOfAServerAreReadTheSame() = runBlocking {
        val d = Differences("answer")
        WebServer().use { server ->
            val old = OldHttp.connect("demo", server.url, HTTP).getOrThrow()
            val new = HttpMcpEndpoint.connect("demo", server.url, HTTP).getOrThrow()
            suspend fun both(answer: String, how: Int) {
                server.answer = { WebServer.ok(it, answer) }
                val o = when (how) { 0 -> old.call("order", NO_ARGS); 1 -> old.readResource("u"); else -> old.getPrompt("p", NO_ARGS) }
                val n = when (how) { 0 -> new.call("order", NO_ARGS); 1 -> new.readResource("u"); else -> new.getPrompt("p", NO_ARGS) }
                d.check(answer, seen(o.text, o.isError, o.costUnits, o.attachments.map { Triple(it.kind, it.mimeType, it.bytes.toList()) }),
                    seen(n.text, n.isError, n.costUnits, n.attachments.map { Triple(it.kind, it.mimeType, it.bytes.toList()) }), wanted = oddFile(answer) || oddStructure(answer) || oddCost(answer) || how == 2 && oddPrompt(answer))
            }
            repeat(500) {
                both("""{"content":${list(5, ::part)}${if (chance(30)) ""","structuredContent":${scalars.any1()}""" else ""}${if (chance(30)) ""","isError":${listOf("true", "false", "\"true\"", "1", "null").any1()}""" else ""}${if (chance(30)) ""","_meta":{"costUnits":${listOf("7", "\"7\"", "-3", "1.5", "null").any1()}}""" else ""}}""", 0)
            }
            repeat(200) { both("""{"contents":${list(4) { listOf("""{"z":1${fields("uri", "mimeType", "text")}}""", """{"z":1${fields("uri", "mimeType", "blob")}}""", "3").any1() }}}""", 1) }
            repeat(250) {
                val message = { """{"z":1${if (chance(80)) ""","role":${listOf("\"user\"", "\"assistant\"", "null", "\"\"").any1()}""" else ""},"content":${if (chance(20)) list(3, ::part) else if (chance(10)) scalars.any1() else part()}}""" }
                both("""{"z":1${fields("description")},"messages":${list(4, message)}}""", 2)
            }
            old.close()
            new.close()
        }
        d.report()
    }

    /**
     * Wanted: a prompt shows links, lists of parts and plain texts too, and nothing for an empty part. The old reader drops the first three
     * and leaves an empty line with the role.
     */
    private fun oddPrompt(answer: String): Boolean = (json(answer)["messages"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().any { m ->
        val parts = when (val c = m["content"]) { is JsonObject -> listOf(c); else -> emptyList() }
        m["role"].toString() == "\"\"" || parts.isEmpty() || parts.any { p ->
            val o = p as? JsonObject ?: return@any true
            val inner = o["resource"] as? JsonObject ?: o
            fun has(key: String) = (inner[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.isNotEmpty() == true
            when (o["type"].toString()) { "\"text\"" -> !has("text"); "\"image\"", "\"audio\"" -> !has("mimeType"); "\"resource\"" -> !has("text") && !has("blob"); else -> true }
        }
    }

    private fun seen(vararg parts: Any?) = parts.toList().toString()

    @Test fun theHandshakeReadsTheSameLists() = runBlocking {
        val d = Differences("handshake")
        val names = listOf("\"a\"", "\"b\"", "5", "\"t.x\"")
        repeat(80) {
            val hello = """{"protocolVersion":"2025-06-18"${if (chance(80)) ""","capabilities":{${listOf("\"resources\":{}", "\"prompts\":{}", "\"resources\":{},\"prompts\":{}", "\"tools\":{}", "\"resources\":null").any1()}}""" else ""}${if (chance(80)) ""","serverInfo":{"name":${scalars.any1()}}""" else ""}${if (chance(60)) ""","instructions":${scalars.any1()}""" else ""}}"""
            val tool = { if (chance(10)) scalars.any1() else """{"name":${names.any1()}${fields("description", "inputSchema", "title")}${if (chance(50)) ""","annotations":{"readOnlyHint":${scalars.any1()},"destructiveHint":${listOf("true", "false", "\"true\"").any1()}}""" else ""}${if (chance(30)) ""","estimatedCostUnits":${listOf("3", "\"4\"", "null", "2.5").any1()}""" else ""}}""" }
            WebServer(hello, """{"tools":${list(6, tool)}}""").use { server ->
                server.answer = { g ->
                    WebServer.ok(g, when (g.asks) {
                        "resources/list" -> """{"resources":[{"uri":"u:1"${FIXED}},{"uri":"u:2","name":5,"description":null},7]}"""
                        "prompts/list" -> """{"prompts":[{"name":"p","arguments":[{"name":"a","required":true},{"name":"b","description":"d","required":"true"},4]},{"name":"q","arguments":{}}]}"""
                        else -> "{}"
                    })
                }
                val old = OldHttp.connect("demo", server.url, HTTP).getOrThrow()
                val oldGot = server.got.toList()
                server.got.clear()
                val new = HttpMcpEndpoint.connect("demo", server.url, HTTP).getOrThrow()
                val newGot = server.got.toList()
                d.check(hello, seen(old.serverName, old.instructions, old.tools().filter { it.name.isNotBlank() }, old.resources(), old.prompts()), seen(new.serverName, new.instructions, new.tools(), new.resources(), new.prompts()))
                d.check("wire", oldGot.map(::wire), newGot.map(::wire))
                old.close()
                new.close()
            }
        }
        d.report()
    }

    private fun wire(g: Got) = listOf(g.method, g.path, g.rpc, g.headers.filterKeys { it in setOf("accept", "content-type", "mcp-session-id", "mcp-protocol-version") }
        .mapValues { it.value.lowercase().substringBefore(';') }).toString()

    // The catalog.

    private val asset = RepoSources().findAsset("mcp/catalog.json").readText()

    @Test fun theShippedCatalogIsReadTheSame() {
        val old = OldParser.parse(asset)
        val new = McpCatalogParser.parse(asset)
        assertEquals(Json.encodeToString(OldCatalog.serializer(), old), Json.encodeToString(McpCatalog.serializer(), new))
        assertEquals(old.toString(), new.toString())
        assertEquals(old.toString(), OldParser.parseLenient(asset).toString())
        assertEquals(old.toString(), McpCatalogParser.parseLenient(asset).toString())
        assertEquals(OldCatalog.Empty.toString(), McpCatalog.Empty.toString())
        compare("preset") {
            old.presets.zip(new.presets).forEach { (o, n) ->
                repeat(10) {
                    val values = n.fields.filter { chance(90) }.associate { it.id to entered() }
                    // Wanted: a zero byte is refused everywhere, also in a header.
                    val zero = values.values.any { '\u0000' in it }
                    check("${n.id} $values", tried { OldResolver().resolve(o, values).toString() }, tried { McpPresetResolver().resolve(n, values).toString() }, zero)
                    check("${n.id} $values", tried { OldResolver().resolveStructure(o, values).toString() }, tried { McpPresetResolver().resolveStructure(n, values).toString() }, zero)
                }
            }
        }
    }

    private fun entered() = listOf("abc", "a b", " pad ", "é/ü?&=#%+*~'()!", "", "  ", "a\nb", "a\u0000b", "{{x}}", "$1\\", "😀").any1()

    private fun preset(): String {
        fun q(vararg s: String) = "\"${s.toList().any1()}\""
        val stdio = chance(40)
        val field = { """{"id":${q("a", "b", "c", "key")},"label":{"en":"L"},"secret":${chance(40)},"required":${chance(80)},"target":${q("bearer", "header", "env", "url", "argv", "query")},"name":${q("X_Key", "TOKEN", "", "", "Host", "Authorization", "no name")}}""" }
        return """{"id":${q("one", "two", "three", "one-1", "a.b", if (chance(20)) "a_b" else "one", if (chance(20)) "" else "two", if (chance(10)) "x y" else "three")},"name":"N","summary":{"en":"S"},"category":"c","officialSource":"https://x.example",""" +
            """"transport":${if (chance(4)) q("ws") else if (stdio) q("stdio") else q("streamable-http", "http-sse")},"auth":${q("none", "oauth", "fields", "fields", "fields", if (chance(10)) "basic" else "fields")}""" +
            (if (stdio && !chance(5)) ""","command":["npx","-y",${q("pkg@1.0.0", "--id={{a}}", "{{b}}", "x")}]""" else "") +
            (if (!stdio || chance(5)) ""","endpoint":${q("https://a.example/mcp", "https://a.example/{{a}}/mcp", "https://a.example/{{b}}?x={{c}}", "http://a.example/", "https://a.example/{{a}}", "")}""" else "") +
            (if (chance(60)) ""","fields":${list(3, field)}""" else "") +
            (if (stdio && chance(50) || chance(3)) ""","packageSpec":{"ecosystem":${q("npm", "pypi", "npm", "cargo")},"name":"pkg","version":${q("1.0.0", "1.0.0", "1.0.0", "1.2", "2025.1.3-beta.1", "^1.0", "latest", "", "1.x", "*", ">=1", "~1.2", "v1.0.0")},"source":"https://s.example"}""" else "") +
            (if (chance(15)) ""","headers":{${q("X-A", "Authorization", "host", "Accept", "MCP-Session-Id")}:"v"}""" else "") + "}"
    }

    @Test fun presetsAreAcceptedAndRefusedTheSame() = compare("catalog") {
        repeat(4_000) {
            val text = """{"formatVersion":1,"presets":[${preset()}]}"""
            val old = tried { OldParser.parse(text).toString() }
            val new = tried { McpCatalogParser.parse(text).toString() }
            val fault = if (new == "refused") Json.decodeFromString(McpCatalog.serializer(), text).presets.firstNotNullOfOrNull(PresetRules::fault) else null
            // Wanted: `1.x` is no exact version, and a secret cannot take the place of a header of the protocol either.
            val stricter = "\"version\":\"1.x\"" in text || fault.orEmpty().endsWith("used for header") && "\"Host\"" in text
            check("$text $fault " + runCatching { OldParser.parse(text) }.exceptionOrNull()?.message, old, new, stricter)
            if (new != "refused" && old != "refused") {
                val values = (McpCatalogParser.parse(text).presets[0].fields.map { it.id } + if (chance(3)) listOf("zz") else emptyList()).associateWith { entered() }
                check("$text $values", tried { OldResolver().resolve(OldParser.parse(text).presets[0], values).toString() }, tried { McpPresetResolver().resolve(McpCatalogParser.parse(text).presets[0], values).toString() }, values.values.any { '\u0000' in it || it.startsWith("{{") })
            }
        }
    }

    @Test fun lenientReadingKeepsTheSamePresets() = compare("lenient catalog") {
        repeat(400) {
            val text = """{"formatVersion":${if (chance(5)) 2 else 1},"presets":${list(6, ::preset)}${if (chance(3)) ",\"new\":1" else ""}}"""
            check(text, tried { OldParser.parseLenient(text).presets.map { it.toString() } }, tried { McpCatalogParser.parseLenient(text).presets.map { it.toString() } }, "1.x" in text || "\"Host\"" in text)
        }
    }

    @Test fun textsAreChosenTheSame() = compare("copy") {
        val tags = listOf("en", "de", "de-AT", "de_AT", "zh-Hans-CN", "zh", "fr", "", "default", "-", " en ", "DE")
        repeat(400) {
            val values = tags.filter { chance(30) }.associateWith { "text $it" }
            val tag = tags.any1()
            check("$tag $values", OldCopy(values).resolve(tag), McpCopy(values).resolve(tag))
        }
    }

    @Test fun savedLoginsAreReadableByBoth() {
        repeat(200) {
            fun text() = listOf(null, "", "a\"b", "é").any1()
            val new = McpOAuthTokens("t$it", text(), if (chance(50)) null else random.nextLong(), "c", text(), "https://x/token", text())
            val old = OldTokens(new.accessToken, new.refreshToken, new.expiresAtMs, new.clientId, new.clientSecret, new.tokenEndpoint, new.resource)
            for (json in listOf(Json, Json { encodeDefaults = true })) {
                assertEquals(json.encodeToString(OldTokens.serializer(), old), json.encodeToString(McpOAuthTokens.serializer(), new))
                assertEquals(new, json.decodeFromString(McpOAuthTokens.serializer(), json.encodeToString(OldTokens.serializer(), old)))
                assertEquals(old, json.decodeFromString(OldTokens.serializer(), json.encodeToString(McpOAuthTokens.serializer(), new)))
            }
            val now = (new.expiresAtMs ?: 0) - random.nextLong(120_000)
            if (new.expiresAtMs == null || new.expiresAtMs in -1_000_000_000_000..1_000_000_000_000) assertEquals(old.isFresh(now), new.isFresh(now))
        }
    }

    private companion object {
        const val FIXED = ""","name":"N","description":"D","mimeType":"m""""
        val HTTP = OkHttpClient()
        val ENV = PromptEnv(emptySet(), inlineScreen = false)
    }
}
