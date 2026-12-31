package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.run.record.Redactor
import kotlinx.serialization.json.JsonObject

const val READ_SLEEP_MAX_MS: Int = 5_000

/** Scripts that may only read a page: what goes into the page, and what its answers mean. The rules themselves are in `read-script.js`. */
object ReadScriptProtocol {
    const val WORLD_PREFIX: String = "ezer-read-"
    const val SOURCE_URL: String = "ezer-read.js"
    const val PRELUDE_URL: String = "ezer-read-prelude.js"
    const val MASK: String = PageScripts.MASK
    const val NETWORK_MESSAGE: String = "network access is not allowed in read scripts; use web_capture to read what the page loaded"

    /** Ends the script that runs. */
    const val STOP: String = "globalThis.__ezerReadStop && globalThis.__ezerReadStop()"

    /** The origin of the page when everything is in place, else null. */
    const val PROBE: String = "typeof globalThis.__ezerReadRun === 'function' ? String(location.origin) : null"

    val NETWORK_NAMES: List<String> =
        listOf("fetch", "sendBeacon", "XMLHttpRequest", "WebSocket", "EventSource", "Image", "Audio", "Request", "Worker", "SharedWorker", "RTCPeerConnection", "importScripts")

    /** What the browser stores for the site. */
    val DENIED_PROPS: List<String> =
        listOf("cookie", "localStorage", "sessionStorage", "indexedDB", "caches", "cookieStore", "credentials", "serviceWorker", "clipboard", "openDatabase")

    /** What may be known about a secret field. Everything else a field has could tell its content. */
    val OPEN_FIELD_PROPS: List<String> = listOf(
        "type", "name", "form", "labels", "list", "placeholder", "autocomplete", "disabled", "readOnly", "required", "willValidate", "maxLength", "minLength", "size", "pattern",
        "min", "max", "step", "multiple", "dirName", "cols", "rows", "wrap", "formAction", "formEnctype", "formMethod", "formNoValidate", "formTarget",
    )

    private val FINDERS = listOf("querySelector", "querySelectorAll", "getElementsByClassName", "getElementsByTagName", "getElementsByTagNameNS")

    /** What a script may call, by the kind of thing. None of it changes anything. */
    val READ_METHODS: Map<String, List<String>> = mapOf(
        "Node" to listOf(
            "contains", "hasChildNodes", "getRootNode", "compareDocumentPosition", "isEqualNode", "isSameNode", "lookupPrefix", "lookupNamespaceURI", "isDefaultNamespace",
        ),
        "Element" to FINDERS + listOf(
            "closest", "matches", "webkitMatchesSelector", "getAttribute", "getAttributeNS", "getAttributeNames", "hasAttribute", "hasAttributeNS", "hasAttributes",
            "getBoundingClientRect", "getClientRects", "checkVisibility",
        ),
        "Document" to FINDERS + listOf("getElementById", "getElementsByName", "elementFromPoint", "elementsFromPoint", "hasFocus"),
        "DocumentFragment" to listOf("querySelector", "querySelectorAll", "getElementById"),
        "CharacterData" to listOf("substringData"),
        "NodeList" to listOf("item"),
        "HTMLCollection" to listOf("item", "namedItem"),
        "HTMLSelectElement" to listOf("item", "namedItem"),
        "HTMLAnchorElement" to listOf("toString"),
        "HTMLAreaElement" to listOf("toString"),
        "NamedNodeMap" to listOf("item", "getNamedItem", "getNamedItemNS"),
        "DOMTokenList" to listOf("item", "contains"),
        "CSSStyleDeclaration" to listOf("getPropertyValue", "getPropertyPriority", "item"),
        "DOMRectReadOnly" to listOf("toJSON"),
        "DOMRectList" to listOf("item"),
    )

    val PRELUDE: String by lazy {
        PageScripts.load(
            "read-script.js",
            mapOf(
                "NETWORK" to NETWORK_NAMES, "DENIED" to DENIED_PROPS, "OPEN_PROPS" to OPEN_FIELD_PROPS, "METHODS" to READ_METHODS, "ANYWHERE" to emptyList<String>(),
                "SOURCE" to SOURCE_URL, "PRELUDE_SOURCE" to PageScripts.Raw(PRELUDE_URL), "NO_NETWORK" to NETWORK_MESSAGE,
                "READ_ONLY" to "changing the page is not allowed", "BY_VALUE" to SelectorPolicy.REFUSED,
            ),
        )
    }

    fun run(code: String, args: JsonObject?, resultChars: Int): String =
        "globalThis.__ezerReadRun(${PageScripts.json(code)}, ${args?.let(PageScripts::json)}, {resultChars: $resultChars, sleepMs: $READ_SLEEP_MAX_MS})"

    /** Why a request of the browser must end the script, or null when it is not the script's. The page itself may load what it likes. */
    fun requestViolation(event: JsonObject): String? {
        if (!PageScripts.calledFrom(event, setOf(SOURCE_URL, PRELUDE_URL))) return null
        val request = event.obj("request")
        return "the script sent a ${request?.text("method") ?: "GET"} request (${Redactor.network(url = request?.text("url").orEmpty()).url.orEmpty()}); $NETWORK_MESSAGE"
    }

    fun result(answer: JsonObject?, fresh: Boolean): EvalJs {
        if (answer == null) return EvalJs.Failed("script_error", "the script produced no readable result")
        if (!answer.flag("ok")) {
            val line = answer.whole("line")?.let { "line $it: " }.orEmpty()
            return EvalJs.Failed(answer.text("error") ?: "script_error", line + (answer.text("message") ?: "the script failed"))
        }
        val json = Redactor.pageData(answer.text("json") ?: "null")
        val cut = json.length > EVAL_RESULT_MAX_CHARS
        return EvalJs.Ok(json.take(EVAL_RESULT_MAX_CHARS).dropHalfSign(), cut || answer.flag("truncated"), fresh)
    }

    /** A cut can go through the middle of an emoji. */
    private fun String.dropHalfSign() = if (lastOrNull()?.isHighSurrogate() == true) dropLast(1) else this
}
