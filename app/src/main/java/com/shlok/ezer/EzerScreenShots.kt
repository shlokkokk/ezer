package com.shlok.ezer

import android.content.Context
import android.util.LruCache
import com.shlok.ezer.ui.components.screenThumbnail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.shlok.ezer.chat.UserScreenFiles
import com.shlok.ezer.ui.components.ScreenShots
import com.shlok.ezer.ui.components.ShownScreen

/** Screens saved with a chat, with the last few kept in memory. */
internal class StoredScreenShots(private val context: Context) : ScreenShots {
    private val cache = LruCache<String, ShownScreen>(24)

    override suspend fun load(conversationId: String, id: String): ShownScreen? = withContext(Dispatchers.IO) {
        val key = "$conversationId/$id"
        cache.get(key)?.let { return@withContext it }
        val files = UserScreenFiles.of(context)
        val screen = files.screen(conversationId, id) ?: return@withContext null
        val thumb = if (screen.blocked) null else files.image(conversationId, id)?.let(::screenThumbnail)
        ShownScreen(screen, thumb).also { cache.put(key, it) }
    }
}
