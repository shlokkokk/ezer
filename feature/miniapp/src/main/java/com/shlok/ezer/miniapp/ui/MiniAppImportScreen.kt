package com.shlok.ezer.miniapp.ui

import com.shlok.ezer.diag.EzerLog
import android.text.format.Formatter
import com.shlok.ezer.ui.components.ErrorNote
import com.shlok.ezer.ui.components.LoadingNote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.DataCheck
import com.shlok.ezer.core.miniapp.DataProblem
import com.shlok.ezer.core.miniapp.PackageException
import com.shlok.ezer.core.miniapp.PackageProblem
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.miniapp.MiniAppTransfer
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.RowActions
import com.shlok.ezer.ui.components.SubPage
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.miniapp

@Composable
internal fun MiniAppImportScreen(
    origin: AppOrigin,
    load: suspend () -> Result<ByteArray>,
    onBack: () -> Unit,
    onAdded: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by produceState<Result<MiniAppTransfer.Preview>?>(null) {
        value = try {
            load().fold({ MiniAppTransfer.preview(context, it) }, { Result.failure(it) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        value?.exceptionOrNull()?.let { EzerLog.w(TAG, "package not readable", it) }
    }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    SubPage(S.miniapp.importTitle, onBack) {
        val result = state
        when {
            result == null -> LoadingNote()
            result.isFailure -> ErrorNote(unreadable(result.exceptionOrNull()), Modifier.testTag("miniapp-import-unreadable"))
            else -> {
                val p = result.getOrThrow()
                Details(p, origin)
                problem?.let { FooterNote(it, color = EzerTheme.colors.bad) }
                RowActions {
                    val resources = androidx.compose.ui.platform.LocalResources.current
                    EzerButton(S.design.add, {
                        busy = true
                        problem = null
                        scope.launch {
                            val r = try {
                                MiniAppTransfer.install(context, p.content, origin)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                problem = S.miniapp.importFailed(reason = e.message ?: e.javaClass.simpleName)
                                busy = false
                                return@launch
                            }
                            when (val o = r.outcome) {
                                is SaveOutcome.Saved -> {
                                    val name = o.entry.name
                                    val text = r.dataError?.let { S.miniapp.importDoneDataFailed(app = name, reason = dataReason(it)) }
                                        ?: S.miniapp.importDone(app = name)
                                    context.showNotice(text, long = true)
                                    onAdded(o.entry.id)
                                }
                                is SaveOutcome.ProbeFailed -> problem = S.miniapp.importProbeFailed(errors = o.errors.joinToString("; "))
                                is SaveOutcome.Invalid -> problem = S.miniapp.importFailed(reason = o.issues.joinToString("; "))
                                else -> problem = S.miniapp.importFailed(reason = o.toString())
                            }
                            busy = false
                        }
                    }, enabled = p.issues.isEmpty() && !busy, modifier = Modifier.testTag("miniapp-import-add"))
                }
            }
        }
    }
}

@Composable
private fun Details(p: MiniAppTransfer.Preview, origin: AppOrigin) {
    val context = LocalContext.current
    val m = p.content.manifest
    val c = EzerTheme.colors
    GroupCard {
        ListRow(
            EzerIcons.Apps, m.name, m.description.ifBlank { null }, first = true,
            detail = (if (origin == AppOrigin.Directory) S.miniapp.importSourceDirectory else S.miniapp.importSourceFile),
        )
    }
    if (p.issues.isNotEmpty()) {
        GroupLabel(S.miniapp.importInvalid)
        GroupCard {
            p.issues.forEachIndexed { i, issue -> ListRow(null, issue, first = i == 0, titleColor = c.bad) }
        }
    }

    if (m.tables.isNotEmpty()) {
        GroupLabel(S.miniapp.importSectionTables)
        GroupCard {
            m.tables.entries.forEachIndexed { i, (name, t) ->
                ListRow(null, name, t.columns.entries.joinToString(", ") { (col, d) -> "$col (${d.type.name})" }, first = i == 0)
            }
        }
    }

    GroupLabel(S.miniapp.importSectionUses)
    GroupCard {
        val uses = buildList {
            if ("net" in m.uses) add(S.miniapp.importUseNet)
            if ("ai" in m.uses) add(S.miniapp.importUseAi)
            if ("task" in m.uses) add(S.miniapp.importUseTask)
            if ("script" in m.uses) add(S.miniapp.importUseScript)
            if (m.feeds.any { it.on.notification != null }) add(S.miniapp.importUseNotifications)
        }
        if (uses.isEmpty()) ListRow(null, S.miniapp.importUsesNone, first = true)
        uses.forEachIndexed { i, u -> ListRow(null, u, first = i == 0) }
    }

    if (m.feeds.isNotEmpty()) {
        GroupLabel(S.miniapp.importSectionFeeds)
        GroupCard {
            m.feeds.forEachIndexed { i, f ->
                ListRow(null, f.title, describe(f, emptyList()), first = i == 0, detail = f.goal ?: f.on.notification?.match)
            }
        }
    }

    val goals = m.actions.filterValues { it.kind == ActionKind.ask_ezer && it.goal != null }
    if (goals.isNotEmpty()) {
        GroupLabel(S.miniapp.importSectionGoals)
        GroupCard {
            goals.values.forEachIndexed { i, a -> ListRow(null, a.title, a.goal, first = i == 0) }
        }
    }

    GroupLabel(S.miniapp.importSectionPackage)
    GroupCard {
        ListRow(null, S.miniapp.importSize(size = Formatter.formatShortFileSize(context, p.size)), first = true)
        val data = when (val d = p.data) {
            null -> S.miniapp.importDataNone
            is DataCheck.Usable -> S.miniapp.importDataRows(count = d.total)
            is DataCheck.Unusable -> S.miniapp.importDataUnusable(reason = dataReason(d.problem))
        }
        ListRow(null, data, titleColor = if (p.data is DataCheck.Unusable) c.bad else Color.Unspecified)
        (p.data as? DataCheck.Usable)?.let { d ->
            if (d.nulled > 0) ListRow(null, S.miniapp.importDataNulled(count = d.nulled), titleColor = c.warn)
            if (d.skipped > 0) ListRow(null, S.miniapp.importDataSkipped(count = d.skipped), titleColor = c.warn)
        }
    }
}

private const val TAG = "MiniAppImport"

@Composable
private fun unreadable(e: Throwable?): String {
    val p = (e as? PackageException)?.problem
    if (p == PackageProblem.Empty) return S.miniapp.importNothing
    val why = when (p) {
        PackageProblem.TooLarge -> S.miniapp.importWhyTooLarge
        PackageProblem.NewerFormat -> S.miniapp.importWhyNewer
        PackageProblem.NotAllowed -> S.miniapp.importWhyNotAllowed
        PackageProblem.Invalid, PackageProblem.Empty -> S.miniapp.importWhyInvalid
        null -> S.miniapp.importWhyReadFailed
    }
    return S.miniapp.importUnreadable(reason = why)
}

private fun dataReason(p: DataProblem): String = when (p) {
    DataProblem.Unreadable -> S.miniapp.importDataWhyUnreadable
    DataProblem.Damaged -> S.miniapp.importDataWhyDamaged
    DataProblem.MissingTable -> S.miniapp.importDataWhyMissingTable
    DataProblem.NotPlainTable -> S.miniapp.importDataWhyNotPlainTable
    DataProblem.ColumnMismatch -> S.miniapp.importDataWhyColumns
    DataProblem.WrongValue -> S.miniapp.importDataWhyValues
    DataProblem.RepeatedId -> S.miniapp.importDataWhyRepeatedId
    DataProblem.CopyFailed -> S.miniapp.importDataWhyCopyFailed
}
