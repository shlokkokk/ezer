package com.shlok.ezer

import com.shlok.ezer.core.engine.action.ActionExecutor
import com.shlok.ezer.core.engine.action.ActionRecorder
import com.shlok.ezer.core.engine.action.Origin
import com.shlok.ezer.core.engine.action.execution
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.tool.ToolExecution

suspend fun ToolDispatcher.runAction(call: Part.ToolCall): ToolExecution =
    ActionExecutor(this, OperationGuards(), null, gate = {}, recorder = ActionRecorder(RunSink.NONE)).run(call, Origin.Model(0)).execution()
