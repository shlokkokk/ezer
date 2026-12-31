package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.screen.uistate.normalize
import com.shlok.ezer.core.run.record.PlaybackMark
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Where the finger went in a step, to draw it over the picture of the screen when a task is watched again. */
object TouchMarks {
    /** Null when nothing was touched, or when it is not known where. */
    fun of(verb: Verb, args: JsonObject, element: UiElement?, screen: ScreenSnapshot?): PlaybackMark? = when (verb) {
        Verb.Tap -> tap(args, element, screen)
        Verb.Swipe -> swipe(args)
        Verb.Scroll -> scroll(args)
        else -> null
    }?.takeIf { it.valid() }

    /** Without a place of its own the tap goes to the middle of the element. */
    private fun tap(args: JsonObject, element: UiElement?, screen: ScreenSnapshot?): PlaybackMark? {
        val x = args.place("x")
        val y = args.place("y")
        val middle = if (element == null || screen == null) null else normalize(element.centerX, screen.width) to normalize(element.centerY, screen.height)
        return PlaybackMark("tap", x ?: middle?.first ?: return null, y ?: middle?.second ?: return null, approximate = x == null || y == null)
    }

    private fun swipe(args: JsonObject): PlaybackMark? {
        val (x, y, toX, toY) = listOf("startX", "startY", "endX", "endY").map { args.place(it) ?: return null }
        return PlaybackMark("swipe", x, y, toX, toY)
    }

    /** The finger moves against the direction in which the page is read. Android decides the way itself, so this one is a guess. */
    private fun scroll(args: JsonObject): PlaybackMark? {
        val steps = (args["amount"] as? JsonPrimitive)?.intOrNull ?: USUAL_STEPS
        if (steps !in 1..MOST_STEPS) return null
        val way = minOf(steps * STEP, LONGEST)
        val (right, down) = when ((args["direction"] as? JsonPrimitive)?.contentOrNull) {
            "up" -> 0 to way
            "down" -> 0 to -way
            "left" -> way to 0
            "right" -> -way to 0
            else -> return null
        }
        val x = args.place("x") ?: MIDDLE
        val y = args.place("y") ?: MIDDLE
        fun from(at: Int, by: Int) = (at - by / 2).coerceIn(EDGE, MIDDLE * 2 - 1 - EDGE)
        return PlaybackMark("swipe", from(x, right), from(y, down), from(x, -right), from(y, -down), approximate = true)
    }

    private fun JsonObject.place(name: String): Int? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it in 0..999 }

    private const val MIDDLE = 500
    private const val EDGE = 50
    private const val STEP = 100
    private const val LONGEST = 650
    private const val USUAL_STEPS = 3
    private const val MOST_STEPS = 20
}
