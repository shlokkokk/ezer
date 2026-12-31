package com.shlok.ezer.channel

import android.content.Context
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.engine.run.ChannelGateway
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.OwnerIdentity
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.task.OutboxOwner
import com.shlok.ezer.task.TaskCenterState
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.task.openPersonReply
import com.shlok.ezer.task.replyAskClosed
import com.shlok.ezer.task.replyLate
import com.shlok.ezer.task.replyStopped

fun channelTaskGateway(context: Context, owners: OwnerIdentity, channel: () -> Channel): ChannelGateway {
    val taskState = TaskCenterState.of(context)
    val outbox = OutboxOwner.of(context)
    return ChannelGateway(
        owners,
        { threadId -> taskState.asking(threadId)?.activeAsk },
        object : ChannelGateway.Route {
            override suspend fun newTask(peer: ChannelPeer, messageId: String, text: String) {
                ChannelActivity.touch(context, peer.channelId)
                TaskService.startChannel(context, peer, messageId, text)
            }

            override suspend fun answer(threadId: String, askId: String, text: String): Boolean {
                ChannelActivity.touch(context, channel().id)
                return taskState.asking(threadId)?.answerFromChannel(text, askId) == true
            }

            override suspend fun confirm(threadId: String, askId: String, choice: ConfirmChoice): Boolean {
                ChannelActivity.touch(context, channel().id)
                return taskState.asking(threadId)?.confirmFromChannel(choice, askId) == true
            }
            override suspend fun stop(runId: RunId) = TaskService.cancel(context, runId.value)
            override suspend fun stopThread(peer: ChannelPeer, messageId: String, text: String) =
                replyStopped(outbox, channel(), peer, messageId, TaskService.stopChannelThread(context, peer))

            override suspend fun answersLate(peer: ChannelPeer, messageId: String, text: String): Boolean {
                val reply = openPersonReply(context, peer, messageId, text) ?: return false
                ChannelActivity.touch(context, peer.channelId)
                replyLate(outbox, channel(), peer, messageId, reply)
                return true
            }

            override suspend fun askClosed(peer: ChannelPeer, messageId: String) = replyAskClosed(outbox, channel(), peer, messageId)

            override suspend fun cancelAsk(threadId: String) {
                val run = taskState.asking(threadId) ?: return
                run.activeAsk?.askId?.let(run::cancelAsk)
            }
        },
    )
}
