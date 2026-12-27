package com.shlok.ezer.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.webkit.MimeTypeMap
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.contracts.WorkspaceKey
import com.shlok.ezer.contracts.AttachmentRules
import com.shlok.ezer.contracts.WorkspaceLookup
import com.shlok.ezer.core.media.VideoTake
import com.shlok.ezer.core.media.VideoError
import com.shlok.ezer.core.media.VideoGenerationPort
import com.shlok.ezer.core.media.VideoGenerationRequest
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.VideoCapabilities
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.model.VideoModel
import com.shlok.ezer.core.model.VideoModelError
import com.shlok.ezer.core.model.VideoRequest
import com.shlok.ezer.core.engine.workspace.WorkspacePaths as SandboxPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

class AndroidVideoGenerationPort(
    private val context: Context,
    private val conversationId: String,
    private val model: VideoModel,
    private val http: OkHttpClient,
    private val onProgress: suspend (VideoJobStage) -> Unit = {},
    private val onGenerated: (com.shlok.ezer.core.agent.GeneratedVideo) -> Unit = {},
) : VideoGenerationPort {
    override val modelName: String get() = model.name
    override val capabilities: VideoCapabilities get() = model.capabilities
    private val dirs by lazy { SandboxDirs(context) }
    private val workspace: File by lazy { dirs.workspace(WorkspaceKey.parse(WorkspaceLookup.of(context).workspaceWireOf(conversationId))) }

    override suspend fun generate(request: VideoGenerationRequest, onStage: suspend (VideoJobStage) -> Unit): VideoTake {
        val first = request.firstFramePath?.let { firstFrame(it) }
        val output = model.generate(
            VideoRequest(request.prompt, request.durationSec, request.aspect, request.resolution, first?.first, first?.second),
        ) { stage ->
            onStage(stage)
            onProgress(stage)
        }
        val cache = withContext(Dispatchers.IO) {
            File(context.cacheDir, CACHE_DIR).apply { mkdirs() }.let { File(it, "gen-${System.nanoTime()}.mp4") }
        }
        try {
            val bytes = output.bytes
            if (bytes != null) withContext(Dispatchers.IO) { cache.writeBytes(bytes) }
            else download(output.url ?: throw VideoModelError.BadResponse("no video bytes or url"), cache)
            val info = withContext(Dispatchers.IO) { probe(cache) }
            val path = store(cache, baseName(request.prompt))
            onGenerated(
                com.shlok.ezer.core.agent.GeneratedVideo(
                    path, info.durationMs, info.width, info.height, request.prompt, System.currentTimeMillis(),
                ),
            )
            return VideoTake(path, info.durationMs, info.width, info.height, info.poster)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { cache.delete() }
        }
    }

    
    private suspend fun firstFrame(path: String): Pair<ByteArray, String> {
        val rel = relative(path) ?: throw VideoError.Unsupported("first frame must be under ${SandboxPaths.WORKSPACE}")
        val bytes = dirs.tree.shared {
            withContext(Dispatchers.IO) {
                dirs.gate.openRead(workspace, rel).use { g ->
                    if (g.size > FIRST_FRAME_READ_MAX) throw VideoError.TooLarge(g.size)
                    g.read(0, g.size.toInt())
                }
            }
        }
        return withContext(Dispatchers.IO) {
            val (w, h) = runCatching { BitmapImageOps.size(bytes) }.getOrElse { throw VideoError.Unsupported("first frame is not an image Ezer can read") }
            if (w <= 0 || h <= 0) throw VideoError.Unsupported("first frame is not an image Ezer can read")
            if (bytes.size <= FIRST_FRAME_RAW_MAX && maxOf(w, h) <= FIRST_FRAME_SIDE) bytes to imageMime(path)
            else BitmapImageOps.toJpeg(bytes, FIRST_FRAME_SIDE, 90) to "image/jpeg"
        }
    }

    
    private suspend fun download(url: String, target: File) = coroutineScope {
        val call = http.newCall(Request.Builder().url(url).get().build())
        val cancelOnStop = launch { try { awaitCancellation() } finally { call.cancel() } }
        try {
            withContext(Dispatchers.IO) {
                try {
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) throw ModelError.Server(resp.code, "video download failed")
                        val body = resp.body ?: throw VideoModelError.BadResponse("empty download")
                        if (body.contentLength() > MAX_BYTES) throw VideoError.TooLarge(body.contentLength())
                        body.byteStream().use { input ->
                            target.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024)
                                var total = 0L
                                while (true) {
                                    ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    total += n
                                    if (total > MAX_BYTES) throw VideoError.TooLarge(total)
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                    }
                } catch (e: IOException) {
                    ensureActive()
                    throw ModelError.Network(e)
                }
            }
        } finally {
            cancelOnStop.cancel()
        }
    }

    
    private suspend fun store(cache: File, name: String): String = dirs.tree.shared {
        withContext(Dispatchers.IO) {
            val (actual, g) = dirs.gate.createNumbered(workspace, "out/video", name)
            g.use {
                try {
                    cache.inputStream().use { input ->
                        g.output().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                            }
                        }
                    }
                } catch (e: Throwable) {
                    runCatching { g.delete() }
                    throw e
                }
                "${SandboxPaths.WORKSPACE}/out/video/$actual"
            }
        }
    }

    private class Probe(val durationMs: Long?, val width: Int, val height: Int, val poster: ByteArray?)
    private fun probe(file: File): Probe {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val m = VideoProbe.meta(retriever)
            return Probe(m.durationMs, m.width, m.height, VideoProbe.frameJpeg(retriever, 0, POSTER_SIDE))
        } catch (e: Exception) {
            return Probe(null, 0, 0, null)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun baseName(prompt: String): String {
        val safe = AttachmentRules.safeName(prompt.lineSequence().firstOrNull().orEmpty().take(24)).ifBlank { "video" }
        return if (safe.substringAfterLast('.', "").isEmpty()) "$safe.mp4" else safe
    }

    private fun imageMime(path: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(path.substringAfterLast('.', "").lowercase())
            ?.takeIf { it.startsWith("image/") } ?: "image/jpeg"

    private fun relative(path: String): String? {
        val prefix = SandboxPaths.WORKSPACE + "/"
        val p = path.trim()
        if (!p.startsWith(prefix)) return null
        val rel = p.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
        return rel
    }

    companion object {
        
        const val CACHE_DIR = "video-gen"
        private const val MAX_BYTES = 1024L * 1024 * 1024
        private const val FIRST_FRAME_READ_MAX = 20L * 1024 * 1024
        private const val FIRST_FRAME_RAW_MAX = 4 * 1024 * 1024
        private const val FIRST_FRAME_SIDE = 2048
        private const val POSTER_SIDE = 640
    }
}
