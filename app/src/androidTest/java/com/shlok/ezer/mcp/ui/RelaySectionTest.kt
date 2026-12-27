package com.shlok.ezer.mcp.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.core.engine.remote.RelayState
import com.shlok.ezer.settings.RelayConfig
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RelaySectionTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
    @get:Rule val compose = createComposeRule()
    private val config = mutableStateOf(RelayConfig())
    private val state = mutableStateOf(RelayState.Off)
    private val failure = mutableStateOf<RelayFailure?>(null)
    private val changes = mutableListOf<Boolean>()
    private var paired: Pair<String, String>? = null
    private var unpaired = 0
    private var copied = 0

    private fun page() {
        compose.setContent { EzerTheme {
            PageScaffold("Remote", {}) {
                RelayControls(config.value, state.value, false, failure.value,
                    { url, code -> paired = url to code }, changes::add, { unpaired++ }, { copied++ }, { copied++ })
            }
        } }
    }

    @Test fun pairingRequiresHttpsAndClearsCodeWithoutEnablingAccess() {
        page()
        compose.onNodeWithTag("relay-pair").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("relay-code").performTextInput("example-pairing-code")
        compose.onNodeWithTag("relay-pair").assertIsNotEnabled()
        compose.onNodeWithTag("relay-gateway").performTextInput("https://relay.example")
        compose.onNodeWithTag("relay-pair").performScrollTo().performClick()
        assertEquals("https://relay.example" to "example-pairing-code", paired)
        assertTrue(changes.isEmpty())
        compose.onNodeWithTag("relay-code").assertTextEquals("")
    }

    @Test fun pairedSettingsKeepTokensHiddenAndRequireExplicitEnableAndUnpair() {
        config.value = RelayConfig(gateway = "https://relay.example/")
        page()
        compose.onNodeWithText("Paired. Remote access is off").assertIsDisplayed()
        compose.onNodeWithTag("relay-code").assertDoesNotExist()
        compose.onNodeWithTag("relay-enabled").performClick()
        assertEquals(listOf(true), changes)
        compose.onNodeWithTag("relay-device-access").assertDoesNotExist()
        compose.onNodeWithText("Copy MCP address").performScrollTo().performClick()
        assertEquals(1, copied)
        compose.onNodeWithText("Unpair gateway").performScrollTo().performClick()
        assertEquals(0, unpaired)
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, unpaired)
    }

    @Test fun onlineAndRevokedStateAreShownAsObserved() {
        config.value = RelayConfig(true, "https://relay.example/")
        state.value = RelayState.Online
        page()
        compose.onNodeWithText("Gateway connected. Waiting for CLI / MCP requests").assertIsDisplayed()
        compose.runOnIdle { state.value = RelayState.Unauthorized }
        compose.onNodeWithText("Pairing expired or revoked. Pair the gateway again").assertIsDisplayed()
        compose.runOnIdle { state.value = RelayState.Incompatible }
        compose.onNodeWithText("Update Ezer and the gateway to matching versions").assertIsDisplayed()
    }

    @Test fun rejectedPairingCodeAndOtherFailuresAreToldApart() {
        page()
        compose.runOnIdle { failure.value = RelayFailure.PairingRejected }
        compose.onNodeWithText("The gateway rejected this pairing code. It may be wrong, expired or already used. Create a new code on the gateway and try again.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Couldn’t finish. Check the gateway address, internet connection and pairing code. If unpairing failed, access is off; retry or revoke the phone on the gateway.").assertDoesNotExist()
        compose.runOnIdle { failure.value = RelayFailure.Generic }
        compose.onNodeWithText("Couldn’t finish. Check the gateway address, internet connection and pairing code. If unpairing failed, access is off; retry or revoke the phone on the gateway.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("The gateway rejected this pairing code. It may be wrong, expired or already used. Create a new code on the gateway and try again.").assertDoesNotExist()
    }

    
    @Test fun rateLimitedPairingAsksToWaitInstead() {
        page()
        compose.runOnIdle { failure.value = RelayFailure.PairingRateLimited }
        compose.onNodeWithText("The gateway is getting too many pairing requests and refused this one. Wait a minute, then try again.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("The gateway rejected this pairing code. It may be wrong, expired or already used. Create a new code on the gateway and try again.").assertDoesNotExist()
        compose.onNodeWithText("Couldn’t finish. Check the gateway address, internet connection and pairing code. If unpairing failed, access is off; retry or revoke the phone on the gateway.").assertDoesNotExist()
    }

    
    @Test fun gatewayPageAsksToSignOutOfTailscaleBeforeSwitching() {
        val on = mutableStateOf(true)
        var switched = 0
        compose.setContent { EzerTheme { PageScaffold("Self-hosted gateway", {}) { UseGateway(on.value) { switched++ } } } }
        compose.onNodeWithTag("remote-use-gateway").assertIsNotEnabled()
        compose.onNodeWithText("Sign out of Tailscale", substring = true).assertIsDisplayed()
        compose.runOnIdle { on.value = false }
        compose.onNodeWithTag("remote-use-gateway").performClick()
        assertEquals(1, switched)
    }
}
