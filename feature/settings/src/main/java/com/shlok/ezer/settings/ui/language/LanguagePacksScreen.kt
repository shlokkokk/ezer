package com.shlok.ezer.settings.ui.language

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.core.translate.LanguagePack
import com.shlok.ezer.core.translate.PackCheck
import com.shlok.ezer.core.translate.Translator
import com.shlok.ezer.i18n.LanguagePacks
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.LoadingNote
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SearchField
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shown next to the language settings when the app is not in English, for someone who cannot read the language it is in. */
const val ENGLISH_HINT = "Language"

/** Follow system, English, and the languages with a pack on this phone. */
@Composable
internal fun LanguagePacksScreen(language: String?, onLanguage: (String?) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val packs = remember { LanguagePacks.of(context) }
    val work = remember { TranslationWork.of(context) }
    val installed by packs.installed.collectAsStateWithLifecycle()
    val state by work.state.collectAsStateWithLifecycle()
    var picking by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }

    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val pack = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readNBytesUpTo(LanguagePack.MAX_BYTES + 1) }
                    if (bytes.size > LanguagePack.MAX_BYTES) null
                    else LanguagePack.read(bytes.toString(Charsets.UTF_8))?.takeIf { PackCheck.usable(it, packs.english).isNotEmpty() && packs.save(it) }
                }.getOrNull()
            }
            if (pack == null) context.showNotice(S.settings.packImportBad)
            else {
                LanguagePacks.tellAndroid(context)
                withContext(Dispatchers.IO) { LanguagePacks.show(context) }
                context.showNotice(S.settings.packImported(language = languageName(pack.lang)))
            }
        }
    }

    asking?.let { tag ->
        CostDialog(tag, packs, onDismiss = { asking = null }) {
            asking = null
            if (work.start(tag)) open = tag else context.showNotice(S.settings.packBusy)
        }
    }
    if (picking) {
        BackHandler { picking = false }
        return AddLanguageScreen(installed, onPick = { picking = false; asking = it }, onBack = { picking = false })
    }
    val shown = open
    if (shown != null && (shown in installed || state?.tag == shown)) {
        BackHandler { open = null }
        return PackScreen(shown, state?.takeIf { it.tag == shown }, language, onLanguage, onContinue = { asking = shown }, onGone = { open = null }, onBack = { open = null })
    }

    PageScaffold(S.settings.languageTitle, onBack) {
        GroupCard {
            Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.APP_LANGUAGE)) {
                RadioRow(languageName(null), selected = language == null, first = true, onClick = { if (language != null) onLanguage(null) })
                RadioRow(languageName("en"), selected = language?.startsWith("en") == true, onClick = { if (language?.startsWith("en") != true) onLanguage("en") }, modifier = Modifier.testTag("language-en"))
                installed.forEach { tag ->
                    RadioRow(languageName(tag), selected = language == tag, subtitle = languageHint(tag, uiLocale()), onClick = { if (language != tag) onLanguage(tag) }, modifier = Modifier.testTag("language-$tag"))
                }
            }
        }
        val tags = (installed + listOfNotNull(state?.tag)).distinct()
        if (tags.isNotEmpty()) {
            GroupLabel(S.settings.packManage)
            GroupCard {
                tags.forEachIndexed { i, tag ->
                    ListRow(null, languageName(tag), first = i == 0, subtitle = state?.takeIf { it.tag == tag && it.running && it.total > 0 }?.let { S.settings.packProgress(done = it.done, total = it.total) }, onClick = { open = tag }) { RowChevron() }
                }
            }
        }
        GroupLabel(S.settings.packAdd)
        GroupCard {
            ListRow(EzerIcons.Plus, S.settings.packAdd, first = true, onClick = { picking = true }, modifier = Modifier.testTag("language-add")) { RowChevron() }
            ListRow(EzerIcons.Folder, S.settings.packImport, onClick = { import.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) })
        }
        FooterNote(S.settings.packAddNote)
    }
}

@Composable
private fun CostDialog(tag: String, packs: LanguagePacks, onDismiss: () -> Unit, onStart: () -> Unit) {
    val estimate by produceState<Translator.Estimate?>(null, tag) {
        value = withContext(Dispatchers.IO) { Translator.estimate((packs.read(tag) ?: LanguagePack(tag, "", emptyMap())).missing(packs.english.values), tag) }
    }
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.settings.packCostTitle(language = languageName(tag))) },
        text = {
            val e = estimate
            if (e == null) LoadingNote() else Text(S.settings.packCostBody(count = e.texts, requests = e.requests, sent = roughly(e.tokensIn), received = roughly(e.tokensOut)))
        },
        confirmButton = { TextButton(onStart, Modifier.testTag("language-start"), enabled = estimate != null) { Text(S.settings.packStart) } },
        dismissButton = { TextButton(onDismiss) { Text(S.design.cancel) } },
    )
}

@Composable
private fun AddLanguageScreen(installed: List<String>, onPick: (String) -> Unit, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val ui = uiLocale()
    val all = remember(installed) { languagesToAdd(Locale.getAvailableLocales().map { it.language }, installed) }
    val found = remember(all, query, ui) { all.filter { matches(it, query, ui) } }
    PageScaffold(S.settings.packPick, onBack) {
        SearchField(query, { query = it }, S.settings.packSearch, Modifier.testTag("language-search"))
        if (found.isEmpty()) EmptyNote(S.design.sheetNoMatches)
        else GroupCard {
            found.forEachIndexed { i, tag -> ListRow(null, languageName(tag), first = i == 0, subtitle = languageHint(tag, ui), onClick = { onPick(tag) }) }
        }
    }
}

/** One pack: how complete it is, going on, saving it as a file, deleting it. */
@Composable
private fun PackScreen(tag: String, state: TranslationState?, language: String?, onLanguage: (String?) -> Unit, onContinue: () -> Unit, onGone: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val packs = remember { LanguagePacks.of(context) }
    val work = remember { TranslationWork.of(context) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val facts by produceState<Pair<String, Int>?>(null, tag, state?.stage) {
        value = withContext(Dispatchers.IO) { packs.read(tag)?.let { it.source to it.missing(packs.english.values).size } }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(packs.read(tag)!!.write().toByteArray()) } }.isSuccess
            }
            context.showNotice(if (ok) S.settings.packExported else S.settings.packExportFailed)
        }
    }
    PageScaffold(languageName(tag), onBack) {
        val running = state?.running == true
        val left = facts?.second
        GroupCard {
            when {
                running && state.total > 0 -> ListRow(null, S.settings.packTranslating, first = true, subtitle = S.settings.packProgress(done = state.done, total = state.total))
                running -> LoadingNote(S.settings.packTranslating)
                left == null -> LoadingNote()
                left == 0 -> ListRow(null, S.settings.packComplete, first = true)
                else -> ListRow(null, S.settings.packLeft(count = left), first = true)
            }
            if (running) ListRow(null, S.settings.packStop, onClick = work::stop, modifier = Modifier.testTag("language-stop"))
            else if (left != 0) ListRow(null, S.settings.packContinue, onClick = onContinue, modifier = Modifier.testTag("language-continue"))
        }
        when (state?.stage) {
            TranslationState.Stage.NoModel -> FooterNote(S.settings.packNoModel, color = EzerTheme.colors.bad)
            TranslationState.Stage.Failed -> FooterNote(state.problem?.takeIf { it.isNotBlank() }?.let { S.settings.packFailed(reason = it) } ?: S.settings.packFailedPlain, color = EzerTheme.colors.bad)
            TranslationState.Stage.Finished -> if (state.refused > 0) FooterNote(S.settings.packRefused(count = state.refused))
            TranslationState.Stage.Running -> if (state.waiting) FooterNote(S.settings.packWaiting)
            else -> facts?.first?.takeIf { it.isNotEmpty() }?.let { FooterNote(S.settings.packBy(name = it)) }
        }
        if (facts != null) GroupCard {
            if (language != tag) ListRow(EzerIcons.Globe, S.settings.packUse, first = true, onClick = { onLanguage(tag) }, modifier = Modifier.testTag("language-use"))
            ListRow(EzerIcons.Share, S.settings.packExport, first = language == tag, onClick = { save.launch("ezer-$tag.json") })
            if (packs.isOwn(tag)) ListRow(EzerIcons.Trash, S.settings.packDelete, titleColor = EzerTheme.colors.bad, onClick = { deleting = true }, modifier = Modifier.testTag("language-delete"))
        }
    }
    if (deleting) EzerDialog(
        danger = true,
        onDismissRequest = { deleting = false },
        title = { Text(S.settings.packDeleteTitle(language = languageName(tag))) },
        text = { Text(if (language == tag) S.settings.packDeleteBodyUsed else S.settings.packDeleteBody) },
        confirmButton = {
            TextButton({
                deleting = false
                scope.launch {
                    withContext(Dispatchers.IO) { work.delete(tag) }
                    if (language == tag && tag !in packs.installed.value) onLanguage("en")
                    onGone()
                }
            }) { Text(S.settings.packDelete, color = EzerTheme.colors.bad) }
        },
        dismissButton = { TextButton({ deleting = false }) { Text(S.design.cancel) } },
    )
}
