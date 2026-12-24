package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID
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
import kotlinx.serialization.json.put

data class VideoChoice(val providerId: String, val model: String, val backendId: String)

data class VideoService(val id: String, val name: String, val baseUrl: String, val backendId: String) {
    companion object {
        const val ID_PREFIX = "video-service-"
    }
}

data class VideoSettingsState(
    val choice: VideoChoice? = null,
    /** Tried in this order when [choice] fails. */
    val backups: List<VideoChoice> = emptyList(),
    val services: List<VideoService> = emptyList(),
) {
    
    val active: Boolean get() = choice != null && choice.model.isNotBlank()

    companion object {
        const val MAX_PER_TASK = 1
        const val DEFAULT_DURATION_SEC = 5
        const val DEFAULT_ASPECT = "16:9"
        const val DEFAULT_RESOLUTION = "720p"
    }
}

class VideoSettings(private val prefs: SharedPreferences, cipher: KeyCipher? = null) {
    private val keys = MediaServiceKeys(prefs, KEYS_KEY, cipher)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<VideoSettingsState> = _state.asStateFlow()

    /** The new choice is no longer its own backup. Without a choice there is nothing to back up. */
    fun setChoice(choice: VideoChoice?) = update {
        copy(choice = choice, backups = if (choice == null) emptyList() else backups.filterNot { it.sameModel(choice) })
    }

    fun setBackups(backups: List<VideoChoice>) = update {
        copy(backups = backups.filter { it.model.isNotBlank() && choice?.sameModel(it) != true }.distinctBy { it.providerId to it.model.trim() }.take(MAX_BACKUPS))
    }

    private fun VideoChoice.sameModel(other: VideoChoice) = providerId == other.providerId && model.trim() == other.model.trim()

    fun service(id: String): VideoService? = _state.value.services.firstOrNull { it.id == id }

    
    fun addService(name: String, baseUrl: String, key: String?, backendId: String, model: String): VideoService {
        val service = VideoService(VideoService.ID_PREFIX + UUID.randomUUID(), name, baseUrl, backendId)
        keys.set(service.id, key)
        update { copy(services = services + service, choice = VideoChoice(service.id, model, backendId)) }
        return service
    }

    fun removeService(id: String) {
        keys.set(id, null)
        update { copy(services = services.filterNot { it.id == id }, choice = choice?.takeIf { it.providerId != id }, backups = backups.filterNot { it.providerId == id }) }
    }

    fun serviceKey(id: String): String? = keys.get(id)

    private fun update(block: VideoSettingsState.() -> VideoSettingsState) {
        val next = _state.value.block()
        prefs.edit().putString(KEY, encode(next).toString()).apply()
        _state.value = next
    }

    private fun read(): VideoSettingsState {
        val raw = prefs.getString(KEY, null) ?: return VideoSettingsState()
        return runCatching { decode(Json.parseToJsonElement(raw).jsonObject) }.getOrNull() ?: VideoSettingsState()
    }

    private fun encode(state: VideoSettingsState): JsonObject = buildJsonObject {
        state.choice?.let { c ->
            put("providerId", c.providerId)
            put("model", c.model)
            put("protocol", c.backendId)
        }
        if (state.backups.isNotEmpty()) put("backups", buildJsonArray {
            state.backups.forEach { b ->
                add(buildJsonObject {
                    put("providerId", b.providerId)
                    put("model", b.model)
                    put("protocol", b.backendId)
                })
            }
        })
        put("services", buildJsonArray {
            state.services.forEach { s ->
                add(buildJsonObject {
                    put("id", s.id)
                    put("name", s.name)
                    put("baseUrl", s.baseUrl)
                    put("protocol", s.backendId)
                })
            }
        })
    }

    private fun decode(obj: JsonObject): VideoSettingsState {
        fun str(o: JsonObject, key: String) = (o[key] as? JsonPrimitive)?.contentOrNull
        fun choiceIn(o: JsonObject): VideoChoice? {
            val providerId = str(o, "providerId")
            val backendId = str(o, "protocol")
            return if (providerId.isNullOrBlank() || backendId.isNullOrBlank()) null
            else VideoChoice(providerId, str(o, "model").orEmpty(), backendId)
        }
        val choice = choiceIn(obj)
        val backups = (obj["backups"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::choiceIn) }.take(MAX_BACKUPS)
        val services = (obj["services"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = str(o, "id") ?: return@mapNotNull null
            val url = str(o, "baseUrl") ?: return@mapNotNull null
            val backend = str(o, "protocol") ?: return@mapNotNull null
            VideoService(id, str(o, "name").orEmpty(), url, backend)
        }
        return VideoSettingsState(choice = choice, backups = backups, services = services)
    }

    companion object {
        const val MAX_BACKUPS = 3
        private const val KEY = "video_settings"
        
        const val KEYS_KEY = "video_service_keys"

        @Volatile private var instance: VideoSettings? = null

        /** One object for the app, so every page and task sees the same choice. */
        fun get(context: Context): VideoSettings = instance ?: synchronized(this) {
            instance ?: VideoSettings(
                context.applicationContext.getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE),
                KeystoreKeyCipher(),
            ).also { instance = it }
        }
    }
}
