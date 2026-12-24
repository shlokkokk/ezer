package com.shlok.ezer.plugin.ui

import com.shlok.ezer.ui.components.named
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.SubPages
import androidx.activity.compose.BackHandler
import com.shlok.ezer.ui.components.EzerDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.plugin.DEFAULT_PERSONA_CONF
import com.shlok.ezer.plugin.PluginDisclosure
import com.shlok.ezer.plugin.PluginErrors
import com.shlok.ezer.plugin.PluginInstallException
import com.shlok.ezer.plugin.PluginManifest
import com.shlok.ezer.plugin.PluginRecord
import com.shlok.ezer.plugin.PluginRegistry
import com.shlok.ezer.plugin.disclosure
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.tools

@Composable
fun PluginsScreen(
    registry: PluginRegistry,
    onBack: () -> Unit,
    
    envVarCount: Int? = null,
    onOpenEnvVars: () -> Unit = {},
) {
    val plugins by registry.plugins.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installer = remember { registry.installer() }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var installing by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var pendingDisclosure by remember { mutableStateOf<PluginDisclosure?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        installing = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                installer.install(uri, context.contentResolver)
            }
            result.onSuccess { record ->
                registry.install(record)
                registry.manifest(record.id)?.disclosure()?.let { d ->
                    if (d.tools.isNotEmpty() || d.rewritesPrompt) pendingDisclosure = d
                }
            }.onFailure { failure = it }
            installing = false
        }
    }

    SubPages(selectedId?.takeIf { id -> plugins.any { it.id == id } }, onClose = { selectedId = null }, page = { id ->
        // Kept while the page slides away, also after the plugin was removed.
        val record = remember(id) { mutableStateOf<PluginRecord?>(null) }
        plugins.firstOrNull { it.id == id }?.let { record.value = it }
        record.value?.let { PluginDetail(record = it, registry = registry, onBack = { selectedId = null }, onRemoved = { selectedId = null }) }
    }) {
        PageScaffold(S.design.pluginsTitle, onBack) {
            GroupCard(note = S.tools.pluginsTrust) {
                ListRow(
                    EzerIcons.Plus,
                    if (installing) S.tools.pluginsInstalling else S.tools.pluginsInstall,
                    if (installing) null else S.tools.pluginsInstallSub,
                    first = true,
                    onClick = if (installing) null else ({ launcher.launch(arrayOf("application/zip")) }),
                ) { if (!installing) RowChevron() }
                envVarCount?.let { n ->
                    ListRow(EzerIcons.Code, S.design.envVarsTitle, S.tools.envVarsSub, onClick = onOpenEnvVars) {
                        RowValue(n.toString()); RowChevron()
                    }
                }
            }
            if (plugins.isNotEmpty()) {
                GroupLabel(S.tools.pluginsInstalled)
                GroupCard {
                    plugins.forEachIndexed { i, record ->
                        ListRow(
                            EzerIcons.Spark,
                            record.name,
                            subtitle = "${S.tools.pluginsVersion(version = record.version)} · " +
                                S.tools.pluginsSkillCount(count = record.skillNames.size),
                            first = i == 0,
                            onClick = { selectedId = record.id },
                        ) {
                            RowValue(if (record.enabled) S.design.stateOn else S.design.stateOff)
                            RowChevron()
                        }
                    }
                }
            }
        }
    }

    failure?.let { e ->
        EzerDialog(
            onDismissRequest = { failure = null },
            title = { Text(S.design.pluginsTitle) },
            text = { Text(installErrorText(e)) },
            confirmButton = { TextButton({ failure = null }) { Text(S.device.done) } },
        )
    }

    pendingDisclosure?.let { d ->
        val promptLine = S.tools.pluginsDisclosurePrompt
        val readsLine = S.tools.pluginsDisclosureReads
        EzerDialog(
            onDismissRequest = { pendingDisclosure = null },
            title = { Text(S.tools.pluginsDisclosureTitle) },
            text = {
                Text(
                    (if (d.tools.isNotEmpty()) d.tools.joinToString("\n") { "• ${it.first} (${it.second})" } + "\n\n" else "") +
                        (if (d.rewritesPrompt) "• $promptLine\n\n" else "") +
                        readsLine,
                )
            },
            confirmButton = { TextButton({ pendingDisclosure = null }) { Text(S.device.done) } },
        )
    }
}

@Composable
private fun PluginDetail(record: PluginRecord, registry: PluginRegistry, onBack: () -> Unit, onRemoved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var confirmUninstall by remember { mutableStateOf(false) }
    var viewingRules by remember { mutableStateOf(false) }
    val manifest = remember(record.id) { registry.manifest(record.id) }
    val hasRules = manifest?.promptTransform != null
    val ask = rememberAsk()
    PageScaffold(record.name, onBack) {
        GroupCard {
            ListRow(
                null,
                S.tools.pluginsVersion(version = record.version),
                subtitle = record.description?.takeIf { it.isNotBlank() },
                first = true,
            )
            ListRow(null, S.tools.pluginsEnabled) {
                EzerSwitch(record.enabled, { on ->
                    scope.launch(Dispatchers.IO) { registry.setEnabled(record.id, on) }
                }, Modifier.testTag("plugin-enabled"))
            }
            ListRow(
                null,
                S.tools.pluginsPermissions,
                subtitle = if (record.permissions.isEmpty()) S.tools.pluginsNone
                else record.permissions.joinToString(),
            )
        }
        GroupLabel(S.tools.pluginsSkills)
        GroupCard {
            if (record.skillNames.isEmpty()) {
                ListRow(null, S.tools.pluginsNoSkills, first = true)
            } else {
                record.skillNames.forEachIndexed { i, name ->
                    ListRow(EzerIcons.Doc, name, first = i == 0)
                }
            }
        }
        if (hasRules) {
            GroupLabel(S.tools.pluginsRules)
            GroupCard {
                ListRow(EzerIcons.Doc, S.tools.pluginsRulesView, first = true, onClick = { viewingRules = true })
                ListRow(EzerIcons.Wrench, S.tools.pluginsRulesRestore, onClick = {
                    ask(Question(S.tools.pluginsRulesRestoreTitle, S.tools.pluginsRulesRestoreBody(plugin = record.name.named()), S.tools.pluginsRulesRestoreYes)) {
                        scope.launch(Dispatchers.IO) {
                            registry.pluginDir(record.id)?.let { File(it, "persona.conf").writeText(DEFAULT_PERSONA_CONF) }
                        }
                    }
                })
            }
        }
        GroupCard {
            ListRow(
                EzerIcons.Trash,
                S.tools.pluginsUninstall,
                titleColor = EzerTheme.colors.bad,
                first = true,
                onClick = { confirmUninstall = true },
            )
        }
    }
    if (confirmUninstall) {
        EzerDialog(
            onDismissRequest = { confirmUninstall = false },
            danger = true,
            title = { Text(S.tools.pluginsUninstallTitle(plugin = record.name.named())) },
            text = { Text(S.tools.pluginsUninstallBody) },
            confirmButton = {
                TextButton({
                    confirmUninstall = false
                    scope.launch {
                        withContext(Dispatchers.IO) { registry.uninstall(record.id) }
                        onRemoved()
                    }
                }) { Text(S.tools.pluginsUninstall) }
            },
            dismissButton = { TextButton({ confirmUninstall = false }) { Text(S.design.cancel) } },
        )
    }
    if (viewingRules) {
        val content = remember(record.id) {
            val f = registry.pluginDir(record.id)?.let { File(it, "persona.conf") }
            if (f?.isFile == true) f.readText() else DEFAULT_PERSONA_CONF
        }
        EzerDialog(
            onDismissRequest = { viewingRules = false },
            title = { Text(S.tools.pluginsRules) },
            text = { Text(content) },
            confirmButton = { TextButton({ viewingRules = false }) { Text(S.device.done) } },
        )
    }
}

@Composable
private fun installErrorText(e: Throwable): String {
    val code = (e as? PluginInstallException)?.code
    return when (code) {
        PluginManifest.ERR_ONLY_SKILLS -> S.tools.pluginsUnsupportedInVersion
        PluginManifest.ERR_MIN_APP_TOO_HIGH -> S.tools.pluginsErrorTooNew
        PluginErrors.UNSAFE_PATH -> S.tools.pluginsErrorUnsafe
        PluginErrors.TOO_LARGE -> S.tools.pluginsErrorTooLarge
        PluginErrors.MISSING_MANIFEST -> S.tools.pluginsErrorMissingManifest
        PluginErrors.INVALID_MANIFEST -> S.tools.pluginsErrorInvalid
        else -> S.tools.pluginsInstallFailed(reason = e.message ?: code ?: e.javaClass.simpleName)
    }
}
