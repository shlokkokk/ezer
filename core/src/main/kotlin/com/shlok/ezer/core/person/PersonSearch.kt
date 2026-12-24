package com.shlok.ezer.core.person

/** The contacts that come closest to what is being typed, for the field that says whom a plan writes to. */
object PersonSearch {
    /** One entry for each number, the best first. [typed] is a name, a part of one, or a number. */
    fun closest(typed: String, people: List<Person>, most: Int = 5): List<Person> {
        val words = RightPerson.words(typed)
        if (words.isEmpty()) return emptyList()
        val digits = RightPerson.digits(typed).takeIf { d -> d.length >= 3 && typed.none(Char::isLetter) }
        return people.flatMap { p -> p.numbers.map { p.copy(numbers = listOf(it)) } }
            .mapNotNull { p -> rank(words, digits, typed, p)?.let { it to p } }
            .sortedWith(compareBy({ it.first }, { it.second.name.length }, { it.second.name.lowercase() })).map { it.second }.take(most)
    }

    private fun rank(words: List<String>, digits: String?, typed: String, p: Person): Int? {
        if (digits != null) {
            val own = RightPerson.digits(p.numbers.first())
            return when { RightPerson.sameNumber(own, digits) -> 0; own.endsWith(digits) || own.startsWith(digits) -> 1; digits.trimStart('0') in own -> 2; else -> null }
        }
        val name = RightPerson.words(p.name)
        return when {
            name == words -> 0
            name.take(words.size - 1) == words.dropLast(1) && name.getOrNull(words.size - 1)?.startsWith(words.last()) == true -> 1
            words.all { w -> name.any { it.startsWith(w) } } -> 2
            words.last().length >= 2 && words.joinToString(" ") in name.joinToString(" ") -> 3
            RightPerson.nearly(typed, listOf(p)).isNotEmpty() -> 4
            else -> null
        }
    }

    /** The number itself, when nobody in the contacts has it. */
    fun number(typed: String): Person? = typed.trim().takeIf { t -> RightPerson.isNumber(t) && RightPerson.digits(t).length in 7..15 }?.let { Person(it, listOf(it)) }
}
