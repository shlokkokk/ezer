package com.shlok.ezer.task.ui

import com.shlok.ezer.EnglishUi
import com.shlok.ezer.DeviceTaskState
import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EzerApp
import com.shlok.ezer.cap.phone.a11y.DeviceSupport
import com.shlok.ezer.cap.phone.a11y.DeviceSupport.SETTINGS
import com.shlok.ezer.cap.phone.a11y.DeviceSupport.pollUntil
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.task.ScriptedModel
import com.shlok.ezer.task.TaskService
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.shlok.ezer.task.testTasks
import com.shlok.ezer.task.TaskEnvironment
import com.shlok.ezer.ui.MainActivity

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class RunTimelineDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val model = ScriptedModel()
    private val vm get() = (context.applicationContext as EzerApp).chat

    @Before
    fun setUp() {
        DeviceSupport.shell()
        DeviceSupport.service()
        testTasks.modelFactory = { _, _ -> model }
        testTasks.lightModelFactory = { _, _ -> null }
        testTasks.visionModelFactory = { _, _ -> null }
        compose.runOnUiThread { vm.newConversation() }
    }

    @After
    fun tearDown() {
        TaskService.cancel(context)
        pollUntil(10_000) { DeviceTaskState.state.value.takeIf { it is TaskState.Succeeded || it is TaskState.Failed || it == TaskState.Cancelled || it == TaskState.Idle } }
        testTasks.modelFactory = TaskEnvironment.defaultModelFactory
        testTasks.lightModelFactory = TaskEnvironment.defaultLightModelFactory
        testTasks.visionModelFactory = TaskEnvironment.defaultVisionModelFactory
    }

    @Test
    fun opensFromTaskCard() {
        compose.runOnUiThread { assertTrue(vm.send("What is on the Settings home page", Prerequisites.Check(emptyList()))) }
        model.awaitCall()
        model.feed("phone_launch_app", """{"package":"$SETTINGS"}""", say = "Open system Settings first")
        model.awaitCall()
        model.feed("phone_observe", say = "Look at the Settings home page")
        model.awaitCall()
        model.answer("Scripted demo: Settings home has Network, Battery and more.")
        assertNotNull(pollUntil(15_000) { DeviceTaskState.state.value as? TaskState.Succeeded })
        assertNotNull(pollUntil(15_000) { DeviceTaskState.busy.value.takeIf { !it } })

        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("See how it went").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("See how it went").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Step 1").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("3 steps").assertExists()
        for (n in 1..3) compose.onNodeWithText("Step $n").assertExists()
        compose.onNodeWithText("Step 4").assertDoesNotExist()
        compose.onNodeWithText("Done").assertExists()

        val shots = hasContentDescription("Screen at step", substring = true)
        compose.onAllNodes(shots).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        compose.onNodeWithText("Step 2").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(shots).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Step 2").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(shots).fetchSemanticsNodes().isEmpty() }
    }
}
