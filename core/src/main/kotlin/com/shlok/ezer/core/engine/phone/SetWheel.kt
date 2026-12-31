package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.screen.session.screen
import com.shlok.ezer.core.engine.screen.session.withPortRef
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.FAILURE_MESSAGES
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.failCode
import com.shlok.ezer.core.tool.refExpired
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object SetWheel : PhoneTool(
    "phone_set_wheel", Verb.SetWheel, Risk.Write, "Turn picker wheel",
    linkedMapOf(
        "ref" to str("Element ref such as @e3 from the latest read of this screen; must be paired with its snapshotId. The wheel itself, or the item it currently shows."),
        "snapshotId" to str("snapshotId of the screen read that produced the ref. A mismatch returns ref_expired."),
        "value" to str("The value the wheel should show, as written on it, e.g. 9, 40, 2026, PM, Beijing."),
    ),
    required = listOf("ref", "snapshotId", "value"),
) {
    override val batchable get() = true
    override val showsScreenAfter get() = true
    override val reportsEffect get() = true
    override val logged get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val wheel = a.ref() ?: throw ArgError("ref", "required")
        val value = a.str("value", max = 60)!!.trim()
        return ctx.withPortRef(wheel) { ref ->
            val (id, snapshot) = ref!!
            val o = ctx.screen.setWheel(id, snapshot, value)
            when (o.error) {
                "ref_expired" -> return@withPortRef refExpired(Feedback["ref_expired"], "element_lost")
                "no_app_open" -> return@withPortRef failCode("no_app_open")
            }
            val code = when {
                o.reached -> null
                o.error == "not_a_wheel" -> "not_a_wheel"
                o.error == "unknown_value" -> "wheel_unreadable"
                o.error == "at_end" -> "wheel_at_end"
                o.error == "not_moving" -> "wheel_not_moving"
                else -> "wheel_not_reached"
            }
            ToolExecution(buildJsonObject {
                put("ok", code == null)
                code?.let { put("error", it); put("message", listOfNotNull(FAILURE_MESSAGES.getValue(it), o.hint).joinToString(" ")) }
                put("target", value)
                o.value?.let { put("value", it) }
                o.from?.let { put("from", it) }
                put("attempts", o.attempts); put("method", o.method)
                o.hint?.takeIf { code == null }?.let { put("hint", it) }
            }, changed = o.attempts > 0 && o.value != o.from)
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.text("value")
}
