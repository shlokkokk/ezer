package com.shlok.ezer.core.engine.mcpclient

import java.security.MessageDigest

/**
 * The names the model sees. Approvals and old chats are kept under them, so the same server and tools must give the same
 * names for ever, in whatever order the server lists them.
 */
internal object ToolNames {
    private const val MAX = 64
    private const val SERVER_START = 8
    private const val MARK_STEP = 8
    private const val LONGEST_MARK = 56
    private val UNSAFE = Regex("[^A-Za-z0-9_]")

    /** A plain name is kept only when it is short enough and no other tool would get the same. */
    fun of(serverId: String, tools: Collection<String>): Map<String, String> {
        val sorted = tools.toSortedSet()
        val server = clean(serverId)
        val sharing = sorted.groupBy { "mcp_${server}__${clean(it)}" }
        val plain = sharing.filter { (name, same) -> same.size == 1 && name.length <= MAX }.map { (name, same) -> same.single() to name }.toMap()
        // Plain names come first: a shortened one can still give way.
        val taken = HashSet(plain.values)
        return sorted.associateWith { tool -> plain[tool] ?: marked(serverId, tool).first(taken::add) }
    }

    private fun marked(serverId: String, tool: String): Sequence<String> = sequence {
        val start = "mcp_${clean(serverId).take(SERVER_START)}__${clean(tool)}"
        for (round in generateSequence(0) { it + 1 }) {
            val digest = digest(listOfNotNull(round.takeIf { it > 0 }?.toString(), serverId, tool).joinToString("\u0000"))
            for (length in MARK_STEP..LONGEST_MARK step MARK_STEP) {
                yield(start.take(MAX - 1 - length) + "_" + digest.take(length))
            }
        }
    }

    private fun clean(text: String) = UNSAFE.replace(text, "_")

    private fun digest(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
