package com.shlok.ezer.task

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.shlok.ezer.contracts.ChannelTaskAccess
import com.shlok.ezer.core.person.Chosen
import com.shlok.ezer.core.person.OpenPerson
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.settings.ChosenPeople
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

/**
 * A plan ran while nobody was there and it was not clear whom it writes to. Nothing was sent. This asks with a silent notification and, when
 * a chat app is linked, there too. After the answer it asks once more whether to send now, because hours may have passed.
 */
internal class LatePeople(private val context: Context, private val store: OpenPeopleStore = OpenPeopleStore.of(context)) {
    fun add(open: OpenPerson, peer: ChannelPeer?) {
        if (!store.add(open)) return
        open.triggerId?.let { id -> TriggerRuntime.changePeople(context, id) { it.copy(openPeople = (it.openPeople + open.said).distinct()) } }
        show(open)
        (context.applicationContext as? ChannelTaskAccess.Owner)?.channelTaskAccess?.pushToOwnerChannel(context, "person:${open.id}:${open.at}", inChat(open), peer)
    }

    /** After the phone or Ezer started again. */
    fun showAll() = store.all().filterNot { it.hidden }.forEach { show(it.open) }

    fun hide(id: String) = store.hide(id)

    /** What the user picked or typed in the notification. Something that fits nobody shows the question again. */
    fun answered(id: String, reply: String) {
        val open = store.get(id) ?: return dismiss(id)
        val answer = open.read(reply) ?: return show(open)
        act(open, answer) { goal -> TaskService.start(context, goal, open.threadId.ifEmpty { null }) }
    }

    /** What to answer in the chat app, or null when [text] is not about an open question. */
    fun answeredInChat(peer: ChannelPeer, messageId: String, text: String): String? {
        val now = System.currentTimeMillis()
        val entry = store.all().filter { it.open.answersInChat(now) }.maxByOrNull { it.open.at } ?: return null
        // The chat app may hand over the same message twice. Its "1" chose the person and is not also the yes.
        if (entry.chatMessage == messageId) return inChat(entry.open)
        val open = if (entry.chatMessage == null) entry.open.copy(chosen = null) else entry.open
        val answer = open.read(text) ?: return null
        val next = act(open, answer, messageId) { goal -> TaskService.startChannel(context, peer, messageId, goal) }
        return when {
            next != null -> inChat(next)
            answer is OpenPerson.Answer.Drop -> S.taskEngine.personLateDropped
            else -> S.taskEngine.personLateSending
        }
    }

    /** The question as it goes on, or null when it is settled. */
    private fun act(open: OpenPerson, answer: OpenPerson.Answer, chatMessage: String? = null, start: (String) -> Unit): OpenPerson? {
        when (answer) {
            is OpenPerson.Answer.Who -> {
                val person = answer.person
                ChosenPeople.get(context).remember(open.said, open.app, Chosen(person, open.people))
                open.triggerId?.let { id ->
                    TriggerRuntime.changePeople(context, id) { it.copy(people = (it.people + person).distinct(), openPeople = it.openPeople.filterNot { n -> n.equals(open.said, true) }) }
                }
                return store.choose(open.id, chatMessage) { it.copy(chosen = person, at = System.currentTimeMillis()) }?.also(::show)
            }
            is OpenPerson.Answer.Send -> {
                val taken = store.take(open.id)
                dismiss(open.id)
                if (taken != null) start(goal(taken, answer.person))
            }
            OpenPerson.Answer.Drop -> { store.take(open.id); dismiss(open.id) }
        }
        return null
    }

    /** Only what is still missing, so that the rest of the plan is not done a second time. */
    internal fun goal(open: OpenPerson, person: Person): String {
        val to = listOfNotNull(person.name, person.numbers.firstOrNull()?.takeIf { it != person.name }).joinToString(", ")
        return when {
            open.isCall -> S.taskEngine.personLateGoalCall(to = to)
            open.text.isBlank() -> S.taskEngine.personLateGoalPlan(goal = open.goal, said = open.said, to = to)
            '.' !in open.app -> S.taskEngine.personLateGoalSms(to = to, text = open.text)
            else -> S.taskEngine.personLateGoal(to = to, app = AppLabels.label(context, open.app), text = open.text)
        }
    }

    /** Apps have a package name with dots. Calls and text messages go through the phone itself. */
    private val OpenPerson.isCall get() = '.' !in app && text.isBlank()

    private fun title(open: OpenPerson) = open.chosen.let { p ->
        when {
            p != null -> if (open.isCall) S.taskEngine.personCallNow(name = p.name) else S.taskEngine.personSendNow(name = p.name)
            open.isCall -> S.taskEngine.personLateCall(name = open.said)
            else -> S.taskEngine.personLateTitle(name = open.said)
        }
    }

    private fun lines(open: OpenPerson) = open.people.mapIndexed { i, p -> "${i + 1}. ${AndroidPeople.line(p)}" }.joinToString("\n")

    private fun inChat(open: OpenPerson): String {
        val message = open.text.takeIf { it.isNotBlank() }?.let { S.taskEngine.personText(text = it) }
        return if (open.chosen != null) listOfNotNull(title(open), message, S.taskEngine.personLateYesNo).joinToString("\n\n")
        else listOfNotNull(title(open) + ". " + S.taskEngine.personLateWhich, message, lines(open), S.taskEngine.personLateNumber).joinToString("\n\n")
    }

    private fun show(open: OpenPerson) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) return
        TaskService.ensureChannels(context)
        val message = open.text.takeIf { it.isNotBlank() }?.let { S.taskEngine.personText(text = it) }
        val body = if (open.chosen != null) message.orEmpty() else listOfNotNull(S.taskEngine.personLateWhich, lines(open), message).joinToString("\n")
        val b = Notification.Builder(context, TaskService.CHANNEL_RESULT).setSmallIcon(DesignR.drawable.ic_notification)
            .setContentTitle(title(open)).setContentText(body.lineSequence().first()).setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(PendingIntent.getActivity(context, open.id.hashCode(), TaskService.openAppIntent(context, open.threadId),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setDeleteIntent(tap(open, "hide", null)).setOnlyAlertOnce(true)
            .privateWhenLocked(context, TaskService.CHANNEL_RESULT, S.taskEngine.lockedNotice)
        b.alertQuietly()
        when {
            open.chosen != null -> {
                b.addAction(button(if (open.isCall) S.taskEngine.personCall else S.taskEngine.personSend, open, "yes"))
                b.addAction(button(S.taskEngine.personNo, open, "no"))
            }
            open.people.size <= MOST_BUTTONS -> open.people.forEachIndexed { i, p -> b.addAction(button(name(p, open.people), open, "${i + 1}")) }
            else -> {
                open.people.take(MOST_BUTTONS - 1).forEachIndexed { i, p -> b.addAction(button(name(p, open.people), open, "${i + 1}")) }
                val input = RemoteInput.Builder(KEY_REPLY).setLabel(S.taskEngine.personLateHint).build()
                b.addAction(Notification.Action.Builder(null, S.taskEngine.personLateOther, tap(open, "typed", null, PendingIntent.FLAG_MUTABLE)).addRemoteInput(input)
                    .setAllowGeneratedReplies(false).unlocked().build())
            }
        }
        runCatching { notifications.notify(tag(open.id), NOTIFICATION, b.build()) }.onFailure { EzerLog.w(TAG, "could not show an open question", it) }
    }

    /** Two people with the same name differ only in the number, so then the end of it is on the button. */
    private fun name(p: Person, all: List<Person>) =
        if (all.count { it.name == p.name } < 2) p.name else p.name + p.numbers.firstOrNull()?.let { " …" + it.filter(Char::isDigit).takeLast(4) }.orEmpty()

    private fun button(title: String, open: OpenPerson, reply: String) = Notification.Action.Builder(null, title, tap(open, reply, reply)).unlocked().build()

    /** Whoever only holds the phone cannot send something in the user's name. */
    private fun Notification.Action.Builder.unlocked() = apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true) }

    /** The stage is part of the address: a button of the first question can never answer the second. */
    private fun tap(open: OpenPerson, what: String, reply: String?, mutable: Int = PendingIntent.FLAG_IMMUTABLE): PendingIntent =
        PendingIntent.getBroadcast(context, 0, Intent(context, LatePeopleReceiver::class.java).setAction(if (what == "hide") HIDE else ANSWER)
            .setData(Uri.Builder().scheme("ezer-person").authority(if (open.chosen == null) "who" else "send").appendPath(open.id).appendPath(what).build())
            .putExtra(ID, open.id).putExtra(CHOSEN, open.chosen != null).putExtra(REPLY, reply), mutable or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun dismiss(id: String) = context.getSystemService(NotificationManager::class.java).cancel(tag(id), NOTIFICATION)

    fun received(intent: Intent) {
        val id = intent.getStringExtra(ID) ?: return
        if (intent.action == HIDE) return hide(id)
        if ((store.get(id)?.chosen != null) != intent.getBooleanExtra(CHOSEN, false)) return
        val typed = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
        answered(id, typed ?: intent.getStringExtra(REPLY).orEmpty())
    }

    companion object {
        private const val TAG = "LatePeople"
        private const val MOST_BUTTONS = 3
        private const val NOTIFICATION = 90_140
        private const val KEY_REPLY = "person_reply"
        private const val ID = "person_open"
        private const val CHOSEN = "person_chosen"
        private const val REPLY = "person_answer"
        private const val ANSWER = "com.shlok.ezer.task.PERSON_ANSWER"
        private const val HIDE = "com.shlok.ezer.task.PERSON_HIDE"
        private fun tag(id: String) = "person:$id"
    }
}

class LatePeopleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { LatePeople(context.applicationContext).received(intent) }.onFailure { EzerLog.e("LatePeople", "could not take the answer", it) }
    }
}

/** For the chat apps: true when [text] answered a question an earlier plan left open. */
fun openPersonReply(context: Context, peer: ChannelPeer, messageId: String, text: String): String? = LatePeople(context).answeredInChat(peer, messageId, text)

fun showOpenPeople(context: Context) = LatePeople(context).showAll()
