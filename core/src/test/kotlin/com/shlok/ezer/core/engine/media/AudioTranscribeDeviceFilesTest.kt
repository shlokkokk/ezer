package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.model.SavedAudio
import com.shlok.ezer.core.model.StoredAudio
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsError
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.workspace.DeviceFileEntry
import com.shlok.ezer.core.workspace.DeviceFileImport
import com.shlok.ezer.core.workspace.DeviceFilePage
import com.shlok.ezer.core.workspace.DeviceFileSearchQuery
import com.shlok.ezer.core.workspace.DeviceFileSearchResult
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

    private class FakeAudioPort(
        val calls: AtomicInteger = AtomicInteger(0),
        private val formats: Set<String> = setOf("wav"),
    ) : AudioPort {
        override val modelName = "fake-tts"
        override val capabilities = TtsCapabilities(voices = setOf("alloy"), maxChars = 100, formats = formats)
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
    fun allAudioToolsWorkAndValidateBeforePaying() = runBlocking {
        val port = FakeAudioPort()
        val cap = AudioCapability(port, saveEnabled = true, askBeforeSave = true, speakTool = true)
        val ctx = newTestContext()
        cap.onTaskStart(ctx)
        val byName = cap.tools().associateBy { it.name }
        assertEquals(setOf("audio_generate", "audio_save", "speak"), byName.keys)

        val gen = byName.getValue("audio_generate")
        // F3: overlong name rejected before paying.
        assertTrue(runCatching { gen.execute(Args(gen.def, buildJsonObject { put("text", "hi"); put("name", "x".repeat(121)) }), ctx) }.exceptionOrNull() is ArgError)
        // Unsupported format (mp3 when only wav allowed) rejected before paying.
        assertTrue(runCatching { gen.execute(Args(gen.def, buildJsonObject { put("text", "hi"); put("format", "mp3") }), ctx) }.exceptionOrNull() is ArgError)
        // Speed out of range rejected before paying.
        assertTrue(runCatching { gen.execute(Args(gen.def, buildJsonObject { put("text", "hi"); put("speed", 0.24) }), ctx) }.exceptionOrNull() is ArgError)
        assertTrue(runCatching { gen.execute(Args(gen.def, buildJsonObject { put("text", "hi"); put("speed", 4.01) }), ctx) }.exceptionOrNull() is ArgError)
        assertEquals(0, port.calls.get())

        // Blank name treated as absent and succeeds.
        val ok = gen.execute(Args(gen.def, buildJsonObject { put("text", "hello"); put("name", "") }), ctx).content
        assertTrue(ok["ok"]!!.jsonPrimitive.boolean)
        assertEquals(1, port.calls.get())

        val save = byName.getValue("audio_save")
        val confirm = save.askFirst(buildJsonObject { put("path", "/workspace/a.wav") })
        assertNotNull(confirm)
        assertEquals("ezer:music", confirm!!.app)
        assertTrue(save.execute(Args(save.def, buildJsonObject { put("path", "/workspace/a.wav") }), ctx).content["ok"]!!.jsonPrimitive.boolean)

        val speak = byName.getValue("speak")
        assertEquals(Risk.Read, speak.risk)
        assertTrue(speak.execute(Args(speak.def, buildJsonObject { put("text", "hello") }), ctx).content["played"]!!.jsonPrimitive.boolean)
        assertTrue(runCatching { speak.execute(Args(speak.def, buildJsonObject { put("text", "cancel") }), ctx) }.exceptionOrNull() is CancellationException)
    }

    @Test
    fun transcribeSupportsDynamicProviderSilenceAndErrors() = runBlocking {
        var active: TranscribePort? = object : TranscribePort {
            override suspend fun transcribe(path: String, language: String?): Transcript = when {
                path.endsWith("silent.wav") -> Transcript("", language)
                path.endsWith("big.wav") -> throw TranscribeError.TooLarge(30_000_000L)
                path.endsWith("cancel.wav") -> throw CancellationException("stop")
                else -> Transcript("hello world", "en")
            }
        }
        val cap = TranscribeCapability(portProvider = { active })
        val ctx = newTestContext()
        cap.onTaskStart(ctx)
        val tool = cap.tools().single()
        assertEquals("audio_transcribe", tool.name)

        val silent = tool.execute(Args(tool.def, buildJsonObject { put("path", "/workspace/silent.wav") }), ctx).content
        assertTrue(silent["ok"]!!.jsonPrimitive.boolean)
        assertEquals("", silent["text"]!!.jsonPrimitive.content)

        val big = tool.execute(Args(tool.def, buildJsonObject { put("path", "/workspace/big.wav") }), ctx).content
        assertEquals("transcribe_too_large", big["error"]!!.jsonPrimitive.content)

        assertTrue(runCatching { tool.execute(Args(tool.def, buildJsonObject { put("path", "/workspace/cancel.wav") }), ctx) }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { tool.execute(Args(tool.def, buildJsonObject { put("path", "/workspace/../x.wav") }), ctx) }.exceptionOrNull() is ArgError)

        // Provider disappears dynamically.
        active = null
        val gone = tool.execute(Args(tool.def, buildJsonObject { put("path", "/workspace/a.wav") }), ctx).content
        assertEquals("transcribe_unavailable", gone["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun allDeviceFilesToolsWorkHideIdentityAndHandlePartialFailures() = runBlocking {
        val port = object : DeviceFilesPort {
            override suspend fun list(path: String?, cursor: String?, limit: Int) = DeviceFilePage(
                entries = listOf(DeviceFileEntry("notes.txt", "/folders/f1/notes.txt", false, 42L, identity = "SECRET-ID")),
            )
            override suspend fun importFile(path: String, workspace: String) = DeviceFileImport("/workspace/notes.txt", 42L)
            override suspend fun search(query: DeviceFileSearchQuery) = DeviceFileSearchResult(
                entries = listOf(DeviceFileEntry("a.pdf", "/folders/f1/a.pdf", false, identity = "SECRET-2")),
                visited = 10,
                truncated = false,
                searched = listOf("/folders/f1"),
                failed = mapOf("/folders/f2" to "denied"),
            )
            override suspend fun updateDirectoryDescription(path: String, description: String) = description
        }
        val cap = DeviceFilesCapability(port, "/workspace")
        val ctx = newTestContext()
        cap.onTaskStart(ctx)
        val byName = cap.tools().associateBy { it.name }
        assertEquals(
            setOf("list_device_files", "search_device_files", "copy_device_file", "update_device_directory_description"),
            byName.keys,
        )

        val listRes = byName.getValue("list_device_files").execute(Args(byName.getValue("list_device_files").def, buildJsonObject {}), ctx).content
        assertFalse("Internal identity must never leak", listRes.toString().contains("SECRET-ID"))

        val search = byName.getValue("search_device_files")
        val both = search.execute(Args(search.def, buildJsonObject {
            put("path", "/folders/f1")
            put("paths", JsonArray(listOf(JsonPrimitive("/folders/f2"))))
        }), ctx).content
        assertEquals("invalid", both["error"]!!.jsonPrimitive.content)

        val reversed = search.execute(Args(search.def, buildJsonObject {
            put("modified_after", "200")
            put("modified_before", "100")
        }), ctx).content
        assertEquals("invalid", reversed["error"]!!.jsonPrimitive.content)

        val partialOk = search.execute(Args(search.def, buildJsonObject { put("name", "a") }), ctx).content
        assertTrue("Search should report ok=true when at least one folder succeeded", partialOk["ok"]!!.jsonPrimitive.boolean)
        assertTrue(partialOk["failed"]!!.jsonObject.containsKey("/folders/f2"))
        assertFalse(partialOk.toString().contains("SECRET-2"))

        val copyRes = byName.getValue("copy_device_file").execute(Args(byName.getValue("copy_device_file").def, buildJsonObject { put("path", "/folders/f1/notes.txt") }), ctx).content
        assertEquals(42, copyRes["bytesCopied"]!!.jsonPrimitive.int)

        val descRes = byName.getValue("update_device_directory_description").execute(Args(byName.getValue("update_device_directory_description").def, buildJsonObject { put("path", "/folders/f1"); put("description", "") }), ctx).content
        assertEquals("", descRes["description"]!!.jsonPrimitive.content)
    }
}
