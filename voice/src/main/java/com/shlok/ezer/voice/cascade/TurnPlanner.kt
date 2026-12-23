package com.shlok.ezer.voice.cascade

interface TurnPlanner {
    
    fun bind(prepare: (String) -> Unit)

    
    suspend fun turn(heard: String): PlannedTurn

    
    fun said(text: String)

    
    fun close()
}

sealed interface PlannedTurn {
    
    data object Quiet : PlannedTurn

    
    data class Say(val text: String) : PlannedTurn

    
    data class Live(val filler: String) : PlannedTurn
}
