package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

enum class ImageProtocol(val wire: String) {
    
    OpenAiImages("openai-images"),

    
    GeminiImage("gemini-image"),

    
    DashScope("dashscope-image"),
    Seedream("ark-seedream"),
    Zhipu("zhipu-images"),
    SiliconFlow("siliconflow-images"),
    MiniMax("minimax-image"),
    Xai("xai-images");

    
    val dialect: com.shlok.ezer.core.model.ImageDialect?
        get() = when (this) {
            OpenAiImages, GeminiImage -> null
            DashScope -> com.shlok.ezer.core.model.ImageDialect.DashScope
            Seedream -> com.shlok.ezer.core.model.ImageDialect.Seedream
            Zhipu -> com.shlok.ezer.core.model.ImageDialect.Zhipu
            SiliconFlow -> com.shlok.ezer.core.model.ImageDialect.SiliconFlow
            MiniMax -> com.shlok.ezer.core.model.ImageDialect.MiniMax
            Xai -> com.shlok.ezer.core.model.ImageDialect.Xai
        }

    companion object {
        fun of(wire: String?): ImageProtocol? = entries.firstOrNull { it.wire == wire }
    }
}

data class ImageChoice(val providerId: String, val model: String, val protocol: ImageProtocol)

data class ImageService(val id: String, val name: String, val baseUrl: String, val protocol: ImageProtocol)

data class ImageSettingsState(
    val choice: ImageChoice? = null,
    /** Tried in this order when [choice] fails. */
    val backups: List<ImageChoice> = emptyList(),
    val services: List<ImageService> = emptyList(),
) {
    
    val active: Boolean get() = choice != null && choice.model.isNotBlank()

    companion object {
        const val MAX_PER_TASK = 8
    }
}

class ImageModelSettings(private val prefs: SharedPreferences, private val cipher: KeyCipher? = null) {
    private val keys = MediaServiceKeys(prefs, KEYS_KEY, cipher)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<ImageSettingsState> = _state.asStateFlow()

    /** The new choice is no longer its own backup. Without a choice there is nothing to back up. */
    fun setChoice(choice: ImageChoice?) = update {
        copy(choice = choice, backups = if (choice == null) emptyList() else backups.filterNot { it.sameModel(choice) })
    }

    fun setBackups(backups: List<ImageChoice>) = update {
        copy(backups = backups.filter { it.model.isNotBlank() && choice?.sameModel(it) != true }.distinctBy { it.providerId to it.model.trim() }.take(MAX_BACKUPS))
    }

    private fun ImageChoice.sameModel(other: ImageChoice) = providerId == other.providerId && model.trim() == other.model.trim()

    fun service(id: String): ImageService? = _state.value.services.firstOrNull { it.id == id }

    fun removeService(id: String) {
        keys.set(id, null)
        update { copy(services = services.filterNot { it.id == id }, choice = choice?.takeIf { it.providerId != id }, backups = backups.filterNot { it.providerId == id }) }
    }

    fun serviceKey(id: String): String? = keys.get(id)

    
    fun capabilities(choice: ImageChoice? = _state.value.choice): ImageCapabilities? {
        choice ?: return null
        choice.protocol.dialect?.let { return it.capabilities(choice.model) }
        return when (choice.protocol) {
            ImageProtocol.OpenAiImages -> ImageCapabilities(
                supportsEdit = true, maxReferences = 4, maxCount = 4,
                aspects = setOf(ImageAspect.Square, ImageAspect.Portrait, ImageAspect.Landscape),
            )
            else -> ImageCapabilities(
                supportsEdit = true, maxReferences = 4, maxCount = 4,
                aspects = ImageAspect.entries.toSet(),
            )
        }
    }

    private fun update(block: ImageSettingsState.() -> ImageSettingsState) {
        val next = _state.value.block()
        prefs.edit().putString(KEY, encode(next).toString()).apply()
        _state.value = next
    }

    private fun read(): ImageSettingsState {
        val raw = prefs.getString(KEY, null) ?: return ImageSettingsState()
        return runCatching { decode(Json.parseToJsonElement(raw).jsonObject) }.getOrNull() ?: ImageSettingsState()
    }

    private fun encode(state: ImageSettingsState): JsonObject = buildJsonObject {
        state.choice?.let { choice ->
            put("providerId", choice.providerId)
            put("model", choice.model)
            put("protocol", choice.protocol.wire)
        }
        if (state.backups.isNotEmpty()) put("backups", buildJsonArray {
            state.backups.forEach { b ->
                add(buildJsonObject {
                    put("providerId", b.providerId)
                    put("model", b.model)
                    put("protocol", b.protocol.wire)
                })
            }
        })
        put("services", buildJsonArray {
            state.services.forEach { s ->
                add(buildJsonObject {
                    put("id", s.id)
                    put("name", s.name)
                    put("baseUrl", s.baseUrl)
                    put("protocol", s.protocol.wire)
                })
            }
        })
    }

    private fun decode(obj: JsonObject): ImageSettingsState {
        fun str(o: JsonObject, key: String) = (o[key] as? JsonPrimitive)?.contentOrNull
        fun choiceIn(o: JsonObject): ImageChoice? {
            val providerId = str(o, "providerId")
            val model = str(o, "model")
            val protocol = ImageProtocol.of(str(o, "protocol"))
            return if (providerId.isNullOrBlank() || model == null || protocol == null) null
            else ImageChoice(providerId, model, protocol)
        }
        val choice = choiceIn(obj)
        val backups = (obj["backups"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::choiceIn) }.take(MAX_BACKUPS)
        val services = (obj["services"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = str(o, "id") ?: return@mapNotNull null
            val url = str(o, "baseUrl") ?: return@mapNotNull null
            val p = ImageProtocol.of(str(o, "protocol")) ?: return@mapNotNull null
            ImageService(id, str(o, "name").orEmpty(), url, p)
        }
        return ImageSettingsState(choice = choice, backups = backups, services = services)
    }

    companion object {
        const val MAX_BACKUPS = 3
        private const val KEY = "image_settings"
        
        const val KEYS_KEY = "image_service_keys"

        @Volatile private var instance: ImageModelSettings? = null

        /** One object for the app, so every page and task sees the same choice. */
        fun get(context: Context): ImageModelSettings = instance ?: synchronized(this) {
            instance ?: ImageModelSettings(
                context.applicationContext.getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE),
                KeystoreKeyCipher(),
            ).also { instance = it }
        }
    }
}
