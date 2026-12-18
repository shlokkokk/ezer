package com.shlok.ezer.core.learn.knowledge

enum class Surface { Android, Web, Desktop }

data class KnowledgeEntry(
    val name: String,
    val display: String,
    val surface: Surface,
    val packages: List<String>,
    val domains: List<String>,
    val aliases: List<String>,
    val open: String?,
    val description: String,
    val body: String?,
    
    val packageAliases: Map<String, String> = emptyMap(),
    
    val links: List<Link> = emptyList(),
    
    val related: List<String> = emptyList(),
    
    val webDomains: List<String> = emptyList(),
    
    val commands: List<SiteCommandDecl> = emptyList(),
    
    val trial: Boolean = false,
) {
    
    val service: String get() = if (surface == Surface.Web) related.firstOrNull() ?: name else name
}

data class Link(val name: String, val uri: String, val packageName: String? = null)
