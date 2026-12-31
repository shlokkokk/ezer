package com.shlok.ezer.mcp.ui

import com.shlok.ezer.core.engine.remote.RelayGateway
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class RelayFailureTest {
    private val rejected = RelayGateway.Failure(unauthorized = true)
    private val unreachable = RelayGateway.Failure()
    private val other = IOException("storage unavailable")

    @Test fun rejectedPairingCodeIsItsOwnReason() {
        assertEquals(RelayFailure.PairingRejected, relayFailure(pairing = true, rejected))
    }

    @Test fun gatewayAndNetworkTroubleStayGeneric() {
        assertEquals(RelayFailure.Generic, relayFailure(pairing = true, unreachable))
        assertEquals(RelayFailure.Generic, relayFailure(pairing = true, other))
    }

    @Test fun onlyPairingCanBeReportedAsARejectedCode() {
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, rejected))
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, unreachable))
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, other))
    }

    
    @Test fun rateLimitedPairingIsItsOwnReason() {
        assertEquals(RelayFailure.PairingRateLimited, relayFailure(pairing = true, RelayGateway.Failure(rateLimited = true)))
    }

    @Test fun rateLimitingIsOnlyReportedWhilePairing() {
        assertEquals(RelayFailure.Generic, relayFailure(pairing = false, RelayGateway.Failure(rateLimited = true)))
    }
}
