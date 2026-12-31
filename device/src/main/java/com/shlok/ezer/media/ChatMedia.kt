package com.shlok.ezer.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.contracts.WorkspaceKey
import com.shlok.ezer.cap.web.UploadStaging
import com.shlok.ezer.contracts.WorkspaceLookup
import com.shlok.ezer.core.engine.workspace.WorkspacePaths as SandboxPaths
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ChatMedia(
    private val context: Context,
    private val workspace: WorkspaceLookup? = null,
    private val playAudio: suspend (ByteArray, String) -> Unit = { _, _ -> },
    private val synthesizeSpeech: suspend (String) -> Unit = {},
) {

    
    suspend fun playWorkspaceAudio(conversationId: String, path: String) {
        val prefix = SandboxPaths.WORKSPACE + "/"
        if (!path.startsWith(prefix)) return
        val rel = path.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return
        val dirs = SandboxDirs(context)
        val key = WorkspaceKey.parse((workspace ?: WorkspaceLookup.of(context)).workspaceWireOf(conversationId))
        val bytes = dirs.tree.shared {
            dirs.gate.openRead(dirs.workspace(key), rel).use { g ->
                if (g.size > 20L * 1024 * 1024) null else g.read(0, g.size.toInt())
            }
        } ?: return
        val mime = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(path.substringAfterLast('.', "").lowercase())
            ?.takeIf { it.startsWith("audio/") } ?: "audio/wav"
        playAudio(bytes, mime)
    }

    
    suspend fun speak(
        text: String,
        synthesize: suspend (String) -> Unit = synthesizeSpeech,
    ) = synthesize(text)

    
    suspend fun playWorkspaceVideo(conversationId: String, path: String) {
        val dirs = SandboxDirs(context)
        val root = File(context.cacheDir, VIDEO_PLAY_DIR)
        val staging = UploadStaging(
            root,
            dirs.gate,
            maxFileBytes = AndroidVideoPort.MAX_BYTES,
            maxTotalBytes = AndroidVideoPort.MAX_BYTES,
        )
        val staged = dirs.tree.shared {
            withContext(Dispatchers.IO) {
                root.listFiles()?.forEach { it.deleteRecursively() }
                staging.stage(dirs.workspace(WorkspaceKey.parse((workspace ?: WorkspaceLookup.of(context)).workspaceWireOf(conversationId))), listOf(path))
            }
        }
        val file = (staged as? UploadStaging.Result.Ok)?.staged?.files?.firstOrNull() ?: return
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.videoplay", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    
    suspend fun videoPoster(conversationId: String, path: String): Bitmap? =
        AndroidVideoPort(context, conversationId).poster(path, maxSide = 320)

    companion object {
        
        const val VIDEO_PLAY_DIR = "videoplay"
    }
}
