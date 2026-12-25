package com.shlok.ezer.core.model.decision

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionBackupsServiceTest {
    @Test fun aRefusedKeyAnEmptyAccountAndABusyServiceMoveOnToTheBackup() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val first = SystemOneDecisionModel(server.url("/v1/systemone").toString(), "k", "jev-1.14.0", OkHttpClient())
            val model = DecisionModelWithBackups(listOf(NamedDecisionModel("a", first), NamedDecisionModel("b", DecisionModel { _, _, _, _ -> DecisionChoice("yes", 0.9) })))
            suspend fun ask(status: Int): Result<DecisionChoice> {
                server.enqueue(MockResponse().setResponseCode(status).setBody("{}"))
                return runCatching { model.choose(JsonPrimitive("x"), "Choose", mapOf("yes" to "Yes", "no" to "No"), null) }
            }
            for (status in listOf(401, 402, 403, 429, 503)) assertEquals("HTTP $status", "yes", ask(status).getOrNull()?.choice)
            assertTrue("a wrong request stays with the first", ask(400).isFailure)
        }
    }
}
