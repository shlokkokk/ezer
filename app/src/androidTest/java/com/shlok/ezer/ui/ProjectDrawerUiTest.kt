package com.shlok.ezer.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.DeleteImpact
import com.shlok.ezer.chat.ProjectDeleteImpact
import com.shlok.ezer.chat.ProjectStore
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.RecommendedTaskStore
import com.shlok.ezer.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import com.shlok.ezer.chat.ui.ChatScreen
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.chat.ui.ChatWithDrawer
import com.shlok.ezer.chat.ui.TaskActions
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

@RunWith(AndroidJUnit4::class)
class ProjectDrawerUiTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = ConversationStore(File(context.cacheDir, "project-drawer-chat-" + UUID.randomUUID()))
    private val projects = ProjectStore(File(context.cacheDir, "project-drawer-proj-" + UUID.randomUUID()))
    private val recommendations = RecommendedTaskStore(File(context.cacheDir, "recommendations-" + UUID.randomUUID())).also {
        it.ensureLoaded { emptyList() }
    }
    private val removedProjects = mutableListOf<String>()

    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) {}
        override fun cancelIn(conversationId: String) {}
        override fun resumeIn(conversationId: String) {}
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) {}
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    private fun vm(
        projectImpact: ProjectDeleteImpact = ProjectDeleteImpact(conversations = 0, runningTasks = 0, schedules = 0),
    ) = ChatViewModel(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        MutableStateFlow(TaskState.Idle),
        MutableStateFlow(Takeover.Stage.None),
        actions,
        store,
        deletionImpact = { DeleteImpact(runningTask = false, schedules = 0) },
        removeConversation = { store.delete(it) },
        branchTitle = { "$it · Branch" },
        sandboxReady = MutableStateFlow(false),
        io = Dispatchers.Main.immediate,
        projectStore = projects,
        projectDeletionImpact = { projectImpact },
        removeProject = { id ->
            removedProjects += id
            store.list(includeArchived = true).filter { it.projectId == id }.forEach { store.delete(it.id) }
            projects.delete(id)
        },
    )

    private fun show(vm: ChatViewModel, drawerOpen: Boolean) {
        compose.setContent {
            ChatWithDrawer(
                vm, Prerequisites.Check(emptyList()), reduceMotion = true,
                conversations = { store.list(includeArchived = true) }, conversationChanges = store.changes, conversationTitle = store::title,
                onSettings = {}, reopen = drawerOpen,
            ) { open ->
                ChatScreen(
                    vm, Prerequisites.Check(emptyList()), MutableStateFlow(null), MutableStateFlow(false),
                    reduceMotion = true, onOpenDrawer = open, openSettings = {}, recommendations = recommendations,
                )
            }
        }
        compose.waitForIdle()
    }

    @Before @After fun resetDrawerNav() {
        context.getSharedPreferences("drawer_nav", android.content.Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun createProjectShowsPillAndSupportsQuickNewChatFromHeader() {
        val vm = vm()
        show(vm, drawerOpen = true)

        compose.onNodeWithTag("drawer-projects-new").assertDoesNotExist()
        if (compose.onAllNodesWithTag("drawer-new-project").fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithTag("drawer-all-features").performClick()
        }
        compose.onNodeWithTag("drawer-new-project").performClick()
        compose.onNodeWithText("Chats in a project share files", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("project-name-field").performTextReplacement("Ezer R&D")
        compose.onNodeWithTag("confirm-create-project").performClick()
        compose.waitForIdle()

        val created = projects.projects.value.single()
        assertEquals("Ezer R&D", created.name)
        assertEquals(created.id, vm.ui.value.projectId)
        compose.onNode(hasText("Ezer R&D") and hasAnyAncestor(hasTestTag("chat-project-pill"))).assertIsDisplayed()

        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(hasTestTag("project-header") and hasText("Ezer R&D")).assertExists()
        compose.onNodeWithTag("drawer-new-project").assertDoesNotExist()
        compose.onNodeWithTag("drawer-projects-new").assertExists()
        compose.onNode(hasTestTag("project-new-chat") and hasAnyAncestor(hasTestTag("drawer"))).performClick()
        compose.waitForIdle()

        assertEquals(created.id, vm.ui.value.projectId)
        compose.onNode(hasText("Ezer R&D") and hasAnyAncestor(hasTestTag("chat-project-pill"))).assertIsDisplayed()
    }

    @Test fun collapseRenameAndDeleteProjectRemoveMembersOnly() {
        val existing = projects.create("Client").getOrThrow()
        store.append("c1", Turn("Architecture discussion", "OK", "succeeded"))
        store.setTitle("c1", "Architecture discussion")
        store.setProject("c1", existing.id)
        store.append("c2", Turn("Member chat", "OK", "succeeded"))
        store.setTitle("c2", "Member chat")
        store.setProject("c2", existing.id)
        store.append("c3", Turn("Standalone chat", "OK", "succeeded"))
        store.setTitle("c3", "Standalone chat")

        val vm = vm(projectImpact = ProjectDeleteImpact(conversations = 2, runningTasks = 1, schedules = 2))
        show(vm, drawerOpen = true)

        fun bounds(node: androidx.compose.ui.test.SemanticsMatcher) = compose.onAllNodes(node, useUnmergedTree = true)[0].getUnclippedBoundsInRoot()
        val drawer = bounds(hasTestTag("drawer"))
        fun fromLeft(node: androidx.compose.ui.test.SemanticsMatcher) = (bounds(node).left - drawer.left).value
        val navText = S.design.recommendationsTitle
        val second = fromLeft(hasTestTag("project-name"))
        assertEquals(60f, second, 0.5f)
        assertEquals(second, fromLeft(hasText(navText) and hasAnyAncestor(hasTestTag("drawer-saved-tasks"))), 0.5f)
        assertEquals(second, fromLeft(hasText("Member chat") and hasAnyAncestor(hasTestTag("conversation-row"))), 0.5f)
        assertEquals(24f, fromLeft(hasText("Standalone chat") and hasAnyAncestor(hasTestTag("conversation-row"))), 0.5f)
        compose.onAllNodes(hasTestTag("conversation-time"), useUnmergedTree = true).fetchSemanticsNodes().forEach {
            assertEquals(24f, (drawer.right - androidx.compose.ui.unit.Dp(it.boundsInRoot.right / context.resources.displayMetrics.density)).value, 0.5f)
        }

        compose.onNode(hasTestTag("conversation-row") and hasText("Member chat")).assertExists()
        compose.onNode(hasTestTag("project-header") and hasText("Client")).performClick()
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("Member chat").fetchSemanticsNodes().size)
        compose.onNode(hasTestTag("project-header") and hasText("Client")).performClick()
        compose.waitForIdle()
        compose.onNode(hasTestTag("conversation-row") and hasText("Member chat")).assertExists()

        compose.onNode(hasTestTag("project-header") and hasText("Client")).performTouchInput { longClick() }
        compose.onNodeWithTag("project-menu-rename").performClick()
        compose.onNodeWithTag("project-name-field").performTextReplacement("On-device core")
        compose.onNodeWithTag("confirm-rename-project").performClick()
        compose.waitForIdle()
        compose.onNode(hasTestTag("project-header") and hasText("On-device core")).assertExists()

        compose.onNode(hasTestTag("project-header") and hasText("On-device core")).performTouchInput { longClick() }
        compose.onNodeWithTag("project-menu-delete").performClick()
        compose.onNodeWithTag("delete-project-body").assertExists()
        val body = compose.onNodeWithTag("delete-project-body").fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        assertTrue(body, "On-device core" in body && "Stop" in body && "2" in body)

        compose.onNodeWithTag("confirm-delete-project").performClick()
        compose.waitUntil(5_000) { existing.id in removedProjects }
        compose.waitForIdle()

        assertEquals(0, compose.onAllNodesWithText("On-device core").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Architecture discussion").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Member chat").fetchSemanticsNodes().size)
        compose.onNode(hasTestTag("conversation-row") and hasText("Standalone chat")).assertExists()
    }

    @Test fun archivedListShowsProjectNameForProjectChats() {
        val project = projects.create("Research project").getOrThrow()
        store.append("c-arch", Turn("Archived member", "OK", "succeeded"))
        store.setTitle("c-arch", "Archived member")
        store.setProject("c-arch", project.id)
        store.setArchived("c-arch", true)
        store.append("c-solo", Turn("Archived standalone", "OK", "succeeded"))
        store.setTitle("c-solo", "Archived standalone")
        store.setArchived("c-solo", true)

        val vm = vm()
        show(vm, drawerOpen = true)

        compose.onNodeWithTag("drawer-archive").performClick()
        compose.waitForIdle()

        compose.onNode(hasTestTag("conversation-row") and hasText("Archived member") and hasText("Research project")).assertExists()
        compose.onNode(hasTestTag("conversation-row") and hasText("Archived standalone")).assertExists()
    }
}
