package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.tool.RECALL_KEEP
import com.shlok.ezer.core.tool.RECALL_MAX_IDS
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.engine.agent.model.ask
import com.shlok.ezer.core.engine.screen.session.screen
import com.shlok.ezer.core.engine.screen.user.UserScreen
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage
import com.shlok.ezer.core.engine.screen.user.UserScreenPrompt
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Concurrency
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Screens the task saw earlier. The model names them by the number they had, and only the last [RECALL_KEEP] are kept. */
internal object ViewPastScreens : AgentTool {
    override val verb get() = Verb.ViewPastScreens
    override val risk get() = Risk.Read
    override val withScreens get() = true
    override val concurrency get() = Concurrency.ParallelSafe
    override val def = ToolDef("view_past_screens", Prompts.tool("view_past_screens", "keep" to RECALL_KEEP), mapOf("ids" to buildJsonObject {
        put("type", "array")
        put("description", "1-$RECALL_MAX_IDS screenshotIds from earlier screen reads.")
        put("minItems", 1)
        put("maxItems", RECALL_MAX_IDS)
        putJsonObject("items") { put("type", "integer"); put("minimum", 1) }
    }), listOf("ids"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val asked = a.intList("ids", 1, RECALL_MAX_IDS)!!.distinct()
        val kept = ctx.shots.recalls.associateBy { it.id }
        val found = asked.mapNotNull(kept::get)
        val gone = asked - kept.keys
        val shown = found.filter { it.png != null }
        return ToolExecution(buildJsonObject {
            put("ok", gone.isEmpty())
            putJsonArray("screenshots") {
                for (r in found) addJsonObject {
                    put("id", r.id)
                    put("step", r.step)
                    put("app", r.app)
                    if (r.png != null) put("imageAttached", true) else put("elementsText", r.elementsText)
                }
            }
            if (gone.isEmpty()) return@buildJsonObject
            put("missing", JsonArray(gone.map(::JsonPrimitive)))
            put("error", "screenshot_not_found")
            put("message", Feedback.format("recall_not_found", "keep" to RECALL_KEEP))
            put("recoverable", true)
            put("counts_as_failure", false)
        }, images = shown.map { it.png!! }, imageIds = shown.map { it.id })
    }
}

/** The screen the user had in front of them when they wrote. What stands on it is not from the user. */
internal object ViewUserScreen : AgentTool {
    const val NAME = "view_user_screen"
    private const val LONGEST_ID = 64
    private const val LONGEST_QUESTION = 300

    override val verb get() = Verb.ViewUserScreen
    override val risk get() = Risk.Read
    override val concurrency get() = Concurrency.ParallelSafe
    override val def = ToolDef(NAME, Prompts.tool(NAME), mapOf(
        "id" to str("The screen's id, as given with the screen (Screen id) or in the earlier turns."),
        "question" to str("What you want to know about it, 1-$LONGEST_QUESTION characters. Needed when you cannot see images: the vision model answers it from the screenshot."),
    ), listOf("id"))

    /** Only in a chat in which a screen was given. */
    override fun available(ctx: ToolContext): Boolean {
        val run = ctx.config.runSpec?.takeIf { ctx.config.userScreens != null } ?: return false
        val said = sequenceOf(run.goal) + run.priorTurns.asSequence().flatMap { listOf(it.userText) + it.steers }
        return said.any(UserScreenMessage::has)
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val id = a.str("id", max = LONGEST_ID)!!.trim()
        val question = a.str("question", max = LONGEST_QUESTION)?.trim()
        val screens = ctx.config.userScreens!!
        val screen = orNull { screens.screen(id) } ?: return failed("screen_not_found", Feedback["user_screen_not_found"])
        val taken = UserScreenPrompt.time(screen.takenAt, ZoneId.systemDefault())
        if (screen.blocked) return answer { put("id", id); put("app", screen.app); put("time", taken); put("blocked", true); put("message", Feedback["user_screen.blocked_reply"]) }
        val png = orNull { screens.image(id) }
        val vision = ctx.config.vision
        val sees = png != null && ctx.config.visionEnabled
        val told = if (png == null || sees || question == null || vision == null) null else orNull { vision.ask(Prompts.role("user_screen"), question, listOf(png)) }
        val text = textOf(screen)
        val lacking = when {
            sees || told != null -> null
            png == null -> "user_screen_no_image"
            vision == null -> "user_screen_text_only"
            question == null -> "user_screen_ask"
            else -> "user_screen_vision_failed"
        }
        return answer {
            put("id", id)
            put("app", screen.app)
            screen.packageName?.let { put("package", it) }
            put("time", taken)
            put("text", Untrusted.wrap(text))
            if (sees) put("imageAttached", true)
            told?.let { put("seen", Untrusted.wrap(it)) }
            lacking?.let { put("note", Feedback[it]) }
        }.with(
            images = listOfNotNull(png.takeIf { sees }),
            observations = listOf(Observation(ObsKind.Read, listOfNotNull(text, told).joinToString("\n"), place = screen.packageName?.let(Place::app), trust = Trust.Untrusted)),
        )
    }

    /** Each line with the place it stands at. */
    fun textOf(screen: UserScreen): String = screen.lines.joinToString("\n") { "(${it.x},${it.y}) ${it.text}" }

    private inline fun <T> orNull(read: () -> T?): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
