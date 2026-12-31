package com.shlok.ezer.core.cap.image

import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.model.ImageModelWithBackups
import com.shlok.ezer.core.engine.model.OpenAiImagesModel
import com.shlok.ezer.core.media.ImagePort
import com.shlok.ezer.core.media.SavedImage
import com.shlok.ezer.core.media.StoredImage
import com.shlok.ezer.core.model.GeneratedImage
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageError
import com.shlok.ezer.core.model.ImageModel
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.screen.vision.LocScreen
import com.shlok.ezer.core.tool.ActionPass
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageToolsTest {
    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
    )

    private class FakePort(private val failFirst: Throwable? = null) : ImagePort {
        override val modelName = "test-image"
        override val capabilities = ImageCapabilities(
            supportsEdit = true, maxReferences = 2, maxCount = 2,
            aspects = setOf(ImageAspect.Square, ImageAspect.Portrait),
        )
        var requests = mutableListOf<ImageRequest>()
        var savedPath: String? = null
        var savedName: String? = null

        override suspend fun generate(request: ImageRequest): ImageResponse {
            requests += request
            if (failFirst != null && requests.size == 1) throw failFirst
            return ImageResponse(List(request.count) { GeneratedImage(ByteArray(4), "image/png", 1, 1, "revised") })
        }

        override suspend fun readReference(path: String): ImageReference = ImageReference(ByteArray(4), "image/png")

        override suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String): StoredImage =
            StoredImage("/workspace/out/images/test.png", image.bytes.size, image.width, image.height)

        override suspend fun saveToGallery(path: String, name: String?): SavedImage {
            savedPath = path
            savedName = name
            return SavedImage("Pictures/Ezer/test.png", "content://ezer/test", 4)
        }
    }

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    private fun dispatcher(port: ImagePort? = FakePort(), save: Boolean = false, ask: Boolean = true, limit: Int = 8) =
        toolDispatcher(LocScreen(), image = port, imageSaveEnabled = save, imageAskBeforeSave = ask, imageMaxPerTask = limit)

    private fun call(name: String, args: String) = Part.ToolCall("c-${name.hashCode()}", name, args)

    @Test fun generateStoresAndReturnsPaths() = runTest {
        val port = FakePort()
        val d = dispatcher(port)
        val r = d.execute(call("image_generate", """{"prompt":"a cat","aspect":"1:1","count":2}"""), ActionPass()).content
        assertEquals("true", r.s("ok"))
        assertEquals("test-image", r.s("model"))
        assertEquals(2, r["images"]!!.jsonArray.size)
        assertEquals("/workspace/out/images/test.png", r["images"]!!.jsonArray[0].jsonObject.s("path"))
        assertEquals("2", r.s("taskUsed"))
        assertEquals(2, port.requests.single().count)
    }

    @Test fun generateIsNotOfferedWithoutModel() = runTest {
        val d = dispatcher(port = null)
        assertFalse("image_generate" in d.definitions().map { it.name })
        assertEquals("unknown_tool", d.execute(call("image_generate", """{"prompt":"a cat"}"""), ActionPass()).content.s("error"))
    }

    @Test fun editPassesReferencesAndNeedsThePath() = runTest {
        val port = FakePort()
        val d = dispatcher(port)
        val r = d.execute(call("image_edit", """{"paths":["/workspace/inbox/a.png"],"prompt":"make it blue"}"""), ActionPass()).content
        assertEquals("true", r.s("ok"))
        assertEquals(1, port.requests.single().references.size)
        val bad = d.execute(call("image_edit", """{"paths":["a.png","b.png","c.png"],"prompt":"x"}"""), ActionPass()).content
        assertEquals("invalid_arguments", bad.s("error"))
    }

    @Test fun saveIsOnlyOfferedWhenAllowedAndAsksByDefault() = runTest {
        val off = dispatcher(save = false)
        assertFalse("image_save" in off.definitions().map { it.name })

        val on = dispatcher(FakePort(), save = true, ask = true)
        assertTrue("image_save" in on.definitions().map { it.name })
        val risk = on.approvalRisk("image_save", JsonObject(mapOf("path" to kotlinx.serialization.json.JsonPrimitive("/workspace/out/images/a.png"))))
        assertTrue(risk?.ask != null)

        val noAsk = dispatcher(FakePort(), save = true, ask = false)
        val quiet = noAsk.approvalRisk("image_save", JsonObject(mapOf("path" to kotlinx.serialization.json.JsonPrimitive("/workspace/out/images/a.png"))))
        assertNull(quiet?.ask)
    }

    @Test fun saveWritesThroughThePort() = runTest {
        val port = FakePort()
        val d = dispatcher(port, save = true, ask = false)
        val r = d.execute(call("image_save", """{"path":"/workspace/out/images/a.png","name":"cat.png"}"""), ActionPass()).content
        assertEquals("true", r.s("ok"))
        assertEquals("Pictures/Ezer/test.png", r.s("savedAs"))
        assertEquals("/workspace/out/images/a.png", port.savedPath)
        assertEquals("cat.png", port.savedName)
    }

    @Test fun taskLimitStopsBeforeTheModelCall() = runTest {
        val port = FakePort()
        val d = dispatcher(port, limit = 2)
        val ok = d.execute(call("image_generate", """{"prompt":"a","count":2}"""), ActionPass()).content
        assertEquals("true", ok.s("ok"))
        val stopped = d.execute(call("image_generate", """{"prompt":"b"}"""), ActionPass()).content
        assertEquals("task_image_limit_reached", stopped.s("error"))
        assertEquals(1, port.requests.size)
    }

    @Test fun unsupportedAspectIsRejectedByTheModelCapabilities() = runTest {
        val d = dispatcher(FakePort())
        val r = d.execute(call("image_generate", """{"prompt":"a","aspect":"16:9"}"""), ActionPass()).content
        assertEquals("invalid_arguments", r.s("error"))
    }

    @Test fun theNameIsCheckedBeforeTheServiceIsPaid() = runTest {
        for (tool in listOf("image_generate" to "", "image_edit" to """"paths":["/workspace/inbox/a.png"],""")) {
            val port = FakePort()
            val d = dispatcher(port, limit = 1)
            val long = d.execute(call(tool.first, """{${tool.second}"prompt":"a","name":"${"n".repeat(121)}"}"""), ActionPass()).content
            assertEquals("invalid_arguments", long.s("error"))
            assertEquals(0, port.requests.size)
            assertEquals("true", d.execute(call(tool.first, """{${tool.second}"prompt":"a","name":" "}"""), ActionPass()).content.s("ok"))
        }
    }

    /** What a second request may do after the first one ended with [error], with an allowance of one. */
    private suspend fun afterFailure(error: Throwable): Pair<JsonObject, String> {
        val d = dispatcher(FakePort(error), limit = 1)
        val first = d.execute(call("image_generate", """{"prompt":"a"}"""), ActionPass()).content
        val second = d.execute(call("image_generate", """{"prompt":"b"}"""), ActionPass()).content
        return first to (second["error"]?.jsonPrimitive?.content ?: "ok")
    }

    @Test fun anImageThatMayBePaidKeepsItsAllowance() = runTest {
        val lost = listOf(
            ModelError.Network(SocketTimeoutException("timeout")), ModelError.Network(IOException("unexpected end of stream")),
            ModelError.Server(500), ModelError.Server(504), ModelError.BadResponse("no json"), ImageError.BadImage("no image"),
        )
        lost.forEach { assertEquals(it.toString(), "task_image_limit_reached", afterFailure(it).second) }
        val answer = afterFailure(lost.first()).first
        assertEquals("image_unconfirmed", answer.s("error"))
        assertEquals("false", answer.s("recoverable"))
    }

    @Test fun anImageThatWasSurelyNotMadeGivesTheAllowanceBack() = runTest {
        listOf(
            ModelError.Network(ConnectException("refused")), ModelError.Network(UnknownHostException("host")),
            ModelError.Network(SocketTimeoutException("Connect timed out")), ModelError.Auth(), ModelError.QuotaExceeded(),
            ModelError.RateLimited(null), ModelError.ContentRefused(), ModelError.ModelNotFound("m"), ModelError.Server(400), ModelError.Server(503),
            ImageError.Unsupported("no"),
        ).forEach { assertEquals(it.toString(), "ok", afterFailure(it).second) }
        assertEquals("image_network_failed", afterFailure(ModelError.Network(ConnectException("refused"))).first.s("error"))
    }

    @Test fun aRefusingBackupDoesNotHideThatTheFirstModelMayHaveBeenPaid() = runTest {
        fun model(error: Throwable) = object : ImageModel {
            override val name = "m"
            override val capabilities = ImageCapabilities(supportsEdit = false)
            override suspend fun generate(request: ImageRequest): ImageResponse = throw error
        }
        suspend fun errorOf(first: Throwable): Throwable = runCatching {
            ImageModelWithBackups(listOf(model(first), model(ModelError.Auth()))).generate(ImageRequest("a"))
        }.exceptionOrNull()!!
        assertEquals("task_image_limit_reached", afterFailure(errorOf(ModelError.Network(SocketTimeoutException("timeout")))).second)
        assertEquals("ok", afterFailure(errorOf(ModelError.QuotaExceeded())).second)
    }

    @Test fun anImageThatCannotBeDownloadedKeepsItsAllowance() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"url":"${server.url("/a.png")}"}]}"""))
            server.enqueue(MockResponse().setResponseCode(403))
            val model = OpenAiImagesModel(server.url("/").toString().trimEnd('/'), "k", "m", ImageCapabilities(false), OkHttpClient())
            val error = runCatching { model.generate(ImageRequest("a")) }.exceptionOrNull()!!
            val (first, second) = afterFailure(error)
            assertEquals("image_bad_response", first.s("error"))
            assertEquals("task_image_limit_reached", second)
        }
    }
}
