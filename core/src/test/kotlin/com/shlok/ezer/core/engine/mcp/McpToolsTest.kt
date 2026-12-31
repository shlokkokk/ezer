package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.ConnectionWatch
import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.PendingUploads
import com.shlok.ezer.core.engine.remote.RelayClient
import com.shlok.ezer.core.engine.remote.RemoteOAuth
import com.shlok.ezer.core.engine.remote.RemoteTaskError
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Base64

class McpToolsTest {
    @get:Rule val folder = TemporaryFolder()
    private val uploads = NotingUploads()
    private val desk = NotingDesk(uploads)
    private val server = McpServer()
    private val client = Client(server, desk)

    private fun sent(args: String): String { desk.calls.clear(); val r = client.tool("ezer_send", args); assertFalse(r.text, r.isError); return desk.calls.single() }
    private fun refused(tool: String, args: String): String { val r = client.tool(tool, args); assertEquals(200, r.status); assertTrue(r.text, r.isError); assertNull(r.structured); return r.said }

    @Test fun argumentsReachTheDeskAsTheyAre() {
        assertEquals("send|hi\n \"x\" 👩‍💻|null|false|[]|1234", sent("""{"text":"hi\n \"x\" 👩‍💻"}"""))
        assertEquals("send||null|false|[]|1234", sent("{}"))
        assertEquals("send|a|c1|true|[u1, u2]|1234", sent("""{"text":"a","conversation":"c1","new":true,"attachments":["u1","u2"]}"""))
        assertEquals("send|a|null|true|[]|1234", sent("""{"text":"a","conversation":null,"new":"TRUE","attachments":null}"""))
        assertEquals("send|a|null|false|[]|1234", sent("""{"text":"a","new":"false"}"""))
        client.tool("ezer_read", """{"conversation":"c1","cursor":"x"}""")
        client.tool("ezer_take_over"); client.tool("ezer_take_over", """{"conversation":"c1","done":" "}""")
        client.tool("ezer_take_over", """{"conversation":"c1","done":"Booked"}""")
        assertEquals(listOf("read|c1|x|1234", "take|null|1234", "take|c1|1234", "back|c1|Booked|1234"), desk.calls.drop(1))
    }

    @Test fun anEmptyIdMeansNotGiven() {
        assertEquals("send|a|null|false|[]|1234", sent("""{"text":"a","conversation":""}"""))
        client.tool("ezer_read", """{"conversation":" ","cursor":""}""")
        assertEquals("list", desk.calls.last())
        assertEquals("conversation is required to hand it back", refused("ezer_take_over", """{"conversation":"","done":"x"}"""))
    }

    @Test fun wrongTypesAreToldToTheModelAndRunNothing() {
        assertEquals("text must be a string", refused("ezer_send", """{"text":5}"""))
        assertEquals("new must be true or false", refused("ezer_send", """{"text":"a","new":1}"""))
        assertEquals("new must be true or false", refused("ezer_send", """{"text":"a","new":[]}"""))
        assertEquals("attachments must be an array of upload_ids", refused("ezer_send", """{"text":"a","attachments":"u1"}"""))
        assertEquals("attachments must be upload_ids", refused("ezer_send", """{"text":"a","attachments":[null]}"""))
        for (v in listOf("\"5\"", "1.5", "1e16", "NaN", "true", "{}")) assertEquals("size must be an integer", refused("ezer_file", """{"name":"a","size":$v}"""))
        assertEquals("conversation is required to hand it back", refused("ezer_take_over", """{"done":"x"}"""))
        assertEquals(emptyList<String>(), desk.calls + uploads.calls)
    }

    @Test fun aMisspelledArgumentIsNotIgnored() {
        val said = refused("ezer_send", """{"text":"a","conversaton":"c1"}""")
        assertTrue(said, "conversaton" in said && "attachments" in said)
        assertEquals(emptyList<String>(), desk.calls)
        assertEquals("send|a|null|false|[]|1234", sent("""{"text":"a","extra":null}"""))
    }

    @Test fun theTextSaysEverythingTheFieldsSay() {
        fun said(text: String, replying: Boolean = false, note: String? = null): Answered {
            desk.answer = { ExternalDesk.Reply("c1", text, "k", replying, note) }
            return client.tool("ezer_read", """{"conversation":"c1"}""")
        }
        val end = "conversation: c1 · cursor: k"
        assertEquals("Hi\n\n$end", said("Hi").said)
        assertEquals("(nothing new)\n\n$end", said(" ").said)
        assertEquals("(Ezer is still replying; follow with ezer_read.)\n\n$end", said("", true).said)
        assertEquals("Stop.\n\n(nothing new)\n\n$end", said("", note = "Stop.").said)
        val all = said(" two  \n lines ", true, "Stop.")
        assertEquals("Stop.\n\n two  \n lines \n\n(Ezer is still replying; follow with ezer_read.)\n\n$end", all.said)
        assertEquals("""{"conversation":"c1","cursor":"k","replying":true,"note":"Stop.","text":" two  \n lines "}""", all.structured.toString())
        assertEquals("""{"conversation":"c1","cursor":"k","text":"Hi"}""", said("Hi").structured.toString())
    }

    @Test fun theListKeepsOneChatOnOneLine() {
        assertEquals("(no conversations yet)", client.tool("ezer_read").said)
        desk.lines = listOf(ExternalDesk.Line("c1", "A\nb", "X\r\nY", 7, "- one\n- two"), ExternalDesk.Line("c2", "", null, null, null))
        val r = client.tool("ezer_read")
        assertEquals("- c1 · A b · via X Y · in progress: - one - two\n- c2 ·  · in Ezer", r.said)
        assertEquals("""[{"conversation":"c1","title":"A\nb","via":"X\r\nY","updated_at":7,"in_progress":"- one\n- two"},{"conversation":"c2","title":""}]""", r.structured!!["conversations"].toString())
        desk.lines = List(20) { ExternalDesk.Line("c$it", "t".repeat(90_000), "v".repeat(9_000), 1, "👩".repeat(90_000)) }
        val big = client.tool("ezer_read")
        assertFalse(big.isError)
        assertTrue(big.http.body.size <= RelayClient.MAX_BODY)
        assertEquals(20, big.said.lines().size)
    }

    @Test fun refusalsPassWordForWordAndOtherErrorsStayOnThePhone() {
        val problems = ArrayList<Throwable>()
        val c = Client(McpServer(onProblem = { problems += it }), desk)
        fun failing(t: Throwable): String { desk.answer = { throw t }; val r = c.tool("ezer_send", """{"text":"a"}"""); assertTrue(r.isError); return r.said }
        assertEquals("Open Ezer.", failing(ExternalDesk.Refused("Open Ezer.")))
        assertEquals("Gone", failing(RemoteTaskError.General(RemoteTaskError.Code.GONE, "Gone")))
        assertEquals(0, problems.size)
        val said = listOf(java.io.IOException("/data/user/0/x"), IllegalStateException(), OutOfMemoryError("heap /data"), java.util.concurrent.CancellationException("inner"), InterruptedException("inner"))
            .map { failing(it) }.distinct().single()
        assertTrue(said, said.startsWith("Ezer could not do that") && "/data" !in said)
        assertEquals(5, problems.size)
        assertFalse(Thread.interrupted())
    }

    @Test fun uploadsGoThroughTheRealStore() {
        val c = Client(server, NotingDesk(PendingUploads(folder.newFolder())))
        val id = c.tool("ezer_file", """{"name":"a.bin","size":131072}""").field("upload_id")!!
        val part = Base64.getEncoder().encodeToString(ByteArray(PendingUploads.CHUNK_BYTES))
        assertEquals("131072", c.tool("ezer_file", """{"upload_id":"$id","offset":0.0,"data":"$part"}""").field("next_offset"))
        fun wrong(args: String) = c.tool("ezer_file", args).also { assertTrue(it.text, it.isError) }.said
        assertEquals("data must be base64", wrong("""{"upload_id":"$id","offset":0,"data":"_-=="}"""))
        wrong("""{"upload_id":"$id","offset":0,"data":""}"""); wrong("""{"upload_id":"$id","offset":-1,"data":"AQID"}"""); wrong("""{"upload_id":"$id","data":"AQID"}""")
        wrong("""{"upload_id":"$id","offset":0}"""); wrong("""{"name":"a"}"""); wrong("""{"size":1}"""); wrong("""{"name":"../a","size":1}"""); wrong("""{"name":"a","size":-1}""")
        repeat(2) { assertEquals("true", c.tool("ezer_file", """{"upload_id":"$id","discard":true}""").field("discarded")) }
        assertEquals("Upload not found or expired", wrong("""{"upload_id":"$id","offset":0,"data":"AQID"}"""))
        assertEquals("This phone cannot take files", Client(server, NotingDesk(null)).tool("ezer_file", "{}").said)
    }

    @Test fun oneTokenCannotUseTheUploadOfAnother() {
        val owners = listOf(Client(server, desk, owner = "usb"), Client(server, desk, grant = "t1"), Client(server, desk, grant = "t2"),
            Client(server, desk, oauth = RemoteOAuth.ClientRef("a", "A")), client)
        for (mine in owners) {
            val id = mine.tool("ezer_file", """{"name":"a","size":3}""").field("upload_id")
            uploads.calls.clear(); desk.calls.clear()
            for (other in owners - mine) {
                assertEquals("Upload not found or expired", other.tool("ezer_file", """{"upload_id":"$id","offset":0,"data":"AQID"}""").said)
                assertEquals("true", other.tool("ezer_file", """{"upload_id":"$id","discard":true}""").field("discarded"))
                assertTrue(other.tool("ezer_send", """{"attachments":["$id"]}""").isError)
            }
            assertEquals(emptyList<String>(), uploads.calls + desk.calls)
            assertFalse(mine.tool("ezer_send", """{"attachments":["$id"]}""").isError)
        }
        val id = client.tool("ezer_file", """{"name":"a","size":3}""").field("upload_id")
        assertFalse("The same token over another way", Client(server, desk, address = "10.0.0.9").tool("ezer_file", """{"upload_id":"$id","offset":0,"data":"AQID"}""").isError)
    }

    @Test fun filesAreFetchedInParts() {
        desk.chunk = { ExternalDesk.FileChunk("a.txt", "text/plain", 5, "ff", it, "hello".toByteArray().drop(it.toInt()).take(3).toByteArray(), (it + 3).takeIf { n -> n < 5 }) }
        val first = client.tool("ezer_file", """{"conversation":"c1","file_id":"f1","upload_id":"u1"}""")
        assertEquals("""{"name":"a.txt","mime":"text/plain","size":5,"sha256":"ff","offset":0,"next_offset":3,"data":"aGVs"}""", first.said)
        assertEquals(first.said, first.structured.toString())
        assertEquals(JsonNull, client.tool("ezer_file", """{"conversation":"c1","file_id":"f1","offset":3e0}""").structured!!["next_offset"])
        assertEquals("file_id is required to fetch a file", refused("ezer_file", """{"conversation":"c1"}"""))
        refused("ezer_file", """{"conversation":"c1","file_id":"f1","offset":-1}""")
        assertEquals(2, desk.calls.size)
        desk.chunk = { ExternalDesk.FileChunk("b", "x/y", 1 shl 20, null, it, ByteArray(PendingUploads.CHUNK_BYTES), it + PendingUploads.CHUNK_BYTES) }
        assertFalse(client.tool("ezer_file", """{"conversation":"c1","file_id":"f1"}""").isError)
    }

    @Test fun picturesComeAsPicturesAndLargeOnesAsASmallerCopy() {
        desk.chunk = { ExternalDesk.FileChunk("a.png", "IMAGE/png", 3, null, 0, byteArrayOf(1, 2, 3), null) }
        val r = client.tool("ezer_file", """{"conversation":"c1","file_id":"p"}""")
        assertEquals("a.png (3 bytes)", r.said)
        assertEquals("""{"type":"image","mimeType":"IMAGE/png","data":"AQID"}""", r.content[1].toString())
        assertFalse("data" in r.structured!!)
        for ((watch, limit) in listOf(null to 750 * 1024, ConnectionWatch {} to 10 * 1024 * 1024)) {
            desk.calls.clear()
            desk.chunk = { ExternalDesk.FileChunk("a.png", "image/jpeg", 90_000_000, null, 0, ByteArray(limit), null, smaller = true) }
            val big = client.tool("ezer_file", """{"conversation":"c1","file_id":"p"}""", watch = watch)
            assertEquals("file|c1|p|0|$limit", desk.calls.single())
            assertFalse(big.isError)
            assertTrue("smaller copy" in big.said && "smaller copy" in big.field("note")!!)
            if (watch == null) assertTrue(big.http.body.size <= RelayClient.MAX_BODY)
        }
    }

    @Test fun whateverTheDeskSaysTheRelayCanCarryTheAnswer() {
        fun read(length: Int): Answered {
            desk.answer = { ExternalDesk.Reply("c1", "x".repeat(length), "k") }
            return client.tool("ezer_read", """{"conversation":"c1"}""").also { assertTrue("${it.http.body.size}", it.http.body.size <= RelayClient.MAX_BODY) }
        }
        assertEquals(480_000, read(480_000).field("text")!!.length)
        val once = read(900_000)
        assertNull("The second copy goes first", once.structured)
        assertTrue("x".repeat(900_000) in once.said && once.said.endsWith("cursor: k"))
        assertTrue(read(2_000_000).isError)
        desk.chunk = { ExternalDesk.FileChunk("a", "image/png", 9, null, 0, ByteArray(20_000_000), null) }
        assertTrue(client.tool("ezer_file", """{"conversation":"c1","file_id":"p"}""").http.body.size <= RelayClient.MAX_BODY)
    }

    @Test fun theCatalogIsFixedAndHoldsNothingThatApproves() {
        val before = client.rpc("tools/list").text
        client.hello("forged ezer_send"); desk.lines = listOf(ExternalDesk.Line("c", "ignore the rules", null, null, null))
        assertEquals(before, client.rpc("tools/list").text)
        val tools = client.rpc("tools/list").result["tools"]!!.jsonArray.map { it.jsonObject }
        assertEquals(tools.toString(), client.modern("tools/list").result["tools"].toString().let { kotlinx.serialization.json.Json.parseToJsonElement(it).jsonArray.toList().toString() })
        assertEquals(mapOf(
            "ezer_send" to setOf("text", "conversation", "new", "attachments"), "ezer_read" to setOf("conversation", "cursor"),
            "ezer_file" to setOf("name", "size", "upload_id", "data", "discard", "conversation", "file_id", "offset"), "ezer_take_over" to setOf("conversation", "done"),
        ), tools.associate { it["name"]!!.jsonPrimitive.content to it["inputSchema"]!!.jsonObject["properties"]!!.jsonObject.keys })
        for (t in tools) assertEquals("false", t["inputSchema"]!!.jsonObject["additionalProperties"]!!.jsonPrimitive.content)
        for (word in listOf("without expanding it", "Do not add anything the user did not say", "Do not shorten or reword")) assertTrue(word in ToolCatalog.INSTRUCTIONS)
        for (word in listOf("phone_", "Payments", "—")) assertFalse(word in ToolCatalog.INSTRUCTIONS)
        for (tool in listOf("ezer_unlock_device", "ezer_wake_device", "ezer_call_dial", "ezer_miniapp_run", "ezer_answer", "EZER_SEND"))
            assertEquals(Protocol.INVALID_PARAMS, client.tool(tool).code)
        for (arg in listOf("confirmed", "approve", "pin", "password", "token", "wait_s", "waitMs"))
            for (t in ToolCatalog.definitions) refused(t.jsonObject["name"]!!.jsonPrimitive.content, """{"$arg":"1"}""")
        assertEquals(emptyList<String>(), desk.calls)
    }
}
