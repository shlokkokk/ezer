package com.shlok.ezer.core.search

enum class WebSearchProvider(val wire: String) {
    /** Google Search grounding via Gemini API (`tools: [{googleSearch: {}}]`). */
    Google("google"),
    
    You("you"),
    
    Jina("jina"),
    
    Exa("exa"),
    
    DeepSeek("deepseek"),
    
    SearXNG("searxng"),
    
    Ollama("ollama");

    
    val needsEndpoint: Boolean get() = this == SearXNG

    
    val takesKey: Boolean get() = this != SearXNG && this != Google

    
    val keyRequired: Boolean get() = this == Jina || this == Exa || this == DeepSeek || this == Ollama

    
    fun problem(endpoint: String, apiKey: String, groundingAvailable: Boolean = true): Problem? = when {
        this == Google && !groundingAvailable -> Problem.UnsupportedProvider
        needsEndpoint && WebSearch.parseEndpoint(endpoint) == null -> Problem.Endpoint
        keyRequired && apiKey.isBlank() -> Problem.Key
        else -> null
    }

    enum class Problem { Endpoint, Key, UnsupportedProvider }

    companion object {
        
        fun of(wire: String?): WebSearchProvider? = entries.firstOrNull { it.wire == wire }
    }
}
