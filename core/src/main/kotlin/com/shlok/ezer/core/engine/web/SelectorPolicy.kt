package com.shlok.ezer.core.engine.web

/**
 * A page script may look for elements with a CSS selector. `input[value^="a"]` would let it guess what somebody typed, one letter at a time,
 * so a selector that looks at `value` is refused. The same reading exists twice: here and as [JS], for selectors the script makes itself.
 */
object SelectorPolicy {
    fun selectsByValue(selector: String): Boolean = plain(selector).let { VALUE.containsMatchIn(it) || LINK.containsMatchIn(it) }

    /** The selector as CSS reads it: escapes are resolved, comments are a blank, and nothing of a string is left. */
    internal fun plain(selector: String): String {
        val s = selector.replace("\r\n", "\n").replace('\r', '\n').replace('\u000C', '\n')
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' -> escape(s, i).let { (text, next) -> out.append(text); i = next }
                c == '/' && s.startsWith("/*", i) -> { out.append(' '); i = s.indexOf("*/", i + 2).let { if (it < 0) s.length else it + 2 } }
                c == '"' || c == '\'' -> { out.append("\"\""); i = afterString(s, i) }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }

    /** Behind the closing quote, or at the line break that ends a string nobody closed. */
    private fun afterString(s: String, start: Int): Int {
        var i = start + 1
        while (i < s.length) when (s[i]) {
            s[start] -> return i + 1
            '\n' -> return i
            '\\' -> i = if (i + 1 < s.length && s[i + 1] == '\n') i + 2 else escape(s, i).second
            else -> i++
        }
        return i
    }

    /** The character an escape at [at] stands for, and where the text goes on. */
    private fun escape(s: String, at: Int): Pair<String, Int> {
        if (at + 1 >= s.length) return UNKNOWN to s.length
        var end = at + 1
        while (end < s.length && end < at + 7 && s[end].isHex()) end++
        if (end == at + 1) return s.codePointAt(end).let { String(Character.toChars(it)) to end + Character.charCount(it) }
        val code = s.substring(at + 1, end).toInt(16)
        val known = code != 0 && code <= 0x10FFFF && code !in 0xD800..0xDFFF
        if (end < s.length && s[end] in " \t\n") end++
        return (if (known) String(Character.toChars(code)) else UNKNOWN) to end
    }

    private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    const val REFUSED: String = "a selector may not look at the value of a field; read the element without it"

    private const val UNKNOWN = "\uFFFD"
    private const val VALUE_PATTERN = "\\[[ \\t\\n]*(?:[^\\[\\]|]*\\|[ \\t\\n]*)?value(?![A-Za-z0-9_\\u0080-\\uFFFF-])"
    private const val LINK_PATTERN = "url\\("

    // JavaScript counts an emoji as two characters below FFFF, Kotlin as one above it.
    private val VALUE = Regex(VALUE_PATTERN.replace("\\uFFFF", "\\x{10FFFF}"), RegexOption.IGNORE_CASE)

    /** What stands in `url(` without quotes follows rules of its own. No selector needs it. */
    private val LINK = Regex(LINK_PATTERN, RegexOption.IGNORE_CASE)

    /** Defines `selectsByValue(selector)` for a page script. */
    val JS: String = """
  const selectsByValue = (() => {
    const VALUE = /$VALUE_PATTERN/i, LINK = /$LINK_PATTERN/i, HEX = /[0-9a-fA-F]/, UNKNOWN = '\ufffd';
    const escape = (s, at) => {
      if (at + 1 >= s.length) return [UNKNOWN, s.length];
      let end = at + 1;
      while (end < s.length && end < at + 7 && HEX.test(s[end])) end++;
      if (end === at + 1) { const one = String.fromCodePoint(s.codePointAt(end)); return [one, end + one.length]; }
      const code = parseInt(s.slice(at + 1, end), 16);
      const known = code !== 0 && code <= 0x10ffff && !(code >= 0xd800 && code <= 0xdfff);
      if (end < s.length && ' \t\n'.includes(s[end])) end++;
      return [known ? String.fromCodePoint(code) : UNKNOWN, end];
    };
    const afterString = (s, start) => {
      let i = start + 1;
      while (i < s.length) {
        if (s[i] === s[start]) return i + 1;
        if (s[i] === '\n') return i;
        i = s[i] !== '\\' ? i + 1 : s[i + 1] === '\n' ? i + 2 : escape(s, i)[1];
      }
      return i;
    };
    const plain = (selector) => {
      const s = String(selector).replace(/\r\n?|\f/g, '\n');
      let out = '', i = 0;
      while (i < s.length) {
        if (s[i] === '\\') { const [text, next] = escape(s, i); out += text; i = next; }
        else if (s[i] === '/' && s[i + 1] === '*') { out += ' '; const end = s.indexOf('*/', i + 2); i = end < 0 ? s.length : end + 2; }
        else if (s[i] === '"' || s[i] === "'") { out += '""'; i = afterString(s, i); }
        else out += s[i++];
      }
      return out;
    };
    return (selector) => { const text = plain(selector); return VALUE.test(text) || LINK.test(text); };
  })();
"""
}
