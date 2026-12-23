package com.shlok.ezer.about

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import com.shlok.ezer.platform.EzerLinks

internal object UpdateProbe {
    private const val MAX_METADATA_BYTES = 2L * 1024 * 1024

    
    private val TAG = Regex("""releases/tag/([A-Za-z0-9._+-]+)""")

    
    private val APK = Regex("""releases/download/[^"'\s<>]+?/([^"'/\s<>]+\.apk)""", RegexOption.IGNORE_CASE)

    private val DIGEST = Regex("""sha256:[0-9a-fA-F]{64}""")
    private val ROW = Regex("<li\\b", RegexOption.IGNORE_CASE)

    suspend fun fetch(
        client: OkHttpClient,
        source: String,
        apiUrl: String,
        releasesUrl: String,
        deviceAbis: List<String>,
        userAgent: String,
    ): ReleaseInfo? {
        var apiFailure: Throwable? = null
        val api = try {
            get(client, source + apiUrl, userAgent, json = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: MetadataTooLarge) {
            return null
        } catch (e: Exception) {
            apiFailure = e
            null
        }
        if (api != null) {
            try {
                Releases.fromGitHub(api, deviceAbis)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }?.let { return it }
        }
        if (source.isEmpty() && apiFailure is HttpFailure) return null

        val base = releasesUrl.trimEnd('/')
        val tag = try {
            latestTag(client, source + base + "/latest", userAgent)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        val assetsPage = try {
            get(client, source + base + "/expanded_assets/$tag", userAgent, json = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: MetadataTooLarge) {
            return null
        } catch (_: Exception) {
            null
        }
        val assets = assetsPage?.takeIf(String::isNotBlank)?.let { parseAssets(it, tag, base) }
        return Releases.fromPage(tag, assets, deviceAbis, base)
    }

    private val testClient by lazy { UpdateChecker.defaultClient() }

    
    suspend fun test(
        prefix: String,
        client: OkHttpClient = testClient,
        apiUrl: String = EzerLinks.LATEST_RELEASE_API,
        releasesUrl: String = EzerLinks.RELEASES,
        timeoutMs: Long = 12_000L,
    ): ReleaseInfo? = withTimeoutOrNull(timeoutMs) {
        try {
            fetch(client, prefix, apiUrl, releasesUrl, emptyList(), "Ezer")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    
    private suspend fun latestTag(client: OkHttpClient, url: String, userAgent: String): String? {
        val noRedirect = client.newBuilder().followRedirects(false).build()
        val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
        return execute(noRedirect, request) { resp ->
            if (resp.code in 300..399) resp.header("Location")?.let(::tagIn)
            else if (!resp.isSuccessful) null
            else tagIn(resp.readMetadata())
        }
    }

    private fun tagIn(text: String): String? = TAG.find(text)?.groupValues?.get(1)

    private suspend fun get(client: OkHttpClient, url: String, userAgent: String, json: Boolean): String {
        val builder = Request.Builder().url(url).header("User-Agent", userAgent)
        if (json) {
            builder.header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
        }
        return execute(client, builder.build()) { resp ->
            if (!resp.isSuccessful) throw HttpFailure(resp.code)
            resp.readMetadata()
        }
    }

    
    private fun Response.readMetadata(): String {
        val metadata = body ?: throw IOException("empty body")
        if (metadata.contentLength() > MAX_METADATA_BYTES || metadata.source().request(MAX_METADATA_BYTES + 1)) {
            throw MetadataTooLarge()
        }
        return metadata.string()
    }

    private suspend fun <T> execute(client: OkHttpClient, request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use(read)
                        continuation.resume(result)
                    } catch (e: Exception) {
                        continuation.resumeWithException(e)
                    }
                }
            })
        }

    
    private fun parseAssets(html: String, tag: String, base: String): List<Releases.ReleaseAsset> {
        val byName = LinkedHashMap<String, String?>()
        for (row in ROW.split(html).drop(1)) {
            val name = APK.find(row)?.groupValues?.get(1) ?: continue
            val digests = DIGEST.findAll(row).map { it.value }.distinct().toList()
            if (name !in byName) byName[name] = digests.singleOrNull()
            if (byName.size >= 32) break
        }
        if (byName.isEmpty()) {
            APK.findAll(html).forEach { match ->
                val name = match.groupValues[1]
                if (name !in byName) byName[name] = null
            }
        }
        return byName.map { (name, digest) ->
            Releases.ReleaseAsset(name, "$base/download/$tag/$name", null, digest)
        }
    }

    private class HttpFailure(val code: Int) : IOException("HTTP $code")
    private class MetadataTooLarge : IOException("update metadata exceeds $MAX_METADATA_BYTES bytes")
}
