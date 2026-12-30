package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.delay
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class WaitTool : GeneralTool("wait", Verb.Wait, Risk.Read, Leaves.Nothing, "Wait") {
    override val batchable get() = true
    override val yields get() = true
    override val logged get() = true
    override val sheet = sheet("seconds" to buildJsonObject {
        put("type", "number"); put("description", "0.2-10 seconds."); put("minimum", 0.2); put("maximum", 10)
    }, required = listOf("seconds"))

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val seconds = args.number("seconds", 0.2..10.0)!!
        delay((seconds * 1000).toLong())
        return answer { put("waitedSeconds", seconds) }
    }
}
