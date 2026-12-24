package com.shlok.ezer.settings.ui.models

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.shlok.ezer.settings.Ability
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.BackupItem
import com.shlok.ezer.ui.components.BackupList
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.SubPages

/** A model of one connected account or service. */
internal data class MediaPick(val group: String, val model: String)

/** What takes over when the picture or video model fails. [main] is the model in use and cannot be its own backup. */
internal class MediaBackups(
    val title: String,
    val main: MediaPick?,
    val picks: List<MediaPick>,
    val max: Int,
    val save: (List<MediaPick>) -> Unit,
)

/** [picks] with [pick] at [slot]. A model that already stands elsewhere moves there. */
internal fun withBackup(picks: List<MediaPick>, slot: Int, pick: MediaPick): List<MediaPick> {
    if (picks.getOrNull(slot) == pick) return picks
    val before = picks.take(slot).filter { it != pick }
    return before + pick + picks.drop(slot + 1).filter { it != pick }
}

/** The page of a media model, with the page that picks one of its backups. [content] draws [MediaBackupList] where it belongs. */
@Composable
internal fun MediaBackupPages(
    backups: MediaBackups, groups: List<MediaGroup>, ability: Ability, filter: VendorFilter, providers: List<Provider>,
    onAsk: (VendorDirectoryRequest.Ask) -> Unit, ownKeyPage: (com.shlok.ezer.settings.Vendor) -> Boolean = { false },
    content: @Composable (pick: (Int) -> Unit) -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    SubPages(picking, onClose = { picking = null }, page = { slot ->
        Page(backups.title, onBack = { picking = null }) {
            PageIntro(S.settings.mediaBackupHint)
            val now = backups.picks.getOrNull(slot)
            MediaModelGroups(
                groups.map { g -> MediaGroup(g.id, g.name, g.models.filter { MediaPick(g.id, it) != backups.main }, g.example) },
                now?.group, now?.model,
                onPick = { g, m ->
                    val pick = MediaPick(g.id, m)
                    if (pick != backups.main) backups.save(withBackup(backups.picks, slot, pick))
                    picking = null
                },
            )
            MediaAddProvider(ability, filter, providers, noneConnected = groups.isEmpty(), onAsk = onAsk, ownKeyPage = ownKeyPage)
        }
    }) { content { picking = it } }
}

@Composable
internal fun MediaBackupList(backups: MediaBackups, groups: List<MediaGroup>, tag: String, onPick: (Int) -> Unit) {
    if (backups.main == null) return
    BackupList(
        backups.picks.map { p ->
            val group = groups.firstOrNull { it.id == p.group }
            BackupItem("${p.group}/${p.model}", p.model, group?.name.orEmpty(), missing = group == null)
        },
        backups.max, tag, onPick,
        onRemove = { slot -> backups.save(backups.picks.filterIndexed { i, _ -> i != slot }) },
        onMove = { from, to -> backups.save(backups.picks.toMutableList().apply { add(to, removeAt(from)) }) },
    )
}
