package com.shlok.ezer.chat

import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.PersonaStore
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files

/**
 * Stateless disk codecs for per-conversation sidecar metadata files.
 * Callers must hold [ConversationStore]'s lock when reading or writing.
 */
internal object ConversationMetadata {
    const val MAX_PERSONA_HISTORY = 50
    private val callsJson = Json { ignoreUnknownKeys = true }

    fun readLong(f: File): Long? =
        runCatching { f.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    fun readText(f: File): String? =
        runCatching { f.takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.takeIf(String::isNotEmpty)

    fun readPageOrigin(f: File): PageOrigin? = runCatching {
        if (!f.isFile) return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        PageOrigin(str(o, "url") ?: return@runCatching null, str(o, "host") ?: return@runCatching null, str(o, "title").orEmpty())
    }.getOrNull()

    fun writePageOrigin(f: File, origin: PageOrigin): Boolean {
        val json = buildJsonObject { put("url", origin.url); put("host", origin.host); put("title", origin.title) }
        return runCatching { f.writeText(json.toString()) }.isSuccess
    }

    fun readPersona(f: File): PersonaBinding? = runCatching {
        if (!f.isFile) return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val current = str(o, "current")?.takeIf(PersonaStore::isValidId) ?: return@runCatching null
        val history = objects(o, "history").mapNotNull { h ->
            val to = str(h, "to")?.takeIf(PersonaStore::isValidId) ?: return@mapNotNull null
            val at = (h["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
            PersonaSwitch(at, str(h, "from")?.takeIf(PersonaStore::isValidId), to)
        }
        PersonaBinding(current, history.takeLast(MAX_PERSONA_HISTORY))
    }.getOrNull()

    fun writePersona(f: File, personaId: String, previous: PersonaBinding?, at: Long): Boolean {
        val history = buildList {
            addAll(previous?.history.orEmpty())
            previous?.personaId?.takeIf { it != personaId }?.let { add(PersonaSwitch(at, it, personaId)) }
        }.takeLast(MAX_PERSONA_HISTORY)
        val json = buildJsonObject {
            put("version", 1)
            put("current", personaId)
            put("history", buildJsonArray {
                history.forEach { h ->
                    add(buildJsonObject {
                        put("at", h.at)
                        h.from?.let { put("from", it) }
                        put("to", h.to)
                    })
                }
            })
        }
        return runCatching {
            AtomicFiles.write(f, json.toString(), durable = true, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }.isSuccess
    }

    private fun mode(o: JsonObject, key: String): ApprovalMode? = o[key]?.let { ApprovalMode.saved(str(o, key) ?: "?") }

    fun readSettings(f: File): ConversationSettings = runCatching {
        if (!f.isFile) return@runCatching ConversationSettings()
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching ConversationSettings()
        val main = (o["main"] as? JsonObject)?.let { choice ->
            val id = str(choice, "id")?.takeIf(String::isNotEmpty) ?: return@let null
            when (str(choice, "kind")) {
                "model" -> ModelChoice.Model(id)
                "group" -> ModelChoice.Group(id)
                else -> null
            }
        }
        ConversationSettings(main, str(o, "effort")?.takeIf(String::isNotEmpty), mode(o, "approval"), mode(o, "beforePreview"))
    }.getOrDefault(ConversationSettings())

    fun writeSettings(f: File, settings: ConversationSettings, ensureDir: () -> Unit): Boolean = runCatching {
        if (settings == ConversationSettings()) {
            !f.exists() || Files.deleteIfExists(f.toPath()).let { true }
        } else {
            ensureDir()
            val json = buildJsonObject {
                settings.main?.let { choice ->
                    put("main", buildJsonObject {
                        put("kind", if (choice is ModelChoice.Model) "model" else "group")
                        put("id", when (choice) {
                            is ModelChoice.Model -> choice.configId
                            is ModelChoice.Group -> choice.groupId
                        })
                    })
                }
                settings.effort?.let { put("effort", it) }
                settings.approval?.let { put("approval", it.name) }
                settings.beforePreview?.let { put("beforePreview", it.name) }
            }
            AtomicFiles.write(f, json.toString(), durable = true)
            true
        }
    }.getOrDefault(false)

    fun readBranchOrigin(f: File): BranchOrigin? = runCatching {
        if (!f.isFile) return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val parentId = str(o, "parent")?.takeIf(String::isNotEmpty) ?: return@runCatching null
        val parentTurn = (o["turn"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.takeIf { it >= 0 } ?: return@runCatching null
        val afterTurn = (o["after"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: return@runCatching null
        val at = (o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@runCatching null
        BranchOrigin(parentId, parentTurn, afterTurn, at)
    }.getOrNull()

    fun writeBranchOrigin(f: File, origin: BranchOrigin) {
        val json = buildJsonObject {
            put("parent", origin.parentId); put("turn", origin.parentTurn); put("after", origin.afterTurn); put("at", origin.at)
        }
        runCatching {
            AtomicFiles.write(f, json.toString(), durable = true,
                move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
    }

    fun readCalls(f: File): List<ConversationCall> = runCatching {
        if (!f.isFile) return@runCatching emptyList()
        callsJson.decodeFromString(ListSerializer(ConversationCall.serializer()), f.readText())
    }.getOrDefault(emptyList())

    fun writeCalls(f: File, calls: List<ConversationCall>): Boolean = runCatching {
        AtomicFiles.write(f, callsJson.encodeToString(ListSerializer(ConversationCall.serializer()), calls), durable = true)
    }.isSuccess

    private fun objects(o: JsonObject, k: String) = (o[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
}
