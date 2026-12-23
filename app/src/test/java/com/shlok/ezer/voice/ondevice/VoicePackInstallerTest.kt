package com.shlok.ezer.voice.ondevice

import com.shlok.ezer.download.DownloadPhase
import com.shlok.ezer.download.MirrorSettings
import com.shlok.ezer.download.UpdateMirror
import com.shlok.ezer.download.VerifiedDownload
import com.shlok.ezer.voice.model.VoiceCatalogBackend
import com.shlok.ezer.voice.model.VoiceCatalogStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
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
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.TimeUnit

class VoicePackInstallerTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    
    private val requested = Collections.synchronizedList(mutableListOf<String>())
    
    private val routes = Collections.synchronizedMap(mutableMapOf<String, () -> MockResponse>())

    private val root by lazy { File(tmp.root, "voice-models") }
    private var free = 10L * 1024 * 1024 * 1024
    private val store by lazy { VoicePackStore(root, freeSpace = { free }) }
    private val catalogBackend = MemoryBackend()
    private val voiceCatalog = VoiceCatalogStore(catalogBackend)
    private var metered = false
    private var mirrors = MirrorSettings.OFF
    private var abi = true

    private val modelData = "MODELDATA!".toByteArray() // 10
    private val tokensData = "tok\n".toByteArray() // 4
    private val licenseData = "MIT".toByteArray() // 3

    private val http by lazy {
        OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            requested += url.toString()
            chain.proceed(chain.request().newBuilder().url(server.url("/" + url.host + url.encodedPath)).build())
        }.build()
    }

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                routes[request.path!!.removePrefix("/")]?.invoke() ?: MockResponse().setResponseCode(404)
        }
        server.start()
    }

    @After fun tearDown() {
        server.shutdown()
        root.walkTopDown().forEach { it.setWritable(true) }
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private val commitA = "a".repeat(40)
    private val commitB = "b".repeat(40)

    private fun entry(version: Int = 2) = VoicePackEntry(
        id = "pk", version = version, backend = "fake", family = "f", displayName = "Pack",
        languages = listOf("en"), recommendedFor = listOf("en"),
        files = listOf(
            VoicePackFile("model.onnx", "model", modelData.size.toLong(), sha(modelData)),
            VoicePackFile("tokens.txt", "tokens", tokensData.size.toLong(), sha(tokensData)),
            VoicePackFile(
                "LICENSE", "license", licenseData.size.toLong(), sha(licenseData),
                url = "https://raw.githubusercontent.com/o/r/$commitB/LICENSE",
            ),
        ),
        license = VoicePackLicense("MIT", "LICENSE", "x"),
        upstream = "https://huggingface.co/o/r/resolve/$commitA/",
    )

    private val release = "https://github.com/shlokkokk/Ezer/releases/download/voice-models-v1/"
    private fun catalog(e: VoicePackEntry = entry()) = VoicePackCatalog(release, listOf(e))

    private fun data(f: VoicePackFile) = when (f.name) {
        "model.onnx" -> modelData
        "tokens.txt" -> tokensData
        else -> licenseData
    }

    
    private fun serveRelease(e: VoicePackEntry = entry()) {
        e.files.forEach { f ->
            val path = "github.com/shlokkokk/Ezer/releases/download/voice-models-v1/${e.id}--${f.name}"
            routes[path] = { MockResponse().setBody(okio.Buffer().write(data(f))) }
        }
    }

    private fun backends() = OnDeviceBackends(listOf(object : OnDeviceSttBackend {
        override val id = "fake"
        override fun supports(family: String) = family == "f"
        override fun abiSupported() = abi
        override fun load(pack: InstalledVoicePack, options: EngineOptions): OnDeviceSttEngine =
            FakeEngine(pack.entry.version).also { loaded += it }
    }))

    private class FakeEngine(val version: Int) : OnDeviceSttEngine {
        @Volatile var closed = false
        override suspend fun transcribe(pcm: ShortArray, language: String?) = "hi"
        override fun close() { closed = true }
    }

    private val loaded = Collections.synchronizedList(mutableListOf<FakeEngine>())

    private fun installer(
        scope: CoroutineScope,
        e: VoicePackEntry = entry(),
        engines: OnDeviceEngines = OnDeviceEngines(backends(), scope),
    ) = VoicePackInstaller(
        catalog = catalog(e),
        store = store,
        download = VerifiedDownload(http, scope),
        mirrors = { mirrors },
        metered = { metered },
        voiceCatalog = voiceCatalog,
        engines = engines,
        backends = backends(),
    )

    private fun hasModel() = voiceCatalog.state.value.models.any { it.serviceId == OnDeviceCatalog.SERVICE_ID && it.id == "pk" }
    private fun stagingOf(e: VoicePackEntry) = File(root, ".staging/${e.id}-${e.version}")
    private fun versionDir(version: Int) = File(root, "pk/$version")

    
    private fun installManually(version: Int) {
        val dir = versionDir(version).apply { mkdirs() }
        entry(version).files.forEach { File(dir, it.name).writeBytes(data(it)) }
    }

    private fun waitFor(ms: Long = 5_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            Thread.sleep(10)
        }
    }

    @Test fun sourcesOrderMirrorsReleaseUpstream() = runTest {
        val e = entry()
        mirrors = MirrorSettings(true, listOf(
            UpdateMirror("1", "One", "https://m1.example.com/"),
            UpdateMirror("2", "Two", "https://m2.example.com/"),
        ))
        val i = installer(this)
        val rel = release + "pk--model.onnx"
        assertEquals(
            listOf("https://m1.example.com/$rel", "https://m2.example.com/$rel", rel, e.upstream + "model.onnx"),
            i.sources(e, e.files[0]),
        )
        assertEquals("https://raw.githubusercontent.com/o/r/$commitB/LICENSE", i.sources(e, e.files[2]).last())
        mirrors = mirrors.copy(enabled = false)
        assertEquals(listOf(rel, e.upstream + "model.onnx"), i.sources(e, e.files[0]))
    }

    @Test fun untrustedMirrorIsDropped() = runTest {
        val e = entry()
        mirrors = MirrorSettings(true, listOf(UpdateMirror("1", "Plain", "http://plain.example.com/")))
        val rel = release + "pk--model.onnx"
        assertEquals(listOf(rel, e.upstream + "model.onnx"), installer(this).sources(e, e.files[0]))
    }

    @Test fun preflightUnsupportedDeviceFirst() = runTest {
        abi = false
        free = 0
        metered = true
        assertEquals(VoicePackInstaller.Preflight.UnsupportedDevice, installer(this).preflight(entry()))
    }

    @Test fun preflightNoSpaceBeforeMetered() = runTest {
        val e = entry()
        free = 100
        metered = true
        assertEquals(
            VoicePackInstaller.Preflight.NoSpace(e.totalBytes + VoicePackStore.SPACE_MARGIN, 100),
            installer(this).preflight(e),
        )
    }

    @Test fun preflightMeteredAsksWithSize() = runTest {
        val e = entry()
        metered = true
        assertEquals(VoicePackInstaller.Preflight.ConfirmMetered(e.totalBytes), installer(this).preflight(e))
        metered = false
        assertEquals(VoicePackInstaller.Preflight.Ready, installer(this).preflight(e))
    }

    @Test fun downloadCommitsAndRegistersModel() = runTest {
        val e = entry()
        serveRelease(e)
        val i = installer(this)
        assertTrue(i.download(e))
        advanceUntilIdle()
        assertEquals(DownloadPhase.Ready, i.progress(e).value.phase)
        assertNotNull(store.installed(e))
        assertTrue(hasModel())
        assertFalse(stagingOf(e).exists())
        assertFalse(i.busy(e))
        assertTrue(requested.all { it.startsWith(release) })
    }

    @Test fun releaseFailureFallsBackToUpstream() = runTest {
        val e = entry()
        serveRelease(e)
        routes.remove("github.com/shlokkokk/Ezer/releases/download/voice-models-v1/pk--model.onnx")
        routes["huggingface.co/o/r/resolve/$commitA/model.onnx"] = { MockResponse().setBody(okio.Buffer().write(modelData)) }
        val i = installer(this)
        i.download(e)
        advanceUntilIdle()
        assertEquals(DownloadPhase.Ready, i.progress(e).value.phase)
        assertTrue(requested.contains(e.upstream + "model.onnx"))
    }

    @Test fun failedDownloadAbandonsStagingAndFreesThePack() = runTest {
        val e = entry()
        val i = installer(this)
        assertTrue(i.download(e))
        advanceUntilIdle()
        assertEquals(DownloadPhase.Failed, i.progress(e).value.phase)
        assertFalse(stagingOf(e).exists())
        assertNull(store.installed(e))
        assertFalse(hasModel())
        assertFalse(i.busy(e))
        serveRelease(e)
        assertTrue(i.download(e))
        advanceUntilIdle()
        assertEquals(DownloadPhase.Ready, i.progress(e).value.phase)
    }

    
    @Test fun killedDuringCommitKeepsOldVersion() = runTest {
        installManually(1)
        val e = entry(2)
        serveRelease(e)
        val idDir = File(root, "pk")
        idDir.setWritable(false)
        assumeFalse("needs a non-root user", idDir.canWrite())
        val i = installer(this, e)
        i.download(e)
        advanceUntilIdle()
        idDir.setWritable(true)
        assertEquals(DownloadPhase.Failed, i.progress(e).value.phase)
        assertEquals(versionDir(1), store.installedAny(e)?.dir)
        assertNull(store.installed(e))
        assertFalse(stagingOf(e).exists())
        assertFalse(hasModel())
    }

    
    @Test fun commitThrowingAfterInstallCountsAsInstalled() = runTest {
        installManually(1)
        val e = entry(2)
        serveRelease(e)
        versionDir(1).setWritable(false)
        assumeFalse("needs a non-root user", versionDir(1).canWrite())
        val i = installer(this, e)
        i.download(e)
        advanceUntilIdle()
        versionDir(1).setWritable(true)
        assertEquals(DownloadPhase.Ready, i.progress(e).value.phase)
        assertEquals(versionDir(2), store.installed(e)?.dir)
        assertTrue(hasModel())
        assertFalse(stagingOf(e).exists())
    }

    private fun serveSlowModel(e: VoicePackEntry) {
        serveRelease(e)
        routes["github.com/shlokkokk/Ezer/releases/download/voice-models-v1/pk--model.onnx"] = {
            MockResponse().setBody(okio.Buffer().write(modelData)).throttleBody(1, 1, TimeUnit.SECONDS)
        }
    }

    private fun withRealScope(block: suspend (CoroutineScope) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            runBlocking { block(scope) }
        } finally {
            scope.cancel()
        }
    }

    @Test fun cancelAbandonsStaging() = withRealScope { scope ->
        val e = entry()
        serveSlowModel(e)
        val i = installer(scope)
        assertTrue(i.download(e))
        waitFor { i.progress(e).value.doneBytes > 0 }
        i.cancel(e)
        assertEquals(DownloadPhase.Idle, i.progress(e).value.phase)
        waitFor { !i.busy(e) }
        assertFalse(stagingOf(e).exists())
        assertFalse(hasModel())
    }

    @Test fun onePackOneOperationAtATime() = withRealScope { scope ->
        val e = entry()
        serveSlowModel(e)
        val i = installer(scope)
        assertTrue(i.download(e))
        assertTrue(i.busy(e))
        assertFalse("second download of the same pack", i.download(e))
        i.cancel(e)
        waitFor { !i.busy(e) }
        assertTrue("free again after cancel", i.download(e))
        i.cancel(e)
        waitFor { !i.busy(e) }
    }

    @Test fun deleteDuringDownloadCancelsAndCleans() = withRealScope { scope ->
        installManually(1)
        voiceCatalog.installVoicePack(entry(1))
        val e = entry(2)
        serveSlowModel(e)
        val i = installer(scope, e)
        assertTrue(i.download(e))
        waitFor { i.progress(e).value.doneBytes > 0 }
        i.delete(e)
        assertEquals(DownloadPhase.Idle, i.progress(e).value.phase)
        assertFalse(i.busy(e))
        assertFalse(stagingOf(e).exists())
        assertFalse(File(root, "pk").exists())
        assertEquals(VoicePackStatus.NotInstalled, store.status(e))
        assertFalse(hasModel())
    }

    
    @Test fun startupRestoresInstalledPackMissingFromCatalog() {
        installManually(1)
        val e = entry(2)
        val other = e.copy(id = "absent")
        voiceCatalog.setSttSelection(com.shlok.ezer.voice.model.SttSelection.Off)
        val before = voiceCatalog.state.value.selections
        VoicePackInstaller.restoreInstalled(VoicePackCatalog(release, listOf(e, other)), store, voiceCatalog)
        assertTrue(hasModel())
        assertFalse(voiceCatalog.state.value.models.any { it.id == "absent" })
        assertEquals(before, voiceCatalog.state.value.selections)
        val writes = catalogBackend.writes
        VoicePackInstaller.restoreInstalled(VoicePackCatalog(release, listOf(e, other)), store, voiceCatalog)
        assertEquals("nothing missing: no catalog write", writes, catalogBackend.writes)
    }

    
    @Test fun upgradeReleasesTheLoadedOldEngine() {
        val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            installManually(1)
            val e = entry(2)
            serveRelease(e)
            val engines = OnDeviceEngines(backends(), engineScope, idleMs = 3_600_000)
            runBlocking { engines.engine(InstalledVoicePack(entry(1), versionDir(1))) }
            assertFalse(loaded.single().closed)
            runTest {
                val i = installer(this, e, engines)
                i.download(e)
                advanceUntilIdle()
                assertEquals(DownloadPhase.Ready, i.progress(e).value.phase)
            }
            waitFor { loaded.single().closed }
        } finally {
            engineScope.cancel()
        }
    }

    
    @Test fun sameVersionRedownloadKeepsSelectionAndReleasesTheEngine() {
        val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val e = entry(2)
            installManually(2)
            voiceCatalog.installVoicePack(e)
            voiceCatalog.setSttSelection(com.shlok.ezer.voice.model.SttSelection.Model(OnDeviceCatalog.ref("pk")))
            val before = voiceCatalog.state.value.selections
            File(versionDir(2), "model.onnx").writeBytes("XXXXXXXXXX".toByteArray())
            assertEquals(VoicePackStatus.Installed, store.status(e))
            serveRelease(e)
            val engines = OnDeviceEngines(backends(), engineScope, idleMs = 3_600_000)
            runBlocking { engines.engine(InstalledVoicePack(e, versionDir(2))) }
            assertFalse(loaded.single().closed)
            runTest {
                val i = installer(this, e, engines)
                assertTrue(i.download(e))
                advanceUntilIdle()
                assertEquals(DownloadPhase.Ready, i.progress(e).value.phase)
            }
            assertTrue(modelData.contentEquals(File(versionDir(2), "model.onnx").readBytes()))
            assertFalse(File(root, "pk/2.previous").exists())
            assertTrue(hasModel())
            assertEquals(before, voiceCatalog.state.value.selections)
            waitFor { loaded.single().closed }
        } finally {
            engineScope.cancel()
        }
    }

    
    @Test fun sameVersionRedownloadRenameFailureIsFailure() = runTest {
        installManually(2)
        val e = entry(2)
        serveRelease(e)
        val stagingRoot = File(root, ".staging")
        val last = "github.com/shlokkokk/Ezer/releases/download/voice-models-v1/pk--LICENSE"
        routes[last] = {
            stagingRoot.setWritable(false)
            MockResponse().setBody(okio.Buffer().write(licenseData))
        }
        val i = installer(this, e)
        assertTrue(i.download(e))
        advanceUntilIdle()
        val readOnly = !stagingRoot.canWrite()
        stagingRoot.setWritable(true)
        assumeTrue("needs a non-root user", readOnly)
        assertEquals(DownloadPhase.Failed, i.progress(e).value.phase)
        assertEquals(versionDir(2), store.installed(e)?.dir)
        assertFalse(hasModel())
        assertFalse(i.busy(e))
    }

    
    @Test fun cancelledScopeDoesNotLeakThePackLock() = runTest {
        val e = entry()
        serveRelease(e)
        val dead = CoroutineScope(kotlinx.coroutines.Job().apply { cancel() })
        val i = installer(dead, e, OnDeviceEngines(backends(), this))
        assertTrue(i.download(e))
        assertFalse(i.busy(e))
        assertFalse(stagingOf(e).exists())
        assertTrue(i.download(e))
        assertFalse(i.busy(e))
    }

    
    @Test fun stagingIsPreparedInsideTheJob() = runTest {
        val e = entry()
        serveRelease(e)
        stagingOf(e).mkdirs()
        File(stagingOf(e), "model.onnx").writeBytes(modelData)
        val i = installer(this, e)
        assertTrue(i.download(e))
        assertTrue("stale staging untouched until the job runs", File(stagingOf(e), "model.onnx").exists())
        advanceUntilIdle()
        assertEquals(DownloadPhase.Ready, i.progress(e).value.phase)
        assertEquals(3, requested.size)
        assertNotNull(store.installed(e))
    }

    private class MemoryBackend : VoiceCatalogBackend {
        private var value: String? = null
        var writes = 0
        override fun read(): String? = value
        override fun write(value: String): Boolean {
            writes++
            this.value = value
            return true
        }
    }
}
