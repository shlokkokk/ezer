package com.shlok.ezer.core.cap.phone

import com.shlok.ezer.core.engine.action.OutwardPacing

class AppPacePlan(
    
    val global: OperatingPace,
    
    val overrides: Map<String, OperatingPace> = emptyMap(),
) {
    
    fun of(pkg: String?): OperatingPace = overrides[pkg] ?: global

    
    fun capped(pkg: String?): Boolean = pkg != null && overrides[pkg] == OperatingPace.HUMAN

    
    val allFast: Boolean get() = global == OperatingPace.FAST && overrides.values.all { it == OperatingPace.FAST }

    
    fun appPacing(random: kotlin.random.Random = kotlin.random.Random.Default): AppPacing =
        if (allFast) AppPacing.Off else AppPacing.human(random)

    
    fun outwardPacing(random: kotlin.random.Random = kotlin.random.Random.Default): OutwardPacing =
        if (allFast) OutwardPacing.Off else OutwardPacing.human(random, pacedAt = { of(it) != OperatingPace.FAST })
}
