package com.shlok.ezer.task

import android.app.NotificationManager
import com.shlok.ezer.contracts.TaskNotificationChannels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TaskChannelsTest {
    @Test fun attentionChannelCreatedHigh() {
        assertEquals(NotificationManager.IMPORTANCE_HIGH, TaskService.CHANNEL_IMPORTANCE[TaskService.CHANNEL_ATTENTION])
    }

    @Test fun resultHighProgressQuiet() {
        assertEquals(NotificationManager.IMPORTANCE_HIGH, TaskService.CHANNEL_IMPORTANCE[TaskService.CHANNEL_RESULT])
        assertEquals(NotificationManager.IMPORTANCE_LOW, TaskService.CHANNEL_IMPORTANCE["task_progress"])
    }

    @Test fun resultChannelUsesNewIdAndOldIsDeleted() {
        assertEquals("task_result_v2", TaskService.CHANNEL_RESULT)
        assertEquals("task_result", TaskService.OLD_CHANNEL_RESULT)
        assertNotEquals(TaskService.OLD_CHANNEL_RESULT, TaskService.CHANNEL_RESULT)
        assertFalse(TaskService.CHANNEL_IMPORTANCE.containsKey(TaskService.OLD_CHANNEL_RESULT))
    }

    @Test fun channelIdsStayExactlyAsInstalled() {
        assertEquals("task_progress", TaskNotificationChannels.CHANNEL_PROGRESS)
        assertEquals("task_result_v2", TaskNotificationChannels.CHANNEL_RESULT)
        assertEquals("task_attention", TaskNotificationChannels.CHANNEL_ATTENTION)
        assertEquals("computer_link", TaskNotificationChannels.CHANNEL_COMPUTER)
    }

    @Test fun serviceCreatesExactlyTheContractChannels() {
        assertEquals(
            setOf(
                TaskNotificationChannels.CHANNEL_PROGRESS,
                TaskNotificationChannels.CHANNEL_RESULT,
                TaskNotificationChannels.CHANNEL_ATTENTION,
                TaskNotificationChannels.CHANNEL_COMPUTER,
            ),
            TaskService.CHANNEL_IMPORTANCE.keys,
        )
    }
}
