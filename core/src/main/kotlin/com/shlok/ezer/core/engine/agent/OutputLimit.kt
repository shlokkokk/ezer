package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.OutputLimit as ModelOutputLimit

object OutputLimit {
    const val DEFAULT: Int = ModelOutputLimit.DEFAULT
    const val CAP: Int = ModelOutputLimit.CAP

    fun known(caps: Capabilities): Int? = ModelOutputLimit.known(caps)
    fun of(caps: Capabilities): Int = ModelOutputLimit.of(caps)
    fun known(window: Int, maxOutput: Int?): Int? = ModelOutputLimit.known(window, maxOutput)
    fun of(window: Int, maxOutput: Int?): Int = ModelOutputLimit.of(window, maxOutput)
}
