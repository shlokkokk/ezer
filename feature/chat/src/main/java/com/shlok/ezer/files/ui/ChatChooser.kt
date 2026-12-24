package com.shlok.ezer.files.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.components.EzerDialog

/** Which chat gets the files. There can be thousands of chats, so only the rows in sight are made. */
@Composable
internal fun ChatChooser(
    chats: List<Pair<String, String>>, current: (() -> String)?, onNew: () -> String, onChosen: (String) -> Unit, onDismiss: () -> Unit,
) {
    fun choose(id: String) { onDismiss(); onChosen(id) }
    EzerDialog(onDismissRequest = onDismiss, title = { Text(S.chat.fileLibraryChoose) }, text = {
        LazyColumn(Modifier.heightIn(max = 400.dp).testTag("file-library-chats")) {
            item(key = "new") { ChatChoice(S.chat.fileLibraryNew) { choose(onNew()) } }
            if (current != null) item(key = "current") { ChatChoice(S.chat.fileLibraryCurrent) { choose(current()) } }
            items(chats, key = { "chat:${it.first}" }) { (id, title) -> ChatChoice(title) { choose(id) } }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text(S.design.cancel) } })
}

@Composable
private fun ChatChoice(title: String, onClick: () -> Unit) =
    Text(title, Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
