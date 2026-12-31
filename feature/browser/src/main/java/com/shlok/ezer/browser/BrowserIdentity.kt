package com.shlok.ezer.browser

import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

object BrowserIdentity {
    
    fun mobile(loginForEzer: Boolean, agentMobile: Boolean, userDesktop: Boolean): Boolean =
        if (loginForEzer) agentMobile else !userDesktop

    
    fun loginFlow(site: FavoriteSite): Boolean = !site.loggedIn
}

class UserSiteModes(dir: File) {
    private val file = File(dir, FILE)
    private val desktop = LinkedHashSet<String>()

    init {
        runCatching {
            if (file.isFile) {
                (Json.parseToJsonElement(file.readText()) as? JsonArray)?.forEach { e ->
                    (e as? JsonPrimitive)?.contentOrNull?.let(::key)?.let { desktop += it }
                }
            }
        }
    }

    @Synchronized
    fun isDesktop(host: String?): Boolean {
        var h = host?.let(::key) ?: return false
        while (true) {
            if (h in desktop) return true
            val dot = h.indexOf('.')
            if (dot < 0) return false
            h = h.substring(dot + 1)
        }
    }

    
    @Synchronized
    fun set(host: String, desktop: Boolean) {
        val k = key(host) ?: return
        if (desktop) this.desktop += k
        else this.desktop.removeAll { k == it || k.endsWith(".$it") }
        save()
    }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            AtomicFiles.write(file, JsonArray(desktop.map(::JsonPrimitive)).toString(), durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
    }

    private companion object {
        const val FILE = "browser_site_modes.json"

        fun key(host: String): String? =
            host.trim().trimEnd('.').lowercase().removePrefix("www.").takeIf { it.isNotEmpty() && ' ' !in it && '/' !in it }
    }
}
