package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.PersonText
import com.shlok.ezer.core.screen.observation.InputHints
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.tool.Outcome
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** The result of a tool as it is written down, and back. Only a playback for the run history is not kept. */
internal object ToolJson {
    fun write(r: ToolExecution): JsonObject = buildJsonObject {
        put("content", r.content)
        r.changed?.let { put("changed", it) }
        if (r.committed) put("committed", true)
        if (r.waitMs != 0L) put("waitMs", r.waitMs)
        r.outcome?.let { put("outcome", outcome(it)) }
        r.place?.let { put("place", LENIENT.encodeToJsonElement(it)) }
        if (r.record.isNotEmpty()) put("record", r.record)
        r.screenElements?.let { put("screenElements", it) }
        if (r.images.isNotEmpty()) put("pictures", JsonArray(r.images.map(Pictures::mark)))
        if (r.imageIds.isNotEmpty()) put("pictureIds", JsonArray(r.imageIds.map { it?.let(::JsonPrimitive) ?: JsonNull }))
        r.frame?.let { put("frame", Pictures.mark(it)) }
        if (r.observations.isNotEmpty()) put("observations", LENIENT.encodeToJsonElement(r.observations.map(::seen)))
        if (r.followUpTools.isNotEmpty()) put("followUpTools", JsonArray(r.followUpTools.map { JsonPrimitive(it.name) }))
    }

    fun read(o: JsonObject) = ToolExecution(
        content = o.obj("content") ?: JsonObject(emptyMap()),
        changed = o.bool("changed"),
        outcome = o.obj("outcome")?.let(::outcome),
        frame = o.obj("frame")?.let(Pictures::standIn),
        images = o.list("pictures").map(Pictures::standIn),
        record = o.obj("record") ?: JsonObject(emptyMap()),
        screenElements = o["screenElements"] as? JsonArray,
        imageIds = (o["pictureIds"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.intOrNull },
        observations = o["observations"]?.let { LENIENT.decodeFromJsonElement<List<Seen>>(it) }.orEmpty().map(::seen),
        place = o["place"]?.let { LENIENT.decodeFromJsonElement<Place>(it) },
        waitMs = o.long("waitMs") ?: 0,
        followUpTools = (o["followUpTools"] as? JsonArray).orEmpty().map { enumValueOf<Verb>((it as JsonPrimitive).content) },
        committed = o.bool("committed") == true,
    )

    @Serializable
    private data class Seen(
        val kind: String, val text: String, val source: String? = null, val place: Place? = null, val title: String? = null,
        val media: List<Int> = emptyList(), val untrusted: Boolean = false, val authored: String? = null,
        val inputs: List<String>? = null, val focused: String? = null, val step: Int = 0, val atMs: Long = 0, val id: Int = 0,
    )

    private fun seen(o: Observation) = Seen(o.kind.wire, o.text, o.source, o.place, o.title, o.media, o.trust == Trust.Untrusted, o.authored,
        o.inputs?.names, o.inputs?.focused, o.step, o.atMs, o.id)

    private fun seen(s: Seen) = Observation(requireNotNull(ObsKind.ofWire(s.kind)) { "Unknown kind of observation: ${s.kind}" }, s.text, s.source, s.place,
        s.title, s.media, if (s.untrusted) Trust.Untrusted else Trust.Trusted, s.authored, s.inputs?.let { InputHints(it, s.focused) }, s.step, s.atMs, s.id)

    @Serializable
    private data class End(
        val kind: String, val message: String = "", val subtype: String? = null, val recoverable: Boolean = false, val reason: String? = null,
        val item: String? = null, val amount: String? = null, val address: String? = null, val options: List<String>? = null,
        val action: String? = null, val target: String? = null, val app: String? = null, val people: List<To> = emptyList(),
        val foregroundApp: String? = null, val taskWide: Boolean = false, val payment: Boolean = true, val byMode: Boolean = false,
    )

    @Serializable private data class To(val to: String, val text: String)

    private fun outcome(o: Outcome): JsonElement = LENIENT.encodeToJsonElement(when (o) {
        is Outcome.Failure -> End("failure", o.message, subtype = o.subtype, recoverable = o.recoverable)
        is Outcome.Takeover -> End("takeover", o.message, reason = o.reason, item = o.item, amount = o.amount, address = o.address)
        is Outcome.Input -> End("input", o.prompt, options = o.options)
        is Outcome.Confirm -> End("confirm", o.request.content, action = o.request.action.name, target = o.request.target, amount = o.request.amount,
            app = o.request.app, people = o.request.people.map { To(it.to, it.text) }, foregroundApp = o.foregroundApp, taskWide = o.taskWide,
            payment = o.payment, byMode = o.byMode)
    })

    private fun outcome(json: JsonObject): Outcome = LENIENT.decodeFromJsonElement<End>(json).let { e ->
        when (e.kind) {
            "failure" -> Outcome.Failure(e.message, e.subtype ?: "interaction_failed", e.recoverable)
            "takeover" -> Outcome.Takeover(e.reason.orEmpty(), e.message, e.item, e.amount, e.address)
            "input" -> Outcome.Input(e.message, e.options)
            "confirm" -> Outcome.Confirm(
                ConfirmationRequest(enumValueOf<IrrevAction>(e.action.orEmpty()), e.target.orEmpty(), e.message, e.amount, e.app.orEmpty(),
                    e.people.map { PersonText(it.to, it.text) }),
                e.foregroundApp, e.taskWide, e.payment, e.byMode)
            else -> throw IllegalArgumentException("Unknown outcome of a tool: ${e.kind}")
        }
    }
}
