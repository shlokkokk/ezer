package com.shlok.ezer.core.tool

import com.shlok.ezer.core.engine.root.RootRun
import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.calls.PhoneCallTask
import com.shlok.ezer.core.cap.sandbox.FakeSandbox
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.web.FakeWebPort
import com.shlok.ezer.core.media.AudioPort
import com.shlok.ezer.core.media.ImagePort
import com.shlok.ezer.core.media.SavedImage
import com.shlok.ezer.core.media.StoredImage
import com.shlok.ezer.core.media.TranscribePort
import com.shlok.ezer.core.media.Transcript
import com.shlok.ezer.core.model.GeneratedImage
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.SavedAudio
import com.shlok.ezer.core.model.StoredAudio
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import kotlinx.serialization.json.JsonObject

internal fun allCapabilitiesDispatcher() = toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(), workspace = { "w" }, audio = NoAudioPort, audioSaveEnabled = true, audioSpeakTool = true, transcribe = NoTranscribePort,
            image = NoImagePort, imageSaveEnabled = true, video = NoVideoPort, videoGeneration = NoVideoGeneration, root = object : com.shlok.ezer.core.engine.root.RootPort {
            override suspend fun run(command: String, timeoutMs: Long) = com.shlok.ezer.core.engine.root.RootRun.Unavailable
        }, deviceFiles = object : com.shlok.ezer.core.workspace.DeviceFilesPort {
            override suspend fun search(query: com.shlok.ezer.core.workspace.DeviceFileSearchQuery): com.shlok.ezer.core.workspace.DeviceFileSearchResult = error("read call reached device files")
            override suspend fun list(path: String?, cursor: String?, limit: Int): com.shlok.ezer.core.workspace.DeviceFilePage = error("read call reached device files")
            override suspend fun importFile(path: String, workspace: String): com.shlok.ezer.core.workspace.DeviceFileImport = error("read call reached device files")
        }, phoneCalls = object : PhoneCallPort {
            override suspend fun state() = JsonObject(emptyMap())
            override suspend fun dial(number: String, simId: String?, task: PhoneCallTask?, ownerConversationId: String?) = JsonObject(emptyMap())
            override suspend fun answer(callId: String) = JsonObject(emptyMap())
            override suspend fun hangup(callId: String) = JsonObject(emptyMap())
            override suspend fun takeover() = JsonObject(emptyMap())
        }, phoneData = object : com.shlok.ezer.core.engine.phonedata.PhoneDataPort {
            override suspend fun read(kind: String, args: JsonObject): JsonObject = error("read call reached phone data")
            override suspend fun write(kind: String, args: JsonObject): JsonObject = error("read call reached phone data")
            override suspend fun sendSms(to: String, text: String, sim: String?): JsonObject = error("read call reached phone data")
        }, appActions = object : com.shlok.ezer.core.cap.appactions.AppActionsPort {
            override val known = null
            override suspend fun index() = error("read call reached app actions")
            override suspend fun run(action: com.shlok.ezer.core.cap.appactions.AppAction, parameters: JsonObject) = error("read call reached app actions")
            override fun forget() = Unit
        }, mediaImporter = com.shlok.ezer.core.engine.phonedata.MediaImporter { _, _ -> error("read call reached media import") }, channelOwner = object : com.shlok.ezer.core.engine.channels.ChannelOwnerPort {
            override fun channels() = emptyList<String>()
            override suspend fun send(text: String, channel: String?) = com.shlok.ezer.core.engine.channels.ChannelOwnerResult(com.shlok.ezer.core.engine.channels.ChannelOwnerResult.Status.Unavailable)
        }, miniapps = NoMiniApps)

private object NoVideoPort : com.shlok.ezer.core.media.VideoPort {
        override suspend fun info(path: String) = com.shlok.ezer.core.media.VideoInfo(path, null, 0, 0, "video/mp4", 0, false)
        override suspend fun frames(path: String, count: Int) = emptyList<com.shlok.ezer.core.media.VideoFrame>()
        override suspend fun saveToMovies(path: String, name: String?) = com.shlok.ezer.core.media.SavedVideo("Movies/Ezer/x.mp4", "content://x", 0)
    }

private object NoVideoGeneration : com.shlok.ezer.core.media.VideoGenerationPort {
        override val modelName = "test-video"
        override val capabilities = com.shlok.ezer.core.model.VideoCapabilities()
        override suspend fun generate(
            request: com.shlok.ezer.core.media.VideoGenerationRequest,
            onStage: suspend (com.shlok.ezer.core.model.VideoJobStage) -> Unit,
        ) =
            com.shlok.ezer.core.media.VideoTake("/workspace/out/video/x.mp4", null, 0, 0, null)
    }

private object NoTranscribePort : TranscribePort {
        override suspend fun transcribe(path: String, language: String?) = Transcript("")
    }

private object NoAudioPort : AudioPort {
        override val modelName = "test-voice"
        override val capabilities = TtsCapabilities(maxChars = 100, formats = setOf("wav"))
        override suspend fun synthesize(request: TtsRequest) = TtsResponse(ByteArray(0), "audio/wav")
        override suspend fun store(response: TtsResponse, nameHint: String?, text: String) = StoredAudio("/workspace/out/audio/x.wav", 0, "audio/wav")
        override suspend fun saveToMusic(path: String, name: String?) = SavedAudio("Music/Ezer/x.wav", "content://x", 0)
        override suspend fun speak(request: TtsRequest) {}
    }

private object NoMiniApps : com.shlok.ezer.core.miniapp.MiniAppPort {
        override fun list(): List<com.shlok.ezer.core.miniapp.IndexApp> = error("read call reached mini apps")
        override fun card(id: String): String? = error("read call reached mini apps")
        override fun file(id: String, path: String): String? = error("read call reached mini apps")
        override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): com.shlok.ezer.core.miniapp.ActionResult =
            error("read call reached mini apps")
        override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: com.shlok.ezer.core.miniapp.PageCaller?): com.shlok.ezer.core.miniapp.ActionResult =
            error("read call reached mini apps")
        override fun undo(id: String, batch: Long, source: String): com.shlok.ezer.core.miniapp.ActionResult = error("read call reached mini apps")
        override fun batchOf(id: String, table: String, row: Long): Long? = error("read call reached mini apps")
        override suspend fun save(req: com.shlok.ezer.core.miniapp.SaveRequest): com.shlok.ezer.core.miniapp.SaveOutcome = error("read call reached mini apps")
        override fun boundTo(conversationId: String): String? = null
        override fun signals(id: String, signals: Set<String>) {}
    }

private object NoImagePort : ImagePort {
        override val modelName = "test-image"
        override val capabilities = ImageCapabilities(supportsEdit = true, maxReferences = 1, maxCount = 1)
        override suspend fun generate(request: ImageRequest) = ImageResponse(emptyList())
        override suspend fun readReference(path: String) = ImageReference(ByteArray(0), "image/png")
        override suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String) = StoredImage("/workspace/out/images/x.png", 0, 0, 0)
        override suspend fun saveToGallery(path: String, name: String?) = SavedImage("Pictures/Ezer/x.png", "content://x", 0)
    }
