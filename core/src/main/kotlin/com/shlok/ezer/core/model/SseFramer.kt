package com.shlok.ezer.core.model

internal class SseFramer {
    private val data = mutableListOf<String>()

    
    fun feed(line: String): String? = when {
        line.isEmpty() -> flush()
        isData(line) -> { data += payload(line); null }
        else -> null
    }

    
    fun flush(): String? {
        if (data.isEmpty()) return null
        val event = data.joinToString("\n")
        data.clear()
        return event.takeIf { it.isNotBlank() }
    }

    companion object {
        
        fun isData(line: String): Boolean = line.startsWith("data:")

        
        fun carriesData(line: String): Boolean = isData(line) && payload(line).isNotBlank()

        private fun payload(line: String) = line.removePrefix("data:").removePrefix(" ")
    }
}
