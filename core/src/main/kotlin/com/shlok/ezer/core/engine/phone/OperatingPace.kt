package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.action.OutwardPacing
import com.shlok.ezer.core.engine.screen.PlacePace
import kotlin.random.Random

/** How quickly Ezer moves in one app, as a task sees it. */
enum class AppTempo {
    FAST, NORMAL, CAREFUL;

    companion object {
        fun of(value: String?): AppTempo = entries.find { it.name.equals(value, ignoreCase = true) } ?: NORMAL
    }
}

/** The pace the user chose in the settings. */
enum class OperatingPace(val tempo: AppTempo) {
    FAST(AppTempo.FAST), STANDARD(AppTempo.NORMAL), HUMAN(AppTempo.CAREFUL);

    fun appPacing(random: Random = Random.Default): AppPacing = when (this) {
        FAST -> AppPacing.Off
        STANDARD -> AppPacing.human(random)
        HUMAN -> AppPacing.human(random, limits = AppPacing.Limits.CAREFUL)
    }

    fun typing(random: Random = Random.Default): TypingPacing = typing(tempo, random)

    fun typing(tempo: AppTempo, random: Random = Random.Default): TypingPacing = when (tempo) {
        AppTempo.FAST -> TypingPacing.Instant
        AppTempo.NORMAL -> TypingPacing.human(random)
        AppTempo.CAREFUL -> TypingPacing.human(random, TypingPacing.Limits.CAREFUL)
    }

    /** On a website, which can only ask for more care than the user chose. */
    fun typing(place: PlacePace, random: Random = Random.Default): TypingPacing =
        typing(if (this != FAST && place == PlacePace.CAREFUL) AppTempo.CAREFUL else tempo, random)

    companion object {
        val DEFAULT: OperatingPace = FAST

        fun parse(value: String?): OperatingPace? = entries.find { it.name.equals(value?.trim(), ignoreCase = true) }
    }
}

/** The pace for everything, and the apps that have one of their own. */
class AppPacePlan(val global: OperatingPace, val overrides: Map<String, OperatingPace> = emptyMap()) {
    fun of(app: String?): OperatingPace = overrides[app] ?: global

    /** Only an app the user asked to be slow in has a limit on how many screens a task may open there. */
    fun capped(app: String?): Boolean = overrides[app] == OperatingPace.HUMAN

    val allFast: Boolean get() = global == OperatingPace.FAST && overrides.values.all { it == OperatingPace.FAST }

    /** On as soon as one app needs it. The others are fast by their tempo. */
    fun appPacing(random: Random = Random.Default): AppPacing = when {
        allFast -> AppPacing.Off
        global == OperatingPace.FAST -> AppPacing.human(random)
        else -> global.appPacing(random)
    }

    /** The gap between two messages or orders in the same place. */
    fun outwardPacing(random: Random = Random.Default): OutwardPacing =
        if (allFast) OutwardPacing.Off else OutwardPacing.human(random) { of(it) != OperatingPace.FAST }
}
