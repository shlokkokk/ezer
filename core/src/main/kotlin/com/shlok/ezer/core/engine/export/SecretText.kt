package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.engine.run.record.Redactor

/**
 * Keys, tokens and passwords. The shared rules of the run record come first, the rules here add what a file for other people needs.
 * Borders are ASCII only: `\b` counts letters of other scripts on Android but not on a desktop.
 */
internal object SecretText {
    private val KEYS = Regex(
        """(?<![A-Za-z0-9])(?:sk-[A-Za-z0-9_\-]{16,}|AIza[A-Za-z0-9_\-]{30,}|AQ\.[A-Za-z0-9_\-]{20,}|gh[pousr]_[A-Za-z0-9]{20,}|""" +
            """github_pat_[A-Za-z0-9_]{20,}|glpat-[A-Za-z0-9_\-]{16,}|(?:AKIA|ASIA)[A-Z0-9]{16}|xox[a-z]-[A-Za-z0-9\-]{10,}|xapp-[A-Za-z0-9\-]{10,}|""" +
            """[rsp]k_(?:live|test)_[A-Za-z0-9]{10,}|hf_[A-Za-z0-9]{20,}|npm_[A-Za-z0-9]{30,})""",
    )

    /** A key that was already cut when it was stored, for example in a clipped quote. */
    private val CUT_KEYS = Regex("""(?<![A-Za-z0-9])(?:sk-|AIza|AQ\.|gh[pousr]_|github_pat_|AKIA)[A-Za-z0-9_\-]{4,40}(?=…|\.\.\.)""")
    private val BEGINNINGS = listOf(
        "sk-", "AIza", "AQ.", "ghp_", "gho_", "ghu_", "ghs_", "ghr_", "github_pat_", "glpat-", "AKIA", "ASIA", "xox", "xapp-",
        "k_live_", "k_test_", "hf_", "npm_",
    )
    private val BEARER = Regex("""(?i)(?<![A-Za-z0-9])bearer[ \t]{1,8}([A-Za-z0-9._~+/=\-]{8,})""")
    private val LOGIN_IN_URL = Regex("""(?<=://)[^\s/@:"'<>]{0,200}:[^\s/@"'<>]{1,500}(?=@)""")
    private val DOTTED = Regex("""[A-Za-z0-9_\-.]+""")

    fun mask(text: String): String {
        var out = privateKeys(Redactor.text(text))
        // Looking for the few fixed beginnings first is many times faster than the patterns.
        if (BEGINNINGS.any { it in out }) out = CUT_KEYS.masked(KEYS.masked(out))
        out = signedTokens(out)
        if ("://" in out && '@' in out) out = LOGIN_IN_URL.masked(out)
        out = out.masked(BEARER.findAll(out).mapNotNull { m -> m.groups[1]?.takeIf { it.value.any(Char::isDigit) }?.range }.toList())
        return NamedSecrets.mask(out)
    }

    private fun Regex.masked(text: String): String = text.masked(findAll(text).map { it.range }.toList())

    /** Three parts with dots, the first one a JSON header: `eyJ` is how `{"` looks in base64. */
    private fun signedTokens(text: String): String {
        if ("eyJ" !in text) return text
        val ranges = mutableListOf<IntRange>()
        for (run in DOTTED.findAll(text)) {
            val parts = run.value.split('.')
            var at = run.range.first
            var part = 0
            while (part < parts.size) {
                val head = parts[part].indexOf("eyJ")
                if (head >= 0 && parts[part].length - head >= 8 && part + 2 < parts.size && parts[part + 1].length >= 8) {
                    val length = parts[part].length + parts[part + 1].length + parts[part + 2].length + 2
                    ranges += at + head until at + length
                    at += length + 1
                    part += 3
                } else {
                    at += parts[part].length + 1
                    part++
                }
            }
        }
        return text.masked(ranges)
    }

    private fun privateKeys(text: String): String {
        val ranges = mutableListOf<IntRange>()
        var from = text.indexOf(KEY_BEGIN)
        while (from >= 0) {
            val title = from + KEY_BEGIN.length
            val titleEnd = text.indexOf(DASHES, title)
            if (titleEnd < 0) break
            if (titleEnd - title > 60 || !text.substring(title, titleEnd).endsWith("PRIVATE KEY")) {
                from = text.indexOf(KEY_BEGIN, title)
                continue
            }
            val footer = text.indexOf("-----END ", titleEnd)
            val end = if (footer < 0) -1 else text.indexOf(DASHES, footer + 9)
            val stop = if (end < 0) text.length else end + DASHES.length
            ranges += from until stop
            from = text.indexOf(KEY_BEGIN, stop)
        }
        return text.masked(ranges)
    }

    private const val DASHES = "-----"
    private const val KEY_BEGIN = "-----BEGIN "
}
