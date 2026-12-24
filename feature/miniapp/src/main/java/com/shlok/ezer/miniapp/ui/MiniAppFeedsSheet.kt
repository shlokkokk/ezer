package com.shlok.ezer.miniapp.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.miniapp.MiniAppFeeds
import com.shlok.ezer.miniapp.MiniApps
import com.shlok.ezer.platform.ListenerComponent
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.SearchField
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.format.TextStyle
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.miniapp

enum class FeedControl { Switch, GrantAccess }

internal fun feedControl(notification: Boolean, enabled: Boolean, authorized: Boolean): FeedControl =
    if (notification && !enabled && !authorized) FeedControl.GrantAccess else FeedControl.Switch

internal fun shownApps(state: FeedState?, feed: FeedDecl): List<String> {
    val on = feed.on.notification ?: return emptyList()
    return state?.apps.orEmpty().ifEmpty { on.apps }
}

private class FeedsView(val feeds: List<FeedDecl>, val states: Map<String, FeedState>, val authorized: Boolean, val labels: Map<String, String>)

@Composable
fun MiniAppFeedsSheet(appId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val mini = remember { MiniApps.get(context) }
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var resumes by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val view by produceState<FeedsView?>(null, reload, resumes) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val feeds = mini.store.manifest(appId).feeds
                val states = mini.store.entry(appId)?.feeds.orEmpty()
                val pkgs = feeds.flatMap { shownApps(states[it.id], it) }.distinct()
                val authorized = listenerAccess(context)
                FeedsView(feeds, states, authorized, pkgs.associateWith { AppLabels.label(context, it) })
            }.getOrNull()
        }
    }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<FeedDecl?>(null) }

    
    fun change(block: () -> Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching(block).getOrDefault(false) }
            if (!ok) context.showNotice(S.miniapp.feedEnableFailed)
            busy = false
            reload++
        }
    }

    MiniAppSheet(S.miniapp.menuFeeds, "miniapp-feeds", onDismiss) {
        val v = view ?: return@MiniAppSheet
        if (v.feeds.isEmpty()) {
            EmptyNote(S.miniapp.feedsEmpty)
            return@MiniAppSheet
        }
        v.feeds.forEachIndexed { i, f ->
            val state = v.states[f.id]
            val enabled = state?.enabled == true
            val notification = f.on.notification != null
            val apps = shownApps(state, f)
            val c = EzerTheme.colors
            val (detail, detailColor) = when {
                notification && enabled && !v.authorized -> S.miniapp.feedNoAccess to c.warn
                notification -> S.miniapp.feedPickApps to c.accent
                else -> null to c.ink3
            }
            ListRow(
                null, f.title, subtitle = describe(f, apps.map { v.labels[it] ?: it }), first = i == 0,
                detail = detail, detailColor = detailColor,
                onClick = if (notification && !busy) ({ picking = f }) else null,
                modifier = Modifier.testTag("miniapp-feed-${f.id}"),
            ) {
                when (feedControl(notification, enabled, v.authorized)) {
                    FeedControl.Switch -> EzerSwitch(
                        enabled,
                        { on ->
                            change {
                                if (on) MiniAppFeeds.enable(context, appId, f.id, state?.apps.orEmpty()).isSuccess
                                else true.also { MiniAppFeeds.disable(context, appId, f.id) }
                            }
                        },
                        Modifier.testTag("miniapp-feed-switch-${f.id}"),
                        enabled = !busy,
                    )
                    FeedControl.GrantAccess -> EzerButton(
                        S.miniapp.feedGrant, { openListenerSettings(context) },
                        Modifier.testTag("miniapp-feed-grant-${f.id}"), kind = ButtonKind.Tonal, size = ButtonSize.Small,
                    )
                }
            }
        }
    }

    picking?.let { f ->
        val state = view?.states?.get(f.id)
        AppPickerSheet(
            chosen = shownApps(state, f),
            onDismiss = { picking = null },
            onDone = { apps ->
                picking = null
                change {
                    if (state?.enabled == true) MiniAppFeeds.enable(context, appId, f.id, apps).isSuccess
                    else true.also {
                        mini.store.update(appId) { e -> e.copy(feeds = e.feeds + (f.id to (e.feeds[f.id] ?: FeedState()).copy(apps = apps))) }
                    }
                }
            },
        )
    }
}

@Composable
internal fun describe(f: FeedDecl, appLabels: List<String>): String {
    val kind: String
    val detail: String
    val schedule = f.on.schedule
    val web = f.on.webCheck
    when {
        schedule != null -> {
            kind = S.miniapp.feedKindSchedule
            detail = when {
                schedule.dailyAt.isEmpty() -> S.miniapp.feedEvery(minutes = schedule.everyMinutes ?: 0)
                schedule.weekdays.isEmpty() -> S.miniapp.feedDaily(times = schedule.dailyAt.joinToString(", "))
                else -> S.miniapp.feedWeekly(days = days(schedule.weekdays), times = schedule.dailyAt.joinToString(", "))
            }
        }
        web != null -> {
            kind = S.miniapp.feedKindWeb
            detail = S.miniapp.feedWebEvery(minutes = web.everyMinutes)
        }
        else -> {
            kind = S.miniapp.feedKindNotification
            detail = if (appLabels.isEmpty()) S.miniapp.feedAppsAll
            else S.miniapp.feedApps(apps = appLabels.joinToString(", "))
        }
    }
    return "$kind · $detail"
}

private fun days(weekdays: List<Int>): String = weekdays.filter { it in 1..7 }.distinct().sorted()
    .joinToString(", ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, uiLocale()) }

private fun listenerAccess(context: Context): Boolean = runCatching {
    context.getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ListenerComponent.of(context))
}.getOrDefault(false)

private fun openListenerSettings(context: Context) {
    ListenerComponent.enable(context)
    runCatching {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private class PickApp(val pkg: String, val label: String)

@Composable
private fun AppPickerSheet(chosen: List<String>, onDismiss: () -> Unit, onDone: (List<String>) -> Unit) {
    val context = LocalContext.current
    var picked by remember { mutableStateOf(chosen) }
    var query by remember { mutableStateOf("") }
    val apps by produceState<List<PickApp>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { launcherApps(context, chosen) }.getOrDefault(emptyList()) }
    }
    MiniAppSheet(S.miniapp.feedAppsTitle, "miniapp-feed-apps", onDismiss) {
        val c = EzerTheme.colors
        Box(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 8.dp)) {
            SearchField(query, { query = it }, S.design.search, onClear = { query = "" })
        }
        ListRow(
            null, S.miniapp.feedAppsAny, first = true,
            onClick = { picked = emptyList() }, modifier = Modifier.testTag("miniapp-feed-apps-any"),
        ) {
            if (picked.isEmpty()) Icon(EzerIcons.Check, null, Modifier.size(20.dp), tint = c.accent)
        }
        val q = query.trim()
        apps.orEmpty().filter { q.isEmpty() || it.label.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true) }.forEach { a ->
            val on = a.pkg in picked
            ListRow(
                null, a.label, subtitle = a.pkg,
                onClick = { picked = if (on) picked - a.pkg else picked + a.pkg },
                modifier = Modifier.testTag("miniapp-feed-app-${a.pkg}"),
            ) {
                if (on) Icon(EzerIcons.Check, null, Modifier.size(20.dp), tint = c.accent)
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 16.dp)) {
            EzerButton(S.device.done, { onDone(picked) }, Modifier.fillMaxWidth().testTag("miniapp-feed-apps-done"))
        }
    }
}

private fun launcherApps(context: Context, chosen: List<String>): List<PickApp> {
    val pm = context.packageManager
    val launchable = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.packageName }
    return (launchable + chosen).distinct().filter { it != context.packageName }
        .map { PickApp(it, AppLabels.label(context, it)) }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}
