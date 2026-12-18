package com.shlok.ezer.core.screen.uistate

class ScreenFamily(
    
    val id: String,
    
    val snapshotPrefix: String,
    
    val placeKey: String = APP_PLACE,
    
    val keys: Set<Int>? = null,
    
    val keysHint: String? = null,
    
    val routable: Boolean = false,
    
    val sandboxCallable: Boolean = false,
    
    val ownPrompts: Set<String> = emptySet(),
    
    val emptyHint: String = "empty_screen",
) {
    
    fun tool(base: String) = "${id}_$base"

    companion object {
        const val APP_PLACE = "currentApp"
        const val SITE_PLACE = "currentSite"
    }
}

class Surface(
    val family: ScreenFamily,
    
    val screen: ScreenPort,
    
    val declaredTarget: (String) -> String,
    
    val targetNote: String,
    
    val mode: (suspend () -> String?)? = null,
) {
    val id: String get() = family.id
}

class SurfaceFocus(val surfaces: List<Surface>) {
    init {
        require(surfaces.isNotEmpty()) { "need at least one surface" }
    }

    
    @Volatile private var settled: Surface = surfaces.first()
    private val acting = ArrayDeque<Surface>()

    val current: Surface get() = synchronized(acting) { acting.lastOrNull() } ?: settled

    operator fun get(id: String): Surface? = surfaces.firstOrNull { it.id == id }

    
    fun enter(id: String?) {
        val s = id?.let(::get) ?: current
        synchronized(acting) { acting.addLast(s) }
    }

    
    fun leave(succeeded: Boolean) {
        val s = synchronized(acting) { acting.removeLastOrNull() } ?: return
        if (succeeded) settled = s
    }
}
