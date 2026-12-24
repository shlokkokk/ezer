package com.shlok.ezer.eval

import android.content.Context
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object EvalSites {
    const val SUFFIX = ".ezer-eval.test"
    val SITES = listOf("shop", "account", "health", "express", "office", "travel", "mail")
    const val LOG_HEADING = "Submissions on this site"

    val origins = SITES.map { "https://$it$SUFFIX" }

    fun loaders(context: Context): List<WebViewAssetLoader> = SITES.map { site ->
        WebViewAssetLoader.Builder().setDomain("$site$SUFFIX").addPathHandler("/", Files(context, site)).build()
    }

    
    suspend fun clearStorage() = withContext(Dispatchers.Main) {
        origins.forEach { WebStorage.getInstance().deleteOrigin(it) }
    }

    private class Files(private val context: Context, private val site: String) : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse? {
            val name = path.substringBefore('?').ifEmpty { "index.html" }.let { if (it.endsWith("/")) it + "index.html" else it }
            if (".." in name) return null
            val stream = listOf("eval-site/$site/$name", "eval-site/shared/$name")
                .firstNotNullOfOrNull { runCatching { context.assets.open(it) }.getOrNull() } ?: return null
            return WebResourceResponse(mime(name), "utf-8", stream)
        }

        private fun mime(name: String) = when (name.substringAfterLast('.')) {
            "html" -> "text/html"
            "js" -> "text/javascript"
            "css" -> "text/css"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            else -> "application/octet-stream"
        }
    }
}
