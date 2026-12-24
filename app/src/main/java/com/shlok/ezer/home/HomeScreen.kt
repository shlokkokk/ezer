package com.shlok.ezer.home

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import androidx.glance.appwidget.updateAll
import com.shlok.ezer.R
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.contracts.AppIntentExtras
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.TaskUiCopy
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.RecommendedTaskStore
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.app
import com.shlok.ezer.strings.design
import com.shlok.ezer.task.TaskCenterState
import com.shlok.ezer.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

/** Keeps the widget and the shortcuts of the app icon true. It follows what happens in Ezer, there is no timer. */
internal class HomeScreen(
    private val context: Context,
    private val tasks: TaskCenterState,
    private val conversations: ConversationStore,
    private val saved: RecommendedTaskStore,
) {
    private val flags = FeatureFlags.get(context)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val open: Flow<List<Pair<String, com.shlok.ezer.core.agent.TaskState>>> = tasks.runs.flatMapLatest { runs ->
        if (runs.isEmpty()) flowOf(emptyList()) else combine(runs.map { run -> run.state.map { run.conversationId to it } }) { it.toList() }
    }

    /** What the home screen shows right now, and every change of it. */
    val face: Flow<HomeFace> = combine(
        open, flags.homeTitlesChanges(), saved.tasks.onStart { runCatching { saved.ensureLoaded(seed = { TaskUiCopy.recommendationSeeds() }, retired = { TaskUiCopy.RETIRED_SEEDS }) } },
        merge(conversations.changes, conversations.deletions).map { }.onStart { emit(Unit) },
        Strings.changes.map { }.onStart { emit(Unit) },
    ) { open, titles, saved, _, _ ->
        HomeFace.of(Strings.assistant, titles, open, if (titles) runCatching { conversations.list() }.getOrDefault(emptyList()) else emptyList(), saved)
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            conversations.deletions.collect { id -> attempt("forget") { forget(id) } }
        }
        scope.launch(Dispatchers.IO) {
            // A busy task changes faster than the home screen has to.
            face.debounce(SETTLE_MS).collect { now ->
                attempt("shortcuts") { shortcuts(now) }
                attempt("widget") { HomeWidget().updateAll(context) }
            }
        }
        scope.launch(Dispatchers.IO) {
            // Other colours or another language, with the same content.
            merge(flags.themeModeChanges(), flags.themeAccentChanges(), Strings.changes).debounce(SETTLE_MS)
                .collect { attempt("widget") { HomeWidget().updateAll(context) } }
        }
    }

    private suspend fun attempt(what: String, act: suspend () -> Unit) {
        try { act() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { EzerLog.w(TAG, "$what not updated: ${e.javaClass.simpleName}") }
    }

    private val manager get() = context.getSystemService(ShortcutManager::class.java)

    private fun shortcuts(face: HomeFace) {
        val manager = manager ?: return
        fun info(id: String, label: String, icon: Int, rank: Int, intent: Intent) = ShortcutInfo.Builder(context, id)
            .setShortLabel(label).setIcon(Icon.createWithResource(context, icon)).setRank(rank).setIntent(intent).build()
        val fixed = listOf(
            info("new-chat", S.design.chatNew, R.drawable.home_shortcut_new, 0, newChat(context)),
            info("voice", S.app.homeVoice, R.drawable.home_shortcut_voice, 1, HomeVoiceActivity.intent(context)),
        )
        val room = manager.maxShortcutCountPerActivity - fixed.size
        manager.dynamicShortcuts = fixed + face.chats.take(room.coerceAtLeast(0)).mapIndexed { i, chat ->
            info(CHAT + chat.id, chat.title.take(LABEL), R.drawable.home_shortcut_chat, 2 + i, openChat(context, chat.id))
        }
        // A chat that was put on the home screen on its own keeps its name up to date.
        if (face.titles) manager.pinnedShortcuts.filter { it.isEnabled && it.id.startsWith(CHAT) }.mapNotNull { pinned ->
            val id = pinned.id.removePrefix(CHAT)
            conversations.title(id)?.takeIf { it.isNotBlank() && it.take(LABEL) != pinned.shortLabel?.toString() }
                ?.let { info(pinned.id, it.take(LABEL), R.drawable.home_shortcut_chat, 9, openChat(context, id)) }
        }.takeIf { it.isNotEmpty() }?.let(manager::updateShortcuts)
    }

    /** Android does not let an app take a shortcut off the home screen: it turns grey and says why. */
    private fun forget(conversation: String) {
        val manager = manager ?: return
        manager.removeDynamicShortcuts(listOf(CHAT + conversation))
        manager.disableShortcuts(listOf(CHAT + conversation), S.app.homeChatGone)
    }

    companion object {
        private const val TAG = "EzerHome"
        private const val SETTLE_MS = 700L
        private const val CHAT = "chat-"
        private const val LABEL = 25

        private fun main(context: Context) = Intent(Intent.ACTION_VIEW).setClass(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun newChat(context: Context): Intent = main(context).putExtra(AppIntentExtras.EXTRA_NEW_CHAT, true)
        fun openChat(context: Context, id: String): Intent = main(context).putExtra(AppIntentExtras.EXTRA_OPEN_CONVERSATION, id)
        fun draft(context: Context, text: String): Intent = main(context).putExtra(AppIntentExtras.EXTRA_DRAFT_TEXT, text)
    }
}
