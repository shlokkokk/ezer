package com.shlok.ezer.export.html

import org.commonmark.renderer.html.DefaultUrlSanitizer
import org.commonmark.renderer.html.UrlSanitizer
import java.net.URLEncoder

internal object HtmlText {
    fun escape(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    
    fun link(url: String): String? {
        val trimmed = url.trim()
        if (!isRemote(trimmed)) return null
        return escape(trimmed)
    }

    
    fun assetPath(fileName: String): String =
        "assets/" + URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")

    
    fun urlSanitizer(): UrlSanitizer {
        val delegate = DefaultUrlSanitizer(listOf("http", "https"))
        return object : UrlSanitizer {
            override fun sanitizeLinkUrl(url: String): String =
                if (isRemote(url.trim())) delegate.sanitizeLinkUrl(url) else ""

            override fun sanitizeImageUrl(url: String): String {
                val trimmed = url.trim()
                if (SAFE_DATA_IMAGE.containsMatchIn(trimmed)) return trimmed
                return if (isRemote(trimmed)) delegate.sanitizeImageUrl(url) else ""
            }
        }
    }

    private val SAFE_DATA_IMAGE = Regex("^data:image/(?:png|gif|jpeg|webp)(?:[;,]|$)", RegexOption.IGNORE_CASE)

    private fun isRemote(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
}
