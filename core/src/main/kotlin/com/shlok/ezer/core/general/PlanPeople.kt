package com.shlok.ezer.core.general

import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.tool.ToolContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

/** Whom a plan writes to, settled while the user is still there: at the time it runs there may be nobody to ask. */
internal data class PlanPeople(val people: List<Person>, val open: List<String>, val allowed: Boolean = false) {
    fun list(to: JsonObjectBuilder) {
        if (people.isNotEmpty()) to.put("to", JsonArray(people.map { p -> JsonPrimitive(listOf(p.name).plus(p.numbers.take(1)).distinct().joinToString(", ")) }))
        if (open.isNotEmpty()) to.put("notChosen", JsonArray(open.map(::JsonPrimitive)))
    }

    fun report(to: JsonObjectBuilder) {
        list(to)
        if (open.isNotEmpty()) to.put("people_note", Feedback["plan.people_open"])
    }

    companion object {
        /** Null when the call says nothing about people. */
        suspend fun settle(said: List<String>?, ctx: ToolContext): PlanPeople? {
            val guard = ctx.persons ?: return null
            if (said == null) return null
            val names = said.map(String::trim).filter(String::isNotEmpty).distinctBy(String::lowercase)
            val found = names.associateWith { guard.settle(it) }
            val people = found.values.filterNotNull().distinct()
            val ask = ctx.ask
            val allowed = people.isNotEmpty() && ask?.asksFirst == true && guard.mayAlwaysSend(people)
            return PlanPeople(people, found.filterValues { it == null }.keys.toList(), allowed)
        }
    }
}

/** Tells the model whom the plan is for, so that it opens the right chat at once. */
fun peopleNote(people: List<Person>): String? = people.takeIf { it.isNotEmpty() }?.let { all ->
    Feedback.format("plan.people", "people" to all.joinToString("; ") { p -> listOf(p.name).plus(p.numbers.take(1)).distinct().joinToString(", ") })
}
