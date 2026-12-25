package com.shlok.ezer.core.cap.appactions

/**
 * What an action does, judged by its name: the apps say nothing else that is the same everywhere. A name Ezer does not know counts as
 * something that cannot be taken back. The order is from harmless to strict.
 */
enum class AppActionKind {
    /** Looks something up. */
    Reads,

    /** Opens a page of the app or prepares something. */
    Shows,

    /** Can be changed back. */
    Changes,

    /** Deletes, or nobody knows. */
    Final,

    /**
     * Reaches another person or costs money. These never run this way: an app names people by numbers of its own, so neither Ezer nor
     * the owner could see who it goes to. On the screen and with the message tool the person is checked.
     */
    Person;

    companion object {
        private val READS = setOf("get", "find", "list", "search", "query", "read", "is", "has", "count")
        private val SHOWS = setOf("show", "open", "launch", "navigate", "view")
        private val CHANGES = setOf("create", "add", "update", "set", "edit", "rename", "move", "copy", "start", "stop", "pause", "resume", "reset",
            "adjust", "offset", "enable", "disable", "toggle", "turn", "mark", "complete", "save", "snooze", "play", "skip")
        private val DELETES = setOf("delete", "remove", "clear", "erase", "purge", "uninstall", "block")
        private val REACHES = setOf("send", "resend", "reply", "forward", "share", "post", "publish", "tweet", "invite", "email", "message", "ping", "dial", "pay", "buy", "purchase",
            "checkout", "transfer", "donate", "subscribe", "book")
        private val CALLS = setOf("make", "place", "start", "accept", "answer", "reject", "decline", "end", "join")
        private val ON_ITS_WAY = setOf("call", "calls", "payment", "order", "purchase")
        /** Things that reach somebody once they exist: "createPost" or "addPayment" sounds like a change and is a send. A draft stays a draft. */
        private val GOES_OUT = setOf("message", "messages", "email", "emails", "mail", "sms", "post", "posts", "tweet", "comment", "status", "story",
            "payment", "payments", "order", "transfer", "invitation", "invite", "booking", "reservation", "donation", "purchase", "subscription", "call")
        private val WORDS = Regex("[A-Z]+(?![a-z])|[A-Z]?[a-z]+")

        fun nameOf(id: String): String = id.substringAfterLast('#').substringAfterLast('.').substringAfterLast('_').ifEmpty { id }

        fun of(id: String): AppActionKind {
            val words = WORDS.findAll(nameOf(id)).map { it.value.lowercase() }.toList()
            val first = words.firstOrNull() ?: return Final
            val rest = words.drop(1)
            // "createAndSendMessage" does two things. What comes right after "and" is the second one.
            val second = rest.zipWithNext().filter { (a, _) -> a == "and" || a == "or" }.map { it.second }
            return when {
                first in REACHES || first == "call" || first in CALLS && rest.any { it in ON_ITS_WAY } -> Person
                second.any { it in REACHES } -> Person
                first in DELETES || second.any { it in DELETES } -> Final
                second.isNotEmpty() && first in READS + SHOWS -> Final
                first in READS -> Reads
                first in SHOWS -> Shows
                first in CHANGES -> if (rest.any { it in GOES_OUT } && "draft" !in rest) Person else Changes
                else -> Final
            }
        }
    }
}
