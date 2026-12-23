package com.shlok.ezer.task

import android.content.Context
import android.content.Intent
import com.shlok.ezer.takeover.TakeoverHost

/**
 * [TakeoverHost] implementation bridging [com.shlok.ezer.takeover.TakeoverActivity]
 * to [TaskService] actions without forcing `takeover` to depend on `task`.
 */
object TaskTakeoverHost : TakeoverHost {
    override fun handleAction(context: Context, intent: Intent) {
        val key = intent.getIntExtra(TaskService.EXTRA_WAIT_KEY, -1).takeIf { it >= 0 }
        val run = intent.getStringExtra(TaskService.EXTRA_RUN)
        when (intent.action) {
            TaskService.ACTION_TAKE_OVER -> TaskService.takeOver(context, key, run)
            TaskService.ACTION_HAND_BACK -> TaskService.handBack(context, key, run)
            TaskService.ACTION_FINISHED_MYSELF -> TaskService.finishedMyself(context, key, run)
            TaskService.ACTION_SKIP -> TaskService.skip(context, key, run)
        }
    }
}
