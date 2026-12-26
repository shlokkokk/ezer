package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.screen.uistate.ScreenCheck
import com.shlok.ezer.core.screen.uistate.ScreenDiagnosis
import com.shlok.ezer.core.screen.uistate.ScreenFacts
import com.shlok.ezer.core.screen.uistate.ScreenState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** [base]: what every screen is checked for. [frameUrls]: the pages inside this page. */
data class WebFacts(val base: ScreenFacts, val httpStatus: Int?, val frameUrls: List<String>, val host: String?)

/** Pages that stand between the user and the site: a captcha, a block, a refusal of this browser. Only the user gets past the first two. */
object WebBarrier {
    fun classify(f: WebFacts): ScreenCheck {
        val base = ScreenDiagnosis.classify(f.base)
        if (base.needsHuman) return base
        val texts = f.base.texts
        val all = texts.joinToString("\n").lowercase()
        fun human(reason: String, cause: String) = ScreenCheck(ScreenState.NEEDS_HUMAN, base.currentApp, true, reason, cause)
        if (f.httpStatus in BLOCK_STATUS) BLOCK_WORDS.firstOrNull { it in all }?.let { return human("access_blocked", "HTTP ${f.httpStatus} with text: $it") }
        f.frameUrls.firstOrNull { isCaptcha(it, f.host) }?.let { return human("captcha", "verification frame from ${WebUrlPolicy.host(it)}") }
        interstitial(texts)?.let { return human("access_blocked", "risk-control page: \"$it\"") }
        val compact = letters(all)
        val refusal = UNSUPPORTED.firstOrNull { it in compact } ?: return base
        return base.copy(
            state = ScreenState.NORMAL, takeoverReason = ScreenDiagnosis.UNSUPPORTED_BROWSER,
            cause = "the site refuses this embedded browser (\"$refusal\"): switch route to the app if it is installed, or end_not_done",
        )
    }

    /** A page that says little more than that something is wrong. A long text about the same words is an article. */
    private fun interstitial(texts: List<String>): String? {
        val lines = texts.map { letters(it.lowercase()) }
        if (texts.size > SHORT_TEXTS || lines.sumOf { it.length } > SHORT_CHARS) return null
        val all = lines.joinToString("")
        BLOCKED.firstOrNull { it in all }?.let { return it }
        val title = TITLES.firstOrNull { it in all } ?: return null
        return CUES.firstOrNull { it in all.replace(title, "") }?.let { "$title … $it" }
    }

    private fun isCaptcha(url: String, page: String?): Boolean {
        val host = WebUrlPolicy.host(url) ?: return false
        fun under(name: String) = host == name || host.endsWith(".$name")
        // The own site of such a service is an ordinary page.
        if (host == page?.removePrefix("www.")) return false
        val path = url.substringAfter("://").substringAfter('/', "")
        return CAPTCHA_HOSTS.any(::under) || "captcha" in host || GOOGLE.any { under(it) && path.startsWith("recaptcha") }
    }

    /** The refusal in an answer the page got from its server, if that is what it says. */
    fun apiRisk(body: String?): String? {
        val text = body?.trimStart()?.takeIf { it.startsWith("{") } ?: return null
        val o = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
        return o.entries.filter { it.key.lowercase() in MESSAGE_KEYS }.mapNotNull { (it.value as? JsonPrimitive)?.takeIf { v -> v.isString }?.content }
            .firstOrNull { m -> letters(m.lowercase()).let { low -> low.length <= MESSAGE_CHARS && (BLOCKED + API_WORDS).any { it in low } } }?.takeWhole(MESSAGE_CHARS)
    }

    private fun letters(text: String) = text.filter(Char::isLetterOrDigit)

    private const val SHORT_TEXTS = 40
    private const val SHORT_CHARS = 800
    private const val MESSAGE_CHARS = 200
    private val BLOCK_STATUS = setOf(403, 429, 503)
    private val BLOCK_WORDS = listOf("access restricted", "unusual", "blocked", "too many requests", "rate limit")
    private val CAPTCHA_HOSTS = listOf("recaptcha.net", "hcaptcha.com", "challenges.cloudflare.com", "geetest.com", "arkoselabs.com", "funcaptcha.com")
    private val GOOGLE = listOf("google.com", "gstatic.com")

    /** Said by nobody but a site that turns somebody away. */
    private val BLOCKED = listOf(
        "abnormalaccess", "unusualbehavior", "securityrisk", "yourrequestlooksautomated", "pleasetryagainlater", "unusualtraffic", "unusualactivity", "suspiciousactivity",
        "automatedqueries", "automatedrequests", "checkingyourbrowser", "accesstemporarilyrestricted", "accesserror", "doingthattoooften", "requestwasblocked",
        "requesthasbeenblocked",
    )

    /** These also head ordinary pages, so one of [CUES] has to follow. */
    private val TITLES = listOf("securitycheck", "securitynotice", "securityverification", "securitywarning", "justamoment", "attentionrequired")
    private val CUES = listOf("verify", "verification", "unusual", "suspicious", "robot", "automated", "risk", "frequent")
    private val API_WORDS = listOf(
        "accountatrisk", "requestabnormal", "accessrestricted", "abnormal", "riskcontrol", "toomanyrequests", "ratelimit",
    )
    private val MESSAGE_KEYS = setOf("message", "msg", "errmsg", "errormsg", "error_msg", "errormessage", "error", "tip", "tips", "toast", "reason")
    private val UNSUPPORTED = listOf("openinyourbrowser", "downloadtheapptocontinue", "downloadtheapptokeep", "useourapp", "browserisnotsupported", "browsernotsupported")
}
