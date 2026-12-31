package com.shlok.ezer.teach

import com.shlok.ezer.core.engine.teach.TeachCodec
import com.shlok.ezer.core.engine.teach.TeachSession
import com.shlok.ezer.core.engine.teach.TeachSkill
import com.shlok.ezer.core.engine.teach.TeachTrace
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import java.io.File

class TeachFiles(dir: File) {
    private val root = File(dir, "teach")
    private val file = File(root, "session.json")

    @Synchronized fun load(): TeachSession? {
        if (!file.isFile) return null
        val text = try {
            file.readText()
        } catch (e: Exception) {
            delete()
            return null
        }
        val session = try {
            TeachCodec.decode(text)
        } catch (e: Exception) {
            delete()
            return null
        }
        if (!TeachSkill.ID.matches(session.id)) {
            delete()
            return null
        }
        val redacted = TeachTrace.redactStored(session)
        if (redacted != session) runCatching { save(redacted) }
        return redacted
    }

    @Synchronized fun save(session: TeachSession) {
        if (!TeachSkill.ID.matches(session.id)) return
        root.mkdirs()
        AtomicFiles.write(file, TeachCodec.encode(session), durable = false)
    }

    @Synchronized fun delete() {
        root.deleteRecursively()
    }
}
