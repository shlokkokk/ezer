package com.shlok.ezer.voice.model

import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig

internal class MemoryVoiceCatalogBackend(initial: String? = null) : VoiceCatalogBackend {
    var value: String? = initial
    var failWrites = false
    var writes: Int = 0
        private set
    var clears: Int = 0
        private set

    override fun read(): String? = value

    override fun write(value: String): Boolean {
        writes++
        if (failWrites) return false
        this.value = value
        return true
    }

    override fun clear() {
        clears++
        value = null
    }
}

internal class FakeVoiceProviderAccountSource(
    vararg values: Provider,
) : VoiceProviderAccountSource {
    private val providers = values.associateBy { it.id }
    var resolveCount: Int = 0
        private set

    override fun provider(id: String): Provider? {
        resolveCount++
        return providers[id]
    }

    override fun activeApiKey(id: String): String? = "provider-test-key"
    override fun hasKey(id: String): Boolean = true
    override fun keyRevision(id: String): Long = 0L
    override fun headers(provider: Provider): Map<String, String> = mapOf("User-Agent" to "Ezer/test")
}

internal class FakeVoiceOwnedAccountSource : VoiceOwnedAccountSource {
    override fun read(secretId: String): VoiceCredentials = VoiceCredentials(apiKey = "owned-test-key")
    override fun credentialsConfigured(secretId: String): Boolean = true
    override fun configurationToken(secretId: String): String = "test-ciphertext-revision"
}

internal fun voiceTestEnvironment(
    catalog: VoiceCatalogStore,
    providers: VoiceProviderAccountSource = FakeVoiceProviderAccountSource(),
    owned: VoiceOwnedAccountSource = FakeVoiceOwnedAccountSource(),
    registry: VoiceAdapterRegistry = VoiceAdapterRegistry(),
) = VoiceModelEnvironment(
    catalog = catalog,
    accountResolver = VoiceAccountResolver(providers, owned),
    registry = registry,
    credentials = owned,
)

internal fun voiceTestProvider(
    id: String = "p1",
    baseUrl: String = "https://provider.example/v1",
    kind: ProviderConfig.Kind = ProviderConfig.Kind.OpenAiCompat,
) = Provider(id = id, name = "Provider", kind = kind, baseUrl = baseUrl)
