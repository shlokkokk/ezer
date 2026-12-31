package com.shlok.ezer.core.assembly

import com.shlok.ezer.core.engine.phonedata.PHONE_DATA
import com.shlok.ezer.core.engine.phonedata.PhoneDataCapability
import com.shlok.ezer.core.engine.sandbox.SandboxCapability
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal object CopyMediaToWorkspace : AgentTool {
    override val capability get() = PHONE_DATA
    override val offScreen get() = true
    override val verb = Verb.CopyMediaToWorkspace
    override val label = "Copy photos and files"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("copy_media_to_workspace", Prompts.tool("copy_media_to_workspace"), mapOf(
        "ids" to strArray("id (or uri) of each file from phone_data_read kind=media, at most 50.", 50),
    ), listOf("ids"))

    override fun available(ctx: ToolContext) = ctx[PhoneDataCapability.KEY]?.media != null && ctx[SandboxCapability.KEY] != null
    override fun offered(ctx: ToolContext) = available(ctx) && ctx[SandboxCapability.KEY]!!.session!!.supported

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val ids = a.strList("ids", 1, 50, 500)!!
        val media = ctx[PhoneDataCapability.KEY]!!.media!!
        return ctx[SandboxCapability.KEY]!!.session!!.run { ws ->
            var copied = 0
            val files = ids.map { id ->
                buildJsonObject {
                    put("id", id)
                    try {
                        val f = media.import(id, ws)
                        put("path", f.path); put("bytes", f.size); copied++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SecurityException) {
                        put("error", "permission_missing")
                    } catch (e: Exception) {
                        put("error", e.message ?: e.javaClass.simpleName)
                    }
                }
            }
            ToolExecution(buildJsonObject {
                put("ok", copied > 0); put("copied", copied); put("files", JsonArray(files))
                if (copied == 0) put("error", "copy_failed")
            }, followUpTools = listOf(Verb.RunCommand))
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["ids"] as? JsonArray)?.joinToString(",") { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
}
