package com.shlok.ezer.core.action

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.phonedata.PhoneDataPort
import com.shlok.ezer.core.cap.phonedata.PhoneDataWrite
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.safety.gate.ConfirmationGate
import com.shlok.ezer.core.media.ImagePort
import com.shlok.ezer.core.media.SavedImage
import com.shlok.ezer.core.media.StoredImage
import com.shlok.ezer.core.model.GeneratedImage
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.vision.LocScreen
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskWideApprovalTest {
    private class Gallery : ImagePort {
        override val modelName = "test"
        override val capabilities = ImageCapabilities(supportsEdit = false)
        val saved = mutableListOf<String>()
        override suspend fun generate(request: ImageRequest): ImageResponse = error("unused")
        override suspend fun readReference(path: String): ImageReference = error("unused")
        override suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String): StoredImage = error("unused")
        override suspend fun saveToGallery(path: String, name: String?): SavedImage {
            saved += path
            return SavedImage("Pictures/Ezer/x.png", "content://x", 4)
        }
    }

    private class Phone : PhoneDataPort {
        val sent = mutableListOf<String>()
        val written = mutableListOf<String>()
        override suspend fun read(kind: String, args: JsonObject) = JsonObject(emptyMap())
        override suspend fun write(kind: String, args: JsonObject): JsonObject {
            written += "$kind ${args["id"]}"
            return buildJsonObject { put("ok", JsonPrimitive(true)) }
        }
        override suspend fun sendSms(to: String, text: String, sim: String?): JsonObject {
            sent += "$to:$text"
            return buildJsonObject { put("ok", JsonPrimitive(true)) }
        }
    }

    private var seq = 0
    private fun call(name: String, args: String) = ModelReply(listOf(Part.ToolCall("c${++seq}", name, args)), StopReason.ToolUse, null)
    private fun save(path: String) = call("image_save", """{"path":"$path"}""")
    private fun sms(to: String, text: String) = call("sms_send", """{"to":"$to","text":"$text"}""")
    private fun deleteContact(id: String) = call("phone_data_write", """{"kind":"contact_delete","id":"$id"}""")
    private val done get() = com.shlok.ezer.core.testing.answerReply("Done")

    private fun loop(m: FakeModel, port: Gallery, gate: ConfirmationGate = ConfirmationGate()) = AgentLoop(
        m, toolDispatcher(LocScreen(), image = port, imageSaveEnabled = true, imageAskBeforeSave = true), "BASE", confirmations = gate,
    )

    private fun loop(m: FakeModel, phone: Phone) = AgentLoop(m, toolDispatcher(LocScreen(), phoneData = phone), "BASE", confirmations = ConfirmationGate())

    
    private suspend fun TestScope.runAnswering(l: AgentLoop, answer: ConfirmChoice): List<Boolean> {
        val asked = mutableListOf<Boolean>()
        val run = async { l.run("Save image") }
        while (true) {
            advanceUntilIdle()
            val s = l.state.value as? TaskState.WaitingConfirmation ?: break
            asked += s.taskWide
            l.answerConfirmation(answer)
        }
        run.await()
        return asked
    }

    @Test fun sameKindIsNotAskedAgainAfterAllowingForTheTask() = runTest {
        val port = Gallery()
        val l = loop(FakeModel(save("/workspace/out/images/a.png"), save("/workspace/out/images/b.png"), done), port)
        assertEquals(listOf(true), runAnswering(l, ConfirmChoice.Task))
        assertEquals(listOf("/workspace/out/images/a.png", "/workspace/out/images/b.png"), port.saved)
    }

    @Test fun allowingOnceStillAsksTheNextTime() = runTest {
        val port = Gallery()
        val l = loop(FakeModel(save("/workspace/out/images/a.png"), save("/workspace/out/images/b.png"), done), port)
        assertEquals(listOf(true, true), runAnswering(l, ConfirmChoice.Once))
        assertEquals(2, port.saved.size)
    }

    @Test fun aNewTaskAsksAgain() = runTest {
        val port = Gallery()
        val gate = ConfirmationGate()
        val first = loop(FakeModel(save("/workspace/out/images/a.png"), done), port, gate)
        assertEquals(listOf(true), runAnswering(first, ConfirmChoice.Task))
        val second = loop(FakeModel(save("/workspace/out/images/b.png"), done), port, gate)
        assertEquals(listOf(true), runAnswering(second, ConfirmChoice.Task))
        assertEquals(2, port.saved.size)
    }

    @Test fun anotherKindIsStillAsked() {
        val gate = ConfirmationGate()
        val gallery = ConfirmationRequest(IrrevAction.other, "", "Save image to gallery: a.png", null, "ezer:gallery")
        assertEquals(com.shlok.ezer.core.safety.gate.DeclareResult.Pending, gate.declare(gallery, gallery.app, taskWide = true))
        gate.decide(ConfirmChoice.Task, 1)
        assertTrue(gate.allowsForTask(gallery.copy(content = "Save image to gallery: b.png")))
        assertFalse(gate.allowsForTask(gallery.copy(app = "ezer:movies")))
        assertFalse(gate.allowsForTask(gallery.copy(action = IrrevAction.delete)))
        assertFalse(gate.allowsForTask(gallery.copy(target = "Alex Chen")))
        val toZhang = ConfirmationRequest(IrrevAction.send, "Alex Chen", "See you tomorrow", null, "ezer:x")
        gate.declare(toZhang, toZhang.app, taskWide = true)
        gate.decide(ConfirmChoice.Task, 2)
        assertTrue(gate.allowsForTask(toZhang.copy(content = "Move it to the day after tomorrow")))
        assertFalse(gate.allowsForTask(toZhang.copy(target = "Sam Lee")))
    }

    @Test fun smsAndSingleDeletesAreDoneWithoutAsking() = runTest {
        val phone = Phone()
        val l = loop(FakeModel(sms("10086", "Check phone balance"), deleteContact("A"), done), phone)
        assertEquals(emptyList<Boolean>(), runAnswering(l, ConfirmChoice.Deny))
        assertEquals(listOf("10086:Check phone balance"), phone.sent)
        assertEquals(1, phone.written.size)
    }

    @Test fun onlySpendingMoneyDoesNotOfferIt() {
        val ask = ConfirmationRequest(IrrevAction.other, "", "x", null, "ezer:x")
        assertTrue(Risk(ActionRisk.Change, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.External, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.Irreversible, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.Unknown, ask = ask).taskWide)
        assertTrue(PhoneDataWrite.approvalRisk(buildJsonObject { put("kind", JsonPrimitive("app")); put("op", JsonPrimitive("clear_data")) }).taskWide)
        assertFalse(Risk(ActionRisk.Change, payment = true, ask = ask).taskWide)
        assertFalse(Risk(ActionRisk.Irreversible, payment = true).taskWide)

        val gate = ConfirmationGate()
        gate.declare(ask, ask.app, taskWide = false)
        gate.decide(ConfirmChoice.Task, 1)
        assertFalse(gate.allowsForTask(ask))
    }
}
