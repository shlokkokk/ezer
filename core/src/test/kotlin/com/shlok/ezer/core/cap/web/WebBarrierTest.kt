package com.shlok.ezer.core.cap.web

import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.screen.ScreenDiagnosis
import com.shlok.ezer.core.engine.screen.ScreenFacts
import com.shlok.ezer.core.engine.screen.ScreenState
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.execute
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebBarrierTest {
    private fun facts(
        texts: List<String> = listOf("Product list", "Add to cart"),
        status: Int? = 200,
        frames: List<String> = emptyList(),
        host: String = "shop.example.com",
        password: Boolean = false,
    ) = WebFacts(
        ScreenFacts("shop.example.com", true, texts.size, false, emptyList(), texts, password),
        status, frames, host,
    )

    @Test fun status429WithTextIsRiskControl() {
        val c = WebBarrier.classify(facts(listOf("Too Many Requests", "Please try again later"), 429))
        assertEquals(ScreenState.NEEDS_HUMAN, c.state); assertTrue(c.needsHuman)
        assertEquals("access_blocked", c.takeoverReason)
        assertEquals("access_blocked", WebBarrier.classify(facts(listOf("Too many requests, please try again later"), 503)).takeoverReason)
        assertEquals("access_blocked", WebBarrier.classify(facts(listOf("Access blocked"), 403)).takeoverReason)
    }

    @Test fun status403AloneIsNotRiskControl() {
        val c = WebBarrier.classify(facts(listOf("Forbidden"), 403))
        assertEquals(ScreenState.NORMAL, c.state); assertFalse(c.needsHuman)
        assertEquals(ScreenState.NORMAL, WebBarrier.classify(facts(listOf("Account issue help guide"), 200)).state)
    }

    @Test fun captchaFrameHostIsCaptcha() {
        for (u in listOf("https://www.google.com/recaptcha/api2/anchor?k=x", "https://www.recaptcha.net/recaptcha/api2/bframe",
                "https://newassets.hcaptcha.com/captcha/v1/x", "https://challenges.cloudflare.com/cdn-cgi/challenge-platform/x",
                "https://static.geetest.com/x", "https://client-api.arkoselabs.com/fc/x")) {
            val c = WebBarrier.classify(facts(frames = listOf("https://ads.example.net/slot", u)))
            assertEquals(u, "captcha", c.takeoverReason); assertTrue(c.needsHuman)
        }
        assertEquals(ScreenState.NORMAL, WebBarrier.classify(facts(frames = listOf("https://www.google.com/maps/embed?pb=1"))).state)
        assertEquals(ScreenState.NORMAL, WebBarrier.classify(facts(frames = listOf("https://player.video.example.org/v/1"))).state)
        assertEquals(ScreenState.NORMAL, WebBarrier.classify(facts(frames = listOf("https://hcaptcha.com/x"), host = "www.hcaptcha.com")).state)
        assertEquals("captcha", WebBarrier.classify(facts(listOf("Please complete the security check"))).takeoverReason)
    }

    @Test fun unsupportedBrowserNeedsNoHuman() {
        for (t in listOf("Please open in your browser", "This browser is not supported", "Please download the app to continue", "Download the app to keep using it", "Your browser is not supported")) {
            val c = WebBarrier.classify(facts(listOf(t)))
            assertEquals(t, ScreenState.NORMAL, c.state); assertFalse(c.needsHuman)
            assertEquals(ScreenDiagnosis.UNSUPPORTED_BROWSER, c.takeoverReason)
            assertTrue(c.cause!!.contains("switch route"))
        }
        for (t in listOf("Open in browser", "Download the app for a bonus", "Please download the app")) assertEquals(t, null, WebBarrier.classify(facts(listOf(t))).takeoverReason)
    }

    @Test fun fallsBackToScreenDiagnosisForPasswordField() {
        val c = WebBarrier.classify(facts(listOf("Sign in", "Username"), password = true))
        assertEquals(ScreenState.NEEDS_HUMAN, c.state); assertEquals("login", c.takeoverReason)
    }

    @Test fun screenDiagnosisNeedsHumanWinsFirst() {
        val c = WebBarrier.classify(facts(listOf("Too many requests"), 429, password = true))
        assertEquals("login", c.takeoverReason)
        assertEquals("captcha", WebBarrier.classify(facts(listOf("Please complete the security check", "Please open in your browser"))).takeoverReason)
    }

    @Test fun normalPageNormal() {
        val c = WebBarrier.classify(facts())
        assertEquals(ScreenState.NORMAL, c.state); assertFalse(c.needsHuman); assertNull(c.takeoverReason)
        assertEquals("shop.example.com", c.currentApp)
    }

    @Test fun riskControlInterstitialNeedsHuman() {
        for (t in listOf(
            listOf("Security notice", "Unusual network activity detected, please try again later"),
            listOf("Access error", "Back to home"),
            listOf("You are doing that too often"),
            listOf("Security notice", "Please complete the verification below to continue"),
            listOf("Security check", "We need to verify this request"),
            listOf("Our systems have detected unusual traffic from your computer network"),
        )) {
            val c = WebBarrier.classify(facts(t))
            assertEquals("$t", ScreenState.NEEDS_HUMAN, c.state); assertTrue(c.needsHuman)
            assertTrue("$t", c.takeoverReason == "access_blocked" || c.takeoverReason == "captcha")
        }
        assertEquals("access_blocked", WebBarrier.classify(facts(listOf("Security notice", "Unusual access"))).takeoverReason)
        assertEquals(ScreenState.NORMAL, WebBarrier.classify(facts(listOf("Security notice", "Never transfer money to strangers"))).state)
        val article = listOf("What to do about unusual network activity") + List(60) { "Paragraph $it of the body, explaining common causes and fixes." }
        assertEquals(ScreenState.NORMAL, WebBarrier.classify(facts(article)).state)
    }

    @Test fun apiRiskReadsTopLevelMessage() {
        assertEquals("Unusual activity in your environment", WebBarrier.apiRisk("""{"code":37,"message":"Unusual activity in your environment","zpData":{}}"""))
        assertEquals("Too Many Requests", WebBarrier.apiRisk("""{"error":"Too Many Requests"}"""))
        assertEquals("Too many requests", WebBarrier.apiRisk("""{"ret":1,"msg":"Too many requests"}"""))
        assertNull(WebBarrier.apiRisk("""{"code":0,"message":"Success","data":{"list":[]}}"""))
        assertNull(WebBarrier.apiRisk("""{"code":0,"data":{"title":"Troubleshooting guide for unusual access"}}"""))
        assertNull(WebBarrier.apiRisk("<html>Access error</html>"))
        assertNull(WebBarrier.apiRisk("[1,2]"))
        assertNull(WebBarrier.apiRisk(null))
    }

    @Test fun checkScreenHintsSwitchingRoute() = runTest {
        val web = com.shlok.ezer.core.engine.web.FakeWebPort().apply {
            check = com.shlok.ezer.core.engine.web.WebBarrier.classify(
                facts(listOf("Please open in your browser")).run { com.shlok.ezer.core.engine.web.WebFacts(base, httpStatus, frameUrls, host) },
            )
        }
        val t = toolDispatcher(FakeScreen(), web = web)
        t.execute(Part.ToolCall("c1", "web_navigate", """{"url":"https://shop.example.com/"}"""))
        val r = t.execute(Part.ToolCall("c2", "web_diagnose", "{}")).content
        assertEquals("unsupported_browser", r["takeoverReason"]!!.jsonPrimitive.content)
        assertEquals("false", r["needsHuman"]!!.jsonPrimitive.content)
        assertEquals("This site refuses this embedded browser. Switch route once: open the app if it is installed, otherwise end_not_done.", r["hint"]!!.jsonPrimitive.content)
    }
}
