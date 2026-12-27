package com.shlok.ezer.memory.ui

import com.shlok.ezer.EnglishUi
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.core.engine.memory.MemoryItem
import com.shlok.ezer.core.engine.memory.MemoryKind
import com.shlok.ezer.core.engine.memory.MemoryPersistence
import com.shlok.ezer.core.engine.memory.MemorySource
import com.shlok.ezer.core.engine.memory.MemoryStatus
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.memory.PersonalSkillFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.shlok.ezer.settings.ui.models.use

@RunWith(AndroidJUnit4::class)
class MemoryScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createComposeRule()

    private val store = MemoryStore(object : MemoryPersistence {
        override fun load() = emptyList<MemoryItem>()
        override fun save(items: List<MemoryItem>) {}
    }, System::currentTimeMillis, { java.util.UUID.randomUUID().toString() })

    private fun vm(skills: PersonalSkillFiles? = null): MemoryViewModel {
        return MemoryViewModel(store, skills, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
    }

    
    private fun show() {
        val vm = vm()
        compose.setContent {
            MemoryScreen(vm, onBack = {})
        }
    }

    
    private fun showSkills(skills: PersonalSkillFiles? = null, onTeach: (() -> Unit)? = null) {
        val vm = vm(skills)
        compose.setContent {
            SkillsScreen(vm, onBack = {}, onTeach = onTeach)
        }
    }

    @Test fun addEditDeleteRoundTrip() {
        show()
        compose.onNodeWithText("Write one yourself").performClick()
        compose.onNodeWithTag("memory-content").performTextInput("The user lives in Midtown")
        compose.onNodeWithTag("memory-save").performClick()
        compose.onNodeWithText("The user lives in Midtown").performClick()
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("The user lives in Midtown East")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        assertEquals("The user lives in Midtown East", store.items.value.single().content)
        compose.onNodeWithText("The user lives in Midtown East").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()
        assertTrue(store.items.value.isEmpty())
    }

    
    @Test fun invalidSaveKeepsDialogOpenWithText() {
        show()
        compose.onNodeWithText("Write one yourself").performClick()
        compose.onNodeWithTag("memory-content").performTextInput("chars".repeat(205))
        compose.onNodeWithTag("memory-length").assertTextContains("205 / 200", substring = true)
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-problem").assertExists()
        compose.onNodeWithTag("memory-content").assertTextContains("chars".repeat(205))
        assertTrue(store.items.value.isEmpty())
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("The user lives in Midtown")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-content").assertDoesNotExist()
        assertEquals("The user lives in Midtown", store.items.value.single().content)
    }

    
    @Test fun blankSaveKeepsDialogOpenAndOwnTextSavesAsWritten() {
        store.add(MemoryKind.fact, "The user lives in Midtown", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow()
        show()
        compose.onNodeWithText("The user lives in Midtown").performClick()
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("   ")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-problem").assertTextContains("A memory must be 1 to 200 characters")
        compose.onNodeWithTag("memory-content").assertTextContains("   ")
        assertEquals("The user lives in Midtown", store.items.value.single().content)
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("My payment password is 123456")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-content").assertDoesNotExist()
        assertEquals("My payment password is 123456", store.items.value.single().content)
    }

    
    @Test fun procedureListedOnMemoryPageWithoutApproval() {
        store.add(MemoryKind.procedure, "Compare prices before ordering takeout", emptyList(), MemorySource("user_said", "From now on compare prices before ordering takeout", atMs = 1)).getOrThrow()
        show()
        compose.onNodeWithText("How-tos").performScrollTo().assertExists()
        compose.onNodeWithText("Compare prices before ordering takeout").assertExists()
        compose.onAllNodesWithText("OK").assertCountEquals(0)
    }

    
    @Test fun skillsPageOnlyListsSkillsAndImport() {
        store.add(MemoryKind.procedure, "Compare prices before ordering takeout", emptyList(), MemorySource("user_said", "From now on compare prices before ordering takeout", atMs = 1)).getOrThrow()
        showSkills()
        compose.onNodeWithText("My skills").assertExists()
        compose.onNodeWithTag("skills-import").assertExists()
        listOf("Compare prices before ordering takeout", "How-tos", "App knowledge", "Saved routes", "Skill market", "toggle").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
    }

    
    @Test fun skillsPageOffersTeach() {
        var taught = 0
        showSkills(onTeach = { taught++ })
        compose.onNodeWithTag("skills-teach").performScrollTo().performClick()
        compose.onNodeWithTag("skills-import").assertExists()
        org.junit.Assert.assertEquals(1, taught)
    }

    
    @Test fun memoryPageHasOnlyMemoriesAndAdd() {
        show()
        listOf("Use memory", "Remember what I say", "Let Ezer summarize what to remember", "Remember finished tasks", "Clear memory", "Finished tasks", "Learned from notifications", "Site sign-ins").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
        compose.onNodeWithText("Write one yourself").performClick()
        compose.onNodeWithTag("memory-content").assertExists()
        compose.onNodeWithTag("memory-keywords").assertDoesNotExist()
    }
}
