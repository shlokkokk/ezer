package com.shlok.ezer.ui

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Nav3SpikeTest {
    @get:Rule
    val rule = createComposeRule()

    @Serializable
    private sealed interface SpikeKey : NavKey {
        @Serializable data object Master : SpikeKey
        @Serializable data class Detail(val id: String) : SpikeKey
    }

    private class TwoPaneSpikeScene<T : Any>(
        override val key: Any,
        override val previousEntries: List<NavEntry<T>>,
        val left: NavEntry<T>,
        val right: NavEntry<T>,
    ) : Scene<T> {
        override val entries: List<NavEntry<T>> = listOf(left, right)
        override val content: @Composable () -> Unit = {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) { left.Content() }
                Box(Modifier.weight(1f)) { right.Content() }
            }
        }
    }

    private class TwoPaneSpikeStrategy<T : Any>(private val twoPane: Boolean) : SceneStrategy<T> {
        override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
            if (!twoPane || entries.size < 2) return null
            val right = entries.last()
            val left = entries[entries.lastIndex - 1]
            return TwoPaneSpikeScene(
                key = left.contentKey to right.contentKey,
                previousEntries = entries.dropLast(1),
                left = left,
                right = right,
            )
        }
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test
    fun nav3SupportsOwnBackStackSharedElementsAndTwoPanes() {
        lateinit var pushDetail: (String) -> Unit
        lateinit var popBack: () -> Unit
        var stackSize = 0

        rule.setContent {
            val backStack = rememberNavBackStack(SpikeKey.Master)
            pushDetail = { id -> backStack.add(SpikeKey.Detail(id)) }
            popBack = { backStack.removeLastOrNull() }
            stackSize = backStack.size

            SharedTransitionLayout {
                NavDisplay(
                    backStack = backStack,
                    onBack = { backStack.removeLastOrNull() },
                    sceneStrategies = listOf(TwoPaneSpikeStrategy(twoPane = true)),
                    sharedTransitionScope = this,
                    entryProvider = entryProvider {
                        entry<SpikeKey.Master> {
                            val scope = LocalNavAnimatedContentScope.current
                            Text(
                                text = "Master",
                                modifier = Modifier.sharedElement(
                                    sharedContentState = rememberSharedContentState("title"),
                                    animatedVisibilityScope = scope,
                                ),
                            )
                        }
                        entry<SpikeKey.Detail> { key ->
                            val scope = LocalNavAnimatedContentScope.current
                            Text(
                                text = "Detail:${key.id}",
                                modifier = Modifier.sharedElement(
                                    sharedContentState = rememberSharedContentState("title"),
                                    animatedVisibilityScope = scope,
                                ),
                            )
                        }
                    },
                )
            }
        }

        rule.onNodeWithText("Master").assertIsDisplayed()
        rule.runOnIdle { pushDetail("42") }
        rule.onNodeWithText("Master").assertIsDisplayed()
        rule.onNodeWithText("Detail:42").assertIsDisplayed()
        assertEquals(2, stackSize)

        rule.runOnIdle { popBack() }
        rule.onNodeWithText("Master").assertIsDisplayed()
        assertEquals(1, stackSize)
    }
}
