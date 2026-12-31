package com.shlok.ezer.core.engine.run.record

/** What keys and login tokens look like. Borders are ASCII only: `\b` knows letters of other scripts on Android but not on a desktop. */
internal object SecretKeys {
    private const val BEFORE = "(?<![A-Za-z0-9])"
    private val SERVICE_KEYS = listOf(
        """sk-[A-Za-z0-9_\-]{16,}""",
        """AIza[A-Za-z0-9_\-]{30,}""",
        """AQ\.[A-Za-z0-9_\-]{20,}""",
        """gh[opsur]_[A-Za-z0-9]{20,}""",
        """github_pat_[A-Za-z0-9_]{20,}""",
        """glpat-[A-Za-z0-9_\-]{16,}""",
        """(?:AKIA|ASIA)[A-Z0-9]{16}""",
        """xox[a-z]-[A-Za-z0-9\-]{10,}""",
        """xapp-[A-Za-z0-9\-]{10,}""",
        """[rsp]k_(?:live|test)_[A-Za-z0-9]{10,}""",
        """(?:gsk|hf|npm)_[A-Za-z0-9]{20,}""",
        """xai-[A-Za-z0-9]{20,}""",
        """ya29\.[A-Za-z0-9_\-]{20,}""",
    )
    val SERVICE = Regex(SERVICE_KEYS.joinToString("|", "$BEFORE(?:", ")"))
    val BEARER = Regex("""$BEFORE((?i:Bearer))\s+[A-Za-z0-9._~+/=\-]{8,}""")
    private val PIECES = Regex("""[A-Za-z0-9_\-.]+""")
    private const val SHORTEST_PIECE = 8
    private const val SHORTEST_RANDOM = 32

    /** Signed tokens: pieces with dots between, the first one a JSON header. `eyJ` is how `{"` looks in base64. */
    fun hideSigned(text: String, mask: String): String {
        if (HEADER !in text) return text
        return PIECES.replace(text) { run ->
            val pieces = run.value.split('.')
            val kept = ArrayList<String>()
            var at = 0
            while (at < pieces.size) {
                val head = pieces[at].indexOf(HEADER)
                val token = head >= 0 && pieces[at].length - head >= HEADER.length + SHORTEST_PIECE && at + 2 < pieces.size && pieces[at + 1].length >= SHORTEST_PIECE
                kept += if (token) pieces[at].take(head) + mask else pieces[at]
                at += if (token) 3 else 1
            }
            kept.joinToString(".")
        }
    }

    /** Long runs of small and capital letters and digits. Nobody writes like that, only machines do. */
    fun hideRandom(text: String, mask: String, slashes: Boolean): String {
        val out = StringBuilder(text.length)
        var at = 0
        while (at < text.length) {
            val start = at
            while (at < text.length && inRandom(text[at], slashes)) at++
            if (at - start >= SHORTEST_RANDOM && looksRandom(text, start, at)) out.append(mask) else out.append(text, start, at)
            if (at < text.length) out.append(text[at++])
        }
        return out.toString()
    }

    private fun inRandom(c: Char, slashes: Boolean) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "_-+=" || (slashes && c == '/')

    private fun looksRandom(text: String, start: Int, end: Int): Boolean {
        val run = text.subSequence(start, end)
        return run.any { it in 'a'..'z' } && run.any { it in 'A'..'Z' } && run.any { it in '0'..'9' }
    }

    private const val HEADER = "eyJ"
}
