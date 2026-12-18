package com.shlok.ezer.core.run

import com.shlok.ezer.core.cap.discord.DiscordApiException
import com.shlok.ezer.core.cap.slack.SlackApiException
import com.shlok.ezer.core.cap.telegram.TelegramApiException
import com.shlok.ezer.core.cap.telegram.TelegramHttpException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class SendOutcomeOfTest {
    @Test fun apiRejectionsFailOnEveryChannel() {
        for (e in listOf(
            TelegramApiException(400, "x"),
            DiscordApiException(403, message = "x"), SlackApiException("channel_not_found", "x"),
        )) assertEquals(e.javaClass.simpleName, SendOutcome.Failed, sendOutcomeOf(e))
    }

    @Test fun networkIoIsUncertainAndLocalErrorsFail() {
        assertEquals(SendOutcome.Uncertain, sendOutcomeOf(SocketTimeoutException()))
        assertEquals(SendOutcome.Uncertain, sendOutcomeOf(IOException("reset")))
        assertEquals(SendOutcome.Uncertain, sendOutcomeOf(TelegramHttpException(502)))
        assertEquals(SendOutcome.Failed, sendOutcomeOf(IllegalStateException()))
    }

    @Test(expected = CancellationException::class) fun cancellationIsRethrown() {
        sendOutcomeOf(CancellationException("stop"))
    }
}
