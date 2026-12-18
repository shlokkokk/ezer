package com.shlok.ezer.channel

import android.content.Context
import com.shlok.ezer.EzerApp
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelGateway
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.OwnerIdentity
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.task.replyStopped

fun channelTaskGateway(context: Context, owners: OwnerIdentity, channel: () -> Channel): ChannelGateway {
    val app = context.applicationContext as EzerApp
    return ChannelGateway(
        owners,
        { threadId -> app.taskState.asking(threadId)?.activeAsk },
        object : ChannelGateway.Route {
            override suspend fun newTask(peer: ChannelPeer, messageId: String, text: String) {
                ChannelActivity.touch(context, peer.channelId)
                TaskService.startChannel(context, peer, messageId, text)
            }

            override suspend fun answer(threadId: String, askId: String, text: String): Boolean {
                ChannelActivity.touch(context, channel().id)
                return app.taskState.asking(threadId)?.answerFromChannel(text, askId) == true
            }

            override suspend fun confirm(threadId: String, askId: String, choice: ConfirmChoice): Boolean {
                ChannelActivity.touch(context, channel().id)
                return app.taskState.asking(threadId)?.confirmFromChannel(choice, askId) == true
            }
            override suspend fun stop(runId: RunId) = TaskService.cancel(context, runId.value)
            override suspend fun stopThread(peer: ChannelPeer, messageId: String, text: String) =
                replyStopped(app.outbox, channel(), peer, messageId, TaskService.stopChannelThread(context, peer))

            override suspend fun cancelAsk(threadId: String) {
                val run = app.taskState.asking(threadId) ?: return
                run.activeAsk?.askId?.let(run::cancelAsk)
            }
        },
    )
}
