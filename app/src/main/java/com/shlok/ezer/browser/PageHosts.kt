package com.shlok.ezer.browser

class PageHosts<C : Any, A : Any> {
    
    class Host<C : Any, A : Any>(val activity: A) {
        
        var container: C? = null
            internal set
        internal var startedAt = 0L
    }

    private val hosts = mutableListOf<Host<C, A>>()
    private var clock = 0L

    
    fun open(host: Host<C, A>) {
        if (host !in hosts) hosts += host
    }

    
    fun close(host: Host<C, A>): Boolean {
        hosts.remove(host)
        host.container = null
        return hosts.isEmpty()
    }

    
    fun started(host: Host<C, A>) {
        host.startedAt = ++clock
    }

    
    fun setContainer(host: Host<C, A>, container: C?) {
        host.container = container
    }

    
    fun target(): Host<C, A>? =
        hosts.withIndex().filter { it.value.container != null }
            .maxWithOrNull(compareBy<IndexedValue<Host<C, A>>>({ it.value.startedAt }, { it.index }))?.value
}
