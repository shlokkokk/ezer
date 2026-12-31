package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** The way through Android's block, in the order of the taps. */
@Composable
internal fun BlockedCard(modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    Column(
        modifier.fillMaxWidth().background(c.fill, EzerShapes.Card).padding(16.dp).testTag("setup-blocked"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(S.settings.phoneBlockedTitle, style = EzerType.BodyStrong, color = c.ink)
        listOf(S.settings.phoneBlockedStep1, S.settings.phoneBlockedStep2, S.settings.phoneBlockedStep3).forEachIndexed { i, line ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${i + 1}", style = EzerType.BodyStrong, color = c.accent)
                Text(line, style = EzerType.Body, color = c.ink2)
            }
        }
    }
}

@Composable
internal fun NotifyGuide() {
    val c = EzerTheme.colors
    Column(Modifier.padding(top = 14.dp).testTag("setup-pairing-guide"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PhoneSetupCopy.NOTIFY_GUIDE.forEachIndexed { i, line ->
            Row {
                Text("${i + 1}.", Modifier.width(18.dp), style = EzerType.Caption, color = c.ink3)
                Text(line, Modifier.weight(1f), style = EzerType.Caption, color = c.ink2)
            }
        }
    }
}

/** What the automatic setup goes through, each ticked as it is done. */
@Composable
internal fun RunList(p: AutoProgress, connecting: Boolean) {
    val c = EzerTheme.colors
    val items = buildList {
        add(S.settings.phoneRunDev to p.developerOptions)
        add(S.settings.phoneRunUsb to p.usbDebugging)
        if (p.computer) add(S.settings.phoneRunComputer to false)
        else {
            add(S.settings.phoneRunWireless to (p.wirelessDebugging || connecting))
            add(S.settings.phoneRunConnect to false)
        }
    }
    val current = items.indexOfFirst { !it.second }
    Column(Modifier.padding(top = 26.dp).testTag("setup-run-list"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEachIndexed { i, (label, done) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    when {
                        done -> DoneDot(20.dp)
                        i == current -> CircularProgressIndicator(Modifier.size(16.dp), color = c.ink, strokeWidth = 2.dp)
                        else -> Box(Modifier.size(18.dp).border(1.5.dp, c.ink3.copy(alpha = 0.6f), CircleShape))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Text(label, style = EzerType.Body, color = if (done || i == current) c.ink else c.ink3)
            }
        }
    }
}
