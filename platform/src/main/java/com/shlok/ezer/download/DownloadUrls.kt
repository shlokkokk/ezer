package com.shlok.ezer.download

import com.shlok.ezer.platform.EzerLinks
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

object DownloadUrls {
    private val release = "${EzerLinks.RELEASES}/download/".toHttpUrl()
    private val commit = "[0-9a-f]{40}"
    
    private val upstream = mapOf(
        "huggingface.co" to Regex("/[^/]+/[^/]+/resolve/$commit/.+"),
        "raw.githubusercontent.com" to Regex("/[^/]+/[^/]+/$commit/.+"),
    )

    
    fun requireRelease(url: String, suffix: String?) {
        val parsed = url.toHttpUrl()
        requireHttps(parsed)
        require(parsed.host == release.host)
        // GitHub takes the name of a repository in any case, and answers with the case it was created in.
        require(parsed.encodedPath.startsWith(release.encodedPath, ignoreCase = true))
        requireSuffix(parsed, suffix)
    }

    
    /** A voice pack file comes from the release page or, at a fixed commit, from where the model was published. */
    fun requirePack(url: String) {
        val parsed = url.toHttpUrl()
        if (parsed.host == release.host) return requireRelease(url, null)
        requireHttps(parsed)
        val path = requireNotNull(upstream[parsed.host]) { "not a trusted voice-pack host" }
        require(parsed.query == null && parsed.fragment == null)
        require(path.matches(parsed.encodedPath))
    }

    private fun requireHttps(parsed: HttpUrl) {
        require(parsed.isHttps && parsed.port == 443)
        require(parsed.username.isEmpty() && parsed.password.isEmpty())
    }

    private fun requireSuffix(parsed: HttpUrl, suffix: String?) {
        if (suffix != null) require(parsed.encodedPath.endsWith(suffix, ignoreCase = true))
    }
}
