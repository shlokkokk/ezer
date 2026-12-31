package com.shlok.ezer.mcp.ui

import com.shlok.ezer.core.engine.remote.RelayGateway

enum class RelayFailure { PairingRejected, PairingRateLimited, Generic }

internal fun relayFailure(pairing: Boolean, e: Throwable): RelayFailure {
    val failure = e as? RelayGateway.Failure ?: return RelayFailure.Generic
    return when {
        !pairing -> RelayFailure.Generic
        failure.unauthorized -> RelayFailure.PairingRejected
        failure.rateLimited -> RelayFailure.PairingRateLimited
        else -> RelayFailure.Generic
    }
}
