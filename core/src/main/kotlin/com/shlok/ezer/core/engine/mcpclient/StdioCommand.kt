package com.shlok.ezer.core.engine.mcpclient

/** Splits a command line like a shell does. Nothing is expanded and no shell ever runs. */
fun parseStdioCommand(line: String): List<String> {
    val words = mutableListOf<String>()
    var word: StringBuilder? = null
    var quote: Char? = null
    var at = 0
    while (at < line.length) {
        val c = line[at++]
        when {
            c == '\\' && quote != '\'' -> word = (word ?: StringBuilder()).append(if (at < line.length) line[at++] else c)
            c == quote -> quote = null
            quote != null -> word!!.append(c)
            c == '"' || c == '\'' -> {
                quote = c
                word = word ?: StringBuilder()
            }
            c.isWhitespace() -> {
                word?.let { words += it.toString() }
                word = null
            }
            else -> word = (word ?: StringBuilder()).append(c)
        }
    }
    if (quote != null) throw McpClientException("unclosed quote in stdio command")
    word?.let { words += it.toString() }
    return words
}
