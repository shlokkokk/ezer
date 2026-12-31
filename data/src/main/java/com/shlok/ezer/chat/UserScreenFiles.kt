package com.shlok.ezer.chat

import android.content.Context
import com.shlok.ezer.contracts.WorkspaceFiles
import com.shlok.ezer.core.engine.screen.user.CapturedScreen
import com.shlok.ezer.core.engine.screen.user.UserScreen
import com.shlok.ezer.core.engine.screen.user.UserScreenJson
import com.shlok.ezer.core.engine.screen.user.UserScreenSource
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class UserScreenFiles(private val files: WorkspaceFiles) {
    
    suspend fun save(conversationId: String, shot: CapturedScreen): UserScreen = files.tree.shared {
        withContext(Dispatchers.IO) {
            val id = "s" + UUID.randomUUID().toString().replace("-", "").take(12)
            val screen = shot.screen.copy(id = id)
            val ws = files.dirOf(conversationId)
            ws.mkdirs()
            shot.jpeg?.let { files.gate.replace(ws, "$DIR/$id.jpg", it) }
            files.gate.replace(ws, "$DIR/$id.json", UserScreenJson.encode(screen).toByteArray())
            screen
        }
    }

    suspend fun screen(conversationId: String, id: String): UserScreen? = read(conversationId, "$id.json")?.let { UserScreenJson.decode(String(it)) }

    suspend fun image(conversationId: String, id: String): ByteArray? = read(conversationId, "$id.jpg")

    
    fun source(conversationId: String): UserScreenSource = object : UserScreenSource {
        override suspend fun screen(id: String) = this@UserScreenFiles.screen(conversationId, id)
        override suspend fun image(id: String) = this@UserScreenFiles.image(conversationId, id)
    }

    private suspend fun read(conversationId: String, name: String): ByteArray? = withContext(Dispatchers.IO) {
        if (!SAFE.matches(name)) return@withContext null
        runCatching {
            files.gate.openRead(files.dirOf(conversationId), "$DIR/$name").use { f ->
                if (f.size > MAX_BYTES) null else f.read(0, f.size.toInt())
            }
        }.getOrNull()
    }

    interface Owner {
        val userScreens: UserScreenFiles
    }

    companion object {
        fun of(context: Context): UserScreenFiles = (context.applicationContext as? Owner)?.userScreens
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement UserScreenFiles.Owner")

        private const val DIR = "screens"
        private const val MAX_BYTES = 20L shl 20
        private val SAFE = Regex("^[A-Za-z0-9_-]{1,64}\\.(jpg|json)$")
    }
}
