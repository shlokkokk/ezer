package com.shlok.ezer.core.person

import org.junit.Assert.assertEquals
import org.junit.Test

class PersonSearchTest {
    private val people = listOf(
        Person("Pari Shah", listOf("+91 90000 11111"), "1"), Person("Pari", listOf("+91 98765 43210", "022 1234567"), "2"),
        Person("Pari -", listOf("+91 91234 56789"), "3"), Person("Ved Thakkar", listOf("+91 95555 55555"), "4"), Person("Émile", listOf("+33 6 12 34 56 78"), "5"),
    )
    private fun found(typed: String) = PersonSearch.closest(typed, people).map { "${it.name} ${it.numbers.single()}" }

    @Test fun theExactNameComesFirstAndEachNumberHasItsOwnLine() = assertEquals(
        listOf("Pari +91 98765 43210", "Pari 022 1234567", "Pari - +91 91234 56789", "Pari Shah +91 90000 11111"), found("pari"))

    @Test fun aPartOfTheNameOrANearMissIsEnough() {
        assertEquals(listOf("Ved Thakkar +91 95555 55555"), found("thak"))
        assertEquals(listOf("Ved Thakkar +91 95555 55555"), found("ved t"))
        assertEquals(listOf("Ved Thakkar +91 95555 55555"), found("vad"))
        assertEquals(emptyList<String>(), found("zoe"))
        assertEquals(emptyList<String>(), found("  "))
    }

    @Test fun aNumberFindsItsOwner() {
        assertEquals(listOf("Pari +91 98765 43210"), found("98765"))
        assertEquals(listOf("Pari +91 98765 43210"), found("09876543210"))
        assertEquals(Person("+91 97777 77777", listOf("+91 97777 77777")), PersonSearch.number(" +91 97777 77777 "))
        assertEquals(null, PersonSearch.number("12345"))
        assertEquals(null, PersonSearch.number("Pari 98765432"))
    }
}
