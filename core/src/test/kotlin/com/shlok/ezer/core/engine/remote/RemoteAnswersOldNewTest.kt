package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import java.io.IOException
import java.net.InetAddress
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.remote.CompanionApi as OldCompanionApi
import com.shlok.ezer.core.remote.HttpRequest as OldHttpRequest
import com.shlok.ezer.core.remote.HttpResponse as OldHttpResponse
import com.shlok.ezer.core.remote.RemoteCompanion as OldRemoteCompanion
import com.shlok.ezer.core.remote.RemoteConversation as OldRemoteConversation
import com.shlok.ezer.core.remote.RemoteConversationPage as OldRemoteConversationPage
import com.shlok.ezer.core.remote.RemoteHistory as OldRemoteHistory
import com.shlok.ezer.core.remote.RemoteRunning as OldRemoteRunning
import com.shlok.ezer.core.remote.RemoteRunningView as OldRemoteRunningView
import com.shlok.ezer.core.remote.RemoteStatus as OldRemoteStatus
import com.shlok.ezer.core.remote.RemoteSteer as OldRemoteSteer
import com.shlok.ezer.core.remote.RemoteTask as OldRemoteTask
import com.shlok.ezer.core.remote.RemoteTaskApi as OldRemoteTaskApi
import com.shlok.ezer.core.remote.RemoteTaskFiles as OldRemoteTaskFiles
import com.shlok.ezer.core.remote.RemoteTaskPage as OldRemoteTaskPage
import com.shlok.ezer.core.remote.RemoteTaskService as OldRemoteTaskService
import com.shlok.ezer.core.remote.RemoteTasks as OldRemoteTasks
import com.shlok.ezer.core.remote.RemoteTurn as OldRemoteTurn
import com.shlok.ezer.core.remote.RemoteUploads as OldRemoteUploads
import com.shlok.ezer.core.remote.RunExportLookup as OldRunExportLookup
import com.shlok.ezer.core.remote.RunExportRecord as OldRunExportRecord
import com.shlok.ezer.core.remote.RunExportSource as OldRunExportSource
import com.shlok.ezer.core.remote.StartOutcome as OldStartOutcome
import com.shlok.ezer.core.remote.TaskFile as OldTaskFile
import com.shlok.ezer.core.remote.Upload as OldUpload

/** Programs on a computer read these answers by their field names: the old and the new phone have to say exactly the same. */
class RemoteAnswersOldNewTest {
    private val states: List<TaskState?> = listOf(
        null, TaskState.Idle, TaskState.Cancelled,
        TaskState.Running(3, "note"), TaskState.Running(4, "", reason = "why", narration = null), TaskState.Running(5, "n", reason = "r", narration = " "),
        TaskState.WaitingInput("Which one?", listOf("A", "B")), TaskState.WaitingInput("Which one?", emptyList()), TaskState.WaitingInput("x".repeat(900)),
        TaskState.WaitingTakeover("login", "Sign in"), TaskState.WaitingTakeover("login", " "),
        TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.pay, "x", "y", "5", "Shop")),
        TaskState.Succeeded("done"), TaskState.Succeeded("done", reviewed = true, verified = false, note = "look", unconfirmed = listOf("sent")),
    ) + FailKind.entries.map { TaskState.Failed("broken", it) } + HOLDS

    private val texts = listOf("", " ", "Hello", "x".repeat(4_001), "null", "😀 done\n")

    private fun <T> Random.of(list: List<T>) = list[nextInt(list.size)]

    @Test fun everyStateIsToldTheSame() {
        for (state in states) for (files in listOf(true, false)) {
            val old = OldRemoteTask("t", "c", "goal", 7, state, listOf(OldRemoteSteer("m", "queued")).filter { files }, "run".takeIf { files }, listOf(OldTaskFile("f", "a.txt", 3, "00"), OldTaskFile("g", "b", 0)).filter { files })
            val new = RemoteTask("t", "c", "goal", 7, state, listOf(RemoteSteer("m", "queued")).filter { files }, "run".takeIf { files }, listOf(TaskFile("f", "a.txt", 3, "00"), TaskFile("g", "b", 0)).filter { files })
            assertEquals(OldRemoteStatus.describe(old), RemoteStatus.describe(new))
            if (state != null) assertEquals(
                OldRemoteRunningView.of("c", "g".repeat(if (files) 1 else 1_500), state, "r").toString(),
                RemoteRunningView.of("c", "g".repeat(if (files) 1 else 1_500), state, "r").toString(),
            )
        }
    }

    @Test fun everyRequestGetsTheSameAnswer() {
        val r = Random(12)
        val codes = HashMap<Int, Int>()
        repeat(30_000) { round ->
            val world = World(r.of(states), files = r.nextInt(4) > 0, broken = r.nextInt(8) == 0)
            val full = r.nextInt(5) > 0
            val oldApi = OldRemoteTaskApi(OldRemoteTaskService(world.old, records = world.oldRecords.takeIf { full }), "1", null, world.oldHistory.takeIf { full }, full)
            val newApi = RemoteTaskApi(RemoteTaskService(world.new, records = world.newRecords.takeIf { full }), "1", null, world.newHistory.takeIf { full }, full)
            val method = r.of(listOf("GET", "GET", "POST", "POST", "POST", "DELETE"))
            val path = r.of(PATHS)
            val query = r.of(QUERIES)
            val headers = buildMap {
                r.of(listOf(null, "application/json", "application/json", "*/*", "*/*", "text/html", "application/x-ndjson", "text/html, application/json;q=0.5"))?.let { put("accept", it) }
                r.of(listOf("application/json", "application/json", "application/json; charset=utf-8", "text/plain"))?.let { put("content-type", it) }
            }
            val body = (if (r.nextInt(4) > 0) r.fitting(path) else r.of(listOf("", "{}", "[]", "{", r.json()))).toByteArray()
            val a = answer(oldApi.handle(OldHttpRequest(method, path, headers, body, HERE, query)))
            val b = answer(newApi.handle(HttpRequest(method, path, headers, body, HERE, query)))
            assertEquals("$round $method $path?$query $headers ${String(body)}", a, b)
            assertEquals(world.oldLog, world.newLog)
            codes.merge(a.first, 1, Int::plus)
        }
        assertTrue("$codes", listOf(200, 201, 202, 400, 404, 405, 406, 409, 415, 503).all { (codes[it] ?: 0) > 5 })
    }

    @Test fun chatsAreShownTheSame() {
        val r = Random(5)
        val oldApi = OldCompanionApi(OldChats)
        val newApi = CompanionApi(NewChats)
        repeat(3_000) {
            val method = r.of(listOf("GET", "GET", "GET", "POST"))
            val path = r.of(listOf("conversations", "conversations/c1", "conversations/none", "conversations/a b", "conversations/", "running")).let { "/api/v1/$it" }
            val query = r.of(listOf("", "", "limit=5", "limit=0", "limit=99", "limit=x", "from=2", "from=-1", "from=1&limit=2", "from=1&from=2", "a", "x=1"))
            assertEquals(
                "$method $path?$query",
                answer(oldApi.handle(OldHttpRequest(method, path, emptyMap(), ByteArray(0), HERE, query))),
                answer(newApi.handle(HttpRequest(method, path, emptyMap(), ByteArray(0), HERE, query))),
            )
        }
    }

    private fun answer(r: OldHttpResponse) = Triple(r.status, read(r.body), r.headers)
    private fun answer(r: HttpResponse) = Triple(r.status, read(r.body), r.headers)
    private fun read(body: ByteArray): Any = String(body).let { runCatching { Json.parseToJsonElement(it) }.getOrDefault(it) }

    /** What this address asks for, sometimes with a wrong value in it. */
    private fun Random.fitting(path: String): String = when (path.substringAfterLast('/')) {
        "tasks" -> """{"goal":${of(listOf("\"Do it\"", "\" \"", "null", "3"))},"attachments":${of(listOf("[]", "[\"u1\"]", "[\"a b\"]", "null"))}}"""
        "answer", "steer" -> """{"text":${of(texts.map { JsonPrimitive(it).toString() } + "null")}}"""
        "wait" -> """{"timeout_s":1}"""
        "uploads" -> """{"name":"a.txt","size":${of(listOf("5", "-1", "\"5\""))}}"""
        "u1" -> """{"offset":${of(listOf("0", "2"))},"data":"aGVsbG8="}"""
        else -> "{}"
    }

    private fun Random.json(): String {
        val values = texts.map { JsonPrimitive(it).toString() } + listOf("null", "1", "20", "60", "-1", "0", "1.5", "true", "[]", "[\"u1\"]", "[1]", "{}", "\"mcp-0f8fad5b-d9cb-469f-a165-70867728950e\"", "\"0f8fad5b-d9cb-469f-a165-70867728950e\"", "\"0F8FAD5B-d9cb-469f-a165-70867728950e\"", "\"aGVsbG8=\"", "\"??\"")
        val keys = of(listOf(listOf("text"), listOf("timeout_s"), listOf("goal", "conversation", "attachments", "request_id"), listOf("goal"), listOf("name", "size"), listOf("offset", "data"), listOf("other")))
        return keys.filter { nextInt(5) > 0 }.joinToString(",", "{", "}") { "\"$it\":${of(values)}" }
    }

    /** One pretended phone behind both interfaces. */
    private class World(state: TaskState?, files: Boolean, val broken: Boolean) {
        val oldLog = ArrayList<String>()
        val newLog = ArrayList<String>()
        private val oldTask = OldRemoteTask("t1", "c", "goal", 7, state, files = listOf(OldTaskFile("f1", "a.txt", 5)))
        private val newTask = RemoteTask("t1", "c", "goal", 7, state, files = listOf(TaskFile("f1", "a.txt", 5)))

        private fun io(): Nothing = throw IOException("disk")

        val old = object : OldRemoteTasks {
            override val fileAccess = if (!files) null else object : OldRemoteTaskFiles {
                override val uploads = object : OldRemoteUploads {
                    override fun create(name: String, size: Long) = if (broken) io() else "u1".also { oldLog += "create $name $size" }
                    override fun append(id: String, offset: Long, bytes: ByteArray) = if (broken) io() else (offset + bytes.size).also { oldLog += "append $id ${String(bytes)}" }
                    override fun discard(id: String) { oldLog += "discard $id" }
                    override fun <T> consume(ids: List<String>, use: (List<OldUpload>) -> T): T = use(emptyList())
                }
                override fun start(conversation: String, goal: String, files: List<OldUpload>, launch: (String) -> OldRemoteTask) = launch(goal)
                override fun read(taskId: String, file: OldTaskFile, offset: Long) = if (broken) io() else "hello".toByteArray().drop(offset.toInt()).take(3).toByteArray()
            }
            override fun start(goal: String, conversation: String?, requestId: String?, attachments: List<String>): OldStartOutcome {
                oldLog += "start $goal $conversation $requestId $attachments"
                return if (broken) OldStartOutcome.Refused("busy") else OldStartOutcome.Started(oldTask)
            }
            override fun get(id: String) = oldTask.takeIf { it.id == id }
            override fun list(limit: Int) = listOf(oldTask).take(limit)
            override fun page(limit: Int, before: String?) = OldRemoteTaskPage(list(limit), before?.plus("+"))
            override fun answer(id: String, text: String) = !broken.also { oldLog += "answer $text" }
            override fun steer(id: String, text: String) = "m".takeIf { !broken }.also { oldLog += "steer $text" }
            override fun cancel(id: String) = !broken.also { oldLog += "cancel" }
        }
        val new = object : RemoteTasks {
            override val fileAccess = if (!files) null else object : RemoteTaskFiles {
                override val uploads = object : RemoteUploads {
                    override fun create(name: String, size: Long) = if (broken) io() else "u1".also { newLog += "create $name $size" }
                    override fun append(id: String, offset: Long, bytes: ByteArray) = if (broken) io() else (offset + bytes.size).also { newLog += "append $id ${String(bytes)}" }
                    override fun discard(id: String) { newLog += "discard $id" }
                    override fun <T> consume(ids: List<String>, use: (List<Upload>) -> T): T = use(emptyList())
                }
                override fun start(conversation: String, goal: String, files: List<Upload>, launch: (String) -> RemoteTask) = launch(goal)
                override fun read(taskId: String, file: TaskFile, offset: Long) = if (broken) io() else "hello".toByteArray().drop(offset.toInt()).take(3).toByteArray()
            }
            override fun start(goal: String, conversation: String?, requestId: String?, attachments: List<String>): StartOutcome {
                newLog += "start $goal $conversation $requestId $attachments"
                return if (broken) StartOutcome.Refused("busy") else StartOutcome.Started(newTask)
            }
            override fun get(id: String) = newTask.takeIf { it.id == id }
            override fun list(limit: Int) = listOf(newTask).take(limit)
            override fun page(limit: Int, before: String?) = RemoteTaskPage(list(limit), before?.plus("+"))
            override fun answer(id: String, text: String) = !broken.also { newLog += "answer $text" }
            override fun steer(id: String, text: String) = "m".takeIf { !broken }.also { newLog += "steer $text" }
            override fun cancel(id: String) = !broken.also { newLog += "cancel" }
        }
        val oldRecords = object : OldRunExportSource {
            override fun load(id: String) = when {
                id != "t1" -> OldRunExportLookup.Missing
                broken -> OldRunExportLookup.Gone("t1", "r")
                else -> OldRunExportLookup.Found(OldRunExportRecord("t1", "c", null, null, emptyList()))
            }
        }
        val newRecords = object : RunExportSource {
            override fun load(id: String) = when {
                id != "t1" -> RunExportLookup.Missing
                broken -> RunExportLookup.Gone("t1", "r")
                else -> RunExportLookup.Found(RunExportRecord("t1", "c", null, null, emptyList()))
            }
        }
        val oldHistory = object : OldRemoteHistory {
            override fun conversations(offset: Int, limit: Int) = page("all", offset, limit)
            override fun turns(conversation: String, offset: Int, limit: Int) = page(conversation, offset, limit).takeIf { conversation == "c1" }
            override fun run(conversation: String, runId: String, offset: Int, limit: Int) = page(runId, offset, limit)
            override fun body(conversation: String, runId: String, spanId: String, offset: Int, limit: Int) = page(spanId, offset, limit)
        }
        val newHistory = object : RemoteHistory {
            override fun conversations(offset: Int, limit: Int) = page("all", offset, limit)
            override fun turns(conversation: String, offset: Int, limit: Int) = page(conversation, offset, limit).takeIf { conversation == "c1" }
            override fun run(conversation: String, runId: String, offset: Int, limit: Int) = page(runId, offset, limit)
            override fun body(conversation: String, runId: String, spanId: String, offset: Int, limit: Int) = page(spanId, offset, limit)
        }

        private fun page(what: String, offset: Int, limit: Int): JsonObject = if (broken) io() else buildJsonObject { put(what, "$offset $limit") }
    }

    private object OldChats : OldRemoteCompanion {
        override fun conversations(limit: Int) = listOf(OldRemoteConversation("c1", "Title", 5, 6, 2), OldRemoteConversation("c2", "", 5)).take(limit)
        override fun conversation(id: String, from: Int, limit: Int) = if (id != "c1") null else OldRemoteConversationPage(id, "Title", 9, from, listOf(OldRemoteTurn(1, "hi <page>", "", "done"), OldRemoteTurn(2, "a", "b", "done", "n", "r", listOf("s"), true)))
        override fun running() = listOf(OldRemoteRunning("c1", "goal", "running"), OldRemoteRunning("c1", "goal", "running", "r", 2, "p", "q", listOf("A"), true, true))
    }

    private object NewChats : RemoteCompanion {
        override fun conversations(limit: Int) = listOf(RemoteConversation("c1", "Title", 5, 6, 2), RemoteConversation("c2", "", 5)).take(limit)
        override fun conversation(id: String, from: Int, limit: Int) = if (id != "c1") null else RemoteConversationPage(id, "Title", 9, from, listOf(RemoteTurn(1, "hi <page>", "", "done"), RemoteTurn(2, "a", "b", "done", "n", "r", listOf("s"), true)))
        override fun running() = listOf(RemoteRunning("c1", "goal", "running"), RemoteRunning("c1", "goal", "running", "r", 2, "p", "q", listOf("A"), true, true))
    }

    private companion object {
        val HERE: InetAddress = InetAddress.getLoopbackAddress()
        val PATHS = listOf("", "/", "/tasks", "/tasks", "/tasks", "/tasks/", "/tasks/t1", "/tasks/t2", "/tasks/t 1", "/tasks/t1/", "/tasks/t1/answer", "/tasks/t1/steer", "/tasks/t1/cancel", "/tasks/t2/cancel", "/tasks/t1/none", "/tasks/t1/export", "/tasks/t2/export", "/tasks/t1/export/x", "/tasks/t1/files/f1", "/tasks/t1/files/f2", "/tasks/t1/files/", "/uploads", "/uploads/u1", "/uploads/u1/discard", "/uploads/u1/x", "/uploads/", "/device", "/device/wake", "/calls", "/miniapps", "/none", "/history/", "/history/conversations", "/history/conversations/c1", "/history/conversations/c2", "/history/conversations/c1/runs/r1", "/history/conversations/c1/runs/r1/bodies/0123456789abcdef", "/history/conversations/c1/runs/r1/bodies/zz", "/history/conversations/c 1", "/history/other").map { "/api/v1$it" } + "/api/v2"
        val QUERIES = listOf("", "", "", "", "", "limit=5", "limit=0", "limit=x", "limit=5&before=a%2Bb", "before=", "limit=1&limit=2", "offset=0", "offset=2", "offset=-1", "offset=99", "offset=x", "offset=1&limit=3000", "events=jsonl", "events=csv", "events=jsonl&offset=0", "a", "a=%zz", "x=1", "a+b=c", "&")
        val HOLDS: List<TaskState> = listOf(
            GateReason.queued("two before it"), GateReason.queued(""), GateReason.waitingSeat("busy", "r"),
            GateReason("locked", "The phone is locked", needsYou = true), GateReason("locked", " ", needsYou = true),
            GateReason("paused", "Paused", resumable = true), GateReason("paused"),
        ).map { TaskState.Held(it) }
    }
}
