package com.shlok.ezer.ui.components

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EzerSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor: Color = EzerTheme.colors.surface,
    dragHandle: (@Composable () -> Unit)? = { SheetHandle() },
    scrimColor: Color = BottomSheetDefaults.ScrimColor,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        containerColor = containerColor,
        shape = EzerShapes.SheetTop,
        dragHandle = dragHandle,
        scrimColor = scrimColor,
        content = { PopupLeaves(sheet = true); PathsLeave(onDismissRequest) { Contained { content() } } },
    )
}

val SheetHandleHeight = 24.dp

/** The bar at the top of a sheet that says: this can be pulled down. */
@Composable
private fun SheetHandle() {
    val name = S.design.sheetHandle
    Box(Modifier.semantics { contentDescription = name }.fillMaxWidth().height(SheetHandleHeight), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 36.dp, height = 5.dp).background(EzerTheme.colors.ink3.copy(alpha = 0.35f), CircleShape))
    }
}

class SheetTrailing(
    val icon: ImageVector,
    val description: String,
    val onClick: () -> Unit,
)

class SheetAction(
    val label: String,
    val icon: ImageVector? = null,
    val destructive: Boolean = false,
    val trailing: SheetTrailing? = null,
    val searchable: Boolean = true,
    /** Asked before [onClick] runs. Needed for everything that cannot be brought back. */
    val question: Question? = null,
    val onClick: () -> Unit,
)

const val SHEET_SEARCH_MIN = 12

internal fun filterSheetActions(actions: List<SheetAction>, query: String): List<SheetAction> {
    val q = query.trim()
    if (q.isEmpty()) return actions
    return actions.filter { !it.searchable || it.label.contains(q, ignoreCase = true) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionSheet(title: String?, actions: List<SheetAction>, searchHint: String? = null, onDismiss: () -> Unit) {
    val c = EzerTheme.colors
    val searching = searchHint != null && actions.size >= SHEET_SEARCH_MIN
    var asking by remember { mutableStateOf<SheetAction?>(null) }
    asking?.let { action ->
        ConfirmDialog(action.question!!, onConfirm = { action.onClick(); onDismiss() }, onDismiss = onDismiss)
        return
    }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(actions, query, searching) { if (searching) filterSheetActions(actions, query) else actions }
    EzerSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp)) {
            if (!title.isNullOrEmpty()) {
                Text(
                    title, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 4.dp),
                    style = EzerType.Caption, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (searching) {
                Box(Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 8.dp)) {
                    SearchField(
                        query, { query = it }, searchHint!!,
                        modifier = Modifier.testTag("sheet-search"),
                        onClear = { query = "" }, clearTag = "sheet-search-clear",
                    )
                }
            }
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (searching && shown.none { it.searchable }) {
                    EmptyNote(S.design.sheetNoMatches)
                }
                shown.forEachIndexed { i, a ->
                    ListRow(
                        a.icon, a.label, first = i == 0,
                        titleColor = if (a.destructive) c.bad else c.ink,
                        onClick = { if (a.question != null) asking = a else { a.onClick(); onDismiss() } },
                    ) {
                        a.trailing?.let { t ->
                            IconButton(onClick = t.onClick) {
                                Icon(t.icon, t.description, Modifier.size(20.dp), tint = c.accent)
                            }
                        }
                    }
                }
            }
        }
    }
}
