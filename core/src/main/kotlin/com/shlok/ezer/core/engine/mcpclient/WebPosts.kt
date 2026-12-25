package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.net.newCallSentOnce
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** The POST requests of both network links: never sent twice, never redirected, and all of them can be stopped at once. */
internal class WebPosts(http: OkHttpClient, timeoutSec: Int) {
    private val client = http.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .writeTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS).build()
    private val running: MutableSet<Call> = ConcurrentHashMap.newKeySet()
    @Volatile private var stopped = false

    suspend fun <T> post(request: Request.Builder, text: String, trip: Trip, read: suspend (Call) -> T): T {
        val call = client.newCallSentOnce(request.post(Letter(text.toByteArray(), trip)).build())
        running += call
        try {
            // stop() may have gone through the list just before this call was in it.
            if (stopped) call.cancel()
            return read(call)
        } finally {
            running -= call
        }
    }

    fun inBackground(request: Request) = client.newCall(request).enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = Unit
        override fun onResponse(call: Call, response: Response) = response.close()
    })

    fun stop() {
        stopped = true
        running.forEach(Call::cancel)
    }

    /** Asks [trip] at the last moment before the message leaves. */
    private class Letter(private val bytes: ByteArray, private val trip: Trip) : RequestBody() {
        override fun contentType(): MediaType = JSON
        override fun contentLength() = bytes.size.toLong()
        override fun writeTo(sink: BufferedSink) {
            if (!trip.leave()) throw IOException("nobody waits for this request any more")
            sink.write(bytes)
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** Also for an address of the wrong kind. The text never shows it, since it can contain a key. */
        fun address(url: String): HttpUrl = url.toHttpUrlOrNull() ?: throw McpClientException("invalid MCP server URL")

        fun checkedTimeout(timeoutSec: Int) = require(timeoutSec in 1..600) { "timeoutSec must be 1..600" }

        /** Null when all is well. After a 408 or a fault of the server nobody knows whether it acted. */
        fun refusal(status: Int, method: String): Exception? {
            val text = "MCP server returned HTTP $status for $method"
            return when {
                status in 200..299 -> null
                status == 401 -> McpLoginRefusedException(text)
                status == 408 || status >= 500 -> McpAnswerLostException(text)
                else -> McpClientException(text)
            }
        }
    }
}
