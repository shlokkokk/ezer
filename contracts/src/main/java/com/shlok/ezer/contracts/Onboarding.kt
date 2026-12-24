package com.shlok.ezer.contracts

enum class OnboardingStep { Welcome, Model, Phone }

object Onboarding {
    data class Inputs(
        val hasMainModel: Boolean,
        val modelSetupDone: Boolean,
        
        val phoneNeeded: Boolean,
        val phoneGuideSeen: Boolean,
        /** The user has already gone on from the first page, so a start after the app was closed does not begin again. */
        val welcomeSeen: Boolean = false,
    )

    fun start(i: Inputs): OnboardingStep? = when {
        !i.hasMainModel && !i.modelSetupDone -> if (i.welcomeSeen) OnboardingStep.Model else OnboardingStep.Welcome
        i.phoneNeeded && !i.phoneGuideSeen -> OnboardingStep.Phone
        else -> null
    }

    
    fun next(step: OnboardingStep, i: Inputs): OnboardingStep? = when (step) {
        OnboardingStep.Welcome -> OnboardingStep.Model
        OnboardingStep.Model -> if (i.phoneNeeded && !i.phoneGuideSeen) OnboardingStep.Phone else null
        OnboardingStep.Phone -> null
    }

    
    fun dot(step: OnboardingStep): Int = step.ordinal
    const val DOTS = 3
}
