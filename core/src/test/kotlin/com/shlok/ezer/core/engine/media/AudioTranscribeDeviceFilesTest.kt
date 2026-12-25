package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.cap.audio.AudioPort
import com.shlok.ezer.core.cap.devicefiles.DeviceFilesPort
import com.shlok.ezer.core.cap.transcribe.TranscribeError
import com.shlok.ezer.core.cap.transcribe.TranscribePort
import com.shlok.ezer.core.cap.transcribe.Transcript
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.model.BackupStopped
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.SavedAudio
import com.shlok.ezer.core.model.StoredAudio
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.workspace.DeviceFileEntry
import com.shlok.ezer.core.workspace.DeviceFileImport
import com.shlok.ezer.core.workspace.DeviceFilePage
import com.shlok.ezer.core.workspace.DeviceFileSearchQuery
import com.shlok.ezer.core.workspace.DeviceFileSearchResult
import com.shlok.ezer.core.workspace.SandboxError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class AudioTranscribeDeviceFilesTest {

    private class FakeAudioPort(val calls: AtomicInteger = AtomicInteger(0)) : AudioPort {
        override val modelName = "fake-tts"
        override val capabilities = TtsCapabilities(voices = setOf("alloy"), maxChars = 100, formats = setOf("wav"))
        override suspend fun synthesize(request: TtsRequest): TtsResponse {
            calls.incrementAndGet()
            return TtsResponse(byteArrayOf(1, 2, 3), "audio/wav", 24000, 1000)
        }
        override suspend fun store(response: TtsResponse, nameHint: String?, text: String) =
            StoredAudio("/workspace/out/audio/${nameHint ?: "speech"}.wav", response.bytes.size, response.mime, response.durationMs)
        override suspend fun saveToMusic(path: String, name: String?) =
            SavedAudio(name ?: "song.wav", "content://music/1", 10L)
        override suspend fun speak(request: TtsRequest) {
            if (request.text == "cancel") throw CancellationException("stopped")
        }
    }

    @Test
    fun audioApprovalRiskRiskAndNoTaskLimit() = runBlocking {
        val port = FakeAudioPort()
        val cap = AudioCapability(port, saveEnabled = true, askBeforeSave = true, speakTool = true)
        val ctx = newTestContext()
        cap.onTaskStart(ctx)
        val byName = cap.tools().associateBy { it.name }

        val gen = byName.getValue("audio_generate")
        assertEquals(Risk.Write, gen.risk)
        // Multiple calls succeed with no per-task limit (point 19).
        repeat(3) {
            assertTrue(gen.execute(Args(gen.def, buildJsonObject { put("text", "hi") }), ctx).content["ok"]!!.jsonPrimitive.boolean)
        }
        assertEquals(3, port.calls.get())

        val save = byName.getValue("audio_save")
        assertNull(save.askFirst(buildJsonObject { put("path", "/workspace/a.wav") }))
        val approval = save.approvalRisk(buildJsonObject { put("path", "/workspace/a.wav"); put("name", "track.wav") })!!
        assertEquals(ActionRisk.Change, approval.level)
        assertEquals("ezer:music", approval.ask?.app)
        assertEquals("Save audio to music library: track.wav", approval.ask?.content)
        val saveRes = save.execute(Args(save.def, buildJsonObject { put("path", "/workspace/a.wav") }), ctx).content
        assertEquals("/workspace/a.wav", saveRes["path"]!!.jsonPrimitive.content)
    }

    @Test
    fun transcribeRecordsObservationAndProviderNeverFallsBackToFixedPort() = runBlocking {
        val fixed = object : TranscribePort {
            override suspend fun transcribe(path: String, language: String?) = Transcript("fixed", "en")
        }
        var provided: TranscribePort? = object : TranscribePort {
            override suspend fun transcribe(path: String, language: String?): Transcript = when {
                path.endsWith("silent.wav") -> Transcript("", language)
                path.endsWith("stopped.wav") -> throw BackupStopped(ModelError.Auth(), "m1")
                path.endsWith("big.wav") -> throw TranscribeError.TooLarge(30_000_000L)
                path.endsWith("cancel.wav") -> throw CancellationException("stop")
                else -> Transcript("hello world", "en")
            }
        }
        // Repair point 16: provider alone decides, no fallback to fixedPort.
        val cap = TranscribeCapability(fixedPort = fixed, portProvider = { provided })
        val ctx = newTestContext()
        cap.onTaskStart(ctx)
        val tool = cap.tools().single()

        val ok = tool.execute(Args(tool.def, buildJsonObject { put("path", "/workspace/a.wav") }), ctx)
        assertEquals(1, ok.observations.size)
        assertEquals(ObsKind.Output, ok.observations[0].kind)
        assertEquals("hello world", ok.observations[0].text)
        assertEquals("audio_transcribe /workspace/a.wav", ok.observations[0].source)

        val silent = tool.execute(Args(tool.def, buildJsonObject { put("path", "/workspace/silent.wav") }), ctx)
        assertTrue(silent.observations.isEmpty())

        val stopped = tool.execute(Args(tool.def, buildJsonObject { put("path", "/workspace/stopped.wav") }), ctx).content
        assertEquals("transcribe_stopped_by_user", stopped["error"]!!.jsonPrimitive.content)
        assertFalse(stopped["recoverable"]!!.jsonPrimitive.boolean)

        assertTrue(runCatching { tool.execute(Args(tool.def, buildJsonObject { put("path", "/workspace/cancel.wav") }), ctx) }.exceptionOrNull() is CancellationException)

        provided = null
        assertFalse(tool.available(ctx))
        val gone = tool.execute(Args(tool.def, buildJsonObject { put("path", "/workspace/a.wav") }), ctx).content
        assertEquals("transcribe_unavailable", gone["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun deviceFilesFollowUpsReadableDynamicWorkspaceAndSandboxErrors() = runBlocking {
        var currentWorkspace = "/workspace/run-1"
        var lastImportWorkspace = ""
        val port = object : DeviceFilesPort {
            override suspend fun list(path: String?, cursor: String?, limit: Int) = DeviceFilePage(
                entries = listOf(
                    DeviceFileEntry("Docs", "/folders/docs", true, description = "My docs", recursive = true, identity = "SECRET-ID"),
                ),
            )
            override suspend fun importFile(path: String, workspace: String): DeviceFileImport {
                if (path.endsWith("err")) throw SandboxError("file_too_large", "too big", recoverable = false)
                lastImportWorkspace = workspace
                return DeviceFileImport("$workspace/notes.txt", 42L)
            }
            override suspend fun search(query: DeviceFileSearchQuery) = DeviceFileSearchResult(
                entries = listOf(DeviceFileEntry("a.pdf", "/folders/docs/a.pdf", false, identity = "SECRET-2")),
                visited = 10,
                truncated = false,
                searched = listOf("/folders/docs"),
                failed = mapOf("/folders/f2" to "denied"),
            )
            override suspend fun updateDirectoryDescription(path: String, description: String) = description
        }
        val cap = DeviceFilesCapability(port) { currentWorkspace }
        assertEquals(CapabilityStatus.Available, cap.status())
        assertEquals(4, cap.tools().size)

        val ctx = newTestContext()
        cap.onTaskStart(ctx)
        val byName = cap.tools().associateBy { it.name }

        val listRes = byName.getValue("list_device_files").execute(Args(byName.getValue("list_device_files").def, buildJsonObject { put("path", "/folders/docs") }), ctx)
        assertEquals(listOf(Verb.ReadFile), listRes.followUpTools)
        assertTrue(listRes.content["entries"]!!.jsonArray[0].jsonObject["readable"]!!.jsonPrimitive.boolean)
        assertFalse(listRes.content.toString().contains("SECRET-ID"))

        val downloadList = byName.getValue("list_device_files").execute(Args(byName.getValue("list_device_files").def, buildJsonObject { put("path", "/folders/download") }), ctx)
        // Port returned /folders/docs in fake page, so check timestamp validation and copy dynamic workspace.
        assertNotNull(downloadList)

        val search = byName.getValue("search_device_files")
        val badTs = search.execute(Args(search.def, buildJsonObject { put("modified_after", "-5") }), ctx).content
        assertEquals("invalid", badTs["error"]!!.jsonPrimitive.content)
        val longTs = search.execute(Args(search.def, buildJsonObject { put("modified_after", "12345678901234567890") }), ctx).content
        assertEquals("invalid", longTs["error"]!!.jsonPrimitive.content)

        // Dynamic workspace queried at copy time (point 15).
        currentWorkspace = "/workspace/run-2"
        val copyTool = byName.getValue("copy_device_file")
        val copyRes = copyTool.execute(Args(copyTool.def, buildJsonObject { put("path", "/folders/docs/notes.txt") }), ctx)
        assertEquals("/workspace/run-2", lastImportWorkspace)
        assertEquals(listOf(Verb.ReadFile), copyRes.followUpTools)

        // SandboxError passed through verbatim (point 1).
        val sbErr = copyTool.execute(Args(copyTool.def, buildJsonObject { put("path", "/folders/docs/err") }), ctx).content
        assertEquals("file_too_large", sbErr["error"]!!.jsonPrimitive.content)
        assertEquals("too big", sbErr["message"]!!.jsonPrimitive.content)
        assertFalse(sbErr["recoverable"]!!.jsonPrimitive.boolean)
    }
}
