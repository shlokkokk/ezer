package com.shlok.ezer.core.engine.phonedata

import com.shlok.ezer.core.cap.phonedata.PhoneDataCapability as OldCapability
import com.shlok.ezer.core.cap.phonedata.PhoneDataGroup as OldGroup
import com.shlok.ezer.core.cap.phonedata.PhoneDataPort as OldPort
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.phone.PhoneCapability
import com.shlok.ezer.core.engine.phone.taskWith
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.execute
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneDataToolsTest {
    private class Phone(var wrong: Throwable? = null) : PhoneDataPort, OldPort {
        val asked = ArrayList<String>()
        private fun answer(what: String): JsonObject { asked += what; wrong?.let { throw it }; return buildJsonObject { put("ok", asked.size % 4 != 3); put("n", asked.size) } }
        override suspend fun read(kind: String, args: JsonObject) = answer("read $kind $args")
        override suspend fun write(kind: String, args: JsonObject) = answer("write $kind $args")
        override suspend fun sendSms(to: String, text: String, sim: String?) = answer("sms '$to' '$text' $sim")
    }

    private fun task(data: Capability) = taskWith(PhoneCapability(FakeScreen(), false), data)
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private suspend fun ToolDispatcher.call(name: String, args: String): JsonObject = execute(Part.ToolCall("c", name, args)).content
    private fun shape(t: AgentTool) = listOf(t.name, t.verb, t.label, t.risk, t.capability, t.batchable, t.routable, t.offScreen, t.approvalRisk, t.concurrency, t.gateTarget, t.composite, t.boundedInside, t.entry, t.withScreens,
        t.yieldsToSteer, t.promptFile, t.showsScreenAfter, t.reportsEffect, t.logged, t.wideTarget, t.sandboxCallable, t.aimAt(JsonObject(emptyMap())), t.def.description, t.def.spec().parametersJsonSchema).joinToString("\n")

    @Test fun theToolsAskAndAnswerAsBefore() = runTest {
        assertEquals(OldGroup.tools.map(::shape), PhoneDataGroup.tools.map(::shape))
        val words = listOf("\"app\"", "\"uninstall\"", "\"clear_data\"", "\"UNINSTALL\"", "\"grant\"", "\"a.b\"", "\"\"", "\" \"", "7", "null", "true", "\"system_setting\"", "\"secure\"", "\"sms_delete\"", "\"contact_save\"", "\"contact_delete\"",
            "\"calendar_delete\"", "\"sms\"", "\"media\"", "\"clipboard\"", "\"toggle\"", "\"+1 555 0100\"", "\"5550100\"", "\"line\\nbreak\"", "\"${"long ".repeat(1_100)}\"", "{\"name\":\"A\"}")
        val r = Random(4)
        val (before, now) = Phone() to Phone()
        val old = task(OldCapability(before, null, emptyList())); val new = task(PhoneDataCapability(now))
        repeat(6_000) {
            val i = r.nextInt(3); val (was, tool) = OldGroup.tools[i] to PhoneDataGroup.tools[i]
            val keys = tool.def.props.keys + "reason" + "other"
            val picked = keys.filter { r.nextInt(3) == 0 || it == "kind" && r.nextInt(8) > 0 }.associateWith { words.random(r) }.toMutableMap()
            if (r.nextBoolean() && i < 2) picked["kind"] = listOf("app", "app", "sms_delete", "system_setting", "contact_save", "sms", "apps").random(r).let { "\"$it\"" }
            // These two are refused now, see below.
            if (i == 1 && picked["fields"]?.startsWith("{") == false) picked -= "fields"
            if (i == 2 && picked["to"]?.count { it.isDigit() } != 8 && picked["to"] != "\"5550100\"") picked -= "to"
            // Neither is a text that is no text.
            if (i == 2) for (key in listOf("text", "sim")) if (picked[key]?.startsWith("\"") == false) picked -= key
            val args = picked.entries.joinToString(",", "{", "}") { (k, v) -> "\"$k\":$v" }
            val o = json(args)
            assertEquals("${tool.name} $args", listOf(was.approvalRisk(o), was.askFirst(o), was.recipient(o)).toString(), listOf(tool.approvalRisk(o), tool.askFirst(o), tool.recipient(o)).toString())
            assertEquals("${tool.name} $args", old.call(tool.name, args), new.call(tool.name, args))
        }
        assertTrue(now.asked.size > 1_000)
        assertEquals(before.asked, now.asked)
        assertEquals(old.evidence(fresh = false).actions, new.evidence(fresh = false).actions)
    }

    @Test fun whatThePhoneCouldNotDoIsToldAsBefore() = runTest {
        for (wrong in listOf(SecurityException("no way"), SecurityException(), IllegalArgumentException("bad id"), IllegalStateException())) for ((name, args) in listOf("phone_data_read" to """{"kind":"sms"}""", "phone_data_write" to """{"kind":"clipboard"}""", "sms_send" to """{"to":"5550100","text":"x"}"""))
            assertEquals(task(OldCapability(Phone(wrong), null, emptyList())).call(name, args) - "moreTools", task(PhoneDataCapability(Phone(wrong))).call(name, args) - "moreTools")
        assertThrows(CancellationException::class.java) { runBlocking { task(PhoneDataCapability(Phone(CancellationException("stop")))).call("phone_data_read", """{"kind":"sms"}""") } }
    }

    @Test fun thePromptIsTheSame() {
        for (open in listOf(null, setOf(PHONE_DATA), emptySet())) for (offered in listOf(setOf("sms_send"), setOf("phone_data_read"), setOf("web_tap"), emptySet())) {
            val env = PromptEnv(offered, true, 1, open)
            assertEquals(OldCapability(Phone(), null, emptyList()).sections(env), PhoneDataCapability(Phone()).sections(env))
        }
    }

    @Test fun aNameIsNoNumber() = runTest {
        val phone = Phone()
        val task = task(PhoneDataCapability(phone))
        for (to in listOf("Alex", "12", "Alex 5550100", "+", "   ")) {
            val r = task.call("sms_send", """{"to":"$to","text":"x"}""")
            assertEquals(to, "invalid_arguments", r["error"]!!.jsonPrimitive.content)
        }
        assertEquals(emptyList<String>(), phone.asked)
        for (to in listOf("121", "+1 (555) 010-0100", " 5550100 ", "\u0665\u0665\u0665\u0660")) task.call("sms_send", """{"to":"$to","text":"x"}""")
        assertEquals(4, phone.asked.size)
    }

    @Test fun fieldsThatAreNoFieldsAreNotDropped() = runTest {
        val phone = Phone()
        val task = task(PhoneDataCapability(phone))
        assertEquals("invalid_arguments", task.call("phone_data_write", """{"kind":"contact_save","fields":"{\"name\":\"A\"}"}""")["error"]!!.jsonPrimitive.content)
        assertEquals(emptyList<String>(), phone.asked)
        task.call("phone_data_write", """{"kind":"clipboard","value":"x","fields":null}""")
        assertEquals(1, phone.asked.size)
    }
}
