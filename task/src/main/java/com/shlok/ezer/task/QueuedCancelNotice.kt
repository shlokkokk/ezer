package com.shlok.ezer.task

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.RunDeliveryIds

internal fun queuedCancelDelivery(peer: ChannelPeer, runKey: String, threadId: String): Delivery.Result =
    TaskService.resultDelivery(RunDeliveryIds.result(runKey), threadId, TaskState.Cancelled, null)
