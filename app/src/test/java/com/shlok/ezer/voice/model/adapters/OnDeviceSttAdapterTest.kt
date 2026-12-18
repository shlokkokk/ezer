package com.shlok.ezer.voice.model.adapters

import android.content.ContextWrapper
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.voice.SpeechEngineSpec
import com.shlok.ezer.voice.SpeechEvent
import com.shlok.ezer.voice.SpeechFailure
import com.shlok.ezer.voice.StreamingRecorder
import com.shlok.ezer.voice.Wav
import com.shlok.ezer.voice.model.MemoryVoiceCatalogBackend
import com.shlok.ezer.voice.model.ResolvedVoiceModel
import com.shlok.ezer.voice.model.VoiceAdapterRegistry
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceCatalogStore
import com.shlok.ezer.voice.model.VoiceErrorCategory
import com.shlok.ezer.voice.model.VoiceFailover
import com.shlok.ezer.voice.model.VoiceModelError
import com.shlok.ezer.voice.model.voiceTestEnvironment
import com.shlok.ezer.voice.ondevice.EngineOptions
import com.shlok.ezer.voice.ondevice.InstalledVoicePack
import com.shlok.ezer.voice.ondevice.OnDeviceBackends
import com.shlok.ezer.voice.ondevice.OnDeviceCatalog
import com.shlok.ezer.voice.ondevice.OnDeviceEngines
import com.shlok.ezer.voice.ondevice.OnDeviceSttBackend
import com.shlok.ezer.voice.ondevice.OnDeviceSttEngine
import com.shlok.ezer.voice.ondevice.OnDeviceSttException
import com.shlok.ezer.voice.ondevice.OnDeviceTimeout
import com.shlok.ezer.voice.ondevice.VoicePackCatalog
import com.shlok.ezer.voice.ondevice.VoicePackEntry
import com.shlok.ezer.voice.ondevice.VoicePackFile
import com.shlok.ezer.voice.ondevice.VoicePackLicense
import com.shlok.ezer.voice.ondevice.VoicePackStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

internal class FakeOnDeviceBackend(
    var abi: Boolean = true,
    var loadFailure: OnDeviceSttException? = null,
    var transcribe: suspend (ShortArray, String?) -> String = { _, _ -> "offline recognition" },
) : OnDeviceSttBackend {
    val languages: MutableList<String?> = Collections.synchronizedList(mutableListOf())
    val calls: MutableList<Int> = Collections.synchronizedList(mutableListOf())
    val closes = AtomicInteger()
    override val id = "fake"
    override fun supports(family: String) = family == "f"
    override fun abiSupported() = abi
    override fun load(pack: InstalledVoicePack, options: EngineOptions): OnDeviceSttEngine {
        loadFailure?.let { throw it }
        return object : OnDeviceSttEngine {
            override suspend fun transcribe(pcm: ShortArray, language: String?): String {
                languages += language
                calls += pcm.size
                return this@FakeOnDeviceBackend.transcribe(pcm, language)
            }
            override fun close() { closes.incrementAndGet() }
        }
    }
}

internal fun testPackEntry(id: String = "pack", languages: List<String> = listOf("zh", "en"), family: String = "f") = VoicePackEntry(
    id = id, version = 1, backend = "fake", family = family, displayName = "Pack $id",
    languages = languages, recommendedFor = emptyList(),
    files = listOf(VoicePackFile("m.onnx", "model", 3, "00".repeat(32))),
    license = VoicePackLicense("MIT", "LICENSE", "test"), upstream = "https://example.invalid/",
)

internal fun installTestPack(root: File, entry: VoicePackEntry) {
    val dir = File(File(root, entry.id), entry.version.toString()).apply { mkdirs() }
    entry.files.forEach { File(dir, it.name).writeBytes(ByteArray(it.size.toInt())) }
}

internal fun testOnDeviceAdapter(
    root: File,
    backend: FakeOnDeviceBackend,
    vararg entries: VoicePackEntry,
    engines: OnDeviceEngines = OnDeviceEngines(OnDeviceBackends(listOf(backend)), CoroutineScope(SupervisorJob() + Dispatchers.Default)),
    budgetMs: (Int) -> Long = { OnDeviceTimeout.budgetMs(it) },
) = OnDeviceSttAdapter(
    catalog = { VoicePackCatalog("https://example.invalid/release/", entries.toList()) },
    store = VoicePackStore(root),
    engines = engines,
    backends = OnDeviceBackends(listOf(backend)),
    budgetMs = budgetMs,
)

@OptIn(ExperimentalCoroutinesApi::class)
class OnDeviceSttAdapterTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context = ContextWrapper(null)
    private val root by lazy { tmp.newFolder("voice-models") }

    private fun resolved(adapter: OnDeviceSttAdapter, entry: VoicePackEntry): ResolvedVoiceModel {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.installVoicePack(entry)
        val env = voiceTestEnvironment(catalog, registry = VoiceAdapterRegistry(sttAdapters = listOf(adapter)))
        return env.stt.requireModel(OnDeviceCatalog.ref(entry.id))
    }

    
    private fun TestScope.slowLoad(ms: Long) = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            backgroundScope.launch {
                delay(ms)
                block.run()
            }
        }
    }

    private fun TestScope.engines(backend: FakeOnDeviceBackend, loadDispatcher: CoroutineDispatcher = StandardTestDispatcher(testScheduler)) =
        OnDeviceEngines(OnDeviceBackends(listOf(backend)), backgroundScope, loadDispatcher = loadDispatcher)

    private fun wavOf(seconds: Int) = Wav.encode(ShortArray(Wav.RATE * seconds))

    @Test fun languageMappedFromSpeechTag() = runBlocking {
        val entry = testPackEntry(languages = listOf("zh", "en", "yue"))
        installTestPack(root, entry)
        val backend = FakeOnDeviceBackend()
        val adapter = testOnDeviceAdapter(root, backend, entry)
        val model = resolved(adapter, entry)

        assertEquals("offline recognition", adapter.utterance(context, model, "zh-CN")(wavOf(1)))
        adapter.utterance(context, model, "en-US")(wavOf(1))
        adapter.utterance(context, model, "ja-JP")(wavOf(1))
        adapter.utterance(context, model, "zh-Hant-TW")(wavOf(1))

        assertEquals("set it when the model supports the language;unsupported ones are left to the model to decide", listOf("zh", "en", null, "zh"), backend.languages)
        assertEquals(SpeechEngineSpec.OnDevice(entry.id), adapter.spec(model))
    }

    @Test fun budgetUsesAudioLength() = runTest {
        val entry = testPackEntry()
        installTestPack(root, entry)
        val backend = FakeOnDeviceBackend(transcribe = { _, _ -> delay(45_000); "slow" })
        val adapter = testOnDeviceAdapter(root, backend, entry, engines = engines(backend))
        val model = resolved(adapter, entry)

        assertEquals("slow", adapter.utterance(context, model, "zh-CN")(wavOf(20)))
        try {
            adapter.utterance(context, model, "zh-CN")(wavOf(10))
            fail("10 second recording budget is only 30 s")
        } catch (e: VoiceModelError.OnDeviceFailed) {
            assertEquals(VoiceErrorCategory.SYSTEM_UNAVAILABLE, e.category)
            assertTrue("a timeout is not a network error", generateSequence<Throwable>(e) { it.cause }.none { it is ModelError })
        }
    }

    @Test fun loadTimeNotCountedInBudget() = runTest {
        val entry = testPackEntry()
        installTestPack(root, entry)
        val backend = FakeOnDeviceBackend(transcribe = { _, _ -> delay(1_000); "ready" })
        val loadMs = 45_000L
        assertTrue(loadMs > OnDeviceTimeout.MIN_MS && loadMs < OnDeviceTimeout.LOAD_TIMEOUT_MS)
        val adapter = testOnDeviceAdapter(root, backend, entry, engines = engines(backend, slowLoad(loadMs)))
        val model = resolved(adapter, entry)

        val start = currentTime
        assertEquals("ready", adapter.utterance(context, model, "zh-CN")(wavOf(2)))
        assertTrue(currentTime - start >= loadMs)
    }

    @Test fun externalRecorderRefused() = runBlocking {
        val entry = testPackEntry()
        installTestPack(root, entry)
        val adapter = testOnDeviceAdapter(root, FakeOnDeviceBackend(), entry)
        val model = resolved(adapter, entry)
        val feed = object : StreamingRecorder {
            override val chunks: ReceiveChannel<ShortArray> = Channel()
            override val level: StateFlow<Float> = MutableStateFlow(0f)
            override fun start() = true
            override fun stop() = ShortArray(0)
            override fun cancel() {}
        }

        val session = adapter.start(context, model, "zh-CN", SttHooks(recorder = feed))

        assertEquals(
            SpeechEvent.Failed(SpeechFailure.Unavailable(SpeechEngineSpec.Why.OnDeviceUnsupported)),
            session.events.first(),
        )
    }

    @Test fun externalRecorderAcceptedOnlyForCallFamilies() {
        val feed = object : StreamingRecorder {
            override val chunks: ReceiveChannel<ShortArray> = Channel()
            override val level: StateFlow<Float> = MutableStateFlow(0f)
            override fun start() = true
            override fun stop() = ShortArray(0)
            override fun cancel() {}
        }
        val call = testPackEntry("call", family = OnDeviceCatalog.CALL_FAMILIES.first())
        installTestPack(root, call)
        val callAdapter = testOnDeviceAdapter(root, FakeOnDeviceBackend(), call)
        val session = callAdapter.start(context, resolved(callAdapter, call), "zh-CN", SttHooks(recorder = feed))
        assertFalse(session is com.shlok.ezer.voice.FailedSession)
        session.cancel()

        val slow = testPackEntry("slow")
        installTestPack(root, slow)
        val slowAdapter = testOnDeviceAdapter(root, FakeOnDeviceBackend(), slow)
        assertTrue(slowAdapter.start(context, resolved(slowAdapter, slow), "zh-CN", SttHooks(recorder = feed)) is com.shlok.ezer.voice.FailedSession)
    }

    @Test fun unsupportedAbiThrowsUnsupported() {
        val entry = testPackEntry()
        installTestPack(root, entry)
        val adapter = testOnDeviceAdapter(root, FakeOnDeviceBackend(abi = false), entry)
        val model = resolved(adapter, entry)
        try {
            adapter.spec(model)
            fail("this device cannot run it")
        } catch (e: VoiceModelError.Unsupported) {
            assertEquals(VoiceCapability.STT, e.requested)
        }
    }

    @Test fun missingPackOrEntryThrowsPackMissing() = runBlocking {
        val entry = testPackEntry()
        val adapter = testOnDeviceAdapter(root, FakeOnDeviceBackend(), entry)
        val model = resolved(adapter, entry)
        try {
            adapter.spec(model)
            fail("not installed")
        } catch (e: VoiceModelError.PackMissing) {
            assertEquals(entry.id, e.packId)
            assertEquals(VoiceErrorCategory.INCOMPLETE_CONFIG, e.category)
        }
        installTestPack(root, entry)
        val gone = testOnDeviceAdapter(root, FakeOnDeviceBackend())
        try {
            gone.utterance(context, model, "zh-CN")(wavOf(1))
            fail("not in the list")
        } catch (_: VoiceModelError.PackMissing) {
        }
    }

    @Test fun releasedEngineWhilePackStillInstalledIsNotPackMissing() = runBlocking {
        val entry = testPackEntry()
        installTestPack(root, entry)
        val backend = FakeOnDeviceBackend(transcribe = { _, _ ->
            throw OnDeviceSttException(OnDeviceSttException.Kind.Missing, "voice pack released")
        })
        val adapter = testOnDeviceAdapter(root, backend, entry)
        val model = resolved(adapter, entry)
        try {
            adapter.utterance(context, model, "zh-CN")(wavOf(1))
            fail()
        } catch (e: VoiceModelError) {
            assertFalse("the pack is still installed,cannot say“needs download”", e is VoiceModelError.PackMissing)
            assertTrue(e is VoiceModelError.OnDeviceFailed)
        }
    }

    @Test fun onDeviceErrorsMapByKind() {
        fun of(kind: OnDeviceSttException.Kind) = VoiceModelError.from(OnDeviceSttException(kind, "x"), "p")
        assertTrue(of(OnDeviceSttException.Kind.Missing) is VoiceModelError.PackMissing)
        for (kind in listOf(OnDeviceSttException.Kind.Corrupt, OnDeviceSttException.Kind.OutOfMemory,
            OnDeviceSttException.Kind.Timeout, OnDeviceSttException.Kind.Unsupported, OnDeviceSttException.Kind.Failed)) {
            val e = of(kind)
            assertTrue(e is VoiceModelError.OnDeviceFailed)
            assertEquals(VoiceErrorCategory.SYSTEM_UNAVAILABLE, e.category)
        }
        val wrapped = VoiceModelError.OnDeviceFailed("x", RuntimeException(ModelError.Network()))
        assertTrue(generateSequence<Throwable>(wrapped) { it.cause }.none { it is ModelError })
    }
    
    @Test fun blockingDecodeIsBoundedByBudgetAndEngineOutlivesIt() = runBlocking {
        val entry = testPackEntry()
        installTestPack(root, entry)
        val unblock = CountDownLatch(1)
        val started = CountDownLatch(1)
        val backend = FakeOnDeviceBackend(transcribe = { _, _ ->
            started.countDown()
            unblock.await(10, TimeUnit.SECONDS)
            "late now"
        })
        val engines = OnDeviceEngines(OnDeviceBackends(listOf(backend)), CoroutineScope(SupervisorJob() + Dispatchers.Default))
        val adapter = testOnDeviceAdapter(root, backend, entry, engines = engines, budgetMs = { 200 })
        val model = resolved(adapter, entry)
        try {
            val begin = System.nanoTime()
            val error = runCatching { adapter.utterance(context, model, "zh-CN")(wavOf(1)) }.exceptionOrNull()
            val tookMs = (System.nanoTime() - begin) / 1_000_000
            assertTrue("must report local failure,actual $error", error is VoiceModelError.OnDeviceFailed)
            assertTrue("budget 200 ms,used $tookMs ms", tookMs < 2_000)
            assertTrue("a local timeout switches to the next one", VoiceFailover.canTryNext(error!!))
            assertTrue(started.await(1, TimeUnit.SECONDS))

            val next = runCatching { adapter.utterance(context, model, "zh-CN")(wavOf(1)) }.exceptionOrNull()
            assertTrue("actual $next", next is VoiceModelError.OnDeviceFailed)
            assertTrue(VoiceFailover.canTryNext(next!!))
            assertEquals("the second sentence did not touch the native model", 1, backend.calls.size)

            engines.release()
            assertEquals(0, backend.closes.get())
        } finally {
            unblock.countDown()
        }
        val deadline = System.nanoTime() + 5_000_000_000L
        while (backend.closes.get() == 0 && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals("closes only after decoding ends", 1, backend.closes.get())
    }

    @Test fun unexpectedErrorsBecomeOnDeviceFailed() = runBlocking {
        val entry = testPackEntry()
        installTestPack(root, entry)
        val cancelled = FakeOnDeviceBackend(transcribe = { _, _ -> throw java.util.concurrent.CancellationException("load cancelled") })
        val a = testOnDeviceAdapter(root, cancelled, entry)
        val e1 = runCatching { a.utterance(context, resolved(a, entry), "zh-CN")(wavOf(1)) }.exceptionOrNull()
        assertTrue("actual $e1", e1 is VoiceModelError.OnDeviceFailed)
        assertTrue(VoiceFailover.canTryNext(e1!!))

        val b = testOnDeviceAdapter(root, FakeOnDeviceBackend(), entry, budgetMs = { throw IllegalStateException("boom") })
        val e2 = runCatching { b.utterance(context, resolved(b, entry), "zh-CN")(wavOf(1)) }.exceptionOrNull()
        assertTrue("actual $e2", e2 is VoiceModelError.OnDeviceFailed)
        assertTrue(VoiceFailover.canTryNext(e2!!))
        assertTrue(generateSequence<Throwable>(e2) { it.cause }.none { it is ModelError })
    }

    @Test fun callerCancellationStillPropagates() = runBlocking {
        val entry = testPackEntry()
        installTestPack(root, entry)
        val started = CompletableDeferred<Unit>()
        val backend = FakeOnDeviceBackend(transcribe = { _, _ -> started.complete(Unit); awaitCancellation() })
        val adapter = testOnDeviceAdapter(root, backend, entry)
        val model = resolved(adapter, entry)
        var thrown: Throwable? = null
        val call = launch(Dispatchers.Default) {
            try {
                adapter.utterance(context, model, "zh-CN")(wavOf(1))
            } catch (e: Throwable) {
                thrown = e
                throw e
            }
        }
        started.await()
        call.cancelAndJoin()
        assertTrue("the caller cancels itself,do not report local failure,actual $thrown", thrown is kotlinx.coroutines.CancellationException)
    }

    @Test fun latinInterfaceGetsLatinUyghurRecognitionOutput() {
        assertTrue(shouldTransliterateUyghur("ug", AppLanguage.UyghurLatin))
        assertFalse(shouldTransliterateUyghur("ug", AppLanguage.Uyghur))
        assertFalse(shouldTransliterateUyghur("ug", AppLanguage.System))
        assertFalse(shouldTransliterateUyghur("zh", AppLanguage.UyghurLatin))
        assertFalse(shouldTransliterateUyghur(null, AppLanguage.UyghurLatin))
    }
}