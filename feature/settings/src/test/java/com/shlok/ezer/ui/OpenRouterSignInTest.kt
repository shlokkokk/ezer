package com.shlok.ezer.ui

import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.ModelListResult
import com.shlok.ezer.core.engine.model.OpenRouterAuth
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.settings.AesGcmKeyCipher
import com.shlok.ezer.settings.ChatGptSignIns
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.configFor
import com.shlok.ezer.settings.connect
import com.shlok.ezer.settings.connectOpenRouter
import com.shlok.ezer.settings.openRouterAccount
import com.shlok.ezer.settings.providerKey
import com.shlok.ezer.settings.signOutOpenRouter
import java.io.File
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.shlok.ezer.settings.ui.models.AccountProvider
import com.shlok.ezer.settings.ui.models.ModelSetupViewModel
import com.shlok.ezer.settings.ui.models.SignInBrowser
import com.shlok.ezer.settings.ui.models.signInWithAccount
import com.shlok.ezer.settings.ui.models.signOutAccount
import com.shlok.ezer.settings.ui.models.signedInShown

class OpenRouterSignInTest {
    @get:Rule val texts = EnglishStrings()

    @get:Rule val tmp = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val server = MockWebServer().also { it.start() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient()
    private val listCalls = mutableListOf<Pair<String, String?>>()

    @After fun stop() {
        scope.cancel()
        server.shutdown()
    }

    private fun store(
        models: List<ListedModel> = listOf(ListedModel("openai/gpt-x"), ListedModel("anthropic/claude-x")),
    ) = ProviderStore(
        tmp.root, AesGcmKeyCipher { key },
        openRouterAuth = OpenRouterAuth(http, keysUrl = server.url("/api/v1/auth/keys").toString()),
        modelLister = { _, url, apiKey, _ ->
            synchronized(listCalls) { listCalls += url to apiKey }
            ModelListResult.Ok(models)
        },
    )

    
    private inner class Browser(private val approve: Boolean = true) : SignInBrowser {
        val opened = mutableListOf<String>()
        val pages = mutableListOf<String?>()
        override fun open(url: String) {
            opened += url
            val u = url.toHttpUrl()
            val callback = u.queryParameter("callback_url")!!.toHttpUrl().newBuilder().host("127.0.0.1")
            if (approve) callback.addQueryParameter("code", "the-code").addQueryParameter("state", u.queryParameter("state"))
            else callback.addQueryParameter("error", "access_denied")
            Thread { http.newCall(Request.Builder().url(callback.build()).build()).execute().close() }.start()
        }
        override fun returnToApp() {}
        override fun page(failure: String?): String { pages += failure; return "<p>ok</p>" }
    }

    private fun ModelSetupViewModel.signInAndWait(provider: AccountProvider) = runBlocking {
        signInWithAccount(provider)
        withTimeout(15_000) { state.first { !it.accountSignIn.running && (it.signedInProvider != null || it.accountSignIn.failure != null) } }
    }

    @Test fun signInStoresAnEncryptedKeyAndOpensTheProvider() {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"key":"sk-or-v1-SECRET"}"""))
        val s = store()
        val browser = Browser()
        val vm = ModelSetupViewModel(s, scope, io = Dispatchers.IO, browser = browser, signIns = ChatGptSignIns(scope))
        val ui = vm.signInAndWait(AccountProvider.OpenRouter)

        val p = s.openRouterAccount()!!
        assertEquals(p.id, ui.signedInProvider)
        assertEquals(ProviderConfig.Kind.OpenAiCompat, p.kind)
        assertEquals(OpenRouterAuth.API_BASE, p.baseUrl)
        assertEquals("OpenRouter", p.name)
        assertEquals("sk-or-v1-SECRET", s.providerKey(p.id))
        assertEquals(listOf(OpenRouterAuth.API_BASE to "sk-or-v1-SECRET"), listCalls)
        assertTrue(ui.openRouterAccount!!.signedIn)
        assertNotNull("pick one when there is no main model yet", ui.roles.main)
        assertEquals(listOf<String?>(null), browser.pages)
        assertTrue(browser.opened.single().startsWith("https://openrouter.ai/auth?"))
        val sent = server.takeRequest().body.readUtf8()
        assertTrue(sent, sent.contains("\"code\":\"the-code\""))
        tmp.root.walk().filter(File::isFile).forEach { f -> assertFalse(f.name, f.readText().contains("SECRET")) }
        assertEquals(p.id, store().openRouterAccount()?.id)

        vm.signedInShown()
        assertNull(vm.state.value.signedInProvider)
        runBlocking {
            vm.signOutAccount(p.id)
            withTimeout(5_000) { vm.state.first { it.openRouterAccount?.signedIn == false } }
        }
        assertNull(s.providerKey(p.id))
        assertNotNull("provider and model are kept", s.provider(p.id)?.models)
        assertTrue(vm.state.value.signedOut(s.provider(p.id)!!))
    }

    @Test fun deniedAuthorizationSaysSoAndSavesNothing() {
        val s = store()
        val browser = Browser(approve = false)
        val vm = ModelSetupViewModel(s, scope, io = Dispatchers.IO, browser = browser, signIns = ChatGptSignIns(scope))
        val ui = vm.signInAndWait(AccountProvider.OpenRouter)
        assertEquals(AccountProvider.OpenRouter, ui.accountSignIn.provider)
        assertEquals("Sign-in was cancelled.", ui.accountSignIn.failure)
        assertEquals(listOf<String?>("Sign-in was cancelled."), browser.pages)
        assertTrue(s.providers.value.isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test fun accountSignInPicksAUsableMainModel() {
        val models = listOf(
            ListedModel("fishaudio/drama-3-int4"),
            ListedModel("vendor/synth", unsupportedApis = listOf("/v1/audio/speech")),
            ListedModel("vendor/opaque"),
        )
        val s = store(models)
        val existing = s.connectOpenRouter("old-key", models)
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"key":"sk-or-v1-NEW"}"""))
        val vm = ModelSetupViewModel(s, scope, io = Dispatchers.IO, browser = Browser(), signIns = ChatGptSignIns(scope))

        val ui = vm.signInAndWait(AccountProvider.OpenRouter)

        assertEquals(existing.id, ui.signedInProvider)
        assertTrue(ui.openRouterAccount!!.signedIn)
        assertEquals(models, s.openRouterAccount()?.models)
        assertNotNull(ui.roles.main)
        assertEquals("fishaudio/drama-3-int4", s.configFor(com.shlok.ezer.core.model.ModelRole.Main)?.model)
    }

    
    @Test fun signInKeepsAKeyTheUserTypedForOpenRouter() {
        val s = store()
        val typed = s.connect("OpenRouter", ProviderConfig.Kind.OpenAiCompat, OpenRouterAuth.API_BASE, "sk-typed", emptyList())
        val signed = s.connectOpenRouter("sk-or-v1-signed", emptyList())
        assertFalse(typed.id == signed.id)
        assertEquals("sk-typed", s.providerKey(typed.id))
        assertEquals("sk-or-v1-signed", s.providerKey(signed.id))
        assertNull(typed.signIn)
        assertEquals(signed.id, s.openRouterAccount()?.id)
        assertEquals(signed.id, s.connectOpenRouter("sk-or-v1-again", emptyList()).id)
        assertEquals(2, s.providers.value.size)
        assertEquals(typed.id, s.connect("OpenRouter", ProviderConfig.Kind.OpenAiCompat, OpenRouterAuth.API_BASE, "sk-typed-2", emptyList()).id)
        assertEquals("sk-or-v1-again", s.providerKey(signed.id))
        s.signOutOpenRouter(signed.id)
        assertNull(s.providerKey(signed.id))
        assertEquals("sk-typed-2", s.providerKey(typed.id))
        s.signOutOpenRouter(typed.id)
        assertEquals("sk-typed-2", s.providerKey(typed.id))
        val reloaded = store()
        assertEquals(signed.id, reloaded.openRouterAccount()?.id)
        assertEquals("sk-typed-2", reloaded.providerKey(typed.id))
    }
}
