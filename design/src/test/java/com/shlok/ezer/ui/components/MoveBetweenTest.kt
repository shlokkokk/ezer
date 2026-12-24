package com.shlok.ezer.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoveBetweenTest {
    private val abcd = listOf("a", "b", "c", "d")

    @Test fun everyMoveIsFoundAgain() {
        for (from in abcd.indices) for (to in abcd.indices) {
            val after = abcd.toMutableList().apply { add(to, removeAt(from)) }
            val found = moveBetween(abcd, after)
            if (from == to) assertNull(found)
            else assertEquals(after, abcd.toMutableList().apply { add(found!!.second, removeAt(found.first)) })
        }
    }

    @Test fun aListThatChangedMeanwhileMovesNothing() {
        assertNull(moveBetween(abcd, listOf("a", "c", "b")))
        assertNull(moveBetween(abcd, listOf("d", "c", "b", "a")))
    }
}
