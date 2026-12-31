package com.shlok.ezer.chat.ui

import com.shlok.ezer.core.engine.workspace.WorkspacePaths as SandboxPaths
import com.shlok.ezer.ui.MarkdownModel

fun outputRefsParsed(answer: String): AttachmentMessage.Parsed {
    val items = MarkdownModel.workspaceRefs(answer)
        .filter { SandboxPaths.normalize(it) != null }
        .map { AttachmentMessage.Item(it, size = "") }
    return AttachmentMessage.Parsed(photos = items.filter { it.photo }, files = items.filterNot { it.photo }, words = "")
}
