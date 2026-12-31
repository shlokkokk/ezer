package com.shlok.ezer.core.engine.phonedata

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.workspace.DeviceFileImport
import kotlinx.serialization.json.JsonObject

const val PHONE_DATA: String = "phonedata"

/** Messages, calls, contacts, the calendar and whatever else the phone keeps. Answers are what the model reads, with `ok` in them. */
interface PhoneDataPort {
    suspend fun read(kind: String, args: JsonObject): JsonObject
    suspend fun write(kind: String, args: JsonObject): JsonObject
    /** [sim]: null is the one the user picked for messages. */
    suspend fun sendSms(to: String, text: String, sim: String?): JsonObject
}

/** Copies a picture, video or sound of the phone into a workspace. */
fun interface MediaImporter {
    suspend fun import(id: String, workspace: String): DeviceFileImport
}

/** What the phone knows, without opening an app. [mediaTools]: what else the task can do with found media. */
internal class PhoneDataCapability(val port: PhoneDataPort, val media: MediaImporter? = null, private val mediaTools: List<AgentTool> = emptyList()) : Capability {
    override val id get() = PHONE_DATA
    override val folds get() = true
    override fun status() = CapabilityStatus.Available
    override fun tools(): List<AgentTool> = PhoneDataGroup.tools + mediaTools
    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(PHONE_DATA))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) { ctx[KEY] = this }

    companion object { val KEY = CapabilityKey<PhoneDataCapability>("engine_phonedata") }
}
