package com.shlok.ezer.browser

import com.shlok.ezer.cap.web.WebDownloads

internal object PageDownloads {
    
    const val MAX_BYTES = 20L shl 20

    enum class Kind { WEB, BLOB, DATA }

    
    data class LocalSave(val name: String?, val tooLarge: Boolean = false)

    
    fun kind(url: String): Kind? = when {
        url.startsWith("http://", true) || url.startsWith("https://", true) -> Kind.WEB
        url.startsWith("blob:", true) -> Kind.BLOB
        url.startsWith("data:", true) -> Kind.DATA
        else -> null
    }

    
    fun normalized(url: String): String {
        val colon = url.indexOf(':')
        if (colon <= 0) return url
        val lower = url.substring(0, colon).lowercase()
        if (lower != "http" && lower != "https" && lower != "blob" && lower != "data") return url
        return lower + url.substring(colon)
    }

    
    fun name(contentDisposition: String?, pageName: String?, mime: String?): String =
        WebDownloads.fileName(contentDisposition, "", mime, suggested = pageName)

    
    fun mimeOf(raw: String?): String? =
        raw?.substringBefore(';')?.trim()?.lowercase()?.takeIf { MIME.matches(it) }

    private val MIME = Regex("""^[a-z0-9!#${'$'}&^_.+-]+/[a-z0-9!#${'$'}&^_.+-]+$""")
}
