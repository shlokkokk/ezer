package com.shlok.ezer.chat

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.shlok.ezer.contracts.FileTooLarge
import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.cap.sandbox.ShareRules
import com.shlok.ezer.core.engine.workspace.CheckedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID

object KeptFiles {
    
    private const val PATH_NAME = "kept"
    private const val DIR = "conversation-files"

    private fun root(context: Context) = File(context.filesDir, DIR)

    private fun dirOf(context: Context, conversationId: String) = File(root(context), safe(conversationId))

    
    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "_" }

    
    suspend fun keep(context: Context, conversationId: String, file: CheckedFile, requestedName: String): SharedFile = withContext(Dispatchers.IO) {
        val name = ShareRules.fitName(requestedName)
        if (file.size > ShareRules.MAX_BYTES) throw FileTooLarge(file.size)
        val dir = File(dirOf(context, conversationId), UUID.randomUUID().toString()).apply { mkdirs() }
        val target = File(dir, name)
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        try {
            file.input().use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        size += n
                        if (size > ShareRules.MAX_BYTES) throw FileTooLarge(size)
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                    }
                }
            }
        } catch (e: Throwable) {
            dir.deleteRecursively()
            throw e
        }
        val uri = FileProvider.getUriForFile(context, AttachFilesProvider.authority(context.packageName), target)
        SharedFile(name, size, "", uri.toString(), digest.digest().joinToString("") { "%02x".format(it) })
    }

    
    fun isKept(context: Context, uri: Uri): Boolean =
        uri.scheme == "content" && uri.authority == AttachFilesProvider.authority(context.packageName) &&
            uri.pathSegments.firstOrNull() == PATH_NAME

    
    fun deleteFor(context: Context, conversationId: String) {
        dirOf(context, conversationId).deleteRecursively()
    }
}
