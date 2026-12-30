package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.engine.tool.Destination
import com.shlok.ezer.core.engine.tool.EngineTool
import com.shlok.ezer.core.engine.tool.ToolBook
import com.shlok.ezer.core.engine.tool.ToolRunner
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.guard.GuardVerdict
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.serialization.json.JsonObject

/** The tools of the task, as the entry needs them. */
interface ToolDesk {
    /** A tool of this task under exactly this name. Never a guess. */
    fun find(name: String): EngineTool?

    /** Runs it. Only the entry calls this for anything that is not a plain read. */
    suspend fun run(call: Part.ToolCall, step: Int): ToolExecution
}

/** The usual desk: the tools of the book, run by the runner. */
class BookDesk(private val book: ToolBook, private val runner: ToolRunner) : ToolDesk {
    override fun find(name: String): EngineTool? = book.find(name)
    override suspend fun run(call: Part.ToolCall, step: Int): ToolExecution = runner.run(call, step)
}

/** What a step aims at: [args] with spots found by eye turned into places, and the reading of the screen they came from. */
class Aim(val args: JsonObject, val read: ScreenSnapshot?)

/** A target that was given in words. */
sealed interface Named {
    /** [args] have the exact element now. [note] goes into the answer when the words did not match exactly. */
    class Found(val args: JsonObject, val note: JsonObject? = null) : Named
    class Unclear(val answer: ToolExecution) : Named
}

/** The pause before a step. [stop]: the surface does not want it now, and says why. */
class Pause(val waitedMs: Long = 0, val stop: ToolExecution? = null)

/** A step that ran, with the arguments as the model gave them. */
class Made(val tool: EngineTool, val call: Part.ToolCall, val args: JsonObject, val step: Int, val source: String, val result: ToolExecution, val happened: Happened)

/** The screens of the task. Off-screen tools never reach these, except for [access], which knows them itself. */
interface ScreenDesk {
    /**
     * Waits until the user does not work the screen by hand. Throws [com.shlok.ezer.core.engine.run.ManualControl.Interrupted] when they did since
     * the last look, unless [tool] is such a look or needs no screen.
     */
    suspend fun handsOff(tool: EngineTool)

    /** Why [args] cannot be meant for this tool, such as a reading of another screen. */
    fun wrongScreen(tool: EngineTool, args: JsonObject): ToolExecution?

    /** Throws [com.shlok.ezer.core.device.access.AppAccessDenied] when the app in front, or the named one, is off limits. */
    suspend fun access(tool: EngineTool, args: JsonObject, after: Boolean)

    /** Null when the call names its target by itself. */
    suspend fun named(tool: EngineTool, args: JsonObject): Named?

    fun aim(tool: EngineTool, args: JsonObject): Aim

    /** The screen right now, null when it cannot be read. */
    suspend fun now(): ScreenSnapshot?

    /** Lines read by eye, for a page that gives no text of its own. */
    fun seenByEye(): List<String> = emptyList()

    suspend fun pauseBefore(tool: EngineTool, outward: Boolean): Pause = Pause()

    /** Notes what the step did, for a route or the pace on this screen. Gives the screen afterwards when it is known without another look. */
    suspend fun after(step: Made): ScreenSnapshot? = null

    /** Around a step that sends something. [done] is false when it did not go out for certain. */
    fun sending(site: String) {}
    fun sent(site: String, done: Boolean) {}
}

/** A step that sends something to somebody, as it is about to be made. */
class Sending(
    val tool: EngineTool, val args: JsonObject, val hit: Irreversible?, val to: Destination?, val screen: ScreenSnapshot?, val card: ConfirmationRequest?,
    val run: RunProvenance, val canAsk: Boolean, val typing: String? = null,
)

sealed interface Recipient {
    /** Nothing speaks against it. */
    data object Fine : Recipient

    /** The user was asked and chose. The question showed the whole text, so this is also the yes to sending exactly this. */
    data object Chosen : Recipient

    /** The owner said yes to this person beforehand, as in a plan. They have not seen this step, so the place is still looked at. */
    data object Agreed : Recipient

    /** [code] is `person_unclear` or `outside_target`. */
    class Refused(val code: String, val content: JsonObject) : Recipient
}

/** Whether a message goes to the right person, and to a place the user knows of. Both may ask the user by themselves. */
interface RecipientCheck {
    suspend fun person(step: Sending): Recipient

    /** Only asked when no card has shown where it goes. */
    suspend fun place(step: Sending): Recipient

    /** What a step wrote is noted before what it read, because the screen afterwards shows both. */
    fun noted(tool: EngineTool, wrote: JsonObject, result: ToolExecution, screen: ScreenSnapshot?) {}

    /** A link in [args] that carries something away by itself. Asked for every step, also for one that only opens a page. */
    suspend fun link(args: JsonObject, canAsk: Boolean): Recipient = Recipient.Fine
}

/** Watches for a task that goes round in circles. */
interface StepWatch {
    /** Set when the task has to end. */
    val stop: GuardVerdict?

    /** Answer in place of the step when its budget is used up. */
    fun usedUp(tool: EngineTool): JsonObject? = null
    fun trimmed(tool: EngineTool, call: Part.ToolCall, args: JsonObject): Part.ToolCall = call
    fun before(tool: EngineTool, args: JsonObject): List<GuardVerdict> = emptyList()
    fun after(tool: EngineTool, args: JsonObject, result: ToolExecution, polled: Boolean): List<GuardVerdict>
}
