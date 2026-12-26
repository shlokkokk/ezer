package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.AskWords
import com.shlok.ezer.core.action.Refusals
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.person.Given
import com.shlok.ezer.core.person.Outside
import com.shlok.ezer.core.person.OutsideGuard
import com.shlok.ezer.core.person.PeoplePort
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.person.PersonGuard
import com.shlok.ezer.core.person.PersonVerdict
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.tool.AskPort
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonObject

/** What the user said in this task. [now]: the present words, [before]: earlier ones of the same chat. */
internal class SaidWords(val now: () -> List<String>, val before: () -> List<String> = { emptyList() })

/**
 * The checks of the person and of the place, for one task of the owner. Without [said] nobody knows what the user named, so every place
 * would look strange, and only the person is checked.
 */
internal class OwnerRecipients(
    port: PeoplePort,
    said: SaidWords?,
    private val plan: List<Person> = emptyList(),
    /** The user let this plan send to its people without a question. */
    private val sendsAllowed: Boolean = false,
    remembered: () -> List<String> = { emptyList() },
    secret: (String) -> Boolean = { false },
    ask: () -> AskPort?,
) : RecipientCheck {
    /** How many questions were answered. After one the user may have taken minutes, and the screen has to be looked at again. */
    private var answers = 0
    private val asking: () -> AskPort? = { ask()?.let(::Counting) }

    private inner class Counting(private val port: AskPort) : AskPort by port {
        override suspend fun awaitAnswer(prompt: String, options: List<String>?): String? = port.awaitAnswer(prompt, options).also { answers++ }
    }

    val persons = PersonGuard(port, { said?.now?.invoke().orEmpty() }, { said?.before?.invoke().orEmpty() }, plan, asking)
    private val outside = said?.let {
        var contacts: List<Person>? = null
        OutsideGuard(Given({ it.now() + it.before() + plan.map(Person::name) }, { contacts ?: (port.contacts() + plan).also { all -> contacts = all } }, remembered, secret), port, asking)
    }

    override suspend fun person(step: Sending): Recipient {
        val to = step.to
        val verdict = when {
            to != null -> persons.check(to.to, to.app, to.text, step.canAsk)
            step.hit?.action == IrrevAction.send && step.screen != null -> persons.check(step.screen, text(step, step.screen), step.canAsk)
            else -> return Recipient.Fine
        }
        return when {
            verdict !is PersonVerdict.Go -> Recipient.Refused(Refusals.PERSON, Refusals.person(verdict))
            verdict.chose -> Recipient.Chosen
            verdict.planned && sendsAllowed -> Recipient.Agreed
            else -> Recipient.Fine
        }
    }

    override suspend fun place(step: Sending): Recipient = placed { guard ->
        when {
            step.tool.touch == null -> guard.tool(step.to?.to, step.args, step.to?.text.orEmpty(), step.canAsk)
            step.screen == null -> null
            else -> guard.screen(step.screen, text(step, step.screen), step.canAsk, message = step.hit?.action == IrrevAction.send)
        }
    }

    override suspend fun link(args: JsonObject, canAsk: Boolean): Recipient = placed { it.link(args, canAsk) }

    private suspend fun placed(check: suspend (OutsideGuard) -> Outside?): Recipient {
        val guard = outside ?: return Recipient.Fine
        val before = answers
        val found = check(guard)
        return if (found != null) Recipient.Refused(Refusals.OUTSIDE, Refusals.outside(found)) else if (answers > before) Recipient.Chosen else Recipient.Fine
    }

    private fun text(step: Sending, screen: ScreenSnapshot) = AskWords.written(screen, step.typing)

    override fun noted(tool: EngineTool, wrote: JsonObject, result: ToolExecution, screen: ScreenSnapshot?) {
        val screens = listOfNotNull(screen)
        persons.after(screens, wrote)
        // Each step inside a composite one was noted by itself.
        if (!tool.composite) outside?.after(tool.risk != Risk.Read || tool.leaves(wrote).stays, wrote, result.content, screens, tool.verb == Verb.PhoneDataRead)
    }

    /** What the user's own screen shows, which the model was allowed to look at. */
    fun saw(line: String) { outside?.read(line) }
}
