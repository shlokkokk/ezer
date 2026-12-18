package com.shlok.ezer.capsule

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.capsule.ui.CapsuleEntriesScreen
import com.shlok.ezer.settings.FeatureFlags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CapsuleEntriesScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createComposeRule()

    private val flags = FeatureFlags.get(InstrumentationRegistry.getInstrumentation().targetContext)
    private lateinit var slotsBefore: List<LaunchSlot>
    private var holdBefore = true

    private val mine = listOf(LaunchEntry.Type, LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Favorites).map { LaunchSlot(it) }

    @Before fun remember() {
        slotsBefore = flags.capsuleSlots()
        holdBefore = flags.capsuleHoldToTalk()
        flags.setCapsuleSlots(mine)
        flags.setCapsuleHoldToTalk(true)
    }

    @After fun restore() {
        flags.setCapsuleSlots(slotsBefore)
        flags.setCapsuleHoldToTalk(holdBefore)
    }

    private fun show() {
        compose.setContent { CapsuleEntriesScreen(onBack = {}) }
        compose.waitForIdle()
    }

    private fun rowText(index: Int): String =
        compose.onNodeWithTag("capsule-entry-$index").fetchSemanticsNode().config[SemanticsProperties.Text].first().text

    @Test fun showsFixedFourInSavedOrder() {
        show()
        assertEquals(listOf("Type", "Ask about this screen", "Speak", "Saved tasks"), (0..3).map(::rowText))
    }

    @Test fun deletedSavedTaskSaysWhatTheArcShowsInstead() {
        flags.setCapsuleSlots(listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "gone-for-test"), LaunchSlot(LaunchEntry.Favorites)))
        show()
        assertEquals("Deleted saved task", rowText(2))
        compose.onNodeWithText("The capsule shortcuts show “Ask about this screen” here for now. Tap to pick another.").assertExists()
    }

    @Test fun swappingASlotSavesIt() {
        show()
        compose.onNodeWithTag("capsule-entry-0").performClick()
        compose.onNodeWithText("New chat").assertExists()
        assertTrue(compose.onAllNodesWithText("Ask about this screen").fetchSemanticsNodes().size == 1)
        compose.onNodeWithText("New chat").performClick()
        compose.waitUntil(5_000) { flags.capsuleSlots()[0] == LaunchSlot(LaunchEntry.NewChat) }
        assertEquals(LaunchSlot(LaunchEntry.NewChat), flags.capsuleSlots()[0])
        assertEquals(mine.drop(1), flags.capsuleSlots().drop(1))
    }

    @Test fun moveDownActionReorders() {
        show()
        val hasActions = SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
        val first = compose.onNode(hasActions and hasAnyDescendant(hasText("Type"))).fetchSemanticsNode()
        val actions = first.config[SemanticsActions.CustomActions]
        assertEquals(listOf("Down"), actions.map { it.label })
        compose.runOnUiThread { actions.single().action() }
        compose.waitUntil(5_000) { flags.capsuleSlots()[0] == LaunchSlot(LaunchEntry.AskScreen) }
        assertEquals(listOf(mine[1], mine[0], mine[2], mine[3]), flags.capsuleSlots())
        compose.waitForIdle()
        val last = compose.onNode(hasActions and hasAnyDescendant(hasText("Saved tasks"))).fetchSemanticsNode()
        assertEquals(listOf("Move up"), last.config[SemanticsActions.CustomActions].map { it.label })
    }

    @Test fun holdToTalkSwitchSaves() {
        show()
        compose.onNodeWithTag("capsule-hold-to-talk").performClick()
        compose.waitUntil(5_000) { !flags.capsuleHoldToTalk() }
        assertFalse(flags.capsuleHoldToTalk())
    }
}
