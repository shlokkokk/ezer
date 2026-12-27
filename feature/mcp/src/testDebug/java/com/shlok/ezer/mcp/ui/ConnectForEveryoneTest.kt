package com.shlok.ezer.mcp.ui

import com.shlok.ezer.core.engine.remote.OAuthClientInfo
import com.shlok.ezer.core.engine.remote.RelayState
import com.shlok.ezer.core.engine.remote.RemoteTransport
import com.shlok.ezer.core.engine.remote.TokenClientInfo
import com.shlok.ezer.core.engine.remote.TokenClients
import com.shlok.ezer.core.engine.remote.TokenKind
import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.core.engine.remote.TailscaleNode
import com.shlok.ezer.mcp.McpServerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.shlok.ezer.ui.gallery.checkForEveryone
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every page of "Use from other AIs" with the largest text and right to left. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class ConnectForEveryoneTest {
    @get:Rule val compose = createComposeRule()

    private val off = ConnectAiUi(McpServerState.Off, usb = false, wifi = false, port = 8765, prompt = "PROMPT")
    private val ready = off.copy(tailscaleOn = true, tailscale = TailscaleNode.State.Ready("https://m.ts.net", "me@github"),
        publicBase = "https://m.ts.net", token = "example-ui-test-value", code = "482913",
        clients = listOf(OAuthClientInfo("c1", "Claude", "claude.ai", 1_700_000_000_000, null),
            OAuthClientInfo("c2", "Today", "api.today.ai", 1_700_000_000_000, null)), conversations = 8,
        tokenClients = listOf(
            TokenClientInfo("t1", "claude-code", RemoteTransport.Relay, 1_700_000_000_000, 1_800_000_000_000, TokenKind.Own, TokenClients.FROM_MESSAGE),
            TokenClientInfo("usb:ezer-cli", "ezer-cli", RemoteTransport.Usb, 1_700_000_000_000, 1_700_000_000_001, TokenKind.Usb)),
        conversationList = listOf(ConversationSummary("x1", "Open AutoTrader", 1_800_000_000_000, via = "claude-code"),
            ConversationSummary("x2", "Pinterest", 1_800_000_000_000, via = "Today")))

    @Test fun everyPage() = compose.checkForEveryone(ConnectPage.entries.associate { it.name to page(ready, it) }, *NAMES)

    @Test fun everyWayTheConnectionCanBe() = compose.checkForEveryone(
        mapOf(
            "off" to off,
            "sign in" to off.copy(tailscaleOn = true, tailscale = TailscaleNode.State.Login("https://login.example.com/a")),
            "waiting for approval" to off.copy(tailscaleOn = true, tailscale = TailscaleNode.State.Funnel("me@github", "https://login.example.com/f")),
            "starting" to off.copy(tailscaleOn = true, tailscale = TailscaleNode.State.Starting),
        ).mapValues { (_, ui) -> page(ui, ConnectPage.Home) },
        *NAMES,
    )

    private fun page(ui: ConnectAiUi, at: ConnectPage): @Composable () -> Unit = { ConnectAiPage(at, ui, ConnectActions(), onBack = {}) }

    private companion object {
        /** Names, addresses and texts to copy can have any length. */
        val NAMES = arrayOf("PROMPT", "https://m.ts.net/mcp", "Bearer exampl…alue")
    }
}
