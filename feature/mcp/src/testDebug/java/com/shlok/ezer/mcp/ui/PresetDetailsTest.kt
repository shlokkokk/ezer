package com.shlok.ezer.mcp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.shlok.ezer.core.engine.mcpclient.McpCatalogParser
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.gallery.checkForEveryone
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class PresetDetailsTest {
    @get:Rule val compose = createComposeRule()
    private val presets = McpCatalogParser.parse(RuntimeEnvironment.getApplication().assets.open("mcp/catalog.json").reader().readText()).presets

    /** Nobody connects to something without seeing what it is. */
    @Test fun everyEntryHasAnAddressOrAProgram() =
        assertTrue(presets.filter { if (it.transport == "stdio") it.command.isEmpty() else !it.endpoint.startsWith("https://") }.toString(), presets.isNotEmpty() &&
            presets.all { if (it.transport == "stdio") it.command.isNotEmpty() else it.endpoint.startsWith("https://") })

    @Test fun theDetailsAreReadableForEveryone() {
        val remote = presets.first { it.transport != "stdio" }
        val local = presets.first { it.transport == "stdio" }
        compose.checkForEveryone(mapOf<String, @Composable () -> Unit>("remote" to { Page { PresetDetails(remote, "Sign in with your account") } }, "local" to { Page { PresetDetails(local, "") } }),
            remote.endpoint, local.command.joinToString(" "), "Sign in with your account")
    }

    /** On the page the details stand above the button. */
    @Composable private fun Page(details: @Composable () -> Unit) = Column { details(); EzerButton("Connect", {}) }
}
