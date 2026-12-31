package com.shlok.ezer.core.cap.phone

import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.screen.uistate.action
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal object TakeUserApp : PhoneTool {
    override val verb = Verb.TakeUserApp
    override val label = "Take over the app on your screen"
    override val risk = Risk.Write
    override val entry = Entry.Opens
    override val showsScreenAfter = true
    override val logged = true
    override val def = ToolDef("phone_take_user_app", Prompts.tool("phone_take_user_app"), emptyMap(), emptyList())

    
    override fun aimAt(o: JsonObject): String? = null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        ctx.refusedPay = null
        val r = ctx.action(ctx.phone.screen.takeUserApp())
        if (r.content["ok"] == JsonPrimitive(true)) ctx.appOpened = true
        return r
    }
}

internal object PresentToUser : PhoneTool {
    override val verb = Verb.PresentToUser
    override val label = "Put the app back on your screen"
    override val risk = Risk.Write
    override val logged = true
    override val def = ToolDef("phone_present_to_user", Prompts.tool("phone_present_to_user"), emptyMap(), emptyList())

    override fun aimAt(o: JsonObject): String? = null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = ctx.action(ctx.phone.screen.presentToUser())
}
