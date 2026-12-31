package com.shlok.ezer.task

import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.startNothingMore
import com.shlok.ezer.core.engine.run.ChildAgentRunner
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.InputReceipt
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunInput
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.task.ConfirmationNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class TaskRunControl(
    private val service: TaskService,
    private val conversationId: String,
    private val scope: CoroutineScope,
    private val state: TaskRunState,
    private val inbox: RunInbox,
    private val loop: () -> AgentLoop?,
    private val gate: () -> TaskGate?,
    private val takeover: () -> Takeover?,
    private val children: () -> ChildAgentRunner?,
    private val job: () -> Job?,
    private val cancelRequested: () -> Boolean,
    private val setCancelRequested: (Boolean) -> Unit,
    private val shownRef: () -> Boolean,
    private val publish: (TaskState) -> Unit,
    private val key: String,
    private val setStopPressed: (Boolean) -> Unit,
) {
    fun cancel() {
        setStopPressed(true)
        children()?.cancelAll(RunId(key))
        val running = loop()
        running?.startNothingMore()
        val t = takeover()
        when {
            t != null -> scope.launch { t.cancel() }
            running != null -> inbox.cancel()
            else -> {
                setCancelRequested(true)
                job()?.cancel()
            }
        }
    }

    fun resume() {
        val g = gate() ?: return
        val wasOnPage = g.userOnPagePending
        g.resume()
        if (wasOnPage) loop()?.state?.value?.takeIf { it is TaskState.Running }?.let(publish)
    }

    fun takeOver(waitKey: Int?) { takeover()?.let { t -> scope.launch { t.handOver(waitKey) } } }
    fun handBack(waitKey: Int?) { takeover()?.let { t -> scope.launch { t.handBack(waitKey) } } }
    fun finishedMyself(waitKey: Int?) { takeover()?.let { t -> scope.launch { t.finishedMyself(waitKey) } } }
    fun skip(waitKey: Int?) { takeover()?.let { t -> scope.launch { t.skip(waitKey) } } }
    fun putAside(waitKey: Int?) { takeover()?.let { t -> scope.launch { t.putAside(waitKey) } } }

    
    fun answer(text: String, tooLate: () -> Unit) {
        if (loop() == null) return
        if (state._state.value is TaskState.WaitingInput) scope.launch {
            if (inbox.send(RunInput.Answer(text)) != InputReceipt.Accepted) tooLate()
        }
        else tooLate()
    }

    
    suspend fun answerFromChannel(text: String, askId: String): Boolean =
        inbox.send(RunInput.Answer(text, askId)) == InputReceipt.Accepted

    
    suspend fun confirmFromChannel(choice: ConfirmChoice, askId: String): Boolean =
        inbox.send(RunInput.Confirm(choice, askId)) == InputReceipt.Accepted

    
    fun cancelAsk(askId: String): Boolean = loop()?.cancelInput(askId) == true

    val activeAsk: Delivery.Ask? get() = loop()?.activeAsk

    
    fun confirm(choice: ConfirmChoice, key: Int?) {
        val running = loop()
        val waiting = state._state.value as? TaskState.WaitingConfirmation
        if (running != null && waiting != null && key == ConfirmationNotifier.requestKey(waiting)) {
            scope.launch { inbox.send(RunInput.Confirm(choice)) }
        }
    }

    
    fun end(end: TaskState) = synchronized(service.taskState.shownLock) {
        service.taskState._endedRunIds.value = service.taskState._endedRunIds.value + (conversationId to state._runId.value)
        if (shownRef()) service.taskState._endedRunId.value = state._runId.value
        state.setState(end)
    }

    
    fun queue(position: Int) { state.setState(TaskState.Held(GateReason.queued(S.platform.queueAhead(position = position)))) }
    fun dequeue() { state.setState(TaskState.Running(0, TaskService.PREPARING)) }

    
    fun takeoverMessage(state: TaskState): String? {
        val w = state as? TaskState.WaitingTakeover ?: return null
        return listOfNotNull(
            w.message.takeIf { it.isNotBlank() },
            w.item?.let { S.platform.paymentItem(item = it) },
            w.amount?.let { S.platform.paymentAmount(amount = it) },
            w.address?.let { S.platform.paymentAddress(address = it) },
        ).joinToString("\n").ifEmpty { null }
    }
}
