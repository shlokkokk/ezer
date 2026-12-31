package com.shlok.ezer.teach

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.core.engine.teach.TeachPhase
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.memory

object TeachNotifier {
    const val PAUSE = "com.shlok.ezer.teach.PAUSE"
    const val RESUME = "com.shlok.ezer.teach.RESUME"
    const val END = "com.shlok.ezer.teach.END"
    private const val CHANNEL = "teach"
    private const val ID = 7

    
    fun tryShow(context: Context, phase: TeachPhase) {
        runCatching { show(context, phase) }
    }

    fun show(context: Context, phase: TeachPhase) {
        if (phase != TeachPhase.Recording && phase != TeachPhase.Paused) {
            cancel(context)
            return
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, S.memory.teachChannel, NotificationManager.IMPORTANCE_LOW))
        val learning = phase == TeachPhase.Recording
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(DesignR.drawable.ic_notification)
            .setContentTitle(if (learning) S.memory.teachLearning else S.memory.teachPaused)
            .setContentText(S.memory.teachNotification)
            .setOngoing(learning)
            .setContentIntent(open(context))
        if (learning) builder.addAction(action(context, PAUSE, S.memory.teachPause, 1))
        else builder.addAction(action(context, RESUME, S.memory.teachResume, 2))
        builder.addAction(action(context, END, S.memory.teachEnd, 3))
        // Discarding asks first, and that needs the page.
        builder.addAction(Notification.Action.Builder(Icon.createWithResource(context, DesignR.drawable.ic_notification), S.memory.teachDiscard, open(context)).build())
        nm.notify(ID, builder.build())
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID)
    }

    private fun action(context: Context, name: String, title: String, request: Int): Notification.Action {
        val intent = Intent(context, TeachReceiver::class.java).setAction(name)
        val pending = PendingIntent.getBroadcast(
            context, request, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val icon = Icon.createWithResource(context, DesignR.drawable.ic_notification)
        return Notification.Action.Builder(icon, title, pending).build()
    }

    private fun open(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 5,
        com.shlok.ezer.task.TaskService.openAppIntent(context).putExtra(com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_TEACH, true),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
