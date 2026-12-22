package com.shlok.ezer.proactive

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.shlok.ezer.contracts.AppScopeOwner
import com.shlok.ezer.miniapp.NoticeFeedDispatcher
import com.shlok.ezer.miniapp.NoticeFeedListener
import com.shlok.ezer.settings.FeatureFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NoticeListenerService : NotificationListenerService() {
    private fun runtimeOrNull(): ProactiveRuntime? =
        ProactiveRuntime.orNull(this) ?: if (FeatureFlags.get(this).proactive()) ProactiveRuntime.of(this) else null

    override fun onListenerConnected() {
        current = this
        val runtime = runtimeOrNull()
        if (runtime != null) {
            runtime.onConnected(this)
            return
        }
        AppScopeOwner.of(this).launch(Dispatchers.IO) {
            if (current === this@NoticeListenerService && !NoticeFeedListener.keepBound(this@NoticeListenerService)) unbindQuietly()
        }
    }

    override fun onListenerDisconnected() {
        if (current === this) current = null
        runtimeOrNull()?.onDisconnected(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        if (sbn != null) runCatching { NoticeFeedDispatcher.post(this, sbn) }
        if (sbn != null) runtimeOrNull()?.onPosted(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        if (sbn != null && reason in SEEN_REASONS) runtimeOrNull()?.onSeen(sbn.key, reason)
    }

    
    fun unbindQuietly(): Boolean = runCatching { requestUnbind() }.isSuccess

    
    fun activeOrNull(): Array<StatusBarNotification>? = runCatching { activeNotifications }.getOrNull()

    
    fun importanceOf(key: String): Int? = runCatching {
        val ranking = Ranking()
        if (currentRanking.getRanking(key, ranking)) ranking.importance else null
    }.getOrNull()

    companion object {
        val SEEN_REASONS = setOf(REASON_CLICK, REASON_CANCEL, REASON_CANCEL_ALL)

        
        @Volatile var current: NoticeListenerService? = null
            private set
    }
}
