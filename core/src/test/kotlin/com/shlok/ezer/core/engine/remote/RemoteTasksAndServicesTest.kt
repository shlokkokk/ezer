package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.miniapp.InstallResult
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.PageCaller
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSummary
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

class RemoteTasksAndServicesTest {
    @get:Rule val tmp = TemporaryFolder()

    private class MemoryTasks(override val fileAccess: RemoteTaskFiles? = null) : RemoteTasks {
        val map = LinkedHashMap<String, RemoteTask>()
        val counter = AtomicInteger(0)

        override fun start(goal: String, conversation: String?, requestId: String?, attachments: List<String>): StartOutcome {
            val id = "task-${counter.incrementAndGet()}"
            val t = RemoteTask(id, conversation ?: "c1", goal, 1_000L, TaskState.Running(1, "working"))
            map[id] = t
            return StartOutcome.Started(t)
        }

        override fun get(id: String): RemoteTask? = map[id]
        override fun list(limit: Int): List<RemoteTask> = map.values.toList().take(limit)
        override fun answer(id: String, text: String): Boolean = map[id]?.state is TaskState.WaitingInput
        override fun steer(id: String, text: String): String? = if (map[id]?.state is TaskState.Running) "steer-1" else null
        override fun cancel(id: String): Boolean {
            val cur = map[id] ?: return false
            map[id] = cur.copy(state = TaskState.Cancelled)
            return true
        }
    }

    @Test
    fun taskApiValidationAndOddCases() {
        val tasks = MemoryTasks()
        val api = RemoteTaskApi(RemoteTaskService(tasks), "1.0")
        val lo = InetAddress.getByName("127.0.0.1")

        // Odd case: request_id: null rejected with 400
        val nullReqId = api.handle(HttpRequest(
            "POST", "/api/v1/tasks",
            mapOf("Content-Type" to "application/json"),
            """{"goal":"hi","request_id":null}""".toByteArray(), lo,
        ))
        assertEquals(400, nullReqId.status)

        // Blank goal with no attachments rejected with 400
        val blankGoal = api.handle(HttpRequest(
            "POST", "/api/v1/tasks",
            mapOf("Content-Type" to "application/json"),
            """{"goal":"   "}""".toByteArray(), lo,
        ))
        assertEquals(400, blankGoal.status)

        // Start task
        val started = api.handle(HttpRequest(
            "POST", "/api/v1/tasks",
            mapOf("Content-Type" to "application/json"),
            """{"goal":"check weather"}""".toByteArray(), lo,
        ))
        assertEquals(201, started.status)
        val taskId = Json.parseToJsonElement(started.body.toString(Charsets.UTF_8))
            .jsonObject["task_id"]!!.jsonPrimitive.content

        // Cancel active -> 202 accepted: true
        val c1 = api.handle(HttpRequest(
            "POST", "/api/v1/tasks/$taskId/cancel",
            mapOf("Content-Type" to "application/json"),
            "{}".toByteArray(), lo,
        ))
        assertEquals(202, c1.status)
        assertTrue(c1.body.toString(Charsets.UTF_8).contains(""""accepted":true"""))

        // Cancel already finished -> 200 accepted: false with status
        val c2 = api.handle(HttpRequest(
            "POST", "/api/v1/tasks/$taskId/cancel",
            mapOf("Content-Type" to "application/json"),
            "{}".toByteArray(), lo,
        ))
        assertEquals(200, c2.status)
        assertTrue(c2.body.toString(Charsets.UTF_8).contains(""""status":"cancelled""""))

        // Steer non-running -> 409
        val st = api.handle(HttpRequest(
            "POST", "/api/v1/tasks/$taskId/steer",
            mapOf("Content-Type" to "application/json"),
            """{"message":"hurry"}""".toByteArray(), lo,
        ))
        assertEquals(409, st.status)

        // Duplicate query parameter rejected with 400
        val dupQ = api.handle(HttpRequest("GET", "/api/v1/tasks", emptyMap(), ByteArray(0), lo, query = "limit=1&limit=2"))
        assertEquals(400, dupQ.status)
    }

    @Test
    fun waitUsesMonotonicClockAndReturnsChangedFalseOnVanish() = runBlocking {
        val tasks = MemoryTasks()
        tasks.start("g", RemoteTaskService.newConversation())
        var calls = 0
        val svc = RemoteTaskService(tasks, pollMs = 5L, monotonicMs = {
            calls++
            if (calls <= 2) 10_000L else 20_000L
        })
        val taskId = "task-1"
        val res = svc.wait(taskId, timeoutS = 1)
        assertFalse(res.changed)
        assertEquals(taskId, res.task.id)
        tasks.map.remove(taskId)
        val missing = runCatching { svc.wait(taskId, timeoutS = 1) }.exceptionOrNull()
        assertTrue(missing is RemoteTaskError.NoSuchTask)
    }

    @Test
    fun exportChunkCachesSerializationAndRedactsSecrets() {
        val loads = AtomicInteger(0)
        val src = object : RunExportSource {
            override fun load(id: String): RunExportLookup {
                loads.incrementAndGet()
                return RunExportLookup.Found(RunExportRecord(
                    taskId = id,
                    conversationId = "c1",
                    runId = "20261225-010203-abc123",
                    summary = RunSummary(
                        id = "20261225-010203-abc123",
                        startedAtMs = 1L,
                        endedAtMs = 2L,
                        goal = "use key sk-1234567890abcdefghijklmnop",
                    ),
                    events = listOf(RunEvent.Media(atMs = 3L, mediaId = 1, step = 1, place = "screen")),
                ))
            }
        }
        val svc = RemoteTaskService(MemoryTasks(), records = src)
        val ch1 = svc.exportChunk("t1", jsonl = true, offset = 0L)
        val ch2 = svc.exportChunk("t1", jsonl = true, offset = 0L)
        assertEquals(1, loads.get())
        assertEquals(ch1.sha256, ch2.sha256)
        val text = ch1.chunk.bytes.toString(Charsets.UTF_8)
        assertFalse(text.contains("sk-1234567890abcdefghijklmnop"))
        assertTrue(text.contains(""""includesScreenshots":false"""))
        assertTrue(text.contains(""""type":"media""""))
    }

    @Test
    fun pendingUploadsOwnerIsolationExpiryAndRestartWipe() {
        val dir = tmp.newFolder("uploads")
        File(dir, "stale-file").writeText("old")
        var now = 1_000L
        val uploads = PendingUploads(dir, now = { now })
        // Restart wiped stale files
        assertEquals(0, dir.listFiles()?.size ?: 0)

        val ownerA = uploads.scope("a")
        val ownerB = uploads.scope("b")
        val id = ownerA.create("note.txt", 5L)

        // Wrong owner cannot append or consume or discard
        assertEquals(RemoteTaskError.Code.NOT_FOUND, (runCatching {
            ownerB.append(id, 0L, "hello".toByteArray())
        }.exceptionOrNull() as RemoteTaskError).code)
        ownerB.discard(id)

        // Incomplete upload cannot be consumed
        assertEquals(RemoteTaskError.Code.CONFLICT, (runCatching {
            ownerA.consume(listOf(id)) { it }
        }.exceptionOrNull() as RemoteTaskError).code)

        assertEquals(5L, ownerA.append(id, 0L, "hello".toByteArray()))

        // Consume deletes staging file even when block throws
        val capturedFile = mutableListOf<File>()
        runCatching {
            ownerA.consume(listOf(id)) { list ->
                capturedFile.add(list[0].path)
                throw IllegalStateException("boom")
            }
        }
        assertEquals(1, capturedFile.size)
        assertFalse(capturedFile[0].exists())

        // Double consume fails
        assertEquals(RemoteTaskError.Code.NOT_FOUND, (runCatching {
            ownerA.consume(listOf(id)) { it }
        }.exceptionOrNull() as RemoteTaskError).code)

        // Expiry
        val id2 = ownerA.create("exp.txt", 2L)
        now += PendingUploads.EXPIRY_MS + 1L
        assertEquals(RemoteTaskError.Code.NOT_FOUND, (runCatching {
            ownerA.append(id2, 0L, "hi".toByteArray())
        }.exceptionOrNull() as RemoteTaskError).code)
    }

    @Test
    fun handoversBug3EvictsIntoReturnedAndSingleHolder() {
        val file = File(tmp.root, "handover.json")
        val h = Handovers(file)
        for (i in 1..(Handovers.MAX + 1)) {
            h.take("conv-$i", "key-$i", "Label $i", nowMs = i.toLong())
        }
        assertEquals(Handovers.MAX, h.state.value.held.size)
        assertFalse(h.held("conv-1"))
        // Bug 3 fix: evicted holder is moved into returned so lost() returns true once.
        assertTrue(h.lost("conv-1", "key-1"))
        assertFalse(h.lost("conv-1", "key-1"))

        // Reload survives restart and ignores malformed JSON
        val h2 = Handovers(file)
        assertEquals(Handovers.MAX, h2.state.value.held.size)
        file.writeText("{not-json")
        val h3 = Handovers(file)
        assertTrue(h3.state.value.held.isEmpty())
    }

    @Test
    fun clientHoldsCapsAt256AndLearnsBackoff() {
        val file = File(tmp.root, "holds.json")
        val ch = ClientHolds(file)
        for (i in 0 until 300) {
            ch.gaveUp("k-$i", 8_000L)
        }
        val persisted = Json.parseToJsonElement(file.readText()).jsonObject
        assertEquals(256, persisted.size)
        assertEquals(6_000L, ch.holdMs("k-299"))
        ch.waited("k-299", 6_000L)
        assertTrue(ch.holdMs("k-299") > 6_000L)

        // Evicted key (k-0) must have lost its old Limit entry too (fresh needed = 1).
        ch.gaveUp("k-0", 8_000L)
        ch.waited("k-0", 6_000L)
        assertTrue(ch.holdMs("k-0") > 6_000L)
    }

    @Test
    fun remoteTaskLogRedactsAndHandlesSurrogateClipping() {
        val file = File(tmp.root, RemoteTaskLog.FILE)
        val log = RemoteTaskLog(file, max = 3, clock = { 42L })
        log.record(RemoteTransport.Network, "192.168.1.5", "key sk-1234567890abcdefghijklmnop done", "t1")
        log.record(RemoteTransport.Network, "192.168.1.5", "key sk-1234567890abcdefghijklmnop done", "t1")
        assertEquals(1, log.list().size)
        assertFalse(log.list()[0].summary.contains("sk-1234567890abcdefghijklmnop"))

        // Emoji surrogate pair never split
        val emojis = "😀".repeat(20)
        val clipped = RemoteText.clip(emojis, 3)
        assertTrue(clipped.truncated)
        assertTrue(clipped.text.endsWith("…"))
        assertFalse(Character.isHighSurrogate(clipped.text[clipped.text.length - 2]))
    }

    @Test
    fun miniAppToolsBug12RejectsInvalidBase64() = runBlocking {
        val port = object : MiniAppPort {
            override fun list(): List<IndexApp> = emptyList()
            override fun card(id: String): String? = null
            override fun file(id: String, path: String): String? = null
            override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult =
                ActionResult.Rows(emptyList(), emptyList(), 0)
            override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult =
                ActionResult.Wrote(1L, "insert", emptyList())
            override fun undo(id: String, batch: Long, source: String): ActionResult = ActionResult.Wrote(1L, "undo", emptyList())
            override fun batchOf(id: String, table: String, row: Long): Long? = null
            override suspend fun save(req: SaveRequest): SaveOutcome = SaveOutcome.Invalid(emptyList())
            override fun boundTo(conversationId: String): String? = null
            override fun signals(id: String, signals: Set<String>) {}
        }
        val tools = MiniAppTools(port) {
            InstallResult(SaveOutcome.Invalid(emptyList()))
        }
        val ex = runCatching {
            tools.call(MiniAppTools.IMPORT, buildJsonObject { put("package", "!!!not-base64$$$") })
        }.exceptionOrNull()
        assertTrue(ex is RemoteToolError)

        val exManifest = runCatching {
            tools.call(MiniAppTools.SAVE, buildJsonObject {
                put("note", "save")
                put("manifest", "not-an-object")
            })
        }.exceptionOrNull()
        assertTrue(exManifest is RemoteToolError)

        val exFile = runCatching {
            tools.call(MiniAppTools.SAVE, buildJsonObject {
                put("note", "save")
                put("files", kotlinx.serialization.json.buildJsonArray { add(JsonPrimitive("bad")) })
            })
        }.exceptionOrNull()
        assertTrue(exFile is RemoteToolError)
    }

    @Test
    fun endpointsShareExportCacheAcrossChunkRequests() {
        val loads = AtomicInteger(0)
        val src = object : RunExportSource {
            override fun load(id: String): RunExportLookup {
                loads.incrementAndGet()
                return RunExportLookup.Found(RunExportRecord(
                    taskId = id,
                    conversationId = "c1",
                    runId = "20261225-010203-abc123",
                    summary = RunSummary(id = "20261225-010203-abc123", startedAtMs = 1L, endedAtMs = 2L, goal = "ok"),
                    events = emptyList(),
                ))
            }
        }
        val endpoints = RemoteEndpoints(MemoryTasks(), "1.0", records = src)
        val lo = InetAddress.getByName("127.0.0.1")
        val r1 = endpoints.handle(HttpRequest("GET", "/api/v1/tasks/t1/export", emptyMap(), ByteArray(0), lo, query = "events=jsonl&offset=0", accessOwner = "net"))
        val r2 = endpoints.handle(HttpRequest("GET", "/api/v1/tasks/t1/export", emptyMap(), ByteArray(0), lo, query = "events=jsonl&offset=0", accessOwner = "net"))
        assertEquals(200, r1.status)
        assertEquals(200, r2.status)
        assertEquals(1, loads.get())
    }

    @Test
    fun answerAndSteerRefuseWaitingTakeoverAndWaitingConfirmation() {
        val tasks = MemoryTasks()
        val takeoverId = "task-takeover"
        val confirmId = "task-confirm"
        val conv = RemoteTaskService.newConversation()
        tasks.map[takeoverId] = RemoteTask(
            takeoverId, conv, "pay bill", 1_000L,
            TaskState.WaitingTakeover(reason = "payment", message = "finish on phone"),
        )
        tasks.map[confirmId] = RemoteTask(
            confirmId, conv, "send money", 1_000L,
            TaskState.WaitingConfirmation(
                ConfirmationRequest(IrrevAction.pay, "Merchant", "Pay $10", "$10", "Bank"),
            ),
        )
        val svc = RemoteTaskService(tasks)
        val api = RemoteTaskApi(svc, "1.0")
        val lo = InetAddress.getByName("127.0.0.1")

        for (id in listOf(takeoverId, confirmId)) {
            assertTrue(runCatching { svc.answer(id, "yes") }.exceptionOrNull() is RemoteTaskError.NeedsPhone)
            assertTrue(runCatching { svc.steer(id, "go ahead") }.exceptionOrNull() is RemoteTaskError.NeedsPhone)

            val ansResp = api.handle(HttpRequest(
                "POST", "/api/v1/tasks/$id/answer",
                mapOf("Content-Type" to "application/json"),
                """{"answer":"yes"}""".toByteArray(), lo,
            ))
            assertEquals(409, ansResp.status)

            val steerResp = api.handle(HttpRequest(
                "POST", "/api/v1/tasks/$id/steer",
                mapOf("Content-Type" to "application/json"),
                """{"message":"go ahead"}""".toByteArray(), lo,
            ))
            assertEquals(409, steerResp.status)
        }
    }

    @Test
    fun pendingUploadsConsumeRejectsWrongOwnerExpiredAndDuplicateIds() {
        val dir = tmp.newFolder("uploads-consume")
        var now = 1_000L
        val uploads = PendingUploads(dir, now = { now })
        val ownerA = uploads.scope("owner-a")
        val ownerB = uploads.scope("owner-b")

        val id = ownerA.create("a.txt", 3L)
        assertEquals(3L, ownerA.append(id, 0L, "abc".toByteArray()))

        // Duplicate IDs in same list -> INVALID_ARGUMENT
        val dupErr = runCatching { ownerA.consume(listOf(id, id)) { it } }.exceptionOrNull() as? RemoteTaskError
        assertEquals(RemoteTaskError.Code.INVALID_ARGUMENT, dupErr?.code)

        // Wrong owner -> NOT_FOUND
        val wrongOwnerErr = runCatching { ownerB.consume(listOf(id)) { it } }.exceptionOrNull() as? RemoteTaskError
        assertEquals(RemoteTaskError.Code.NOT_FOUND, wrongOwnerErr?.code)

        // Expired upload -> NOT_FOUND
        now += PendingUploads.EXPIRY_MS + 1L
        val expiredErr = runCatching { ownerA.consume(listOf(id)) { it } }.exceptionOrNull() as? RemoteTaskError
        assertEquals(RemoteTaskError.Code.NOT_FOUND, expiredErr?.code)
    }

    @Test
    fun runRecordExportRedactsPageDataKeysAndDoesNotCachePartial() {
        val secret = "sk-1234567890abcdefghijklmnop"
        val raw = buildJsonObject {
            put("argsJson", """{"token":"$secret","ok":"yes"}""")
            put("resultJson", """{"password":"my-super-secret-password"}""")
            put("detailJson", """{"url":"https://example.com/?api_key=$secret"}""")
        }
        val redacted = RunRecordExport.redact(raw).jsonObject
        for (key in listOf("argsJson", "resultJson", "detailJson")) {
            val v = redacted[key]!!.jsonPrimitive.content
            assertFalse("$key leaked secret", v.contains(secret))
            assertFalse("$key leaked password", v.contains("my-super-secret-password"))
        }

        // Partial run (endedAtMs == null, no TaskEnded) must not be cached.
        val loads = AtomicInteger(0)
        val src = object : RunExportSource {
            override fun load(id: String): RunExportLookup {
                loads.incrementAndGet()
                return RunExportLookup.Found(RunExportRecord(
                    taskId = id,
                    conversationId = "c1",
                    runId = "20261225-010203-abc123",
                    summary = RunSummary(id = "20261225-010203-abc123", startedAtMs = 1L, endedAtMs = null, goal = "running"),
                    events = emptyList(),
                ))
            }
        }
        val svc = RemoteTaskService(MemoryTasks(), records = src)
        val c1 = svc.exportChunk("p1", jsonl = true, offset = 0L)
        val c2 = svc.exportChunk("p1", jsonl = true, offset = 0L)
        assertEquals(2, loads.get())
        assertTrue(c1.chunk.bytes.toString(Charsets.UTF_8).contains(""""partial":true"""))
        assertEquals(c1.sha256, c2.sha256)
    }

    @Test
    fun handoversTakeDisplacesExistingHolderIntoReturned() {
        val h = Handovers(File(tmp.root, "handover-displace.json"))
        h.take("conv-1", "holder-a", "Client A", nowMs = 10L)
        assertTrue(h.held("conv-1"))
        assertEquals("holder-a", h.state.value.held["conv-1"]?.key)

        // Displacing with a different holder moves holder-a into returned.
        h.take("conv-1", "holder-b", "Client B", nowMs = 20L)
        assertEquals("holder-b", h.state.value.held["conv-1"]?.key)
        assertTrue(h.lost("conv-1", "holder-a"))
        assertFalse(h.lost("conv-1", "holder-a"))
        assertFalse(h.lost("conv-1", "holder-b"))
    }
}
