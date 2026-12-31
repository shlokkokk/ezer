package com.shlok.ezer

import com.shlok.ezer.core.action.ActionExecutor
import com.shlok.ezer.core.action.ActionRecorder
import com.shlok.ezer.core.action.Origin
import com.shlok.ezer.core.action.execution
import com.shlok.ezer.core.engine.safety.guard.OperationGuards
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolExecution

suspend fun ToolDispatcher.runAction(call: Part.ToolCall): ToolExecution =
    ActionExecutor(this, OperationGuards(), null, gate = {}, recorder = ActionRecorder(RunSink.NONE)).run(call, Origin.Model(0)).execution()
