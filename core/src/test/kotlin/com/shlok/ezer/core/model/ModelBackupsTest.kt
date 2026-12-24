package com.shlok.ezer.core.model

import com.shlok.ezer.core.model.decision.DecisionChoice
import com.shlok.ezer.core.model.decision.DecisionError
import com.shlok.ezer.core.model.decision.DecisionModel
import com.shlok.ezer.core.model.decision.DecisionModelWithBackups
import com.shlok.ezer.core.model.decision.NamedDecisionModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ModelBackupsTest {
    private val picture = GeneratedImage(byteArrayOf(1), "image/png", 1, 1)

    private inner class Images(
        override val name: String,
        override val capabilities: ImageCapabilities = ImageCapabilities(true, 4, 4, ImageAspect.entries.toSet()),
        val answer: suspend (ImageRequest) -> ImageResponse = { ImageResponse(listOf(picture)) },
    ) : ImageModel {
        val asked = mutableListOf<ImageRequest>()
        override suspend fun generate(request: ImageRequest): ImageResponse {
            asked += request
            return answer(request)
        }
    }

    private class Videos(
        override val name: String,
        override val capabilities: VideoCapabilities = VideoCapabilities(),
        val work: suspend (suspend (VideoJobStage) -> Unit) -> VideoOutput = { VideoOutput() },
    ) : VideoModel {
        val asked = mutableListOf<VideoRequest>()
        override suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit): VideoOutput {
            asked += request
            return work(onProgress)
        }
    }

    private val clip = VideoRequest("a cat", 5, "16:9", "720p")

    @Test fun aPictureComesFromTheNextModelAndCarriesItsName() = runTest {
        val model = ImageModelWithBackups(listOf(Images("a") { throw ModelError.Auth() }, Images("b") { throw ModelError.RateLimited(null) }, Images("c")))
        assertEquals("a", model.name)
        assertEquals(1, model.generate(ImageRequest("cat")).images.size)
        assertEquals("c", model.name)
    }

    @Test fun refusedContentIsNotTakenToAnotherService() = runTest {
        val next = Images("b")
        assertFailsWith<ModelError.ContentRefused> { ImageModelWithBackups(listOf(Images("a") { throw ModelError.ContentRefused() }, next)).generate(ImageRequest("x")) }
        assertTrue(next.asked.isEmpty())
    }

    @Test fun aBackupThatCannotMakeThePictureIsLeftOut() = runTest {
        val square = Images("b", ImageCapabilities(false))
        val able = Images("c", ImageCapabilities(true, 1, 1, ImageAspect.entries.toSet()))
        val edit = ImageRequest("x", ImageAspect.Wide, 3, listOf(ImageReference(byteArrayOf(1), "image/png")))
        ImageModelWithBackups(listOf(Images("a") { throw ModelError.Server(503, "down") }, square, able)).generate(edit)
        assertTrue(square.asked.isEmpty())
        assertEquals("asks for as many as the model can make", 1, able.asked.single().count)
    }

    @Test fun theSwitchIsShownAndGoneAfterwards() = runTest {
        val switches = ModelSwitches()
        var seen: ModelSwitch? = null
        ImageModelWithBackups(listOf(Images("a") { throw ModelError.QuotaExceeded() }, Images("b") { seen = switches.now.value.single(); ImageResponse(listOf(picture)) }), switches)
            .generate(ImageRequest("x"))
        assertEquals("a" to "b", seen!!.failed to seen!!.next)
        assertIs<ModelError.QuotaExceeded>(seen!!.error)
        assertTrue(switches.now.value.isEmpty())
    }

    @Test fun stoppingEndsTheJobAndAsksNobodyElse() = runTest {
        val switches = ModelSwitches()
        var ended = false
        val third = Images("c")
        val job = async {
            runCatching {
                ImageModelWithBackups(listOf(Images("a") { throw ModelError.QuotaExceeded() },
                    Images("b") { try { awaitCancellation() } finally { ended = true } }, third), switches).generate(ImageRequest("x"))
            }
        }
        runCurrent()
        switches.now.value.single().stop()
        val error = job.await().exceptionOrNull()
        assertIs<ModelError.QuotaExceeded>((error as BackupStopped).reason)
        assertTrue(ended && third.asked.isEmpty() && switches.now.value.isEmpty())
    }

    @Test fun stoppingTheTaskIsNotAFailure() = runTest {
        val next = Images("b")
        val job = async { ImageModelWithBackups(listOf(Images("a") { awaitCancellation() }, next), ModelSwitches()).generate(ImageRequest("x")) }
        runCurrent()
        job.cancel()
        assertFailsWith<CancellationException> { job.await() }
        assertTrue(next.asked.isEmpty())
    }

    @Test fun twoJobsAtOnceHaveTheirOwnSwitch() = runTest {
        val switches = ModelSwitches()
        val model = ImageModelWithBackups(listOf(Images("a") { throw ModelError.QuotaExceeded() }, Images("b") { awaitCancellation() }), switches)
        val one = async { runCatching { model.generate(ImageRequest("1")) } }
        val two = async { runCatching { model.generate(ImageRequest("2")) } }
        runCurrent()
        assertEquals(2, switches.now.value.size)
        switches.now.value.first().stop()
        assertIs<BackupStopped>(one.await().exceptionOrNull())
        assertEquals(1, switches.now.value.size)
        two.cancel()
    }

    @Test fun aVideoThatAServiceTookIsNotOrderedAgain() = runTest {
        val next = Videos("b")
        val first = Videos("a") { stage -> stage(VideoJobStage.Submitted); throw ModelError.Network(java.io.IOException("gone")) }
        assertFailsWith<ModelError.Network> { VideoModelWithBackups(listOf(first, next)).generate(clip) }
        assertTrue(next.asked.isEmpty())
    }

    @Test fun aVideoThatMayBeOrderedIsNotOrderedAgain() = runTest {
        val next = Videos("b")
        val first = Videos("a") { throw VideoModelError.Unconfirmed(java.io.IOException("gone")) }
        assertFailsWith<VideoModelError.Unconfirmed> { VideoModelWithBackups(listOf(first, next)).generate(clip) }
        assertTrue(next.asked.isEmpty())
    }

    @Test fun aBackupVideoTakesTheNearestLengthAndSize() = runTest {
        val next = Videos("b", VideoCapabilities(durations = 6..10, resolutions = setOf("480p", "1080p", "768p")))
        val model = VideoModelWithBackups(listOf(Videos("a") { throw ModelError.Auth() }, Videos("tall", VideoCapabilities(aspects = setOf("9:16"))), next))
        model.generate(clip)
        assertEquals(6 to "768p", next.asked.single().let { it.durationSec to it.resolution })
        assertEquals("b", model.name)
    }

    @Test fun aDecisionMovesOnForAServiceProblemOnly() = runTest {
        val good = NamedDecisionModel("b", DecisionModel { _, _, _, _ -> DecisionChoice("yes", 0.9) })
        fun failing(e: DecisionError) = DecisionModelWithBackups(listOf(NamedDecisionModel("a") { _, _, _, _ -> throw e }, good))
        for (e in listOf(DecisionError.Network(), DecisionError.InvalidResponse(), DecisionError.Http(429), DecisionError.Http(401), DecisionError.Http(503)))
            assertEquals("yes", failing(e).choose(JsonNull, "", emptyMap(), null).choice)
        assertFailsWith<DecisionError.InvalidRequest> { failing(DecisionError.InvalidRequest()).choose(JsonNull, "", emptyMap(), null) }
        assertFailsWith<DecisionError.Http> { failing(DecisionError.Http(400)).choose(JsonNull, "", emptyMap(), null) }
    }

    private suspend inline fun <reified E : Throwable> assertFailsWith(crossinline block: suspend () -> Unit) {
        assertIs<E>(runCatching { block() }.exceptionOrNull())
    }

    private inline fun <reified E : Throwable> assertIs(error: Throwable?) =
        assertTrue("expected ${E::class.simpleName}, was $error", error is E)
}
