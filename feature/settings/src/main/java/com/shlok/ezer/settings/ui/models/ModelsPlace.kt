package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.core.model.ModelRole

/** The pages below "Models". The search in the settings asks for one, and the models page opens there. */
enum class ModelsPlace(internal val role: ModelRole? = null) {
    Main(ModelRole.Main), Vision(ModelRole.Vision), Light(ModelRole.Light), Decision, Groups, Providers, Compare;

    /** The models page that opens next starts here, with its own first page below. */
    fun ask() { asked = this }

    companion object {
        private var asked: ModelsPlace? = null

        internal fun take(): ModelsPlace? = asked.also { asked = null }
    }
}
