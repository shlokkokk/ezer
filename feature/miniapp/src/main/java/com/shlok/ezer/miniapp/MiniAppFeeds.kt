package com.shlok.ezer.miniapp

import android.content.Context
import com.shlok.ezer.core.engine.miniapp.Feeds
import com.shlok.ezer.core.engine.miniapp.MiniAppStore
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.task.TriggerRuntime
import java.time.ZoneId
import java.util.UUID

object MiniAppFeeds {
    
    @Synchronized fun enable(context: Context, appId: String, feedId: String, apps: List<String>): Result<Unit> =
        try { switch(context).enable(appId, feedId, apps) } finally { NoticeFeedListener.sync(context) }

    
    @Synchronized fun disable(context: Context, appId: String, feedId: String) =
        try { switch(context).disable(appId, feedId) } finally { NoticeFeedListener.sync(context) }

    
    @Synchronized fun removeAll(context: Context, appId: String) =
        try { switch(context).removeAll(appId) } finally { NoticeFeedListener.sync(context) }

    
    @Synchronized fun resync(context: Context, appId: String): List<String> =
        try { switch(context).resync(appId) } finally { NoticeFeedListener.sync(context) }

    private fun switch(context: Context): FeedSwitch {
        val app = context.applicationContext
        val mini = MiniApps.get(app)
        return FeedSwitch(
            mini.store,
            conversationFor = mini::conversationFor,
            schedule = { TriggerRuntime.schedule(app, it) },
            unschedule = { TriggerRuntime.remove(app, it) },
            planned = { TriggerRuntime.list(app) },
            zone = ZoneId.systemDefault(),
            newId = { "feed-" + UUID.randomUUID() },
        )
    }
}

internal class FeedSwitch(
    private val store: MiniAppStore,
    private val conversationFor: (String) -> String?,
    private val schedule: (TriggerDefinition) -> Unit,
    private val unschedule: (String) -> Unit,
    private val planned: () -> List<TriggerDefinition>,
    private val zone: ZoneId,
    private val newId: () -> String,
) {
    fun enable(appId: String, feedId: String, apps: List<String>): Result<Unit> = runCatching {
        val entry = store.entry(appId) ?: throw NoSuchElementException("no mini app $appId")
        val feed = store.manifest(appId).feeds.firstOrNull { it.id == feedId }
            ?: throw IllegalArgumentException("mini app $appId has no feed $feedId")
        val old = entry.feeds[feedId] ?: FeedState()
        if (feed.on.notification != null) {
            store.update(appId) { e -> e.copy(feeds = e.feeds + (feedId to old.copy(enabled = true, apps = apps))) }
            return@runCatching
        }
        val thread = conversationFor(appId) ?: throw NoSuchElementException("no mini app $appId")
        val plan = Feeds.trigger(appId, feed, thread, newId(), store.clock(), zone)
        schedule(plan)
        try {
            store.update(appId) { e -> e.copy(feeds = e.feeds + (feedId to old.copy(enabled = true, apps = apps, triggerId = plan.id))) }
        } catch (e: Exception) {
            runCatching { unschedule(plan.id) }
            throw e
        }
        old.triggerId?.takeIf { it != plan.id }?.let(unschedule)
    }

    fun disable(appId: String, feedId: String) {
        val state = store.entry(appId)?.feeds?.get(feedId)
        val ids = setOfNotNull(state?.triggerId) +
            planned().filter { it.miniappId == appId && it.miniappFeed == feedId }.map { it.id }
        ids.forEach(unschedule)
        if (state != null) updateIfPresent(appId) { e ->
            e.copy(feeds = e.feeds + (feedId to (e.feeds[feedId] ?: state).copy(enabled = false, triggerId = null)))
        }
    }

    fun removeAll(appId: String) {
        val entry = store.entry(appId)
        val ids = entry?.feeds?.values?.mapNotNull { it.triggerId }.orEmpty().toSet() +
            planned().filter { it.miniappId == appId }.map { it.id }
        ids.forEach(unschedule)
        if (entry != null) updateIfPresent(appId) { e ->
            e.copy(feeds = e.feeds.mapValues { (_, s) -> s.copy(enabled = false, triggerId = null) })
        }
    }

    
    fun resync(appId: String): List<String> {
        val entry = store.entry(appId) ?: return emptyList()
        val declared = store.manifest(appId).feeds.map { it.id }.toSet()
        return entry.feeds.filterValues { it.enabled }.mapNotNull { (feedId, state) ->
            disable(appId, feedId)
            if (feedId !in declared) return@mapNotNull null
            feedId.takeIf { enable(appId, feedId, state.apps).isFailure }
        }
    }

    
    private fun updateIfPresent(appId: String, f: (com.shlok.ezer.core.miniapp.MiniAppEntry) -> com.shlok.ezer.core.miniapp.MiniAppEntry) {
        try {
            store.update(appId, f)
        } catch (_: NoSuchElementException) {
        }
    }
}
