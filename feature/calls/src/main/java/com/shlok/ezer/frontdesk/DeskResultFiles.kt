package com.shlok.ezer.frontdesk

import android.content.Context
import android.net.Uri
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.cap.sandbox.workspaceKeyOf
import com.shlok.ezer.core.cap.sandbox.ShareRules
import com.shlok.ezer.core.engine.frontdesk.DeskDocument
import com.shlok.ezer.chat.DeskReports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object DeskResultFiles {
    
    private val TEXT = setOf("md", "markdown", "txt", "csv", "tsv", "json", "html", "htm", "xml", "yaml", "yml", "log")

    fun documents(context: Context, conversations: ConversationStore, taskId: String): List<DeskDocument> =
        DeskReports.taskOutput(conversations, taskId).files.map { f ->
            val text = if (f.name.substringAfterLast('.', "").lowercase() in TEXT) {
                runCatching { context.contentResolver.openInputStream(Uri.parse(f.uri))?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            } else null
            DeskDocument(f.name, text)
        }

    
    suspend fun carry(context: Context, conversations: ConversationStore, sourceTask: String, child: String): List<Pair<String, Long>> {
        val files = DeskReports.taskOutput(conversations, sourceTask).files
        if (files.isEmpty()) return emptyList()
        val dirs = SandboxDirs(context)
        val root = dirs.workspace(workspaceKeyOf(context, child))
        return dirs.tree.shared {
            withContext(Dispatchers.IO) {
                files.mapNotNull { f ->
                    runCatching {
                        val input = context.contentResolver.openInputStream(Uri.parse(f.uri)) ?: return@runCatching null
                        input.use {
                            val (name, out) = dirs.gate.createNumbered(root, INBOX, ShareRules.fitName(f.name.takeIf(ShareRules::plainName) ?: "file"))
                            out.use { g -> "/workspace/$INBOX/$name" to it.copyTo(g.output()) }
                        }
                    }.getOrNull()
                }
            }
        }
    }

    private const val INBOX = "inbox"
}
