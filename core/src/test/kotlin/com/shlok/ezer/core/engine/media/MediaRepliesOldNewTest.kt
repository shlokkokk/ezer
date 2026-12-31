package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.media.AudioPort
import com.shlok.ezer.core.workspace.DeviceFilesPort
import com.shlok.ezer.core.media.ImagePort
import com.shlok.ezer.core.media.SavedImage
import com.shlok.ezer.core.media.StoredImage
import com.shlok.ezer.core.media.TranscribeError
import com.shlok.ezer.core.media.TranscribePort
import com.shlok.ezer.core.media.Transcript
import com.shlok.ezer.core.media.SavedVideo
import com.shlok.ezer.core.media.VideoError
import com.shlok.ezer.core.media.VideoFrame
import com.shlok.ezer.core.media.VideoGenerationPort
import com.shlok.ezer.core.media.VideoGenerationRequest
import com.shlok.ezer.core.media.VideoInfo
import com.shlok.ezer.core.media.VideoPort
import com.shlok.ezer.core.media.VideoTake
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.engine.model.BackupStopped
import com.shlok.ezer.core.model.BackupStopped as OldStopped
import com.shlok.ezer.core.model.*
import com.shlok.ezer.core.net.ProxyFailure
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.workspace.DeviceFileEntry
import com.shlok.ezer.core.workspace.DeviceFileImport
import com.shlok.ezer.core.workspace.DeviceFilePage
import com.shlok.ezer.core.workspace.DeviceFileSearchQuery
import com.shlok.ezer.core.workspace.DeviceFileSearchResult
import com.shlok.ezer.core.workspace.SandboxError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import com.shlok.ezer.core.cap.audio.AudioCapability as OldAudio
import com.shlok.ezer.core.cap.devicefiles.DeviceFilesCapability as OldFiles
import com.shlok.ezer.core.cap.image.ImageCapability as OldImage
import com.shlok.ezer.core.cap.transcribe.TranscribeCapability as OldTranscribe
import com.shlok.ezer.core.cap.video.VideoCapability as OldVideo

/** What the model reads: every fault at every place, and every good answer, once through the old and once through the new part. */
class MediaRepliesOldNewTest {
    /** Which step of a tool goes wrong, and how. */
    private class Fault(val at: String = "", val error: Throwable? = null, val submitted: Boolean = false) {
        /** Each part knows its own word for "the user stopped the backup". */
        var now = false

        fun check(step: String) { if (step == at) error?.let { throw if (now && it is OldStopped) BackupStopped(it.cause!!, "m1") else it } }
    }

    private class Ports(val f: Fault, val vision: Boolean, val edit: Boolean = true) {
        val image = object : ImagePort {
            override val modelName = "img"
            override val capabilities = ImageCapabilities(supportsEdit = edit, maxReferences = 2, maxCount = 4, aspects = ImageAspect.entries.toSet())
            override suspend fun generate(request: ImageRequest): ImageResponse {
                f.check("make")
                return ImageResponse(List(request.count) { GeneratedImage(byteArrayOf(it.toByte(), 1), "image/png", 10, 20, "drew $it") })
            }
            override suspend fun readReference(path: String): ImageReference { f.check("read"); return ImageReference(byteArrayOf(1), "image/png") }
            override suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String): StoredImage {
                f.check("store"); return StoredImage("/workspace/out/${nameHint ?: prompt}.png", image.bytes.size, 10, 20)
            }
            override suspend fun saveToGallery(path: String, name: String?): SavedImage { f.check("save"); return SavedImage(name ?: "own.png", "content://1", 7) }
        }
        val audio = object : AudioPort {
            override val modelName = "tts"
            override val capabilities = TtsCapabilities()
            override suspend fun synthesize(request: TtsRequest): TtsResponse {
                f.check("make"); return TtsResponse("${request.text}|${request.voice}|${request.speed}|${request.format}".toByteArray(), "audio/${request.format}")
            }
            override suspend fun store(response: TtsResponse, nameHint: String?, text: String): StoredAudio {
                f.check("store"); return StoredAudio("/workspace/out/${nameHint ?: String(response.bytes)}", response.bytes.size, response.mime)
            }
            override suspend fun saveToMusic(path: String, name: String?): SavedAudio { f.check("save"); return SavedAudio(name ?: "own.wav", "content://2", 8) }
            override suspend fun speak(request: TtsRequest) { f.check("speak") }
        }
        val video = object : VideoPort {
            override suspend fun info(path: String): VideoInfo { f.check("info"); return VideoInfo(path, 5000, 64, 48, "video/mp4", 9, true) }
            override suspend fun frames(path: String, count: Int): List<VideoFrame> {
                f.check("frames"); return List(if (f.at == "empty") 0 else count) { VideoFrame(it * 10L, byteArrayOf(it.toByte())) }
            }
            override suspend fun saveToMovies(path: String, name: String?): SavedVideo { f.check("save"); return SavedVideo(name ?: "own.mp4", "content://3", 9) }
        }
        val film = object : VideoGenerationPort {
            override val modelName = "film"
            override val capabilities = VideoCapabilities()
            override suspend fun generate(request: VideoGenerationRequest, onStage: suspend (VideoJobStage) -> Unit): VideoTake {
                if (f.submitted) onStage(VideoJobStage.Submitted)
                f.check("make")
                return VideoTake("/workspace/${request.durationSec}-${request.aspect}-${request.resolution}-${request.firstFramePath}.mp4", 5000, 64, 48, byteArrayOf(5))
            }
        }
        val words = object : TranscribePort {
            override suspend fun transcribe(path: String, language: String?): Transcript { f.check("make"); return Transcript(if (path.contains("silent")) "" else "hello", language) }
        }
        val files = object : DeviceFilesPort {
            val entries = listOf(DeviceFileEntry("Docs", "/folders/docs", true, description = "Mine", recursive = true), DeviceFileEntry("a.pdf", "/folders/download/a.pdf", false, size = 3))
            override suspend fun list(path: String?, cursor: String?, limit: Int): DeviceFilePage { f.check("list"); return DeviceFilePage(if (path == null) entries else emptyList(), cursor, cursor != null) }
            override suspend fun importFile(path: String, workspace: String): DeviceFileImport { f.check("import"); return DeviceFileImport("$workspace/a", 3) }
            override suspend fun search(query: DeviceFileSearchQuery): DeviceFileSearchResult {
                f.check("search"); return DeviceFileSearchResult(entries, 4, true, searched = listOf("/folders/docs"), failed = if (query.name == "bad") mapOf("/x" to "no") else emptyMap())
            }
            override suspend fun updateDirectoryDescription(path: String, description: String): String { f.check("describe"); return description }
        }

        fun old(): List<Capability> = listOf<Capability>(
            OldImage(image, true, true, 4), OldAudio(audio, true, true, true), OldVideo(video, film), OldTranscribe(fixedPort = words), OldFiles(files) { "/workspace/run" },
        ).also { f.now = false }
        fun new(): List<Capability> = listOf<Capability>(
            ImageCapability(image, true, true, 4), AudioCapability(audio, true, true, true), VideoCapability(video, film), TranscribeCapability(fixedPort = words), DeviceFilesCapability(files) { "/workspace/run" },
        ).also { f.now = true }
    }

    /** One tool as the task sees it, in words that can be compared. */
    private fun run(caps: List<Capability>, tool: String, args: String, vision: Boolean): String = runBlocking {
        val ctx = newTestContext(vision)
        caps.forEach { it.onTaskStart(ctx) }
        val t = caps.flatMap { it.tools() }.first { it.name == tool }
        val o = Json.parseToJsonElement(args) as JsonObject
        if (!t.available(ctx)) return@runBlocking "not available"
        try {
            val r = t.execute(Args(t.def, o), ctx)
            "${sorted(r)} | pictures ${r.images.map { it.toList() }} | next ${r.followUpTools} | seen ${r.observations.map { "${it.kind} ${it.source} ${it.text}" }} | log ${t.logTarget(o, r, ctx)}"
        } catch (e: CancellationException) {
            "cancelled"
        } catch (e: ArgError) {
            "wrong argument"
        }
    }

    private fun sorted(r: ToolExecution): String = r.content.toSortedMap().toString()

    private fun pair(tool: String, args: String, f: Fault = Fault(), vision: Boolean = false, edit: Boolean = true): Pair<String, String> =
        run(Ports(f, vision, edit).old(), tool, args, vision) to run(Ports(f, vision, edit).new(), tool, args, vision)

    @Test fun goodAnswersAreTheSame() {
        val cases = listOf(
            "image_generate" to """{"prompt":"  a cat ","count":3,"name":"cat"}""", "image_generate" to """{"prompt":"x","aspect":"16:9"}""",
            "image_generate" to """{"prompt":"x","name":"  "}""", "image_generate" to """{"prompt":"x","count":9}""", "image_generate" to """{"prompt":" "}""",
            "image_edit" to """{"paths":["/workspace/a.png"],"prompt":" y "}""", "image_edit" to """{"paths":[],"prompt":"y"}""",
            "image_edit" to """{"paths":["/workspace/a.png","/workspace/b.png","/workspace/c.png"],"prompt":"y"}""", "image_save" to """{"path":"/workspace/a.png"}""", "image_save" to """{"path":"/workspace/a.png","name":"b.png"}""",
            "audio_generate" to """{"text":" hi "}""", "audio_generate" to """{"text":"hi","voice":"v","speed":1.5,"format":"mp3","name":"n"}""", "audio_generate" to """{"text":"hi","speed":9}""",
            "audio_save" to """{"path":"/workspace/a.wav"}""", "speak" to """{"text":" hi "}""",
            "video_frames" to """{"path":"/workspace/a.mp4"}""", "video_frames" to """{"path":" /workspace/a.mp4 ","count":2}""", "video_frames" to """{"path":"/etc/a.mp4"}""",
            "video_info" to """{"path":"/workspace/a.mp4"}""", "video_save" to """{"path":"/workspace/a.mp4","name":"b"}""", "video_save" to """{"path":"/workspace/../a.mp4"}""",
            "video_generate" to """{"prompt":" p "}""", "video_generate" to """{"prompt":"p","durationSec":60}""", "video_generate" to """{"prompt":"p","first_frame_path":"/workspace/a.png"}""",
            "video_generate" to """{"prompt":"p","aspect":"9:16"}""", "video_generate" to """{"prompt":"p","resolution":"1p"}""",
            "audio_transcribe" to """{"path":"/workspace/a.wav","language":"en"}""", "audio_transcribe" to """{"path":"/workspace/silent.wav"}""",
            "list_device_files" to "{}", "list_device_files" to """{"path":"/folders/docs","cursor":"c","limit":5}""", "list_device_files" to """{"path":"/folders/download"}""",
            "search_device_files" to """{"path":"/folders/docs","extension":".pdf"}""",
            "search_device_files" to """{"path":"/a","paths":["/b"]}""", "search_device_files" to """{"modified_after":"-1"}""", "search_device_files" to """{"modified_after":"9","modified_before":"3"}""",
            "copy_device_file" to """{"path":"/folders/docs/a"}""", "update_device_directory_description" to """{"path":"/folders/docs","description":""}""",
        )
        val wrong = cases.flatMap { (tool, args) -> listOf(true, false).mapNotNull { v -> pair(tool, args, vision = v).takeIf { !same(it) }?.let { "$tool $args\n  old ${it.first}\n  new ${it.second}" } } }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
        val noEdit = pair("image_edit", """{"paths":["/workspace/a.png"],"prompt":"y"}""", edit = false)
        assertEquals("not available", noEdit.first)
        assertEquals(noEdit.first, noEdit.second)
    }

    /** Equal but for what the new part adds: the log names the file, a found file says whether it is a folder, a transcript is evidence, a clearer hint. */
    private fun same(p: Pair<String, String>): Boolean {
        val old = p.first.substringBefore(" | log ")
        val oldLog = p.first.substringAfter(" | log ", "")
        if (p.first == p.second) return true
        val new = ADDED.fold(p.second.substringBefore(" | log ")) { s, r -> r.replace(s, "") }
        return HINT.replace(old, "hint") == HINT.replace(new, "hint") && (oldLog == "null" || oldLog == p.second.substringAfter(" | log ", ""))
    }

    private val services: List<Pair<String, () -> Throwable>> = listOf(
        "auth" to { ModelError.Auth() }, "header" to { ModelError.IllegalHeader("k") }, "quota" to { ModelError.QuotaExceeded() }, "rate" to { ModelError.RateLimited(5) },
        "refused" to { ModelError.ContentRefused() }, "missing" to { ModelError.ModelNotFound("m") }, "blocked" to { ModelError.ModelNotAvailable("m") }, "long" to { ModelError.ContextTooLong() },
        "lost" to { ModelError.Network(SocketTimeoutException("read")) }, "bare" to { ModelError.Network() },
        "unreached" to { ModelError.Network(ConnectException("no")) }, "unnamed" to { ModelError.Network(UnknownHostException("h")) },
        "proxy" to { ModelError.Proxy(ProxyFailure.Unreachable) }, "s400" to { ModelError.Server(400, "bad") }, "s500" to { ModelError.Server(500) }, "s503" to { ModelError.Server(503) },
        "garbled" to { ModelError.BadResponse("html") }, "stopped" to { OldStopped(ModelError.Auth(), "m1") }, "disk" to { IOException("disk full") },
        "memory" to { OutOfMemoryError("big") }, "cancel" to { CancellationException("stop") },
        "backup" to { ModelError.RateLimited(null).apply { addSuppressed(ModelError.Network(SocketTimeoutException("read"))) } },
    )

    /** One folder that cannot be searched does not spoil what the others gave. The failed one is still named. */
    @Test fun aSearchWithOneFailedFolderStillCounts() {
        val (old, new) = pair("search_device_files", """{"name":"bad"}""")
        assertTrue(old, "ok=false" in old)
        assertTrue(new, "ok=true" in new && """failed={"/x":"no"}""" in new)
    }

    @Test fun faultsReadTheSame() {
        val image = listOf<Pair<String, () -> Throwable>>("unsupported" to { ImageError.Unsupported("no") }, "bad" to { ImageError.BadImage("html") }, "large" to { ImageError.TooLarge(9) }, "gone" to { ImageError.NotFetched(ModelError.Network()) })
        val audio = listOf<Pair<String, () -> Throwable>>("unsupported" to { TtsError.Unsupported("no") }, "bad" to { TtsError.BadAudio("html") }, "large" to { TtsError.TooLarge(9) })
        val words = listOf<Pair<String, () -> Throwable>>("unsupported" to { TranscribeError.Unsupported("no") }, "bad" to { TranscribeError.BadAudio("x") }, "large" to { TranscribeError.TooLarge(9) })
        val clip = listOf<Pair<String, () -> Throwable>>("unsupported" to { VideoError.Unsupported("no") }, "bad" to { VideoError.BadVideo("x") }, "large" to { VideoError.TooLarge(9) }, "disk" to { IOException("full") }, "cancel" to { CancellationException("stop") })
        val film = listOf<Pair<String, () -> Throwable>>("unsupported" to { VideoModelError.Unsupported("no") }, "garbled2" to { VideoModelError.BadResponse("x") }, "late" to { VideoModelError.Timeout("t") }, "failed" to { VideoModelError.Failed("f") }, "unsure" to { VideoModelError.Unconfirmed(IOException("x")) })
        val files = listOf<Pair<String, () -> Throwable>>("sandbox" to { SandboxError("too_big", "big", true) }, "denied" to { SecurityException("secret path") }, "io" to { IOException("secret path") }, "cancel" to { CancellationException("stop") })
        val plan = listOf(
            Triple("image_generate", """{"prompt":"p"}""", "make") to services + image, Triple("image_edit", """{"paths":["/workspace/a"],"prompt":"p"}""", "read") to image + services.takeLast(4),
            Triple("image_edit", """{"paths":["/workspace/a"],"prompt":"p"}""", "make") to services + image, Triple("image_save", """{"path":"/workspace/a"}""", "save") to image + services.takeLast(4),
            Triple("audio_generate", """{"text":"p"}""", "make") to services + audio, Triple("audio_save", """{"path":"/workspace/a"}""", "save") to audio + services.takeLast(4), Triple("speak", """{"text":"p"}""", "speak") to services + audio,
            Triple("audio_transcribe", """{"path":"/workspace/a"}""", "make") to services + words, Triple("video_generate", """{"prompt":"p"}""", "make") to services + film,
            Triple("video_frames", """{"path":"/workspace/a"}""", "info") to clip, Triple("video_frames", """{"path":"/workspace/a"}""", "frames") to clip, Triple("video_frames", """{"path":"/workspace/a"}""", "empty") to clip.take(1),
            Triple("video_info", """{"path":"/workspace/a"}""", "info") to clip, Triple("video_save", """{"path":"/workspace/a"}""", "save") to clip,
            Triple("list_device_files", "{}", "list") to files, Triple("search_device_files", "{}", "search") to files, Triple("copy_device_file", """{"path":"/a"}""", "import") to files,
            Triple("update_device_directory_description", """{"path":"/a","description":"d"}""", "describe") to files,
        )
        val different = mutableListOf<String>()
        for ((step, faults) in plan) for ((name, error) in faults) for (submitted in listOf(false, true)) {
            if (submitted && step.first != "video_generate") continue
            val (old, new) = pair(step.first, step.second, Fault(step.third, error(), submitted))
            if (submitted && step.third == "make" && name !in setOf("failed", "stopped", "cancel", "unsure")) {
                // The service has the job: the same text, but no second order.
                assertTrue("$name $new", "recoverable=false" in new && "Do not order it again" in new)
                continue
            }
            if (!same(old to new) && "${step.first} $name" !in WANTED) different += "${step.first} at ${step.third}: $name\n  old $old\n  new $new"
        }
        assertTrue(different.joinToString("\n"), different.isEmpty())
    }

    /** A picture that may be paid for keeps its place in the task's allowance, one that was surely not made gives it back. */
    @Test fun theAllowanceIsCountedTheSame() {
        // A stop of the backup after a refused key: nothing was made, so nothing is counted any more.
        for ((name, error) in services) if (name != "cancel" && name != "stopped") {
            val f = Fault("make", error())
            fun left(caps: List<Capability>) = runBlocking {
                val ctx = newTestContext(false)
                caps.forEach { it.onTaskStart(ctx) }
                val t = caps.flatMap { it.tools() }.first { it.name == "image_generate" }
                (1..5).map { t.execute(Args(t.def, Json.parseToJsonElement("""{"prompt":"p","count":2}""") as JsonObject), ctx).content["error"].toString() }
            }
            assertEquals(name, left(Ports(f, false).old()), left(Ports(f, false).new()))
        }
    }

    /** A stop of the backup after an order that may have gone through: the video may be there, so it stays counted. */
    @Test fun aVideoThatMayExistStaysCounted() {
        val unsure = VideoModelError.Unconfirmed(IOException("x"))
        fun again(error: Throwable) = runBlocking {
            val ctx = newTestContext(false)
            val cap = VideoCapability(Ports(Fault(), false).video, Ports(Fault("make", error), false).film).also { it.onTaskStart(ctx) }
            val t = cap.tools().first { it.name == "video_generate" }
            List(2) { t.execute(Args(t.def, Json.parseToJsonElement("""{"prompt":"p"}""") as JsonObject), ctx).content["error"].toString() }.last()
        }
        for (e in listOf(unsure, BackupStopped(unsure, "m"), ModelError.Auth().apply { addSuppressed(unsure) })) assertEquals("\"task_video_limit_reached\"", again(e))
        assertEquals("\"video_auth_failed\"", again(ModelError.Auth()))
        assertEquals("\"video_stopped_by_user\"", again(BackupStopped(ModelError.Auth(), "m")))
    }

    @Test fun aPaidResultThatCannotBeStoredSaysSo() {
        for ((tool, args) in listOf("image_generate" to """{"prompt":"p"}""", "audio_generate" to """{"text":"p"}""")) {
            val (old, new) = pair(tool, args, Fault("store", IOException("disk full")))
            assertTrue(old, "disk full" in old && "billed" !in old)
            assertTrue(new, "disk full" in new && "billed" in new)
        }
    }

    private companion object {
        /** The user's no to a backup model ends a voice job as it ends the others, and an unreadable video answer has its own code. */
        val WANTED = setOf("audio_generate stopped", "speak stopped", "video_generate garbled")
        val ADDED = listOf(Regex(", taskLimit=1, taskUsed=1"), Regex("\"isDirectory\":(true|false),"), Regex("(?<=seen \\[)Output audio_transcribe [^\\]]*"))
        val HINT = Regex("(?<=error=\"invalid\", message=)\"[^\"]*\"")
    }
}
