package com.shlok.ezer.core.engine.trigger

import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** [unread] holds the text of every entry that makes no sense, so that the host can keep it. Nothing disappears silently. */
class SavedPlans(val snapshot: TriggerSnapshot, val unread: List<String>)

/** Reads the plans one by one, so that one broken entry does not take the others with it. Null when the text is no plan file at all. */
fun readSavedPlans(text: String): SavedPlans? {
    val (plans, slots) = runCatching {
        Json.parseToJsonElement(text).jsonObject.let { it.getValue("triggers").jsonArray to it.getValue("windows").jsonArray }
    }.getOrNull() ?: return null
    val unread = mutableListOf<String>()
    fun <T> List<JsonElement>.read(decode: (JsonElement) -> T?): List<T> =
        mapNotNull { entry -> decode(entry).also { if (it == null) unread += entry.toString() } }
    return SavedPlans(TriggerSnapshot(plans.read { readable<TriggerDefinition>(it) }, slots.read { readable<TriggerWindow>(it) ?: unclearRun(it) }), unread)
}

fun writeSavedPlans(snapshot: TriggerSnapshot): String = Json.encodeToString(snapshot)

private inline fun <reified T> readable(entry: JsonElement): T? = runCatching { Json.decodeFromJsonElement<T>(entry) }.getOrNull()

/** A run in words this version does not know. It must not run again, so it counts as unclear as long as it is known which run it was. */
private fun unclearRun(entry: JsonElement): TriggerWindow? = runCatching {
    val slot = entry as JsonObject
    val due = slot.getValue("dueAtMs").jsonPrimitive.long
    TriggerWindow(slot.getValue("triggerId").jsonPrimitive.content, due, (slot["claimedAtMs"] as? JsonPrimitive)?.long ?: due, state = TriggerWindowState.Unknown)
}.getOrNull()
