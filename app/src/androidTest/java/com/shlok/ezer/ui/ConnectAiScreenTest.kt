package com.shlok.ezer.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.core.engine.remote.OAuthClientInfo
import com.shlok.ezer.core.engine.remote.RelayState
import com.shlok.ezer.core.engine.remote.RemoteTransport
import com.shlok.ezer.core.engine.remote.TokenClientInfo
import com.shlok.ezer.core.engine.remote.TokenClients
import com.shlok.ezer.core.engine.remote.TokenKind
import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.core.engine.remote.TailscaleNode
import com.shlok.ezer.mcp.McpServerState
import com.shlok.ezer.mcp.ui.ConnectActions
import com.shlok.ezer.mcp.ui.ConnectAiPage
import com.shlok.ezer.mcp.ui.ConnectAiUi
import com.shlok.ezer.mcp.ui.ConnectPage
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConnectAiScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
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
    private val ui = mutableStateOf(off)
    private val page = mutableStateOf(ConnectPage.Home)
    private val went = mutableListOf<ConnectPage>()
    private val copied = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val usb = mutableListOf<Boolean>()
    private val wifi = mutableListOf<Boolean>()
    private val removed = mutableListOf<String>()
    private var started = 0
    private var home = 0
    private var fixPort = 0
    private var config = 0
    private var newCode = 0
    private val issued = mutableListOf<String>()
    private val openedAis = mutableListOf<String>()
    private var docs = 0
    private var loggedOut = 0

    private fun show(initial: ConnectAiUi, at: ConnectPage = ConnectPage.Home) {
        ui.value = initial; page.value = at
        val actions = ConnectActions(go = { went += it }, home = { home++ }, copy = { copied += it }, openUrl = { opened += it },
            startTailscale = { started++ }, logoutTailscale = { loggedOut++ }, usb = { usb += it }, wifi = { wifi += it },
            fixPort = { fixPort++ }, copyConfig = { config++ }, issue = { issued += it }, newCode = { newCode++ },
            openAi = { openedAis += it }, removeAi = { removed += it }, openDocs = { docs++ })
        compose.setContent { EzerTheme { ConnectAiPage(page.value, ui.value, actions, onBack = {}) } }
    }

    private fun tag(t: String) = compose.onNodeWithTag(t).performScrollTo()

    @Test fun firstVisitHasOnlySignIn() {
        show(off)
        compose.onNodeWithText("Use from other AIs").assertIsDisplayed()
        compose.onNodeWithText("Connect the AI you already use").assertIsDisplayed()
        tag("ts-start").performClick()
        assertEquals(1, started)
        compose.onNodeWithTag("mcp-usb").assertDoesNotExist()
        compose.onNodeWithText("Access token").assertDoesNotExist()
        compose.onNodeWithTag("connect-add").assertDoesNotExist()
        compose.onNodeWithTag("connect-ais").assertDoesNotExist()
        tag("connect-other").performClick()
        assertEquals(listOf(ConnectPage.Other), went)
    }

    @Test fun readyHomeListsEveryAiWithHowItConnected() {
        show(ready)
        compose.onNodeWithText("Remote connection").assertIsDisplayed()
        compose.onNodeWithText("Ready").assertIsDisplayed()
        compose.onNodeWithText("https://m.ts.net/mcp").assertDoesNotExist()
        tag("connect-remote").performClick()
        tag("connect-add").performClick()
        compose.onNodeWithText("8").assertIsDisplayed()
        tag("external-conversations-open").performClick()
        assertEquals(listOf(ConnectPage.Remote, ConnectPage.Add, ConnectPage.Conversations), went)
        tag("connect-ai-0"); compose.onNodeWithText("Claude Code").assertIsDisplayed()
        compose.onAllNodes(hasText("Remote")).assertCountEquals(3)
        tag("connect-ai-3"); compose.onNodeWithText("Command line").assertIsDisplayed()
        compose.onNodeWithText("USB").assertIsDisplayed()
        tag("connect-ai-0").performClick()
        assertEquals(listOf("token:t1"), openedAis)
        compose.onNodeWithText("Access token").assertDoesNotExist()
        compose.onNodeWithText("Revoke all").assertDoesNotExist()
    }

    @Test fun oneAiPageShowsItsConversationsAndRemovesIt() {
        show(ready.copy(selected = "token:t1"), ConnectPage.Ai)
        compose.onNodeWithText("Remotely").assertIsDisplayed()
        compose.onNodeWithText("Setup instructions").assertIsDisplayed()
        compose.onNodeWithText("Open AutoTrader").assertIsDisplayed()
        compose.onNodeWithText("Pinterest").assertDoesNotExist()
        tag("connect-ai-remove").performClick()
        compose.onNodeWithTag("confirm-yes").performClick()
        assertEquals(listOf("token:t1"), removed)
        compose.runOnIdle { ui.value = ready.copy(selected = "oauth:c2") }
        compose.onNodeWithText("Pinterest").assertIsDisplayed()
        tag("connect-ai-remove").performClick()
        compose.onNodeWithTag("confirm-yes").performClick()
        compose.runOnIdle { ui.value = ready.copy(selected = "token:usb:ezer-cli") }
        compose.onNodeWithTag("connect-ai-remove").assertDoesNotExist()
        compose.onNodeWithText("It’s connected over a USB cable; unplug it to disconnect.").performScrollTo().assertIsDisplayed()
        assertEquals(listOf("token:t1", "oauth:c2"), removed)
    }

    @Test fun signInStepsOpenTheirPagesInTheBrowser() {
        show(off.copy(tailscaleOn = true, tailscale = TailscaleNode.State.Starting))
        compose.onNodeWithText("Connecting to Tailscale…").assertIsDisplayed()
        compose.runOnIdle { ui.value = ui.value.copy(tailscale = TailscaleNode.State.Login("https://login.tailscale.com/a/x")) }
        tag("ts-login").performClick()
        compose.runOnIdle { ui.value = ui.value.copy(tailscale = TailscaleNode.State.Funnel("https://login.tailscale.com/f/x", "me@github")) }
        compose.onNodeWithText("Signed in as me@github", substring = true).assertIsDisplayed()
        tag("ts-funnel").performClick()
        assertEquals(listOf("https://login.tailscale.com/a/x", "https://login.tailscale.com/f/x"), opened)
        compose.runOnIdle { ui.value = ui.value.copy(tailscale = TailscaleNode.State.Failed("x")) }
        compose.onNodeWithText("Connection error, retrying").assertIsDisplayed()
    }

    @Test fun onlyNearbyLeadsBackToRemote() {
        show(off.copy(usb = true, server = McpServerState.Listening(8765)))
        compose.onNodeWithText("Only reachable nearby").assertIsDisplayed()
        tag("connect-open-remote").performClick()
        assertEquals(1, started)
        compose.runOnIdle { ui.value = ui.value.copy(server = McpServerState.Failed("port busy")) }
        compose.onNodeWithText("port busy", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Change port").performClick()
        assertEquals(1, fixPort)
    }

    @Test fun gatewayModeLeadsToTheGatewayPage() {
        show(off.copy(tailscaleMode = false))
        tag("connect-setup-gateway").performClick()
        compose.runOnIdle { ui.value = ui.value.copy(relayPaired = true, relayEnabled = true, relayState = RelayState.Unauthorized) }
        compose.onNodeWithText("Pairing expired or revoked. Pair the gateway again").assertIsDisplayed()
        compose.runOnIdle { ui.value = ui.value.copy(relayState = RelayState.Online, publicBase = "https://relay.example") }
        compose.onNodeWithText("Ready").assertIsDisplayed()
        tag("connect-remote").performClick()
        assertEquals(listOf(ConnectPage.Gateway, ConnectPage.Gateway), went)
    }

    
    @Test fun addShowsAllThreeWaysOnOnePage() {
        show(ready, ConnectPage.Add)
        compose.onNodeWithText("claude.ai", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Enter the address and token").assertIsDisplayed()
        compose.onNodeWithText("Just the URL, then a code on its sign-in page").assertExists()
        compose.onNodeWithText("Send it a message to connect itself").assertExists()
        compose.onAllNodesWithText("or").assertCountEquals(2)
        assertTrue(compose.onNodeWithTag("connect-way-config").fetchSemanticsNode().boundsInRoot.top <
            compose.onNodeWithTag("connect-way-url").fetchSemanticsNode().boundsInRoot.top)
        assertTrue(compose.onNodeWithTag("connect-way-url").fetchSemanticsNode().boundsInRoot.top <
            compose.onNodeWithTag("connect-way-text").fetchSemanticsNode().boundsInRoot.top)
        tag("connect-server-url-action").performClick()
        tag("connect-header-name-action").performClick()
        tag("connect-header-value-action").performClick()
        tag("connect-copy-config-action").performClick()
        tag("connect-web-address-action").performClick()
        compose.onNodeWithText("482 913").performScrollTo().assertIsDisplayed()
        tag("relay-web-code-action").performClick()
        tag("computer-copy-ai-action").performClick()
        assertEquals(listOf("https://m.ts.net/mcp", "Authorization", "Bearer example-ui-test-value",
            "https://m.ts.net/mcp", "PROMPT"), copied)
        assertEquals(1, newCode); assertEquals(1, config)
        assertEquals(listOf(TokenClients.FROM_HEADER, TokenClients.FROM_MESSAGE), issued)
        compose.runOnIdle { ui.value = off.copy(token = "t") }
        compose.onAllNodesWithTag("connect-web-address").assertCountEquals(0)
        compose.onAllNodes(hasText("Turn on") and hasClickAction()).assertCountEquals(2)
        compose.onAllNodes(hasText("Turn on") and hasClickAction()).onLast().performScrollTo().performClick()
        assertEquals(1, home)
    }

    @Test fun otherWaysHoldTheSwitchesGatewayAndCommandLine() {
        show(off.copy(wifi = true, server = McpServerState.Listening(8765), addresses = listOf("192.168.1.23")), ConnectPage.Other)
        tag("mcp-usb").performClick(); tag("mcp-enabled").performClick()
        assertEquals(listOf(true), usb); assertEquals(listOf(false), wifi)
        compose.onNodeWithText("http://192.168.1.23:8765").performScrollTo().assertIsDisplayed()
        tag("computer-address-action").performClick()
        assertEquals(listOf("http://192.168.1.23:8765"), copied)
        tag("connect-gateway").performClick(); tag("connect-cli").performClick()
        assertEquals(listOf(ConnectPage.Gateway, ConnectPage.Cli), went)
    }

    @Test fun commandLinePageGivesTheTokenAndDocs() {
        show(ready, ConnectPage.Cli)
        tag("connect-cli-token").performClick()
        tag("computer-manual").performClick()
        assertEquals(listOf("example-ui-test-value"), copied)
        assertEquals(listOf(TokenClients.FROM_CLI), issued)
        assertEquals(1, docs)
    }

    @Test fun remotePageShowsTheAddressAndSignsOutAfterConfirming() {
        show(ready, ConnectPage.Remote)
        compose.onNodeWithText("https://m.ts.net/mcp").assertIsDisplayed()
        tag("ts-logout").performClick()
        compose.onAllNodes(hasText("Sign out of Tailscale") and hasClickAction()).onLast().performClick()
        assertEquals(1, loggedOut)
        assertTrue(copied.isEmpty())
    }
}
