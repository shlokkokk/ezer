package com.shlok.ezer.core.engine.frontdesk.oldtests

import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.frontdesk.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskBackgroundTest {
    private val asked = mutableListOf<String>()
    private val background = deskBackground({ emptyList() }) { q -> asked += q; "- User does not eat spicy food" }

    @Test fun theOpeningCarriesMemoryForTheLatestUserWords() = runBlocking {
        val prior = listOf(
            Turn("Book Japanese food for me", "OK", DeskTurn.STATUS),
            Turn("Book a Sichuan restaurant tomorrow", "OK", DeskTurn.STATUS),
            Turn("", "Booked", DeskTurn.REPORT_STATUS),
        )
        val opening = background.opening(prior)!!
        assertEquals(listOf("Book a Sichuan restaurant tomorrow"), asked)
        assertTrue(opening, opening.contains(DeskBackground.MEMORY_HEADING))
        assertTrue(opening.contains("- User does not eat spicy food"))
    }

    @Test fun miniAppsComeAfterMemoryUnderTheirOwnHeading() = runBlocking {
        val said = mutableListOf<String>()
        val withApps = deskBackground({ emptyList() }, { "- User does not eat spicy food" }) { q -> said += q; "Ledger · for logging expenses" }
        val text = withApps.render("Lunch cost 32")!!
        assertEquals(listOf("Lunch cost 32"), said)
        val heading = text.indexOf(DeskBackground.miniAppsHeading())
        assertTrue(text, heading > text.indexOf(DeskBackground.MEMORY_HEADING))
        assertTrue(text, text.endsWith("${DeskBackground.miniAppsHeading()}\nLedger · for logging expenses"))
    }

    @Test fun miniAppsSectionSaysOnlyTheUserSwitchesDataSourcesOnAndWhere() {
        val heading = DeskBackground.miniAppsHeading()
        assertTrue(heading, "only be switched on by the user" in heading && "menu → Data sources" in heading && "notification access" in heading)
    }

    @Test fun noMiniAppsNoSection() = runBlocking {
        val none = deskBackground({ emptyList() }, { null }) { null }
        assertNull(none.render("Hello"))
        assertNull(deskBackground({ emptyList() }) { null }.render("Hello"))
    }

    @Test fun aNewConversationOpensWithoutMemory() = runBlocking {
        assertNull(background.opening(emptyList()))
        assertTrue(asked.isEmpty())
    }
}
