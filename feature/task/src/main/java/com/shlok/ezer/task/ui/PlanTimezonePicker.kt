package com.shlok.ezer.task.ui

import androidx.compose.runtime.setValue
import com.shlok.ezer.ui.components.LoadingNote
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.runtime.getValue
import android.icu.text.TimeZoneNames
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.task.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun PlanTimezonePickerDialog(
    currentZoneId: String,
    onDismiss: () -> Unit,
    onPicked: (String) -> Unit,
) {
    val locale = uiLocale()
    var query by remember { mutableStateOf("") }
    val index by produceState(PlanZoneIndex.cached(locale), locale) {
        if (value == null) value = withContext(Dispatchers.Default) { PlanZoneIndex.get(locale) }
    }
    val zones = remember(index, query, currentZoneId) {
        index?.let { PlanTimeFormat.searchZones(it, query, currentZoneId) }
    }
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.plans_timezone)) },
        text = {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val listMaxHeight = maxHeight * 0.52f
                Column(Modifier.fillMaxWidth()) {
                    EzerTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth().testTag("plan-zone-search"),
                        placeholder = { Text(tr(R.string.plans_timezone_search)) },
                        singleLine = true,
                    )
                    Spacer(Modifier.height(8.dp))
                    when {
                        zones == null -> LoadingNote()
                        zones.isEmpty() -> EmptyNote(tr(R.string.plans_timezone_empty))
                        else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = listMaxHeight).testTag("plan-zone-list")) {
                            items(zones, key = { it.id }) { entry ->
                                ListRow(
                                    icon = null,
                                    title = entry.city,
                                    subtitle = "${entry.displayName} · ${entry.offsetLabel}",
                                    first = entry === zones.first(),
                                    onClick = { onPicked(entry.id) },
                                    modifier = Modifier.testTag("plan-zone-${entry.id}"),
                                ) {
                                    if (entry.id == currentZoneId) {
                                        Icon(EzerIcons.Check, null, Modifier.size(18.dp), tint = EzerTheme.colors.accent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("plan-zone-cancel")) { Text(tr(DesignR.string.cancel)) }
        },
    )
}

internal fun zoneSummary(zoneId: String, locale: Locale): String {
    val city = runCatching { TimeZoneNames.getInstance(locale).getExemplarLocationName(zoneId) }.getOrNull()
    val offset = runCatching { PlanTimeFormat.zoneOffsetLabel(java.time.ZoneId.of(zoneId)) }.getOrNull()
    return listOfNotNull(city?.takeIf { it.isNotBlank() } ?: zoneId, offset).joinToString(" · ")
}

internal object PlanZoneIndex {
    private const val MAX_AGE_MS = 3_600_000L
    private class Built(val atMs: Long, val zones: List<ZoneEntry>)
    private val built = java.util.concurrent.ConcurrentHashMap<Locale, Built>()
    private val building = Any()

    
    fun cached(locale: Locale, nowMs: Long = System.currentTimeMillis()): List<ZoneEntry>? =
        built[locale]?.takeIf { nowMs - it.atMs < MAX_AGE_MS }?.zones

    fun get(locale: Locale): List<ZoneEntry> = synchronized(building) {
        val nowMs = System.currentTimeMillis()
        cached(locale, nowMs)?.let { return it }
        val names = TimeZoneNames.getInstance(locale)
        val zones = PlanTimeFormat.zoneIndex(
            locale,
            now = java.time.Instant.ofEpochMilli(nowMs),
            cityName = { id -> runCatching { names.getExemplarLocationName(id) }.getOrNull() },
        )
        built[locale] = Built(nowMs, zones)
        return zones
    }
}
