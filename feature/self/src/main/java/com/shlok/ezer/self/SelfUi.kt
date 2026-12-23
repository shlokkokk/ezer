package com.shlok.ezer.self

import com.shlok.ezer.core.self.SelfScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

data class SelfFileRequest(val conversationId: String, val path: String, val name: String?)

data class SelfUiRequest(
    val id: Long,
    val screen: SelfScreen? = null,
    val file: SelfFileRequest? = null,
    val url: String? = null,
    val loginHost: String? = null,
    val newTab: Boolean = false,
    val show: Boolean = true,
    val note: String? = null,
    val atMs: Long = System.currentTimeMillis(),
)

class SelfUi {
    private val _request = MutableStateFlow<SelfUiRequest?>(null)
    val request: StateFlow<SelfUiRequest?> = _request.asStateFlow()
    private val serial = AtomicLong()

    fun requestOpen(
        screen: SelfScreen? = null,
        file: SelfFileRequest? = null,
        url: String? = null,
        loginHost: String? = null,
        newTab: Boolean = false,
        show: Boolean = true,
        note: String? = null,
    ): Long {
        val id = serial.incrementAndGet()
        _request.value = SelfUiRequest(id, screen, file, url, loginHost, newTab, show, note)
        return id
    }

    
    fun consumed(id: Long) {
        if (_request.value?.id == id) _request.value = null
    }

    interface Owner {
        val selfUi: SelfUi
    }

    companion object {
        fun of(context: android.content.Context): SelfUi = (context.applicationContext as? Owner)?.selfUi
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement SelfUi.Owner")
    }
}

internal object SelfIntents {
    const val EXTRA_SCREEN = "ezer_self_screen"
    const val EXTRA_FILE = "ezer_self_file"
    const val EXTRA_FILE_CONVERSATION = "ezer_self_file_conversation"
    const val EXTRA_FILE_NAME = "ezer_self_file_name"
    const val EXTRA_URL = "ezer_self_url"
    const val EXTRA_LOGIN_HOST = "ezer_self_login_host"
    const val EXTRA_NEW_TAB = "ezer_self_new_tab"
    const val EXTRA_SHOW = "ezer_self_show"
}
