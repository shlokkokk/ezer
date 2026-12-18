package com.shlok.ezer

import org.junit.Assert.assertEquals
import org.junit.Test

class EzerRestartTest {
    
    @Test fun closeClosesEveryTaskEvenIfOneFails() {
        val closed = mutableListOf<String>()
        closeAllTasks(listOf("main", "miniapp:app-5922", "miniapp:app-129e")) { task ->
            if (task == "miniapp:app-5922") error("gone already")
            closed += task
        }
        assertEquals(listOf("main", "miniapp:app-129e"), closed)
    }
}
