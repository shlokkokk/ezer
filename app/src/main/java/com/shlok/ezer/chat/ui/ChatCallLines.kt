package com.shlok.ezer.chat.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.shlok.ezer.R
import com.shlok.ezer.chat.ConversationCall
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

internal fun LazyListScope.callMarkRows(marks: List<CallMark>, highlightKey: String?, reduceMotion: Boolean) {
    marks.forEach { mark ->
        item(mark.key) { CallMarkLine(mark, highlightKey == mark.key, reduceMotion) }
    }
}

@Composable
private fun CallMarkLine(mark: CallMark, highlighted: Boolean, reduceMotion: Boolean) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val call = mark.call
    val duration = ChatCopy.clock(call.durationMs ?: 0L)
    val text = when (mark) {
        is CallMark.Start -> stringResource(R.string.voicecall_log_start, callTime(context, call.startMs))
        is CallMark.End ->
            if (call.endReason == ConversationCall.END_IDLE) stringResource(R.string.voicecall_log_end_idle, duration)
            else stringResource(R.string.voicecall_log_end, duration)
        is CallMark.Silent -> stringResource(R.string.voicecall_log_silent, duration)
    }
    JumpHighlight(highlighted, reduceMotion) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag(mark.key),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(EzerIcons.Wave, null, Modifier.size(13.dp), tint = c.ink3)
            Text(text, style = EzerType.Hint, color = c.ink3, maxLines = 1)
        }
    }
}

internal fun callTime(context: Context, ms: Long): String {
    val flags = DateUtils.FORMAT_SHOW_TIME or
        if (DateUtils.isToday(ms)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    return DateUtils.formatDateTime(context, ms, flags)
}
