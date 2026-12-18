package com.shlok.ezer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EzerTextFieldLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun parentDataModifiersReachTheParentAndTagStaysOnTheEditableField() {
        var typed by mutableStateOf("")
        compose.setContent {
            EzerTheme(dark = false, reduceMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth().testTag("area")) {
                        EzerTextField("", {}, Modifier.width(120.dp).align(Alignment.BottomEnd).testTag("aligned"))
                    }
                    Row(Modifier.fillMaxWidth()) {
                        EzerTextField(typed, { typed = it }, Modifier.weight(1f).testTag("weighted"), label = { Text("label") })
                        Box(Modifier.size(48.dp).testTag("after"))
                    }
                }
            }
        }
        val area = compose.onNodeWithTag("area").getBoundsInRoot()
        val after = compose.onNodeWithTag("after").getBoundsInRoot()
        val weighted = compose.onNodeWithTag("weighted").getBoundsInRoot()
        val aligned = compose.onNodeWithTag("aligned").getBoundsInRoot()
        assertEquals(48f, (after.right - after.left).value, 1f)
        assertTrue("$weighted / $after", weighted.right <= after.left)
        assertTrue("area $area", area.bottom - area.top > 200.dp)
        assertTrue("weighted $weighted", weighted.bottom - weighted.top < 120.dp)
        assertEquals(area.right.value, aligned.right.value, 1f)
        assertTrue("aligned $aligned / area $area", area.bottom - aligned.bottom < 8.dp)
        compose.onNodeWithTag("weighted").performTextInput("hi")
        compose.runOnIdle { assertEquals("hi", typed) }
    }
}
