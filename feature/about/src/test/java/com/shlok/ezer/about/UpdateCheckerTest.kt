package com.shlok.ezer.about

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateCheckerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private var github: MockResponse = MockResponse().setResponseCode(500)
    private val hits = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var clock = 1_000_000_000L

    @Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                hits += request.path.orEmpty()
                return github
            }
        }
        server.start()
    }

    @After
    fun stop() = server.shutdown()

    private fun checker(current: String = "0.1.0", abis: List<String> = emptyList()) = UpdateChecker(
        tmp.root.resolve("update.json"), current,
        releaseApi = server.url("/api").toString(),
        releasesUrl = server.url("/releases").toString(),
        now = { clock },
        deviceAbis = abis,
    )

    private fun release(tag: String, notes: String = "- new thing") =
        MockResponse().setBody("""{"tag_name":"$tag","name":"Ezer $tag","body":"$notes","html_url":"https://github.com/shlokkokk/Ezer/releases/tag/$tag","assets":[]}""")

    @Test
    fun newerReleaseFromGitHubShowsUpdate() = runTest {
        github = release("v0.2.0")
        val c = checker()
        c.check(manual = true)
        val s = c.state.value
        assertEquals(CheckStatus.Done, s.status)
        assertEquals("0.2.0", s.update?.version)
        assertTrue(s.hasUpdate)
        assertEquals(1, s.manualRounds)
        assertEquals(listOf("/api"), hits)
        val req = server.takeRequest()
        assertEquals("application/vnd.github+json", req.getHeader("Accept"))
        assertTrue(req.getHeader("User-Agent")!!.startsWith("Ezer/"))
    }

    @Test
    fun sameVersionIsUpToDate() = runTest {
        github = release("v0.1.0")
        val c = checker()
        c.check(manual = true)
        assertEquals(CheckStatus.Done, c.state.value.status)
        assertNull(c.state.value.update)
        assertEquals("0.1.0", c.state.value.latest?.version)
    }

    
    @Test
    fun rateLimitOnApiAndPageIsAFailure() = runTest {
        github = MockResponse().setResponseCode(403).setBody("""{"message":"API rate limit exceeded"}""")
        val c = checker()
        c.check(manual = true)
        assertEquals(listOf("/api", "/releases/latest"), hits)
        assertEquals(CheckStatus.Failed, c.state.value.status)
        assertNull(c.state.value.update)
    }

    
    
    @Test
    fun sameVersionPreservesNotesAndOnlyReusesIntegrityForSameApk() = runTest {
        fun metadata(url: String, notes: String, integrity: String) = MockResponse().setBody(
            """{"tag_name":"v0.2.0","body":"$notes","assets":[{"name":"Ezer.apk","browser_download_url":"$url"$integrity}]}"""
        )
        val c = checker()
        github = metadata("https://example.com/a.apk", "release notes", ",\"size\":123,\"digest\":\"sha256:abc\"")
        c.check(manual = true)
        github = metadata("https://example.com/a.apk", "", "")
        c.check(manual = true)
        assertEquals("release notes", c.state.value.latest?.notes)
        assertEquals(123L, c.state.value.latest?.apkSize)
        assertEquals("sha256:abc", c.state.value.latest?.apkDigest)
        github = metadata("https://example.com/b.apk", "", "")
        c.check(manual = true)
        assertEquals("release notes", c.state.value.latest?.notes)
        assertEquals("https://example.com/a.apk", c.state.value.latest?.apkUrl)
        assertEquals(123L, c.state.value.latest?.apkSize)
        assertEquals("sha256:abc", c.state.value.latest?.apkDigest)
        val reopened = checker()
        reopened.load()
        assertEquals(c.state.value.latest, reopened.state.value.latest)
    }

    @Test
    fun moreCompleteAttachmentReplacesDifferentUrl() = runTest {
        val c = checker()
        github = MockResponse().setBody(
            """{"tag_name":"v0.2.0","assets":[{"name":"Ezer.apk","browser_download_url":"https://example.com/a.apk","size":456}]}"""
        )
        c.check(manual = true)
        github = MockResponse().setBody(
            """{"tag_name":"v0.2.0","assets":[{"name":"Ezer.apk","browser_download_url":"https://example.com/b.apk","size":123,"digest":"sha256:other"}]}"""
        )
        c.check(manual = true)
        assertEquals("https://example.com/b.apk", c.state.value.latest?.apkUrl)
        assertEquals(123L, c.state.value.latest?.apkSize)
        assertEquals("sha256:other", c.state.value.latest?.apkDigest)
    }

    @Test
    fun releasePageGuessAndApiAnswerMergeInBothOrders() = runTest {
        var officialAvailable = false
        var fallbackAvailable = true
        val architectureUrl = "https://example.com/Ezer-v0.2.0-arm64.apk"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/api" && officialAvailable -> MockResponse().setBody(
                        """{"tag_name":"v0.2.0","body":"notes","assets":[{"name":"Ezer-v0.2.0-arm64.apk","browser_download_url":"$architectureUrl","size":123,"digest":"sha256:abc"}]}"""
                    )
                    path == "/api" -> MockResponse().setResponseCode(403)
                    path.endsWith("/releases/latest") && fallbackAvailable ->
                        MockResponse().setResponseCode(302).setHeader("Location", "/releases/tag/v0.2.0")
                    path.endsWith("/releases/expanded_assets/v0.2.0") -> MockResponse().setBody("")
                    else -> MockResponse().setResponseCode(500)
                }
            }
        }
        val c = checker(abis = listOf("arm64-v8a"))
        c.check(manual = true)
        assertTrue(c.state.value.latest!!.apkUrl!!.endsWith("/Ezer-v0.2.0.apk"))

        officialAvailable = true
        fallbackAvailable = false
        c.check(manual = true)
        assertEquals(architectureUrl, c.state.value.latest?.apkUrl)
        assertEquals(123L, c.state.value.latest?.apkSize)
        assertEquals("sha256:abc", c.state.value.latest?.apkDigest)

        officialAvailable = false
        fallbackAvailable = true
        c.check(manual = true)
        assertEquals(architectureUrl, c.state.value.latest?.apkUrl)
        assertEquals(123L, c.state.value.latest?.apkSize)
        assertEquals("sha256:abc", c.state.value.latest?.apkDigest)
        val reopened = checker(abis = listOf("arm64-v8a"))
        reopened.load()
        assertEquals(c.state.value.latest, reopened.state.value.latest)
    }

    @Test
    fun publishedIncompatibleAssetsReplaceTheCachedGuessedUrl() = runTest {
        var assetsAvailable = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.endsWith("/api") -> MockResponse().setResponseCode(403)
                    path.endsWith("/releases/latest") ->
                        MockResponse().setResponseCode(302).setHeader("Location", "/releases/tag/v0.2.0")
                    assetsAvailable -> MockResponse().setBody(
                        """<ul><li><a href="/releases/download/v0.2.0/Ezer-v0.2.0-arm64.apk">arm64</a></li></ul>""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        checker().apply {
            check(manual = true)
            assertNotNull(state.value.update?.apkUrl)
        }
        val restarted = checker()
        assetsAvailable = true
        restarted.check(manual = true)
        assertNotNull(restarted.state.value.update)
        assertNull(restarted.state.value.update?.apkUrl)
        assetsAvailable = false
        restarted.check(manual = true)
        assertNull(restarted.state.value.update?.apkUrl)
    }

    @Test
    fun switchingToArchitectureDoesNotReuseUniversalIntegrity() = runTest {
        val c = checker(abis = listOf("arm64-v8a"))
        github = MockResponse().setBody(
            """{"tag_name":"v0.2.0","assets":[{"name":"Ezer-v0.2.0.apk","browser_download_url":"https://example.com/Ezer-v0.2.0.apk","size":456,"digest":"sha256:universal"}]}"""
        )
        c.check(manual = true)
        github = MockResponse().setBody(
            """{"tag_name":"v0.2.0","assets":[{"name":"Ezer-v0.2.0-arm64.apk","browser_download_url":"https://example.com/Ezer-v0.2.0-arm64.apk"}]}"""
        )
        c.check(manual = true)
        assertEquals("https://example.com/Ezer-v0.2.0.apk", c.state.value.latest?.apkUrl)
        assertEquals("sha256:universal", c.state.value.latest?.apkDigest)
        github = MockResponse().setBody(
            """{"tag_name":"v0.2.0","assets":[{"name":"Ezer-v0.2.0-arm64.apk","browser_download_url":"https://example.com/Ezer-v0.2.0-arm64.apk","size":123,"digest":"sha256:arm64"}]}"""
        )
        c.check(manual = true)
        assertEquals("https://example.com/Ezer-v0.2.0-arm64.apk", c.state.value.latest?.apkUrl)
        assertEquals(123L, c.state.value.latest?.apkSize)
        assertEquals("sha256:arm64", c.state.value.latest?.apkDigest)
    }

    @Test
    fun officialRollbackReplacesPersistedUpdate() = runTest {
        val c = checker()
        github = release("v0.3.0")
        c.check(manual = true)
        val restarted = checker()
        restarted.load()
        github = release("v0.1.0")
        restarted.check(manual = true)
        assertEquals(CheckStatus.Done, restarted.state.value.status)
        assertEquals("0.1.0", restarted.state.value.latest?.version)
        assertNull(restarted.state.value.update)
        val reopened = checker()
        reopened.load()
        assertEquals("0.1.0", reopened.state.value.latest?.version)
        assertNull(reopened.state.value.update)
    }

    @Test
    fun legacyRecordHasUnknownAuthorityUntilOfficialRefresh() = runTest {
        val url = "https://example.com/Ezer.apk"
        github = MockResponse().setBody(
            """{"tag_name":"v0.2.0","assets":[{"name":"Ezer.apk","browser_download_url":"$url","digest":"sha256:legacy"}]}"""
        )
        checker().check(manual = true)
        val file = tmp.root.resolve("update.json")
        val record = kotlinx.serialization.json.Json.parseToJsonElement(file.readText()) as kotlinx.serialization.json.JsonObject
        file.writeText(kotlinx.serialization.json.JsonObject(record - "latestOfficial").toString())

        github = MockResponse().setBody(
            """{"tag_name":"v0.2.0","assets":[{"name":"Ezer.apk","browser_download_url":"$url"}]}"""
        )
        val migrated = checker()
        migrated.load()
        assertEquals("0.2.0", migrated.state.value.latest?.version)
        assertNull(migrated.state.value.latest?.apkDigest)
        migrated.check(manual = true)
        assertNull(migrated.state.value.latest?.apkDigest)
    }

    @Test
    fun aRecordFromADownloadMirrorIsForgotten() = runTest {
        github = release("v9.0.0")
        checker().check(manual = true)
        val file = tmp.root.resolve("update.json")
        file.writeText(file.readText().replace("\"latestOfficial\":true", "\"latestOfficial\":false"))
        val restarted = checker()
        restarted.load()
        assertNull(restarted.state.value.update)
        assertFalse("still remembers when it last looked", file.readText().isEmpty())
        github = release("v0.2.0")
        restarted.check(manual = true)
        assertEquals("0.2.0", restarted.state.value.update?.version)
    }

    @Test
    fun aFailedCheckKeepsTheUpdateFoundBefore() = runTest {
        github = release("v0.3.0")
        checker().check(manual = true)
        github = MockResponse().setResponseCode(500)
        val c = checker()
        c.check(manual = true)
        assertEquals(CheckStatus.Failed, c.state.value.status)
        assertEquals("0.3.0", c.state.value.update?.version)
    }

    @Test
    fun rateLimitedApiFallsBackToTheReleasePage() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api" -> MockResponse().setResponseCode(429)
                "/releases/latest" -> MockResponse().setResponseCode(302).setHeader("Location", "/releases/tag/v0.2.0")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val c = checker()
        c.check(manual = true)
        assertEquals(CheckStatus.Done, c.state.value.status)
        assertEquals("0.2.0", c.state.value.update?.version)
    }

    
    @Test
    fun manualFailureIsReported() = runTest {
        val c = checker()
        c.check(manual = true)
        assertEquals(CheckStatus.Failed, c.state.value.status)
        assertEquals(1, c.state.value.manualRounds)
        assertNull(c.state.value.update)
    }

    
    @Test
    fun autoCheckIsSilentAndRunsOnEveryOpenButNotInBursts() = runTest {
        val c = checker()
        assertTrue(c.autoCheck())
        assertEquals(CheckStatus.Idle, c.state.value.status)
        assertEquals(0, c.state.value.manualRounds)
        val before = hits.size
        clock += UpdateSchedule.MIN_GAP_MS - 1
        assertFalse(c.autoCheck())
        assertEquals(before, hits.size)
        clock += 1
        github = release("v0.2.0")
        assertTrue(c.autoCheck())
        assertEquals("0.2.0", c.state.value.update?.version)
        assertEquals(CheckStatus.Idle, c.state.value.status)
    }

    
    @Test
    fun foundUpdateSurvivesRestart() = runTest {
        github = release("v0.2.0")
        checker().autoCheck()
        github = MockResponse().setResponseCode(500)

        val again = checker()
        again.load()
        assertEquals("0.2.0", again.state.value.update?.version)
        assertFalse("just checked", again.autoCheck())

        val upgraded = checker(current = "0.2.0")
        upgraded.load()
        assertNull(upgraded.state.value.update)
        assertNotNull(upgraded.state.value.latest)
    }

    
    @Test
    fun concurrentAutoChecksHitGitHubOnce() = runTest {
        github = release("v0.2.0")
        val c = checker()
        val ran = listOf(async { c.autoCheck() }, async { c.autoCheck() }).awaitAll()
        assertEquals(1, ran.count { it })
        assertEquals(1, hits.size)
        clock += 10 * 60 * 1000L
        assertTrue(c.autoCheck())
        assertEquals(2, hits.size)
    }

    @Test
    fun scheduleRules() {
        assertTrue(UpdateSchedule.due(null, 5))
        assertFalse(UpdateSchedule.due(1_000, 1_000 + UpdateSchedule.MIN_GAP_MS - 1))
        assertTrue(UpdateSchedule.due(1_000, 1_000 + UpdateSchedule.MIN_GAP_MS))
        assertTrue("clock moved back", UpdateSchedule.due(10_000, 5_000))
    }
}
