package com.shlok.ezer.core.cap.appactions

/** What came back from the phone after an action ran. */
sealed interface AppActionAnswer {
    val text: String

    data class Done(override val text: String) : AppActionAnswer

    /** Nothing happened, so it may be tried again. */
    data class NotDone(override val text: String, val code: Int?) : AppActionAnswer {
        /** The list is out of date: the app was updated, or switched the action off. */
        val gone: Boolean get() = code == DISABLED || code == NOT_FOUND
    }

    /** It broke off or took too long. It may have happened. */
    data class Unsure(override val text: String) : AppActionAnswer

    companion object {
        private const val DISABLED = 1002
        private const val NOT_FOUND = 1003
        private const val ENTERPRISE = 2002
        private val REFUSED = 1000..1999
        private val APP_REFUSED = 3500..3501
        private val CODE = Regex("""\(code (\d+)\)""")
        private const val FAILED = "Error executing app function"
        private const val NO_SERVICE = "Can't find service"

        /** [exit] is null when the connection broke before the phone answered. */
        fun of(exit: Int?, output: String): AppActionAnswer {
            val text = output.trim()
            val failed = FAILED in text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            if (exit == 0 && !failed) return Done(text)
            if (text.startsWith(NO_SERVICE)) return NotDone(text, null)
            val code = CODE.find(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { failed }
            return if (code != null && (code in REFUSED || code in APP_REFUSED || code == ENTERPRISE)) NotDone(text, code) else Unsure(text)
        }
    }
}
